package org.lyssna.android.lyrics;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Fetches public lyrics from the Lyssna catalogue. */
public final class LyssnaLyricsClient {
    private static final String API = "https://api.lyssna.org";
    private static final String LRC_RED_AGENT =
        "Lyssna-Android/0.1 (+https://github.com/LyssLabs/lyssna-android; 145221345+Stormanzanii@users.noreply.github.com)";
    private static final Pattern TRACK_ID = Pattern.compile("[A-Za-z0-9]{22}");
    private static final Pattern ISRC_PATTERN = Pattern.compile("[A-Za-z]{2}[A-Za-z0-9]{3}[0-9]{7}");
    private static final int MAX_BYTES = 1024 * 1024;
    private static final int MAX_DIFFICULTY = 28;
    private static final long RETRY_AFTER_MS = 5_000;
    private static final Object INSTALL_LOCK = new Object();
    private static String cachedInstall;
    private static boolean installLoaded;
    private static long retryAfterMs;

    private final String apiKey;
    private final InstallStore installStore;

    public interface InstallStore {
        String read();
        void write(String value);
    }

    public LyssnaLyricsClient() {
        this(null, null);
    }

    public LyssnaLyricsClient(String apiKey) {
        this(apiKey, null);
    }

    public LyssnaLyricsClient(String apiKey, InstallStore installStore) {
        this.apiKey = apiKey == null || apiKey.isBlank() ? null : apiKey.trim();
        this.installStore = installStore;
    }

    /** Call on a worker thread with the Spotify track ID. An empty result means a catalogue miss. */
    public Optional<Lyrics> loadSpotifyTrack(String trackId) throws IOException {
        Optional<String> payload = loadSpotifyDocument(trackId);
        return payload.isPresent() ? decode(payload.get()) : Optional.empty();
    }

    /** Fetches the catalogue document, including TTML and contributor attribution. */
    public Optional<String> loadSpotifyDocument(String trackId) throws IOException {
        return loadSpotifyDocument(trackId, null, 0);
    }

    /** Fetches the catalogue document by Spotify track ID, with optional ISRC and duration hints. */
    public Optional<String> loadSpotifyDocument(String trackId, String isrc, long durationMs) throws IOException {
        return loadSpotifyDocument(trackId, isrc, durationMs, false);
    }

    /** As above, optionally leaving out lyrics the catalogue has from Apple Music. */
    public Optional<String> loadSpotifyDocument(String trackId, String isrc, long durationMs, boolean lyssnaOnly)
        throws IOException {
        if (!TRACK_ID.matcher(trackId).matches()) {
            throw new IllegalArgumentException("Expected a Spotify track ID");
        }
        StringBuilder query = new StringBuilder();
        if (apiKey == null || lyssnaOnly) query.append("?source=lyssna");
        String code = normalizeIsrc(isrc);
        if (code != null) {
            query.append(query.length() == 0 ? "?" : "&").append("isrc=").append(code);
        }
        if (durationMs >= 1_000 && durationMs <= 3_600_000) {
            query.append(query.length() == 0 ? "?" : "&").append("duration_ms=").append(durationMs);
        }
        return fetchJson(API + "/v1/lyrics/spotify/" + trackId + query, true);
    }

    /** What Lyssna knows about a Spotify track: the ID of its song there, if that has lyrics, and its ISRCs. */
    public record Recording(String songId, List<String> isrcs) {}

    /** Finds a track's recording, which another release's Spotify ID may already have lyrics for. */
    public Optional<Recording> identify(String trackId) throws IOException {
        Optional<String> answer = fetchJson(API + "/v1/tracks/spotify/" + trackId, true);
        if (answer.isEmpty()) return Optional.empty();
        try {
            JSONObject track = new JSONObject(answer.get());
            JSONObject song = track.optJSONObject("song");
            boolean known = song != null && (song.optBoolean("has_lyrics") || song.optBoolean("instrumental"));
            var isrcs = new ArrayList<String>();
            JSONArray codes = track.optJSONArray("isrcs");
            for (int i = 0; codes != null && i < codes.length(); i++) {
                String code = normalizeIsrc(codes.optString(i));
                if (code != null) isrcs.add(code);
            }
            return Optional.of(new Recording(known ? song.optString("id", null) : null, isrcs));
        } catch (JSONException error) {
            throw new IOException("Invalid track response", error);
        }
    }

    /** Fetches a catalogue song's document by its Lyssna ID. */
    public Optional<String> loadSongDocument(String songId) throws IOException {
        return fetchJson(API + "/v1/lyrics/lyssna/" + URLEncoder.encode(songId, "UTF-8"), true);
    }

