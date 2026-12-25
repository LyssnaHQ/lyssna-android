import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type CSSProperties, type ReactNode } from "react";
import { flushSync } from "react-dom";
import { createRoot } from "react-dom/client";
import { useBackgroundBrightness } from "@desktop/ambience";
import { presetOf } from "@desktop/animator-tuning";
import { MicLoader } from "@desktop/brand";
import { LyricsPage, TimedLyricsPreview } from "@desktop/components";
import { displayScale } from "@desktop/lyric-size";
import { emptyState } from "@desktop/state";
import type { AppState } from "@desktop/state";
import type { Line, Lyrics, LyssnaCredit, LyssnaReviewer, PlayerRequest, Track, Word } from "@desktop/types";
import { parseLocalTtml } from "@ttml";
import { asOnDesktop } from "./desktop-lines";
import { clean, fontStack, forPhone, withDefaults, type Settings } from "./preferences";
import { DETAIL_FONT, withEastAsian } from "./fonts";
import { Header, Transport as PlayerControls, type Controls } from "./player";
import { SettingsScreen, type Playing } from "./settings";
import { UpdateSheet, type UpdateState } from "./update";
import { enter, holdEntrance, leave, type Places } from "./stage-motion";
import "@fontsource-variable/inter/opsz.css";
import "@fontsource/metropolis/latin-400.css";
import "@fontsource/metropolis/latin-500.css";
import "@fontsource/metropolis/latin-600.css";
import "@fontsource/metropolis/latin-700.css";
import "@fontsource/metropolis/latin-800.css";
import "@desktop/vazirmatn.css";
import "@desktop/styles.css";
import "@desktop/fullscreen-lyrics.css";
import "@desktop/settings.css";
import "./mobile.css";
import "./player.css";

