// Quizzes: the tutor writes a template (see quizTemplates.ts), the app shows it as an
// interactive card and sends the learner's answer back automatically.
// A direct port of Parley's Quiz.kt.

import type { Language } from "./languages";

export type Quiz =
  | { kind: "COMPLETE_SENTENCE"; sentence: string; options: string[] }
  | { kind: "MULTIPLE_CHOICE"; question: string; options: string[] }
  | { kind: "TRUE_FALSE"; statement: string }
  | { kind: "SPOT_THE_MISTAKE"; words: string[] }
  | { kind: "TYPE_TRANSLATION"; text: string }
  | { kind: "CONNECT_PAIRS"; left: string[]; right: string[] }
  | { kind: "ARRANGE_SENTENCE"; prompt: string | null; words: string[] }
  | { kind: "SORT_INTO_GROUPS"; groups: string[]; words: string[] }
  | { kind: "FLASHCARDS"; cards: [string, string][] }
  | { kind: "LISTEN_AND_CHOOSE"; sentence: string; options: string[] }
  | { kind: "LISTEN_AND_REPEAT"; sentence: string }
  | { kind: "SAY_IT"; sentence: string };

export type MessagePart = { kind: "TEXT"; text: string } | Quiz;

// Which templates the tutor may use in a chat, and why the others are switched off.
export type QuizAvailability = { available: string[]; unavailable: Record<string, string> };

export const TEMPLATE_NAMES = [
  "COMPLETE_SENTENCE",
  "MULTIPLE_CHOICE",
  "TRUE_FALSE",
  "SPOT_THE_MISTAKE",
  "TYPE_TRANSLATION",
  "CONNECT_PAIRS",
  "ARRANGE_SENTENCE",
  "SORT_INTO_GROUPS",
  "FLASHCARDS",
  "LISTEN_AND_CHOOSE",
  "LISTEN_AND_REPEAT",
  "SAY_IT",
];

const NEEDS_VOICE = ["LISTEN_AND_CHOOSE", "LISTEN_AND_REPEAT"];
const NEEDS_SPEECH_RECOGNITION = ["SAY_IT"];

export function quizAvailability(language: Language, canSpeak: boolean, canRecognise: boolean): QuizAvailability {
  const unavailable: Record<string, string> = {};
  if (!canSpeak) NEEDS_VOICE.forEach((n) => (unavailable[n] = `the browser has no voice for ${language.name}`));
  if (!canRecognise) {
    NEEDS_SPEECH_RECOGNITION.forEach(
      (n) => (unavailable[n] = `the browser has no speech recognition for ${language.name}`)
    );
  }
  return { available: TEMPLATE_NAMES.filter((n) => !(n in unavailable)), unavailable };
}

// ---------- The automatic answer messages ----------

const SELECTED = "Selected answer: ";
const PAIRS = "Selected pairs: ";
const ARRANGED = "Arranged sentence: ";
const TAPPED = "Tapped word: ";
const TYPED = "Typed translation: ";
const SORTED = "Sorted: ";
const FLASHCARDS = "Flashcards: ";
const SELF_RATED = "Self-rated: ";
const RECOGNISED = "Recognised as: ";

function after(answer: string, prefix: string): string | null {
  return answer.startsWith(prefix) ? answer.slice(prefix.length).trim() : null;
}

