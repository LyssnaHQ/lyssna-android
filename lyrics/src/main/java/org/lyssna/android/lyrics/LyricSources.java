package org.lyssna.android.lyrics;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.Predicate;

/** Runs lyric sources in the listener's order. */
public final class LyricSources {
    public static final List<String> ALL = List.of("lyssna", "apple", "lrcred", "spotify");
    private static final Set<String> GAP_FILLERS = Set.of("lrcred", "spotify");

    public interface Loader {
        Optional<String> load(String source) throws IOException;
    }

    /** The lyrics found. When a source failed, asking again later may find better ones. */
    public record Result(Optional<String> document, boolean complete) {}

    private LyricSources() {
    }

    /**
     * Returns the first document that is good enough to stop at, or else the first one found.
     * lrc.red and Spotify only fill in for songs the sources before it have no lyrics for.
     * A failing source only fails the lookup when no other source has lyrics.
     */
    public static Result find(List<String> order, Loader loader, Predicate<String> goodEnough)
        throws IOException {
        Optional<String> found = Optional.empty();
        IOException failure = null;
        for (String source : order) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException("The song changed");
            if (GAP_FILLERS.contains(source) && found.isPresent()) continue;
            try {
                Optional<String> document = loader.load(source);
                if (document.isPresent() && goodEnough.test(document.get())) {
                    return new Result(document, failure == null);
                }
                if (found.isEmpty()) found = document;
            } catch (IOException error) {
                if (failure == null) failure = error;
            }
        }
        if (found.isEmpty() && failure != null) throw failure;
        return new Result(found, failure == null);
    }

    /** Whether one catalogue request may answer for both Lyssna and Apple Music. */
    public static boolean catalogueCoversApple(List<String> order) {
        int lyssna = order.indexOf("lyssna");
        return lyssna >= 0 && lyssna + 1 < order.size() && order.get(lyssna + 1).equals("apple");
    }
}
