package org.lyssna.android.lyrics;

import android.graphics.drawable.GradientDrawable;
import android.icu.text.NumberFormat;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import java.lang.reflect.Field;

/** Lays "About the artist" out like the desktop app: name, listeners and Follow over the photo's foot. */
public final class ArtistCard {
    private static final int SHADE = 0x7f0b08af;
    private static final int COPY = 0x7f0b0182;
    private static final int ROW = 0x7f0b0962;
    private static final int BIOGRAPHY = 0x7f0b0394;
    private static final int EXTRA = 0x7f0b00c1;

    private ArtistCard() {
    }

    public static String listeners(Object compact, long count) {
        return NumberFormat.getIntegerInstance().format(count);
    }

    /** Runs the biography on as one paragraph. */
    public static void prepare(Object model) {
        try {
            Field biography = model.getClass().getField("b");
            biography.setAccessible(true);
            if (biography.get(model) instanceof String text) {
                biography.set(model, text.replaceAll("(?i)(\\s|<br\\s*/?>|</?p>)+", " ").trim());
            }
        } catch (ReflectiveOperationException error) {
            android.util.Log.w("LyssnaLyrics", "Could not tidy the artist biography", error);
        }
    }

    public static void arrange(Object card) {
        try {
            arrange((View) card.getClass().getMethod("getView").invoke(card));
        } catch (ReflectiveOperationException | RuntimeException error) {
            android.util.Log.w("LyssnaLyrics", "Could not lay out the artist card", error);
        }
    }

    private static void arrange(View card) {
        FrameLayout shade = card.findViewById(SHADE);
        LinearLayout copy = card.findViewById(COPY);
        View row = card.findViewById(ROW);
        View biography = card.findViewById(BIOGRAPHY);
        boolean overPhoto = shade.getVisibility() == View.VISIBLE;
        ViewGroup home = overPhoto ? shade : copy;
        if (row.getParent() != home) {
            ((ViewGroup) row.getParent()).removeView(row);
            if (overPhoto) {
                var place = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
                place.setMargins(dp(card, 16), 0, dp(card, 16), dp(card, 14));
                shade.addView(row, place);
                shade.setBackground(new GradientDrawable());
                ((GradientDrawable) shade.getBackground()).setColors(
                    new int[]{0x66000000, 0, 0, 0xb8000000}, new float[]{0, .32f, .48f, 1});
            } else {
                copy.addView(row, 0, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            }
        }
        var gap = (LinearLayout.LayoutParams) biography.getLayoutParams();
        gap.topMargin = overPhoto ? 0 : dp(card, 16);
        biography.setLayoutParams(gap);
        boolean empty = overPhoto && biography.getVisibility() == View.GONE
            && card.findViewById(EXTRA).getVisibility() == View.GONE;
        int padding = empty ? 0 : dp(card, 16);
        copy.setPadding(copy.getPaddingLeft(), padding, copy.getPaddingRight(), padding);
    }

    private static int dp(View view, int value) {
        return Math.round(value * view.getResources().getDisplayMetrics().density);
    }
}
