import { COOKIE, isLoggedIn, loginCookieValue, passwordMatches } from "@/lib/server/auth";

// GET: am I logged in? POST { password }: log in.
export async function GET() {
  try {
    return Response.json({ loggedIn: await isLoggedIn() });
  } catch (e) {
    return Response.json({ loggedIn: false, error: (e as Error).message }, { status: 500 });
  }
}

export async function POST(request: Request) {
  try {
    const { password } = (await request.json()) as { password?: string };
    if (!password || !passwordMatches(password)) {
      // A short pause makes guessing the password slow.
      await new Promise((r) => setTimeout(r, 800));
      return Response.json({ error: "Wrong password" }, { status: 401 });
    }
    const response = Response.json({ ok: true });
    response.headers.append(
      "Set-Cookie",
      `${COOKIE}=${loginCookieValue()}; Path=/; HttpOnly; Secure; SameSite=Lax; Max-Age=${60 * 60 * 24 * 365}`
    );
    return response;
  } catch (e) {
    return Response.json({ error: (e as Error).message }, { status: 500 });
  }
}
