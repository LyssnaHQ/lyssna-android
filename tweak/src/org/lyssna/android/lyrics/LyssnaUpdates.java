package org.lyssna.android.lyrics;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Finds, downloads and installs signed Lyssna releases. Use from the main thread unless noted. */
final class LyssnaUpdates {
    enum Phase { IDLE, CHECKING, CURRENT, AVAILABLE, DOWNLOADING, READY, INSTALLING }

    private static final String TAG = "LyssnaUpdates";
    private static final String INSTALLED = "org.lyssna.android.UPDATE_RESULT";
    private static final String HOME = "com.spotify.music.SpotifyMainActivity";
    private static final long CHECK_EVERY_MS = 6 * 60 * 60 * 1000L;
    private static final long FIRST_CHECK_MS = 4_000;
    private static final long ANSWER_MS = 6_000;
    private static final int MAX_IMAGE = 2 * 1024 * 1024;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(
        task -> new Thread(task, "Lyssna updates"));
    private static final Map<String, byte[]> IMAGES = new ConcurrentHashMap<>();

    private static WeakReference<Activity> front = new WeakReference<>(null);
    /** Android's question about installing, kept while no screen can show it. */
    private static Intent question;
    private static volatile UpdateManifest release;
    /** The release's signed text, kept so its notes can be shown again once it is installed. */
    private static byte[] signed;
    private static Phase phase = Phase.IDLE;
    private static int percent;
    private static String problem = "";
    private static long checkedAt;
    private static boolean justUpdated;
    private static boolean started;
    /** The listener asked from the side menu and is waiting to hear back. */
    private static boolean asked;
    private static int answer;
    private static volatile boolean cancelled;

    private LyssnaUpdates() {
    }

    /** Only builds signed for release can install one. */
    static boolean supported() {
        return !LyssnaConfig.UPDATES.isEmpty();
    }

    static void resumed(Activity activity) {
        front = new WeakReference<>(activity);
        if (!supported()) return;
        if (question != null) {
            Intent waiting = question;
            question = null;
            open(waiting);
        }
        if (!started) {
            started = true;
            noticeUpdate(activity);
        }
        if (activity.getClass().getName().equals(HOME)) MAIN.postDelayed(() -> checkSoon(activity), FIRST_CHECK_MS);
        showBanner();
    }

    static void paused(Activity activity) {
        if (front.get() == activity) front = new WeakReference<>(null);
    }

    static UpdateManifest release() {
        return release;
    }

    /** The screen in use, or null. */
    static Activity front() {
        return front.get();
    }

    /** Shows the waiting release, or looks for one and shows it when found. */
    static void ask() {
        if (waiting()) {
            UpdateSheet.open(front.get());
            return;
        }
        Activity activity = front.get();
        if (activity == null) return;
        asked = true;
        check(activity);
    }

    static int menuTitle() {
        if (waiting()) return R.string.lyssna_update;
        if (asked) return R.string.lyssna_checking;
        return answer != 0 ? answer : R.string.lyssna_check;
    }

    static boolean justUpdated() {
        return justUpdated;
    }

    /** What the pages show, as JSON. */
    static String state(Context context) {
        try {
            var state = new JSONObject().put("supported", supported()).put("version", LyssnaConfig.VERSION)
                .put("spotify", LyssnaConfig.SPOTIFY).put("phase", phase.name().toLowerCase(java.util.Locale.ROOT))
                .put("percent", percent).put("problem", problem).put("installed", justUpdated);
            UpdateManifest found = release;
            if (found != null) {
                state.put("release", new JSONObject().put("version", found.version()).put("spotify", found.spotify())
                    .put("size", found.size()).put("notes", found.notes()).put("images", new JSONArray(found.images().keySet())));
            }
            return state.toString();
        } catch (JSONException error) {
            return "{}";
        }
    }

    static void check(Context context) {
        if (!supported() || phase != Phase.IDLE && phase != Phase.CURRENT && phase != Phase.AVAILABLE) return;
        Context app = context.getApplicationContext();
        checkedAt = SystemClock.elapsedRealtime();
        problem = "";
        move(Phase.CHECKING);
        WORK.execute(() -> {
            try {
                byte[] envelope = fetch(UpdateManifest.CHANNEL, UpdateManifest.MAX_ENVELOPE);
                UpdateManifest found = envelope == null ? null : UpdateManifest.read(envelope, LyssnaConfig.UPDATE_KEY);
                boolean newer = found != null && found.newerThan(LyssnaConfig.VERSION);
                MAIN.post(() -> {
                    if (newer) {
                        release = found;
                        signed = envelope;
                        justUpdated = false;
                    } else if (waiting()) {
                        release = null;
                    }
                    move(newer ? Phase.AVAILABLE : Phase.CURRENT);
                    if (!newer) clean(app);
                    showBanner();
                    answered(R.string.lyssna_current);
                });
            } catch (IOException | RuntimeException error) {
                Log.w(TAG, "Could not check for updates", error);
                fail(Phase.IDLE, "Couldn’t check for updates.");
            }
        });
    }

