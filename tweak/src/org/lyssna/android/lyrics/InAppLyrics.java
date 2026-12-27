package org.lyssna.android.lyrics;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.util.LruCache;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.LinearLayout;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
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
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** The shared lyrics element used by both Now Playing and expanded lyrics. */
public final class InAppLyrics {
    private static final String TRACK_PREFIX = "spotify:track:";
    private static final Pattern TRACK_ID = Pattern.compile("[A-Za-z0-9]{22}");
    private static final List<WeakReference<MediaController>> CONTROLLERS = new ArrayList<>();
    private static final ExecutorService NETWORK = Executors.newFixedThreadPool(3);
    private static final LruCache<String, Answer> CATALOGUE = new LruCache<>(32);
    private static final long MISS_LIFETIME_MS = 5 * 60_000;
    private static final long[] RETRY_MS = {3_000, 10_000, 30_000, 60_000};
    private static volatile Object playerState;
    private static volatile RecentPlayback lastPlayback;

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
        if (bridge == null || props == null || !props.getClass().getName().equals("p.yxh0")) return;
        try {
            bridge.render(props, modifier, composer);
        } catch (ReflectiveOperationException error) {
            android.util.Log.w("LyssnaLyrics", "Could not load the Lyssna NPV renderer", error);
        }
    }

    /** Called while Compose draws the card's title, which then redraws whenever the lyrics' source changes. */
    public static String cardTitle(String title) {
        return CardTitle.fromLyssna() ? "Lyssna Lyrics" : title;
    }

    public static void renderFullscreen(Object element, Object props, Object modifier, Object layout,
                                        Object composer, int changed, int defaults) {
        ComposeBridge bridge = ComposeBridge.INSTANCE;
        if (bridge == null) return;
        try {
            bridge.renderPage(modifier, composer);
        } catch (ReflectiveOperationException error) {
            android.util.Log.w("LyssnaLyrics", "Could not load the Lyssna fullscreen renderer", error);
        }
    }

    public static Object missingLyrics(Object failure) {
        return MissingLyrics.STATE;
    }

    public static Object missingNpvCard(String trackUri, String playbackId) {
        return MissingLyrics.npvCard(trackUri, playbackId);
    }

    public static Object fallbackLyricsSingle(Object single) {
        return MissingLyrics.fallbackSingle(single);
    }

    /** Drops the quiz, puts lyrics first and About the song under About the artist, and adds the lyrics card Spotify leaves out for some songs. */
    public static Iterable<?> arrangeSections(Iterable<?> sections, Object track) {
        try {
            Class<?> type = Class.forName("com.spotify.scrollsita.v1.Section");
            Method kind = type.getMethod("K");
            List<Object> listed = new ArrayList<>();
            Object lyrics = null;
            Object artist = null;
            Object aboutSong = null;
            for (Object section : sections) {
                String name = String.valueOf(kind.invoke(section));
                if ("QUIZ".equals(name)) {
                    android.util.Log.i("LyssnaLyrics", "Removed the quiz card");
                    continue;
                }
                if ("LYRICS".equals(name)) lyrics = section;
                if ("CREATOR_BIO".equals(name)) artist = section;
                // Spotify's own name for About the song.
                if ("MARTINI_ENTRY_POINT".equals(name)) aboutSong = section;
                listed.add(section);
            }
            if (artist != null && aboutSong != null) {
                listed.remove(aboutSong);
                listed.add(listed.indexOf(artist) + 1, aboutSong);
            }
            boolean isTrack = String.valueOf(track.getClass().getMethod("uri").invoke(track)).startsWith(TRACK_PREFIX);
            if (lyrics == null && !isTrack) return listed;
            if (lyrics == null) {
                Class<?> content = Class.forName("com.spotify.scrollsita.v1.Lyrics");
                lyrics = blank(type);
                type.getMethod("E0", content).invoke(lyrics, blank(content));
                android.util.Log.i("LyssnaLyrics", "Spotify listed no lyrics card; added one");
            }
            listed.remove(lyrics);
            for (Object section : listed) keepBelowLyrics(section);
            listed.add(0, lyrics);
            return listed;
        } catch (ReflectiveOperationException | RuntimeException error) {
            android.util.Log.w("LyssnaLyrics", "Could not arrange the Now Playing cards", error);
            return sections;
        }
    }

    /** Spotify can move a card such as Up next to the top partway through a song; stop it one place lower. */
    private static void keepBelowLyrics(Object section) throws ReflectiveOperationException {
        Object info = section.getClass().getMethod("J").invoke(section);
        Object condition = info.getClass().getMethod("o").invoke(info);
        Object move = condition.getClass().getMethod("p").invoke(condition);
        boolean moves = (boolean) move.getClass().getMethod("q").invoke(move);
        if (!moves || (int) move.getClass().getMethod("p").invoke(move) != 0) return;
        var position = move.getClass().getDeclaredField("targetPosition_");
        position.setAccessible(true);
        position.setInt(move, 1);
        android.util.Log.i("LyssnaLyrics", "Keeping a promoted card below the lyrics");
    }

    private static Object blank(Class<?> message) throws ReflectiveOperationException {
        var constructor = message.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    public static void mountFullscreen(Activity activity) {
        activity.setContentView(new LyricsPane(activity, false, recentPlayback(), activity::finish));
    }

    static LyricsPane fullscreenPane(Context context, String places, Runnable close, Runnable drawn, Runnable afterEnter, Runnable left) {
        var pane = new LyricsPane(context, false, recentPlayback(), close);
        pane.setBackgroundColor(Color.TRANSPARENT);
        pane.places = places;
        pane.drawn = drawn;
        pane.afterEnter = afterEnter;
        pane.left = left;
        return pane;
    }

    static JSONObject currentSong() throws JSONException {
        var recent = lastPlayback;
        return recent == null ? null : new JSONObject()
            .put("uri", TRACK_PREFIX + recent.state().id()).put("title", recent.state().title())
            .put("artist", recent.state().artist()).put("artwork", recent.state().artwork());
    }

    private static Playing recentPlayback() {
        var recent = lastPlayback;
        return recent != null && SystemClock.elapsedRealtime() - recent.observedAt() < 5000 ? recent.state() : null;
    }

    private static void goBack(Context context) {
        Activity activity = LyricsWindow.activityOf(context);
        if (activity != null) activity.onBackPressed();
    }

    private static Playing playback(String expectedId) {
        Object state = playerState;
        Playing host = state == null || HostPlayback.METHODS == null ? null : HostPlayback.METHODS.read(state);
        Playing platform = sessionPlayback(expectedId);
        if (platform != null && (host == null || expectedId != null || platform.playing() || platform.id().equals(host.id()))) {
            String artwork = platform.artwork();
            String isrc = platform.isrc();
            if (host != null && platform.id().equals(host.id())) {
                if ((artwork == null || !artwork.startsWith("https://")) && host.artwork() != null) artwork = host.artwork();
                if (isrc == null && host.isrc() != null) isrc = host.isrc();
            }
            if (!Objects.equals(artwork, platform.artwork()) || !Objects.equals(isrc, platform.isrc())) {
                return new Playing(platform.id(), platform.positionMs(), platform.playing(), platform.duration(),
                    platform.sampledAt(), platform.title(), platform.artist(), platform.album(), artwork, isrc,
                    platform.controller());
            }
            return platform;
        }
        return host != null && (expectedId == null || host.id().equals(expectedId)) ? host : null;
    }

    /** The playback buttons' state, as JSON for the lyrics page. */
    private static String controls(Playing playing) {
        var result = new JSONObject();
        try {
            Object state = playerState;
            if (state != null) {
                Object options = Class.forName("com.spotify.player.model.PlayerState").getMethod("options").invoke(state);
                Class<?> type = Class.forName("com.spotify.player.model.PlayerOptions");
                boolean track = (boolean) type.getMethod("repeatingTrack").invoke(options);
                boolean context = (boolean) type.getMethod("repeatingContext").invoke(options);
                result.put("shuffle", type.getMethod("shufflingContext").invoke(options))
                    .put("repeat", track ? "track" : context ? "context" : "off");
            }
            result.put("remote", playing != null && playing.controller() != null && playing.controller().getPlaybackInfo() != null
                && playing.controller().getPlaybackInfo().getPlaybackType() == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE);
        } catch (ReflectiveOperationException | JSONException error) {
            return "{}";
        }
        return result.toString();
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
            long sampledAt = SystemClock.elapsedRealtime();
            if (playing && state.getLastPositionUpdateTime() > 0) {
                long elapsed = Math.max(0, sampledAt - state.getLastPositionUpdateTime());
                position += Math.round(elapsed * (double) state.getPlaybackSpeed());
            }
            var current = new Playing(id, position, playing, metadata.getLong(MediaMetadata.METADATA_KEY_DURATION),
                sampledAt,
                metadata.getString(MediaMetadata.METADATA_KEY_TITLE), metadata.getString(MediaMetadata.METADATA_KEY_ARTIST),
                metadata.getString(MediaMetadata.METADATA_KEY_ALBUM),
                sessionArtwork(metadata),
                null,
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

    private static String sessionArtwork(MediaMetadata metadata) {
        for (String key : List.of(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI,
            MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)) {
            String url = artworkUrl(metadata.getString(key));
            if (url != null) return url;
        }
        return null;
    }

    /** The cover Spotify gives Android for its media controls, as a data URL. */
    private static String picture(Playing playing) {
        MediaMetadata metadata = playing.controller() == null ? null : playing.controller().getMetadata();
        if (metadata == null || !playing.id().equals(trackId(metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_URI)))
            && !playing.id().equals(trackId(metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)))) return null;
        for (String key : List.of(MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_ART,
            MediaMetadata.METADATA_KEY_DISPLAY_ICON)) {
            Bitmap cover = metadata.getBitmap(key);
            if (cover == null) continue;
            var jpeg = new ByteArrayOutputStream();
            if (cover.compress(Bitmap.CompressFormat.JPEG, 88, jpeg)) {
                return "data:image/jpeg;base64," + Base64.encodeToString(jpeg.toByteArray(), Base64.NO_WRAP);
            }
        }
        return null;
    }

    private static String artworkUrl(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        if (raw.startsWith("spotify:image:")) {
            return "https://i.scdn.co/image/" + raw.substring("spotify:image:".length());
        }
        return raw.startsWith("https://") ? raw : null;
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class MissingLyrics {
        private static final Object EMPTY = emptyLyrics();
        private static final Object STATE = create();

        private static Object emptyLyrics() {
            try {
                Object fallback = field(Class.forName("p.nkh0"), "k").get(null);
                return field(fallback.getClass(), "a").get(fallback);
            } catch (ReflectiveOperationException error) {
                android.util.Log.w("LyssnaLyrics", "Could not read empty host lyrics", error);
                return null;
            }
        }

        private static Object create() {
            try {
                if (EMPTY == null) throw new IllegalStateException("Empty host lyrics unavailable");
                var loaded = Class.forName("p.kkh0").getDeclaredConstructor(Class.forName("p.nyh"));
                loaded.setAccessible(true);
                return loaded.newInstance(EMPTY);
            } catch (ReflectiveOperationException | IllegalStateException error) {
                android.util.Log.w("LyssnaLyrics", "Could not keep the NPV lyrics card", error);
                try {
                    return field(Class.forName("p.jkh0"), "a").get(null);
                } catch (ReflectiveOperationException ignored) {
                    throw new IllegalStateException("The host lyrics state is unavailable", error);
                }
            }
        }

        private static Object npvCard(String trackUri, String playbackId) {
            try {
                if (EMPTY == null) throw new IllegalStateException("Empty host lyrics unavailable");
                var card = Class.forName("p.l6g0").getDeclaredConstructor(
                    String.class, String.class, String.class, Class.forName("p.nyh"));
                card.setAccessible(true);
                return card.newInstance(trackUri, playbackId, null, EMPTY);
            } catch (ReflectiveOperationException | IllegalStateException error) {
                android.util.Log.w("LyssnaLyrics", "Could not build fallback NPV lyrics card", error);
                try {
                    return field(Class.forName("p.k6g0"), "a").get(null);
                } catch (ReflectiveOperationException ignored) {
                    throw new IllegalStateException("The host NPV lyrics card state is unavailable", error);
                }
            }
        }

        private static Object fallbackSingle(Object single) {
            if (single == null || EMPTY == null) return single;
            try {
                Class<?> type = Class.forName("io.reactivex.rxjava3.core.Single");
                Object fallback = type.getMethod("just", Object.class).invoke(null, EMPTY);
                // The host drops any card that is not ready within two seconds.
                Object limited = type.getMethod("timeout", long.class, TimeUnit.class,
                    Class.forName("io.reactivex.rxjava3.core.SingleSource")).invoke(single, 1000L, TimeUnit.MILLISECONDS, fallback);
                return type.getMethod("onErrorReturnItem", Object.class).invoke(limited, EMPTY);
            } catch (ReflectiveOperationException error) {
                android.util.Log.w("LyssnaLyrics", "Could not attach fallback lyrics to scroll card loader", error);
                return single;
            }
        }
    }

    private record Answer(Optional<String> lyrics, long at) {
        private boolean fresh() {
            return lyrics.isPresent() || SystemClock.elapsedRealtime() - at < MISS_LIFETIME_MS;
        }
    }

    private record RecentPlayback(Playing state, long observedAt) {}

    private record Playing(String id, long positionMs, boolean playing, long duration, long sampledAt, String title,
                           String artist, String album, String artwork, String isrc, MediaController controller) {
        /** Spotify names a new song before it gives its cover, so what was shown may need showing again. */
        private boolean describedLike(Playing shown) {
            return shown != null && id.equals(shown.id) && duration == shown.duration && Objects.equals(title, shown.title)
                && Objects.equals(artist, shown.artist) && Objects.equals(album, shown.album)
                && (artwork == null || artwork.equals(shown.artwork));
        }
    }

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
                long sampledAt = SystemClock.elapsedRealtime();
                Object time = unpack(position.invoke(state, System.currentTimeMillis()));
                if (!(time instanceof Number elapsed)) return null;
                Object length = unpack(duration.invoke(state));
                boolean active = Boolean.TRUE.equals(playing.invoke(state)) && !Boolean.TRUE.equals(paused.invoke(state));
                Object fields = metadata.invoke(currentTrack);
                Map<?, ?> tags = fields instanceof Map<?, ?> data ? data : Map.of();
                return new Playing(id, elapsed.longValue(), active, length instanceof Number number ? number.longValue() : 0,
                    sampledAt, tag(tags, "title"), tag(tags, "artist_name"), tag(tags, "album_title"),
                    artworkUrl(tag(tags, "image_url")), tag(tags, "isrc"), null);
            } catch (ReflectiveOperationException | IllegalArgumentException ignored) {
                return null;
            }
        }

        private static String tag(Map<?, ?> tags, String field) {
            return tags.get(field) instanceof String text ? text : "";
        }
    }

    private record ComposeBridge(Class<?> function, Method androidView, Object unit, Object emptyModifier,
                                 Field parameters, Field first, Field second) {
        private static final ComposeBridge INSTANCE = discover();

        private static ComposeBridge discover() {
            try {
                Class<?> function = Class.forName("p.bn50");
                Method view = Class.forName("p.os5").getDeclaredMethod("a", function, Class.forName("p.tzo0"),
                    function, Class.forName("p.lvk"), int.class, int.class);
                view.setAccessible(true);
                Field parameters = field(Class.forName("p.yxh0"), "a");
                Class<?> renderParams = parameters.getType();
                return new ComposeBridge(function, view, field(Class.forName("p.vel1"), "a").get(null),
                    field(Class.forName("p.qzo0"), "a").get(null), parameters, field(renderParams, "a"),
                    field(renderParams, "b"));
            } catch (ReflectiveOperationException error) {
                android.util.Log.w("LyssnaLyrics", "Spotify lyrics element is unavailable", error);
                return null;
            }
        }

        private void render(Object props, Object modifier, Object composer) throws ReflectiveOperationException {
            Object params = parameters.get(props);
            String firstId = trackId((String) first.get(params));
            String id = firstId != null ? firstId : trackId((String) second.get(params));
            Object factory = function(arg -> new LyricsPane((Context) arg, true, null, () -> {}));
            Object update = function(arg -> {
                ((LyricsPane) arg).trackHint = id;
                return unit;
            });
            androidView.invoke(null, factory, modifier, update, composer, 0, 0);
        }

        private void renderPage(Object modifier, Object composer) throws ReflectiveOperationException {
            Object factory = function(arg -> {
                Context context = (Context) arg;
                return new LyricsPane(context, false, recentPlayback(), () -> goBack(context));
            });
            Object update = function(arg -> unit);
            androidView.invoke(null, factory, modifier != null ? modifier : emptyModifier, update, composer, 0, 0);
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
    }

    private static final class SourceLoader implements LyricSources.Loader {
        private final LyssnaLyricsClient client;
        private final String id;
        private final Playing song;
        private final List<String> sources;
        private String isrc;
        private LyssnaLyricsClient.Recording recording;
        private IOException unidentified;
        private boolean identified;
        private boolean guessed;
        private boolean appleAnswered;

        private SourceLoader(LyssnaLyricsClient client, String id, Playing song, List<String> sources) {
            this.client = client;
            this.id = id;
            this.song = song;
            this.sources = sources;
            isrc = song == null || song.isrc() == null || song.isrc().isEmpty() ? null : song.isrc();
        }

        @Override public Optional<String> load(String source) throws IOException {
            long duration = song == null ? 0 : song.duration();
            switch (source) {
                case "lyssna" -> {
                    boolean withApple = LyricSources.catalogueCoversApple(sources);
                    Optional<String> lyrics = client.loadSpotifyDocument(id, isrc, duration, !withApple);
                    if (isrc == null && !lyrics.map(LyricsPane::isLyssnaSource).orElse(false)) {
                        identify();
                        if (recording != null && recording.songId() != null) {
                            Optional<String> song = client.loadSongDocument(recording.songId());
                            if (song.isPresent()) return song;
                        }
                        if (lyrics.isEmpty() && resolveIsrc() != null) {
                            lyrics = client.loadSpotifyDocument(id, isrc, duration, !withApple);
                        }
                        if (lyrics.isEmpty() && unidentified != null) throw unidentified;
                    }
                    appleAnswered = withApple && lyrics.isPresent();
                    return lyrics;
                }
                case "apple" -> {
                    if (appleAnswered) return Optional.empty();
                    return client.loadAppleTrackDocument(resolveIsrc(), song == null ? null : song.title(),
                        song == null ? null : song.artist(), duration);
                }
                case "lrcred" -> {
                    return resolveIsrc() == null ? Optional.empty()
                        : client.loadLrcRedDocument(isrc, null, null, duration);
                }
                case "spotify" -> {
                    return HostLyrics.load(id, duration);
                }
                default -> {
                    return Optional.empty();
                }
            }
        }

        private void identify() {
            if (identified) return;
            identified = true;
            try {
                recording = client.identify(id).orElse(null);
                if (recording != null && !recording.isrcs().isEmpty()) isrc = recording.isrcs().get(0);
            } catch (IOException error) {
                unidentified = error;
            }
        }

        private String resolveIsrc() throws IOException {
            if (isrc == null) identify();
            if (isrc == null && !guessed && song != null) {
                isrc = client.resolveIsrc(null, song.title(), song.artist(), song.duration());
                guessed = true;
            }
            return isrc;
        }
    }

    /** Spotify's build of Compose's mutableStateOf, read by the title and set by the lyrics under it. */
    private static final class CardTitle {
        private static final Object STATE = create();

        private static Object create() {
            try {
                return Class.forName("p.wi71").getMethod("J", Object.class).invoke(null, false);
            } catch (ReflectiveOperationException error) {
                android.util.Log.w("LyssnaLyrics", "Could not track the lyrics card's title", error);
                return null;
            }
        }

        static boolean fromLyssna() {
            try {
                return STATE != null && (boolean) STATE.getClass().getMethod("getValue").invoke(STATE);
            } catch (ReflectiveOperationException error) {
                return false;
            }
        }

        static void set(boolean fromLyssna) {
            try {
                if (STATE != null) STATE.getClass().getMethod("setValue", Object.class).invoke(STATE, fromLyssna);
            } catch (ReflectiveOperationException error) {
                android.util.Log.w("LyssnaLyrics", "Could not change the lyrics card's title", error);
            }
        }
    }

    private static JSONObject describe(String id, String status, Playing playing, String catalogue) throws JSONException {
        var song = new JSONObject().put("id", id).put("status", status);
        if (playing != null && playing.id().equals(id)) {
            song.put("title", playing.title()).put("artist", playing.artist()).put("album", playing.album())
                .put("artwork", playing.artwork()).put("duration", playing.duration());
        }
        if (catalogue != null) song.put("catalogue", new JSONObject(catalogue));
        return song;
    }

    private static LyssnaLyricsClient clientFor(Context context) {
        SharedPreferences prefs = context.getApplicationContext().getSharedPreferences("lyssna_lyrics", Context.MODE_PRIVATE);
        return new LyssnaLyricsClient(LyssnaConfig.API_KEY, new LyssnaLyricsClient.InstallStore() {
            @Override public String read() {
                return prefs.getString("install", null);
            }
            @Override public void write(String value) {
                prefs.edit().putString("install", value).apply();
            }
        });
    }

    private static LyricSources.Result find(LyssnaLyricsClient client, String id, String key, List<String> sources, Playing song)
        throws IOException {
        LyricSources.Result result = LyricSources.find(sources, new SourceLoader(client, id, song, sources),
            lyrics -> LyricsPane.isLyssnaSource(lyrics) || LyricsPane.hasWordTiming(lyrics));
        if (result.complete()) CATALOGUE.put(key, new Answer(result.document(), SystemClock.elapsedRealtime()));
        return result;
    }

    /** Tells the settings page's preview what is playing. */
    static final class SongFeed {
        private static final long RETRY_AFTER_MS = 10_000;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Runnable poll = this::poll;
        private final LyricsWebView view;
        private String key;
        private Playing current;
        private Playing shown;
        private String lyrics;
        private Future<?> lookup;
        private boolean answered;
        private long retryAt;
        /** Stands in while Spotify gives no address for the cover, as before its player has been opened. */
        private String picture;

        SongFeed(LyricsWebView view) {
            this.view = view;
        }

        void start() {
            stop();
            poll();
        }

        void stop() {
            main.removeCallbacks(poll);
            if (lookup != null) lookup.cancel(true);
            lookup = null;
            key = null;
            shown = null;
        }

        private void poll() {
            main.postDelayed(poll, 250);
            Playing playing = playback(null);
            if (playing == null) return;
            current = playing;
            lastPlayback = new RecentPlayback(playing, SystemClock.elapsedRealtime());
            List<String> sources = LyssnaPreferences.sources(view.getContext());
            String next = playing.id() + sources + LyssnaPreferences.cacheRound();
            if (!next.equals(key)) {
                if (lookup != null) lookup.cancel(true);
                lookup = null;
                key = next;
                retryAt = 0;
                Answer known = CATALOGUE.get(next);
                answered = known != null && known.fresh();
                lyrics = answered ? known.lyrics().orElse(null) : null;
                shown = null;
                picture = null;
            }
            if (playing.artwork() == null && picture == null) {
                picture = picture(playing);
                if (picture != null) shown = null;
            }
            if (!playing.describedLike(shown)) show();
            view.setPlayback(playing.positionMs(), playing.playing(), playing.duration(), playing.sampledAt());
            if (answered || lookup != null || SystemClock.elapsedRealtime() < retryAt) return;
            lookup = NETWORK.submit(() -> {
                try {
                    LyssnaLyricsClient client = clientFor(view.getContext());
                    LyricSources.Result result = find(client, playing.id(), next, sources, playing);
                    main.post(() -> finished(next, result.document(), result.complete()));
                    if (result.document().isPresent() && LyricsPane.isLyssnaSource(result.document().get())) {
                        String raw = result.document().get();
                        String credited = client.withAppleCredit(raw);
                        if (!credited.equals(raw)) {
                            if (result.complete()) CATALOGUE.put(next, new Answer(Optional.of(credited), SystemClock.elapsedRealtime()));
                            main.post(() -> finished(next, Optional.of(credited), result.complete()));
                        }
                    }
                } catch (CancellationException ignored) {
                    // Another song took over.
                } catch (IOException | RuntimeException error) {
                    android.util.Log.w("LyssnaLyrics", "The preview's lyrics could not be read", error);
                    main.post(() -> finished(next, Optional.empty(), false));
                }
            });
        }

        private void finished(String asked, Optional<String> found, boolean complete) {
            if (!asked.equals(key)) return;
            lookup = null;
            answered = complete;
            retryAt = SystemClock.elapsedRealtime() + RETRY_AFTER_MS;
            if (found.isEmpty()) return;
            lyrics = found.get();
            show();
        }

        private void show() {
            shown = current;
            try {
                JSONObject song = describe(current.id(), lyrics != null ? "ready" : "loading", current, lyrics);
                if (current.artwork() == null && picture != null) song.put("artwork", picture);
                view.setSong(song);
            } catch (JSONException error) {
                android.util.Log.w("LyssnaLyrics", "Could not read the catalogue data", error);
            }
        }
    }

    static final class LyricsPane extends LinearLayout {
        private static final int CARD_INSET = 16;
        private static final int TOP_BLEED = 28;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Runnable poll = this::poll;
        private final boolean compact;
        private final Runnable close;
        private LyricsWebView view;
        private String trackHint;
        private String requestedTrack;
        private String requestedKey;
        private boolean cardWanted = true;
        private boolean cardHidden;
        private Future<?> lookup;
        private String catalogue;
        private String status = "loading";
        private long retryAt;
        private int retries;
        private Playing transport;
        private int savedCardHeight = Integer.MIN_VALUE;
        private int savedTopMargin;
        private int savedBottomMargin;
        private Runnable drawn;
        private Runnable afterEnter;
        private Runnable left;
        private String places;
        private PlayerExtras extras;
        private boolean covered;
        private boolean placed;
        private boolean asleep;
        private boolean opening;
        private JSONObject song;
        private Playing shown;

        private LyricsPane(Context context, boolean compact, Playing initial, Runnable close) {
            super(context);
            this.compact = compact;
            transport = initial;
            this.close = close;
            if (!compact) {
                setBackgroundColor(0xff121212);
                return;
            }
            setClipChildren(false);
            setClipToPadding(false);
            cardHidden = LyssnaPreferences.hidesCard(context);
            if (cardHidden) asleep = true;
            else loadCard();
        }

        private void loadCard() {
            if (view != null) {
                removeView(view);
                view.destroy();
            }
            view = new LyricsWebView(getContext(), "npv", this::player, close);
            view.whenGone(this::loadCard);
            if (song != null) view.setSong(song);
            asleep = false;
            var layout = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
            // The card insets its content; reach past it so glow is not cut off. Match --card-inset and --lyric-top-bleed.
            layout.setMargins(-dp(CARD_INSET), -dp(TOP_BLEED), -dp(CARD_INSET), 0);
            addView(view, layout);
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (!compact) {
                view = FullscreenPage.take(getContext(), this::player, close);
                view.whenGone(close);
                addView(view, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
                requestedKey = null;
                asleep = false;
                view.onResume();
                opening = true;
                poll();
                opening = false;
                if (places != null) view.openAndPlace(places, LyricsWindow.player().getWindow().getDecorView().getWidth());
                else view.open();
                return;
            }
            asleep = cardHidden || !cardWanted;
            if (!asleep) {
                if (view == null) loadCard();
                view.onResume();
            }
            if (getParent() instanceof ViewGroup holder) holder.setClipChildren(false);
            LyssnaSettingsActivity.addShortcut(getContext());
            poll();
            LyricsWindow.watch(getContext());
            post(() -> {
                if (extras == null && isAttachedToWindow()) extras = PlayerExtras.attach(this);
                if (extras != null) extras.follow(this, song);
            });
        }

        @Override protected void onDetachedFromWindow() {
            main.removeCallbacks(poll);
            if (lookup != null) {
                lookup.cancel(true);
                lookup = null;
            }
            if (compact) {
                if (extras != null) extras.leave(this);
                extras = null;
                if (view != null) view.onPause();
            } else if (view != null) {
                removeView(view);
                FullscreenPage.giveBack(view);
                view = null;
            }
            super.onDetachedFromWindow();
        }

        @Override protected void onMeasure(int width, int height) {
            if (compact && MeasureSpec.getMode(height) != MeasureSpec.EXACTLY) {
                int size = dp(292);
                if (MeasureSpec.getMode(height) == MeasureSpec.AT_MOST) {
                    size = Math.min(size, MeasureSpec.getSize(height));
                }
                height = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY);
            } else if (!compact) {
                // The embedded fullscreen route measures its children loosely; fill the space it offers.
                if (MeasureSpec.getMode(width) == MeasureSpec.AT_MOST) {
                    width = MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(width), MeasureSpec.EXACTLY);
                }
                if (MeasureSpec.getMode(height) == MeasureSpec.AT_MOST) {
                    height = MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(height), MeasureSpec.EXACTLY);
                }
            }
            super.onMeasure(width, height);
        }

        private void poll() {
            Playing state = playback(trackHint);
            if (state != null) {
                transport = state;
                lastPlayback = new RecentPlayback(state, SystemClock.elapsedRealtime());
            }
            String id = trackHint != null ? trackHint : transport == null ? null : transport.id();
            List<String> sources = LyssnaPreferences.sources(getContext());
            String key = id + sources + LyssnaPreferences.cacheRound();
            if (!Objects.equals(key, requestedKey)) {
                if (lookup != null) lookup.cancel(true);
                lookup = null;
                requestedTrack = id;
                requestedKey = key;
                Answer known = id == null ? null : CATALOGUE.get(key);
                boolean answered = known != null && known.fresh();
                catalogue = answered ? known.lyrics().orElse(null) : null;
                status = !answered ? "loading" : catalogue != null ? "ready" : "missing";
                retryAt = 0;
                retries = 0;
                if (compact && answered) CardTitle.set(isLyssnaSource(catalogue));
                setCardVisible(!status.equals("missing"));
                showSong();
            }
            boolean due = retryAt == 0 ? status.equals("loading") : SystemClock.elapsedRealtime() >= retryAt;
            if (id != null && lookup == null && due) {
                Answer cached = CATALOGUE.get(key);
                if (cached != null && cached.fresh()) {
                    showResult(key, cached.lyrics(), true);
                } else {
                    lookup = NETWORK.submit(() -> load(id, key, sources));
                }
            }
            if (compact && cardHidden != LyssnaPreferences.hidesCard(getContext())) setCardVisible(cardWanted);
            if (compact && covered != LyricsWindow.coversPlayer()) {
                covered = !covered;
                if (extras != null) extras.setDrawn(!covered);
            }
            // A hidden card has no room to draw in, and Android's web view cannot fit lyrics into none.
            boolean sleeps = compact && (covered || !cardWanted || cardHidden) && (view == null || view.ready());
            if (sleeps != asleep) {
                asleep = sleeps;
                if (asleep) {
                    if (view != null) view.onPause();
                } else {
                    if (view == null) loadCard();
                    view.onResume();
                    if (song != null) view.setSong(song);
                }
            }
            if (transport != null && transport.id().equals(id)) {
                if (!transport.describedLike(shown)) showSong();
                if (!asleep && view != null) {
                    if (opening) view.recordPlayback(transport.positionMs(), transport.playing(), transport.duration(), transport.sampledAt());
                    else view.setPlayback(transport.positionMs(), transport.playing(), transport.duration(), transport.sampledAt());
                }
                if (extras != null && !covered) {
                    extras.setPlayback(transport.positionMs(), transport.playing(), transport.duration(), transport.sampledAt());
                }
            }
            if (!compact && view != null) view.setControls(controls(transport));
            if (!compact && transport != null) LyricsWindow.setPlaying(transport.playing());
            if (compact && song != null && getWindowVisibility() == VISIBLE) {
                FullscreenPage.prepare(this, song);
            }
            // Avoid firing a native transport poll mid-entrance fade; lyssnaOpen already delivered the latest clock sample.
            main.postDelayed(poll, opening ? 320 : 125);
        }

        /** Whether the page can animate itself in and out. */
        boolean ready() {
            return view != null && view.ready();
        }

        /** Whether the page has its full size and is waiting to enter. */
        boolean placed() {
            return placed;
        }

        void enter() {
            if (view != null) view.enter();
        }

        void leave(String places) {
            if (view != null) view.leave(places);
        }

        private void showSong() {
            shown = transport;
            try {
                song = describe(requestedTrack, status, transport, catalogue);
                if (!asleep && view != null) view.setSong(song);
                if (extras != null) extras.setSong(song);
                if (compact && getWindowVisibility() == VISIBLE) FullscreenPage.prepare(this, song);
            } catch (JSONException error) {
                android.util.Log.w("LyssnaLyrics", "Could not read the catalogue data", error);
            }
        }

        private void load(String id, String key, List<String> sources) {
            try {
                Playing known = transport;
                Playing current = known != null && id.equals(known.id()) ? known : playback(id);
                LyssnaLyricsClient client = clientFor(getContext());
                LyricSources.Result result = find(client, id, key, sources, current);
                main.post(() -> showResult(key, result.document(), result.complete()));
                if (result.document().isPresent() && isLyssnaSource(result.document().get())) {
                    String raw = result.document().get();
                    String credited = client.withAppleCredit(raw);
                    if (!credited.equals(raw)) {
                        if (result.complete()) CATALOGUE.put(key, new Answer(Optional.of(credited), SystemClock.elapsedRealtime()));
                        main.post(() -> showResult(key, Optional.of(credited), result.complete()));
                    }
                }
            } catch (CancellationException ignored) {
                // Another song took over.
            } catch (IOException | RuntimeException error) {
                android.util.Log.w("LyssnaLyrics", "The Lyssna catalogue could not be read", error);
                main.post(() -> showResult(key, Optional.empty(), false));
            }
        }

        private static boolean isLyssnaSource(String documentJson) {
            if (documentJson == null) return false;
            try {
                JSONObject doc = new JSONObject(documentJson);
                String source = doc.optString("source", "");
                return "lyssna".equals(source) || (source.isEmpty() && doc.has("song"));
            } catch (JSONException ignored) {
                return false;
            }
        }

        private static boolean hasWordTiming(String documentJson) {
            if (documentJson == null) return false;
            try {
                // Go's encoding/json escapes '<' as \u003c, so inspect the decoded TTML string.
                String ttml = new JSONObject(documentJson).optString("ttml", "");
                return ttml.contains("<span") && ttml.contains("begin=");
            } catch (JSONException ignored) {
                return false;
            }
        }

        private void showResult(String key, Optional<String> lyrics, boolean complete) {
            if (!isAttachedToWindow() || !key.equals(requestedKey)) return;
            lookup = null;
            retryAt = complete ? 0
                : SystemClock.elapsedRealtime() + RETRY_MS[Math.min(retries++, RETRY_MS.length - 1)];
            if (lyrics.isEmpty() && catalogue != null) return;
            String found = lyrics.orElse(null);
            String next = found != null ? "ready" : complete ? "missing" : retries == 1 ? "loading" : "error";
            if (next.equals(status) && Objects.equals(found, catalogue)) return;
            catalogue = found;
            status = next;
            if (compact) CardTitle.set(isLyssnaSource(catalogue));
            setCardVisible(!status.equals("missing"));
            showSong();
        }

        private void setCardVisible(boolean wanted) {
            if (!compact) return;
            cardWanted = wanted;
            cardHidden = LyssnaPreferences.hidesCard(getContext());
            boolean visible = wanted && !cardHidden;
            View card = findCardContainer();
            if (card == null) return;
            ViewGroup.LayoutParams lp = card.getLayoutParams();
            if (lp != null) {
                if (savedCardHeight == Integer.MIN_VALUE) {
                    savedCardHeight = lp.height;
                    if (lp instanceof ViewGroup.MarginLayoutParams mlp) {
                        savedTopMargin = mlp.topMargin;
                        savedBottomMargin = mlp.bottomMargin;
                    }
                }
                int targetHeight = visible ? savedCardHeight : 0;
                boolean changed = lp.height != targetHeight;
                lp.height = targetHeight;
                if (lp instanceof ViewGroup.MarginLayoutParams mlp) {
                    int targetTop = visible ? savedTopMargin : 0;
                    int targetBottom = visible ? savedBottomMargin : 0;
                    if (mlp.topMargin != targetTop || mlp.bottomMargin != targetBottom) {
                        mlp.topMargin = targetTop;
                        mlp.bottomMargin = targetBottom;
                        changed = true;
                    }
                }
                if (changed) card.setLayoutParams(lp);
            }
            int target = visible ? View.VISIBLE : View.GONE;
            if (card.getVisibility() != target) card.setVisibility(target);
            card.requestLayout();
            if (card.getParent() instanceof View parent) parent.requestLayout();
        }

        private View findCardContainer() {
            View lastCompose = null;
            ViewParent cursor = getParent();
            while (cursor instanceof View parent) {
                String name = parent.getClass().getName();
                if (name.equals("androidx.compose.ui.platform.ComposeView")) {
                    lastCompose = parent;
                } else if (name.endsWith("ScrollCardsContainer")) {
                    return lastCompose;
                }
                cursor = parent.getParent();
            }
            return lastCompose;
        }

        private void player(String action, long value) {
            if (action.equals("placed")) {
                if (view == null) return;
                placed = true;
                view.whenDrawn(drawn);
                return;
            }
            if (action.equals("entered")) {
                if (afterEnter != null) postOnAnimation(afterEnter);
                return;
            }
            if (action.equals("left")) {
                if (left != null) left.run();
                return;
            }
            if (action.equals("devices")) {
                LyricsWindow.leaveThen(PlayerExtras::openDevices);
                return;
            }
            Playing state = sessionPlayback(requestedTrack);
            if (state == null) return;
            MediaController.TransportControls controls = state.controller().getTransportControls();
            switch (action) {
                case "seek" -> controls.seekTo(Math.max(0, Math.min(value, state.duration() > 0 ? state.duration() : value)));
                case "play" -> controls.play();
                case "pause" -> controls.pause();
                case "next" -> controls.skipToNext();
                case "previous" -> controls.skipToPrevious();
                case "shuffle", "repeat" -> press(state.controller(), action);
                default -> { }
            }
        }

        /** Spotify offers shuffle and repeat to other apps only as buttons of its own. */
        private void press(MediaController controller, String button) {
            PlaybackState state = controller.getPlaybackState();
            if (state == null) return;
            for (PlaybackState.CustomAction action : state.getCustomActions()) {
                if (!action.getAction().toLowerCase(java.util.Locale.ROOT).contains(button)) continue;
                controller.getTransportControls().sendCustomAction(action, null);
                return;
            }
            android.util.Log.w("LyssnaLyrics", "Spotify offers no " + button + " button for this song");
        }

        private int dp(int value) {
            return Math.round(value * getResources().getDisplayMetrics().density);
        }
    }
}
