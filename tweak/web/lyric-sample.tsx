import { useEffect, useLayoutEffect, useMemo, useState, type CSSProperties } from "react";
import { presetOf } from "@desktop/animator-tuning";
import { TimedLyricsPreview } from "@desktop/components";
import { emptyState, type AppState } from "@desktop/state";
import type { Line, Lyrics, Track } from "@desktop/types";
import { fontStack, forPhone, type Settings } from "./preferences";

const WORD_MS = 480;
const GAP_MS = 350;

const LINES: [text: string, opposite?: boolean][] = [
  ["See your lyrics here"],
  ["Every word in time"],
  ["Duets on this side", true],
  ["Watch it all move"],
];

function sample(): Lyrics {
  let at = 400;
  const lines = LINES.map(([text, opposite = false], index): Line => {
    const start_ms = at;
    const words = text.split(" ").map((word, place) => {
      const from = at;
      at += WORD_MS;
      return { text: (place ? " " : "") + word, start_ms: from, end_ms: at };
    });
    const line = { start_ms, end_ms: at, text, translation: "", romanization: "", words, background: false, opposite };
    at += GAP_MS;
    return index === 0 ? { ...line, section: "Preview" } : line;
  });
  return { lines, source: "lyssna", instrumental: false, synced: true };
}

const LYRICS = sample();
const LENGTH = LYRICS.lines[LYRICS.lines.length - 1].end_ms + 900;
const TRACK: Track = {
  id: "sample", uri: "lyssna:sample", name: "Preview", artists: [], duration_ms: LENGTH, is_local: false,
  album: { name: "", images: [] },
};

/** A few lines sung on a loop, drawn by the real lyrics view with the listener's settings. */
export function LyricSample({ settings }: { settings: Settings }) {
  const [start, setStart] = useState(() => ({ at: Date.now(), revision: 0 }));
  useEffect(() => {
    const timer = setInterval(() => setStart(({ revision }) => ({ at: Date.now(), revision: revision + 1 })), LENGTH);
    return () => clearInterval(timer);
  }, []);
  const preset = presetOf(settings.lyrics_animator);
  useLayoutEffect(() => {
    document.documentElement.dataset.animator = preset;
  }, [preset]);
  const shown = useMemo((): Settings => ({
    ...forPhone(settings), lyrics_pinned_footer: "off", lyric_offset_ms: 0, lyric_song_offsets: {},
  }), [settings]);
  const state: AppState = {
    ...emptyState,
    playback: {
      ...emptyState.playback, item: TRACK, progress_ms: 0, is_playing: true, device: { name: "Spotify", is_active: true },
    },
    settings: shown,
    observed_at: start.at,
    clock_revision: start.revision,
    lyrics: LYRICS,
  };
  const background = settings.lyrics_background ?? "animated";
  const style = {
    "--lyric-font": fontStack(settings),
    "--android-npv-lyric-size": `${Math.round(shown.lyric_size * 1.2)}px`,
    "--sample-brightness": (settings.lyrics_background_brightness ?? 100) / 100,
    "--sample-blur": `${settings.lyrics_background_blur ?? 0}px`,
  } as CSSProperties;
  return (
    <div className="lyric-sample" style={style} aria-hidden="true" inert>
      <div className={`sample-art ${background}`} />
      <div className="android-lyrics npv">
        <article className="now-card lyric-preview"><TimedLyricsPreview state={state} onPlayer={() => {}} /></article>
      </div>
    </div>
  );
}
