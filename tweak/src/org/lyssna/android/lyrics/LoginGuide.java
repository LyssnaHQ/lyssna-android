package org.lyssna.android.lyrics;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/** Helps people who also have Spotify, which takes the finished login before Lyssna gets it. Use from the main thread. */
public final class LoginGuide extends Dialog {
    private static final String LOGIN = "com.spotify.login.loginflowimpl.LoginActivity";
    private static final String SPOTIFY = "com.spotify.music";
    private static final Uri RETURN = Uri.parse("https://auth-callback.spotify.com/r/android/music/login");
    // Spotify 9.2.4 names these spotify_mix_ui_bold and spotify_mix_ui_regular.
    private static final int BOLD = 0x7f090006;
    private static final int REGULAR = 0x7f09000d;
    private static final int MUTED = 0xffb3b3b3;
    private static final int WIDEST = 560;
    private static LoginGuide showing;
    private static boolean closed;

    private final Activity owner;
    private ScrollView sheet;
    private LinearLayout content;

    private LoginGuide(Activity owner) {
        super(owner, android.R.style.Theme_Translucent_NoTitleBar);
        this.owner = owner;
    }

    static void resumed(Activity activity) {
        if (!LOGIN.equals(activity.getClass().getName()) || activity.isFinishing()) return;
        if (showing != null && showing.owner == activity) {
            if (!spotifyTakesLogins(activity)) showing.leave();
        } else if (!closed && activity.getIntent().getData() == null && spotifyTakesLogins(activity)) {
            showing = new LoginGuide(activity);
            showing.show();
        }
    }

    /** Leaves out Google and Facebook, which only accept logins from Spotify's own app. The email box is in this list too. */
    public static Object otherLogins(Object methods) {
        if (!(methods instanceof List<?> all)) return methods;
        try {
            var kept = new ArrayList<Object>();
            for (Object entry : all) {
                Object button = entry.getClass().getField("a").get(entry);
                String name = String.valueOf(button.getClass().getField("a").get(button));
                if (!name.equals("GOOGLE") && !name.equals("FACEBOOK")) kept.add(entry);
            }
            if (kept.size() == all.size()) return methods;
            // The screen only takes the host's own immutable list type.
            var loader = methods.getClass().getClassLoader();
            return Proxy.newProxyInstance(loader, new Class<?>[]{Class.forName("p.g0a0", false, loader)}, (self, method, values) -> {
                if (method.getName().equals("equals") && values[0] == self) return true;
                try {
                    return method.invoke(kept, values);
                } catch (InvocationTargetException failure) {
                    throw failure.getCause();
                }
            });
        } catch (ReflectiveOperationException changed) {
            return methods;
        }
    }

