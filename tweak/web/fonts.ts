import { FONTS } from "./preferences";
import "@fontsource-variable/noto-sans-jp";
import "@fontsource-variable/noto-sans-kr";
import "@fontsource-variable/noto-sans-sc";
import "@fontsource-variable/noto-sans-tc";

const KANA = /[\p{Script=Hiragana}\p{Script=Katakana}]/u;
const HANGUL = /\p{Script=Hangul}/u;
const HAN = /\p{Script=Han}/u;
const TRADITIONAL = /[們說過這個來時會愛對為無還後見聽覺夢淚離開讓從沒誰]/;

/** Android only has these scripts in regular weight. The song's language comes first, as they share characters. */
function eastAsian(text: string): string[] {
  if (KANA.test(text)) return ["JP", "SC", "TC", "KR"];
  if (HANGUL.test(text)) return ["KR", "JP", "SC", "TC"];
  if (HAN.test(text)) return TRADITIONAL.test(text) ? ["TC", "SC", "JP"] : ["SC", "TC", "JP"];
  return [];
}

/** Adds the fonts the text needs to a stack, before its generic family. */
export function withEastAsian(stack: string, text: string): string {
  if (!stack.includes(",")) return stack;
  const fonts = eastAsian(text).map((region) => `"Noto Sans ${region} Variable"`);
  const at = stack.lastIndexOf(",");
  return [stack.slice(0, at), ...fonts, stack.slice(at + 1).trim()].join(", ");
}

/** The interface font, for titles and credits. */
export const DETAIL_FONT: string = FONTS.find(([id]) => id === "Metropolis")![2];
