export type Transport = { position: number; playing: boolean; duration: number; at?: number };
export type Clock = { position: number; playing: boolean; duration: number; at: number; revision: number };

const DRIFT_DEADBAND_MS = 25;
const CORRECTION_INTERVAL_MS = 600;
const SNAP_DRIFT_MS = 750;
const PAUSED_DRIFT_MS = 15;
const MAX_SAMPLE_SKEW_MS = 30_000;

export const stopped = (): Clock => ({ position: 0, duration: 0, playing: false, at: Date.now(), revision: 0 });

/** Uses the native sample timestamp when plausible, so IPC and main-thread delay does not become lag. */
export function sampleAt(next: Transport, now = Date.now()): number {
  return typeof next.at === "number" && Number.isFinite(next.at) && Math.abs(now - next.at) < MAX_SAMPLE_SKEW_MS
    ? next.at
    : now;
}

function medianOf(values: number[]): number {
  const sorted = [...values].sort((a, b) => a - b);
  return sorted[Math.floor(sorted.length / 2)];
}

/** Smoothly converges persistent drift without re-rendering React on every 125 ms poll or single-sample jitter. */
export function createFollower() {
  let samples: number[] = [];
  let lastCorrectionAt = -Infinity;

  const reset = () => {
    samples = [];
    lastCorrectionAt = -Infinity;
  };

  const follow = (prev: Clock, next: Transport, now = Date.now()): Clock => {
    const at = sampleAt(next, now);
    const expected = prev.playing ? prev.position + Math.max(0, now - prev.at) : prev.position;
    const actual = next.playing ? next.position + Math.max(0, now - at) : next.position;
    const signed = actual - expected;
    const drift = Math.abs(signed);
    const durationChanged = prev.duration <= 0 || prev.duration !== next.duration;
    const jumped = drift > SNAP_DRIFT_MS || next.playing !== prev.playing || (!next.playing && drift > PAUSED_DRIFT_MS);

    if (jumped || durationChanged) {
      samples = [];
      lastCorrectionAt = -Infinity;
      return {
        position: next.position,
        playing: next.playing,
        duration: next.duration,
        at,
        revision: prev.revision + (jumped || prev.duration <= 0 ? 1 : 0),
      };
    }
    if (!next.playing) return prev;

    samples.push(signed);
    if (samples.length > 3) samples.shift();
    if (samples.length === 3 && now - lastCorrectionAt >= CORRECTION_INTERVAL_MS) {
      const med = medianOf(samples);
      if (Math.abs(med) > DRIFT_DEADBAND_MS && Math.sign(signed) === Math.sign(med)) {
        samples = [];
        lastCorrectionAt = now;
        // Same revision lets PlaybackClock ease smoothly instead of snapping backwards.
        return { position: next.position, playing: next.playing, duration: next.duration, at, revision: prev.revision };
      }
    }
    return prev;
  };

  return { follow, reset };
}

const defaultFollower = createFollower();
export const follow = (prev: Clock, next: Transport, now = Date.now()): Clock => defaultFollower.follow(prev, next, now);
export const resetFollower = () => defaultFollower.reset();
