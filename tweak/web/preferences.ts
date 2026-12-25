import { cleanAnimatorValues, cleanSavedPresets, presetOf } from "@desktop/animator-tuning";
import { emptyState } from "@desktop/state";
import type { AppState } from "@desktop/state";
import { parseTransfer, sharedSettings, standalonePreferences, type SettingsTransfer } from "@desktop/transfer-format";
import { WORD_FILTERS } from "@desktop/word-filter";

export type Settings = AppState["settings"] & { canvas_expand?: boolean; check_updates?: boolean; lyrics_caption?: boolean };

export const SOURCES = [
  ["lyssna", "Lyssna Lyrics", "Approved community syncs. Sends the Spotify ID or ISRC."],
  ["apple", "Apple Music", "Apple Music syncs. Sends the ISRC or song details."],
  ["lrcred", "lrc.red", "Fills gaps, without its AI syncs. Sends the ISRC."],
  ["spotify", "Spotify", "Spotify’s own lyrics, through the account you use here."],
] as const;
const SOURCE_IDS: string[] = SOURCES.map(([id]) => id);

/** Lyrics at 100% on a phone. Saved sizes use the desktop scale, where 100% is 36. */
const PHONE_SIZE = 20;
export const DESKTOP_SIZE = 36;

export const FONTS = [
  ["", "Inter", '"Inter Variable", "Lyssna Vazirmatn", sans-serif'],
  ["Metropolis", "Metropolis", 'Metropolis, "Lyssna Vazirmatn", sans-serif'],
  ["sans-serif", "System", "sans-serif"],
  ["serif", "Serif", "serif"],
  ["monospace", "Monospaced", "monospace"],
] as const;

/** The chosen font. The desktop app can turn its choice off without forgetting it. */
export const fontOf = (settings: Settings) => settings.lyrics_font_enabled === false ? "" : settings.lyric_font ?? "";
export const fontStack = (settings: Settings) =>
  FONTS.find(([id]) => id === fontOf(settings))?.[2] ?? FONTS[0][2];

/** What the settings screen can change, at its starting values. */
export const DEFAULTS = {
  lyrics_background: "animated",
  lyrics_background_brightness: 100,
  lyrics_background_blur: 0,
  lyrics_hide_artwork: false,
  lyrics_artwork_right: false,
  lyrics_pinned_footer: "no_writers",
  lyric_font: "",
  lyrics_font_enabled: true,
  lyric_size: DESKTOP_SIZE,
  lyrics_word_filter: "off",
  lyrics_right_align: false,
  lyrics_flip_duet: false,
  lyrics_wide_duet: true,
  lyrics_sections: true,
  lyrics_section_headings: true,
  lyrics_simple: false,
  lyrics_minimal: false,
  lyrics_keep_overlaps: true,
  lyrics_highlighter: false,
  lyrics_highlighter_color: "#d4b80f",
  space_gravity: false,
  gravity_word_density: 100,
  gravity_links: true,
  lyrics_visualiser: false,
  lyrics_visualiser_opacity: 40,
  lyrics_translations: false,
  romanized: false,
  lyrics_snowfall: false,
  lyrics_smooth_scroll: true,
  lyrics_follow_button: true,
  lyrics_early_scroll: true,
  lyrics_early_scroll_ms: 200,
  experimental_word_sync: true,
  estimate_syllables: false,
  split_existing_words: false,
  lyric_offset_ms: 0,
  lyrics_hide_npv: true,
  lyrics_caption: true,
  canvas_expand: true,
  check_updates: true,
} satisfies Partial<Settings>;

const CHOICES: Record<string, readonly string[]> = {
  lyrics_background: ["animated", "static", "cover", "color", "none"],
  lyrics_pinned_footer: ["off", "no_writers", "full"],
  lyric_font: FONTS.map(([id]) => id),
  lyrics_word_filter: WORD_FILTERS.map(([id]) => id),
};
const RANGES: Record<string, readonly [number, number]> = {
  lyrics_background_brightness: [20, 150],
  lyrics_background_blur: [0, 48],
  lyric_size: [DESKTOP_SIZE * 0.7, DESKTOP_SIZE * 1.7],
  gravity_word_density: [50, 150],
  lyrics_visualiser_opacity: [0, 100],
  lyrics_early_scroll_ms: [0, 1000],
  lyric_offset_ms: [-10_000, 10_000],
};

