package org.lyssna.android.lyrics;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.text.format.DateFormat;
import android.util.Base64;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** The listener's Lyssna account and the settings it keeps the same on their devices. Use from the main thread. */
final class LyssnaAccount {
    private enum Phase { IDLE, STARTING, WAITING }

    private static final String TAG = "LyssnaAccount";
    private static final String USER = "account_user";
    private static final String PAIRING = "account_sync";
    private static final long CHANGE_WAIT_MS = 800;
    private static final long CHECK_EVERY_MS = 60_000;
    private static final long CHECK_AGAIN_MS = 15_000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(
        task -> new Thread(task, "Lyssna account"));
    private static final Runnable CHECK = LyssnaAccount::check;
    private static final Runnable SYNC = () -> sync(null);
    private static final Runnable POLL = LyssnaAccount::poll;

    private static Context app;
    private static LyssnaSession session;
    private static JSONObject user;
    private static Phase phase = Phase.IDLE;
    private static LyssnaSession.Request request;
    private static int interval;
    private static long polledAt;
    private static boolean polling;
    private static String problem = "";
    /** Raised whenever work under way no longer matters. */
    private static int round;
    private static boolean front;
    private static boolean syncing;
    private static boolean again;
    private static long syncedAt;
    private static String message = "";
    /** The account's revision the listener is being asked about, or 0. */
    private static long choice;

    private LyssnaAccount() {
    }

    static boolean supported() {
        return LyssnaConfig.API_KEY.startsWith("lk_pub_");
    }

    static void resumed(Context context) {
        if (!supported()) return;
        open(context);
        front = true;
        if (phase == Phase.WAITING) soon(POLL, Math.max(0, polledAt + interval * 1000L - SystemClock.elapsedRealtime()));
        if (SystemClock.elapsedRealtime() - syncedAt > CHECK_AGAIN_MS) soon(CHECK, 0);
    }

    static void paused() {
        front = false;
    }

    static void command(Context context, String command) {
        if (!supported()) return;
        open(context);
        switch (command) {
            case "signin" -> signIn();
            case "browser" -> browse(context);
            case "cancel" -> stop("");
            case "signout" -> signOut();
            case "on" -> pair(true);
            case "off" -> pair(false);
            case "sync" -> sync(null);
            case "cloud" -> choose(CloudSettings.Source.CLOUD);
            case "device" -> choose(CloudSettings.Source.DEVICE);
            default -> { }
        }
        changed();
    }

    /** What the settings screen shows, as JSON. */
    static String state(Context context) {
        try {
            var state = new JSONObject().put("supported", supported());
            if (!supported()) return state.toString();
            open(context);
            state.put("signedIn", session.signedIn()).put("phase", phase.name().toLowerCase(java.util.Locale.ROOT))
                .put("problem", problem).put("sync", pairing() != null).put("busy", syncing).put("message", message)
                .put("choose", choice != 0);
            if (request != null) state.put("code", request.code());
            if (user != null) state.put("name", user.optString("name")).put("avatar", user.optString("avatar"));
            return state.toString();
        } catch (JSONException error) {
            return "{}";
        }
    }

    static void settingsChanged() {
        if (app != null && pairing() != null && choice == 0) soon(SYNC, CHANGE_WAIT_MS);
    }

    /** Leaves the account's settings as they are and stops following them. */
    static void stopSync(Context context) {
        if (!supported()) return;
        open(context);
        pair(false);
        changed();
    }

    private static void open(Context context) {
        if (app != null) return;
        app = context.getApplicationContext();
        var store = store();
        var client = new LyssnaLyricsClient(LyssnaConfig.API_KEY, new LyssnaLyricsClient.InstallStore() {
            @Override public String read() {
                return store.getString("install", null);
            }

            @Override public void write(String value) {
                store.edit().putString("install", value).apply();
            }
        });
        session = new LyssnaSession(client::send, new Tokens(store));
        user = json(store.getString(USER, null));
    }

    private static void signIn() {
        if (phase != Phase.IDLE || session.signedIn()) return;
        phase = Phase.STARTING;
        problem = "";
        int current = ++round;
        WORK.execute(() -> {
            try {
                LyssnaSession.Request begun = session.begin();
                MAIN.post(() -> {
                    if (current != round) return;
                    request = begun;
                    interval = begun.interval();
                    phase = Phase.WAITING;
                    polledAt = SystemClock.elapsedRealtime();
                    soon(POLL, interval * 1000L);
                    changed();
                });
            } catch (IOException | RuntimeException error) {
                Log.w(TAG, "Could not start the sign-in", error);
                MAIN.post(() -> {
                    if (current == round) stop(explain(error));
                });
            }
        });
    }

