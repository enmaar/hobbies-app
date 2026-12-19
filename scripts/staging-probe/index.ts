// P7-04b staging rehearsal (D280): a throwaway Edge Function deployed ONLY to the temporary staging project, never to
// the live one, and deleted with it. It replays the connector's request shape (service role + p_user, source "claude")
// for the signed-in caller only, so the staging service key never leaves the server. Synthetic data only.
const URL_ = Deno.env.get("SUPABASE_URL")!;
const KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const LIVE = "mxaiidyvdlwdnwngvfqo";
async function rpc(fn: string, args: unknown) {
  const r = await fetch(`${URL_}/rest/v1/rpc/${fn}`, { method: "POST", headers: { apikey: KEY, Authorization: `Bearer ${KEY}`, "Content-Type": "application/json" }, body: JSON.stringify(args) });
  return { status: r.status, json: await r.json().catch(() => null) };
}
Deno.serve(async (req) => {
  if (URL_.includes(LIVE)) return new Response("refused: live project", { status: 403 });
  // JWT verification is on: the caller is a signed-in staging user; act for that user only.
  const token = (req.headers.get("authorization") ?? "").replace(/^Bearer /, "");
  const sub = JSON.parse(atob(token.split(".")[1].replace(/-/g, "+").replace(/_/g, "/"))).sub as string;
  const head0 = await rpc("hobbies_head", { p_user: sub });
  const item = { id: "9500", title: "Staging connector title", type: "MANGA", moment: "QUICK", status: "UP_NEXT", queueOrder: 0, chapter: 1 };
  const write = await rpc("hobbies_write", { p_writes: [{ kind: "item", id: "9500", mode: "replace", base_rev: null, data: item }], p_atomic: true, p_epoch: head0.json?.epoch ?? null, p_device: "claude", p_source: "claude", p_user: sub });
  const head = await rpc("hobbies_head", { p_user: sub });
  const none = await rpc("hobbies_head", {});
  return new Response(JSON.stringify({ write: write.json, head: head.json, noUser: none.status >= 400 ? "refused" : "allowed" }), { headers: { "Content-Type": "application/json" } });
});
