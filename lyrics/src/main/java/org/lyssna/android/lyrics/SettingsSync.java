package org.lyssna.android.lyrics;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** Turns this app's settings into the ones every Lyssna app shares, and works out what changed on either side. */
public final class SettingsSync {
    private static final String SECTIONS = "lyrics_section_display";
    private static final String OFFSETS = "lyric_song_offsets";
    private static final List<String> SOURCE_LISTS = List.of("lyrics_source_order", "lyrics_sources_disabled");
    private static final Pattern OFFSET_KEY = Pattern.compile("[a-z][a-z0-9_-]*:.*");

    /** The API refuses a whole change over one name it does not know, so only names in its schema belong here. */
    private static final Set<String> SHARED = Set.of(
        "lyrics_background", "lyrics_background_brightness", "lyrics_background_blur", "lyrics_hide_artwork",
        "lyrics_artwork_right", "lyrics_pinned_footer", "lyric_font", "lyrics_font_enabled", "lyric_size",
        "lyrics_word_filter", "lyrics_right_align", "lyrics_flip_duet", "lyrics_wide_duet", SECTIONS, "lyrics_simple",
        "lyrics_minimal", "lyrics_keep_overlaps", "lyrics_highlighter", "lyrics_highlighter_color", "space_gravity",
        "gravity_word_density", "gravity_links", "lyrics_visualiser", "lyrics_visualiser_opacity", "lyrics_translations",
        "romanized", "lyrics_snowfall", "lyrics_smooth_scroll", "lyrics_follow_button", "lyrics_early_scroll",
        "lyrics_early_scroll_ms", "experimental_word_sync", "estimate_syllables", "split_existing_words",
        "lyric_offset_ms", "lyrics_hide_npv", "lyrics_animator", OFFSETS, "lyrics_source_order", "lyrics_sources_disabled");

    /** The API's whole numbers and their limits, which are tighter than the phone's in places. */
    private static final Map<String, int[]> WHOLE = Map.of(
        "lyrics_background_brightness", new int[] {0, 150},
        "lyrics_background_blur", new int[] {0, 48},
        "gravity_word_density", new int[] {50, 150},
        "lyrics_visualiser_opacity", new int[] {5, 100},
        "lyrics_early_scroll_ms", new int[] {0, 800},
        "lyric_offset_ms", new int[] {-10_000, 10_000});

    private SettingsSync() {
    }

    /** The saved settings that sync, under the names and limits the account uses. */
    public static JSONObject shared(JSONObject saved) throws JSONException {
        var result = new JSONObject();
        for (String key : SHARED) {
            Object value = saved.isNull(key) ? null : saved.get(key);
            if (value == null) continue;
            if (value instanceof Number number && WHOLE.containsKey(key)) {
                int[] limit = WHOLE.get(key);
                value = (int) Math.max(limit[0], Math.min(limit[1], Math.round(number.doubleValue())));
            } else if (value instanceof JSONObject offsets && key.equals(OFFSETS)) {
                value = offsets(offsets);
            }
            result.put(key, value);
        }
        if (saved.has("lyrics_sections") || saved.has("lyrics_section_headings")) {
            result.put(SECTIONS, !saved.optBoolean("lyrics_sections", true) ? "off"
                : saved.optBoolean("lyrics_section_headings", true) ? "on" : "colors");
        }
        return copy(result);
    }

    /** The part of the account's settings this app uses. */
    public static JSONObject supported(JSONObject cloud) throws JSONException {
        var result = new JSONObject();
        for (String key : names(cloud)) if (SHARED.contains(key) && !cloud.isNull(key)) result.put(key, cloud.get(key));
        return copy(result);
    }

    /** What turns {@code before} into {@code now}, as a JSON merge patch. */
    public static JSONObject changes(JSONObject before, JSONObject now) throws JSONException {
        var patch = new JSONObject();
        var keys = names(before);
        keys.addAll(names(now));
        for (String key : keys) {
            Object a = before.opt(key);
            Object b = now.opt(key);
            if (b instanceof JSONObject || b == null && a instanceof JSONObject) {
                JSONObject nested = changes(a instanceof JSONObject was ? was : new JSONObject(),
                    b instanceof JSONObject is ? is : new JSONObject());
                if (nested.length() > 0) patch.put(key, nested);
            } else if (!same(a, b)) {
                patch.put(key, b == null ? JSONObject.NULL : b);
            }
        }
        return patch;
    }

