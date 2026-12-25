package org.lyssna.android.lyrics;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Spotify's player while the lyrics open over it and close again. */
final class PlayerStage {
    // Spotify 9.2.4 names these views player_overlay_header, player_overlay_footer, touch_blocking_container,
    // track_seekbar, seekbar, playback_controls_container and connect_entry_point_container.
    private static final int HEADER = 0x7f0b0bb6;
    private static final int FOOTER = 0x7f0b0bb5;
    private static final int CARDS = 0x7f0b0f8b;
    private static final int SEEK_ROW = 0x7f0b0fa6;
    private static final int SEEK_BAR = 0x7f0b0d73;
    private static final int BUTTONS = 0x7f0b0bb2;
    private static final int DEVICES = 0x7f0b0342;
    private static final String[] BUTTON_NAMES = {"shuffle", "previous", "play", "next", "repeat"};
    private static final float DEVICE_ICON = 23;

    private final Activity activity;
    /** The page draws the seek bar and buttons itself on their way back, so these wait for it. */
    private final List<View> controls = new ArrayList<>();
    private final List<View> rest = new ArrayList<>();

    PlayerStage(Activity activity) {
        this.activity = activity;
        add(rest, HEADER);
        add(rest, CARDS);
        if (!(activity.findViewById(FOOTER) instanceof ViewGroup footer)) return;
        for (int i = 0; i < footer.getChildCount(); i++) {
            View row = footer.getChildAt(i);
            (row.getId() == SEEK_ROW || row.getId() == BUTTONS ? controls : rest).add(row);
        }
    }

    /** Centres of the player's controls, in the lyrics page's pixels. */
    String places() {
        var places = new JSONObject();
        try {
            put(places, "seek", activity.findViewById(SEEK_BAR));
            put(places, "lyrics", activity.findViewById(PlayerExtras.LYRICS_BUTTON));
            View devices = activity.findViewById(DEVICES);
            if (devices != null && devices.isShown()) {
                float density = density();
                int[] at = at(devices);
                places.put("devices", new JSONArray().put(at[0] / density + DEVICE_ICON)
                    .put((at[1] + devices.getHeight() / 2f) / density));
            }
            if (activity.findViewById(BUTTONS) instanceof ViewGroup row) {
                var buttons = new ArrayList<View>();
                for (int i = 0; i < row.getChildCount(); i++) {
                    View button = row.getChildAt(i);
                    if (button.isShown() && button.getWidth() > 0) buttons.add(button);
                }
                buttons.sort(Comparator.comparingInt(View::getLeft));
                if (buttons.size() == BUTTON_NAMES.length) {
                    for (int i = 0; i < BUTTON_NAMES.length; i++) put(places, BUTTON_NAMES[i], buttons.get(i));
                }
            }
        } catch (JSONException error) {
            return "{}";
        }
        return places.toString();
    }

    void hide() {
        for (View view : controls) view.setAlpha(0);
        for (View view : rest) view.setAlpha(0);
    }

    void fadeIn(long duration) {
        for (View view : rest) view.animate().alpha(1).setDuration(duration);
    }

    void show() {
        for (View view : controls) view.setAlpha(1);
        for (View view : rest) {
            view.animate().cancel();
            view.setAlpha(1);
        }
    }

    private void add(List<View> views, int id) {
        View view = activity.findViewById(id);
        if (view != null) views.add(view);
    }

    private void put(JSONObject places, String name, View view) throws JSONException {
        if (view == null || !view.isShown() || view.getWidth() == 0) return;
        int[] at = at(view);
        places.put(name, new JSONArray().put((at[0] + view.getWidth() / 2f) / density())
            .put((at[1] + view.getHeight() / 2f) / density()));
    }

    private static int[] at(View view) {
        int[] at = new int[2];
        view.getLocationInWindow(at);
        return at;
    }

    private float density() {
        return activity.getResources().getDisplayMetrics().density;
    }
}
