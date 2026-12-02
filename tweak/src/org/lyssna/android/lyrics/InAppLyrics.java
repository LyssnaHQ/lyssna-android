package org.lyssna.android.lyrics;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LruCache;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** The shared lyrics element used by both Now Playing and expanded lyrics. */
public final class InAppLyrics {
    private static final String TRACK_PREFIX = "spotify:track:";
    private static final Pattern TRACK_ID = Pattern.compile("[A-Za-z0-9]{22}");
    private static final String FULLSCREEN_VIEW = "org.lyssna.android.fullscreen";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<WeakReference<MediaController>> CONTROLLERS = new ArrayList<>();
    private static final ExecutorService NETWORK = Executors.newSingleThreadExecutor();
    private static final LruCache<String, Optional<String>> CATALOGUE = new LruCache<>(32);
    private static volatile Object playerState;

    private InAppLyrics() {
    }

    public static synchronized void registerSession(MediaSession session) {
        CONTROLLERS.removeIf(reference -> reference.get() == null);
        CONTROLLERS.add(new WeakReference<>(session.getController()));
    }

    public static void registerPlayerState(Object state) {
        playerState = state;
    }

    public static void renderCard(Object element, Object props, Object modifier, Object layout,
                                  Object composer, int changed, int defaults) {
        ComposeBridge bridge = ComposeBridge.INSTANCE;
        try {
            if (bridge != null && props != null && props.getClass().getName().equals("p.yxh0")
                && bridge.render(props, modifier, composer)) return;
        } catch (ReflectiveOperationException error) {
            android.util.Log.w("LyssnaLyrics", "Could not load the Lyssna NPV renderer", error);
        }
        renderOriginal(element, props, modifier, layout, composer, changed, defaults);
    }

    public static void renderFullscreen(Object element, Object props, Object modifier, Object layout,
                                        Object composer, int changed, int defaults) {
        if (props != null && props.getClass().getName().equals("p.yxh0")) {
            try {
                Object params = field(props.getClass(), "a").get(props);
                connectFullscreen(params, "a", "b", composer);
            } catch (ReflectiveOperationException error) {
                android.util.Log.w("LyssnaLyrics", "Could not load the Lyssna fullscreen renderer", error);
            }
        }
        renderOriginal(element, props, modifier, layout, composer, changed, defaults);
    }

    public static void bindFullscreenPage(Object page, Object composer) {
        try {
            connectFullscreen(page, "c", "d", composer);
        } catch (ReflectiveOperationException error) {
            android.util.Log.w("LyssnaLyrics", "Could not read the fullscreen track", error);
        }
    }

    private static void connectFullscreen(Object data, String first, String second, Object composer)
            throws ReflectiveOperationException {
        if (data == null) return;
        Activity activity = FullscreenContext.find(composer);
        if (activity == null) return;
        String id = trackId((String) field(data.getClass(), first).get(data));
        if (id == null) id = trackId((String) field(data.getClass(), second).get(data));
        mountFullscreen(activity, new Binding(id, null, false));
    }

    private static void renderOriginal(Object element, Object props, Object modifier, Object layout,
                                       Object composer, int changed, int defaults) {
        try {
            OriginalCard.METHOD.invoke(null, element, props, modifier, layout, composer, changed, defaults);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Could not render the lyrics card", error);
        }
    }

