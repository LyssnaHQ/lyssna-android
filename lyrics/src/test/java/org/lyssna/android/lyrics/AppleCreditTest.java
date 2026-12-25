package org.lyssna.android.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public final class AppleCreditTest {
    private static JSONArray person(double share, double text, double timing) throws Exception {
        return new JSONArray().put(new JSONObject()
            .put("share", share).put("text_share", text).put("timing_share", timing));
    }

    @Test public void creditsWhatTheContributorsLeft() throws Exception {
        JSONObject credit = AppleCredit.share(person(30, 10, 50));
        assertEquals("apple_music", credit.getString("source"));
        assertEquals(70, credit.getDouble("share"), 0.001);
        assertEquals(90, credit.getDouble("text_share"), 0.001);
        assertEquals(50, credit.getDouble("timing_share"), 0.001);
    }

    @Test public void needsHalfTheLyricsAndSomeTiming() throws Exception {
        assertNull(AppleCredit.share(person(60, 60, 60)));
        assertNull(AppleCredit.share(person(40, 0, 100)));
    }

    @Test public void followsParentsToTheClosestAppleRevision() throws Exception {
        String list = "[{'id':'c','parent_id':'b','source':'community','timing_kind':'word'},"
            + "{'id':'b','parent_id':'a','source':'community','timing_kind':'word'},"
            + "{'id':'a','source':'apple_music','timing_kind':'%s'},"
            + "{'id':'x','parent_id':'x','source':'community','timing_kind':'word'}]";
        JSONArray words = new JSONArray(list.formatted("word").replace('\'', '"'));
        assertTrue(AppleCredit.madeFromAppleWords(words, "c"));
        assertFalse(AppleCredit.madeFromAppleWords(words, "x"));
        assertFalse(AppleCredit.madeFromAppleWords(words, "missing"));
        assertFalse(AppleCredit.madeFromAppleWords(new JSONArray(list.formatted("line").replace('\'', '"')), "c"));
    }
}
