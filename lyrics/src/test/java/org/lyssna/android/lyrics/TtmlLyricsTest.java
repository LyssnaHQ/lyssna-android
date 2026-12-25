package org.lyssna.android.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.util.List;

public final class TtmlLyricsTest {
    @Test
    public void appliesTrackOffsetToLinesAndWords() throws IOException {
        Lyrics lyrics = TtmlLyrics.parse("""
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata">
              <body><div>
                <p begin="00:02.250">
                  <span begin="00:02.250">Start</span> <span begin="00:02.750">here</span>
                  <span ttm:role="x-bg"><span begin="00:03.000">backing vocal</span></span>
                </p>
                <p begin="00:00:04.000">Next line</p>
              </div></body>
            </tt>
            """, -250);

        Lyrics.Line line = lyrics.lines().get(0);
        assertEquals("Start here", line.text());
        assertEquals(List.of(new Lyrics.Word(0, 5, 2_000), new Lyrics.Word(6, 10, 2_500)), line.words());
        assertEquals(-1, lyrics.activeLine(1_999));
        assertEquals(0, lyrics.activeLine(2_000));
        assertEquals(5, line.highlightEnd(2_499));
        assertEquals(10, line.highlightEnd(2_500));
        assertEquals(1, lyrics.activeLine(3_750));
        assertEquals(0, lyrics.activeLine(2_100));
    }

    @Test
    public void keepsUntimedLinesAndDerivesAStartFromTimedWords() throws IOException {
        Lyrics lyrics = TtmlLyrics.parse("""
            <tt><body><div>
              <p>Untimed &amp; visible</p>
              <p><span begin="250ms">Timed</span> <span begin="1.25s">words</span></p>
            </div></body></tt>
            """, -500);

        assertEquals(new Lyrics.Line("Untimed & visible", -1, List.of()), lyrics.lines().get(0));
        assertEquals(0, lyrics.lines().get(1).startMs());
        assertEquals(1, lyrics.activeLine(0));
        assertEquals(750, lyrics.lines().get(1).words().get(1).startMs());
    }

    @Test
    public void rejectsDocumentTypes() {
        assertThrows(IOException.class,
            () -> TtmlLyrics.parse("<!DOCTYPE tt SYSTEM 'file:///local.xml'><tt/>", 0));
    }

    @Test
    public void recognisesSyncsAModelTimed() {
        String sync = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:lrc="http://lrc.red/lyric-ttml-internal"%s><body/></tt>
            """;
        assertFalse(TtmlLyrics.timedByPerson(sync.formatted(" lrc:byModel=\"true\"")));
        assertTrue(TtmlLyrics.timedByPerson(sync.formatted(" lrc:byModel=\"false\"")));
        assertTrue(TtmlLyrics.timedByPerson(sync.formatted("")));
        assertFalse(TtmlLyrics.timedByPerson("not a sync"));
    }
}
