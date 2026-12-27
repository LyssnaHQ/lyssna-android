package org.lyssna.android.lyrics;

import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.MutableContextWrapper;
import android.content.res.Configuration;
import android.view.View;

import org.json.JSONObject;

import java.util.function.BiConsumer;

/** Keeps one fullscreen page loaded with the playing song, so opening it never waits for the renderer. Use from the main thread. */
final class FullscreenPage {
    private static LyricsWebView waiting;
    private static int open;
    private static boolean watchingMemory;

    private FullscreenPage() {
    }

    static void prepare(View card, JSONObject song) {
        if (open > 0) return;
        if (waiting == null) {
            Context app = card.getContext().getApplicationContext();
            watchMemory(app);
            waiting = create(app);
            View window = card.getRootView();
            waiting.measure(View.MeasureSpec.makeMeasureSpec(window.getWidth(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(window.getHeight(), View.MeasureSpec.EXACTLY));
            waiting.layout(0, 0, window.getWidth(), window.getHeight());
        }
        waiting.setSong(song);
    }

    static LyricsWebView take(Context context, BiConsumer<String, Long> player, Runnable close) {
        open++;
        LyricsWebView view = waiting != null ? waiting : create(context.getApplicationContext());
        waiting = null;
        ((MutableContextWrapper) view.getContext()).setBaseContext(context);
        view.connect(player, close);
        return view;
    }

    static void giveBack(LyricsWebView view) {
        open--;
        view.whenGone(() -> { });
        if (waiting != null || view.dead()) {
            view.destroy();
            return;
        }
        ((MutableContextWrapper) view.getContext()).setBaseContext(view.getContext().getApplicationContext());
        view.connect((command, value) -> { }, () -> { });
        view.clearPendingPlace();
        view.sleepDetached();
        waiting = view;
    }

    /** Whether this was the waiting page, which can be dropped and loaded again later. */
    static boolean discard(LyricsWebView view) {
        if (view != waiting) return false;
        waiting = null;
        view.destroy();
        return true;
    }

    private static LyricsWebView create(Context app) {
        return new LyricsWebView(new MutableContextWrapper(app), "fullscreen", (command, value) -> { }, () -> { });
    }

    private static void watchMemory(Context app) {
        if (watchingMemory) return;
        watchingMemory = true;
        app.registerComponentCallbacks(new ComponentCallbacks2() {
            @Override public void onTrimMemory(int level) {
                if (level >= TRIM_MEMORY_BACKGROUND && waiting != null) discard(waiting);
            }

            @Override public void onConfigurationChanged(Configuration configuration) {
            }

            @Override public void onLowMemory() {
                if (waiting != null) discard(waiting);
            }
        });
    }
}
