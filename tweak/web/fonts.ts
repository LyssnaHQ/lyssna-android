import { FONTS } from "./preferences";

const KANA = /[\p{Script=Hiragana}\p{Script=Katakana}]/u;
const HANGUL = /\p{Script=Hangul}/u;
const HAN = /\p{Script=Han}/u;
const TRADITIONAL = /[們說過這個來時會愛對為無還後見聽覺夢淚離開讓從沒誰]/;

const LOADERS: Record<string, () => Promise<unknown>> = {
  JP: () => import("@fontsource-variable/noto-sans-jp"),
  KR: () => import("@fontsource-variable/noto-sans-kr"),
  SC: () => import("@fontsource-variable/noto-sans-sc"),
  TC: () => import("@fontsource-variable/noto-sans-tc"),
};
const loaded = new Set<string>();

/** Android only has these scripts in regular weight. The song's language comes first, as they share characters. */
function eastAsian(text: string): string[] {
  if (KANA.test(text)) return ["JP", "SC", "TC", "KR"];
  if (HANGUL.test(text)) return ["KR", "JP", "SC", "TC"];
  if (HAN.test(text)) return TRADITIONAL.test(text) ? ["TC", "SC", "JP"] : ["SC", "TC", "JP"];
  return [];
}

/** Loads the Noto Sans CJK face sheets on demand so non-CJK pages skip 470 @font-face rules. */
function loadEastAsian(regions: string[]) {
  for (const region of regions) {
    if (loaded.has(region)) continue;
    loaded.add(region);
    void LOADERS[region]?.();
  }
}

/** Adds the fonts the text needs to a stack, before its generic family. */
export function withEastAsian(stack: string, text: string): string {
  if (!stack.includes(",")) return stack;
  const regions = eastAsian(text);
  if (!regions.length) return stack;
  loadEastAsian(regions);
  const fonts = regions.map((region) => `"Noto Sans ${region} Variable"`);
  const at = stack.lastIndexOf(",");
  return [stack.slice(0, at), ...fonts, stack.slice(at + 1).trim()].join(", ");
}

/** The interface font, for titles and credits. */
export const DETAIL_FONT: string = FONTS.find(([id]) => id === "Metropolis")![2];
