// ChatGPT closeout F03 (P5-PICb1): a strict, complete PNG check for pictures the gateway delivers. Header bytes alone
// prove nothing (a header-only, truncated or damaged file starts the same), so the whole file is read: signature,
// every chunk's length and CRC, IHDR first and valid, no unknown critical chunk, consecutive IDATs, IEND last with
// nothing after it, the image data inflated (bounded) to exactly the size its header promises, and every row's filter
// type valid. For an RGBA picture the alpha of every pixel is rebuilt, so transparency is MEASURED, not assumed from
// the colour type. Bounded: at most 4096 x 4096 pixels, at most 16 bytes per pixel row data.
import { Buffer } from "node:buffer";
import { inflateSync } from "node:zlib";

const SIG = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
const KNOWN_CRITICAL = new Set(["IHDR", "PLTE", "IDAT", "IEND"]);
const CHANNELS = { 0: 1, 2: 3, 4: 2, 6: 4 };   // grey, RGB, grey + alpha, RGBA (8-bit only; palette pictures refused)
export const MAX_SIDE = 4096;
// A pixel counts as solid (part of a figure) from alpha 250 up: OpenAI's real cut-outs top out at 254, never 255
// (P5-PICb1 rehearsal, 2026-12-16: two clean chests had 0 pixels at 255 and ~290,000 at 250-254).
export const SOLID_ALPHA = 250;

const CRC = (() => {
  const t = new Uint32Array(256);
  for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; t[n] = c >>> 0; }
  return t;
})();
function crc32(b) { let c = 0xffffffff; for (let k = 0; k < b.length; k++) c = CRC[(c ^ b[k]) & 0xff] ^ (c >>> 8); return (c ^ 0xffffffff) >>> 0; }

/**
 * Decodes [bytes] fully. Returns { width, height, colorType, hasAlpha, cornersClear, opaquePixels (alpha >= SOLID_ALPHA),
 * clearPixels (alpha 0) } or null for anything that is not a complete, valid, 8-bit, non-interlaced PNG. Never throws.
 */
export function decodePng(bytes) {
  try {
    const b = Buffer.from(bytes ?? []);
    if (b.length < 8 + 25 + 12 || !b.subarray(0, 8).equals(SIG)) return null;
    let off = 8, ihdr = null, sawIdatEnd = false, ended = false;
    const idat = [];
    while (off < b.length) {
      if (ended) return null;                                  // bytes after IEND
      if (off + 12 > b.length) return null;                    // truncated chunk header/CRC
      const len = b.readUInt32BE(off);
      if (len > 0x7fffffff || off + 12 + len > b.length) return null;   // truncated chunk
      const type = b.subarray(off + 4, off + 8).toString("latin1");
      if (!/^[A-Za-z]{4}$/.test(type)) return null;
      const data = b.subarray(off + 8, off + 8 + len);
      if (crc32(b.subarray(off + 4, off + 8 + len)) !== b.readUInt32BE(off + 8 + len)) return null;   // damaged
      if (!ihdr && type !== "IHDR") return null;               // IHDR must come first
      if (type === "IHDR") {
        if (ihdr || len !== 13) return null;
        ihdr = { w: data.readUInt32BE(0), h: data.readUInt32BE(4), depth: data[8], ct: data[9], comp: data[10], filter: data[11], interlace: data[12] };
      } else if (type === "IDAT") {
        if (sawIdatEnd) return null;                           // IDATs must be consecutive
        idat.push(data);
      } else {
        if (idat.length) sawIdatEnd = true;
        if (type === "IEND") { if (len !== 0) return null; ended = true; }
        else if (type[0] === type[0].toUpperCase() && !KNOWN_CRITICAL.has(type)) return null;   // unknown critical chunk
        else if (type === "PLTE") return null;                 // palette pictures are not used here
      }
      off += 12 + len;
    }
    if (!ended || !ihdr || !idat.length) return null;
    const { w, h, depth, ct, comp, filter, interlace } = ihdr;
    const ch = CHANNELS[ct];
    if (!ch || depth !== 8 || comp !== 0 || filter !== 0 || interlace !== 0) return null;
    if (!(w >= 1 && h >= 1 && w <= MAX_SIDE && h <= MAX_SIDE)) return null;
    const stride = w * ch, want = h * (stride + 1);
    let raw;
    try { raw = inflateSync(Buffer.concat(idat), { maxOutputLength: want + 1 }); } catch { return null; }
    if (raw.length !== want) return null;                      // exactly the size the header promises
    const hasAlpha = ct === 4 || ct === 6;
    let prev = new Uint8Array(stride), line = new Uint8Array(stride);
    let opaquePixels = 0, clearPixels = 0, borderMax = 0;
    const corner = [];
    for (let y = 0; y < h; y++) {
      const base = y * (stride + 1), f = raw[base];
      if (f > 4) return null;
      for (let x = 0; x < stride; x++) {
        const v = raw[base + 1 + x];
        const a = x >= ch ? line[x - ch] : 0, up = prev[x], c = x >= ch ? prev[x - ch] : 0;
        let add = 0;
        if (f === 1) add = a; else if (f === 2) add = up; else if (f === 3) add = (a + up) >> 1;
        else if (f === 4) { const p = a + up - c, pa = Math.abs(p - a), pb = Math.abs(p - up), pc = Math.abs(p - c); add = pa <= pb && pa <= pc ? a : pb <= pc ? up : c; }
        line[x] = (v + add) & 255;
      }
      if (hasAlpha) {
        for (let x = ch - 1; x < stride; x += ch) { const al = line[x]; if (al >= SOLID_ALPHA) opaquePixels++; else if (al === 0) clearPixels++; }
        if (y === 0 || y === h - 1) {
          corner.push(line[ch - 1], line[stride - 1]);
          for (let x = ch - 1; x < stride; x += ch) borderMax = Math.max(borderMax, line[x]);
        } else borderMax = Math.max(borderMax, line[ch - 1], line[stride - 1]);
      }
      const t = prev; prev = line; line = t;
    }
    return { width: w, height: h, colorType: ct, hasAlpha, opaquePixels, clearPixels, borderMax,
      cornersClear: hasAlpha && corner.length === 4 && corner.every((v) => v === 0) };
  } catch { return null; }
}

/**
 * D318 cut-out check on a decoded picture: an alpha channel, all four corners fully transparent, the whole one-pixel
 * border (almost) clear (alpha below 16: the background is really gone, not just rounded corners), and some solid
 * pixels (alpha >= SOLID_ALPHA: there is a figure). Returns the problem or null.
 */
export function cutoutProblem(info) {
  if (!info) return "not a valid picture";
  if (!info.hasAlpha) return "the picture has no transparency";
  if (!info.cornersClear || info.borderMax >= 16) return "the picture's background is not transparent";
  if (info.opaquePixels === 0) return "the picture is empty";
  return null;
}
