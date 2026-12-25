package org.lyssna.android.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;

public final class LyricSourcesTest {
    private static Optional<String> find(List<String> order, Map<String, String> documents, List<String> asked)
        throws IOException {
        return search(order, documents, asked).document();
    }

    private static LyricSources.Result search(List<String> order, Map<String, String> documents, List<String> asked)
        throws IOException {
        return LyricSources.find(order, source -> {
            asked.add(source);
            String document = documents.get(source);
            if ("fails".equals(document)) throw new IOException(source);
            return Optional.ofNullable(document);
        }, document -> document.startsWith("word"));
    }

    @Test
    public void stopsAtTheFirstWordSyncedSource() throws IOException {
        var asked = new ArrayList<String>();
        assertEquals(Optional.of("word lrc"), find(List.of("lrcred", "lyssna"),
            Map.of("lrcred", "word lrc", "lyssna", "word lyssna"), asked));
        assertEquals(List.of("lrcred"), asked);
    }

    @Test
    public void keepsTheFirstLineSyncWhenNoWordSyncExists() throws IOException {
        assertEquals(Optional.of("line apple"), find(LyricSources.ALL,
            Map.of("apple", "line apple", "lrcred", "line lrc"), new ArrayList<>()));
    }

    @Test
    public void prefersLyssnaAndAppleOverLrcRed() throws IOException {
        for (String source : List.of("lyssna", "apple")) {
            var asked = new ArrayList<String>();
            assertEquals(Optional.of("line sync"), find(LyricSources.ALL, Map.of(source, "line sync", "lrcred", "word lrc"), asked));
            assertEquals(List.of("lyssna", "apple"), asked);
        }
        assertEquals(Optional.of("word lyssna"), find(List.of("apple", "lyssna", "lrcred"),
            Map.of("apple", "line apple", "lyssna", "word lyssna"), new ArrayList<>()));
    }

    @Test
    public void asksSpotifyOnlyWhenTheRestHaveNothing() throws IOException {
        assertEquals(Optional.of("line spotify"), find(LyricSources.ALL, Map.of("spotify", "line spotify"), new ArrayList<>()));
        var asked = new ArrayList<String>();
        assertEquals(Optional.of("line lrc"), find(LyricSources.ALL, Map.of("lrcred", "line lrc", "spotify", "line spotify"), asked));
        assertEquals(List.of("lyssna", "apple", "lrcred"), asked);
    }

    @Test
    public void triesTheNextSourceAfterAFailure() throws IOException {
        assertEquals(Optional.of("line lrc"), find(LyricSources.ALL,
            Map.of("lyssna", "fails", "lrcred", "line lrc"), new ArrayList<>()));
        assertThrows(IOException.class, () -> find(LyricSources.ALL, Map.of("apple", "fails"), new ArrayList<>()));
        assertEquals(Optional.empty(), find(List.of(), Map.of(), new ArrayList<>()));
    }

    @Test
    public void saysWhenAFailedSourceMayStillHaveBetterLyrics() throws IOException {
        assertFalse(search(LyricSources.ALL, Map.of("lyssna", "fails", "lrcred", "word lrc"), new ArrayList<>()).complete());
        assertFalse(search(LyricSources.ALL, Map.of("lyssna", "fails", "apple", "line apple"), new ArrayList<>()).complete());
        assertTrue(search(LyricSources.ALL, Map.of("lyssna", "word lyssna", "apple", "fails"), new ArrayList<>()).complete());
        assertTrue(search(LyricSources.ALL, Map.of(), new ArrayList<>()).complete());
    }

    @Test
    public void stopsWhenTheSongChanges() {
        var asked = new ArrayList<String>();
        Thread.currentThread().interrupt();
        try {
            assertThrows(CancellationException.class, () -> search(LyricSources.ALL, Map.of(), asked));
        } finally {
            Thread.interrupted();
        }
        assertEquals(List.of(), asked);
    }

    @Test
    public void asksForAppleOnlyWhenItComesNext() {
        assertTrue(LyricSources.catalogueCoversApple(LyricSources.ALL));
        assertFalse(LyricSources.catalogueCoversApple(List.of("lyssna", "lrcred", "apple")));
        assertFalse(LyricSources.catalogueCoversApple(List.of("apple", "lyssna")));
        assertFalse(LyricSources.catalogueCoversApple(List.of("lyssna")));
    }
}