export const QuizAnswers = {
  SKIPPED_MIC: "Skipped: microphone not available",
  SOUNDED_SAME: "sounded the same",
  NOT_QUITE: "not quite",

  selected: (option: string) => SELECTED + option,
  selectedFrom: (a: string) => after(a, SELECTED),

  pairs: (pairs: [string, string][]) => PAIRS + pairs.map(([l, r]) => `${l} = ${r}`).join("; "),
  pairsFrom(a: string): [string, string][] | null {
    const rest = after(a, PAIRS);
    if (rest == null) return null;
    return rest
      .split(";")
      .map((p) => p.split("="))
      .filter((s) => s.length === 2)
      .map((s) => [s[0].trim(), s[1].trim()] as [string, string]);
  },

  arranged: (words: string[]) => ARRANGED + words.join(" "),
  arrangedFrom: (a: string) => after(a, ARRANGED),

  tapped: (word: string) => TAPPED + word,
  tappedFrom: (a: string) => after(a, TAPPED),

  typed: (text: string) => TYPED + text.trim(),
  typedFrom: (a: string) => after(a, TYPED),

  sorted: (groups: [string, string[]][]) =>
    SORTED + groups.map(([g, words]) => `${g}: ${words.join(", ")}`).join("; "),
  sortedFrom(a: string): [string, string[]][] | null {
    const rest = after(a, SORTED);
    if (rest == null) return null;
    return rest
      .split(";")
      .map((part) => {
        const i = part.indexOf(":");
        if (i < 0) return null;
        const group = part.slice(0, i).trim();
        if (!group) return null;
        const words = part
          .slice(i + 1)
          .split(",")
          .map((w) => w.trim())
          .filter(Boolean);
        return [group, words] as [string, string[]];
      })
      .filter((x): x is [string, string[]] => x != null);
  },

  flashcards: (knew: string[], didNotKnow: string[]) =>
    FLASHCARDS + "knew: " + (knew.join(", ") || "none") + "; didn't know: " + (didNotKnow.join(", ") || "none"),
  knewFrom(a: string): Set<string> | null {
    const rest = after(a, FLASHCARDS);
    if (rest == null) return null;
    const i = rest.indexOf("knew:");
    const knew = i < 0 ? "" : rest.slice(i + 5).split(";")[0];
    return new Set(
      knew
        .split(",")
        .map((w) => w.trim())
        .filter((w) => w && w !== "none")
    );
  },

  selfRated: (rating: string) => SELF_RATED + rating,
  selfRatedFrom: (a: string) => after(a, SELF_RATED),

  recognised: (text: string) => RECOGNISED + text.trim(),
  recognisedFrom: (a: string) => after(a, RECOGNISED),
};

// ---------- Parsing ----------

const GAP = /_+/;

class TemplateProblem extends Error {}
function fail(reason: string): never {
  throw new TemplateProblem(reason);
}

// Walks through the lines of a template, skipping blank lines.
class Lines {
  constructor(public lines: string[], public next: number) {}
  peek(): string | null {
    let i = this.next;
    while (i < this.lines.length && !this.lines[i].trim()) i++;
    return i < this.lines.length ? this.lines[i].trim() : null;
  }
  take(): string | null {
    while (this.next < this.lines.length && !this.lines[this.next].trim()) this.next++;
    return this.next < this.lines.length ? this.lines[this.next++].trim() : null;
  }
  textLine(what: string): string {
    const line = this.take();
    if (line == null || line.startsWith("{")) fail(`the ${what} line is missing`);
    return line;
  }
  listLine(what: string, example: string): string[] {
    const line = this.take();
    if (line == null) fail(`${what} is missing`);
    const items = listItems(line);
    if (!items) fail(`${what} must be on its own line, inside curly braces, like ${example}`);
    return items;
  }
}

function listItems(line: string): string[] | null {
  const t = line.trim();
  if (!t.startsWith("{") || !t.endsWith("}")) return null;
  return t
    .slice(1, -1)
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);
}

function checkCount(items: unknown[], min: number, max: number, what: string) {
  if (items.length < min || items.length > max) {
    fail(`there must be ${min} to ${max} ${what} (there were ${items.length})`);
  }
}

function checkDistinct(items: string[], what: string) {
  if (new Set(items).size !== items.length) fail(`the ${what} must all be different`);
}

