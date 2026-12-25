import { createContext, useContext, useEffect, useLayoutEffect, useMemo, useState, type CSSProperties } from "react";
import { useBackgroundBrightness } from "@desktop/ambience";
import { presetOf } from "@desktop/animator-tuning";
import { LyricsPage } from "@desktop/components";
import { emptyState, type AppState } from "@desktop/state";
import type { Line, Lyrics } from "@desktop/types";
import { Header } from "./player";
import { fontStack, forPhone, type Settings } from "./preferences";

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

export const SampleSong = createContext({ title: "", artist: "", cover: SAMPLE_COVER });

const ignore = () => {};

/** A few lines sung on a loop in the real fullscreen lyrics, with the listener's settings. */
export function LyricSample({ settings }: { settings: Settings }) {
  const { title, artist, cover } = useContext(SampleSong);
  const [start, setStart] = useState(() => ({ at: Date.now(), revision: 0 }));
  useEffect(() => {
    const timer = setInterval(() => setStart(({ revision }) => ({ at: Date.now(), revision: revision + 1 })), LENGTH);
    return () => clearInterval(timer);
  }, []);
  useBackgroundBrightness(settings.lyrics_background_brightness);
  const preset = presetOf(settings.lyrics_animator);
  useLayoutEffect(() => {
    document.documentElement.dataset.animator = preset;
  }, [preset]);
  const shown = useMemo((): Settings => ({
    ...forPhone(settings), lyric_offset_ms: 0, lyric_song_offsets: {},
  }), [settings]);
  const state: AppState = {
    ...emptyState,
    playback: {
      ...emptyState.playback,
      item: {
        id: "sample", uri: "lyssna:sample", name: title, artists: [{ name: artist }], duration_ms: LENGTH, is_local: false,
        album: { name: "", images: [{ url: cover }] },
      },
      progress_ms: 0,
      is_playing: true,
      device: { name: "Spotify", is_active: true },
    },
    settings: shown,
    observed_at: start.at,
    clock_revision: start.revision,
    lyrics: LYRICS,
  };
  return (
    <div className="sample-dock" style={{ "--lyric-font": fontStack(settings) } as CSSProperties} aria-hidden="true" inert>
      <div className="lyric-sample">
        <div className="android-lyrics immersive">
          <LyricsPage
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
