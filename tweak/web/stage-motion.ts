/** Where Spotify's player draws each control, as centres in page pixels. */
export type Places = Partial<Record<"seek" | "devices" | "shuffle" | "previous" | "play" | "next" | "repeat" | "lyrics", [number, number]>>;

const DURATION = 230;
// Too faint to see, but not fully clear, so the page is drawn before its fade starts instead of during it.
const UNSEEN = 0.004;
const EASING = "cubic-bezier(0.42, 0, 0.58, 1)";
// The player's buttons are drawn this much larger than the ones here.
const CONTROLS = { devices: 0.9, shuffle: 1.14, previous: 1.25, play: 64 / 56, next: 1.25, repeat: 1.13, lyrics: 0.95 } as const;

function fading(page: Element): Element[] {
  const out: Element[] = [];
  const collect = (el: Element) => {
    const display = getComputedStyle(el).display;
    if (display === "none") return;
    if (display === "contents") {
      for (const child of el.children) collect(child);
      return;
    }
    // Fade the masked scroller and footer directly so opacity merges with the mask pass instead of adding a second full-screen surface around .lyrics-body.
    if (el.classList.contains("lyrics-display") || el.querySelector(":scope > .lyrics-display")) {
      for (const child of el.children) collect(child);
      return;
    }
    out.push(el);
  };
  for (const child of page.children) {
    if (!child.classList.contains("player-controls")) collect(child);
  }
  return out;
}

/** Fades the page over the player while the playback controls glide from the player's places, or back to them. */
function move(places: Places, leaving: boolean): Animation[] {
  const page = document.querySelector(".android-lyrics.immersive > .lyrics-page");
  if (!page) return [];
  const timing: KeyframeAnimationOptions = {
    duration: DURATION, easing: EASING, fill: "both", direction: leaving ? "normal" : "reverse",
  };
  // Batch all style/layout reads before starting any animations to avoid interleaved style/layout flushes.
  const fadeTargets = fading(page).map((element) => ({ element, shown: getComputedStyle(element).opacity }));
  const clear = leaving ? 0 : UNSEEN;
  const buttons = page.querySelectorAll(".player-buttons > button");
  const trackEl = page.querySelector(".player-track");
  const track = trackEl!.getBoundingClientRect();
  const times = [...page.querySelectorAll(".player-seek time")];

  const glideSpecs: { el: Element; place: [number, number] | undefined; scale: number; box: DOMRect }[] = [];
  (Object.keys(CONTROLS) as (keyof typeof CONTROLS)[]).forEach((name, index) => {
    const el = buttons[index];
    if (el) glideSpecs.push({ el, place: places[name], scale: CONTROLS[name], box: el.getBoundingClientRect() });
  });
  if (trackEl) glideSpecs.push({ el: trackEl, place: places.seek, scale: 1, box: track });
  for (const time of times) {
    const box = time.getBoundingClientRect();
    glideSpecs.push({
      el: time,
      place: places.seek && [
        box.left + box.width / 2 + places.seek[0] - track.left - track.width / 2,
        box.top + box.height / 2 + places.seek[1] - track.top - track.height / 2,
      ],
      scale: 1,
      box,
    });
  }

  const animations = fadeTargets.map(({ element, shown }) => element.animate([{ opacity: shown }, { opacity: clear }], timing));
  for (const { el, place, scale, box } of glideSpecs) {
    if (!place) {
      animations.push(el.animate([{}, { opacity: clear }], timing));
      continue;
    }
    const x = place[0] - box.left - box.width / 2;
    const y = place[1] - box.top - box.height / 2;
    animations.push(el.animate([{ transform: "none" }, { transform: `translate(${x}px, ${y}px) scale(${scale})` }], timing));
  }
  return animations;
}

let entrance: Animation[] = [];
let departure: Animation[] = [];

/** The last closing fade still holds the page clear, and an entrance would otherwise fade in from that to nothing. */
export function undoLeave() {
  for (const animation of departure) animation.cancel();
  departure = [];
}

/** Holds the page at the first moment of its entrance, until it is on screen. */
export function holdEntrance(places: Places, width: number, held: () => void) {
  undoLeave();
  const capture = () => {
    entrance = move(places, false);
    for (const animation of entrance) animation.pause();
    held();
  };
  if (Math.abs(innerWidth - width) <= 2) {
    requestAnimationFrame(capture);
    return;
  }
  // A page that was waiting out of sight learns the screen's size a moment after it is shown.
  const wait = () => {
    if (Math.abs(innerWidth - width) > 2) return void requestAnimationFrame(wait);
    requestAnimationFrame(capture);
  };
  requestAnimationFrame(wait);
}

export function enter(done?: () => void) {
  const running = entrance;
  // Android asks again after its longest wait, by when the entrance may already be running.
  if (!running.length) return;
  entrance = [];
  for (const animation of running) animation.play();
  Promise.allSettled(running.map((animation) => animation.finished)).then(() => {
    // Nothing may stay behind to change how the lyrics are drawn.
    for (const animation of running) animation.cancel();
    done?.();
  });
}

export function leave(places: Places, done: () => void) {
  departure = move(places, true);
  Promise.allSettled(departure.map((animation) => animation.finished)).then(done);
}
