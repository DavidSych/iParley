// The shared password. Whoever enters it gets a cookie that lets them in (for a year).
// The cookie holds a signature of the password, so changing APP_PASSWORD on Vercel logs
// everyone out.
import "server-only";
import { createHmac, timingSafeEqual } from "node:crypto";
import { cookies } from "next/headers";

export const COOKIE = "parley_auth";

function password(): string {
  const value = process.env.APP_PASSWORD;
  if (!value) throw new Error("APP_PASSWORD isn't set on the server.");
  return value;
}

function token(): string {
  return createHmac("sha256", password()).update("parley-login-v1").digest("hex");
}

export function passwordMatches(attempt: string): boolean {
  const a = Buffer.from(attempt);
  const b = Buffer.from(password());
  return a.length === b.length && timingSafeEqual(a, b);
}

export function loginCookieValue(): string {
  return token();
}

export async function isLoggedIn(): Promise<boolean> {
  const value = (await cookies()).get(COOKIE)?.value;
  if (!value) return false;
  const expected = token();
  return value.length === expected.length && timingSafeEqual(Buffer.from(value), Buffer.from(expected));
}

// For API routes: a 401 answer when not logged in, otherwise null.
export async function requireLogin(): Promise<Response | null> {
  try {
    if (await isLoggedIn()) return null;
  } catch (e) {
    return Response.json({ error: (e as Error).message }, { status: 500 });
  }
  return Response.json({ error: "Not logged in" }, { status: 401 });
}
