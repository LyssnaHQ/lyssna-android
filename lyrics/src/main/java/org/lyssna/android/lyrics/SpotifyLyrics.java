package org.lyssna.android.lyrics;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Turns the lyrics Spotify has for a song into TTML. */
public final class SpotifyLyrics {
    public enum Sync { NONE, LINE, SYLLABLE }

    /** A piece of a line that is this many characters long. */
    public record Syllable(long startMs, int length) {}

    public record Line(long startMs, String text, List<Syllable> syllables) {}

    private static final int MAX_LINES = 2_000;
    /** How long the last line stays when the song's length is unknown. */
    private static final long LAST_LINE_MS = 5_000;

    private SpotifyLyrics() {
    }

    public static Optional<String> toTtml(List<Line> lines, Sync sync, long durationMs) {
        var body = new StringBuilder();
        int count = Math.min(lines.size(), MAX_LINES);
        for (int index = 0; index < count; index++) {
            Line line = lines.get(index);
            // An empty or ♪ line only says when the one before it ends.
            if (line.text().codePoints().noneMatch(Character::isLetterOrDigit)) continue;
            if (sync == Sync.NONE) {
                body.append("<p>").append(escape(line.text().strip())).append("</p>");
                continue;
            }
            long next = index + 1 < count ? lines.get(index + 1).startMs() : durationMs;
            long end = next > line.startMs() ? next : line.startMs() + LAST_LINE_MS;
            List<String> spans = sync == Sync.SYLLABLE ? spans(line, end) : List.of();
            body.append("<p").append(times(line.startMs(), end)).append('>')
                .append(spans.isEmpty() ? escape(line.text().strip()) : String.join("", spans)).append("</p>");
        }
        if (body.length() == 0) return Optional.empty();
        String timing = sync == Sync.NONE ? "None" : sync == Sync.LINE ? "Line" : "Word";
        return Optional.of("<tt xmlns=\"http://www.w3.org/ns/ttml\" xmlns:itunes=\"http://music.apple.com/lyric-ttml-internal\""
            + " itunes:timing=\"" + timing + "\"><body><div>" + body + "</div></body></tt>");
    }

    /** The line's timed pieces, with the spaces between them outside. Empty when they do not cover the line. */
    private static List<String> spans(Line line, long end) {
        var spans = new ArrayList<String>();
        String text = line.text();
        int at = 0;
        for (int index = 0; index < line.syllables().size(); index++) {
            Syllable syllable = line.syllables().get(index);
            int to = at + syllable.length();
            if (syllable.length() <= 0 || to > text.length()) return List.of();
            String piece = text.substring(at, to);
            long until = index + 1 < line.syllables().size() ? line.syllables().get(index + 1).startMs() : end;
            String sung = piece.strip();
            if (sung.isEmpty()) {
                spans.add(" ");
            } else {
                spans.add((Character.isWhitespace(piece.charAt(0)) ? " " : "")
                    + "<span" + times(syllable.startMs(), Math.max(until, syllable.startMs())) + ">" + escape(sung) + "</span>"
                    + (Character.isWhitespace(piece.charAt(piece.length() - 1)) ? " " : ""));
            }
            at = to;
        }
        return text.substring(at).isBlank() ? spans : List.of();
    }

    private static String times(long start, long end) {
        return " begin=\"" + seconds(start) + "\" end=\"" + seconds(end) + "\"";
    }

    private static String seconds(long ms) {
        return ms / 1000 + "." + String.format(java.util.Locale.ROOT, "%03d", ms % 1000);
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
