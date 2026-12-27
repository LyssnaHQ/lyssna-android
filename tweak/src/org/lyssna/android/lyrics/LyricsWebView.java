package org.lyssna.android.lyrics;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.icu.text.Transliterator;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.ViewParent;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/** Hosts the packaged Lyssna desktop renderer at a local-only origin. */
final class LyricsWebView extends WebView {
    private static final String DOMAIN = "appassets.androidplatform.net";
    private static final String PREFIX = "/lyssna-web/";
    private static final String GUIDES = PREFIX + "guide/";
    private static final String UPDATE = PREFIX + "update/";
    private static final long WARM_MS = 1200;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final boolean compact;
    private final boolean settings;
    private BiConsumer<String, Long> player;
    private Runnable close;
    private Runnable gone = () -> { };
    private boolean ready;
    private boolean dead;
    private final Runnable sleepDetached = () -> {
        if (!dead && !isAttachedToWindow()) onPause();
    };
    private JSONObject song;
    private boolean hasTransport;
    private long lastPosition;
    private boolean lastPlaying;
    private long lastDuration;
    private long lastSampledAt;
    private String pendingPlaces;
    private int pendingWidth;
    private String controls = "{}";

    LyricsWebView(Context context, String mode, BiConsumer<String, Long> player, Runnable close) {
        super(context);
        compact = "npv".equals(mode);
        settings = "settings".equals(mode);
        connect(player, close);
        LyssnaPreferences.watch(this);
        setBackgroundColor(Color.TRANSPARENT);
        setVerticalScrollBarEnabled(false);
        getSettings().setJavaScriptEnabled(true);
        getSettings().setDomStorageEnabled(true);
        getSettings().setAllowFileAccess(false);
        getSettings().setAllowContentAccess(false);

        setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true;
            }

            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String path = uri.getPath();
                if ("https".equals(uri.getScheme()) && DOMAIN.equals(uri.getHost()) && path != null
                    && path.startsWith(PREFIX) && !path.contains("..")) {
                    if (path.equals(GUIDES + "capitals") || path.equals(GUIDES + "syllables")) {
                        return guide(path.substring(GUIDES.length()));
                    }
                    if (path.startsWith(UPDATE)) {
                        byte[] image = LyssnaUpdates.image(path.substring(UPDATE.length()));
                        return image == null ? emptyResponse()
                            : new WebResourceResponse("image/webp", null, new ByteArrayInputStream(image));
                    }
                    try {
                        String asset = path.substring(1);
                        String type = asset.endsWith(".html") ? "text/html"
                            : asset.endsWith(".js") ? "application/javascript"
                            : asset.endsWith(".css") ? "text/css"
                            : asset.endsWith(".woff2") ? "font/woff2" : "font/woff";
                        return new WebResourceResponse(type, "UTF-8", getContext().getAssets().open(asset));
                    } catch (IOException ignored) {
                        return emptyResponse();
                    }
                }
                if (!request.isForMainFrame() && "https".equals(uri.getScheme())
                    && ("cdn.discordapp.com".equals(uri.getHost()) || "api.lyssna.org".equals(uri.getHost())
                        || "i.scdn.co".equals(uri.getHost()))) {
                    return null;
                }
                return emptyResponse();
            }

            @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                // Answering false would close the whole app.
                dead = true;
                ready = false;
                if (!FullscreenPage.discard(LyricsWebView.this)) main.post(gone);
                return true;
            }
        });
        addJavascriptInterface(new Native(), "LyssnaAndroid");
        loadUrl("https://" + DOMAIN + PREFIX + "index.html?mode=" + mode);
    }

    /** A word list the renderer needs, fetched here as the API does not answer other sites' pages. */
    private static WebResourceResponse guide(String name) {
        try {
            var connection = (HttpURLConnection) new URL("https://api.lyssna.org/v1/" + name + "/en").openConnection();
            connection.setConnectTimeout(8_000);
            connection.setReadTimeout(8_000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", "Lyssna-Android/0.1");
            if (connection.getResponseCode() == HttpURLConnection.HTTP_OK) {
                String tag = connection.getHeaderField("ETag");
                return new WebResourceResponse("application/json", "UTF-8", 200, "OK",
                    Map.of("ETag", tag == null ? "" : tag), connection.getInputStream());
            }
            connection.disconnect();
        } catch (IOException ignored) {
            // The renderer keeps its last copy and asks again later.
        }
        return new WebResourceResponse("text/plain", "UTF-8", 502, "Unavailable", Map.of(),
            new ByteArrayInputStream(new byte[0]));
    }

    private static WebResourceResponse emptyResponse() {
        return new WebResourceResponse("text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]));
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (compact) {
            ViewParent parent = getParent();
            if (parent != null) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                    parent.requestDisallowInterceptTouchEvent(true);
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    parent.requestDisallowInterceptTouchEvent(false);
                }
            }
        }
        return super.onTouchEvent(event);
    }

    void connect(BiConsumer<String, Long> player, Runnable close) {
        this.player = player;
        this.close = close;
    }

    /** Runs when Android has stopped the page, which then has to be replaced. */
    void whenGone(Runnable action) {
        gone = action;
    }

    boolean dead() {
        return dead;
    }

    @Override protected void onAttachedToWindow() {
        main.removeCallbacks(sleepDetached);
        super.onAttachedToWindow();
    }

    @Override public void destroy() {
        dead = true;
        ready = false;
        main.removeCallbacks(sleepDetached);
        LyssnaPreferences.unwatch(this);
        super.destroy();
    }

    /** Lets a detached preloaded page finish mounting, decoding artwork and compiling WebGL before sleeping. */
    private void warmDetached() {
        if (dead || isAttachedToWindow()) return;
        main.removeCallbacks(sleepDetached);
        onResume();
        main.postDelayed(sleepDetached, WARM_MS);
    }

    void sleepDetached() {
        main.removeCallbacks(sleepDetached);
        if (!dead) onPause();
    }

    boolean ready() {
        return ready;
    }

    JSONObject song() {
        return song;
    }

    /** Starts a page that was waiting out of sight at the current line, as a new page would. */
    void open() {
        if (ready && hasTransport) send("lyssnaOpen", transportJson());
    }

    /** Snaps and places in one JS call so opening takes a single renderer round-trip. */
    void openAndPlace(String places, int width) {
        if (ready && hasTransport && places != null) {
            pendingPlaces = null;
            float widthDp = width / getResources().getDisplayMetrics().density;
            evaluateJavascript("window.lyssnaOpen?.(" + transportJson() + ");window.lyssnaPlace?.(" + places + "," + widthDp + ")", null);
            return;
        }
        open();
        if (places != null) place(places, width);
    }

    /** Lays the page out over the player and reports the player command "placed", ready for enter(). */
    void place(String places, int width) {
        if (ready) {
            pendingPlaces = null;
            send("lyssnaPlace", places + "," + width / getResources().getDisplayMetrics().density);
        } else {
            pendingPlaces = places;
            pendingWidth = width;
        }
    }

    void clearPendingPlace() {
        pendingPlaces = null;
    }

    void enter() {
        if (ready) send("lyssnaEnter", "");
    }

    /** Reports the player command "left" once the page has faded away. */
    void leave(String places) {
        if (ready) send("lyssnaLeave", places);
    }

    void setSong(JSONObject song) {
        if (song == this.song || this.song != null && song.toString().equals(this.song.toString())) return;
        this.song = song;
        if (ready) {
            if (!isAttachedToWindow()) warmDetached();
            send("lyssnaSong", song.toString());
        }
    }

    void setPlayback(long position, boolean playing, long duration) {
        setPlayback(position, playing, duration, SystemClock.elapsedRealtime());
    }

    void setPlayback(long position, boolean playing, long duration, long sampledAt) {
        if (hasTransport && !playing && !lastPlaying && position == lastPosition && duration == lastDuration) return;
        recordPlayback(position, playing, duration, sampledAt);
        if (ready) send("lyssnaTransport", transportJson());
    }

    /** Stores the latest native sample without queueing a separate JS call (used right before open()). */
    void recordPlayback(long position, boolean playing, long duration, long sampledAt) {
        hasTransport = true;
        lastPosition = position;
        lastPlaying = playing;
        lastDuration = duration;
        lastSampledAt = sampledAt;
    }

    private String transportJson() {
        long nowElapsed = SystemClock.elapsedRealtime();
        long nowWall = System.currentTimeMillis();
        long extrapolated = lastPosition;
        if (lastPlaying && lastSampledAt > 0) {
            extrapolated += Math.max(0, nowElapsed - lastSampledAt);
            if (lastDuration > 0 && extrapolated > lastDuration) extrapolated = lastDuration;
        }
        return "{\"position\":" + extrapolated + ",\"playing\":" + lastPlaying
            + ",\"duration\":" + lastDuration + ",\"at\":" + nowWall + "}";
    }

    void setControls(String next) {
        if (next.equals(controls)) return;
        controls = next;
        if (ready) send("lyssnaControls", controls);
    }

    /** Runs once the page's current content can be drawn. */
    void whenDrawn(Runnable action) {
        if (!ready) return;
        postVisualStateCallback(0, new VisualStateCallback() {
            @Override public void onComplete(long request) {
                if (!isAttachedToWindow()) return;
                // The page is only ready to be drawn, and its first drawing can take 100 ms. A fade started now would lose that time.
                getViewTreeObserver().registerFrameCommitCallback(() -> main.post(action));
                invalidate();
            }
        });
    }

    void updateChanged() {
        if (ready) send("lyssnaUpdate", LyssnaUpdates.state(getContext()));
    }

    void accountChanged() {
        if (ready && settings) send("lyssnaAccount", LyssnaAccount.state(getContext()));
    }

    void preferencesChanged() {
        if (ready) send("lyssnaPreferences", LyssnaPreferences.read(getContext()).toString());
    }

    void call(String function, List<String> arguments) {
        StringBuilder list = new StringBuilder();
        for (String argument : arguments) list.append(list.length() == 0 ? "" : ",").append(JSONObject.quote(argument));
        evaluateJavascript("window." + function + "?.(" + list + ")", null);
    }

    private void send(String function, String json) {
        evaluateJavascript("window." + function + "?.(" + json + ")", null);
    }

    public final class Native {
        @JavascriptInterface public void ready() {
            main.post(() -> {
                if (dead) return;
                ready = true;
                if (song != null) send("lyssnaSong", song.toString());
                if (hasTransport) send("lyssnaTransport", transportJson());
                if (!"{}".equals(controls)) send("lyssnaControls", controls);
                if (pendingPlaces != null && isAttachedToWindow()) {
                    String places = pendingPlaces;
                    int width = pendingWidth;
                    pendingPlaces = null;
                    send("lyssnaPlace", places + "," + width / getResources().getDisplayMetrics().density);
                }
                if (!isAttachedToWindow()) {
                    if (song != null) warmDetached();
                    else onPause();
                }
            });
        }

        @JavascriptInterface public void player(String command, long value) {
            main.post(() -> player.accept(command, value));
        }

        @JavascriptInterface public void close() {
            main.post(() -> close.run());
        }

        @JavascriptInterface public String preferences() {
            try {
                return new JSONObject().put("saved", LyssnaPreferences.read(getContext()))
                    .putOpt("song", InAppLyrics.currentSong()).toString();
            } catch (JSONException error) {
                return "{}";
            }
        }

        @JavascriptInterface public void changePreferences(String patch) {
            // The settings screen shows its own changes at once. Hearing back would undo a drag's later steps.
            main.post(() -> LyssnaPreferences.change(getContext(), patch, settings ? LyricsWebView.this : null));
        }

        @JavascriptInterface public void resetPreferences() {
            main.post(() -> LyssnaPreferences.reset(getContext()));
        }

        /** Runs an account command. The page hears back through lyssnaAccount. */
        @JavascriptInterface public void account(String command) {
            main.post(() -> {
                LyssnaAccount.command(getContext(), command);
                accountChanged();
            });
        }

        /** Runs an update command. The page hears back through lyssnaUpdate. */
        @JavascriptInterface public void update(String command) {
            main.post(() -> {
                switch (command) {
                    case "state" -> updateChanged();
                    case "check" -> LyssnaUpdates.check(getContext());
                    case "download" -> LyssnaUpdates.download(getContext());
                    case "cancel" -> LyssnaUpdates.cancel();
                    case "install" -> LyssnaUpdates.install(getContext());
                    case "dismiss" -> LyssnaUpdates.dismiss(getContext());
                    case "show" -> UpdateSheet.open(getContext());
                    default -> { }
                }
            });
        }

        @JavascriptInterface public void openSettings() {
            main.post(() -> LyssnaSettingsActivity.open(getContext()));
        }

        @JavascriptInterface public void importSettings() {
            main.post(() -> {
                if (getContext() instanceof LyssnaSettingsActivity activity) activity.importSettings();
            });
        }

        @JavascriptInterface public void exportSettings(String json) {
            main.post(() -> {
                if (getContext() instanceof LyssnaSettingsActivity activity) activity.exportSettings(json);
            });
        }

        @JavascriptInterface public void clearCache() {
            LyssnaPreferences.clearCache();
        }

        @JavascriptInterface public String transliterate(String json) {
            try {
                var texts = new JSONArray(json);
                var latin = Transliterator.getInstance("Any-Latin");
                var result = new JSONArray();
                for (int index = 0; index < texts.length(); index++) {
                    result.put(latin.transliterate(texts.getString(index)));
                }
                return result.toString();
            } catch (JSONException | IllegalArgumentException error) {
                return "[]";
            }
        }

        @JavascriptInterface public void openLink(String url) {
            Uri uri = Uri.parse(url);
            if (!"https".equals(uri.getScheme())
                || (!"lyssna.org".equals(uri.getHost()) && !"lrc.red".equals(uri.getHost()))) return;
            main.post(() -> {
                try {
                    getContext().startActivity(new Intent(Intent.ACTION_VIEW, uri)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (ActivityNotFoundException ignored) {
                    // The lyrics remain readable on devices with no browser.
                }
            });
        }
    }
}
