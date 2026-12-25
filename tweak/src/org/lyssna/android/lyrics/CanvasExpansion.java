package org.lyssna.android.lyrics;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.Insets;
import android.media.AudioManager;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.Toast;
import android.widget.VideoView;

import java.lang.reflect.Field;

/** Opens the Canvas video already bound to the Now Playing artwork. */
public final class CanvasExpansion {
    private static Dialog showing;
    private static Activity owner;

    private CanvasExpansion() {}

    static void forget(Activity activity) {
        if (showing != null && owner == activity) showing.dismiss();
    }

    public static void bind(View surface, Object holder) {
        Uri uri = canvasUri(holder);
        if (uri == null || !LyssnaPreferences.expandsCanvas(surface.getContext())) {
            surface.setOnClickListener(null);
            surface.setClickable(false);
            return;
        }
        surface.setContentDescription("Expand Canvas");
        surface.setOnClickListener(view -> open(view.getContext(), uri));
    }

    private static Uri canvasUri(Object holder) {
        try {
            Field model = holder.getClass().getDeclaredField("q1");
            model.setAccessible(true);
            Object canvas = model.get(holder);
            if (canvas == null) return null;
            Field url = canvas.getClass().getDeclaredField("b");
            url.setAccessible(true);
            String value = (String) url.get(canvas);
            if (value == null || value.isBlank()) return null;
            Uri uri = Uri.parse(value);
            String host = uri.getHost();
            return "https".equalsIgnoreCase(uri.getScheme())
                && ("canvaz.scdn.co".equalsIgnoreCase(host) || "video-fa.scdn.co".equalsIgnoreCase(host))
                ? uri : null;
        } catch (ReflectiveOperationException error) {
            return null;
        }
    }

    private static void open(Context context, Uri uri) {
        while (context instanceof ContextWrapper wrapper && !(context instanceof Activity)) {
            Context base = wrapper.getBaseContext();
            if (base == context) return;
            context = base;
        }
        if (showing != null || !(context instanceof Activity activity) || activity.isFinishing() || activity.isDestroyed()) return;

        Dialog dialog = new Dialog(activity, android.R.style.Theme_Material_NoActionBar);
        var content = new FrameLayout(activity);
        content.setBackgroundColor(Color.BLACK);
        var video = new VideoView(activity);
        video.setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE);
        content.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));

        int size = Math.round(48 * activity.getResources().getDisplayMetrics().density);
        int margin = Math.round(12 * activity.getResources().getDisplayMetrics().density);
        var close = new ImageButton(activity);
        close.setImageResource(android.R.drawable.ic_menu_close_clear_cancel);
        close.setContentDescription("Close Canvas");
        close.setOnClickListener(view -> dialog.dismiss());
        var closeLayout = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.END);
        closeLayout.setMargins(margin, margin, margin, margin);
        content.addView(close, closeLayout);
        content.setOnApplyWindowInsetsListener((target, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            closeLayout.setMargins(margin, margin + bars.top, margin + bars.right, margin);
            close.setLayoutParams(closeLayout);
            return WindowInsets.CONSUMED;
        });

        dialog.setContentView(content);
        dialog.setOnDismissListener(dismissed -> {
            showing = null;
            owner = null;
            video.stopPlayback();
        });
        video.setOnPreparedListener(player -> {
            player.setLooping(true);
            player.setVolume(0f, 0f);
            video.start();
        });
        video.setOnErrorListener((player, what, extra) -> {
            dialog.dismiss();
            Toast.makeText(activity, "Couldn’t open Canvas", Toast.LENGTH_SHORT).show();
            return true;
        });
        dialog.show();
        showing = dialog;
        owner = activity;
        Window window = dialog.getWindow();
        if (window != null) window.setLayout(-1, -1);
        video.setVideoURI(uri);
    }
}