    /** Adds Apple Music to a Lyssna document's contributors when most of the sync is still Apple's. */
    public String withAppleCredit(String documentJson) {
        try {
            JSONObject document = new JSONObject(documentJson);
            JSONObject song = document.optJSONObject("song");
            if (song == null || !"word".equals(document.optString("timing_kind"))) return documentJson;
            JSONArray contributors = document.optJSONArray("contributors");
            if (contributors == null) contributors = new JSONArray();
            JSONObject credit = AppleCredit.share(contributors);
            if (credit == null) return documentJson;
            Optional<String> revisions = fetchJson(
                API + "/v1/songs/" + URLEncoder.encode(song.optString("id"), "UTF-8") + "/revisions", true);
            if (revisions.isEmpty()
                || !AppleCredit.madeFromAppleWords(new JSONArray(revisions.get()), document.optString("revision_id"))) {
                return documentJson;
            }
            return document.put("contributors", contributors.put(credit)).toString();
        } catch (IOException | JSONException ignored) {
            // The lyrics matter more than their full credit.
            return documentJson;
        }
    }

    /** Resolves an ISRC from track metadata or Deezer search. */
    public String resolveIsrc(String isrc, String title, String artist, long durationMs) throws IOException {
        String code = normalizeIsrc(isrc);
        return code != null ? code : resolveIsrcViaDeezer(title, artist, durationMs);
    }

    /** Falls back to Apple Music via Lyssna: ISRC first (matching desktop), then iTunes Search, with duration validation. */
    public Optional<String> loadAppleTrackDocument(String title, String artist, long durationMs) throws IOException {
        return loadAppleTrackDocument(null, title, artist, durationMs);
    }

    public Optional<String> loadAppleTrackDocument(String isrc, String title, String artist, long durationMs) throws IOException {
        if (apiKey == null) return Optional.empty();
        String durationParam = durationMs >= 1_000 && durationMs <= 3_600_000 ? "&duration_ms=" + durationMs : "";
        String code = normalizeIsrc(isrc);
        if (code != null) {
            Optional<String> byIsrc = fetchJson(
                API + "/v1/lyrics/isrc/" + code + "?source=apple_music" + durationParam, true);
            if (byIsrc.isPresent() && sameRecording(byIsrc.get(), durationMs)) {
                return byIsrc;
            }
        }
        if (title == null || title.isBlank() || artist == null || artist.isBlank() || durationMs <= 0) {
            return Optional.empty();
        }
        String term = URLEncoder.encode(title.trim() + " " + primaryArtist(artist), "UTF-8");
        Optional<String> search = fetchJson(
            "https://itunes.apple.com/search?term=" + term + "&media=music&entity=song&limit=10", false);
        if (search.isEmpty()) return Optional.empty();
        long appleId = matchAppleSong(search.get(), title, artist, durationMs);
        if (appleId <= 0) return Optional.empty();
        Optional<String> byId = fetchJson(
            API + "/v1/lyrics/apple_music/" + appleId + "?source=apple_music" + durationParam, true);
        return byId.isPresent() && sameRecording(byId.get(), durationMs) ? byId : Optional.empty();
    }

    private static boolean sameRecording(String documentJson, long durationMs) {
        if (durationMs <= 0) return true;
        try {
            String ttml = new JSONObject(documentJson).optString("ttml", "");
            if (ttml.isEmpty()) return true;
            var matcher = Pattern.compile("<body[^>]*\\bdur=\"([^\"]+)\"").matcher(ttml);
            if (!matcher.find()) return true;
            long ttmlMs = parseTtmlDurationMs(matcher.group(1));
            return ttmlMs <= 0 || Math.abs(ttmlMs - durationMs) <= 10_000;
        } catch (JSONException ignored) {
            return true;
        }
    }

    private static long parseTtmlDurationMs(String raw) {
        String value = raw.trim();
        var unit = Pattern.compile("^(\\d+(?:\\.\\d+)?)(ms|s|m|h)?$").matcher(value);
        if (unit.matches()) {
            double num = Double.parseDouble(unit.group(1));
            String suffix = unit.group(2);
            double factor = "ms".equals(suffix) ? 1 : "m".equals(suffix) ? 60_000 : "h".equals(suffix) ? 3_600_000 : 1_000;
            return Math.round(num * factor);
        }
        var clock = Pattern.compile("^(?:(\\d+):)?(\\d{1,2}):(\\d{2}(?:\\.\\d+)?)$").matcher(value);
        if (clock.matches()) {
            long hours = clock.group(1) != null ? Long.parseLong(clock.group(1)) : 0;
            long minutes = Long.parseLong(clock.group(2));
            double seconds = Double.parseDouble(clock.group(3));
            return Math.round((hours * 3600 + minutes * 60 + seconds) * 1000);
        }
        return -1;
    }

