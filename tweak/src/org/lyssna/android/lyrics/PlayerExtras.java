package org.lyssna.android.lyrics;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;

/** The lyrics button beside Spotify's queue button, and the lines above the song's title. */
final class PlayerExtras {
    // Spotify 9.2.4 names these views player_overlay_footer, lyrics_element, revised_template_overlay_footer,
    // accessory_row, connect_entry_point_stub, cover_art_container and track_info_view_title.
    private static final int FOOTER = 0x7f0b0bb5;
    private static final int HOST_LINES = 0x7f0b09aa;
    private static final int BOTTOM_ROW = 0x7f0b0ca8;
    private static final int ROW_BUTTONS = 0x7f0b0056;
    private static final int DEVICES = 0x7f0b0343;
    private static final int COVER = 0x7f0b0388;
    private static final int TITLE = 0x7f0b0f9f;
    private static final int OWNER = 0x7f0b0ca7;
    static final int LYRICS_BUTTON = View.generateViewId();
    private static final int CAPTION_HEIGHT = 92;
    private static final int BUTTON = 50;
    private static final int ICON = 20;

    private final View hostLines;
    private final FrameLayout holder;
    private LyricsWebView lines;
    private Object card;
    private View cover;
    private boolean playing;
    private boolean drawn = true;

