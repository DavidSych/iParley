import { requireLogin } from "@/lib/server/auth";
import { loadChat, profileExists, saveChat, type StoredMessage } from "@/lib/server/store";

// GET ?profile=&language=: the saved conversation. PUT { profile, language, messages }: save it.
export async function GET(request: Request) {
  const denied = await requireLogin();
  if (denied) return denied;
  const params = new URL(request.url).searchParams;
  const profile = params.get("profile") ?? "";
  const language = params.get("language") ?? "";
  try {
    if (!(await profileExists(profile))) return Response.json({ error: "No such profile" }, { status: 404 });
    return Response.json({ messages: await loadChat(profile, language) });
  } catch (e) {
    return Response.json({ error: (e as Error).message }, { status: 500 });
  }
}

export async function PUT(request: Request) {
  const denied = await requireLogin();
  if (denied) return denied;
  try {
    const { profile, language, messages } = (await request.json()) as {
      profile: string;
      language: string;
      messages: StoredMessage[];
    };
    if (!(await profileExists(profile))) return Response.json({ error: "No such profile" }, { status: 404 });
    await saveChat(profile, language, messages);
    return Response.json({ ok: true });
  } catch (e) {
    return Response.json({ error: (e as Error).message }, { status: 500 });
  }
}
