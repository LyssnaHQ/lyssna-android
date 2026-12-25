package org.lyssna.android.lyrics;

import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The strip above the mini player that says a new version is out, or has been installed. Use from the main thread. */
final class UpdateBanner extends FrameLayout implements ViewTreeObserver.OnPreDrawListener {
    // Spotify 9.2.4 names these content, now_playing_view_container, navigation_bar, spotify_mix_ui_bold and
    // spotify_mix_ui_regular.
    private static final int APP = 0x7f0b0350;
    private static final int MINI_PLAYER = 0x7f0b0ad8;
    private static final int NAVIGATION = 0x7f0b0a92;
    private static final int BOLD = 0x7f090006;
    private static final int REGULAR = 0x7f09000d;
    private static final int HEIGHT = 64;
    private static final int EDGE = 8;
    private static UpdateBanner showing;

    private final Activity activity;
    private final String message;
    private final LinearLayout words;
    private final TextView title;
    private final TextView detail;
    private boolean entered;

    private UpdateBanner(Activity activity, String version, boolean installed) {
        super(activity);
        this.activity = activity;
        message = version + installed;
        var shape = new GradientDrawable();
        shape.setColor(0xff282828);
        shape.setCornerRadius(dp(12));
        shape.setStroke(Math.max(1, dp(1) / 2), 0x1fffffff);
        setBackground(new InsetDrawable(new RippleDrawable(ColorStateList.valueOf(0x1fffffff), shape, null), dp(EDGE), 0, dp(EDGE), 0));
        setPadding(dp(EDGE), 0, dp(EDGE), 0);
        setElevation(dp(8));
        setOnClickListener(view -> UpdateSheet.open(activity));

        var icon = new ImageView(activity);
        icon.setImageResource(activity.getApplicationInfo().icon);
        addView(icon, at(dp(40), dp(40), Gravity.CENTER_VERTICAL | Gravity.START, dp(12), 0));

        words = new LinearLayout(activity);
        words.setOrientation(LinearLayout.VERTICAL);
        title = text(installed ? "Updated to Lyssna " + version : "Lyssna " + version + " is here", BOLD, 15, Color.WHITE);
        detail = text("Tap to see what’s new", REGULAR, 13, 0xffb3b3b3);
        words.addView(title);
        words.addView(detail);
        ((LinearLayout.LayoutParams) detail.getLayoutParams()).topMargin = dp(3);
        addView(words, at(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL, dp(64), dp(52)));

        var close = new Cross(activity);
        close.setContentDescription("Dismiss");
        close.setOnClickListener(view -> LyssnaUpdates.dismiss(activity));
        addView(close, at(dp(52), LayoutParams.MATCH_PARENT, Gravity.END, 0, 0));
    }

    static void show(Activity activity, String version, boolean installed) {
        if (showing != null && showing.activity == activity && showing.message.equals(version + installed)) return;
        remove();
        var banner = new UpdateBanner(activity, version, installed);
        // Inside the app's own layout, so the side menu pushes and dims the banner with everything else.
        if (!(activity.findViewById(APP) instanceof ViewGroup app)) return;
        banner.setAlpha(0);
        app.addView(banner, new ViewGroup.LayoutParams(LayoutParams.MATCH_PARENT, banner.dp(HEIGHT)));
        showing = banner;
    }

    static void hide() {
        UpdateBanner banner = showing;
        if (banner == null) return;
        showing = null;
        banner.animate().alpha(0).translationYBy(banner.dp(16)).setDuration(180).withEndAction(banner::detach);
    }

    static void forget(Activity activity) {
        if (showing != null && showing.activity == activity) remove();
    }

    private static void remove() {
        if (showing != null) showing.detach();
        showing = null;
    }

    private void detach() {
        if (getParent() instanceof ViewGroup parent) parent.removeView(this);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnPreDrawListener(this);
    }

    @Override protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnPreDrawListener(this);
        super.onDetachedFromWindow();
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        // Centres the letters rather than the lines, whose room for descenders is uneven.
        float first = title.getBaseline() - capital(title);
        float last = detail.getTop() + detail.getBaseline();
        words.setTranslationY(getHeight() / 2f - words.getTop() - (first + last) / 2);
    }

    /** Stays above the mini player, which comes and goes. */
    @Override public boolean onPreDraw() {
        if (showing != this || !(getParent() instanceof View content) || getHeight() == 0) return true;
        int floor = content.getHeight();
        int[] place = new int[2];
        content.getLocationInWindow(place);
        int origin = place[1];
        for (int id : new int[]{MINI_PLAYER, NAVIGATION}) {
            View below = activity.findViewById(id);
            if (below == null || !below.isShown() || below.getHeight() == 0) continue;
            below.getLocationInWindow(place);
            floor = Math.min(floor, place[1] - origin);
        }
        float rest = floor - dp(8) - getBottom();
        if (!entered) {
            entered = true;
            setTranslationY(rest + dp(24));
            animate().alpha(1).setDuration(320).setInterpolator(new PathInterpolator(0.23f, 1, 0.32f, 1))
                .translationY(rest);
        } else if (getAlpha() == 1 && getTranslationY() != rest) {
            animate().cancel();
            setTranslationY(rest);
        }
        return true;
    }

    private static int capital(TextView view) {
        var bounds = new Rect();
        view.getPaint().getTextBounds("H", 0, 1, bounds);
        return bounds.height();
    }

    private TextView text(String value, int font, int size, int color) {
        var view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setSingleLine();
        view.setEllipsize(TextUtils.TruncateAt.END);
        try {
            view.setTypeface(activity.getResources().getFont(font));
        } catch (Resources.NotFoundException missing) {
            view.setTypeface(font == BOLD ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        return view;
    }

    private static LayoutParams at(int width, int height, int gravity, int start, int end) {
        var place = new LayoutParams(width, height, gravity);
        place.setMarginStart(start);
        place.setMarginEnd(end);
        return place;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static final class Cross extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float arm;

        Cross(Context context) {
            super(context);
            float density = getResources().getDisplayMetrics().density;
            arm = 5.5f * density;
            paint.setColor(0xffb3b3b3);
            paint.setStrokeWidth(2 * density);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override protected void onDraw(Canvas canvas) {
            float x = getWidth() / 2f;
            float y = getHeight() / 2f;
            canvas.drawLine(x - arm, y - arm, x + arm, y + arm, paint);
            canvas.drawLine(x - arm, y + arm, x + arm, y - arm, paint);
        }
    }
}
