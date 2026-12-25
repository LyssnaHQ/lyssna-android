package org.lyssna.android.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

public final class LyssnaSessionTest {
    private final ArrayDeque<LyssnaSession.Answer> answers = new ArrayDeque<>();
    private final ArrayList<String> asked = new ArrayList<>();
    private String stored = "";
    private final LyssnaSession session = new LyssnaSession((method, path, body, token, etag) -> {
        asked.add(path + " " + token);
        return answers.remove();
    }, new LyssnaSession.Store() {
        @Override public String read() {
            return stored;
        }

        @Override public void write(String tokens) {
            stored = tokens;
        }
    });

    private void answer(int status, String body) throws JSONException {
        answers.add(new LyssnaSession.Answer(status, new JSONObject(body.replace('\'', '"')), ""));
    }

    private static String pair(String name, int minutes) {
        return "{'access_token':'" + name + "','access_expires_at':'" + OffsetDateTime.now().plusMinutes(minutes)
            + "','refresh_token':'r-" + name + "','refresh_expires_at':'2099-01-01T00:00:00Z'}";
    }

    private LyssnaSession.Request begin(String url) throws Exception {
        answer(200, "{'approval_url':'" + url + "','check_code':'AB12','poll_token':'p','expires_in':600,'interval':6}");
        return session.begin();
    }

    @Test
    public void signsInOnceApproved() throws Exception {
        var request = begin("https://lyssna.org/connect/approve?request=1");
        assertEquals("AB12", request.code());
        answer(400, "{'error':'authorization_pending','message':''}");
        answer(400, "{'error':'slow_down','message':''}");
        answer(200, pair("one", 60));
        assertEquals(LyssnaSession.Poll.WAITING, session.poll(request));
        assertEquals(LyssnaSession.Poll.SLOWER, session.poll(request));
        assertFalse(session.signedIn());
        assertEquals(LyssnaSession.Poll.SIGNED_IN, session.poll(request));
        assertTrue(session.signedIn());
    }

    @Test
    public void reportsAnswersThatEndTheRequest() throws Exception {
        var request = begin("https://lyssna.org/connect/approve?request=1");
        answer(400, "{'error':'access_denied','message':''}");
        answer(400, "{'error':'expired_token','message':''}");
        assertEquals(LyssnaSession.Poll.DENIED, session.poll(request));
        assertEquals(LyssnaSession.Poll.EXPIRED, session.poll(request));
    }

    @Test
    public void opensOnlyLyssnasWebsite() {
        assertThrows(IOException.class, () -> begin("https://lyssna.org.example.com/approve"));
    }

    @Test
    public void refreshesATokenAboutToRunOut() throws Exception {
        stored = pair("one", 0).replace('\'', '"');
        answer(200, pair("two", 60));
        answer(200, "{}");
        session.call("GET", "/v1/me", null, null);
        assertEquals(List.of("/v1/auth/token null", "/v1/me two"), asked);
        assertTrue(stored.contains("r-two"));
    }

    @Test
    public void refreshesARefusedTokenOnce() throws Exception {
        stored = pair("one", 60).replace('\'', '"');
        answer(401, "{'error':'unauthorized'}");
        answer(200, pair("two", 60));
        answer(401, "{'error':'unauthorized'}");
        assertThrows(LyssnaSession.RefusedException.class, () -> session.call("GET", "/v1/me", null, null));
        assertEquals(List.of("/v1/me one", "/v1/auth/token null", "/v1/me two"), asked);
        assertTrue(session.signedIn());
    }

    @Test
    public void staysSignedInUnlessTheSignInItselfEnded() throws Exception {
        stored = pair("one", 0).replace('\'', '"');
        answer(503, "{'error':'internal'}");
        assertThrows(LyssnaSession.RefusedException.class, () -> session.call("GET", "/v1/me", null, null));
        assertTrue(session.signedIn());
        answer(401, "{'error':'invalid_grant'}");
        assertThrows(LyssnaSession.SignedOutException.class, () -> session.call("GET", "/v1/me", null, null));
        assertFalse(session.signedIn());
    }

    @Test
    public void signsOutHereAndOnTheServer() throws Exception {
        stored = pair("one", 60).replace('\'', '"');
        answer(204, "{}");
        session.signOut();
        assertEquals(List.of("/v1/auth/logout one"), asked);
        assertThrows(LyssnaSession.SignedOutException.class, () -> session.call("GET", "/v1/me", null, null));
    }
}