    /** Falls back to lrc.red by ISRC (direct or resolved via Deezer search), leaving out its AI syncs. */
    public Optional<String> loadLrcRedDocument(String isrc, String title, String artist, long durationMs) throws IOException {
        String code = normalizeIsrc(isrc);
        if (code == null) {
            code = resolveIsrcViaDeezer(title, artist, durationMs);
        }
        if (code == null) return Optional.empty();
        Optional<String> ttml = fetchText("https://lrc.red/s/" + code + ".ttml", LRC_RED_AGENT, "application/xml, text/xml, */*");
        if (ttml.isEmpty() || ttml.get().isBlank() || !TtmlLyrics.timedByPerson(ttml.get())) return Optional.empty();
        try {
            return Optional.of(new JSONObject()
                .put("source", "lrc.red")
                .put("ttml", ttml.get())
                .toString());
        } catch (JSONException error) {
            throw new IOException("Could not encode lrc.red lyrics", error);
        }
    }

    private static String normalizeIsrc(String raw) {
        if (raw == null) return null;
        String cleaned = raw.replace("-", "").trim().toUpperCase(Locale.ROOT);
        return ISRC_PATTERN.matcher(cleaned).matches() ? cleaned : null;
    }

    private String resolveIsrcViaDeezer(String title, String artist, long durationMs) throws IOException {
        if (title == null || title.isBlank() || artist == null || artist.isBlank()) return null;
        String query = URLEncoder.encode(title.trim() + " " + primaryArtist(artist), "UTF-8");
        Optional<String> search = fetchJson("https://api.deezer.com/search?q=" + query + "&limit=8", false);
        if (search.isEmpty()) return null;
        long deezerId = matchDeezerSong(search.get(), title, artist, durationMs);
        if (deezerId <= 0) return null;
        Optional<String> detail = fetchJson("https://api.deezer.com/track/" + deezerId, false);
        if (detail.isEmpty()) return null;
        try {
            return normalizeIsrc(new JSONObject(detail.get()).optString("isrc", null));
        } catch (JSONException ignored) {
            return null;
        }
    }

    private static long matchDeezerSong(String body, String title, String artist, long durationMs) {
        try {
            JSONArray results = new JSONObject(body).optJSONArray("data");
            if (results == null) return -1;
            String wantTitle = normalize(title);
            String wantArtist = normalize(primaryArtist(artist));
            long bestId = -1;
            long bestDiff = Long.MAX_VALUE;
            for (int i = 0; i < results.length(); i++) {
                JSONObject item = results.optJSONObject(i);
                if (item == null) continue;
                long id = item.optLong("id", -1);
                long lengthMs = item.optLong("duration", -1) * 1000L;
                if (id <= 0) continue;
                long diff = durationMs > 0 && lengthMs > 0 ? Math.abs(lengthMs - durationMs) : 0;
                if (durationMs > 0 && lengthMs > 0 && diff > 3_500) continue;
                String itemTitle = normalize(item.optString("title"));
                JSONObject artistObj = item.optJSONObject("artist");
                String itemArtist = normalize(artistObj != null ? artistObj.optString("name") : "");
                if (!itemTitle.equals(wantTitle)) continue;
                if (!itemArtist.contains(wantArtist) && !wantArtist.contains(itemArtist)) continue;
                if (diff < bestDiff) {
                    bestDiff = diff;
                    bestId = id;
                }
            }
            return bestId;
        } catch (JSONException ignored) {
            return -1;
        }
    }

    private Optional<String> fetchText(String endpoint, String userAgent, String accept) throws IOException {
        URL url = new URL(endpoint);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(8_000);
        connection.setReadTimeout(8_000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("Accept", accept);
        connection.setRequestProperty("User-Agent", userAgent);
        try {
            int status = connection.getResponseCode();
            if (status == HttpURLConnection.HTTP_NOT_FOUND) return Optional.empty();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("Lyrics source returned HTTP " + status);
            }
            if (connection.getContentLengthLong() > MAX_BYTES) {
                throw new IOException("Lyrics response is too large");
            }
            try (InputStream input = connection.getInputStream()) {
                return Optional.of(read(input));
            }
        } finally {
            connection.disconnect();
        }
    }

