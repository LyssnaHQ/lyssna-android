package org.lyssna.android.lyrics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** A song's lyrics in display order. Times are milliseconds from the start of the track. */
public record Lyrics(List<Line> lines, boolean instrumental) {
    public Lyrics {
        lines = Collections.unmodifiableList(new ArrayList<>(lines));
    }

    /** A line can have a start time, or -1 for untimed text. */
    public record Line(String text, long startMs, List<Word> words) {
        public Line {
            words = Collections.unmodifiableList(new ArrayList<>(words));
        }

        int highlightEnd(long positionMs) {
            int end = 0;
            for (Word word : words) {
                if (word.startMs() <= positionMs) end = Math.max(end, word.end());
            }
            return end;
        }
    }

    /** A timed text range within the line. */
    public record Word(int start, int end, long startMs) {
    }

    /** Returns the index of the most recently started line, or -1 before the first cue. */
    public int activeLine(long positionMs) {
        long latestStart = -1;
        int active = -1;
        for (int index = 0; index < lines.size(); index++) {
            long start = lines.get(index).startMs();
            if (start >= 0 && start >= latestStart && start <= positionMs) {
                latestStart = start;
                active = index;
            }
        }
        return active;
    }
}
