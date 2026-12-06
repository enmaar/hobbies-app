// B22: the isolated test server reads request bodies without breaking characters split across network chunks.
import http from "node:http";
import assert from "node:assert/strict";
import { readBody } from "./http-body.mjs";

const text = "Defeated B21 Correction · +230 gold · 🐉 · ü";
const srv = http.createServer(async (req, res) => res.end(await readBody(req))).listen(0);
await new Promise((r) => srv.on("listening", r));
const bytes = Buffer.from(text, "utf8");
// Split inside every multi-byte character, one write per piece, with a pause so they arrive as separate chunks.
const cuts = [];
for (let i = 1; i < bytes.length; i++) if ((bytes[i] & 0xc0) === 0x80) cuts.push(i);
const pieces = [];
let from = 0;
for (const c of cuts) { pieces.push(bytes.subarray(from, c)); from = c; }
pieces.push(bytes.subarray(from));
const got = await new Promise((resolve, reject) => {
  const req = http.request({ port: srv.address().port, method: "POST" }, (r) => {
    const p = []; r.on("data", (d) => p.push(d)); r.on("end", () => resolve(Buffer.concat(p).toString("utf8")));
  });
  req.on("error", reject);
  (async () => { for (const p of pieces) { req.write(p); await new Promise((r) => setTimeout(r, 20)); } req.end(); })();
});
srv.close();
assert.equal(got, text);
console.log(`PASS: a body split into ${pieces.length} chunks inside its characters reads back exactly`);
