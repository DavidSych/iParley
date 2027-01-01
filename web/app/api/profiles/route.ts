import { requireLogin } from "@/lib/server/auth";
import { createProfile, listProfiles } from "@/lib/server/store";

// GET: all profiles. POST { name }: create one.
export async function GET() {
  const denied = await requireLogin();
  if (denied) return denied;
  try {
    return Response.json({ profiles: await listProfiles() });
  } catch (e) {
    return Response.json({ error: (e as Error).message }, { status: 500 });
  }
}

export async function POST(request: Request) {
  const denied = await requireLogin();
  if (denied) return denied;
  try {
    const { name } = (await request.json()) as { name?: string };
    if (!name?.trim()) return Response.json({ error: "Enter a name" }, { status: 400 });
    return Response.json({ profile: await createProfile(name) });
  } catch (e) {
    return Response.json({ error: (e as Error).message }, { status: 500 });
  }
}
