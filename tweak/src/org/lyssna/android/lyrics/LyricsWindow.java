package org.lyssna.android.lyrics;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;

import java.lang.ref.WeakReference;

/** Fullscreen lyrics over the player. Spotify's own page shows an empty screen while it loads. Use from the main thread. */
final class LyricsWindow extends Dialog {
    private static final long LONGEST_LOAD_MS = 250;
    private static final long LONGEST_WAIT_MS = 800;
    private static final long FADE_MS = 230;
    private static final long LONGEST_LEAVE_MS = 600;
    private static LyricsWindow showing;
    private static WeakReference<Activity> host = new WeakReference<>(null);
    private static boolean watching;

    private final Activity owner;
    private InAppLyrics.LyricsPane pane;
    private PlayerStage player;
    private Runnable after = () -> { };
    private boolean gone;
    private boolean entered;
    private boolean settled;
    private boolean leaving;

    private LyricsWindow(Activity owner) {
        super(owner, android.R.style.Theme_Translucent_NoTitleBar);
        this.owner = owner;
    }

    /** Remembers the player's activity, which this window opens over. */
    static void watch(Context context) {
        Activity activity = activityOf(context);
        if (activity == null) return;
        host = new WeakReference<>(activity);
        if (watching) return;
        watching = true;
        activity.getApplication().registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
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
        Activity activity = host.get();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return false;
        if (showing == null) {
            showing = new LyricsWindow(activity);
            showing.show();
        }
        return true;
    }

    static Activity player() {
        return host.get();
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

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window window = getWindow();
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        window.setWindowAnimations(0);
        window.setDecorFitsSystemWindows(false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        player = new PlayerStage(owner);
        pane = InAppLyrics.fullscreenPane(owner, player.places(), this::leave, this::enter, this::finish);
        // Nearly clear rather than hidden, so the page draws before it fades in.
        pane.setAlpha(0.01f);
        setContentView(pane, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pane.postDelayed(() -> {
            if (!pane.ready()) enter();
        }, LONGEST_LOAD_MS);
        pane.postDelayed(this::enter, LONGEST_WAIT_MS);
    }

    @Override public void onBackPressed() {
        leave();
    }

    @Override public void dismiss() {
        if (showing == this) showing = null;
        if (player != null) player.show();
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
        this.after = after;
        if (pane.ready() && entered) {
            pane.leave(player.places());
            pane.postDelayed(this::finish, LONGEST_LEAVE_MS);
        } else {
            pane.animate().alpha(0).setDuration(FADE_MS).withEndAction(this::finish);
        }
        player.fadeIn(FADE_MS);
    }

    private void finish() {
        if (gone || !leaving) return;
        gone = true;
        player.show();
        // The player's own controls take over under the page's before it goes.
        pane.postOnAnimation(() -> pane.postOnAnimation(() -> {
            dismiss();
            after.run();
        }));
    }

    private void enter() {
        if (leaving) return;
        if (entered) {
            pane.enter();
            return;
        }
        entered = true;
        if (pane.placed()) {
            pane.setAlpha(1);
            player.hide();
            pane.enter();
        } else {
            pane.setBackgroundColor(0xff121212);
            pane.animate().alpha(1).setDuration(FADE_MS);
        }
        pane.postDelayed(() -> settled = true, FADE_MS);
    }
}
