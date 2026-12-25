import { useEffect, useLayoutEffect, useMemo, useState, type DependencyList, type RefObject } from "react";
import type { Line, Lyrics, LyssnaCredit, LyssnaReviewer, Track, Word } from "@desktop/types";
import { parseLocalTtml } from "@ttml";
import { asOnDesktop } from "./desktop-lines";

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

export type Song = {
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
export type Transport = { position: number; playing: boolean; duration: number };
export type Clock = Transport & { at: number; revision: number };

export const stopped = (): Clock => ({ position: 0, duration: 0, playing: false, at: Date.now(), revision: 0 });

export function follow(prev: Clock, next: Transport): Clock {
  const now = Date.now();
  const expected = prev.playing ? prev.position + Math.max(0, now - prev.at) : prev.position;
  const drift = Math.abs(next.position - expected);
  const jumped = drift > 750 || next.playing !== prev.playing;
  // Let PlaybackClock advance in rAF without re-rendering React 8 times a second while scrolling.
  if (!jumped && prev.duration > 0 && prev.duration === next.duration && drift <= 350) return prev;
  return { ...next, at: now, revision: prev.revision + (jumped ? 1 : 0) };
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

let last: { catalogue: string; lyrics?: Lyrics } | undefined;

/** The same lyrics object for the same catalogue, so a song told again with its cover does not redraw them. */
export function lyricsFor(song: Song): Lyrics | undefined {
  const catalogue = JSON.stringify([song.id, song.catalogue]);
  if (last?.catalogue !== catalogue) last = { catalogue, lyrics: readLyrics(song) };
  return last.lyrics;
}

function readLyrics(song: Song): Lyrics | undefined {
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

export function trackFor(song: Song, duration: number): Track | undefined {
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

/** The size that keeps the longest word on one line, or undefined when the usual size does. */
export function useFittedSize(
  container: RefObject<HTMLElement | null>, lyrics: Lyrics | undefined, font: string,
  basePx: (width: number) => number, always = false,
) {
  const [fitPx, setFitPx] = useState<number>();
  const widestWord = useMemo(() => longestWord(lyrics), [lyrics]);
  useLayoutEffect(() => {
    const el = container.current;
    if (!el || !widestWord) {
      setFitPx(undefined);
      return;
    }
    const update = () => {
      const scroll = el.querySelector<HTMLElement>(".lyric-scroll");
      const width = scroll ? scroll.clientWidth : el.clientWidth;
      const cs = scroll ? getComputedStyle(scroll) : undefined;
      const pad = cs ? (parseFloat(cs.paddingLeft) || 0) + (parseFloat(cs.paddingRight) || 0) : 40;
      const base = basePx(width);
      const available = Math.max(0, width - pad - 12);
      if (!available) return;
      const measured = measureWordWidth(widestWord, base, font) * 1.08;
      setFitPx(measured > available ? Math.max(16, Math.floor((base * available) / measured))
        : always ? Math.round(base) : undefined);
    };
    update();
    document.fonts?.ready.then(update);
    const observer = new ResizeObserver(update);
    observer.observe(el);
    return () => observer.disconnect();
  }, [widestWord, font, basePx, always]);
  return fitPx;
}

/** Marks the lines too far from view to be worth drawing. */
export function useFarLines(container: RefObject<HTMLElement | null>, rootMargin: string, redraws: DependencyList) {
  useEffect(() => {
    const scroll = container.current?.querySelector(".lyric-scroll");
    if (!scroll) return;
    const observer = new IntersectionObserver((entries) => {
      for (const entry of entries) entry.target.toggleAttribute("data-far", !entry.isIntersecting);
    }, { root: scroll, rootMargin });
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
  }, redraws);
}
