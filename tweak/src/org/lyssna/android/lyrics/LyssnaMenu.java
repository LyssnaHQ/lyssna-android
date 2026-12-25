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
    // The rest are Compose's vector image builder, its path, path builder and solid colour, and an icon's two sizes.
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
    private static final String VECTOR = "p.yx90";
    private static final String PATH = "p.qsm1";
    private static final String PATH_BUILDER = "p.m5t";
    private static final String COLOUR = "p.qwd1";
    private static final String ICON = "p.kdz";
    private static final String DRAWING = "p.cbz";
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
            rows.add(at, provider(flow(row(lyssnaIcon(), R.string.lyssna_settings, SETTINGS_LINK))));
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
        if (row == null) UPDATE_ROWS.put(title, row = row(icon(DOWNLOAD), title, UPDATES_LINK));
        return row;
    }

    private static Object row(Object icon, int title, String link) throws ReflectiveOperationException {
        Object place = type(PLACE).getField("c").get(null);
        Object event = implement(EVENT, (proxy, method, args) -> method.getName().equals("b") ? place : null);
        // Spotify would log what this returns as its own interaction.
        Object handler = implement(HANDLER, (proxy, method, args) -> null);
        Object action = type(ACTION).getConstructor(type(EVENT), type(HANDLER)).newInstance(event, handler);
        for (Constructor<?> constructor : type(ROW).getConstructors()) {
            if (constructor.getParameterCount() != 7) continue;
            return constructor.newInstance(icon, title, link, null, action, null, PLAIN);
        }
        throw new NoSuchMethodException(ROW);
    }

    private static Object icon(String name) throws ReflectiveOperationException {
        return type(name).getField("c").get(null);
    }

    /** Lyssna's microphone, drawn as heavy as Spotify's icons beside it. */
    private static Object lyssnaIcon() throws ReflectiveOperationException {
        try {
            Object vector = type(VECTOR).getConstructor(String.class, float.class, float.class, float.class, float.class,
                long.class, int.class, boolean.class, int.class).newInstance("Lyssna", 24f, 24f, 24f, 24f, 0L, 0, false, 0x60);
            Object colour = type(COLOUR).getConstructor(long.class).newInstance(0xff000000L << 32);
            Object path = type(PATH).getConstructors()[0].newInstance("", microphone(), 0, null, 1f, colour, 1f, 2f, 1, 1,
                4f, 0f, 1f, 0f);
            Object group = read(type(VECTOR), "j", vector);
            @SuppressWarnings("unchecked") var paths = (List<Object>) read(group.getClass(), "j", group);
            paths.add(path);
            Object image = type(VECTOR).getMethod("b").invoke(vector);
            Object drawing = type(DRAWING).getConstructor(image.getClass(), image.getClass()).newInstance(image, image);

            // Spotify's icons are singletons of a sealed type, so a new one has to skip the constructor.
            Class<?> unsafe = Class.forName("sun.misc.Unsafe");
            Object icon = unsafe.getMethod("allocateInstance", Class.class)
                .invoke(read(unsafe, "theUnsafe", null), type(MICROPHONE));
            for (String size : List.of("a", "b")) {
                var field = type(ICON).getDeclaredField(size);
                field.setAccessible(true);
                field.set(icon, drawing);
            }
            return icon;
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w("LyssnaLyrics", "Could not draw Lyssna's menu icon", error);
            return icon(MICROPHONE);
        }
    }

    /** The mark's outline, moved so that it is centred in 24 by 24. */
    private static Object microphone() throws ReflectiveOperationException {
        Object path = type(PATH_BUILDER).getConstructor(byte.class).newInstance((byte) 2);
        draw(path, "m", 10.094f, 7.583f);
        draw(path, "l", -5.994f, 8.19f);
        arc(path, 1, false, 0.1f, 1.298f);
        draw(path, "l", 0.817f, 0.818f);
        arc(path, 1, false, 1.314f, 0.087f);
        draw(path, "l", 7.853f, -5.994f);
        draw(path, "m", 15.594f, 21.156f);
        draw(path, "h", -1, -0.674f, -2.128f, -1.174f, -3.5f, -1.174f);
        draw(path, "h", -2.058f, 0, -3.928f, 2.356f, -6, 2);
        draw(path, "h", -2.072f, -0.356f, -2.775f, -3.369f, -1.5f, -4.5f);
        draw(path, "m", 20.094f, 6.982f);
        arc(path, 5, true, -10, 0);
        arc(path, 5, true, 10, 0);
        type(PATH_BUILDER).getMethod("f").invoke(path);
        return read(type(PATH_BUILDER), "a", path);
    }

    private static void draw(Object path, String step, float... numbers) throws ReflectiveOperationException {
        var types = new Class<?>[numbers.length];
        var values = new Object[numbers.length];
        for (int index = 0; index < numbers.length; index++) {
            types[index] = float.class;
            values[index] = numbers[index];
        }
        path.getClass().getMethod(step, types).invoke(path, values);
    }

    private static void arc(Object path, float radius, boolean clockwise, float x, float y) throws ReflectiveOperationException {
        path.getClass().getMethod("d", float.class, float.class, boolean.class, boolean.class, float.class, float.class)
            .invoke(path, radius, radius, false, clockwise, x, y);
    }

    private static Object read(Class<?> owner, String name, Object from) throws ReflectiveOperationException {
        var field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(from);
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
