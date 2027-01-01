import type { Language } from "@/lib/languages";
import { requireLogin } from "@/lib/server/auth";
import { addLanguage, profileExists, startedLanguages } from "@/lib/server/store";

// GET ?profile=: the profile's languages. POST { profile, language }: start a language.
export async function GET(request: Request) {
  const denied = await requireLogin();
  if (denied) return denied;
  const profile = new URL(request.url).searchParams.get("profile") ?? "";
  try {
    if (!(await profileExists(profile))) return Response.json({ error: "No such profile" }, { status: 404 });
    return Response.json({ languages: await startedLanguages(profile) });
  } catch (e) {
    return Response.json({ error: (e as Error).message }, { status: 500 });
  }
}

export async function POST(request: Request) {
  const denied = await requireLogin();
  if (denied) return denied;
  try {
    const { profile, language } = (await request.json()) as { profile: string; language: Language };
    if (!(await profileExists(profile))) return Response.json({ error: "No such profile" }, { status: 404 });
    if (!language?.code || !language?.name) return Response.json({ error: "Bad language" }, { status: 400 });
    await addLanguage(profile, language);
    return Response.json({ ok: true });
  } catch (e) {
    return Response.json({ error: (e as Error).message }, { status: 500 });
  }
}
