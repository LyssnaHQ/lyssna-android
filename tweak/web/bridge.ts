type PlainWord = { text: string; start_ms: number; end_ms: number };
type SourceLine = {
  text: string;
  romanization?: string;
  romanization_words: PlainWord[];
  words: PlainWord[];
};
type RomanizedLine = {
  text: string;
  words: (PlainWord & { from: number | null; estimated: boolean })[];
} | null;

const FOREIGN = /[^\p{Script=Latin}\p{Script=Common}\p{Script=Inherited}]/u;
const KANA = /[\p{Script=Hiragana}\p{Script=Katakana}]/u;
const HAN = /\p{Script=Han}/u;

/** Shares a supplied reading over the line's sung time by letter count. */
function shareOut(reading: string, words: PlainWord[]) {
  const parts = reading.trim().split(/\s+/);
  const start = words[0].start_ms;
  const span = words[words.length - 1].end_ms - start;
  const total = parts.reduce((sum, part) => sum + part.length, 0) || 1;
  let sung = 0;
  return parts.map((part, index) => {
    const from = start + (span * sung) / total;
    sung += part.length;
    return {
      text: (index ? " " : "") + part,
      start_ms: Math.round(from),
      end_ms: Math.round(start + (span * sung) / total),
      from: null,
      estimated: true,
    };
  });
}

function romanize(lines: SourceLine[]): RomanizedLine[] {
  // Android reads kanji as Chinese, so Japanese songs only use readings that came with the lyrics.
  const japanese = lines.some((line) => KANA.test(line.text));
  const texts: string[] = [];
  const queue = (text: string) => texts.push(text) - 1;
  const jobs = lines.map((line) => {
    if (line.romanization_words.length || line.romanization?.trim()) return undefined;
    if (japanese || !FOREIGN.test(line.text)) return undefined;
    return { text: queue(line.text), words: line.words.map((word) => queue(word.text)) };
  });
  const latin = texts.length
    ? JSON.parse(window.LyssnaAndroid?.transliterate(JSON.stringify(texts)) ?? "[]") as string[]
    : [];
  return lines.map((line, index) => {
    if (line.romanization_words.length) {
      return {
        text: line.romanization?.trim() || line.romanization_words.map((word) => word.text).join("").trim(),
        words: line.romanization_words.map((word) => ({ ...word, from: null, estimated: false })),
      };
    }
    if (line.romanization?.trim()) {
      const text = line.romanization.trim();
      return { text, words: line.words.length ? shareOut(text, line.words) : [] };
    }
    const job = jobs[index];
    if (!job || latin[job.text] === undefined) return null;
    return {
      text: latin[job.text],
      words: line.words.map((word, at) => {
        const joinsHan = at > 0 && HAN.test(word.text.slice(0, 1)) && /\S$/u.test(line.words[at - 1].text);
        return {
          text: (joinsHan ? " " : "") + latin[job.words[at]],
          start_ms: word.start_ms,
          end_ms: word.end_ms,
          from: at,
          estimated: false,
        };
      }),
    };
  });
}

export const rpc = async <T>(command: string, args?: Record<string, unknown>): Promise<T> => {
  if (command === "open_link" && typeof args?.url === "string") {
    window.LyssnaAndroid?.openLink(args.url);
  } else if (command === "romanize_lyrics") {
    return romanize(args?.lines as SourceLine[]) as T;
  } else if (command === "lyssna_capitals" || command === "lyssna_syllables") {
    const answer = await fetch(`guide/${command.slice("lyssna_".length)}`);
    if (!answer.ok) throw new Error("Word list unavailable");
    return [answer.headers.get("etag") ?? "", await answer.text()] as T;
  }
  return undefined as T;
};

export const subscribe = async () => () => {};
