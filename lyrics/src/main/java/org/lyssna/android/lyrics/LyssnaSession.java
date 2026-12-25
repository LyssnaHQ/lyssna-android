package org.lyssna.android.lyrics;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Set;

/** Signs in to Lyssna through its website and keeps the sign-in fresh. Call from worker threads. */
public final class LyssnaSession {
    private static final String GRANT = "urn:lyssna:params:oauth:grant-type:handoff";
    private static final String WEBSITE = "https://lyssna.org/";
    private static final long REFRESH_EARLY_MS = 60_000;
    /** A 401 about the app rather than the account. */
    private static final Set<String> APP_PROBLEMS = Set.of("invalid_key", "install_required");

    public record Answer(int status, JSONObject body, String etag) {
        public boolean ok() {
            return status >= 200 && status < 300;
        }

        String code() {
            return body.optString("error");
        }

        String message() {
            return body.optString("message");
        }
    }

    public interface Server {
        Answer send(String method, String path, JSONObject body, String token, String etag) throws IOException;
    }

    /** Keeps the tokens. An empty text means signed out. */
    public interface Store {
        String read();
        void write(String tokens);
    }

    public record Request(String url, String code, long expiresAt, int interval, String pollToken, String verifier) {
        @Override public String toString() {
            return "Request";
        }
    }

    public enum Poll { WAITING, SLOWER, SIGNED_IN, DENIED, EXPIRED }

    public static final class SignedOutException extends IOException {
        SignedOutException() {
            super("Signed out of Lyssna");
        }
    }

    /** Lyssna answered, but refused. */
    public static final class RefusedException extends IOException {
        public final Answer answer;

        RefusedException(Answer answer) {
            super("Lyssna answered " + answer.status() + " " + answer.code());
            this.answer = answer;
        }
    }

    private final Server server;
    private final Store store;

    public LyssnaSession(Server server, Store store) {
        this.server = server;
        this.store = store;
    }

    public boolean signedIn() {
        return !store.read().isEmpty();
    }

    /** Asks for a sign-in, which the listener approves on Lyssna's website. */
    public Request begin() throws IOException {
        var random = new byte[32];
        new SecureRandom().nextBytes(random);
        String verifier = base64(random);
        try {
            Answer answer = server.send("POST", "/v1/oauth/handoff", new JSONObject()
                .put("code_challenge", base64(MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII))))
                .put("code_challenge_method", "S256"), null, null);
            if (!answer.ok()) throw new RefusedException(answer);
            JSONObject body = answer.body();
            String url = body.getString("approval_url");
            if (!url.startsWith(WEBSITE)) throw new IOException("Lyssna gave an unexpected sign-in address");
            return new Request(url, body.getString("check_code"),
                System.currentTimeMillis() + body.optInt("expires_in", 600) * 1000L, Math.max(1, body.optInt("interval", 6)),
                body.getString("poll_token"), verifier);
        } catch (JSONException | NoSuchAlgorithmException error) {
            throw new IOException("Could not start the sign-in", error);
        }
    }

    /** Asks whether the listener has answered. Not more often than the request's interval. */
    public Poll poll(Request request) throws IOException {
        try {
            Answer answer = server.send("POST", "/v1/auth/token", new JSONObject().put("grant_type", GRANT)
                .put("poll_token", request.pollToken()).put("code_verifier", request.verifier()), null, null);
            if (answer.ok()) {
                keep(answer.body());
                return Poll.SIGNED_IN;
            }
            return switch (answer.code()) {
                case "authorization_pending" -> Poll.WAITING;
                case "slow_down" -> Poll.SLOWER;
                case "access_denied" -> Poll.DENIED;
                case "expired_token", "invalid_grant" -> Poll.EXPIRED;
                default -> throw new RefusedException(answer);
            };
        } catch (JSONException error) {
            throw new IOException("Could not finish the sign-in", error);
        }
    }

    /** Sends a request as the listener. Answers 200 to 299 and 304 return; others throw. */
    public Answer call(String method, String path, JSONObject body, String etag) throws IOException {
        String token = token(null);
        Answer answer = server.send(method, path, body, token, etag);
        if (answer.status() == 401 && !APP_PROBLEMS.contains(answer.code())) {
            answer = server.send(method, path, body, token(token), etag);
        }
        if (!answer.ok() && answer.status() != 304) throw new RefusedException(answer);
        return answer;
    }

    /** Forgets the sign-in here, and on the server when it can be reached. */
    public void signOut() {
        String token = read().optString("access_token");
        store.write("");
        if (token.isEmpty()) return;
        try {
            server.send("POST", "/v1/auth/logout", new JSONObject(), token, null);
        } catch (IOException ignored) {
            // The sign-in then runs out by itself.
        }
    }

    /** An access token other than {@code refused}. Each refresh token works once, so only one refresh runs at a time. */
    private synchronized String token(String refused) throws IOException {
        JSONObject tokens = read();
        String access = tokens.optString("access_token");
        if (access.isEmpty()) throw new SignedOutException();
        if (!access.equals(refused) && expiry(tokens) - System.currentTimeMillis() > REFRESH_EARLY_MS) return access;
        try {
            Answer answer = server.send("POST", "/v1/auth/token", new JSONObject().put("grant_type", "refresh_token")
                .put("refresh_token", tokens.optString("refresh_token")), null, null);
            // Signed out, or in again, while this was on its way.
            if (!access.equals(read().optString("access_token"))) throw new SignedOutException();
            if (answer.ok()) {
                keep(answer.body());
                return answer.body().getString("access_token");
            }
            if ((answer.status() == 400 || answer.status() == 401) && "invalid_grant".equals(answer.code())) {
                store.write("");
                throw new SignedOutException();
            }
            throw new RefusedException(answer);
        } catch (JSONException error) {
            throw new IOException("Could not refresh the sign-in", error);
        }
    }

    private void keep(JSONObject pair) throws JSONException {
        store.write(new JSONObject().put("access_token", pair.getString("access_token"))
            .put("access_expires_at", pair.getString("access_expires_at"))
            .put("refresh_token", pair.getString("refresh_token")).toString());
    }

    private JSONObject read() {
        try {
            return new JSONObject(store.read());
        } catch (JSONException signedOut) {
            return new JSONObject();
        }
    }

    private static long expiry(JSONObject tokens) {
        try {
            return OffsetDateTime.parse(tokens.optString("access_expires_at")).toInstant().toEpochMilli();
        } catch (DateTimeException error) {
            return 0;
        }
    }

    private static String base64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
