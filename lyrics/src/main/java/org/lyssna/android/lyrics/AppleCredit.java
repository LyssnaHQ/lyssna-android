package org.lyssna.android.lyrics;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/**
 * Credits Apple Music for the part of a Lyssna sync its contributors did not make, by the desktop app's rules:
 * at least half of the lyrics are left over, and they were made from Apple's word-by-word sync.
 */
final class AppleCredit {
    private AppleCredit() {}

    /** Apple Music's share of the lyrics, or null when it is too small to credit. */
    static JSONObject share(JSONArray contributors) throws JSONException {
        double share = rest(contributors, "share");
        double timing = rest(contributors, "timing_share");
        // Each account's share is rounded to two decimals.
        double rounding = contributors.length() * 0.005 + 1e-8;
        if (share + rounding < 50 || timing <= rounding) return null;
        return new JSONObject()
            .put("username", "Apple Music")
            .put("share", share)
            .put("text_share", rest(contributors, "text_share"))
            .put("timing_share", timing)
            .put("original", true)
            .put("source", "apple_music");
    }

    /** Whether the closest Apple Music revision this one descends from was synced word by word. */
    static boolean madeFromAppleWords(JSONArray revisions, String served) {
        Map<String, JSONObject> known = new HashMap<>();
        for (int i = 0; i < revisions.length(); i++) {
            JSONObject revision = revisions.optJSONObject(i);
            if (revision != null) known.put(revision.optString("id"), revision);
        }
        String at = served;
        // A chain is never longer than the list, so a loop in it ends too.
        for (int i = 0; i < revisions.length(); i++) {
            JSONObject revision = known.get(at);
            if (revision == null) return false;
            if ("apple_music".equals(revision.optString("source"))) return "word".equals(revision.optString("timing_kind"));
            at = revision.optString("parent_id");
        }
        return false;
    }

    private static double rest(JSONArray contributors, String part) {
        double sum = 0;
        for (int i = 0; i < contributors.length(); i++) {
            JSONObject person = contributors.optJSONObject(i);
            if (person != null) sum += person.optDouble(part, 0);
        }
        return Math.max(0, Math.min(100, 100 - sum));
    }
}
