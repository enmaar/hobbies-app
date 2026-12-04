// "Sign in on a computer with your phone", without any email.
//
//   create  (from the signed-in phone, with its login token): makes a one-time code, valid 5 minutes.
//   redeem  (from the website, with that code): returns a fresh login for the same account.
//
// Deploy with JWT verification OFF: "redeem" comes from someone not signed in yet, and "create"
// checks the phone's login token itself.

const URL_ = Deno.env.get("SUPABASE_URL")!;
const SERVICE = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"; // no 0/O, 1/I/L
const TTL_MS = 5 * 60_000;

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, content-type, apikey, x-client-info",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const reply = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { ...CORS, "Content-Type": "application/json" } });

async function api(path: string, init: RequestInit = {}) {
  const r = await fetch(`${URL_}${path}`, {
    ...init,
    headers: { apikey: SERVICE, Authorization: `Bearer ${SERVICE}`, "Content-Type": "application/json", ...(init.headers ?? {}) },
  });
  const text = await r.text();
  let body: any = null;
  try { body = text ? JSON.parse(text) : null; } catch { body = text; }
  return { ok: r.ok, status: r.status, body };
}

async function sha256(s: string) {
  const buf = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s));
  return [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, "0")).join("");
}
const normalize = (code: string) => String(code ?? "").toUpperCase().replace(/[^A-Z0-9]/g, "");

function newCode() {
  const bytes = crypto.getRandomValues(new Uint8Array(8));
  return [...bytes].map((b) => ALPHABET[b % ALPHABET.length]).join("");
}

async function create(req: Request) {
  const token = (req.headers.get("authorization") ?? "").replace(/^Bearer\s+/i, "");
  if (!token) return reply({ error: "Not signed in" }, 401);
  // Who is this? Ask Supabase Auth with the phone's own login token.
  const who = await fetch(`${URL_}/auth/v1/user`, { headers: { apikey: SERVICE, Authorization: `Bearer ${token}` } });
  if (!who.ok) return reply({ error: "Your sign-in on the phone has expired. Open the app and try again." }, 401);
  const user = await who.json();
  await api(`/rest/v1/pair_codes?user_id=eq.${user.id}`, { method: "DELETE" });
  await api(`/rest/v1/pair_codes?expires_at=lt.${new Date().toISOString()}`, { method: "DELETE" });
  const code = newCode();
  const expires = new Date(Date.now() + TTL_MS).toISOString();
  const r = await api("/rest/v1/pair_codes", {
    method: "POST",
    headers: { Prefer: "return=minimal" },
    body: JSON.stringify({ code_hash: await sha256(code), user_id: user.id, expires_at: expires }),
  });
  if (!r.ok) return reply({ error: "Couldn't make a code right now" }, 500);
  return reply({ code: `${code.slice(0, 4)}-${code.slice(4)}`, expiresAt: expires });
}

async function redeem(code: string) {
  const c = normalize(code);
  if (c.length !== 8) return reply({ error: "The code has 8 letters and numbers, like K7PQ-4XR9." }, 400);
  const hash = await sha256(c);
  // Take the code (one use only).
  const taken = await api(`/rest/v1/pair_codes?code_hash=eq.${hash}&select=user_id,expires_at`, {
    method: "DELETE",
    headers: { Prefer: "return=representation" },
  });
  const row = Array.isArray(taken.body) ? taken.body[0] : null;
  if (!row) return reply({ error: "That code isn't right, or it was already used. Make a new one on your phone." }, 400);
  if (new Date(row.expires_at).getTime() < Date.now()) return reply({ error: "That code has expired. Make a new one on your phone." }, 400);

  const u = await api(`/auth/v1/admin/users/${row.user_id}`);
  const email = u.body?.email;
  if (!email) return reply({ error: "Couldn't find your account" }, 500);

  // A sign-in link made on the server, used straight away: no email is sent.
  const link = await api("/auth/v1/admin/generate_link", { method: "POST", body: JSON.stringify({ type: "magiclink", email }) });
  const hashed = link.body?.hashed_token ?? link.body?.properties?.hashed_token;
  if (!hashed) return reply({ error: "Couldn't sign you in right now" }, 500);
  for (const type of ["magiclink", "email"]) {
    const v = await fetch(`${URL_}/auth/v1/verify`, {
      method: "POST",
      headers: { apikey: SERVICE, "Content-Type": "application/json" },
      body: JSON.stringify({ type, token_hash: hashed }),
    });
    if (v.ok) {
      const s = await v.json();
      if (s.access_token) return reply({ access_token: s.access_token, refresh_token: s.refresh_token, expires_in: s.expires_in });
    }
  }
  return reply({ error: "Couldn't sign you in right now" }, 500);
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response(null, { headers: CORS });
  if (req.method !== "POST") return reply({ error: "Use POST" }, 405);
  let body: any = {};
  try { body = await req.json(); } catch { /* empty */ }
  try {
    if (body.action === "create") return await create(req);
    if (body.action === "redeem") return await redeem(body.code);
    return reply({ error: "Unknown action" }, 400);
  } catch (_e) {
    // B05a: no internal error text (addresses, database messages) goes back to an unauthenticated caller.
    return reply({ error: "Something went wrong. Try again." }, 500);
  }
});