type Catalogue = {
  source?: string;
  ttml?: string;
  offset_ms?: number;
  instrumental?: boolean;
  song?: { id?: string; title?: string; artists?: string[]; album?: string; duration_ms?: number; instrumental?: boolean };
  contributors?: LyssnaCredit[];
  reviewers?: LyssnaReviewer[];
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

type TtmlLine = ReturnType<typeof parseLocalTtml>["lines"][number];
type Transport = { position: number; playing: boolean; duration: number };
type AndroidHost = {
  ready(): void;
  player(command: string, value: number): void;
  close(): void;
  openLink(url: string): void;
  /** The saved settings and the playing song, as JSON. */
  preferences(): string;
  savePreferences(json: string): void;
  openSettings(): void;
  /** Runs an update command, answered through lyssnaUpdate. */
  update(command: string): void;
  importSettings(): void;
  exportSettings(json: string): void;
  clearCache(): void;
  transliterate(json: string): string;
};

declare global {
  interface Window {
    LyssnaAndroid?: AndroidHost;
    lyssnaSong?: (song: Song) => void;
    lyssnaTransport?: (transport: Transport) => void;
    /** A page kept loaded out of sight is now on screen. */
    lyssnaOpen?: (transport: Transport) => void;
    /** Waits, laid out over the player, for lyssnaEnter. */
    lyssnaPlace?: (places: Places, width: number) => void;
    lyssnaEnter?: () => void;
    lyssnaLeave?: (places: Places) => void;
    lyssnaControls?: (controls: Controls) => void;
    lyssnaPreferences?: (saved: unknown) => void;
    lyssnaImport?: (text: string, error?: string) => void;
    lyssnaUpdate?: (state: UpdateState) => void;
    lyssnaClose?: () => void;
    lyssnaExported?: (notice: string) => void;
  }
}

const mode = new URLSearchParams(location.search).get("mode");
const fullscreen = mode === "fullscreen";
/** The few lines above the song's title in Spotify's player. */
const caption = mode === "caption";
const CAPTION_SIZE = 21;
/** Matches --card-inset. */
const CARD_INSET = 16;

function stored(): { saved: Partial<Settings>; song?: Playing } {
  try {
    const data = JSON.parse(window.LyssnaAndroid?.preferences() ?? "{}");
    return { saved: clean(data.saved), song: data.song };
  } catch {
    return { saved: {} };
  }
}

function normalizeWordSpacing(words: Word[]): Word[] {
  let pending = "";
  return words.map((item, index) => {
    const leading = pending + item.text;
    const match = leading.match(/(\s+)$/u);
    pending = index < words.length - 1 && match ? match[1] : "";
    const text = match ? leading.slice(0, -match[1].length) : leading;
    return { ...item, text };
  });
}

/** The TTML parser and the desktop renderer name these fields differently. */
function forDesktop({ voiceColors, standaloneBackground, ttmlIndex, ...line }: TtmlLine): Line {
  return {
    ...(line as Line),
    voice_colors: voiceColors,
    standalone_background: standaloneBackground,
    ttml_index: ttmlIndex,
  };
}

function timingShift(offset: number) {
  const adjust = (time: number) => Math.max(0, time + offset);
  const word = (item: Word): Word => ({ ...item, start_ms: adjust(item.start_ms), end_ms: adjust(item.end_ms) });
  const line = (item: Line): Line => ({
    ...item,
    start_ms: adjust(item.start_ms),
    end_ms: adjust(item.end_ms),
    words: item.words.map(word),
    romanization_words: item.romanization_words && normalizeWordSpacing(item.romanization_words.map(word)),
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
        lines: asOnDesktop((parsed?.lines ?? []).map(forDesktop), !!parsed?.synced).map(timingShift(doc.offset_ms ?? 0)),
        synced: !!parsed?.synced,
        instrumental,
        source: doc.source || "lyssna",
        source_credit: doc.credit,
        song_id: doc.song?.id,
        credits: doc.contributors,
        reviewers: doc.reviewers,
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
  window.LyssnaAndroid?.player(request.command, value ?? 0);
}

function longestWord(lyrics?: Lyrics): string {
  if (!lyrics) return "";
  let best = "";
  for (const line of lyrics.lines) {
    // Only measure unbroken Latin/numeric runs (with attached punctuation); CJK wraps between characters.
    const matches = line.text.match(/[A-Za-zÀ-ÖØ-öø-ÿ0-9'’.,!?;:]+/g);
    if (!matches) continue;
    for (const part of matches) {
      if (part.length > best.length) best = part;
    }
  }
  return best;
}

function measureWordWidth(word: string, fontSizePx: number, font: string): number {
  const canvas = document.createElement("canvas");
  const ctx = canvas.getContext("2d");
  if (!ctx) return 0;
  ctx.font = `700 ${fontSizePx}px ${font}`;
  return ctx.measureText(word).width;
}

function AndroidLyrics() {
  const [song, setSong] = useState<Song>({});
  const [lyrics, setLyrics] = useState<Lyrics>();
  const [clock, setClock] = useState({ position: 0, duration: 0, playing: false, at: Date.now(), revision: 0 });
  const [opened, setOpened] = useState(0);
  const [controls, setControls] = useState<Controls>({});
  const [saved, setSaved] = useState(() => stored().saved);
  const settings = useMemo(() => forPhone(withDefaults(saved)), [saved]);
  const text = useMemo(
    () => [song.title, song.artist, ...(lyrics?.lines.map((line) => line.text) ?? [])].join(" "),
    [song.title, song.artist, lyrics],
  );
  const font = withEastAsian(fontStack(settings), text);
  const npvSize = settings.lyric_size / 20;
  useBackgroundBrightness(settings.lyrics_background_brightness);
  const preset = presetOf(settings.lyrics_animator);
  useLayoutEffect(() => {
    document.documentElement.dataset.animator = preset;
  }, [preset]);
  const containerRef = useRef<HTMLElement>(null);
  const [fitPx, setFitPx] = useState<number>();
  const widestWord = useMemo(() => longestWord(lyrics), [lyrics]);
  useLayoutEffect(() => {
    const el = containerRef.current;
    if (!el || !widestWord) {
      setFitPx(undefined);
      return;
    }
    const update = () => {
      const scroll = el.querySelector<HTMLElement>(".lyric-scroll");
      const width = scroll ? scroll.clientWidth : el.clientWidth;
      const cs = scroll ? getComputedStyle(scroll) : undefined;
      const pad = cs ? (parseFloat(cs.paddingLeft) || 0) + (parseFloat(cs.paddingRight) || 0) : (fullscreen ? 40 : 20);
      const basePx = fullscreen
        ? settings.lyric_size * 1.6 * displayScale(screen.width, screen.height)
        : caption ? CAPTION_SIZE
        : Math.max(26, Math.min(34, (width - 2 * CARD_INSET) * 0.085)) * npvSize;
      const available = Math.max(0, width - pad - 12);
      if (!available) return;
      const measured = measureWordWidth(widestWord, basePx, font) * 1.08;
      const next = measured > available ? Math.max(16, Math.floor((basePx * available) / measured))
        : caption || (!fullscreen && npvSize !== 1) ? Math.round(basePx) : undefined;
      setFitPx((prev) => (prev !== next ? next : prev));
    };
    update();
    document.fonts?.ready.then(update);
    const observer = new ResizeObserver(update);
    observer.observe(el);
    return () => observer.disconnect();
  }, [widestWord, settings.lyric_size, settings.lyrics_hide_artwork, font, npvSize]);
  useEffect(() => {
    const scroll = containerRef.current?.querySelector(".lyric-scroll");
    if (!scroll) return;
    const observer = new IntersectionObserver((entries) => {
      for (const entry of entries) entry.target.toggleAttribute("data-far", !entry.isIntersecting);
    }, { root: scroll, rootMargin: caption ? "20px 0px" : "50% 0px" });
    const watch = () => {
      observer.disconnect();
      scroll.querySelectorAll(".lyric-line, .lyric-section, .lyric-end-credits").forEach((line) => observer.observe(line));
    };
    watch();
    const rows = new MutationObserver(watch);
    rows.observe(scroll, { childList: true });
    return () => {
      rows.disconnect();
      observer.disconnect();
    };
  }, [lyrics, settings, opened]);
  useEffect(() => {
    window.lyssnaSong = (song) => {
      setSong(song);
      setLyrics(lyricsFor(song));
    };
    window.lyssnaTransport = (next) =>
      setClock((prev) => {
        const now = Date.now();
        const expected = prev.playing ? prev.position + Math.max(0, now - prev.at) : prev.position;
        const drift = Math.abs(next.position - expected);
        const jumped = drift > 750 || next.playing !== prev.playing;
        // Let PlaybackClock advance in rAF without re-rendering React 8 times a second while scrolling.
        if (!jumped && prev.duration > 0 && prev.duration === next.duration && prev.playing === next.playing && drift <= 350) {
          return prev;
        }
        return { ...next, at: now, revision: prev.revision + (jumped ? 1 : 0) };
      });
    window.lyssnaOpen = (next) => flushSync(() => {
      setClock((prev) => ({ ...next, at: Date.now(), revision: prev.revision + 1 }));
      setOpened((count) => count + 1);
    });
    window.lyssnaPlace = (places, width) => holdEntrance(places, width, () => window.LyssnaAndroid?.player("placed", 0));
    window.lyssnaEnter = enter;
    window.lyssnaLeave = (places) => leave(places, () => window.LyssnaAndroid?.player("left", 0));
    window.lyssnaControls = setControls;
    window.lyssnaPreferences = (next) => setSaved(clean(next));
    window.LyssnaAndroid?.ready();
    return () => {
      delete window.lyssnaSong;
      delete window.lyssnaTransport;
      delete window.lyssnaOpen;
      delete window.lyssnaPlace;
      delete window.lyssnaEnter;
      delete window.lyssnaLeave;
      delete window.lyssnaControls;
      delete window.lyssnaPreferences;
    };
  }, []);
  const handlePlayer = (request: PlayerRequest) => {
    if (request.command === "seek" && "positionMs" in request && typeof request.positionMs === "number") {
      const target = request.positionMs;
      setClock((prev) => ({ ...prev, position: target, at: Date.now(), revision: prev.revision + 1 }));
    }
    player(request);
  };
  const isLoading = song.status !== "error" && song.status !== "missing" && song.status !== "ready";
  const status = song.status === "error" ? "Couldn’t load Lyssna lyrics"
    : song.status === "missing" || song.status === "ready" ? "No Lyssna lyrics for this track"
    : "Loading Lyssna lyrics…";
  const placeholder = lyrics?.instrumental ? (
    <div className="android-lyrics-status instrumental"><span>Instrumental</span></div>
  ) : (
    <div className="android-lyrics-status" role="status">
      {isLoading && <MicLoader size={fullscreen ? 56 : 44} />}
      <span>{status}</span>
    </div>
  );
  const track = trackFor(song, clock.duration);
  const captioned = caption && settings.lyrics_caption !== false && !!lyrics?.synced && !lyrics.instrumental;
  useEffect(() => {
    if (caption) window.LyssnaAndroid?.player("caption", Number(captioned));
  }, [captioned]);
  const effectiveSettings = useMemo(
    () => (fullscreen && fitPx ? { ...settings, lyric_size: fitPx / 1.6 / displayScale(screen.width, screen.height) }
      : caption ? { ...settings, lyrics_section_headings: false, lyrics_pinned_footer: "off" as const }
      : settings),
    [fitPx, settings],
  );
  const state: AppState = {
    ...emptyState,
    playback: {
      ...emptyState.playback,
      item: track,
      progress_ms: clock.position,
      is_playing: clock.playing,
      // Use a non-local device name so PlaybackClock snaps on backward seeks and never stalls at 500ms.
      device: { name: "Spotify", is_active: true },
    },
    settings: effectiveSettings,
    observed_at: clock.at,
    clock_revision: clock.revision,
    lyrics,
  };

  let content: ReactNode;
  if (fullscreen) {
    content = (
      <LyricsPage
        key={opened}
        state={state}
        onPlayer={handlePlayer}
        onAlbum={() => {}}
        onArtist={() => {}}
        onImport={() => {}}
        onRetry={() => {}}
        onSave={() => {}}
        immersive
      >
        <div className="player-wash" aria-hidden="true">
          {settings.lyrics_background === "animated" && song.artwork && <img src={song.artwork} alt="" />}
        </div>
        {(!lyrics || lyrics.instrumental) && placeholder}
        <Header settings={settings} saved={saved} uri={track?.uri} />
        <PlayerControls clock={clock} controls={controls} onPlayer={handlePlayer} />
      </LyricsPage>
    );
  } else if (caption) {
    content = captioned && (
      <article className="now-card lyric-preview expanded">
        <TimedLyricsPreview state={state} onPlayer={handlePlayer} />
      </article>
    );
  } else {
    content = (
      <article className="now-card lyric-preview">
        {lyrics && !lyrics.instrumental ? <TimedLyricsPreview state={state} onPlayer={handlePlayer} /> : placeholder}
      </article>
    );
  }
  const style = {
    fontFamily: withEastAsian(DETAIL_FONT, text),
    "--lyric-font": font,
    ...(!fullscreen && fitPx ? { "--android-npv-lyric-size": `${fitPx}px` } : {}),
  } as CSSProperties;
  return <main ref={containerRef} style={style} className={fullscreen ? "android-lyrics immersive" : caption ? "android-lyrics caption" : "android-lyrics npv"}>{content}</main>;
}

function AndroidSettings() {
  const [{ saved, song }, setStored] = useState(stored);
  const save = useCallback((next: Partial<Settings>) => {
    setStored((current) => ({ ...current, saved: next }));
    window.LyssnaAndroid?.savePreferences(JSON.stringify(next));
  }, []);
  return <SettingsScreen saved={saved} onSave={save} playing={song} />;
}

if (mode === "settings") document.documentElement.dataset.screen = "settings";
if (mode === "settings" || mode === "update") window.LyssnaAndroid?.ready();
createRoot(document.getElementById("root")!).render(
  mode === "settings" ? <AndroidSettings /> : mode === "update" ? <UpdateSheet /> : <AndroidLyrics />,
);
