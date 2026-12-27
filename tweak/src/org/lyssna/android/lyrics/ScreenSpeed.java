package org.lyssna.android.lyrics;

import android.app.Activity;
import android.view.Display;
import android.view.Surface;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

/** A looping cover video otherwise slows the whole screen, and the lyrics over it, to its own 24 frames a second. */
final class ScreenSpeed {
    private ScreenSpeed() {
    }

    static void set(Activity activity, boolean full) {
        if (activity == null || activity.isDestroyed()) return;
        set(activity.getWindow(), full);
        if (full) freeFromVideo(activity);
    }

    /**
     * Android can let a video's speed win over the one a window asks for, even while the window covers the video.
     * Spotify's video player asks again with each video, so call this for as long as lyrics play.
     */
    static void freeFromVideo(Activity player) {
        if (player != null && !player.isDestroyed()) freeFromVideo(player.getWindow().getDecorView());
    }

    private static void freeFromVideo(View view) {
        if (view instanceof SurfaceView video) {
            Surface surface = video.getHolder().getSurface();
            if (surface == null || !surface.isValid()) return;
            try {
                surface.setFrameRate(0, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
            } catch (IllegalStateException released) {
                // The video closed in the meantime, and took its request with it.
            }
        } else if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) freeFromVideo(group.getChildAt(i));
        }
    }

    static void set(Window window, boolean full) {
        WindowManager.LayoutParams layout = window.getAttributes();
        float wanted = full ? fastest(window.getWindowManager().getDefaultDisplay()) : 0;
        if (layout.preferredRefreshRate == wanted) return;
        layout.preferredRefreshRate = wanted;
        window.setAttributes(layout);
    }

    private static float fastest(Display display) {
        Display.Mode current = display.getMode();
        float fastest = current.getRefreshRate();
        for (Display.Mode mode : display.getSupportedModes()) {
            if (mode.getPhysicalWidth() == current.getPhysicalWidth() && mode.getPhysicalHeight() == current.getPhysicalHeight()) {
                fastest = Math.max(fastest, mode.getRefreshRate());
            }
        }
        return fastest;
    }
}