    static void forget(Activity activity) {
        if (showing != null && showing.owner == activity) showing.dismiss();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window window = getWindow();
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        window.setWindowAnimations(0);
        LyricsWindow.drawBehindBars(window);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(0.6f);

        content = new LinearLayout(owner);
        content.setOrientation(LinearLayout.VERTICAL);
        sheet = new ScrollView(owner);
        sheet.setVerticalScrollBarEnabled(false);
        sheet.setClickable(true);
        var shape = new GradientDrawable();
        shape.setColor(0xff1f1f1f);
        float corner = dp(20);
        shape.setCornerRadii(new float[]{corner, corner, corner, corner, 0, 0, 0, 0});
        sheet.setBackground(shape);
        sheet.setClipToOutline(true);
        sheet.addView(content);

        var stage = new FrameLayout(owner);
        int width = Math.min(owner.getResources().getDisplayMetrics().widthPixels, dp(WIDEST));
        stage.addView(sheet, new FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        stage.setOnClickListener(view -> leave());
        stage.setOnApplyWindowInsetsListener((view, insets) -> {
            var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            stage.setPadding(bars.left, bars.top + dp(24), bars.right, 0);
            content.setPadding(dp(20), dp(24), dp(20), Math.max(bars.bottom + dp(12), dp(20)));
            return insets;
        });
        setContentView(stage);
        setOnDismissListener(gone -> {
            if (showing == this) showing = null;
        });
        draw();
        sheet.setTranslationY(owner.getResources().getDisplayMetrics().heightPixels);
        sheet.post(() -> {
            sheet.setTranslationY(sheet.getHeight());
            sheet.animate().translationY(0).setDuration(360).setInterpolator(new PathInterpolator(0.23f, 1, 0.32f, 1));
        });
    }

    @Override public void onBackPressed() {
        leave();
    }

    private void leave() {
        closed = true;
        sheet.animate().translationY(sheet.getHeight()).setDuration(200).withEndAction(this::dismiss);
    }

    private static boolean spotifyTakesLogins(Activity activity) {
        var link = new Intent(Intent.ACTION_VIEW, RETURN).addCategory(Intent.CATEGORY_BROWSABLE);
        var target = activity.getPackageManager().resolveActivity(link, PackageManager.MATCH_DEFAULT_ONLY);
        return target != null && SPOTIFY.equals(target.activityInfo.packageName);
    }

    private void openSettings() {
        Uri spotify = Uri.fromParts("package", SPOTIFY, null);
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                owner.startActivity(new Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, spotify));
                return;
            }
        } catch (ActivityNotFoundException | SecurityException missing) {
            // The app's own settings page leads to the same switch.
        }
        owner.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, spotify));
    }

    private void draw() {
        header("One step before you log in", "Spotify is on this phone too, and it takes your login before Lyssna gets it.");
        step(1, "Tap Open settings below.");
        step(2, Build.VERSION.SDK_INT >= 31 ? "Turn off “Open supported links”." : "Tap “Open by default”, then turn off “Open supported links”.");
        step(3, "Come back here to log in. If your phone asks which app to use, pick Lyssna.");
        note("You can turn it back on once you’re logged in.");
        var buttons = new LinearLayout(owner);
        add(buttons, 24);
        button(buttons, "Not now", false, this::leave);
        button(buttons, "Open settings", true, this::openSettings);
    }

    private void header(String title, String detail) {
        var row = new LinearLayout(owner);
        row.setGravity(Gravity.CENTER_VERTICAL);
        var icon = new ImageView(owner);
        icon.setImageResource(owner.getApplicationInfo().icon);
        icon.setPadding(dp(10), dp(10), dp(10), dp(10));
        icon.setBackground(rounded(0x14ffffff, 12));
        row.addView(icon, new LinearLayout.LayoutParams(dp(48), dp(48)));
        var name = text(title, BOLD, 19, 0xffffffff);
        var place = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        place.setMarginStart(dp(14));
        row.addView(new Middle(name), place);
        content.addView(row);
        add(text(detail, REGULAR, 14, MUTED), 18);
    }

    private void step(int number, String words) {
        var row = new Step(number, text(words, REGULAR, 15, 0xffffffff));
        add(row, number == 1 ? 22 : 16);
    }

    private void note(String words) {
        add(text(words, REGULAR, 13, MUTED), 22);
    }

    private void button(LinearLayout row, String words, boolean primary, Runnable action) {
        var button = new Pill(words, primary ? 0xff000000 : 0xffffffff);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(primary ? 0x33000000 : 0x33ffffff),
            rounded(primary ? 0xff1ed760 : 0x1affffff, 24), null));
        button.setOnClickListener(view -> action.run());
        var place = new LinearLayout.LayoutParams(0, dp(48), 1);
        if (row.getChildCount() > 0) place.setMarginStart(dp(10));
        row.addView(button, place);
    }

    private void add(View view, int above) {
        var place = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        place.topMargin = dp(above);
        content.addView(view, place);
    }

    private GradientDrawable rounded(int color, int radius) {
        var shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private TextView text(String value, int font, int size, int color) {
        var view = new TextView(owner);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setLineSpacing(0, 1.15f);
        view.setTypeface(font(font));
        return view;
    }

    private Typeface font(int id) {
        try {
            return owner.getResources().getFont(id);
        } catch (Resources.NotFoundException missing) {
            return id == BOLD ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT;
        }
    }

    private int dp(int value) {
        return Math.round(value * owner.getResources().getDisplayMetrics().density);
    }

    private static int capital(Paint paint) {
        var bounds = new Rect();
        paint.getTextBounds("H", 0, 1, bounds);
        return bounds.height();
    }

    /** Centres letters rather than lines, whose room for descenders is uneven. */
    private final class Middle extends FrameLayout {
        private final TextView words;

        Middle(TextView words) {
            super(owner);
            this.words = words;
            addView(words);
        }

        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            var lines = words.getLayout();
            float first = lines.getLineBaseline(0) - capital(words.getPaint());
            float last = lines.getLineBaseline(lines.getLineCount() - 1);
            words.setTranslationY(getHeight() / 2f - (first + last) / 2);
        }
    }

    private final class Step extends LinearLayout {
        private final Pill badge;
        private final TextView words;

        Step(int number, TextView words) {
            super(owner);
            this.words = words;
            badge = new Pill(String.valueOf(number), 0xffffffff);
            badge.paint.setTextSize(badge.paint.getTextSize() * 13 / 15);
            badge.setBackground(rounded(0x1affffff, 13));
            badge.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            badge.setClickable(false);
            addView(badge, new LayoutParams(dp(26), dp(26)));
            var place = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
            place.setMarginStart(dp(14));
            place.topMargin = dp(3);
            addView(words, place);
        }

        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            words.setTranslationY(badge.getHeight() / 2f - words.getTop() - words.getBaseline() + capital(words.getPaint()) / 2f);
        }
    }

    private final class Pill extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String words;

        Pill(String words, int color) {
            super(owner);
            this.words = words;
            paint.setColor(color);
            paint.setTypeface(font(BOLD));
            paint.setTextSize(15 * owner.getResources().getDisplayMetrics().scaledDensity);
            paint.setTextAlign(Paint.Align.CENTER);
            setContentDescription(words);
        }

        @Override public CharSequence getAccessibilityClassName() {
            return "android.widget.Button";
        }

        @Override protected void onDraw(Canvas canvas) {
            canvas.drawText(words, getWidth() / 2f, (getHeight() + capital(paint)) / 2f, paint);
        }
    }
}
