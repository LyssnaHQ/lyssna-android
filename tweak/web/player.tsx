import { useEffect, useRef, useState } from "react";
import { ChevronDown, Ellipsis, Metronome, Minus, MicVocal, Plus, Shuffle, Smartphone } from "lucide-react";
import { formatTime } from "@desktop/state";
import type { PlayerRequest } from "@desktop/types";
import { changes, type Settings } from "./preferences";

export type Controls = { shuffle?: boolean; repeat?: "off" | "context" | "track"; remote?: boolean };
type Clock = { position: number; duration: number; playing: boolean; at: number; revision: number };

const DELAY_STEP = 50;
const DELAY_LIMIT = 10_000;

export function Header({ settings, saved, uri, openCount = 0 }: { settings: Settings; saved: Partial<Settings>; uri?: string; openCount?: number }) {
  const [timing, setTiming] = useState(false);
  useEffect(() => setTiming(false), [uri, openCount]);
  // Saved offsets move the lyric clock forward, so a delay is the opposite.
  const delay = -(uri ? settings.lyric_song_offsets?.[uri] ?? 0 : 0) || 0;
  const setDelay = (next: number) => {
    if (!uri) return;
    const offsets = { ...saved.lyric_song_offsets };
    if (next) offsets[uri] = -Math.max(-DELAY_LIMIT, Math.min(DELAY_LIMIT, next));
    else delete offsets[uri];
    window.LyssnaAndroid?.changePreferences(JSON.stringify({
      lyric_song_offsets: changes(saved.lyric_song_offsets ?? {}, offsets),
    }));
  };
  return (
    <>
      <button type="button" className="player-icon player-close" aria-label="Close lyrics" onClick={() => window.LyssnaAndroid?.close()}>
        <ChevronDown size={26} />
      </button>
      <div className="player-tools">
        <button
          type="button" className={delay ? "player-icon active" : "player-icon"} aria-label="Adjust lyrics timing" aria-expanded={timing}
          onClick={() => setTiming(!timing)}
        >
          <Metronome size={23} />
        </button>
        <button type="button" className="player-icon player-menu" aria-label="Lyssna settings" onClick={() => window.LyssnaAndroid?.openSettings()}>
          <Ellipsis size={22} />
        </button>
      </div>
      {timing && (
        <>
          <div className="player-scrim" onClick={() => setTiming(false)} />
          <div className="player-timing" role="dialog" aria-label="Lyrics timing">
            <button type="button" className="player-step" aria-label="Show lyrics earlier" onClick={() => setDelay(delay - DELAY_STEP)}>
              <Minus size={20} />
            </button>
            <button type="button" className="player-delay" aria-label="Reset lyrics timing" disabled={!delay} onClick={() => setDelay(0)}>
              <span>{`${delay > 0 ? "+" : ""}${delay} ms`}</span>
            </button>
            <button type="button" className="player-step" aria-label="Show lyrics later" onClick={() => setDelay(delay + DELAY_STEP)}>
              <Plus size={20} />
            </button>
          </div>
        </>
      )}
    </>
  );
}

function readSongTime(clock: Clock) {
  return Math.min(clock.duration || Infinity, clock.position + (clock.playing ? Math.max(0, Date.now() - clock.at) : 0));
}

function Seek({ clock, onPlayer }: { clock: Clock; onPlayer: (request: PlayerRequest) => void }) {
  const length = Math.max(1, clock.duration);
  const readClamped = () => Math.min(length, readSongTime(clock));
  const [shownTime, setShownTime] = useState(readClamped);
  const [dragged, setDragged] = useState<number>();
  const trackRef = useRef<HTMLDivElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const draggingRef = useRef(false);
  draggingRef.current = dragged !== undefined;

  useEffect(() => {
    const sync = () => {
      const clamped = readClamped();
      if (!draggingRef.current) {
        trackRef.current?.style.setProperty("--played", String(clamped / length));
      }
      setShownTime((prev) => (
        Math.floor(prev / 1000) === Math.floor(clamped / 1000)
          && Math.floor((length - prev) / 1000) === Math.floor((length - clamped) / 1000)
          ? prev
          : clamped
      ));
    };
    sync();
    if (!clock.playing) return;
    const timer = setInterval(() => {
      if (!document.hidden) sync();
    }, 200);
    return () => clearInterval(timer);
  }, [clock, length]);

  const shown = Math.min(length, dragged ?? shownTime);
  const initialPlayed = Math.min(length, dragged ?? readClamped()) / length;
  const commit = () => {
    if (dragged === undefined) return;
    onPlayer({ command: "seek", positionMs: dragged });
    setDragged(undefined);
  };
  return (
    <div className="player-seek" data-dragging={dragged !== undefined || undefined}>
      <div ref={trackRef} className="player-track" style={{ "--played": initialPlayed } as React.CSSProperties}>
        <div className="player-rail"><span /></div>
        <div className="player-thumb" />
        <input
          ref={inputRef}
          type="range" aria-label="Seek position" min={0} max={length} defaultValue={shown}
          onFocus={() => {
            if (inputRef.current && !draggingRef.current) {
              inputRef.current.value = String(readClamped());
            }
          }}
          onChange={(event) => {
            const next = Number(event.target.value);
            trackRef.current?.style.setProperty("--played", String(Math.min(length, next) / length));
            setDragged(next);
          }}
          onPointerUp={commit} onPointerCancel={() => setDragged(undefined)} onKeyUp={commit}
        />
      </div>
      <time>{formatTime(shown)}</time>
      <time>{`-${formatTime(length - shown)}`}</time>
    </div>
  );
}

