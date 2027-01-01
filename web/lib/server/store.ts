// Where everything is kept: a small Redis database (Upstash, connected through Vercel).
// Each profile has its own set of "files":
//   profiles                          all profiles (id -> name)
//   p:<profile>:notes:master          the tutor's notes about the learner, across languages
//   p:<profile>:notes:<language>      the tutor's notes for one language
//   p:<profile>:langs                 the languages started (code -> name, last practised)
//   p:<profile>:chat:<language>       the saved conversation in one language
import "server-only";
import { Redis } from "@upstash/redis";
import type { Language } from "../languages";
import { languageNotesTemplate, MASTER_TEMPLATE } from "../prompt";

// Reads the connection details Vercel's Upstash integration sets (KV_REST_API_URL and
// KV_REST_API_TOKEN, or the UPSTASH_REDIS_REST_* names).
let client: Redis | null = null;
function redis(): Redis {
  if (!client) {
    const { url, token } = redisSettings();
    if (!url || !token) throw new Error("The database isn't connected (no Redis settings found).");
    client = new Redis({ url, token, automaticDeserialization: false });
  }
  return client;
}

export type Profile = { id: string; name: string; created: number };
export type StartedLanguage = Language & { lastPractised: number };
export type StoredMessage = {
  fromUser: boolean;
  text: string;
  hidden?: boolean;
  automated?: boolean;
  time: number;
};

const MAX_SAVED_MESSAGES = 400;

// Vercel may add a custom prefix (e.g. STORAGE_KV_REST_API_URL), so accept any prefix.
function redisSettings(): { url?: string; token?: string } {
  for (const [name, url] of Object.entries(process.env)) {
    if (!url) continue;
    for (const suffix of ["KV_REST_API_URL", "REDIS_REST_URL"]) {
      if (!name.endsWith(suffix)) continue;
      const token = process.env[name.slice(0, -3) + "TOKEN"];
      if (token) return { url, token };
    }
  }
  return {};
}

// All values of a Redis hash (the client may return it as an object or as [key, value, ...]).
async function hashValues(key: string): Promise<string[]> {
  const raw = (await redis().hgetall(key)) as unknown;
  if (!raw) return [];
  if (Array.isArray(raw)) return raw.filter((_, i) => i % 2 === 1).map(String);
  return Object.values(raw as Record<string, unknown>).map((v) => (typeof v === "string" ? v : JSON.stringify(v)));
}

// ---------- Profiles ----------

export async function listProfiles(): Promise<Profile[]> {
  return (await hashValues("profiles"))
    .map((json) => JSON.parse(json) as Profile)
    .sort((a, b) => a.created - b.created);
}

export async function createProfile(name: string): Promise<Profile> {
  const id = crypto.randomUUID().slice(0, 8);
  const profile: Profile = { id, name: name.trim().slice(0, 40), created: Date.now() };
  await redis().hset("profiles", { [id]: JSON.stringify(profile) });
  return profile;
}

export async function profileExists(id: string): Promise<boolean> {
  return (await redis().hexists("profiles", id)) === 1;
}

// ---------- Languages ----------

export async function startedLanguages(profile: string): Promise<StartedLanguage[]> {
  return (await hashValues(`p:${profile}:langs`))
    .map((json) => JSON.parse(json) as StartedLanguage)
    .sort((a, b) => b.lastPractised - a.lastPractised);
}

export async function addLanguage(profile: string, language: Language): Promise<void> {
  const key = `p:${profile}:notes:${language.code}`;
  await redis().set(key, languageNotesTemplate(language), { nx: true });
  await touchLanguage(profile, language);
}

async function touchLanguage(profile: string, language: Language): Promise<void> {
  const entry: StartedLanguage = { ...language, lastPractised: Date.now() };
  await redis().hset(`p:${profile}:langs`, { [language.code]: JSON.stringify(entry) });
}

// ---------- Notes ----------

export async function readMasterNotes(profile: string): Promise<string> {
  return (await redis().get<string>(`p:${profile}:notes:master`)) ?? MASTER_TEMPLATE;
}

export async function readLanguageNotes(profile: string, language: Language): Promise<string> {
  return (await redis().get<string>(`p:${profile}:notes:${language.code}`)) ?? languageNotesTemplate(language);
}

export async function writeMasterNotes(profile: string, content: string): Promise<void> {
  await redis().set(`p:${profile}:notes:master`, content);
}

export async function writeLanguageNotes(profile: string, language: Language, content: string): Promise<void> {
  // The first line always names the language.
  const heading = `# ${language.name}`;
  const text = content.trimStart().startsWith(heading) ? content : `${heading}\n\n${content}`;
  await redis().set(`p:${profile}:notes:${language.code}`, text);
  await touchLanguage(profile, language);
}

// ---------- Conversations ----------

export async function loadChat(profile: string, code: string): Promise<StoredMessage[]> {
  const json = await redis().get<string>(`p:${profile}:chat:${code}`);
  if (!json) return [];
  try {
    return JSON.parse(json) as StoredMessage[];
  } catch {
    return [];
  }
}

export async function saveChat(profile: string, code: string, messages: StoredMessage[]): Promise<void> {
  const kept = messages.slice(-MAX_SAVED_MESSAGES);
  await redis().set(`p:${profile}:chat:${code}`, JSON.stringify(kept));
}