    static void download(Context context) {
        if (release == null || phase != Phase.AVAILABLE) return;
        UpdateManifest wanted = release;
        File file = file(context, wanted);
        problem = "";
        percent = 0;
        cancelled = false;
        move(Phase.DOWNLOADING);
        WORK.execute(() -> {
            try {
                if (!matches(file, wanted)) save(wanted, file);
                MAIN.post(() -> {
                    move(Phase.READY);
                    install(context);
                });
            } catch (IOException | RuntimeException error) {
                if (!cancelled) Log.w(TAG, "Could not download the update", error);
                fail(Phase.AVAILABLE, cancelled ? "" : "The download didn’t finish. Check your connection and free space.");
            }
        });
    }

    static void cancel() {
        cancelled = true;
    }

    static void install(Context context) {
        if (phase != Phase.READY) return;
        Context app = context.getApplicationContext();
        if (!app.getPackageManager().canRequestPackageInstalls()) {
            problem = "Allow Lyssna to install apps, then press Install.";
            move(Phase.READY);
            open(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + app.getPackageName())));
            return;
        }
        UpdateManifest wanted = release;
        File file = file(app, wanted);
        String envelope = new String(signed, StandardCharsets.UTF_8);
        problem = "";
        move(Phase.INSTALLING);
        WORK.execute(() -> {
            try {
                if (!matches(file, wanted)) throw new IOException("The download changed");
                store(app).edit().putString("update_installing", envelope).commit();
                commit(app, file);
            } catch (IOException | RuntimeException error) {
                Log.w(TAG, "Could not install the update", error);
                fail(Phase.AVAILABLE, "The update couldn’t be installed.");
            }
        });
    }

    /** Hides the banner until another version comes out. */
    static void dismiss(Context context) {
        if (justUpdated) justUpdated = false;
        else if (release != null) store(context).edit().putString("update_dismissed", release.version()).apply();
        showBanner();
    }

    /** One of the release's screenshots, or null. Call from a worker thread. */
    static byte[] image(String name) {
        UpdateManifest shown = release;
        String hash = shown == null ? null : shown.images().get(name);
        if (hash == null) return null;
        return IMAGES.computeIfAbsent(hash, key -> {
            try {
                byte[] image = fetch(shown.imagePath(name), MAX_IMAGE);
                return image != null && hash(image).equals(hash) ? image : null;
            } catch (IOException error) {
                Log.w(TAG, "Could not load " + name, error);
                return null;
            }
        });
    }

    private static void checkSoon(Activity activity) {
        if (activity.isDestroyed() || !LyssnaPreferences.checksUpdates(activity)) return;
        if (checkedAt == 0 || SystemClock.elapsedRealtime() - checkedAt >= CHECK_EVERY_MS) check(activity);
    }

    private static void answered(int without) {
        if (!asked) return;
        asked = false;
        if (waiting()) {
            UpdateSheet.open(front.get());
        } else {
            answer = without;
            MAIN.postDelayed(() -> {
                answer = 0;
                LyssnaMenu.updateChanged();
            }, ANSWER_MS);
        }
        LyssnaMenu.updateChanged();
    }

    /** Reads what came with the version that is now running, the first time it starts. */
    private static void noticeUpdate(Context context) {
        SharedPreferences store = store(context);
        String before = store.getString("update_version", null);
        String envelope = store.getString("update_installing", null);
        if (LyssnaConfig.VERSION.equals(before)) return;
        store.edit().putString("update_version", LyssnaConfig.VERSION).remove("update_installing").apply();
        if (envelope == null) return;
        try {
            UpdateManifest installed = UpdateManifest.read(envelope.getBytes(StandardCharsets.UTF_8), LyssnaConfig.UPDATE_KEY);
            if (!installed.version().equals(LyssnaConfig.VERSION)) return;
            release = installed;
            justUpdated = true;
        } catch (IOException error) {
            Log.w(TAG, "Could not read the installed update's notes", error);
        }
    }

    private static boolean waiting() {
        return release != null && release.newerThan(LyssnaConfig.VERSION);
    }

    private static void showBanner() {
        Activity activity = front.get();
        if (activity == null || !activity.getClass().getName().equals(HOME)) return;
        boolean wanted = justUpdated || waiting()
            && !release.version().equals(store(activity).getString("update_dismissed", null));
        if (wanted) UpdateBanner.show(activity, release.version(), justUpdated);
        else UpdateBanner.hide();
    }

    private static void move(Phase next) {
        phase = next;
        LyssnaPreferences.updateChanged();
        LyssnaMenu.updateChanged();
    }

    private static void fail(Phase next, String message) {
        MAIN.post(() -> {
            problem = message;
            move(next == Phase.IDLE && waiting() ? Phase.AVAILABLE : next);
            answered(R.string.lyssna_check_failed);
        });
    }

    private static void open(Intent intent) {
        Activity activity = front.get();
        if (activity == null) return;
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException error) {
            Log.w(TAG, "This device has no screen for " + intent.getAction(), error);
        }
    }

    private static void save(UpdateManifest wanted, File file) throws IOException {
        File folder = file.getParentFile();
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("No folder for the download");
        File part = new File(folder, file.getName() + ".part");
        try {
            URLConnection connection = connect(wanted.artifact());
            if (connection == null) throw new IOException("The update is gone");
            try (InputStream input = connection.getInputStream(); OutputStream output = new FileOutputStream(part)) {
                var buffer = new byte[65_536];
                long done = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (cancelled) throw new IOException("Cancelled");
                    done += count;
                    if (done > wanted.size()) throw new IOException("The download is too large");
                    output.write(buffer, 0, count);
                    int now = (int) (done * 100 / wanted.size());
                    MAIN.post(() -> {
                        if (now <= percent || phase != Phase.DOWNLOADING) return;
                        percent = now;
                        move(phase);
                    });
                }
            }
            if (!matches(part, wanted)) throw new IOException("The download does not match the signed release");
            if (!part.renameTo(file)) throw new IOException("The download could not be kept");
        } finally {
            part.delete();
        }
    }

    private static void commit(Context app, File file) throws IOException {
        PackageInstaller installer = app.getPackageManager().getPackageInstaller();
        var parameters = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        parameters.setAppPackageName(app.getPackageName());
        parameters.setSize(file.length());
        if (Build.VERSION.SDK_INT >= 31) {
            parameters.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }
        int id = installer.createSession(parameters);
        BroadcastReceiver result = null;
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (InputStream input = new FileInputStream(file);
                 OutputStream output = session.openWrite("lyssna", 0, file.length())) {
                input.transferTo(output);
                session.fsync(output);
            }
            result = listen(app);
            var intent = new Intent(INSTALLED).setPackage(app.getPackageName());
            // Android adds the result to this intent, so it has to stay mutable.
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            session.commit(PendingIntent.getBroadcast(app, id, intent, flags).getIntentSender());
        } catch (IOException | RuntimeException error) {
            if (result != null) app.unregisterReceiver(result);
            installer.abandonSession(id);
            throw error;
        }
    }

    private static BroadcastReceiver listen(Context app) {
        var receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent result) {
                int status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent ask = result.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (ask == null) return;
                    if (front.get() == null) question = ask;
                    else open(ask);
                    return;
                }
                app.unregisterReceiver(this);
                if (status == PackageInstaller.STATUS_SUCCESS) return;
                Log.w(TAG, "Android refused the update: " + status + " "
                    + result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
                fail(Phase.READY, status == PackageInstaller.STATUS_FAILURE_ABORTED ? ""
                    : status == PackageInstaller.STATUS_FAILURE_STORAGE ? "There isn’t enough free space to install the update."
                    : "Android couldn’t install the update.");
            }
        };
        var filter = new IntentFilter(INSTALLED);
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else app.registerReceiver(receiver, filter);
        return receiver;
    }

    private static byte[] fetch(String path, int limit) throws IOException {
        URLConnection connection = connect(path);
        if (connection == null) return null;
        try (InputStream input = connection.getInputStream()) {
            var body = new ByteArrayOutputStream();
            var buffer = new byte[16_384];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (body.size() + count > limit) throw new IOException(path + " is too large");
                body.write(buffer, 0, count);
            }
            return body.toByteArray();
        }
    }

    /** Null when the server has no such file. */
    private static URLConnection connect(String path) throws IOException {
        URLConnection connection = new URL(LyssnaConfig.UPDATES + "/" + path).openConnection();
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(30_000);
        if (connection instanceof HttpURLConnection http) {
            http.setInstanceFollowRedirects(false);
            http.setRequestProperty("User-Agent", "Lyssna-Android/" + LyssnaConfig.VERSION);
            int code = http.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_FOUND) return null;
            if (code != HttpURLConnection.HTTP_OK) throw new IOException("The update server answered " + code);
        }
        return connection;
    }

    private static File file(Context context, UpdateManifest wanted) {
        return new File(new File(context.getCacheDir(), "lyssna-update"), "Lyssna-" + wanted.version() + ".apk");
    }

    private static void clean(Context context) {
        WORK.execute(() -> {
            File[] files = new File(context.getCacheDir(), "lyssna-update").listFiles();
            if (files != null) for (File file : files) file.delete();
        });
    }

    private static boolean matches(File file, UpdateManifest wanted) throws IOException {
        if (file.length() != wanted.size()) return false;
        MessageDigest digest = sha256();
        try (InputStream input = new FileInputStream(file)) {
            var buffer = new byte[65_536];
            int count;
            while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        return hex(digest.digest()).equals(wanted.sha256());
    }

    private static String hash(byte[] bytes) {
        return hex(sha256().digest(bytes));
    }

    private static String hex(byte[] bytes) {
        var text = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) text.append(Character.forDigit(value >> 4 & 15, 16)).append(Character.forDigit(value & 15, 16));
        return text.toString();
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private static SharedPreferences store(Context context) {
        return context.getApplicationContext().getSharedPreferences("lyssna_lyrics", Context.MODE_PRIVATE);
    }
}
