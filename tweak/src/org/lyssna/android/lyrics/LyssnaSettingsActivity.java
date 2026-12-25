package org.lyssna.android.lyrics;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Insets;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.window.OnBackInvokedDispatcher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Shows Lyssna's settings, opened from the lyrics screen or the launcher icon's menu. */
public final class LyssnaSettingsActivity extends Activity {
    private static final int IMPORT = 1;
    private static final int EXPORT = 2;
    private static final int MAX_IMPORT = 16 * 1024 * 1024;
    private static boolean shortcutAdded;
    private LyricsWebView view;
    private InAppLyrics.SongFeed feed;
    private String export;

    static void open(Context context) {
        context.startActivity(new Intent(context, LyssnaSettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** Keeps settings reachable after the Now Playing lyrics card is hidden. */
    static void addShortcut(Context context) {
        if (shortcutAdded) return;
        shortcutAdded = true;
        ShortcutManager shortcuts = context.getSystemService(ShortcutManager.class);
        if (shortcuts == null) return;
        try {
            var intent = new Intent(Intent.ACTION_VIEW).setClass(context, LyssnaSettingsActivity.class);
            shortcuts.pushDynamicShortcut(new ShortcutInfo.Builder(context, "lyssna_settings")
                .setShortLabel("Lyssna Settings")
                .setIcon(Icon.createWithResource(context, context.getApplicationInfo().icon))
                .setIntent(intent)
                .build());
        } catch (IllegalArgumentException | IllegalStateException error) {
            android.util.Log.w("LyssnaLyrics", "Could not add the settings shortcut", error);
        }
    }

    @Override protected void onCreate(Bundle state) {
        setTheme(android.R.style.Theme_Material_NoActionBar);
        super.onCreate(state);
        if (state != null) export = state.getString("export");
        var content = new FrameLayout(this);
        content.setBackgroundColor(0xff121212);
        content.setOnApplyWindowInsetsListener((target, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                | WindowInsets.Type.ime());
            target.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
        });
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(0);
        getWindow().setNavigationBarColor(0);
        view = new LyricsWebView(this, "settings", (command, value) -> {}, this::finish);
        view.whenGone(this::recreate);
        feed = new InAppLyrics.SongFeed(view);
        content.addView(view, new FrameLayout.LayoutParams(-1, -1));
        setContentView(content);
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
        }
    }

    @Override protected void onStart() {
        super.onStart();
        feed.start();
    }

    @Override protected void onStop() {
        feed.stop();
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("export", export);
    }

    @Override protected void onDestroy() {
        view.destroy();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        goBack();
    }

    private void goBack() {
        if (view.canGoBack()) view.goBack();
        else finish();
    }

    void importSettings() {
        // Some file managers do not tag .lyssna.json files as JSON.
        pick(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IMPORT);
    }

    void exportSettings(String json) {
        export = json;
        pick(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json").putExtra(Intent.EXTRA_TITLE, "lyssna-settings.lyssna.json"), EXPORT);
    }

    private void pick(Intent intent, int request) {
        try {
            startActivityForResult(intent, request);
        } catch (ActivityNotFoundException error) {
            finished(request, "", "No app on this device can open files.");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        Uri uri = result == RESULT_OK && data != null ? data.getData() : null;
        String text = export;
        if (request == EXPORT) export = null;
        if (uri == null || (request != IMPORT && request != EXPORT)) return;
        new Thread(() -> {
            String loaded = "";
            String problem = null;
            try {
                if (request == IMPORT) loaded = readFile(uri);
                else writeFile(uri, text);
            } catch (IOException | SecurityException error) {
                android.util.Log.w("LyssnaLyrics", "Could not transfer the settings file", error);
                problem = request == IMPORT ? "This file could not be read." : "The file could not be saved.";
            }
            String contents = loaded;
            String notice = problem;
            runOnUiThread(() -> finished(request, contents, notice));
        }, "Lyssna settings file").start();
    }

    private void finished(int request, String text, String problem) {
        if (isDestroyed()) return;
        if (request == IMPORT) view.call("lyssnaImport", problem == null ? List.of(text) : List.of("", problem));
        else view.call("lyssnaExported", List.of(problem == null ? "Settings exported." : problem));
    }

    private String readFile(Uri uri) throws IOException {
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("The file has no contents");
            var body = new ByteArrayOutputStream();
            var buffer = new byte[16384];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (body.size() + count > MAX_IMPORT) throw new IOException("The settings file is too large");
                body.write(buffer, 0, count);
            }
            return new String(body.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private void writeFile(Uri uri, String text) throws IOException {
        if (text == null) throw new IOException("There are no settings to save");
        try (OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
            if (output == null) throw new IOException("The file cannot be written");
            output.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }
}
