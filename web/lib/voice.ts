"use client";
// The browser's own speech: reading replies aloud (speechSynthesis, the same voices as the
// phone) and the mic (speech recognition, where the browser has it).

// ---------- Reading aloud ----------

// The tutor puts English in brackets; only the rest is read.
export const spokenPart = (text: string) =>
  text
    .replace(/\([^()]*\)/g, " ")
    .replace(/[ \t]+/g, " ")
    .trim();

const splitSentences = (text: string) =>
  (text.match(/[^.!?\n]+[.!?]*/g) ?? []).map((s) => s.trim()).filter((s) => /[\p{L}\p{N}]/u.test(s));

function allVoices(): SpeechSynthesisVoice[] {
  return typeof speechSynthesis === "undefined" ? [] : speechSynthesis.getVoices();
}

// The best voice for a language: the exact region first (e.g. pt-PT, not pt-BR), and the
// best quality installed (Premium, then Enhanced, then standard).
export function findVoice(tag: string): SpeechSynthesisVoice | null {
  const norm = (t: string) => t.replace("_", "-").toLowerCase();
  const wanted = norm(tag);
  const prefix = wanted.split("-")[0];
  const voices = allVoices();
  let candidates = voices.filter((v) => norm(v.lang) === wanted);
  if (!candidates.length) candidates = voices.filter((v) => norm(v.lang).startsWith(prefix + "-") || norm(v.lang) === prefix);
  const rank = (v: SpeechSynthesisVoice) => {
    const id = (v.voiceURI + " " + v.name).toLowerCase();
    return id.includes("premium") ? 0 : id.includes("enhanced") ? 1 : 2;
  };
  return candidates.sort((a, b) => rank(a) - rank(b))[0] ?? null;
}

// Voices load a moment after the page opens; this calls back when they're ready.
export function onVoicesReady(callback: () => void): () => void {
  if (typeof speechSynthesis === "undefined") return () => {};
  if (speechSynthesis.getVoices().length) callback();
  const handler = () => callback();
  speechSynthesis.addEventListener("voiceschanged", handler);
  return () => speechSynthesis.removeEventListener("voiceschanged", handler);
}

// iPhones only allow speech that started from a tap; call this in the first tap handler.
let unlocked = false;
export function unlockSpeech() {
  if (unlocked || typeof speechSynthesis === "undefined") return;
  unlocked = true;
  const u = new SpeechSynthesisUtterance(" ");
  u.volume = 0;
  speechSynthesis.speak(u);
}

// Reads a reply sentence by sentence. Muting goes silent at once, but the reading carries on
// in the background (timed by the length of each sentence), so unmuting picks it up about
// where it has got to.
export class Speaker {
  private sentences: string[] = [];
  private index = 0;
  private run = 0;
  private muted = false;
  private audibleAnyway = false;
  private timer: ReturnType<typeof setTimeout> | null = null;

  constructor(private tag: string, private rate = 0.9) {}

  get available(): boolean {
    return findVoice(this.tag) != null;
  }

  speak(text: string, alwaysAudible = false) {
    this.stop();
    this.sentences = splitSentences(spokenPart(text));
    this.index = 0;
    this.audibleAnyway = alwaysAudible;
    this.next(this.run);
  }

  setMuted(muted: boolean) {
    if (this.muted === muted && !this.audibleAnyway) return;
    const wasAudible = this.audible();
    this.muted = muted;
    this.audibleAnyway = false;
    if (wasAudible === this.audible() || this.index >= this.sentences.length) return;
    // Restart the current sentence the other way (aloud, or silently timed).
    const run = ++this.run;
    this.clearTimer();
    speechSynthesis.cancel();
    this.playCurrent(run);
  }

  stop() {
    this.run++;
    this.clearTimer();
    this.sentences = [];
    if (typeof speechSynthesis !== "undefined") speechSynthesis.cancel();
  }

  private audible() {
    return !this.muted || this.audibleAnyway;
  }

  private clearTimer() {
    if (this.timer) clearTimeout(this.timer);
    this.timer = null;
  }

  private next(run: number) {
    if (run !== this.run || this.index >= this.sentences.length) return;
    this.playCurrent(run);
  }

  private playCurrent(run: number) {
    const sentence = this.sentences[this.index];
    if (sentence == null) return;
    const advance = () => {
      if (run !== this.run) return;
      this.index++;
      this.next(run);
    };
    if (!this.audible()) {
      // Silent: wait about as long as the sentence would take to say.
      this.timer = setTimeout(advance, (sentence.length * 70) / this.rate + 300);
      return;
    }
    const voice = findVoice(this.tag);
    const u = new SpeechSynthesisUtterance(sentence);
    if (voice) u.voice = voice;
    u.lang = voice?.lang ?? this.tag;
    u.rate = this.rate;
    u.onend = advance;
    u.onerror = advance;
    speechSynthesis.speak(u);
  }
}

// ---------- The mic ----------

type Recognition = {
  lang: string;
  interimResults: boolean;
  continuous: boolean;
  onresult: ((e: any) => void) | null;
  onerror: ((e: any) => void) | null;
  onend: (() => void) | null;
  start(): void;
  stop(): void;
  abort(): void;
};

function recognitionClass(): (new () => Recognition) | null {
  if (typeof window === "undefined") return null;
  const w = window as any;
  return w.SpeechRecognition ?? w.webkitSpeechRecognition ?? null;
}

export const canRecogniseSpeech = () => recognitionClass() != null;

// Listens once. onText gets the words heard so far; onEnd is called when it stops.
export function listen(
  tag: string,
  onText: (text: string) => void,
  onError: (message: string) => void,
  onEnd: () => void
): () => void {
  const Rec = recognitionClass();
  if (!Rec) {
    onError("This browser has no speech recognition.");
    onEnd();
    return () => {};
  }
  const rec = new Rec();
  rec.lang = tag;
  rec.interimResults = true;
  rec.continuous = false;
  rec.onresult = (e) => {
    let text = "";
    for (let i = 0; i < e.results.length; i++) text += e.results[i][0].transcript;
    onText(text.trim());
  };
  rec.onerror = (e) => {
    const code = e?.error ?? "";
    if (code === "no-speech" || code === "aborted") return;
    onError(
      code === "not-allowed" || code === "service-not-allowed"
        ? "The mic needs permission (check the browser's site settings)."
        : `Speech recognition stopped (${code}).`
    );
  };
  rec.onend = onEnd;
  rec.start();
  return () => rec.stop();
}