    /** Applies a JSON merge patch and returns the result. */
    public static JSONObject patched(JSONObject target, JSONObject patch) throws JSONException {
        JSONObject result = copy(target);
        for (String key : names(patch)) {
            Object value = patch.get(key);
            if (value == JSONObject.NULL) result.remove(key);
            else if (value instanceof JSONObject nested) {
                JSONObject inner = result.optJSONObject(key);
                result.put(key, patched(inner == null ? new JSONObject() : inner, nested));
            } else result.put(key, value);
        }
        return result;
    }

    /** Puts back source IDs that only other Lyssna apps know, so a change made here does not lose them. */
    public static void keepUnknownSources(JSONObject patch, JSONObject cloud) throws JSONException {
        for (String key : SOURCE_LISTS) {
            JSONArray stored = cloud.optJSONArray(key);
            JSONArray wanted = patch.optJSONArray(key);
            if (stored == null || wanted == null) continue;
            var next = strings(wanted);
            for (String id : strings(stored)) if (!LyricSources.ALL.contains(id) && !next.contains(id)) next.add(id);
            if (next.equals(strings(stored))) patch.remove(key);
            else patch.put(key, new JSONArray(next));
        }
    }

    /**
     * The shared settings with the account's over them. Something nested that left the account since {@code before} goes
     * here too; what the account never had stays.
     */
    public static JSONObject merged(JSONObject now, JSONObject before, JSONObject cloud) throws JSONException {
        return merged(now, before, cloud, false);
    }

    static void removeSame(JSONObject target, JSONObject other) {
        for (String key : names(target)) if (same(target.opt(key), other.opt(key))) target.remove(key);
    }

    private static JSONObject merged(JSONObject now, JSONObject before, JSONObject cloud, boolean nested)
        throws JSONException {
        JSONObject result = copy(now);
        for (String key : names(cloud)) {
            Object value = cloud.get(key);
            if (value instanceof JSONObject theirs) {
                JSONObject mine = now.optJSONObject(key);
                JSONObject old = before.optJSONObject(key);
                value = merged(mine == null ? new JSONObject() : mine, old == null ? new JSONObject() : old, theirs, true);
            }
            result.put(key, value);
        }
        if (nested) for (String key : names(before)) if (!cloud.has(key)) result.remove(key);
        return result;
    }

    /** Whether the account's copy was deleted and begun anew, which says nothing about single settings. */
    static boolean startedAgain(JSONObject before, JSONObject cloud) {
        var gone = names(before);
        gone.removeAll(names(cloud));
        return gone.size() > before.length() / 2.0;
    }

    /** The saved settings after taking on {@code next}. What is the same keeps the value saved here. */
    public static JSONObject applied(JSONObject saved, JSONObject next) throws JSONException {
        JSONObject now = shared(saved);
        JSONObject result = copy(saved);
        for (String key : names(next)) {
            if (same(now.opt(key), next.get(key))) continue;
            if (key.equals(SECTIONS)) {
                result.put("lyrics_sections", !"off".equals(next.getString(key)));
                result.put("lyrics_section_headings", "on".equals(next.getString(key)));
            } else {
                result.put(key, next.get(key));
            }
        }
        return copy(result);
    }

    static boolean same(Object a, Object b) {
        if (a instanceof Number x && b instanceof Number y) return x.doubleValue() == y.doubleValue();
        if (a instanceof JSONArray x && b instanceof JSONArray y) {
            if (x.length() != y.length()) return false;
            for (int index = 0; index < x.length(); index++) if (!same(x.opt(index), y.opt(index))) return false;
            return true;
        }
        if (a instanceof JSONObject x && b instanceof JSONObject y) {
            if (!names(x).equals(names(y))) return false;
            for (String key : names(x)) if (!same(x.opt(key), y.opt(key))) return false;
            return true;
        }
        return a == null ? b == null : a.equals(b);
    }

    private static JSONObject offsets(JSONObject saved) throws JSONException {
        var result = new JSONObject();
        for (String uri : names(saved)) {
            double offset = saved.optDouble(uri);
            if (Double.isNaN(offset) || uri.length() > 512 || !OFFSET_KEY.matcher(uri).matches()) continue;
            result.put(uri, (int) Math.max(-10_000, Math.min(10_000, Math.round(offset))));
        }
        return result;
    }

    private static JSONObject copy(JSONObject value) throws JSONException {
        return new JSONObject(value.toString());
    }

    private static Set<String> names(JSONObject object) {
        var names = new TreeSet<String>();
        object.keys().forEachRemaining(names::add);
        return names;
    }

    private static List<String> strings(JSONArray array) {
        var result = new ArrayList<String>();
        for (int index = 0; index < array.length(); index++) result.add(array.optString(index));
        return result;
    }
}
