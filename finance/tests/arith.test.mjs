// P4-09b: golden money arithmetic (D134) and Brussels month windows (F05 calendar part).
import { freshJournal, test, run, eq, rejects, approve, intent, today } from "./harness.mjs";

const j = await freshJournal("fin_arith");
const gw = await j.as("fin_gateway");
const wc = async (dims, fee, fx) => Number((await gw.query("select fin.worst_case($1, $2, $3) w", [JSON.stringify(dims), fee, fx])).rows[0].w);

test("golden: $0.10 at 1.1600 USD/EUR -> 0.10 / 1.16 x 1.05 x 1.21 = 0.10953 -> 0.11 EUR (not 0.13: conversion is applied)", async () => {
  eq(await wc([{ name: "image", price: "0.10", max: "1" }], 0, "1.1600"), 11, "worst case");
});
test("golden: $1.00 + $0.02 fee at 0.9000 -> 1.43990 -> 1.44 EUR (rounded up once, at the end)", async () => {
  eq(await wc([{ name: "image", price: "1.00", max: "1" }], "0.02", "0.9000"), 144, "worst case");
});
test("golden: 5.00 at 1.21 is exactly 5.25 EUR (multiply first, divide once: no 5.26 from an early rounded division)", async () => {
  eq(await wc([{ name: "image", price: "5.00", max: "1" }], 0, "1.21"), 525, "worst case");
});
test("every billable dimension counts at its maximum (images x size, tokens, references)", async () => {
  // 2 x 0.04 + 1500 x 0.000005 + 3 x 0.01 = 0.08 + 0.0075 + 0.03 = 0.1175 USD; / 1.16 x 1.05 x 1.21 = 0.128690.. -> 13 cents
  eq(await wc([{ name: "out_image_1024", price: "0.04", max: "2" }, { name: "in_tokens", price: "0.000005", max: "1500" },
    { name: "ref_images", price: "0.01", max: "3" }], 0, "1.16"), 13, "worst case");
});
test("an unpriced dimension is refused", async () => {
  await rejects(wc([{ name: "image", max: "1" }], 0, "1.16"), /unpriced/, "unpriced");
});
test("an unbounded dimension (no maximum) is refused", async () => {
  await rejects(wc([{ name: "tokens", price: "0.00001" }], 0, "1.16"), /unbounded/, "unbounded");
});
test("no dimensions, zero or missing exchange rate, negative price: refused", async () => {
  await rejects(wc([], 0, "1.16"), /no billable/, "empty");
  await rejects(wc([{ name: "i", price: "0.1", max: "1" }], 0, "0"), /exchange rate/, "fx 0");
  await rejects(wc([{ name: "i", price: "0.1", max: "1" }], 0, null), /exchange rate/, "fx null");
  await rejects(wc([{ name: "i", price: "-0.1", max: "1" }], 0, "1.1"), /negative/, "negative");
});
test("exact numeric: no floating point drift on 1000 x 0.000001", async () => {
  // 0.001 / 1 x 1.05 x 1.21 x 100 = 0.12705 -> 1 cent
  eq(await wc([{ name: "t", price: "0.000001", max: "1000" }], 0, "1"), 1, "tiny");
});
test("an exchange rate older than 4 days is refused when the intent is made; 4 days old is still fine", async () => {
  const apr = await approve(j.admin);
  const d = (n) => new Date(Date.now() - n * 86400000).toLocaleDateString("en-CA", { timeZone: "Europe/Brussels" });
  await intent(gw, apr, { fxDate: d(4) });
  await rejects(intent(gw, apr, { fxDate: d(5) }), /too old/, "5 days");
  await rejects(intent(gw, apr, { fxDate: new Date(Date.now() + 3 * 86400000).toISOString().slice(0, 10) }), /too old/, "future rate");
});

const month = async (ts) => (await gw.query("select fin.brussels_month($1::timestamptz) m", [ts])).rows[0].m;
test("Brussels month: 23:59:59 local stays, 00:00 local is the next month (winter, UTC+1)", async () => {
  eq(await month("2027-01-31T22:59:59.999Z"), "2027-01", "last instant of January");
  eq(await month("2027-01-31T23:00:00Z"), "2027-02", "first instant of February");
});
test("Brussels month on daylight-saving days and summer month ends (UTC+2)", async () => {
  eq(await month("2027-03-28T00:59:59Z"), "2027-03", "spring forward night");
  eq(await month("2027-03-31T21:59:59Z"), "2027-03", "end of March in summer time");
  eq(await month("2027-03-31T22:00:00Z"), "2027-04", "April starts at 22:00 UTC");
  eq(await month("2026-10-25T01:30:00Z"), "2026-10", "fall back night");
  eq(await month("2026-10-31T22:59:59Z"), "2026-10", "end of October back in winter time");
  eq(await month("2026-10-31T23:00:00Z"), "2026-11", "November");
});
test("today's synthetic rate date is accepted", async () => { const apr = await approve(j.admin); await intent(gw, apr, { fxDate: today() }); });

await run("arith");
await j.close();
