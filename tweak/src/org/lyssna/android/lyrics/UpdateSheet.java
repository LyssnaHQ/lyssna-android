package org.lyssna.android.lyrics;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.os.Bundle;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

import java.util.List;

/** What a release changes, over the current screen. Use from the main thread. */
final class UpdateSheet extends Dialog {
    private static UpdateSheet showing;
    private final Activity owner;
    private LyricsWebView page;

    private UpdateSheet(Activity owner) {
        super(owner, android.R.style.Theme_Translucent_NoTitleBar);
        this.owner = owner;
    }

    static void open(Context context) {
        Activity activity = LyricsWindow.activityOf(context);
        if (activity == null || activity.isFinishing() || LyssnaUpdates.release() == null) return;
        if (showing != null && showing.isShowing() && showing.owner == activity) return;
        showing = new UpdateSheet(activity);
        showing.show();
    }

    static void forget(Activity activity) {
        if (showing != null && showing.owner == activity) showing.dismiss();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window window = getWindow();
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        window.setWindowAnimations(0);
        window.setDecorFitsSystemWindows(false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(0.6f);
        page = new LyricsWebView(owner, "update", (command, value) -> { }, this::dismiss);
        page.whenGone(this::dismiss);
        setContentView(page, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setOnDismissListener(closed -> {
            if (showing == this) showing = null;
            page.destroy();
        });
    }

    @Override public void onBackPressed() {
        if (page.ready()) page.call("lyssnaClose", List.of());
        else dismiss();
    }
}
