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

import { lazyDb, makeBucket, makeUserOf } from "./storage.ts";

const env = (k: string) => Deno.env.get(k) ?? "";
const BASE = env("SUPABASE_URL");
const routes = checkRoutes(routesJson);
const bucket = makeBucket(BASE, env("SUPABASE_SERVICE_ROLE_KEY"));
const userOf = makeUserOf(BASE, env("SUPABASE_ANON_KEY"));

function providerFor(route: { provider_account: string; model: string; paid: boolean }) {
  // Mock only (P5-PICa). A paid route never reaches here: runBatch defers it (paidLab false) before any provider is built.
  if (route.paid || env("PICTURES_MOCK") !== "1") throw new Error("no provider is switched on for this route");
  // deno-lint-ignore no-explicit-any
  const store: any = { get: () => null, set: (s: string, b: Uint8Array) => bucket.put(s, b) };
  return productMock(route.model, [], store, route.provider_account);
}

Deno.serve(async (req: Request) => {
  const db = lazyDb(async () => {
    const c = new pg.Client({ connectionString: env("FIN_APP_GATEWAY_URL"), ssl: { rejectUnauthorized: true } });
    await c.connect();
    return c;
  });
  try {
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
    await db.end();
  }
});
