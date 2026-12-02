package org.lyssna.android.lyrics;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Optional;
import java.util.regex.Pattern;

/** Fetches public lyrics from the Lyssna catalogue. */
public final class LyssnaLyricsClient {
    private static final Pattern TRACK_ID = Pattern.compile("[A-Za-z0-9]{22}");
    private static final int MAX_BYTES = 1024 * 1024;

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

        URL url = new URL("https://api.lyssna.org/v1/lyrics/spotify/" + trackId + "?source=lyssna");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(8_000);
        connection.setReadTimeout(8_000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("User-Agent", "Lyssna-Android/0.1");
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
