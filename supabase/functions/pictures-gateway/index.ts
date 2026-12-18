// P5-PICa (D300-D306): the in-app picture gateway, a Supabase Edge Function. NOT DEPLOYED: deploying it, its private
// bucket `gen-results` and its secrets is the P5-PICb owner card (rule 8, design §5). This file only wires the outside
// world into the tested core (finance/app-gateway.mjs, imported unchanged): the journal on Neon as fin_app_gateway, the
// private storage bucket, the login check and the route table.
// P5-PICb1: a paid route is built only when PICTURES_PAID=1 and OPENAI_API_KEY is set (the route-driven adapter,
// finance/openai-images.mjs; the Gateway class checks the same switch again). The exchange rate is ECB's daily USD rate
// (finance/fx.mjs), cached per instance and day; without a fresh one, jobs wait. There is no default rate any more.
// Mock routes only with PICTURES_MOCK=1 (never set in the live project).
//
// Secrets (set by the owner at the D528 deploy, never in the repo): OPENAI_API_KEY, FIN_APP_GATEWAY_URL, OWNER_USER_ID,
// PICTURES_ENABLED (0 until the release), PICTURES_PAID (0 until the release), APP_INSTALL_KEY (the real app's
// install-key public half, SPKI base64; exists only at release), APP_APPROVALS (JSON: route id -> owner approval id).
// SUPABASE_URL, SUPABASE_ANON_KEY and SUPABASE_SERVICE_ROLE_KEY are provided by the platform.
import pg from "npm:pg@8.13.1";
import { handle } from "../../../finance/app-gateway.mjs";
import { checkRoutes, productMock, textMock } from "../../../finance/product.mjs";
import { openaiText } from "../../../finance/openai-text.mjs";
import { openaiImages, paidAppAllowed } from "../../../finance/openai-images.mjs";
import { cachedEcbRate } from "../../../finance/fx.mjs";
import routesJson from "../../../finance/routes.json" with { type: "json" };

import { lazyDb, makeBucket, makeUserOf } from "./storage.ts";

const env = (k: string) => Deno.env.get(k) ?? "";
const BASE = env("SUPABASE_URL");
const routes = checkRoutes(routesJson);
const bucket = makeBucket(BASE, env("SUPABASE_SERVICE_ROLE_KEY"));
const userOf = makeUserOf(BASE, env("SUPABASE_ANON_KEY"));
const fxNow = cachedEcbRate();
// The paid switch's own view of the environment (read per request, so changing a secret needs no redeploy logic).
const switchEnv = () => ({ PICTURES_PAID: env("PICTURES_PAID"), OPENAI_API_KEY: env("OPENAI_API_KEY") });

// P5-PICb2: a recipe route (text) gets the job (its brief) and what the recipe needs beside it (cardcheck: the draft).
// deno-lint-ignore no-explicit-any
function providerFor(route: any, job?: any, extra?: any) {
  // deno-lint-ignore no-explicit-any
  const store: any = { get: () => null, set: (s: string, b: Uint8Array) => bucket.put(s, b) };
  if (route.paid) {
    // Only reached when runBatch was told paidApp (the same switch) and the owner approved the route (APP_APPROVALS).
    if (!paidAppAllowed(switchEnv())) throw new Error("no provider is switched on for this route");
    if (route.recipe) return openaiText(route, job, extra ?? {}, store, { apiKey: env("OPENAI_API_KEY") });
    return openaiImages(route, store, { apiKey: env("OPENAI_API_KEY") });
  }
  if (env("PICTURES_MOCK") !== "1") throw new Error("no provider is switched on for this route");
  if (route.recipe) return textMock(route, [], store).forJob(job, extra ?? {});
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
      fxNow, paidApp: paidAppAllowed(switchEnv()), gatewayEnv: switchEnv(),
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
