import { lazy, Suspense, useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type CSSProperties, type ReactNode } from "react";
import { flushSync } from "react-dom";
import { createRoot } from "react-dom/client";
import { useBackgroundBrightness } from "@desktop/ambience";
import { presetOf } from "@desktop/animator-tuning";
import { MicLoader } from "@desktop/brand";
import { LyricsPage, TimedLyricsPreview } from "@desktop/components";
import { displayScale } from "@desktop/lyric-size";
import { emptyState } from "@desktop/state";
import type { AppState } from "@desktop/state";
import type { Lyrics, PlayerRequest } from "@desktop/types";
import { changes, clean, fontStack, forPhone, withDefaults, type Settings } from "./preferences";
import { DETAIL_FONT, withEastAsian } from "./fonts";
import { Header, Transport as PlayerControls, type Controls } from "./player";
import { follow, lyricsFor, resetFollower, sampleAt, stopped, trackFor, useFarLines, useFittedSize, type Song, type Transport } from "./song";
import type { Playing } from "./settings";
import type { AccountState } from "./account";
import type { UpdateState } from "./update";
import { enter, holdEntrance, leave, undoLeave, type Places } from "./stage-motion";
import "@fontsource-variable/inter/opsz.css";
import "@fontsource/metropolis/latin-400.css";
import "@fontsource/metropolis/latin-500.css";
import "@fontsource/metropolis/latin-600.css";
import "@fontsource/metropolis/latin-700.css";
import "@fontsource/metropolis/latin-800.css";
import "@desktop/vazirmatn.css";
import "@desktop/styles.css";
import "@desktop/fullscreen-lyrics.css";
import "./mobile.css";
import "./player.css";

const SettingsScreen = lazy(() => import("./settings").then((m) => ({ default: m.SettingsScreen })));
const UpdateSheet = lazy(() => import("./update").then((m) => ({ default: m.UpdateSheet })));

// Kept out of the static stylesheet so .active changes never trigger a Blink sibling invalidation across all lines in default mode.
const MINIMAL_OVERLAP_CSS =
  ".immersive .lyrics-display.minimal.keep-overlaps:not(.static-lyrics) .lyric-line.active ~ .lyric-line.past{scale:1;opacity:0.45;}";

type AndroidHost = {
  ready(): void;
  player(command: string, value: number): void;
  close(): void;
  openLink(url: string): void;
  /** The saved settings and the playing song, as JSON. */
  preferences(): string;
  /** Saves a change, given as a JSON merge patch. */
  changePreferences(patch: string): void;
  /** Forgets every setting, and stops following the account's. */
  resetPreferences(): void;
  /** Runs an account command, answered through lyssnaAccount. */
  account(command: string): void;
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
    lyssnaAccount?: (state: AccountState) => void;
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

function player(request: PlayerRequest) {
  const value = "positionMs" in request ? request.positionMs ?? 0
    : "enabled" in request ? Number(request.enabled)
    : "repeat" in request ? { off: 0, context: 1, track: 2 }[request.repeat ?? "off"]
    : 0;
  window.LyssnaAndroid?.player(request.command, value ?? 0);
}

function AndroidLyrics() {
  const [song, setSong] = useState<Song>({});
  const [lyrics, setLyrics] = useState<Lyrics>();
  const [clock, setClock] = useState(stopped);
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
  const basePx = useCallback((width: number) => (
    fullscreen ? settings.lyric_size * 1.6 * displayScale(screen.width, screen.height)
      : caption ? CAPTION_SIZE
      : Math.max(26, Math.min(34, (width - 2 * CARD_INSET) * 0.085)) * npvSize
  ), [settings.lyric_size, settings.lyrics_hide_artwork, npvSize]);
  const fitPx = useFittedSize(containerRef, lyrics, font, basePx, caption || (!fullscreen && npvSize !== 1));
  useFarLines(containerRef, caption ? "20px 0px" : "50% 0px", [lyrics, settings]);
  useEffect(() => {
    window.lyssnaSong = (song) => {
      resetFollower();
      setSong(song);
      setLyrics(lyricsFor(song));
    };
    window.lyssnaTransport = (next) => setClock((prev) => follow(prev, next));
    window.lyssnaOpen = (next) => {
      undoLeave();
      resetFollower();
      window.dispatchEvent(new Event("lyssna-snap"));
      flushSync(() => {
        setClock((prev) => ({
          position: next.position,
          playing: next.playing,
          duration: next.duration,
          at: sampleAt(next),
          revision: prev.revision + 1,
        }));
        setOpened((count) => count + 1);
      });
      window.dispatchEvent(new Event("lyssna-sync-far"));
    };
    window.lyssnaPlace = (places, width) => holdEntrance(places, width, () => window.LyssnaAndroid?.player("placed", 0));
    window.lyssnaEnter = () => enter(() => window.LyssnaAndroid?.player("entered", 0));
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
      resetFollower();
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
        <Header settings={settings} saved={saved} uri={track?.uri} openCount={opened} />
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
  const minimalOverlap = fullscreen && !!settings.lyrics_minimal && settings.lyrics_keep_overlaps !== false;
  return (
    <main ref={containerRef} style={style} className={fullscreen ? "android-lyrics immersive" : caption ? "android-lyrics caption" : "android-lyrics npv"}>
      {minimalOverlap && <style>{MINIMAL_OVERLAP_CSS}</style>}
      {content}
    </main>
  );
}

function AndroidSettings() {
  const [{ saved, song }, setStored] = useState(stored);
  const [heard, setHeard] = useState<{ song: Song; lyrics?: Lyrics }>();
  const [clock, setClock] = useState(stopped);
  const latest = useRef(saved);
  const show = useCallback((next: Partial<Settings>) => {
    latest.current = next;
    setStored((current) => ({ ...current, saved: next }));
  }, []);
  const save = useCallback((next: Partial<Settings>) => {
    window.LyssnaAndroid?.changePreferences(JSON.stringify(changes(latest.current, next)));
    show(next);
  }, [show]);
  const reset = useCallback(() => {
    window.LyssnaAndroid?.resetPreferences();
    show({});
  }, [show]);
  // A layout effect, as the screen's own effects expect the page to be ready.
  useLayoutEffect(() => {
    window.lyssnaSong = (next) => {
      resetFollower();
      setHeard({ song: next, lyrics: lyricsFor(next) });
    };
    window.lyssnaTransport = (next) => setClock((prev) => follow(prev, next));
    window.lyssnaPreferences = (next) => show(clean(next));
    window.LyssnaAndroid?.ready();
    return () => {
      delete window.lyssnaSong;
      delete window.lyssnaTransport;
      delete window.lyssnaPreferences;
    };
  }, [show]);
  const playing = heard?.song.id ? { ...heard.song, uri: "spotify:track:" + heard.song.id } : song;
  const live = heard?.lyrics?.synced && heard.lyrics.lines.length && clock.playing
    ? { song: heard.song, lyrics: heard.lyrics, clock } : undefined;
  return (
    <Suspense fallback={null}>
      <SettingsScreen saved={saved} onSave={save} onReset={reset} playing={playing} live={live} />
    </Suspense>
  );
}

if (mode === "settings") document.documentElement.dataset.screen = "settings";
if (mode === "update") window.LyssnaAndroid?.ready();
createRoot(document.getElementById("root")!).render(
  mode === "settings" ? <AndroidSettings />
    : mode === "update" ? <Suspense fallback={null}><UpdateSheet /></Suspense>
    : <AndroidLyrics />,
);
