package org.lyssna.android.lyrics;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/** The listener's choices, saved as the JSON the settings screen writes. Use from the main thread. */
final class LyssnaPreferences {
    private static final String KEY = "settings";
    private static final Set<LyricsWebView> VIEWS = Collections.newSetFromMap(new WeakHashMap<>());
    private static volatile JSONObject values;
    private static volatile int cacheRound;

    private LyssnaPreferences() {
    }

    static JSONObject read(Context context) {
        JSONObject current = values;
        if (current == null) {
            current = parse(store(context).getString(KEY, "{}"));
            values = current;
        }
        return current;
    }

    /** Saves a page's change, given as a JSON merge patch, as the page may not know every saved setting. */
    static void change(Context context, String patch, LyricsWebView from) {
        try {
            save(context, SettingsSync.patched(read(context), new JSONObject(patch)), from);
            LyssnaAccount.settingsChanged();
        } catch (JSONException error) {
            android.util.Log.w("LyssnaLyrics", "Could not save the settings", error);
        }
    }

    static void replace(Context context, JSONObject next) {
        save(context, next, null);
    }

    static void reset(Context context) {
        LyssnaAccount.stopSync(context);
        save(context, new JSONObject(), null);
    }

    private static void save(Context context, JSONObject next, LyricsWebView from) {
        values = next;
        store(context).edit().putString(KEY, next.toString()).apply();
        for (LyricsWebView view : VIEWS) if (view != from) view.preferencesChanged();
    }

    static void accountChanged() {
        for (LyricsWebView view : VIEWS) view.accountChanged();
    }

    static void updateChanged() {
        for (LyricsWebView view : VIEWS) view.updateChanged();
    }

    static void watch(LyricsWebView view) {
        VIEWS.add(view);
    }

    static void unwatch(LyricsWebView view) {
        VIEWS.remove(view);
    }

    /** Frees the pages of a screen that has closed, once Android has taken it down. */
    static void forget(Activity closed) {
        new Handler(Looper.getMainLooper()).post(() -> {
            for (LyricsWebView view : List.copyOf(VIEWS)) {
                if (LyricsWindow.activityOf(view.getContext()) == closed) view.destroy();
            }
        });
    }

    static boolean hidesCard(Context context) {
        return read(context).optBoolean("lyrics_hide_npv", true);
    }

    static boolean checksUpdates(Context context) {
        return read(context).optBoolean("check_updates", true);
    }

    static boolean expandsCanvas(Context context) {
        return read(context).optBoolean("canvas_expand", true);
    }

    static List<String> sources(Context context) {
        JSONObject saved = read(context);
        List<String> order = new ArrayList<>(strings(saved.optJSONArray("lyrics_source_order")));
        order.retainAll(LyricSources.ALL);
        for (String source : LyricSources.ALL) if (!order.contains(source)) order.add(source);
        order.removeAll(strings(saved.optJSONArray("lyrics_sources_disabled")));
        return order;
    }

    static void clearCache() {
        cacheRound++;
    }

    static int cacheRound() {
        return cacheRound;
    }

    private static List<String> strings(JSONArray array) {
        List<String> result = new ArrayList<>();
        for (int index = 0; array != null && index < array.length(); index++) result.add(array.optString(index));
        return result;
    }

    private static JSONObject parse(String json) {
        try {
            return new JSONObject(json);
        } catch (JSONException error) {
            return new JSONObject();
        }
    }

    private static SharedPreferences store(Context context) {
        return context.getApplicationContext().getSharedPreferences("lyssna_lyrics", Context.MODE_PRIVATE);
    }
}
