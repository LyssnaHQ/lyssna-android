package org.lyssna.android.lyrics;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/** Runs lyric sources in the listener's order. */
public final class LyricSources {
    public static final List<String> ALL = List.of("lyssna", "apple", "lrcred");

    public interface Loader {
        Optional<String> load(String source) throws IOException;
    }

    private LyricSources() {
    }

    /**
     * Returns the first document that is good enough to stop at, or else the first one found.
     * A failing source only fails the lookup when no other source has lyrics.
     */
    public static Optional<String> find(List<String> order, Loader loader, Predicate<String> goodEnough)
        throws IOException {
        Optional<String> found = Optional.empty();
        IOException failure = null;
        for (String source : order) {
            try {
                Optional<String> document = loader.load(source);
                if (document.isPresent() && goodEnough.test(document.get())) return document;
                if (found.isEmpty()) found = document;
            } catch (IOException error) {
                if (failure == null) failure = error;
            }
        }
        if (found.isEmpty() && failure != null) throw failure;
        return found;
    }

    /** Whether one catalogue request may answer for both Lyssna and Apple Music. */
    public static boolean catalogueCoversApple(List<String> order) {
        int lyssna = order.indexOf("lyssna");
        return lyssna >= 0 && lyssna + 1 < order.size() && order.get(lyssna + 1).equals("apple");
    }
}
