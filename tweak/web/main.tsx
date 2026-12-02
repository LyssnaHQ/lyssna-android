import { useEffect, useLayoutEffect, useState, type ReactNode } from "react";
import { createRoot } from "react-dom/client";
import { ChevronDown } from "lucide-react";
import { LyricsPage, TimedLyricsPreview } from "@desktop/components";
import { emptyState } from "@desktop/state";
import type { AppState } from "@desktop/state";
import type { Line, Lyrics, LyssnaCredit, PlayerRequest, Track, Word } from "@desktop/types";
import { parseLocalTtml } from "@ttml";
import "@fontsource/metropolis/latin-400.css";
import "@fontsource/metropolis/latin-500.css";
import "@fontsource/metropolis/latin-600.css";
import "@fontsource/metropolis/latin-700.css";
import "@fontsource/metropolis/latin-800.css";
import "@desktop/styles.css";
import "@desktop/fullscreen-lyrics.css";
import "./mobile.css";

type Catalogue = {
  ttml?: string;
  offset_ms?: number;
  instrumental?: boolean;
  song?: { id?: string; title?: string; artists?: string[]; album?: string; cover_url?: string; instrumental?: boolean };
  contributors?: LyssnaCredit[];
};

type Song = {
  id?: string;
  title?: string;
  artist?: string;
  album?: string;
  artwork?: string;
  duration?: number;
  catalogue?: Catalogue;
  fallback?: { text: string; start_ms: number }[];
};

type Transport = { position: number; playing: boolean; duration: number };
type AndroidHost = {
  ready(): void;
  showFullscreen(visible: boolean): void;
  player(command: string, value: number): void;
  close(): void;
  openLink(url: string): void;
};

declare global {
  interface Window {
    LyssnaAndroid?: AndroidHost;
    lyssnaSong?: (song: Song) => void;
    lyssnaTransport?: (transport: Transport) => void;
  }
}

const fullscreen = new URLSearchParams(location.search).get("mode") === "fullscreen";
const settings = {
  ...emptyState.settings,
  canvas_lyrics: false,
  animated_covers: false,
  lyrics_hide_artwork: true,
  lyrics_background: "color" as const,
  lyrics_up_next: false,
  lyrics_pinned_footer: "no_writers" as const,
  fullscreen_always_show: "both" as const,
  lyrics_snowfall: false,
};

function timingShift(offset: number) {
  const adjust = (time: number) => Math.max(0, time + offset);
  const word = (item: Word): Word => ({ ...item, start_ms: adjust(item.start_ms), end_ms: adjust(item.end_ms) });
  const line = (item: Line): Line => ({
    ...item,
    start_ms: adjust(item.start_ms),
    end_ms: adjust(item.end_ms),
    words: item.words.map(word),
    romanization_words: item.romanization_words?.map(word),
    reading: item.reading && line(item.reading),
  });
  return line;
}

function lyricsFor(song: Song): Lyrics | undefined {
  const doc = song.catalogue;
  const instrumental = !!(doc?.instrumental || doc?.song?.instrumental);
  if (doc?.ttml || instrumental) {
    try {
      const parsed = doc.ttml ? parseLocalTtml(doc.ttml) : undefined;
      const writers = doc.ttml
        ? Array.from(new DOMParser().parseFromString(doc.ttml, "application/xml").getElementsByTagNameNS("*", "songwriter"))
          .flatMap((node) => node.textContent?.trim() || [])
        : [];
      if (instrumental || parsed?.lines.length) return {
        lines: ((parsed?.lines ?? []) as Line[]).map(timingShift(doc.offset_ms ?? 0)),
        synced: !!parsed?.synced,
        instrumental,
        source: "lyssna",
        song_id: doc.song?.id,
        credits: doc.contributors,
        songwriters: writers,
      };
    } catch {
      // A malformed catalogue document can still leave Spotify's data available.
    }
  }

  if (!song.fallback?.length) return undefined;
  const lines = song.fallback;
  return {
    source: "spotify",
    synced: lines.some((line) => line.start_ms > 0),
    instrumental: false,
    lines: lines.map((line, index) => ({
      ...line,
      end_ms: Math.max(line.start_ms + 1, lines[index + 1]?.start_ms ?? song.duration ?? 0),
      translation: "",
      romanization: "",
      words: [],
      background: false,
      opposite: false,
    })),
  };
}

function trackFor(song: Song, duration: number): Track | undefined {
  if (!song.id) return undefined;
  const data = song.catalogue?.song;
  const name = data?.title || song.title || "Lyrics";
  const artists = (data?.artists ?? (song.artist ? [song.artist] : [])).map((name) => ({ name }));
  const images = song.artwork ? [{ url: song.artwork }] : [];
  return {
    id: song.id,
    uri: "spotify:track:" + song.id,
    name,
    artists,
    duration_ms: song.duration || duration,
    is_local: false,
    album: { name: data?.album || song.album || "", images },
  };
}

function player(request: PlayerRequest) {
  const value = "positionMs" in request ? request.positionMs ?? 0
    : "enabled" in request ? Number(request.enabled)
    : "repeat" in request ? { off: 0, context: 1, track: 2 }[request.repeat ?? "off"]
    : 0;
  window.LyssnaAndroid?.player(request.command, value);
}

function AndroidLyrics() {
  const [song, setSong] = useState<Song>({});
  const [lyrics, setLyrics] = useState<Lyrics>();
  const [clock, setClock] = useState({ position: 0, duration: 0, playing: false, at: Date.now() });
  useEffect(() => {
    window.lyssnaSong = (song) => {
      setSong(song);
      setLyrics(lyricsFor(song));
    };
    window.lyssnaTransport = (next) => setClock({ ...next, at: Date.now() });
    window.LyssnaAndroid?.ready();
    return () => {
      delete window.lyssnaSong;
      delete window.lyssnaTransport;
    };
  }, []);
  const showingLyssna = lyrics?.source === "lyssna";
  useLayoutEffect(() => {
    if (fullscreen) window.LyssnaAndroid?.showFullscreen(showingLyssna);
  }, [showingLyssna]);

  const track = trackFor(song, clock.duration);
  const state: AppState = {
    ...emptyState,
    playback: {
      ...emptyState.playback,
      item: track,
      progress_ms: clock.position,
      is_playing: clock.playing,
      device: { name: "Lyssna", is_active: true },
    },
    settings,
    observed_at: clock.at,
    lyrics,
  };

  let content: ReactNode;
  if (fullscreen) {
    content = (
      <LyricsPage
        state={state}
        onPlayer={player}
        onAlbum={() => {}}
        onArtist={() => {}}
        onImport={() => {}}
        onRetry={() => {}}
        onSave={() => {}}
        immersive
      >
        <button
          className="lyric-card-control android-close-lyrics"
          type="button"
          aria-label="Close lyrics"
          onClick={() => window.LyssnaAndroid?.close()}
        >
          <ChevronDown size={21} />
        </button>
      </LyricsPage>
    );
  } else {
    content = (
      <article className="now-card lyric-preview">
        {lyrics ? <TimedLyricsPreview state={state} onPlayer={player} /> : <div className="lyrics-message">Loading lyrics…</div>}
      </article>
    );
  }
  return <main className={fullscreen ? "android-lyrics immersive" : "android-lyrics npv"}>{content}</main>;
}

createRoot(document.getElementById("root")!).render(<AndroidLyrics />);
