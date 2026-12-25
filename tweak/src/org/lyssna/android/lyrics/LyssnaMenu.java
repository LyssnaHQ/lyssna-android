package org.lyssna.android.lyrics;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Lyssna's rows in Spotify's side menu. */
public final class LyssnaMenu {
    // Spotify 9.2.4 names these: a row's provider, the row, its action, a two-argument function, an interaction
    // event and its place in the page, a MutableStateFlow, and the Microphone24 and Download24 icons.
    private static final String PROVIDER = "p.x6c1";
    private static final String ROW = "p.t6c1";
    private static final String ACTION = "p.s6c1";
    private static final String HANDLER = "p.pn50";
    private static final String EVENT = "p.e2l1";
    private static final String PLACE = "p.i0l1";
    private static final String FLOW = "p.ghf1";
    /** The provider of "Your Premium". */
    private static final String PREMIUM = "p.t2r1";
    private static final String MICROPHONE = "p.w7z";
    private static final String DOWNLOAD = "p.s5z";
    /** Tells Spotify's row to leave its newness badge and accessory out. */
    private static final int PLAIN = 0x52;
    private static final String SETTINGS_LINK = "lyssna:settings";
    private static final String UPDATES_LINK = "lyssna:updates";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<Integer, Object> UPDATE_ROWS = new HashMap<>();
    private static Object updates;

    private LyssnaMenu() {
    }

    /** Adds the rows below "Your Premium", or after Spotify's own when that is missing. */
    public static List<?> withRows(List<?> providers) {
        try {
            var rows = new ArrayList<Object>(providers);
            int at = rows.size();
            for (int index = 0; index < rows.size(); index++) {
                if (rows.get(index).getClass().getName().equals(PREMIUM)) at = index + 1;
            }
            rows.add(at, provider(flow(row(MICROPHONE, R.string.lyssna_settings, SETTINGS_LINK))));
            if (LyssnaUpdates.supported()) {
                updates = flow(updateRow());
                rows.add(at + 1, provider(updates));
            }
            return rows;
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w("LyssnaLyrics", "Could not add to the side menu", error);
            return providers;
        }
    }

    /** Opens a Lyssna link. Spotify handles any other. */
    public static boolean opens(String link) {
        if (SETTINGS_LINK.equals(link)) {
            MAIN.post(() -> {
                Activity activity = LyssnaUpdates.front();
                if (activity != null) LyssnaSettingsActivity.open(activity);
            });
        } else if (UPDATES_LINK.equals(link)) {
            MAIN.post(LyssnaUpdates::ask);
        } else {
            return false;
        }
        return true;
    }

    /** Matches the row's words to the updater. Use from the main thread. */
    static void updateChanged() {
        if (updates == null) return;
        try {
            updates.getClass().getMethod("l", Object.class).invoke(updates, updateRow());
        } catch (ReflectiveOperationException error) {
            Log.w("LyssnaLyrics", "Could not change the side menu", error);
        }
    }

    private static Object updateRow() throws ReflectiveOperationException {
        int title = LyssnaUpdates.menuTitle();
        Object row = UPDATE_ROWS.get(title);
        if (row == null) UPDATE_ROWS.put(title, row = row(DOWNLOAD, title, UPDATES_LINK));
        return row;
    }

    private static Object row(String icon, int title, String link) throws ReflectiveOperationException {
        Object place = type(PLACE).getField("c").get(null);
        Object event = implement(EVENT, (proxy, method, args) -> method.getName().equals("b") ? place : null);
        // Spotify would log what this returns as its own interaction.
        Object handler = implement(HANDLER, (proxy, method, args) -> null);
        Object action = type(ACTION).getConstructor(type(EVENT), type(HANDLER)).newInstance(event, handler);
        for (Constructor<?> constructor : type(ROW).getConstructors()) {
            if (constructor.getParameterCount() != 7) continue;
            return constructor.newInstance(type(icon).getField("c").get(null), title, link, null, action, null, PLAIN);
        }
        throw new NoSuchMethodException(ROW);
    }

    private static Object flow(Object row) throws ReflectiveOperationException {
        return type(FLOW).getConstructor(Object.class).newInstance(row);
    }

    private static Object provider(Object flow) throws ReflectiveOperationException {
        return implement(PROVIDER, (proxy, method, args) -> flow);
    }

    private static Object implement(String name, InvocationHandler calls) throws ReflectiveOperationException {
        Class<?> type = type(name);
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) ->
            method.getDeclaringClass() == Object.class ? basics(proxy, method, args) : calls.invoke(proxy, method, args));
    }

    private static Object basics(Object proxy, Method method, Object[] args) {
        return switch (method.getName()) {
            case "equals" -> proxy == args[0];
            case "hashCode" -> System.identityHashCode(proxy);
            default -> "Lyssna menu row";
        };
    }

    private static Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName(name);
    }
}
