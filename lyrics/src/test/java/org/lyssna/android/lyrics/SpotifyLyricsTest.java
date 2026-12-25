package org.lyssna.android.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;
import java.util.Optional;

public final class SpotifyLyricsTest {
    private static SpotifyLyrics.Line line(long start, String text, SpotifyLyrics.Syllable... syllables) {
        return new SpotifyLyrics.Line(start, text, List.of(syllables));
    }

    @Test
    public void endsLinesWhereTheNextOneOrANoteStarts() {
        String ttml = SpotifyLyrics.toTtml(List.of(line(1000, "Rock & roll"), line(3050, "♪"), line(9000, "Last")),
            SpotifyLyrics.Sync.LINE, 12_000).orElseThrow();
        assertTrue(ttml, ttml.contains("<p begin=\"1.000\" end=\"3.050\">Rock &amp; roll</p><p begin=\"9.000\" end=\"12.000\">Last</p>"));
        assertFalse(ttml.contains("♪"));
    }

    @Test
    public void timesSyllablesOnlyWhenTheyCoverTheLine() {
        var whole = line(1000, "Hello you", new SpotifyLyrics.Syllable(1000, 3), new SpotifyLyrics.Syllable(1300, 3),
            new SpotifyLyrics.Syllable(1700, 3));
        String ttml = SpotifyLyrics.toTtml(List.of(whole), SpotifyLyrics.Sync.SYLLABLE, 2000).orElseThrow();
        assertTrue(ttml, ttml.contains("<span begin=\"1.000\" end=\"1.300\">Hel</span><span begin=\"1.300\" end=\"1.700\">lo</span> "
            + "<span begin=\"1.700\" end=\"2.000\">you</span>"));
        var partial = line(1000, "Hello you", new SpotifyLyrics.Syllable(1000, 3));
        assertFalse(SpotifyLyrics.toTtml(List.of(partial), SpotifyLyrics.Sync.SYLLABLE, 2000).orElseThrow().contains("<span"));
    }

    @Test
    public void keepsPlainLyricsUntimed() {
        String ttml = SpotifyLyrics.toTtml(List.of(line(0, "One"), line(0, "Two")), SpotifyLyrics.Sync.NONE, 0).orElseThrow();
        assertTrue(ttml, ttml.contains("timing=\"None\"") && ttml.contains("<p>One</p><p>Two</p>"));
        assertEquals(Optional.empty(), SpotifyLyrics.toTtml(List.of(line(0, " "), line(5, "♪")), SpotifyLyrics.Sync.LINE, 0));
    }
}
