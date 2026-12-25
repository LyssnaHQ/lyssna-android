package org.lyssna.android.lyrics;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.PathInterpolator;

import java.lang.ref.WeakReference;

/** Fullscreen lyrics over the player. Spotify's own page shows an empty screen while it loads. Use from the main thread. */
final class LyricsWindow extends Dialog {
    private static final String HOST_PAGE = "com.spotify.tome.pageactivity.PageActivity";
    private static final long LONGEST_WAIT_MS = 250;
    private static LyricsWindow showing;
    private static WeakReference<Activity> player = new WeakReference<>(null);
    private static boolean watching;

    private final Activity owner;
    private View pane;
    private boolean entered;
    private boolean settled;
    private boolean leaving;

    private LyricsWindow(Activity owner) {
        super(owner, android.R.style.Theme_Translucent_NoTitleBar);
        this.owner = owner;
    }

    /** Remembers the player's activity, and opens this window in place of Spotify's lyrics page from then on. */
    static void watch(Context context) {
        Activity activity = activityOf(context);
        if (activity == null) return;
        player = new WeakReference<>(activity);
        if (watching) return;
        watching = true;
        activity.getApplication().registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityPreCreated(Activity page, Bundle state) {
                if (!HOST_PAGE.equals(page.getClass().getName()) || !isLyrics(page.getIntent())) return;
                if (!open()) return;
                page.finish();
                page.overridePendingTransition(0, 0);
            }

            @Override public void onActivityDestroyed(Activity destroyed) {
                if (showing != null && showing.owner == destroyed) showing.dismiss();
            }

            @Override public void onActivityCreated(Activity created, Bundle state) { }
            @Override public void onActivityStarted(Activity started) { }
            @Override public void onActivityResumed(Activity resumed) { }
            @Override public void onActivityPaused(Activity paused) { }
            @Override public void onActivityStopped(Activity stopped) { }
            @Override public void onActivitySaveInstanceState(Activity saved, Bundle state) { }
        });
    }

    static boolean open() {
        Activity activity = player.get();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return false;
        if (showing == null) {
            showing = new LyricsWindow(activity);
            showing.show();
        }
        return true;
    }

    static Activity player() {
        return player.get();
    }

    /** Whether lyrics fill the screen, so nothing under them is worth drawing. */
    static boolean coversPlayer() {
        return showing != null && showing.settled && !showing.leaving;
    }

    static Activity activityOf(Context context) {
        while (!(context instanceof Activity) && context instanceof ContextWrapper wrapper) {
            Context base = wrapper.getBaseContext();
            if (base == context) return null;
            context = base;
        }
        return context instanceof Activity activity ? activity : null;
    }

    private static boolean isLyrics(Intent intent) {
        Bundle extras = intent == null ? null : intent.getExtras();
        if (extras == null) return false;
        extras.setClassLoader(LyricsWindow.class.getClassLoader());
        for (String key : extras.keySet()) {
            Object value = extras.get(key);
            android.util.Log.i("LyssnaLyrics", "page " + key + " = " + (value == null ? null : value.getClass().getName() + " " + value));
        }
        return false;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window window = getWindow();
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        window.setWindowAnimations(0);
        window.setDecorFitsSystemWindows(false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        pane = InAppLyrics.fullscreenPane(owner, this::leave, this::enter);
        // Nearly clear rather than hidden, so the page draws before it slides in.
        pane.setAlpha(0.01f);
        setContentView(pane, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pane.postDelayed(this::enter, LONGEST_WAIT_MS);
    }

    @Override public void onBackPressed() {
        leave();
    }

    @Override public void dismiss() {
        if (showing == this) showing = null;
        super.dismiss();
    }

    void leave() {
        leave(() -> { });
    }

    static void leaveThen(Runnable after) {
        if (showing != null) showing.leave(after);
    }

    private void leave(Runnable after) {
        if (leaving) return;
        leaving = true;
        pane.animate().translationY(pane.getHeight()).setDuration(230)
            .setInterpolator(new PathInterpolator(0.4f, 0f, 1f, 1f))
            .withEndAction(() -> {
                dismiss();
                after.run();
            });
    }

    private void enter() {
        if (entered || leaving) return;
        entered = true;
        pane.setTranslationY(pane.getHeight());
        pane.setAlpha(1);
        pane.animate().translationY(0).setDuration(300)
            .setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f)).withEndAction(() -> settled = true);
    }
}
