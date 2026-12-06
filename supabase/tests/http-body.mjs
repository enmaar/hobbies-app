// The whole body of an HTTP request as UTF-8 text. The chunks are joined as bytes first: decoding each chunk on its own
// (`s += chunk`) turns a character whose bytes arrive in two chunks (like "·" in a hero log line) into "��".
// B22 finding: that was the cause of the isolated test server's intermittent hero read-back mismatch (the B04b/B19
// release-blocker check in the emulator runs). http-body.test.mjs proves it with a character split across two writes.
export const readBody = (req) =>
  new Promise((resolve, reject) => {
    const parts = [];
    req.on("data", (d) => parts.push(typeof d === "string" ? Buffer.from(d, "utf8") : d));
    req.on("end", () => resolve(Buffer.concat(parts).toString("utf8")));
    req.on("error", reject);
  });
