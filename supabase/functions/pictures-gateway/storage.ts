// P5-PICa: the private bucket `gen-results` and the login check over Supabase's REST endpoints, kept apart from index.ts
// so storage.test.ts can run them against a local stand-in. Review A-1: only a CONFIRMED "not found" means a copy is
// gone; every other storage problem (5xx, 429, a bad answer) throws, so the gateway answers 500 and the phone waits
// ("unreachable") instead of declaring a paid picture lost.
const SHA = /^[0-9a-f]{64}$/;

type Fetch = typeof fetch;

/**
 * True only for Supabase Storage's "object not found" answers: status 404 or 400 WITH the object-not-found body
 * (statusCode "404" + error "not_found", or message "Object not found"). Round 2 A-N1: a route 404 ("Route ... not
 * found", "no Route matched") or "Bucket not found" is a gateway problem, never a gone picture.
 */
async function notFound(r: Response): Promise<boolean> {
  if (r.status !== 404 && r.status !== 400) { await r.body?.cancel(); return false; }
  const t = await r.text().catch(() => "");
  try {
    const j = JSON.parse(t);
    const err = String(j?.error ?? ""), msg = String(j?.message ?? "");
    if (/bucket/i.test(msg) || /bucket/i.test(err)) return false;
    return (String(j?.statusCode) === "404" && /^not_found$/i.test(err)) || /^object not found$/i.test(msg.trim());
  } catch { return false; }
}

export function makeBucket(base: string, service: string, bucketName = "gen-results", f: Fetch = fetch) {
  const svc = { Authorization: "Bearer " + service, apikey: service };
  const object = (sha: string) => `${base}/storage/v1/object/authenticated/${bucketName}/${sha}`;
  return {
    async get(sha: string): Promise<Uint8Array | null> {
      if (!SHA.test(sha)) return null;
      const r = await f(object(sha), { headers: svc });
      if (r.ok) return new Uint8Array(await r.arrayBuffer());
      if (await notFound(r)) return null;
      throw new Error("storage read failed: " + r.status);
    },
    /** Cheap existence check for `status` (no picture download). */
    async exists(sha: string): Promise<boolean> {
      if (!SHA.test(sha)) return false;
      const r = await f(`${base}/storage/v1/object/info/authenticated/${bucketName}/${sha}`, { headers: svc });
      if (r.ok) { await r.body?.cancel(); return true; }
      if (await notFound(r)) return false;
      throw new Error("storage check failed: " + r.status);
    },
    async put(sha: string, bytes: Uint8Array) {
      if (!SHA.test(sha)) throw new Error("bad name");
      const r = await f(`${base}/storage/v1/object/${bucketName}/${sha}`, { method: "POST", body: bytes as unknown as BodyInit,
        headers: { ...svc, "content-type": "application/octet-stream", "x-upsert": "false" } });
      await r.body?.cancel();
      if (!r.ok && r.status !== 409) throw new Error("storage write failed: " + r.status);   // 409: the same bytes are already there
    },
    async remove(sha: string) {
      if (!SHA.test(sha)) return;
      const r = await f(`${base}/storage/v1/object/${bucketName}`, { method: "DELETE", body: JSON.stringify({ prefixes: [sha] }),
        headers: { ...svc, "content-type": "application/json" } });
      await r.body?.cancel();
      if (!r.ok) throw new Error("storage remove failed: " + r.status);
    },
    async signedUrl(sha: string, seconds: number): Promise<string> {
      const r = await f(`${base}/storage/v1/object/sign/${bucketName}/${sha}`, { method: "POST", body: JSON.stringify({ expiresIn: seconds }),
        headers: { ...svc, "content-type": "application/json" } });
      if (!r.ok) { await r.body?.cancel(); throw new Error("sign failed: " + r.status); }
      return base + "/storage/v1" + (await r.json()).signedURL;
    },
    async expired(days: number): Promise<string[]> {
      const r = await f(`${base}/storage/v1/object/list/${bucketName}`, { method: "POST",
        body: JSON.stringify({ prefix: "", limit: 1000, sortBy: { column: "created_at", order: "asc" } }), headers: { ...svc, "content-type": "application/json" } });
      if (!r.ok) { await r.body?.cancel(); return []; }
      const cut = Date.now() - days * 86_400_000;
      return (await r.json()).filter((o: { name: string; created_at: string }) => SHA.test(o.name) && Date.parse(o.created_at) < cut).map((o: { name: string }) => o.name);
    },
  };
}

/** The Supabase user id behind a login token, or null when the token is refused. Other auth problems throw. */
export function makeUserOf(base: string, anon: string, f: Fetch = fetch) {
  return async (token: string): Promise<string | null> => {
    const r = await f(`${base}/auth/v1/user`, { headers: { Authorization: "Bearer " + token, apikey: anon } });
    if (r.ok) return (await r.json())?.id ?? null;
    await r.body?.cancel();
    if (r.status === 401 || r.status === 403) return null;
    throw new Error("login check failed: " + r.status);
  };
}

/** Review A-3: the journal connection opens only when the core first needs it (after the off switch, login and key). */
export function lazyDb(connect: () => Promise<{ query: (...a: unknown[]) => Promise<unknown>; end: () => Promise<void> }>) {
  let c: Awaited<ReturnType<typeof connect>> | null = null;
  let opening: Promise<void> | null = null;
  return {
    connections: () => (c ? 1 : 0),
    async query(...a: unknown[]) {
      if (!c) { opening ??= connect().then((x) => { c = x; }); await opening; }
      return c!.query(...a);
    },
    async end() { if (c) await c.end().catch(() => {}); },
  };
}