const record = (value: unknown): Record<string, unknown> =>
  value && typeof value === "object" && !Array.isArray(value) ? value as Record<string, unknown> : {};
const strings = (value: unknown) =>
  Array.isArray(value) ? value.filter((item): item is string => typeof item === "string") : [];

/** Keeps known settings with usable values, so a saved or imported file cannot break the lyrics. */
export function clean(input: unknown): Partial<Settings> {
  const values = record(input);
  const result: Record<string, unknown> = {};
  for (const [key, fallback] of Object.entries(DEFAULTS)) {
    const value = values[key];
    if (typeof value !== typeof fallback) continue;
    if (CHOICES[key] && !CHOICES[key].includes(value as string)) continue;
    if (key === "lyrics_highlighter_color" && value !== "cover" && !/^#[0-9a-f]{6}$/i.test(value as string)) continue;
    if (typeof value === "number") {
      if (!Number.isFinite(value)) continue;
      const [min, max] = RANGES[key];
      result[key] = Math.min(max, Math.max(min, value));
    } else {
      result[key] = value;
    }
  }
  if (values.lyrics_animator) {
    const animator = record(values.lyrics_animator);
    result.lyrics_animator = {
      preset: presetOf(animator),
      ...(animator.custom ? { custom: cleanAnimatorValues(animator.custom) } : {}),
      ...(animator.saved ? { saved: cleanSavedPresets(animator.saved) } : {}),
      ...(typeof animator.selected === "string" ? { selected: animator.selected } : {}),
    };
  }
  if (values.lyric_song_offsets) {
    result.lyric_song_offsets = Object.fromEntries(
      Object.entries(record(values.lyric_song_offsets)).filter(([uri, offset]) =>
        /^spotify:track:[A-Za-z0-9]{22}$/.test(uri) && typeof offset === "number"
        && Number.isFinite(offset) && Math.abs(offset) <= 10_000),
    );
  }
  if (Array.isArray(values.lyrics_source_order)) {
    const order = strings(values.lyrics_source_order).filter((id) => SOURCE_IDS.includes(id));
    result.lyrics_source_order = [...new Set([...order, ...SOURCE_IDS])];
  }
  if (Array.isArray(values.lyrics_sources_disabled)) {
    result.lyrics_sources_disabled = strings(values.lyrics_sources_disabled).filter((id) => SOURCE_IDS.includes(id));
  }
  return result as Partial<Settings>;
}

const matches = (a: unknown, b: unknown) => JSON.stringify(a) === JSON.stringify(b);

/** What turns `before` into `now`, as a JSON merge patch. */
export function changes(before: object, now: object): Record<string, unknown> {
  const [from, to] = [record(before), record(now)];
  const patch: Record<string, unknown> = {};
  for (const key of new Set([...Object.keys(from), ...Object.keys(to)])) {
    const [a, b] = [from[key], to[key]];
    if (matches(a, b)) continue;
    const nested = [a, b].some((value) => value && typeof value === "object" && !Array.isArray(value));
    patch[key] = nested ? changes(record(a), record(b)) : b ?? null;
  }
  return patch;
}

const base: Settings = {
  ...emptyState.settings,
  ...DEFAULTS,
  lyrics_source_order: SOURCE_IDS,
  lyrics_sources_disabled: [],
  canvas_lyrics: false,
  animated_covers: false,
  lyrics_up_next: false,
  lyrics_skeleton: false,
  // Lyrics carry their own translations here; the desktop's translate service is not in the app.
  lyrics_translate: false,
  fullscreen_always_show: "both",
};

export const withDefaults = (saved: Partial<Settings>): Settings => ({ ...base, ...saved });

export const forPhone = (settings: Settings): Settings => ({
  ...settings,
  lyric_size: Math.round((settings.lyric_size / DESKTOP_SIZE) * PHONE_SIZE * 10) / 10,
});

/** Reads the settings out of a Lyssna settings file from any of the apps. */
export function readTransfer(text: string): Partial<Settings> {
  return clean(standalonePreferences(parseTransfer(text)));
}

export const writeTransfer = (saved: Partial<Settings>) => JSON.stringify({
  format: "lyssna-settings",
  version: 1,
  source: "standalone",
  exportedAt: new Date().toISOString(),
  standalone: { settings: sharedSettings(saved) },
  lyrics: [],
} satisfies SettingsTransfer, null, 2);
