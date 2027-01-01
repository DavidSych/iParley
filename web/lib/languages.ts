// Languages you can practise. "code" is a short ID used to store its notes and chat.

export type Language = {
  code: string;
  name: string;
  nativeName: string;
};

// Languages offered in the "+" dialog. You can also type any other language there.
export const suggestedLanguages: Language[] = [
  { code: "es", name: "Spanish", nativeName: "Español" },
  { code: "fr", name: "French", nativeName: "Français" },
  { code: "de", name: "German", nativeName: "Deutsch" },
  { code: "it", name: "Italian", nativeName: "Italiano" },
  { code: "pt", name: "Portuguese", nativeName: "Português" },
  { code: "en", name: "English", nativeName: "English" },
  { code: "nl", name: "Dutch", nativeName: "Nederlands" },
  { code: "cs", name: "Czech", nativeName: "Čeština" },
  { code: "pl", name: "Polish", nativeName: "Polski" },
  { code: "uk", name: "Ukrainian", nativeName: "Українська" },
  { code: "ru", name: "Russian", nativeName: "Русский" },
  { code: "sv", name: "Swedish", nativeName: "Svenska" },
  { code: "no", name: "Norwegian", nativeName: "Norsk" },
  { code: "el", name: "Greek", nativeName: "Ελληνικά" },
  { code: "tr", name: "Turkish", nativeName: "Türkçe" },
  { code: "ar", name: "Arabic", nativeName: "العربية" },
  { code: "he", name: "Hebrew", nativeName: "עברית" },
  { code: "hi", name: "Hindi", nativeName: "हिन्दी" },
  { code: "ja", name: "Japanese", nativeName: "日本語" },
  { code: "ko", name: "Korean", nativeName: "한국어" },
  { code: "zh", name: "Chinese (Mandarin)", nativeName: "中文" },
  { code: "vi", name: "Vietnamese", nativeName: "Tiếng Việt" },
  { code: "th", name: "Thai", nativeName: "ไทย" },
  { code: "id", name: "Indonesian", nativeName: "Bahasa Indonesia" },
  { code: "klingon", name: "Klingon", nativeName: "tlhIngan Hol" },
];

// A small, stable hash (like Kotlin's String.hashCode), for names without Latin letters.
function hashCode(text: string): number {
  let h = 0;
  for (let i = 0; i < text.length; i++) h = (Math.imul(31, h) + text.charCodeAt(i)) | 0;
  return h >>> 0;
}

// Turns a typed language name (e.g. "Welsh") into a Language, reusing a suggestion if it matches.
export function languageFromName(name: string): Language {
  const trimmed = name.trim();
  const lower = trimmed.toLowerCase();
  const match = suggestedLanguages.find(
    (l) => l.name.toLowerCase() === lower || l.nativeName.toLowerCase() === lower
  );
  if (match) return match;
  const slug = lower.replace(/[^a-z0-9]/g, "");
  const code = slug || "lang" + hashCode(trimmed);
  const displayName = trimmed.charAt(0).toUpperCase() + trimmed.slice(1);
  return { code, name: displayName, nativeName: "" };
}

export function isSuggested(language: Language): boolean {
  return suggestedLanguages.some((l) => l.code === language.code);
}

// The language tag the browser's speech features expect.
export function localeTag(language: Language): string {
  switch (language.code) {
    case "zh":
      return "zh-CN";
    case "no":
      return "nb-NO";
    case "pt":
      return "pt-PT"; // European Portuguese (voice and mic), not Brazilian
    default:
      return language.code;
  }
}

// Mic and read-aloud: only for real languages the browser knows (none for Klingon).
export function supportsVoice(language: Language): boolean {
  return isSuggested(language) && language.code !== "klingon";
}