    private static void browse(Context context) {
        if (request == null) return;
        try {
            context.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(request.url()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException error) {
            problem = "No app on this device can open Lyssna’s website.";
        }
    }

    private static void poll() {
        if (phase != Phase.WAITING || polling) return;
        polling = true;
        polledAt = SystemClock.elapsedRealtime();
        int current = round;
        LyssnaSession.Request asked = request;
        WORK.execute(() -> {
            LyssnaSession.Poll answer;
            try {
                answer = session.poll(asked);
            } catch (IOException | RuntimeException error) {
                Log.w(TAG, "Could not check the sign-in", error);
                answer = System.currentTimeMillis() > asked.expiresAt() ? LyssnaSession.Poll.EXPIRED : LyssnaSession.Poll.WAITING;
            }
            LyssnaSession.Poll result = answer;
            // Cancelled while Lyssna was approving it.
            if (result == LyssnaSession.Poll.SIGNED_IN && current != round) session.signOut();
            MAIN.post(() -> {
                polling = false;
                if (current != round) return;
                switch (result) {
                    case SIGNED_IN -> {
                        stop("");
                        identify();
                    }
                    case DENIED -> stop("The sign-in was declined.");
                    case EXPIRED -> stop("The sign-in ran out of time. Try again.");
                    case SLOWER, WAITING -> {
                        if (result == LyssnaSession.Poll.SLOWER) interval += 5;
                        soon(POLL, interval * 1000L);
                    }
                }
                changed();
            });
        });
    }

    /** Ends the sign-in under way. */
    private static void stop(String reason) {
        round++;
        phase = Phase.IDLE;
        request = null;
        problem = reason;
        MAIN.removeCallbacks(POLL);
        changed();
    }

    private static void signOut() {
        stop("");
        pair(false);
        user = null;
        store().edit().remove(USER).apply();
        WORK.execute(() -> {
            session.signOut();
            MAIN.post(LyssnaAccount::changed);
        });
    }

    /** Finds out whose account this is. */
    private static void identify() {
        int current = round;
        WORK.execute(() -> {
            try {
                JSONObject found = whoami();
                MAIN.post(() -> {
                    if (current != round) return;
                    know(found);
                    check();
                    changed();
                });
            } catch (IOException | JSONException | RuntimeException error) {
                fail(current, error);
            }
        });
    }

    private static JSONObject whoami() throws IOException, JSONException {
        JSONObject found = session.call("GET", "/v1/me", null, null).body().getJSONObject("user");
        return new JSONObject().put("id", found.getString("id")).put("name", found.getString("username"))
            .put("avatar", found.isNull("avatar_url") ? "" : found.optString("avatar_url"));
    }

    private static void know(JSONObject found) {
        user = found;
        store().edit().putString(USER, found.toString()).apply();
        JSONObject pairing = pairing();
        // Another account signed in: its settings are its own.
        if (pairing != null && !found.optString("id").equals(pairing.optString("account"))) pair(false);
    }

    private static void pair(boolean on) {
        if (on && user == null) return;
        round++;
        choice = 0;
        message = "";
        again = false;
        MAIN.removeCallbacks(SYNC);
        if (on) {
            keep(user.optString("id"), null);
            sync(null);
        } else {
            store().edit().remove(PAIRING).apply();
        }
    }

    private static void choose(CloudSettings.Source source) {
        if (choice == 0) return;
        long rev = choice;
        choice = 0;
        sync(new CloudSettings.Choice(source, rev));
    }

    private static void check() {
        MAIN.removeCallbacks(CHECK);
        if (!front || app == null) return;
        if (session.signedIn() && user == null) identify();
        else if (choice == 0) sync(null);
        soon(CHECK, CHECK_EVERY_MS);
    }

    private static void sync(CloudSettings.Choice chosen) {
        JSONObject pairing = pairing();
        if (pairing == null || user == null || !session.signedIn() || choice != 0) return;
        if (syncing) {
            again = true;
            return;
        }
        MAIN.removeCallbacks(SYNC);
        syncing = true;
        syncedAt = SystemClock.elapsedRealtime();
        int current = round;
        String account = user.optString("id");
        JSONObject saved = LyssnaPreferences.read(app);
        changed();
        WORK.execute(() -> {
            try {
                JSONObject before = pairing.optJSONObject("synced");
                CloudSettings exchange = CloudSettings.exchange(session::call,
                    before == null ? null : CloudSettings.Synced.read(before), saved, chosen);
                MAIN.post(() -> {
                    syncing = false;
                    try {
                        if (current == round) finish(account, exchange, chosen != null);
                    } catch (JSONException error) {
                        Log.w(TAG, "Could not take on the account's settings", error);
                        message = "The account’s settings couldn’t be read.";
                    }
                    rerun();
                    changed();
                });
            } catch (IOException | JSONException | RuntimeException error) {
                MAIN.post(() -> syncing = false);
                fail(current, error);
                MAIN.post(LyssnaAccount::rerun);
            }
        });
    }

    private static void finish(String account, CloudSettings exchange, boolean chosen) throws JSONException {
        if (exchange.undecided) {
            choice = exchange.rev();
            message = chosen ? "The account’s settings just changed. Choose again." : "Your account already has settings.";
            return;
        }
        JSONObject saved = LyssnaPreferences.read(app);
        if (exchange.outdated(saved)) {
            keep(account, exchange.halfway());
            again = true;
            return;
        }
        JSONObject next = exchange.applied(saved);
        if (!SettingsSync.same(saved, next)) LyssnaPreferences.replace(app, next);
        keep(account, exchange.synced(next));
        message = "Synced at " + DateFormat.getTimeFormat(app).format(new Date()) + ".";
    }

    private static void rerun() {
        if (!again) return;
        again = false;
        soon(SYNC, CHANGE_WAIT_MS);
    }

    private static void fail(int current, Exception error) {
        Log.w(TAG, "Could not reach the account", error);
        MAIN.post(() -> {
            if (current != round) return;
            message = explain(error);
            if (error instanceof LyssnaSession.SignedOutException) {
                user = null;
                store().edit().remove(USER).apply();
                stop("Your sign-in has ended. Sign in again.");
            }
            changed();
        });
    }

    private static String explain(Exception error) {
        if (error instanceof LyssnaSession.RefusedException refused) {
            String reason = refused.answer.message();
            if (refused.answer.status() < 500 && !reason.isEmpty()) {
                return "Lyssna said: " + reason + (reason.endsWith(".") ? "" : ".");
            }
        }
        return "Couldn’t reach Lyssna. Check your connection.";
    }

    private static JSONObject pairing() {
        return json(store().getString(PAIRING, null));
    }

    private static void keep(String account, CloudSettings.Synced synced) {
        try {
            var pairing = new JSONObject().put("account", account);
            if (synced != null) pairing.put("synced", synced.json());
            store().edit().putString(PAIRING, pairing.toString()).apply();
        } catch (JSONException error) {
            throw new IllegalStateException(error);
        }
    }

    private static void soon(Runnable task, long wait) {
        MAIN.removeCallbacks(task);
        MAIN.postDelayed(task, wait);
    }

    private static void changed() {
        LyssnaPreferences.accountChanged();
    }

    private static JSONObject json(String text) {
        try {
            return text == null ? null : new JSONObject(text);
        } catch (JSONException error) {
            return null;
        }
    }

    private static SharedPreferences store() {
        return app.getSharedPreferences("lyssna_lyrics", Context.MODE_PRIVATE);
    }

    /** Keeps the sign-in encrypted with a key that never leaves this device's secure storage. */
    private static final class Tokens implements LyssnaSession.Store {
        private static final String KEY = "account_tokens";
        private static final String ALIAS = "lyssna_account";
        private static final String CIPHER = "AES/GCM/NoPadding";
        private final SharedPreferences store;
        private String cached;

        private Tokens(SharedPreferences store) {
            this.store = store;
        }

        @Override public synchronized String read() {
            if (cached == null) {
                cached = "";
                String saved = store.getString(KEY, "");
                String[] parts = saved.split("\\.");
                if (parts.length == 2) {
                    try {
                        Cipher cipher = Cipher.getInstance(CIPHER);
                        cipher.init(Cipher.DECRYPT_MODE, key(),
                            new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
                        cached = new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
                    } catch (GeneralSecurityException | IOException | RuntimeException error) {
                        // A backup from another device cannot be opened here.
                        Log.w(TAG, "The saved sign-in cannot be read", error);
                        store.edit().remove(KEY).apply();
                    }
                }
            }
            return cached;
        }

        @Override public synchronized void write(String tokens) {
            cached = tokens;
            if (tokens.isEmpty()) {
                store.edit().remove(KEY).commit();
                return;
            }
            try {
                Cipher cipher = Cipher.getInstance(CIPHER);
                cipher.init(Cipher.ENCRYPT_MODE, key());
                byte[] sealed = cipher.doFinal(tokens.getBytes(StandardCharsets.UTF_8));
                // Refresh tokens work once, so the new one has to be on disk before anything else happens.
                store.edit().putString(KEY, Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + "."
                    + Base64.encodeToString(sealed, Base64.NO_WRAP)).commit();
            } catch (GeneralSecurityException | IOException | RuntimeException error) {
                Log.w(TAG, "The sign-in lasts until the app closes", error);
                store.edit().remove(KEY).commit();
            }
        }

        private static SecretKey key() throws GeneralSecurityException, IOException {
            KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
            keys.load(null);
            if (keys.getKey(ALIAS, null) instanceof SecretKey key) return key;
            KeyGenerator maker = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            maker.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            return maker.generateKey();
        }
    }
}