    private Optional<String> fetchJson(String endpoint, boolean includeKey) throws IOException {
        for (int attempt = 0; attempt < 2; attempt++) {
            URL url = new URL(endpoint);
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(8_000);
            connection.setReadTimeout(8_000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "Lyssna-Android/0.1");
            if (includeKey && apiKey != null) {
                connection.setRequestProperty("Lyssna-Key", apiKey);
                String install = installHeader();
                if (install != null) {
                    connection.setRequestProperty("Lyssna-Install", install);
                } else if (isPublishableKey()) {
                    // Without an install the catalogue answers 404 even for songs it has.
                    throw new IOException("This install is not registered with Lyssna yet");
                }
            }
            try {
                int status = connection.getResponseCode();
                if (status == HttpURLConnection.HTTP_UNAUTHORIZED && includeKey && isPublishableKey() && attempt == 0) {
                    forgetInstall();
                    continue;
                }
                if (status == HttpURLConnection.HTTP_NOT_FOUND) return Optional.empty();
                if (status != HttpURLConnection.HTTP_OK) {
                    throw new IOException("Lyrics catalogue returned HTTP " + status);
                }
                if (connection.getContentLengthLong() > MAX_BYTES) {
                    throw new IOException("Lyrics response is too large");
                }
                try (InputStream input = connection.getInputStream()) {
                    return Optional.of(read(input));
                }
            } finally {
                connection.disconnect();
            }
        }
        return Optional.empty();
    }

