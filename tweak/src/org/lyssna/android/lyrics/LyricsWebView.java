package org.lyssna.android.lyrics;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.ViewParent;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.function.BiConsumer;

/** Hosts the packaged Lyssna desktop renderer at a local-only origin. */
final class LyricsWebView extends WebView {
    private static final String DOMAIN = "appassets.androidplatform.net";
    private static final String PREFIX = "/lyssna-web/";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final boolean fullscreen;
    private boolean ready;
    private JSONObject song;
    private String transport = "{}";

    LyricsWebView(Context context, boolean fullscreen, BiConsumer<String, Long> player, Runnable close) {
        super(context);
        this.fullscreen = fullscreen;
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
        });
        addJavascriptInterface(new Native(player, close), "LyssnaAndroid");
        loadUrl("https://" + DOMAIN + PREFIX + "index.html?mode=" + (fullscreen ? "fullscreen" : "npv"));
    }

    private static WebResourceResponse emptyResponse() {
        return new WebResourceResponse("text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]));
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!fullscreen) {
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

    void setSong(JSONObject song) {
        this.song = song;
        if (ready) send("lyssnaSong", song.toString());
    }

    void setPlayback(long position, boolean playing, long duration) {
        String next = "{\"position\":" + position + ",\"playing\":" + playing + ",\"duration\":" + duration + "}";
        if (next.equals(transport)) return;
        transport = next;
        if (ready) send("lyssnaTransport", transport);
    }

    private void send(String function, String json) {
        evaluateJavascript("window." + function + "?.(" + json + ")", null);
    }

    public final class Native {
        private final BiConsumer<String, Long> player;
        private final Runnable close;

        Native(BiConsumer<String, Long> player, Runnable close) {
            this.player = player;
            this.close = close;
        }

        @JavascriptInterface public void ready() {
            main.post(() -> {
                ready = true;
                if (song != null) send("lyssnaSong", song.toString());
                if (!"{}".equals(transport)) send("lyssnaTransport", transport);
            });
        }

        @JavascriptInterface public void player(String command, long value) {
            main.post(() -> player.accept(command, value));
        }

        @JavascriptInterface public void close() {
            main.post(close);
        }

        @JavascriptInterface public void openLink(String url) {
            Uri uri = Uri.parse(url);
            if (!"https".equals(uri.getScheme())
                || (!"lyssna.org".equals(uri.getHost()) && !"lrc.red".equals(uri.getHost()))) return;
            main.post(() -> {
                try {
                    getContext().startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (ActivityNotFoundException ignored) {
                    // The lyrics remain readable on devices with no browser.
                }
            });
        }
    }
}
