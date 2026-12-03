import { useEffect, useState, type ReactNode } from "react";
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
  source?: string;
  ttml?: string;
  offset_ms?: number;
  instrumental?: boolean;
  song?: { id?: string; title?: string; artists?: string[]; album?: string; duration_ms?: number; instrumental?: boolean };
  contributors?: LyssnaCredit[];
  credit?: { text: string; url: string };
};

type Song = {
  id?: string;
  title?: string;
  artist?: string;
  album?: string;
  artwork?: string;
  duration?: number;
  catalogue?: Catalogue;
  status?: "loading" | "ready" | "missing" | "error";
};

type Transport = { position: number; playing: boolean; duration: number };
type AndroidHost = {
  ready(): void;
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
  lyrics_skeleton: false,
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
        source: doc.source || "lyssna",
        source_credit: doc.credit,
        song_id: doc.song?.id,
        credits: doc.contributors,
        songwriters: writers,
      };
    } catch {
      return undefined;
    }
  }
  return undefined;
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
    duration_ms: song.duration || duration || data?.duration_ms || 0,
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
  const status = song.status === "error" ? "Couldn’t load Lyssna lyrics"
    : song.status === "missing" || song.status === "ready" ? "No Lyssna lyrics for this track"
    : "Loading Lyssna lyrics…";
  const placeholder = <div className="android-lyrics-status" role="status">{status}</div>;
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
        {!lyrics && placeholder}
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
        {lyrics ? <TimedLyricsPreview state={state} onPlayer={player} /> : placeholder}
      </article>
    );
  }
  return <main className={fullscreen ? "android-lyrics immersive" : "android-lyrics npv"}>{content}</main>;
}

createRoot(document.getElementById("root")!).render(<AndroidLyrics />);
