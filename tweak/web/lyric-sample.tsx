import { createContext, useCallback, useContext, useEffect, useLayoutEffect, useMemo, useRef, useState, type CSSProperties } from "react";
import { useBackgroundBrightness } from "@desktop/ambience";
import { presetOf } from "@desktop/animator-tuning";
import { LyricsPage } from "@desktop/components";
import { displayScale } from "@desktop/lyric-size";
import { emptyState, type AppState } from "@desktop/state";
import type { Line, Lyrics } from "@desktop/types";
import { withEastAsian } from "./fonts";
import { Header } from "./player";
import { fontStack, forPhone, type Settings } from "./preferences";
import { trackFor, useFarLines, useFittedSize, type Clock, type Song } from "./song";

const WORD_MS = 460;
/** Long enough for the animator to light a word letter by letter. */
const HELD_MS = 1500;
const GAP_MS = 250;

const LINES: { text: string; background?: string; opposite?: boolean }[] = [
  { text: "This is how your lyrics are going to feel" },
  { text: "Every word in time", background: "In time" },
  { text: "Singing back to you", opposite: true },
  { text: "Turn the lights down low and let it play" },
];

function sample(): Lyrics {
  let at = 700;
  const sing = (text: string, background: boolean, opposite: boolean): Line => {
    const start_ms = at;
    const parts = text.split(" ");
    const words = parts.map((word, place) => {
      const from = at;
      at += !background && place === parts.length - 1 ? HELD_MS : WORD_MS;
      return { text: (place ? " " : "") + word, start_ms: from, end_ms: at };
    });
    return { start_ms, end_ms: at, text, translation: "", romanization: "", words, background, opposite };
  };
  const lines = LINES.flatMap(({ text, background, opposite = false }, index) => {
    const lead = sing(text, false, opposite);
    const sung = background ? [lead, sing(background, true, opposite)] : [lead];
    at += GAP_MS;
    if (index === 0) sung[0] = { ...lead, section: "Chorus" };
    return sung;
  });
  return { lines, source: "lyssna", instrumental: false, synced: true };
}

const LYRICS = sample();
const LENGTH = LYRICS.lines[LYRICS.lines.length - 1].end_ms + 900;

export const SAMPLE_COVER = new URL("cover.png", location.href).href;

/** A song that is playing now and has timed lyrics. */
export type LiveSong = { song: Song; lyrics: Lyrics; clock: Clock };

export const SampleSong = createContext<{ title: string; artist: string; cover: string; live?: LiveSong }>({
  title: "", artist: "", cover: SAMPLE_COVER,
});

const ignore = () => {};

/** The real fullscreen lyrics with the listener's settings: the playing song, or a few lines sung on a loop. */
export function LyricSample({ settings }: { settings: Settings }) {
  const { title, artist, cover, live } = useContext(SampleSong);
  const [start, setStart] = useState(() => ({ at: Date.now(), revision: 0 }));
  const looping = !live;
  useEffect(() => {
    if (!looping) return;
    setStart(({ revision }) => ({ at: Date.now(), revision: revision + 1 }));
    const timer = setInterval(() => setStart(({ revision }) => ({ at: Date.now(), revision: revision + 1 })), LENGTH);
    return () => clearInterval(timer);
  }, [looping]);
  useBackgroundBrightness(settings.lyrics_background_brightness);
  const preset = presetOf(settings.lyrics_animator);
  useLayoutEffect(() => {
    document.documentElement.dataset.animator = preset;
  }, [preset]);
  const lyrics = live?.lyrics ?? LYRICS;
  const dock = useRef<HTMLDivElement>(null);
  const font = useMemo(
    () => withEastAsian(fontStack(settings), [title, artist, ...lyrics.lines.map((line) => line.text)].join(" ")),
    [settings, title, artist, lyrics],
  );
  const phone = useMemo(() => forPhone(settings), [settings]);
  const basePx = useCallback(
    () => phone.lyric_size * 1.6 * displayScale(screen.width, screen.height),
    [phone.lyric_size, phone.lyrics_hide_artwork],
  );
  const fitPx = useFittedSize(dock, lyrics, font, basePx);
  useFarLines(dock, "50% 0px", [lyrics, settings]);
  const shown = useMemo((): Settings => ({
    ...phone,
    ...(looping ? { lyric_offset_ms: 0, lyric_song_offsets: {} } : {}),
    ...(fitPx ? { lyric_size: fitPx / 1.6 / displayScale(screen.width, screen.height) } : {}),
  }), [phone, looping, fitPx]);
  const state: AppState = {
    ...emptyState,
    playback: {
      ...emptyState.playback,
      item: live ? trackFor(live.song, live.clock.duration) : {
        id: "sample", uri: "lyssna:sample", name: title, artists: [{ name: artist }], duration_ms: LENGTH, is_local: false,
        album: { name: "", images: [{ url: cover }] },
      },
      progress_ms: live?.clock.position ?? 0,
      is_playing: true,
      device: { name: "Spotify", is_active: true },
    },
    settings: shown,
    observed_at: (live?.clock ?? start).at,
    clock_revision: (live?.clock ?? start).revision,
    lyrics,
  };
  return (
    <div ref={dock} className="sample-dock" style={{ "--lyric-font": font } as CSSProperties} aria-hidden="true" inert>
      <div className="lyric-sample">
        <div className="android-lyrics immersive">
          <LyricsPage
            key={live?.song.id ?? "sample"}
            state={state} onPlayer={ignore} onAlbum={ignore} onArtist={ignore} onImport={ignore} onRetry={ignore}
            onSave={ignore} immersive
          >
            <Header settings={shown} saved={settings} />
            <div className="player-wash">{shown.lyrics_background === "animated" && <img src={cover} alt="" />}</div>
          </LyricsPage>
        </div>
      </div>
    </div>
  );
}
