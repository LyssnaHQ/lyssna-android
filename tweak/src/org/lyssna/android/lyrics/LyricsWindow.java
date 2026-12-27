package org.lyssna.android.lyrics;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

import java.lang.ref.WeakReference;

/** Fullscreen lyrics over the player. Spotify's own page shows an empty screen while it loads. Use from the main thread. */
final class LyricsWindow extends Dialog {
    private static final long LONGEST_LOAD_MS = 250;
    private static final long LONGEST_WAIT_MS = 800;
    private static final long FADE_MS = 230;
    private static final long LONGEST_LEAVE_MS = 600;
    private static LyricsWindow showing;
    private static WeakReference<Activity> host = new WeakReference<>(null);
    private static WeakReference<Activity> home = new WeakReference<>(null);

    private final Activity owner;
    private InAppLyrics.LyricsPane pane;
    private PlayerStage player;
    private Runnable after = () -> { };
    private boolean gone;
    private boolean entered;
    private boolean settled;
    private boolean homeHidden;
    private boolean leaving;
    private boolean leaveOnceOpen;
    private boolean ignoring;

    private LyricsWindow(Activity owner) {
        super(owner, android.R.style.Theme_Translucent_NoTitleBar);
        this.owner = owner;
    }

    /** Remembers the player's activity, which this window opens over. */
    static void watch(Context context) {
        Activity activity = activityOf(context);
        if (activity != null) host = new WeakReference<>(activity);
    }

    static void watchHome(Activity activity) {
        home = new WeakReference<>(activity);
    }

    /** The player lets Android see through it, so Spotify's home would go on drawing under the lyrics. */
    private static void showHome(boolean shown) {
        Activity activity = home.get();
        if (activity != null && !activity.isDestroyed()) activity.setVisible(shown);
    }

    static void setPlaying(boolean playing) {
        if (showing == null) return;
        ScreenSpeed.set(showing.getWindow(), playing);
        if (playing) ScreenSpeed.freeFromVideo(showing.owner);
    }

    static void forget(Activity closed) {
        if (showing != null && showing.owner == closed) showing.dismiss();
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
        return showing != null && !showing.leaving
            && (showing.settled || (showing.entered && showing.pane != null && showing.pane.placed()));
    }

    static Activity activityOf(Context context) {
        while (!(context instanceof Activity) && context instanceof ContextWrapper wrapper) {
            Context base = wrapper.getBaseContext();
            if (base == context) return null;
            context = base;
        }
        return context instanceof Activity activity ? activity : null;
    }

    static void drawBehindBars(Window window) {
        window.setDecorFitsSystemWindows(false);
        // The translucent theme leaves this out, and Android then paints the bars black.
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        window.setStatusBarContrastEnforced(false);
        window.setNavigationBarContrastEnforced(false);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window window = getWindow();
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        window.setWindowAnimations(0);
        drawBehindBars(window);
        ScreenSpeed.set(window, true);
        ScreenSpeed.freeFromVideo(owner);
        player = new PlayerStage(owner);
        pane = InAppLyrics.fullscreenPane(owner, player.places(), this::leave, this::enter, this::hideHome, this::finish);
        // Nearly clear rather than hidden, so the page draws before it fades in.
        pane.setAlpha(0.01f);
        setContentView(pane, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pane.postDelayed(() -> {
            if (!pane.ready()) enter();
        }, LONGEST_LOAD_MS);
        pane.postDelayed(this::enter, LONGEST_WAIT_MS);
    }

    /**
     * The second tap of a double tap lands on the page's own button, which would close the page while it is still
     * opening. Android's graphics driver can crash on that.
     */
    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) ignoring = !settled || leaving;
        return ignoring || super.dispatchTouchEvent(event);
    }

    @Override public void onBackPressed() {
        if (settled) leave();
        else leaveOnceOpen = true;
    }

    @Override public void dismiss() {
        if (showing == this) showing = null;
        leaving = true;
        homeHidden = false;
        showHome(true);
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
        homeHidden = false;
        showHome(true);
        this.after = after;
        if (pane.ready() && entered) {
            pane.leave(player.places());
            pane.postDelayed(this::finish, LONGEST_LEAVE_MS);
        } else {
            pane.animate().alpha(0).setDuration(FADE_MS).withEndAction(this::finish);
        }
        player.fadeIn(FADE_MS);
    }

    private void hideHome() {
        if (homeHidden || leaving || !entered) return;
        homeHidden = true;
        showHome(false);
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
        pane.postDelayed(() -> {
            settled = true;
            if (leaveOnceOpen) leave();
        }, FADE_MS);
        pane.postDelayed(this::hideHome, FADE_MS + 150);
    }
}
