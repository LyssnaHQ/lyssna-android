package org.lyssna.android.lyrics;

import android.app.Activity;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;

/** A looping cover video otherwise slows the whole screen, and the lyrics over it, to its own 24 frames a second. */
final class ScreenSpeed {
    private ScreenSpeed() {
    }

    static void set(Activity activity, boolean full) {
        if (activity != null && !activity.isDestroyed()) set(activity.getWindow(), full);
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
