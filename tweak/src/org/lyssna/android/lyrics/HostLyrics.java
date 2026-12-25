package org.lyssna.android.lyrics;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Asks Spotify for its own lyrics, through the connection its app already has. */
public final class HostLyrics {
    // Spotify 9.2.4 names these: its Retrofit, and the lyrics service with the method that loads a song.
    private static final String RETROFIT = "p.ko61";
    private static final String SERVICE = "p.ymh0";
    private static final String RESPONSE = "com.spotify.lyrics.serviceretrofit.proto.";
    private static final int CAPPED = 3;
    private static final long CONNECT_MS = 3_000;
    private static final long ANSWER_MS = 8_000;
    private static final CountDownLatch CONNECTED = new CountDownLatch(1);
    private static volatile Object retrofit;

    private HostLyrics() {
    }

    /** Keeps the connection Spotify makes for its own lyrics. */
    public static void connect(Object connection) {
        retrofit = connection;
        CONNECTED.countDown();
    }

    static Optional<String> load(String id, long durationMs) throws IOException {
        try {
            if (!CONNECTED.await(CONNECT_MS, TimeUnit.MILLISECONDS)) throw new IOException("Spotify has not opened its lyrics yet");
            Class<?> type = Class.forName(SERVICE);
            Object service = Class.forName(RETROFIT).getMethod("b", Class.class).invoke(retrofit, type);
            Object single = type.getMethod("b", String.class, boolean.class, String.class, boolean.class, Boolean.class)
                .invoke(service, id, false, Locale.getDefault().getLanguage(), false, null);
            Class<?> singles = Class.forName("io.reactivex.rxjava3.core.Single");
            Object response = singles.getMethod("blockingGet").invoke(
                singles.getMethod("timeout", long.class, TimeUnit.class).invoke(single, ANSWER_MS, TimeUnit.MILLISECONDS));
            return document(read(response, "ColorLyricsResponse", "lyrics_"), durationMs);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new CancellationException("The song changed");
        } catch (java.lang.reflect.InvocationTargetException error) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException("The song changed");
            Throwable cause = error.getCause();
            while (cause != null && cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
            // Spotify answers 404 for a song without lyrics.
            if (cause != null && String.valueOf(cause.getMessage()).contains("404")) return Optional.empty();
            throw new IOException("Spotify's lyrics could not be read", cause);
        } catch (ReflectiveOperationException | JSONException error) {
            throw new IOException("Spotify's lyrics could not be read", error);
        }
    }

    private static Optional<String> document(Object lyrics, long durationMs)
        throws ReflectiveOperationException, JSONException {
        // An account that has run out of lyrics only gets the first lines.
        if (lyrics == null || (int) read(lyrics, "LyricsResponse", "capStatus_") == CAPPED) return Optional.empty();
        var lines = new ArrayList<SpotifyLyrics.Line>();
        for (Object line : (List<?>) read(lyrics, "LyricsResponse", "lines_")) {
            var syllables = new ArrayList<SpotifyLyrics.Syllable>();
            for (Object syllable : (List<?>) read(line, "LyricsResponse$LyricsLine", "syllables_")) {
                syllables.add(new SpotifyLyrics.Syllable(
                    (long) read(syllable, "LyricsResponse$LyricsLine$Syllable", "startTimeMs_"),
                    (int) (long) read(syllable, "LyricsResponse$LyricsLine$Syllable", "numChars_")));
            }
            lines.add(new SpotifyLyrics.Line((long) read(line, "LyricsResponse$LyricsLine", "startTimeMs_"),
                (String) read(line, "LyricsResponse$LyricsLine", "words_"), syllables));
        }
        SpotifyLyrics.Sync sync = switch ((int) read(lyrics, "LyricsResponse", "syncType_")) {
            case 1 -> SpotifyLyrics.Sync.LINE;
            case 2 -> SpotifyLyrics.Sync.SYLLABLE;
            default -> SpotifyLyrics.Sync.NONE;
        };
        Optional<String> ttml = SpotifyLyrics.toTtml(lines, sync, durationMs);
        if (ttml.isEmpty()) return Optional.empty();
        String provider = ((String) read(lyrics, "LyricsResponse", "provider_")).trim();
        String source = provider.equalsIgnoreCase("musixmatch") ? "Spotify (through Musixmatch)"
            : provider.isEmpty() ? "Spotify" : "Spotify (" + provider + ")";
        return Optional.of(new JSONObject().put("source", source).put("ttml", ttml.get()).toString());
    }

    private static Object read(Object message, String type, String name) throws ReflectiveOperationException {
        Field field = Class.forName(RESPONSE + type).getDeclaredField(name);
        field.setAccessible(true);
        return field.get(message);
    }
}
