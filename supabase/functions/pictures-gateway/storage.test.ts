// P5-PICa review A-1/A-3/A-8: the function's real storage, login and journal-connection code against a stand-in fetch.
// Run: deno test --config supabase/functions/pictures-gateway/deno.json supabase/functions/pictures-gateway/storage.test.ts
import { lazyDb, makeBucket, makeUserOf } from "./storage.ts";

const SHA = "a".repeat(64);
function eq(a: unknown, b: unknown, what: string) { if (a !== b) throw new Error(`${what}: got ${a}, expected ${b}`); }
async function throws(p: Promise<unknown>, what: string) { try { await p; } catch { return; } throw new Error(what + ": did not throw"); }
const answer = (status: number, body: string) => (() => Promise.resolve(new Response(body, { status }))) as unknown as typeof fetch;

Deno.test("get: bytes on 200; null only on a confirmed not-found (404, 400 statusCode 404, 400 not_found)", async () => {
  eq((await makeBucket("https://x", "k", "b", answer(200, "abc")).get(SHA))?.length, 3, "200");
  eq(await makeBucket("https://x", "k", "b", answer(404, '{"statusCode":"404","error":"not_found","message":"Object not found"}')).get(SHA), null, "404");
  eq(await makeBucket("https://x", "k", "b", answer(400, '{"statusCode":"404","error":"not_found","message":"Object not found"}')).get(SHA), null, "400/404");
  eq(await makeBucket("https://x", "k", "b", answer(400, '{"message":"Object not found"}')).get(SHA), null, "400 message");
});

Deno.test("get/exists: any other storage problem throws (never 'gone'): 503, 429, 500, 400 other, 400 junk", async () => {
  for (const [s, b] of [[503, ""], [429, ""], [500, "{}"], [400, '{"error":"invalid_jwt"}'], [400, "junk"], [404, ""],
    [404, '{"statusCode":404,"error":"Not Found","message":"Route GET:/storage/v1/object/info/x not found"}'], [404, '{"message":"no Route matched with those values"}'],
    [400, '{"statusCode":"404","error":"Bucket not found","message":"Bucket not found"}']] as const) {
    await throws(makeBucket("https://x", "k", "b", answer(s, b)).get(SHA), `get ${s} ${b}`);
    await throws(makeBucket("https://x", "k", "b", answer(s, b)).exists(SHA), `exists ${s} ${b}`);
  }
  eq(await makeBucket("https://x", "k", "b", answer(200, "{}")).exists(SHA), true, "exists 200");
  eq(await makeBucket("https://x", "k", "b", answer(404, '{"statusCode":"404","error":"not_found","message":"Object not found"}')).exists(SHA), false, "exists 404");
});

Deno.test("remove: a failed delete throws (the ack then fails and the phone asks again)", async () => {
  await throws(makeBucket("https://x", "k", "b", answer(503, "")).remove(SHA), "remove 503");
  await makeBucket("https://x", "k", "b", answer(200, "[]")).remove(SHA);
});

Deno.test("login: 401/403 = no user; other auth problems throw; 200 gives the id", async () => {
  eq(await makeUserOf("https://x", "anon", answer(401, ""))("t"), null, "401");
  eq(await makeUserOf("https://x", "anon", answer(403, ""))("t"), null, "403");
  eq(await makeUserOf("https://x", "anon", answer(200, '{"id":"u1"}'))("t"), "u1", "200");
  await throws(makeUserOf("https://x", "anon", answer(502, ""))("t"), "502");
});

Deno.test("journal connection opens only on the first query, once", async () => {
  let opened = 0;
  const db = lazyDb(() => { opened++; return Promise.resolve({ query: () => Promise.resolve({ rows: [] }), end: () => Promise.resolve() }); });
  eq(opened, 0, "nothing before a query");
  await db.end();
  eq(opened, 0, "end without a query opens nothing");
  await Promise.all([db.query("select 1"), db.query("select 2")]);
  eq(opened, 1, "one connection");
});
