package org.lyssna.android.lyrics;

import android.content.Context;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Renders lyrics from playback positions supplied by the host on the main thread. */
public final class SyncedLyricsView extends ScrollView {
    private static final int BACKGROUND = 0xff101411;
    private static final int NORMAL_TEXT = 0xffaab7ae;
    private static final int ACTIVE_TEXT = 0xfff6fff9;
    private static final int SUNG_TEXT = 0xff1ed760;

    private final LinearLayout rows;
    private Lyrics lyrics;
    private long positionMs;
    private int activeLine = -1;
    private int highlightEnd;

    public SyncedLyricsView(Context context) {
        this(context, null);
    }

    public SyncedLyricsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setBackgroundColor(BACKGROUND);
        setFillViewport(true);

        rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(dp(24), dp(20), dp(24), dp(32));
        addView(rows, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    /** Pass null when a new track is loading or has no lyrics. */
    public void setLyrics(Lyrics lyrics) {
        this.lyrics = lyrics;
        activeLine = -1;
        highlightEnd = 0;
        rows.removeAllViews();
        scrollTo(0, 0);
        if (lyrics == null) return;
        if (lyrics.instrumental()) {
            append(getContext().getString(R.string.lyssna_instrumental));
            return;
        }
        for (Lyrics.Line line : lyrics.lines()) append(line.text());
        setPositionMs(positionMs);
    }

    /** Accepts the playback position after any play, pause or seek. */
    public void setPositionMs(long positionMs) {
        this.positionMs = Math.max(0, positionMs);
        if (lyrics == null || lyrics.instrumental()) return;

        int line = lyrics.activeLine(this.positionMs);
        if (line != activeLine) {
            if (activeLine >= 0) render(activeLine, 0, false);
            activeLine = line;
            highlightEnd = -1;
            if (line >= 0) {
                TextView active = (TextView) rows.getChildAt(line);
                post(() -> {
                    if (active.getParent() == rows && rows.getChildAt(activeLine) == active) {
                        smoothScrollTo(0, active.getTop() - getHeight() / 3);
                    }
                });
            } else {
                smoothScrollTo(0, 0);
            }
        }
        if (line >= 0) {
            int end = lyrics.lines().get(line).highlightEnd(this.positionMs);
            if (end != highlightEnd) {
                highlightEnd = end;
                render(line, end, true);
            }
        }
    }

    private void append(String text) {
        TextView row = new TextView(getContext());
        row.setText(text);
        row.setTextColor(NORMAL_TEXT);
        row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        row.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        row.setPadding(0, dp(10), 0, dp(10));
        rows.addView(row);
    }

    private void render(int line, int end, boolean active) {
        TextView row = (TextView) rows.getChildAt(line);
        String text = lyrics.lines().get(line).text();
        row.setTextColor(active ? ACTIVE_TEXT : NORMAL_TEXT);
        if (end > 0 && end <= text.length()) {
            SpannableString styled = new SpannableString(text);
            styled.setSpan(new ForegroundColorSpan(SUNG_TEXT), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            row.setText(styled);
        } else {
            row.setText(text);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
