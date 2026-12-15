// P5-PICa (D300-D306): the in-app picture gateway, a Supabase Edge Function. NOT DEPLOYED: deploying it, its private
// bucket `gen-results` and its secrets is the P5-PICb owner card (rule 8, design §5). This file only wires the outside
// world into the tested core (finance/app-gateway.mjs, imported unchanged): the journal on Neon as fin_app_gateway, the
// private storage bucket, the login check and the route table. MOCK ROUTES ONLY: a paid provider is never built here
// (the paid adapter and its route approval are P5-PICb); without PICTURES_MOCK=1 every provider fails closed.
//
// Secrets (set at P5-PICb, never in the repo): FIN_APP_GATEWAY_URL, OWNER_USER_ID, PICTURES_ENABLED, APP_INSTALL_KEY
// (the real app's install-key public half, SPKI base64), APP_APPROVALS (JSON: route id -> owner approval id).
// SUPABASE_URL, SUPABASE_ANON_KEY and SUPABASE_SERVICE_ROLE_KEY are provided by the platform.
import pg from "npm:pg@8.13.1";
import { handle } from "../../../finance/app-gateway.mjs";
import { checkRoutes, productMock } from "../../../finance/product.mjs";
import routesJson from "../../../finance/routes.json" with { type: "json" };

const env = (k: string) => Deno.env.get(k) ?? "";
const BASE = env("SUPABASE_URL");
const SERVICE = env("SUPABASE_SERVICE_ROLE_KEY");
const BUCKET = "gen-results";
const SHA = /^[0-9a-f]{64}$/;
const routes = checkRoutes(routesJson);
const svc = { Authorization: "Bearer " + SERVICE, apikey: SERVICE };

const bucket = {
  async get(sha: string): Promise<Uint8Array | null> {
    if (!SHA.test(sha)) return null;
    const r = await fetch(`${BASE}/storage/v1/object/authenticated/${BUCKET}/${sha}`, { headers: svc });
    if (!r.ok) { await r.body?.cancel(); return null; }
    return new Uint8Array(await r.arrayBuffer());
  },
  async put(sha: string, bytes: Uint8Array) {
    if (!SHA.test(sha)) throw new Error("bad name");
    const r = await fetch(`${BASE}/storage/v1/object/${BUCKET}/${sha}`, { method: "POST", body: bytes as unknown as BodyInit,
      headers: { ...svc, "content-type": "application/octet-stream", "x-upsert": "false" } });
    await r.body?.cancel();
    if (!r.ok && r.status !== 409) throw new Error("storage write failed: " + r.status);   // 409: the same bytes are already there
  },
  async remove(sha: string) {
    if (!SHA.test(sha)) return;
    const r = await fetch(`${BASE}/storage/v1/object/${BUCKET}`, { method: "DELETE", body: JSON.stringify({ prefixes: [sha] }),
      headers: { ...svc, "content-type": "application/json" } });
    await r.body?.cancel();
  },
  async signedUrl(sha: string, seconds: number): Promise<string> {
    const r = await fetch(`${BASE}/storage/v1/object/sign/${BUCKET}/${sha}`, { method: "POST", body: JSON.stringify({ expiresIn: seconds }),
      headers: { ...svc, "content-type": "application/json" } });
    if (!r.ok) { await r.body?.cancel(); throw new Error("sign failed: " + r.status); }
    return BASE + "/storage/v1" + (await r.json()).signedURL;
  },
  async expired(days: number): Promise<string[]> {
    const r = await fetch(`${BASE}/storage/v1/object/list/${BUCKET}`, { method: "POST",
      body: JSON.stringify({ prefix: "", limit: 1000, sortBy: { column: "created_at", order: "asc" } }), headers: { ...svc, "content-type": "application/json" } });
    if (!r.ok) { await r.body?.cancel(); return []; }
    const cut = Date.now() - days * 86_400_000;
    return (await r.json()).filter((o: { name: string; created_at: string }) => SHA.test(o.name) && Date.parse(o.created_at) < cut).map((o: { name: string }) => o.name);
  },
};

async function userOf(token: string): Promise<string | null> {
  const r = await fetch(`${BASE}/auth/v1/user`, { headers: { Authorization: "Bearer " + token, apikey: env("SUPABASE_ANON_KEY") } });
  if (!r.ok) { await r.body?.cancel(); return null; }
  return (await r.json())?.id ?? null;
}

function providerFor(route: { provider_account: string; model: string; paid: boolean }) {
  // Mock only (P5-PICa). A paid route never reaches here: runBatch defers it (paidLab false) before any provider is built.
  if (route.paid || env("PICTURES_MOCK") !== "1") throw new Error("no provider is switched on for this route");
  // deno-lint-ignore no-explicit-any
  const store: any = { get: () => null, set: (s: string, b: Uint8Array) => bucket.put(s, b) };
  return productMock(route.model, [], store, route.provider_account);
}

Deno.serve(async (req: Request) => {
  const db = new pg.Client({ connectionString: env("FIN_APP_GATEWAY_URL"), ssl: { rejectUnauthorized: true } });
  try {
    await db.connect();
    let approvals = {};
    try { approvals = JSON.parse(env("APP_APPROVALS") || "{}"); } catch { approvals = {}; }
    return await handle(req, {
      db, routes, approvals, providerFor, bucket, userOf, worker: "app-gateway", timeoutMs: 110_000,
      fx: { rate: env("FX_EUR_RATE") || "1.1600", date: env("FX_EUR_DATE") || new Date().toISOString().slice(0, 10) },
      env: { OWNER_USER_ID: env("OWNER_USER_ID"), PICTURES_ENABLED: env("PICTURES_ENABLED"), APP_INSTALL_KEY: env("APP_INSTALL_KEY") },
      now: () => Date.now(),
      // Safe lines only (the core never passes a prompt, key, token or link here).
      log: (line: string) => console.log("pictures-gateway:", line),
    });
  } catch {
    return new Response(JSON.stringify({ error: "gateway error" }), { status: 500, headers: { "content-type": "application/json" } });
  } finally {
    await db.end().catch(() => {});
  }
});