const Repeat = () => (
  <svg viewBox="0 0 24 24" width={24} height={24} fill="none" stroke="currentColor" strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
    <path d="M9 18.5H6.5A3.5 3.5 0 0 1 3 15V8.5A3.5 3.5 0 0 1 6.5 5h11A3.5 3.5 0 0 1 21 8.5V15a3.5 3.5 0 0 1-3.5 3.5H13M15.5 15.7l-2.8 2.8 2.8 2.8" />
  </svg>
);
const Skip = ({ back }: { back?: boolean }) => (
  <svg viewBox="0 0 24 24" width={26} height={26} fill="currentColor" style={back ? { rotate: "180deg" } : undefined} aria-hidden="true">
    <path d="M4 3.9v16.2a.9.9 0 0 0 1.36.77L18 13.4V20a1 1 0 0 0 1 1h1.2a1 1 0 0 0 1-1V4a1 1 0 0 0-1-1H19a1 1 0 0 0-1 1v6.6L5.36 3.13A.9.9 0 0 0 4 3.9z" />
  </svg>
);


export function Transport({ clock, controls, onPlayer }: { clock: Clock; controls: Controls; onPlayer: (request: PlayerRequest) => void }) {
  const press = (command: string) => window.LyssnaAndroid?.player(command, 0);
  const repeating = controls.repeat && controls.repeat !== "off";
  return (
    <div className="player-controls">
      <Seek clock={clock} onPlayer={onPlayer} />
      <div className="player-buttons">
        <button type="button" className={controls.remote ? "player-icon active" : "player-icon"} aria-label="Devices" onClick={() => press("devices")}>
          <Smartphone size={23} />
        </button>
        <button
          type="button" className={controls.shuffle ? "player-icon active dotted" : "player-icon"} aria-label="Shuffle" aria-pressed={!!controls.shuffle}
          onClick={() => press("shuffle")}
        >
          <Shuffle size={23} />
        </button>
        <button type="button" className="player-icon" aria-label="Previous song" onClick={() => onPlayer({ command: "previous" })}>
          <Skip back />
        </button>
        <button
          type="button" className="player-play" aria-label={clock.playing ? "Pause" : "Play"}
          onClick={() => onPlayer({ command: clock.playing ? "pause" : "play" })}
        >
          <svg viewBox="0 0 24 24" width={24} height={24} fill="currentColor" aria-hidden="true">
            <path d={clock.playing ? "M6 3.5h3.6v17H6zM14.4 3.5H18v17h-3.6z" : "M7 4v16a.8.8 0 0 0 1.2.7l13-8a.8.8 0 0 0 0-1.4l-13-8A.8.8 0 0 0 7 4z"} />
          </svg>
        </button>
        <button type="button" className="player-icon" aria-label="Next song" onClick={() => onPlayer({ command: "next" })}>
          <Skip />
        </button>
        <button
          type="button" className={repeating ? "player-icon active dotted" : "player-icon"} aria-pressed={!!repeating}
          aria-label={controls.repeat === "track" ? "Repeating this song" : "Repeat"} onClick={() => press("repeat")}
        >
          <Repeat />
          {controls.repeat === "track" && <span className="player-once">1</span>}
        </button>
        <button type="button" className="player-icon active dotted" aria-label="Close lyrics" onClick={() => window.LyssnaAndroid?.close()}>
          <MicVocal size={23} />
        </button>
      </div>
    </div>
  );
}