    private static void mountFullscreen(Activity activity, Binding binding) {
        MAIN.post(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            ViewGroup content = activity.findViewById(android.R.id.content);
            if (content == null) return;
            LyricsPane existing = content.findViewWithTag(FULLSCREEN_VIEW);
            if (existing != null) {
                existing.bind(binding);
                return;
            }
            var nativeViews = new ArrayList<View>();
            var accessibility = new ArrayList<Integer>();
            for (int index = 0; index < content.getChildCount(); index++) {
                View child = content.getChildAt(index);
                nativeViews.add(child);
                accessibility.add(child.getImportantForAccessibility());
            }
            var pane = new LyricsPane(activity, binding, null, activity::finish, showing -> {
                for (int index = 0; index < nativeViews.size(); index++) {
                    nativeViews.get(index).setImportantForAccessibility(showing
                        ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : accessibility.get(index));
                }
            });
            pane.setTag(FULLSCREEN_VIEW);
            content.addView(pane, new FrameLayout.LayoutParams(-1, -1));
        });
    }

    private record FullscreenContext(Method consume, Object contextKey, Object viewKey) {
        private static final FullscreenContext LOCAL = discover();

        private static FullscreenContext discover() {
            try {
                Class<?> locals = Class.forName("androidx.compose.ui.platform.AndroidCompositionLocals_androidKt");
                Method consume = Class.forName("p.pw50").getDeclaredMethod("k", Class.forName("p.gq11"));
                consume.setAccessible(true);
                return new FullscreenContext(consume, field(locals, "b").get(null), field(locals, "f").get(null));
            } catch (ReflectiveOperationException error) {
                android.util.Log.w("LyssnaLyrics", "Could not locate the fullscreen lyrics context", error);
                return null;
            }
        }

        private static Activity find(Object composer) throws ReflectiveOperationException {
            if (LOCAL == null || !LOCAL.consume().getDeclaringClass().isInstance(composer)) return null;
            Activity activity = activity(LOCAL.consume().invoke(composer, LOCAL.contextKey()));
            if (activity != null) return activity;
            Object host = LOCAL.consume().invoke(composer, LOCAL.viewKey());
            return host instanceof View view ? activity(view.getContext()) : null;
        }

        private static Activity activity(Object context) {
            while (context instanceof ContextWrapper wrapper) {
                if (context instanceof Activity activity) return activity;
                Context base = wrapper.getBaseContext();
                if (base == context) break;
                context = base;
            }
            return null;
        }
    }

    private static final class OriginalCard {
        private static final Method METHOD = find();

        private static Method find() {
            try {
                Method method = Class.forName("p.ecy").getDeclaredMethod("c", Class.forName("p.sra"), Object.class,
                    Class.forName("p.tzo0"), Class.forName("p.nhf1"), Class.forName("p.lvk"), int.class, int.class);
                method.setAccessible(true);
                return method;
            } catch (ReflectiveOperationException error) {
                throw new ExceptionInInitializerError(error);
            }
        }
    }

    private static Playing playback(String expectedId) {
        Object state = playerState;
        Playing host = state == null || HostPlayback.METHODS == null ? null : HostPlayback.METHODS.read(state);
        String id = expectedId != null ? expectedId : host == null ? null : host.id();
        Playing platform = sessionPlayback(id);
        if (platform != null) return platform;
        return host != null && host.id().equals(id) ? host : null;
    }

    private static synchronized Playing sessionPlayback(String expectedId) {
        Playing paused = null;
        for (int index = CONTROLLERS.size() - 1; index >= 0; index--) {
            MediaController controller = CONTROLLERS.get(index).get();
            if (controller == null) continue;
            MediaMetadata metadata = controller.getMetadata();
            PlaybackState state = controller.getPlaybackState();
            if (metadata == null || state == null || state.getPosition() < 0) continue;
            String id = trackId(metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_URI));
            if (id == null) id = trackId(metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID));
            if (id == null || (expectedId != null && !expectedId.equals(id))) continue;

            boolean playing = state.getState() == PlaybackState.STATE_PLAYING;
            long position = state.getPosition();
            if (playing && state.getLastPositionUpdateTime() > 0) {
                long elapsed = Math.max(0, SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime());
                position += Math.round(elapsed * (double) state.getPlaybackSpeed());
            }
            var current = new Playing(id, position, playing, metadata.getLong(MediaMetadata.METADATA_KEY_DURATION),
                metadata.getString(MediaMetadata.METADATA_KEY_TITLE), metadata.getString(MediaMetadata.METADATA_KEY_ARTIST),
                metadata.getString(MediaMetadata.METADATA_KEY_ALBUM), metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI),
                controller);
            if (playing) return current;
            if (paused == null && state.getState() == PlaybackState.STATE_PAUSED) paused = current;
        }
        return paused;
    }

    private static String trackId(String uri) {
        if (uri == null) return null;
        String id = uri.startsWith(TRACK_PREFIX) ? uri.substring(TRACK_PREFIX.length()) : uri;
        return TRACK_ID.matcher(id).matches() ? id : null;
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private record Playing(String id, long positionMs, boolean playing, long duration, String title,
                           String artist, String album, String artwork, MediaController controller) {}

    private record HostPlayback(Method track, Method position, Method present, Method value, Method uri,
                                Method duration, Method playing, Method paused, Method metadata) {
        private static final HostPlayback METHODS = findMethods();

        private static HostPlayback findMethods() {
            try {
                Class<?> state = Class.forName("com.spotify.player.model.PlayerState");
                Class<?> track = Class.forName("com.spotify.player.model.ContextTrack");
                Method trackGetter = state.getMethod("track");
                Class<?> optional = trackGetter.getReturnType();
                return new HostPlayback(trackGetter, state.getMethod("position", long.class),
                    optional.getMethod("c"), optional.getMethod("b"), track.getMethod("uri"), state.getMethod("duration"),
                    state.getMethod("isPlaying"), state.getMethod("isPaused"), track.getMethod("metadata"));
            } catch (ReflectiveOperationException error) {
                return null;
            }
        }

        private Object unpack(Object optional) throws ReflectiveOperationException {
            return Boolean.TRUE.equals(present.invoke(optional)) ? value.invoke(optional) : null;
        }

        private Playing read(Object state) {
            try {
                Object currentTrack = unpack(track.invoke(state));
                if (currentTrack == null) return null;
                String id = trackId((String) uri.invoke(currentTrack));
                if (id == null) return null;
                Object time = unpack(position.invoke(state, System.currentTimeMillis()));
                if (!(time instanceof Number elapsed)) return null;
                Object length = unpack(duration.invoke(state));
                boolean active = Boolean.TRUE.equals(playing.invoke(state)) && !Boolean.TRUE.equals(paused.invoke(state));
                Object fields = metadata.invoke(currentTrack);
                Map<?, ?> tags = fields instanceof Map<?, ?> data ? data : Map.of();
                return new Playing(id, elapsed.longValue(), active, length instanceof Number number ? number.longValue() : 0,
                    tag(tags, "title"), tag(tags, "artist_name"), tag(tags, "album_title"), null, null);
            } catch (ReflectiveOperationException | IllegalArgumentException ignored) {
                return null;
            }
        }

        private static String tag(Map<?, ?> tags, String field) {
            return tags.get(field) instanceof String text ? text : "";
        }
    }

    private record ComposeBridge(Class<?> function, Method androidView, Object unit, Field parameters,
                                 Field first, Field second, Field lyrics, Field surface, Object npv,
                                 Field lines, Field lineStart, Field lineText) {
        private static final ComposeBridge INSTANCE = discover();

        private static ComposeBridge discover() {
            try {
                Class<?> function = Class.forName("p.bn50");
                Method view = Class.forName("p.os5").getDeclaredMethod("a", function, Class.forName("p.tzo0"),
                    function, Class.forName("p.lvk"), int.class, int.class);
                view.setAccessible(true);
                Field parameters = field(Class.forName("p.yxh0"), "a");
                Class<?> renderParams = parameters.getType();
                Field layout = field(renderParams, "d");
                Class<?> surface = layout.getType();
                Class<?> line = Class.forName("p.tjh0");
                return new ComposeBridge(function, view, field(Class.forName("p.vel1"), "a").get(null),
                    parameters, field(renderParams, "a"), field(renderParams, "b"), field(renderParams, "c"),
                    layout, field(surface, "d").get(null),
                    field(Class.forName("p.yjh0"), "a"), field(line, "a"), field(line, "b"));
            } catch (ReflectiveOperationException error) {
                android.util.Log.w("LyssnaLyrics", "Spotify lyrics element is unavailable", error);
                return null;
            }
        }

        private boolean render(Object props, Object modifier, Object composer) throws ReflectiveOperationException {
            Object params = parameters.get(props);
            Object mode = surface.get(params);
            if (mode != npv) return false;
            String id = trackId((String) first.get(params));
            if (id == null) id = trackId((String) second.get(params));
            var binding = new Binding(id, lyrics.get(params), true);
            Object factory = function(arg -> new LyricsPane((Context) arg, binding, this, () -> {}, showing -> {}));
            Object update = function(arg -> {
                ((LyricsPane) arg).bind(binding);
                return unit;
            });
            androidView.invoke(null, factory, modifier, update, composer, 0, 0);
            return true;
        }

        private Object function(java.util.function.Function<Object, Object> call) {
            return Proxy.newProxyInstance(function.getClassLoader(), new Class<?>[]{function}, (proxy, method, args) ->
                switch (method.getName()) {
                    case "invoke" -> call.apply(args[0]);
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "Lyssna lyrics content";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        }

        private JSONArray spotifyLyrics(Object source) {
            var converted = new JSONArray();
            if (source != null) {
                try {
                    for (Object line : (List<?>) lines.get(source)) {
                        String text = (String) lineText.get(line);
                        if (text != null && !text.trim().isEmpty()) {
                            converted.put(new JSONObject().put("text", text).put("start_ms", lineStart.getLong(line)));
                        }
                    }
                } catch (ReflectiveOperationException | IllegalArgumentException | JSONException error) {
                    android.util.Log.w("LyssnaLyrics", "Spotify fallback lyrics could not be read", error);
                }
            }
            return converted;
        }
    }

    private record Binding(String trackHint, Object original, boolean compact) {}

    private static final class LyricsPane extends LinearLayout {
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Runnable poll = this::poll;
        private final ComposeBridge bridge;
        private final LyricsWebView view;
        private Binding binding;
        private String requestedTrack;
        private Future<?> lookup;
        private String catalogue;
        private Playing transport;
        private boolean showingFullscreen;

        private LyricsPane(Context context, Binding binding, ComposeBridge bridge, Runnable close,
                           Consumer<Boolean> fullscreenVisibility) {
            super(context);
            this.bridge = bridge;
            setOrientation(VERTICAL);
            boolean fullscreen = !binding.compact();
            if (fullscreen) {
                setBackgroundColor(0xff121212);
                setAlpha(0);
                setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            }
            view = new LyricsWebView(context, fullscreen, this::player, close, showing -> {
                if (!fullscreen || !isAttachedToWindow()) return;
                showingFullscreen = showing;
                setAlpha(showing ? 1 : 0);
                setImportantForAccessibility(showing ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                fullscreenVisibility.accept(showing);
            });
            addView(view, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            bind(binding);
        }

        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            return (binding.compact() || showingFullscreen) && super.dispatchTouchEvent(event);
        }

        void bind(Binding next) {
            if (next.equals(binding)) return;
            boolean sameTrack = binding != null && Objects.equals(binding.trackHint(), next.trackHint());
            binding = next;
            if (!sameTrack) {
                if (lookup != null) lookup.cancel(true);
                requestedTrack = null;
                catalogue = null;
            }
            showSong();
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            view.onResume();
            poll();
        }

        @Override protected void onDetachedFromWindow() {
            main.removeCallbacks(poll);
            if (lookup != null) lookup.cancel(true);
            requestedTrack = null;
            view.onPause();
            super.onDetachedFromWindow();
        }

        @Override protected void onMeasure(int width, int height) {
            if (binding.compact() && MeasureSpec.getMode(height) != MeasureSpec.EXACTLY) {
                int size = dp(292);
                if (MeasureSpec.getMode(height) == MeasureSpec.AT_MOST) {
                    size = Math.min(size, MeasureSpec.getSize(height));
                }
                height = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY);
            }
            super.onMeasure(width, height);
        }

        private void poll() {
            Playing state = playback(binding.trackHint());
            String id = binding.trackHint() != null ? binding.trackHint() : state == null ? null : state.id();
            if (state != null) transport = state;
            if (!Objects.equals(id, requestedTrack)) {
                if (lookup != null) lookup.cancel(true);
                requestedTrack = id;
                catalogue = null;
                showSong();
                if (id != null) lookup = NETWORK.submit(() -> load(id));
            }
            if (state != null) view.setPlayback(state.positionMs(), state.playing(), state.duration());
            main.postDelayed(poll, 125);
        }

        private void showSong() {
            try {
                var song = new JSONObject().put("id", requestedTrack);
                if (transport != null && transport.id().equals(requestedTrack)) {
                    song.put("title", transport.title()).put("artist", transport.artist()).put("album", transport.album())
                        .put("artwork", transport.artwork()).put("duration", transport.duration());
                }
                if (catalogue != null) song.put("catalogue", new JSONObject(catalogue));
                if (bridge != null && binding.original() != null) {
                    song.put("fallback", bridge.spotifyLyrics(binding.original()));
                }
                view.setSong(song);
            } catch (JSONException error) {
                android.util.Log.w("LyssnaLyrics", "Could not read the catalogue data", error);
            }
        }

        private void load(String id) {
            try {
                Optional<String> lyrics = CATALOGUE.get(id);
                if (lyrics == null) {
                    lyrics = new LyssnaLyricsClient().loadSpotifyDocument(id);
                    CATALOGUE.put(id, lyrics);
                }
                lyrics.ifPresent(result -> main.post(() -> {
                    if (isAttachedToWindow() && id.equals(requestedTrack)) {
                        catalogue = result;
                        showSong();
                    }
                }));
            } catch (IOException error) {
                android.util.Log.w("LyssnaLyrics", "The Lyssna catalogue could not be read", error);
            }
        }

        private void player(String action, long value) {
            Playing state = sessionPlayback(requestedTrack);
            if (state == null) return;
            MediaController.TransportControls controls = state.controller().getTransportControls();
            switch (action) {
                case "seek" -> controls.seekTo(Math.max(0, Math.min(value, state.duration() > 0 ? state.duration() : value)));
                case "play" -> controls.play();
                case "pause" -> controls.pause();
                case "next" -> controls.skipToNext();
                case "previous" -> controls.skipToPrevious();
                default -> { }
            }
        }

        private int dp(int value) {
            return Math.round(value * getResources().getDisplayMetrics().density);
        }
    }
}
