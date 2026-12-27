import test from "node:test";
import assert from "node:assert/strict";
import { createFollower, sampleAt } from "./clock.ts";

const clockAt = (clock, now) => clock.playing ? clock.position + Math.max(0, now - clock.at) : clock.position;

test("sampleAt honours plausible native timestamps and falls back when missing or skewed", () => {
  const now = 1_800_000_000_000;
  assert.equal(sampleAt({ position: 1000, playing: true, duration: 200_000, at: now - 85 }, now), now - 85);
  assert.equal(sampleAt({ position: 1000, playing: true, duration: 200_000 }, now), now);
  assert.equal(sampleAt({ position: 1000, playing: true, duration: 200_000, at: now - 60_000 }, now), now);
  assert.equal(sampleAt({ position: 1000, playing: true, duration: 200_000, at: Number.NaN }, now), now);
});

test("converges a constant 300 ms error smoothly without bumping revision", () => {
  const { follow } = createFollower();
  let now = 100_000;
  let clock = { position: 20_000, playing: true, duration: 200_000, at: now, revision: 1 };
  let updates = 0;

  // Audio is 300 ms ahead of the initial clock.
  for (let i = 1; i <= 16; i++) {
    now += 125;
    const truePos = 20_000 + i * 125 + 300;
    const next = follow(clock, { position: truePos, playing: true, duration: 200_000, at: now }, now);
    if (next !== clock) {
      updates++;
      assert.equal(next.revision, clock.revision, "drift correction should ease, not snap");
      clock = next;
    }
  }
  assert.equal(updates, 1, "should correct in a single React update");
  assert.equal(clockAt(clock, now), 20_000 + 16 * 125 + 300);
});

test("rejects delayed and jittered delivery without spamming React updates", () => {
  const { follow } = createFollower();
  let now = 200_000;
  // First sample delivered 75 ms late: anchor accounts for delivery delay immediately.
  let clock = follow(
    { position: 0, playing: false, duration: 0, at: now, revision: 0 },
    { position: 40_000, playing: true, duration: 200_000, at: now - 75 },
    now,
  );
  assert.equal(clockAt(clock, now), 40_075);

  const delays = [20, 95, 40, 110, 30, 80, 55, 105, 25, 65, 90, 35, 70, 50, 85, 45];
  let updates = 0;
  let audioPos = 40_075;
  for (let i = 0; i < 40; i++) {
    const delay = delays[i % delays.length];
    const samplePos = audioPos;
    now += 125;
    audioPos += 125;
    // Sampled at `now - delay` when audio was `audioPos - delay`.
    const next = follow(clock, { position: audioPos - delay, playing: true, duration: 200_000, at: now - delay }, now);
    if (next !== clock) {
      updates++;
      clock = next;
    }
    assert.ok(Math.abs(clockAt(clock, now) - audioPos) <= 1);
  }
  assert.equal(updates, 0, "steady playback with timestamped delivery needs zero React updates");
});

test("ignores isolated single-sample jitter spikes", () => {
  const { follow } = createFollower();
  let now = 300_000;
  let clock = { position: 10_000, playing: true, duration: 200_000, at: now, revision: 1 };
  const noises = [0, 60, 0, -55, 5, 0, 70, -10, 0];
  let updates = 0;
  for (let i = 1; i <= noises.length; i++) {
    now += 125;
    const pos = 10_000 + i * 125 + noises[i - 1];
    const next = follow(clock, { position: pos, playing: true, duration: 200_000, at: now }, now);
    if (next !== clock) {
      updates++;
      clock = next;
    }
  }
  assert.equal(updates, 0);
});

test("snaps on pause, resume, seeks both ways, and track changes", () => {
  const { follow } = createFollower();
  let now = 400_000;
  let clock = { position: 50_000, playing: true, duration: 200_000, at: now, revision: 1 };

  // Pause
  now += 500;
  clock = follow(clock, { position: 50_500, playing: false, duration: 200_000, at: now - 30 }, now);
  assert.equal(clock.playing, false);
  assert.equal(clock.revision, 2);
  assert.equal(clockAt(clock, now + 5000), 50_500);

  // Resume with 60 ms delivery lag
  now += 2000;
  clock = follow(clock, { position: 50_500, playing: true, duration: 200_000, at: now - 60 }, now);
  assert.equal(clock.playing, true);
  assert.equal(clock.revision, 3);
  assert.equal(clockAt(clock, now), 50_560);

  // Seek forward (+35 s)
  now += 250;
  clock = follow(clock, { position: 85_000, playing: true, duration: 200_000, at: now - 40 }, now);
  assert.equal(clock.revision, 4);
  assert.equal(clockAt(clock, now), 85_040);

  // Seek backward (-30 s)
  now += 250;
  clock = follow(clock, { position: 55_000, playing: true, duration: 200_000, at: now - 40 }, now);
  assert.equal(clock.revision, 5);
  assert.equal(clockAt(clock, now), 55_040);

  // Track change (new duration, near start)
  now += 250;
  clock = follow(clock, { position: 500, playing: true, duration: 180_000, at: now - 50 }, now);
  assert.equal(clock.revision, 6);
  assert.equal(clock.duration, 180_000);
  assert.equal(clockAt(clock, now), 550);
});