    /** Sends an account request with this app's key and install. Any answer returns, refusals too. */
    public LyssnaSession.Answer send(String method, String path, JSONObject body, String token, String etag)
        throws IOException {
        for (int attempt = 0; ; attempt++) {
            String install = installHeader();
            if (install == null) throw new IOException("This install is not registered with Lyssna yet");
            var connection = (HttpURLConnection) new URL(API + path).openConnection();
            connection.setRequestMethod(method);
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(20_000);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "Lyssna-Android/0.1");
            connection.setRequestProperty("Lyssna-Key", apiKey);
            connection.setRequestProperty("Lyssna-Install", install);
            if (token != null) connection.setRequestProperty("Authorization", "Bearer " + token);
            if (etag != null && !etag.isEmpty()) connection.setRequestProperty("If-None-Match", etag);
            try {
                if (body != null) {
                    connection.setDoOutput(true);
                    connection.setRequestProperty("Content-Type", "application/json");
                    try (OutputStream out = connection.getOutputStream()) {
                        out.write(body.toString().getBytes(StandardCharsets.UTF_8));
                    }
                }
                int status = connection.getResponseCode();
                String text = "";
                try (InputStream input = status >= 400 ? connection.getErrorStream() : connection.getInputStream()) {
                    if (input != null) text = read(input);
                }
                JSONObject answer;
                try {
                    answer = new JSONObject(text);
                } catch (JSONException error) {
                    if (status == HttpURLConnection.HTTP_OK) throw new IOException("Invalid answer from Lyssna", error);
                    answer = new JSONObject();
                }
                String tag = connection.getHeaderField("ETag");
                var result = new LyssnaSession.Answer(status, answer,
                    tag == null ? "" : tag.startsWith("W/") ? tag.substring(2) : tag);
                if (status == HttpURLConnection.HTTP_UNAUTHORIZED && attempt == 0 && "install_required".equals(result.code())) {
                    forgetInstall();
                    continue;
                }
                return result;
            } finally {
                connection.disconnect();
            }
        }
    }

    private boolean isPublishableKey() {
        return apiKey != null && apiKey.startsWith("lk_pub_");
    }

    private String installHeader() {
        if (!isPublishableKey()) return null;
        synchronized (INSTALL_LOCK) {
            if (!installLoaded) {
                installLoaded = true;
                String stored = installStore != null ? installStore.read() : null;
                if (stored != null && !stored.isBlank()) cachedInstall = stored.trim();
            }
            if (cachedInstall != null) return cachedInstall;
            long now = System.currentTimeMillis();
            if (now < retryAfterMs) return null;
            try {
                String registered = registerInstall();
                cachedInstall = registered;
                retryAfterMs = 0;
                if (installStore != null) installStore.write(registered);
                return registered;
            } catch (IOException | JSONException ignored) {
                retryAfterMs = now + RETRY_AFTER_MS;
                return null;
            }
        }
    }

    private void forgetInstall() {
        synchronized (INSTALL_LOCK) {
            cachedInstall = null;
            installLoaded = true;
            retryAfterMs = 0;
            if (installStore != null) installStore.write("");
        }
    }

    private String registerInstall() throws IOException, JSONException {
        JSONObject challenge = new JSONObject(postJson(API + "/v1/installs/challenge", "{}"));
        String token = challenge.getString("challenge");
        int difficulty = challenge.getInt("difficulty");
        if (difficulty < 0 || difficulty > MAX_DIFFICULTY) {
            throw new IOException("Unsupported install challenge difficulty");
        }
        long counter = solveChallenge(token, difficulty);
        String body = new JSONObject()
            .put("challenge", token)
            .put("counter", Long.toString(counter))
            .toString();
        JSONObject made = new JSONObject(postJson(API + "/v1/installs", body));
        String install = made.optString("install", "").trim();
        if (install.isEmpty()) throw new IOException("Empty install token");
        return install;
    }

    private String postJson(String endpoint, String payload) throws IOException {
        byte[] data = payload.getBytes(StandardCharsets.UTF_8);
        URL url = new URL(endpoint);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(20_000);
        connection.setInstanceFollowRedirects(false);
        connection.setDoOutput(true);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("User-Agent", "Lyssna-Android/0.1");
        connection.setRequestProperty("Lyssna-Key", apiKey);
        try {
            try (OutputStream out = connection.getOutputStream()) {
                out.write(data);
            }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IOException("Install registration returned HTTP " + status);
            }
            try (InputStream input = connection.getInputStream()) {
                return read(input);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static long solveChallenge(String challenge, int difficulty) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] prefix = (challenge + ":").getBytes(StandardCharsets.UTF_8);
            for (long counter = 0; ; counter++) {
                digest.reset();
                digest.update(prefix);
                digest.update(Long.toString(counter).getBytes(StandardCharsets.UTF_8));
                if (leadingZeroBits(digest.digest()) >= difficulty) return counter;
            }
        } catch (NoSuchAlgorithmException error) {
            throw new IOException("SHA-256 is unavailable", error);
        }
    }

    private static int leadingZeroBits(byte[] hash) {
        int bits = 0;
        for (byte b : hash) {
            if (b == 0) {
                bits += 8;
            } else {
                return bits + (Integer.numberOfLeadingZeros(b & 0xff) - 24);
            }
        }
        return bits;
    }

    private static String primaryArtist(String artist) {
        int comma = artist.indexOf(',');
        return (comma > 0 ? artist.substring(0, comma) : artist).trim();
    }

    private static long matchAppleSong(String body, String title, String artist, long durationMs) {
        try {
            JSONArray results = new JSONObject(body).optJSONArray("results");
            if (results == null) return -1;
            String wantTitle = normalize(title);
            String wantArtist = normalize(primaryArtist(artist));
            long bestId = -1;
            long bestDiff = Long.MAX_VALUE;
            for (int i = 0; i < results.length(); i++) {
                JSONObject item = results.optJSONObject(i);
                if (item == null) continue;
                long id = item.optLong("trackId", -1);
                long length = item.optLong("trackTimeMillis", -1);
                if (id <= 0 || length <= 0) continue;
                long diff = Math.abs(length - durationMs);
                if (diff > 2_000) continue;
                String itemTitle = normalize(item.optString("trackName"));
                String itemArtist = normalize(item.optString("artistName"));
                if (wantTitle.isEmpty() || wantArtist.isEmpty()) continue;
                if (!itemTitle.equals(wantTitle)) continue;
                if (!itemArtist.contains(wantArtist)) continue;
                if (diff < bestDiff) {
                    bestDiff = diff;
                    bestId = id;
                }
            }
            return bestId;
        } catch (JSONException ignored) {
            return -1;
        }
    }

    private static String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{Nd}]+", " ").trim();
    }

    private static String read(InputStream input) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = input.read(buffer)) != -1) {
            if (body.size() + read > MAX_BYTES) throw new IOException("Lyrics response is too large");
            body.write(buffer, 0, read);
        }
        return new String(body.toByteArray(), StandardCharsets.UTF_8);
    }

    private static Optional<Lyrics> decode(String body) throws IOException {
        try {
            JSONObject json = new JSONObject(body);
            String ttml = json.isNull("ttml") ? "" : json.optString("ttml");
            if (!ttml.trim().isEmpty()) {
                Lyrics lyrics = TtmlLyrics.parse(ttml, json.optLong("offset_ms"));
                if (!lyrics.lines().isEmpty()) return Optional.of(lyrics);
            }

            JSONObject song = json.optJSONObject("song");
            if (json.optBoolean("instrumental") || (song != null && song.optBoolean("instrumental"))) {
                return Optional.of(new Lyrics(Collections.emptyList(), true));
            }
            return Optional.empty();
        } catch (JSONException error) {
            throw new IOException("Invalid lyrics response", error);
        }
    }
}
