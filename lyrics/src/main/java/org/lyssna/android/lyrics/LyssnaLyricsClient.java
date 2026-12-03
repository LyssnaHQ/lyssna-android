package org.lyssna.android.lyrics;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Fetches public lyrics from the Lyssna catalogue. */
public final class LyssnaLyricsClient {
    private static final Pattern TRACK_ID = Pattern.compile("[A-Za-z0-9]{22}");
    private static final int MAX_BYTES = 1024 * 1024;
    private final String apiKey;

    public LyssnaLyricsClient() {
        this(null);
    }

    public LyssnaLyricsClient(String apiKey) {
        this.apiKey = apiKey == null || apiKey.isBlank() ? null : apiKey.trim();
    }

    /** Call on a worker thread with the Spotify track ID. An empty result means a catalogue miss. */
    public Optional<Lyrics> loadSpotifyTrack(String trackId) throws IOException {
        Optional<String> payload = loadSpotifyDocument(trackId);
        return payload.isPresent() ? decode(payload.get()) : Optional.empty();
    }

    /** Fetches the catalogue document, including TTML and contributor attribution. */
    public Optional<String> loadSpotifyDocument(String trackId) throws IOException {
        if (!TRACK_ID.matcher(trackId).matches()) {
            throw new IllegalArgumentException("Expected a Spotify track ID");
        }
        String query = apiKey == null ? "?source=lyssna" : "";
        return fetchJson("https://api.lyssna.org/v1/lyrics/spotify/" + trackId + query, true);
    }

    /** Falls back to Apple Music via Lyssna by matching title, artist, and duration in the iTunes catalogue. */
    public Optional<String> loadAppleTrackDocument(String title, String artist, long durationMs) throws IOException {
        if (apiKey == null || title == null || title.isBlank() || artist == null || artist.isBlank() || durationMs <= 0) {
            return Optional.empty();
        }
        String term = URLEncoder.encode(title.trim() + " " + primaryArtist(artist), StandardCharsets.UTF_8);
        Optional<String> search = fetchJson(
            "https://itunes.apple.com/search?term=" + term + "&media=music&entity=song&limit=10", false);
        if (search.isEmpty()) return Optional.empty();
        long appleId = matchAppleSong(search.get(), title, artist, durationMs);
        if (appleId <= 0) return Optional.empty();
        return fetchJson(
            "https://api.lyssna.org/v1/lyrics/apple_music/" + appleId + "?source=apple_music&duration_ms=" + durationMs,
            true);
    }

    private Optional<String> fetchJson(String endpoint, boolean includeKey) throws IOException {
        URL url = new URL(endpoint);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(8_000);
        connection.setReadTimeout(8_000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("User-Agent", "Lyssna-Android/0.1");
        if (includeKey && apiKey != null) {
            connection.setRequestProperty("Lyssna-Key", apiKey);
        }
        try {
            int status = connection.getResponseCode();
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

    private static String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{Nd}]+", "");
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