function sameWords(a: string, b: string): boolean {
  const simplify = (s: string) =>
    Array.from(s.toLowerCase())
      .filter((c) => /[\p{L}\p{N}' ]/u.test(c))
      .join("")
      .split(" ")
      .filter(Boolean)
      .join(" ");
  return simplify(a) === simplify(b);
}

type ReadResult = { ok: true; quiz: Quiz; next: number } | { ok: false; reason: string };

function readTemplate(name: string, lines: string[], start: number): ReadResult {
  const l = new Lines(lines, start);
  try {
    let quiz: Quiz;
    switch (name) {
      case "COMPLETE_SENTENCE": {
        const sentence = l.textLine("sentence");
        const options = l.listLine("the options line", "{can, be, see}");
        checkCount(options, 2, 6, "options");
        if (!GAP.test(sentence)) fail("the sentence must mark the gap with an underscore _");
        quiz = { kind: name, sentence, options };
        break;
      }
      case "MULTIPLE_CHOICE": {
        const question = l.textLine("question");
        const options = l.listLine("the answers line", "{dog, cat, bird}");
        checkCount(options, 2, 6, "answers");
        quiz = { kind: name, question, options };
        break;
      }
      case "TRUE_FALSE":
        quiz = { kind: name, statement: l.textLine("statement") };
        break;
      case "SPOT_THE_MISTAKE": {
        const words = l.textLine("sentence").split(/\s+/).filter(Boolean);
        if (words.length < 3) fail("the sentence must have at least 3 words");
        quiz = { kind: name, words };
        break;
      }
      case "TYPE_TRANSLATION":
        quiz = { kind: name, text: l.textLine("text to translate") };
        break;
      case "CONNECT_PAIRS": {
        const left = l.listLine("the first list", "{cat, dog, house}");
        const right = l.listLine("the second list", "{gato, perro, casa}");
        if (left.length !== right.length) {
          fail(`both lists must have the same number of items (they had ${left.length} and ${right.length})`);
        }
        checkCount(left, 2, 6, "items in each list");
        checkDistinct(left, "items in the first list");
        checkDistinct(right, "items in the second list");
        quiz = { kind: name, left, right };
        break;
      }
      case "ARRANGE_SENTENCE": {
        const next = l.peek();
        if (next == null) fail("the pile of words is missing");
        const prompt = next.startsWith("{") ? null : l.textLine("instruction");
        const words = l.listLine("the pile of words", "{me, gusta, el, café}");
        checkCount(words, 2, 16, "words in the pile");
        quiz = { kind: name, prompt, words };
        break;
      }
      case "SORT_INTO_GROUPS": {
        const groups = l.listLine("the groups line", "{masculine, feminine}");
        const words = l.listLine("the words line", "{perro, casa, libro, mesa}");
        checkCount(groups, 2, 3, "groups");
        checkCount(words, 3, 12, "words");
        checkDistinct(groups, "groups");
        checkDistinct(words, "words");
        quiz = { kind: name, groups, words };
        break;
      }
      case "FLASHCARDS": {
        const items = l.listLine("the cards line", "{perro = dog, casa = house}");
        checkCount(items, 2, 10, "cards");
        const cards = items.map((item) => {
          const sides = item.split("=");
          if (sides.length !== 2 || sides.some((s) => !s.trim())) {
            fail(`each card must be written as front = back ("${item}" isn't)`);
          }
          return [sides[0].trim(), sides[1].trim()] as [string, string];
        });
        checkDistinct(
          cards.map((c) => c[0]),
          "card fronts"
        );
        quiz = { kind: name, cards };
        break;
      }
      case "LISTEN_AND_CHOOSE": {
        const sentence = l.textLine("sentence to read aloud");
        const options = l.listLine("the options line", "{Tengo un perro., Tengo un pelo.}");
        checkCount(options, 2, 4, "options");
        if (!options.some((o) => sameWords(o, sentence))) {
          fail("one option must be exactly the sentence that is read aloud");
        }
        quiz = { kind: name, sentence, options };
        break;
      }
      case "LISTEN_AND_REPEAT":
        quiz = { kind: name, sentence: l.textLine("sentence") };
        break;
      case "SAY_IT":
        quiz = { kind: name, sentence: l.textLine("sentence") };
        break;
      default:
        fail(`${name} is not a known template`);
    }
    return { ok: true, quiz, next: l.next };
  } catch (e) {
    if (e instanceof TemplateProblem) return { ok: false, reason: e.message };
    throw e;
  }
}

const cleaned = (line: string) => line.trim().replace(/^[*`#:. ]+|[*`#:. ]+$/g, "");

function templateName(line: string): string | null {
  const name = cleaned(line);
  return TEMPLATE_NAMES.includes(name) ? name : null;
}

const normalize = (name: string) => name.toUpperCase().replace(/[\s-]+/g, "_");

function editDistance(a: string, b: string): number {
  let previous = Array.from({ length: b.length + 1 }, (_, i) => i);
  for (let i = 1; i <= a.length; i++) {
    const current = [i];
    for (let j = 1; j <= b.length; j++) {
      const cost = a[i - 1] === b[j - 1] ? 0 : 1;
      current[j] = Math.min(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost);
    }
    previous = current;
  }
  return previous[b.length];
}

// Does this line look like a template header, perhaps with a typo? Only identifier-like lines
// (with "_" or in capitals) count, so ordinary sentences are never mistaken for one.
function looksLikeHeader(line: string): boolean {
  const name = cleaned(line);
  if (name.length < 5 || name.length > 40 || !/\p{L}/u.test(name)) return false;
  const identifierLike = name.includes("_") || name === name.toUpperCase();
  if (!identifierLike) return false;
  const n = normalize(name);
  return TEMPLATE_NAMES.some((t) => editDistance(t, n) <= Math.max(1, Math.floor(t.length / 5)));
}

function closestTemplateName(line: string): string {
  const n = normalize(cleaned(line));
  return [...TEMPLATE_NAMES].sort((a, b) => editDistance(a, n) - editDistance(b, n))[0];
}

// While streaming: could this unfinished last line still turn into a template header?
function mayBecomeHeader(line: string): boolean {
  const name = cleaned(line);
  if (!name || !(name.includes("_") || name === name.toUpperCase())) return false;
  const n = normalize(name);
  return TEMPLATE_NAMES.some((t) => t.startsWith(n));
}

// Splits a reply into text and quizzes. While streaming, anything from a template header on is
// hidden until the template is complete.
export function parseMessage(text: string, streaming = false): MessagePart[] {
  const lines = text.split("\n");
  const parts: MessagePart[] = [];
  let buffer: string[] = [];
  const flush = () => {
    const chunk = buffer.join("\n").trim();
    if (chunk) parts.push({ kind: "TEXT", text: chunk });
    buffer = [];
  };
  let i = 0;
  while (i < lines.length) {
    const line = lines[i];
    const name = templateName(line);
    if (name) {
      const result = readTemplate(name, lines, i + 1);
      if (result.ok) {
        flush();
        parts.push(result.quiz);
        i = result.next;
        continue;
      }
      if (streaming) {
        flush();
        return parts;
      }
    } else if (streaming && (looksLikeHeader(line) || (i === lines.length - 1 && mayBecomeHeader(line)))) {
      flush();
      return parts;
    }
    buffer.push(line);
    i++;
  }
  flush();
  return parts;
}

// What's wrong with the quiz in a finished reply, or null if it's fine (or has none).
export function findQuizProblem(text: string, availability: QuizAvailability): string | null {
  const lines = text.split("\n");
  let quizzes = 0;
  let i = 0;
  while (i < lines.length) {
    const line = lines[i];
    if (templateName(line) || looksLikeHeader(line)) {
      const name = templateName(line);
      if (!name) {
        return (
          `the line "${line.trim()}" looks like a template name but isn't one. ` +
          `Write the template name exactly, in capitals, alone on its line, e.g. ${closestTemplateName(line)}`
        );
      }
      const reason = availability.unavailable[name];
      if (reason) {
        return `${name} can't be used in this chat (${reason}). Use one of these instead: ${availability.available.join(", ")}`;
      }
      const result = readTemplate(name, lines, i + 1);
      if (!result.ok) return `in the ${name} quiz, ${result.reason}`;
      quizzes++;
      i = result.next;
      continue;
    }
    i++;
  }
  if (quizzes > 1) return `it contained ${quizzes} quizzes, but only one quiz per message is allowed`;
  return null;
}

export function repairMessage(problem: string): string {
  return (
    "[App: the learner has NOT seen your last message, because its quiz couldn't be shown: " +
    `${problem}. Send your whole message again, with the quiz written exactly as described ` +
    "in the QUIZ TEMPLATES.]"
  );
}

// Last resort: the reply with the broken quiz cut off (from its header onwards).
export function withoutBrokenQuiz(text: string): string {
  const lines = text.split("\n");
  const at = lines.findIndex((l) => templateName(l) || looksLikeHeader(l));
  return at < 0 ? text : lines.slice(0, at).join("\n").trim();
}

// What read-aloud says for a reply (quizzes that would give the answer away aren't read).
export function spokenText(text: string): string {
  return parseMessage(text)
    .map((p) => {
      switch (p.kind) {
        case "TEXT":
          return p.text;
        case "COMPLETE_SENTENCE":
          return p.sentence.replace(/_+/g, " … ");
        case "MULTIPLE_CHOICE":
          return p.question;
        case "TRUE_FALSE":
          return p.statement;
        case "ARRANGE_SENTENCE":
          return p.prompt;
        default:
          return null;
      }
    })
    .filter((t): t is string => !!t)
    .join("\n");
}

export function splitAtGap(sentence: string): [string, string] {
  const m = GAP.exec(sentence);
  if (!m) return [sentence, ""];
  return [sentence.slice(0, m.index), sentence.slice(m.index + m[0].length)];
}

// A shuffled copy, always the same for the same quiz, and never in the original order.
export function shuffledForDisplay(items: string[], seedText: string): string[] {
  if (items.length < 2) return items;
  let seed = 0;
  for (let i = 0; i < seedText.length; i++) seed = (Math.imul(31, seed) + seedText.charCodeAt(i)) | 0;
  const random = () => {
    seed = (seed + 0x6d2b79f5) | 0;
    let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
  const shuffled = [...items];
  for (let i = shuffled.length - 1; i > 0; i--) {
    const j = Math.floor(random() * (i + 1));
    [shuffled[i], shuffled[j]] = [shuffled[j], shuffled[i]];
  }
  const same = shuffled.every((x, i) => x === items[i]);
  return same ? [...items.slice(1), items[0]] : shuffled;
}
