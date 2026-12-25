import type { Line, Lyrics, Word } from "@desktop/types";

/** The desktop app shapes parsed lyrics in Rust (src/lyric_parse.rs); these are the same rules. */

/** Spaces between words lead the next one, while a space timed on its own trails the word before it. */
function spaceWords(line: Line): Line {
  const words: Word[] = [];
  let between = "";
  for (const word of line.words) {
    const text = between + word.text;
    const previous = words.at(-1);
    if (text.trim()) {
      between = text.match(/\s+$/u)?.[0] ?? "";
      words.push({ ...word, text: text.trimEnd() });
    } else if (previous && !between) {
      words[words.length - 1] = { ...previous, text: `${previous.text} ` };
    }
  }
  return { ...line, words };
}

const BRACKETS = ["()", "[]", "（）", "［］"];

/** Where the bracket at one end closes: its index, -1 without a partner, or undefined for no bracket. */
function partner(chars: string[], fromStart: boolean): number | undefined {
  const pair = BRACKETS.find(([open, close]) => fromStart ? chars[0] === open : chars.at(-1) === close);
  if (!pair) return undefined;
  let depth = 0;
  for (let step = 0; step < chars.length; step++) {
    const index = fromStart ? step : chars.length - 1 - step;
    if (chars[index] === pair[0]) depth++;
    else if (chars[index] === pair[1]) depth--;
    if (depth === 0) return index;
  }
  return -1;
}

/** How many brackets wrap the text at each end, counting stray ones but not those closed inside it. */
function wrappingBrackets(text: string) {
  const chars = [...text].filter((character) => character.trim());
  let leading = 0;
  let trailing = 0;
  while (chars.length) {
    const start = partner(chars, true);
    if (start !== undefined && start === chars.length - 1) {
      chars.pop();
      chars.shift();
      leading++;
      trailing++;
    } else if (start === -1) {
      chars.shift();
      leading++;
    } else if (partner(chars, false) === -1) {
      chars.pop();
      trailing++;
    } else break;
  }
  return { leading, trailing };
}

function unwrap(text: string) {
  const { leading, trailing } = wrappingBrackets(text);
  let result = text.trim();
  for (let i = 0; i < leading; i++) result = result.slice(1).trimStart();
  for (let i = 0; i < trailing; i++) result = result.slice(0, -1).trimEnd();
  return result;
}

function unwrapWords(words: Word[]) {
  const { leading, trailing } = wrappingBrackets(words.map((word) => word.text).join(""));
  if (!leading && !trailing) return words;
  const result = words.map((word) => ({ ...word }));
  for (let i = 0; i < leading; i++) {
    const word = result.find((item) => item.text.trim());
    if (word) word.text = word.text.replace(/^(\s*)\S/u, "$1");
  }
  for (let i = 0; i < trailing; i++) {
    const word = result.findLast((item) => item.text.trim());
    if (word) word.text = word.text.replace(/\S(\s*)$/u, "$1");
  }
  return result.filter((word) => word.text.trim());
}

/** Backing vocals already show smaller under the lead, so the brackets around them go. */
function plainBackground(line: Line): Line {
  if (!line.background) return line;
  return {
    ...line,
    text: unwrap(line.text),
    romanization: line.romanization && unwrap(line.romanization),
    words: unwrapWords(line.words),
    romanization_words: line.romanization_words && unwrapWords(line.romanization_words),
  };
}

function fitToWords(line: Line): Line {
  const first = line.words[0];
  if (!first) return line;
  return { ...line, start_ms: first.start_ms, end_ms: Math.max(line.words.at(-1)!.end_ms, first.start_ms) };
}

const joined = (words: Word[]) => words.map((word) => word.text).join("").trim().split(/\s+/).join(" ");

/** Moves a bracketed aside such as "I was a girl (I was a girl)" to a backing line of its own. */
function splitBracketed(line: Line): Line[] {
  if (line.background || line.words.length < 2) return [line];
  let depth = 0;
  const bracketed = line.words.map(({ text }) => {
    const inside = depth > 0 || text.trimStart().startsWith("(");
    for (const character of text) {
      if (character === "(") depth++;
      else if (character === ")") depth = Math.max(0, depth - 1);
    }
    return inside;
  });
  if (!bracketed.includes(true) || !bracketed.includes(false)) return [line];
  const lead: Word[] = [];
  const background: Word[] = [];
  line.words.forEach((word, index) => {
    if (bracketed[index]) {
      const plain = word.text.replace(/[()]/g, "");
      const text = background.length ? plain : plain.trimStart();
      if (text.trim()) background.push({ ...word, text });
    } else {
      const previous = lead.at(-1);
      const starts = !previous || /\s$/.test(previous.text);
      lead.push({ ...word, text: starts ? word.text.trimStart() : word.text });
    }
  });
  if (!background.length) return [line];
  return [
    { ...line, text: joined(lead), words: lead },
    fitToWords({
      start_ms: 0,
      end_ms: 0,
      text: joined(background),
      translation: "",
      romanization: "",
      words: background,
      background: true,
      opposite: line.opposite,
      sung_by: line.sung_by,
    }),
  ];
}

const capitalized = (text: string) => text.replace(/\p{L}/u, (letter) => letter.toUpperCase());

function capitalizeFirst(words: Word[]) {
  const first = words.findIndex((word) => /\p{L}/u.test(word.text));
  return words.map((word, index) => (index === first ? { ...word, text: capitalized(word.text) } : word));
}

function capitalizeBackground(line: Line): Line {
  if (!line.background) return line;
  return {
    ...line,
    text: capitalized(line.text),
    romanization: line.romanization && capitalized(line.romanization),
    words: capitalizeFirst(line.words),
    romanization_words: line.romanization_words && capitalizeFirst(line.romanization_words),
  };
}

export const asOnDesktop = (lines: Line[], synced: boolean): Lyrics["lines"] =>
  (synced ? lines.map(spaceWords).map(plainBackground).map(fitToWords).flatMap(splitBracketed) : lines.map(plainBackground))
    .map(capitalizeBackground);