    private PlayerExtras(LinearLayout footer) {
        Context context = footer.getContext();
        hostLines = footer.findViewById(HOST_LINES);
        holder = new FrameLayout(context) {
            @Override public boolean onInterceptTouchEvent(MotionEvent event) {
                return true;
            }
        };
        holder.setVisibility(View.GONE);
        holder.setContentDescription("Open lyrics");
        opensLyrics(holder);
        load();
        footer.addView(holder, 0, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(context, CAPTION_HEIGHT)));
        footer.setClipChildren(false);
        if (footer.getParent() instanceof ViewGroup parent) parent.setClipChildren(false);
        footer.getViewTreeObserver().addOnPreDrawListener(() -> {
            if (holder.getVisibility() == View.VISIBLE) centre(footer);
            return true;
        });
    }

    private void load() {
        JSONObject song = lines == null ? null : lines.song();
        if (lines != null) {
            holder.removeView(lines);
            lines.destroy();
        }
        lines = new LyricsWebView(holder.getContext(), "caption", (command, value) -> {
            if (command.equals("caption")) show(value != 0);
        }, () -> { });
        lines.whenGone(this::load);
        if (song != null) lines.setSong(song);
        holder.addView(lines, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** Rests the lines midway between the bottom of the cover and what follows, by the title's capitals. */
    private void centre(LinearLayout footer) {
        if (!onScreen(cover)) cover = coverOnScreen(footer.getRootView());
        float below = cover == null ? 0 : nextTop(footer);
        if (below == 0) {
            holder.setTranslationY(0);
            return;
        }
        float above = top(cover) + cover.getHeight();
        float middle = top(holder) - holder.getTranslationY() + holder.getHeight() / 2f;
        holder.setTranslationY(Math.round((above + below) / 2f - middle));
    }

    /** Songs with a video show a button between the lines and the title. */
    private float nextTop(LinearLayout footer) {
        for (int i = footer.indexOfChild(holder) + 1; i < footer.getChildCount(); i++) {
            View next = footer.getChildAt(i);
            if (next.getVisibility() != View.VISIBLE || next.getHeight() == 0) continue;
            if (!(next.findViewById(TITLE) instanceof TextView title)) return top(next);
            var capital = new Rect();
            title.getPaint().getTextBounds("H", 0, 1, capital);
            return top(title) + title.getBaseline() - capital.height();
        }
        return 0;
    }

    private static int top(View view) {
        int[] place = new int[2];
        view.getLocationInWindow(place);
        return place[1];
    }

    private static boolean onScreen(View cover) {
        var visible = new Rect();
        return cover != null && cover.isShown() && cover.getHeight() > 0
            && cover.getGlobalVisibleRect(visible) && visible.width() * 2 >= cover.getWidth();
    }

    /** The carousel keeps the covers of the songs either side too. */
    private static View coverOnScreen(View view) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view.getId() == COVER) return onScreen(view) ? view : null;
        if (!(view instanceof ViewGroup group)) return null;
        for (int i = 0; i < group.getChildCount(); i++) {
            View found = coverOnScreen(group.getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    /** Adds both to the player around the given view, once. */
    static PlayerExtras attach(View card) {
        View root = card.getRootView();
        if (!(root.findViewById(FOOTER) instanceof LinearLayout footer)) return null;
        if (footer.getTag(OWNER) instanceof PlayerExtras extras) return extras;
        var extras = new PlayerExtras(footer);
        footer.setTag(OWNER, extras);
        if (footer.findViewById(BOTTOM_ROW) instanceof ViewGroup row) addButton(row);
        return extras;
    }

    static void openDevices() {
        Activity activity = LyricsWindow.player();
        View entry = activity == null ? null : activity.findViewById(DEVICES);
        if (entry != null) entry.performClick();
    }

    void follow(Object card, JSONObject song) {
        this.card = card;
        if (song != null) setSong(song);
    }

    /** Clears the lines when the lyrics card goes, unless another song's card has taken over. */
    void leave(Object card) {
        if (this.card == card) setSong(new JSONObject());
    }

    void setSong(JSONObject song) {
        lines.setSong(song);
    }

    void setPlayback(long position, boolean playing, long duration, long sampledAt) {
        lines.setPlayback(position, playing, duration, sampledAt);
        this.playing = playing;
        updateSpeed();
    }

    void setDrawn(boolean drawn) {
        if (drawn) lines.onResume();
        else lines.onPause();
        this.drawn = drawn;
        updateSpeed();
    }

    private void updateSpeed() {
        ScreenSpeed.set(LyricsWindow.activityOf(holder.getContext()), playing && drawn && holder.isShown());
    }

    private void show(boolean shown) {
        holder.setVisibility(shown ? View.VISIBLE : View.GONE);
        if (hostLines != null) hostLines.setVisibility(shown ? View.GONE : View.VISIBLE);
        updateSpeed();
    }

    private static void addButton(ViewGroup row) {
        View others = row.findViewById(ROW_BUTTONS);
        if (others == null || !(others.getLayoutParams() instanceof ViewGroup.MarginLayoutParams margins)) return;
        Context context = row.getContext();
        int size = dp(context, BUTTON);
        margins.setMarginEnd(margins.getMarginEnd() + size);
        others.setLayoutParams(margins);

        var button = new ImageButton(context);
        button.setId(LYRICS_BUTTON);
        button.setContentDescription("Lyrics");
        button.setBackgroundColor(Color.TRANSPARENT);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setPadding(0, 0, 0, 0);
        button.setImageBitmap(microphone(context));
        opensLyrics(button);
        // The row's constraints are Spotify's own renamed ones, so follow the buttons' place instead.
        row.addView(button, new ViewGroup.LayoutParams(size, size));
        row.getViewTreeObserver().addOnPreDrawListener(() -> {
            button.setTranslationX(others.getRight() - button.getLeft());
            button.setTranslationY(others.getTop() + (others.getHeight() - size) / 2f - button.getTop() - dp(context, 1));
            return true;
        });
    }

    /**
     * Spotify hides or shows its controls when the background is tapped, and takes a tap on a view it did not
     * place itself for one. It stops listening while a touch belongs to a child, so claim taps but not swipes.
     */
    private static void opensLyrics(View view) {
        int slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        float[] start = new float[2];
        view.setOnTouchListener((touched, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                start[0] = event.getRawX();
                start[1] = event.getRawY();
                touched.getParent().requestDisallowInterceptTouchEvent(true);
            } else if (action == MotionEvent.ACTION_MOVE
                && Math.hypot(event.getRawX() - start[0], event.getRawY() - start[1]) > slop) {
                touched.getParent().requestDisallowInterceptTouchEvent(false);
            }
            return false;
        });
        view.setOnClickListener(tapped -> LyricsWindow.open());
    }

    private static Bitmap microphone(Context context) {
        try (InputStream file = context.getAssets().open("lyssna-web/microphone.png")) {
            int size = dp(context, ICON);
            Bitmap icon = Bitmap.createScaledBitmap(BitmapFactory.decodeStream(file), size, size, true);
            icon.setDensity(context.getResources().getDisplayMetrics().densityDpi);
            return icon;
        } catch (IOException error) {
            return null;
        }
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
