/** Where Spotify's player draws each control, as centres in page pixels. */
export type Places = Partial<Record<"seek" | "devices" | "shuffle" | "previous" | "play" | "next" | "repeat" | "lyrics", [number, number]>>;

const DURATION = 230;
const EASING = "cubic-bezier(0.42, 0, 0.58, 1)";
// The player's buttons are drawn this much larger than the ones here.
const CONTROLS = { devices: 0.9, shuffle: 1.14, previous: 1.25, play: 64 / 56, next: 1.25, repeat: 1.13, lyrics: 0.95 } as const;

function fading(page: Element): Element[] {
  return [...page.children].flatMap((child) =>
    child.classList.contains("player-controls") ? []
      : getComputedStyle(child).display === "contents" ? [...child.children] : [child]);
}

/** Fades the page over the player while the playback controls glide from the player's places, or back to them. */
function move(places: Places, leaving: boolean): Animation[] {
  const page = document.querySelector(".android-lyrics.immersive > .lyrics-page");
  if (!page) return [];
  const timing: KeyframeAnimationOptions = {
    duration: DURATION, easing: EASING, fill: "both", direction: leaving ? "normal" : "reverse",
  };
  const animations = fading(page).map((element) => element.animate([{}, { opacity: 0 }], timing));
  const glide = (element: Element | null | undefined, place: [number, number] | undefined, scale = 1) => {
    if (!element) return;
    if (!place) return void animations.push(element.animate([{}, { opacity: 0 }], timing));
    const box = element.getBoundingClientRect();
    const x = place[0] - box.left - box.width / 2;
    const y = place[1] - box.top - box.height / 2;
    animations.push(element.animate([{ transform: "none" }, { transform: `translate(${x}px, ${y}px) scale(${scale})` }], timing));
  };
  const buttons = page.querySelectorAll(".player-buttons > button");
  (Object.keys(CONTROLS) as (keyof typeof CONTROLS)[]).forEach((name, index) => glide(buttons[index], places[name], CONTROLS[name]));
  const track = page.querySelector(".player-track")!.getBoundingClientRect();
  glide(page.querySelector(".player-track"), places.seek);
  page.querySelectorAll(".player-seek time").forEach((time) => {
    const box = time.getBoundingClientRect();
    glide(time, places.seek && [
      box.left + box.width / 2 + places.seek[0] - track.left - track.width / 2,
      box.top + box.height / 2 + places.seek[1] - track.top - track.height / 2,
    ]);
  });
  return animations;
}

let entrance: Animation[] = [];

/** Holds the page at the first moment of its entrance, until it is on screen. */
export function holdEntrance(places: Places, width: number, held: () => void) {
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

export function enter() {
  for (const animation of entrance) {
    animation.play();
    // Nothing may stay behind to change how the lyrics are drawn.
    animation.finished.then(() => animation.cancel(), () => {});
  }
  entrance = [];
}

export function leave(places: Places, done: () => void) {
  Promise.allSettled(move(places, true).map((animation) => animation.finished)).then(done);
}
