// P4-09b: C02 F01 (a game restore never rewinds money) and F02 (no cap is ever passed under concurrency).
import { freshJournal, test, run, eq, ok, rejects, approve, intent, balance, head, today } from "./harness.mjs";
import { Gateway } from "../gateway.mjs";
import { mockProvider } from "../mock-provider.mjs";
import { exportRows } from "../verify.mjs";

// ------------------------------------------------------------------------------------------------ F01
test("F01: settle 9 EUR; restoring a synthetic Hobbies Test save from when 4 EUR was spent changes nothing", async () => {
  const j = await freshJournal("fin_f01");
  try {
    const gw = await j.as("fin_gateway");
    const apr = await approve(j.admin, { maxRequest: 600 });
    // price 5.00 max 1 at fx 1.21 -> worst 525 cents; usage cost 4.00 -> gross 400; 5.00 -> 500.
    const dims = [{ name: "image", price: "5.00", max: "1" }];
    const prov = mockProvider([{ kind: "ok", cost: "4.00" }, { kind: "ok", cost: "5.00" }]);
    const g = new Gateway({ db: gw, provider: prov, worker: "phone-a" });
    const A = await intent(gw, apr, { key: "lab_image:hero_a:hd#1", dims, fx: "1.21" });
    const B = await intent(gw, apr, { key: "lab_image:hero_b:hd#1", dims, fx: "1.21" });
    eq((await g.run(A)).status, "settled", "A");
    // The synthetic save at the 4 EUR point: B is a pending job, A has a read-only receipt.
    const receiptRow = (await gw.query("select fin.receipt($1) r", [A])).rows[0].r;
    eq(Number(receiptRow.spent_cents), 400, "receipt");
    const lab4 = await balance(gw, "INITIAL/LAB");
    eq(lab4.committed, 400, "4 EUR spent");
    const save = { history: "hist_" + "a".repeat(32), pendingJobs: [{ logicalKey: "lab_image:hero_b:hd#1", intent: B }],
      receipts: [{ intent: A, amountCents: 400, journalHead: (await head(gw)).head, receipt: receiptRow ?? null }] };
    eq((await g.run(B)).status, "settled", "B");
    const C = await intent(gw, apr, { key: "lab_image:hero_c:hd#1", dims, fx: "1.21" });
    eq((await gw.query("select fin.reserve($1, 'phone-a#test-lease-secret') r", [C])).rows[0].r.ok, true, "C reserved (open liability)");
    const before = { head: await head(gw), lab: await balance(gw, "INITIAL/LAB"), rows: JSON.stringify(await exportRows(j.admin)) };
    eq(before.lab.committed, 900 + 525, "9 EUR spent + 5.25 EUR open liability");

    // Restore the old save on a "reinstalled phone": its pending job presents its old logical key again.
    const phoneB = await j.as("fin_gateway");
    const g2 = new Gateway({ db: phoneB, provider: prov, worker: "phone-b-after-restore" });
    for (const job of save.pendingJobs) {
      await rejects(intent(phoneB, apr, { key: job.logicalKey, dims, fx: "1.21" }), /duplicate logical key/, "re-create from the old save");
      const r = await g2.run(job.intent);
      eq(r.status, "refused", "re-send of the restored job is refused");
    }
    eq(prov.calls, 2, "no extra provider call");
    const after = { head: await head(gw), lab: await balance(gw, "INITIAL/LAB"), rows: JSON.stringify(await exportRows(j.admin)) };
    eq(after.head.head, before.head.head, "journal head hash identical");
    eq(after.rows, before.rows, "journal byte-identical");
    eq(after.lab.committed, 1425, "still 9 EUR + open liability, never back to 4 EUR");
  } finally { await j.close(); }
});

// ------------------------------------------------------------------------------------------------ F02
async function race(j, n, mkIntent, { worker = (k) => `w${k}`, devices = 2, beforeReserve = async () => {} } = {}) {
  const conns = [];
  for (let k = 0; k < n; k++) conns.push(await j.as("fin_gateway"));
  const ids = [];
  for (let k = 0; k < n; k++) ids.push(await mkIntent(conns[k], k));
  await beforeReserve();
  // All reserve at the same moment (two "devices" = two worker id families).
  const res = await Promise.all(ids.map((id, k) => conns[k].query("select fin.reserve($1, $2) r", [id, `dev${k % devices}-${worker(k)}#test-lease-secret`]).then((x) => x.rows[0].r)));
  return res;
}

test("F02: 20 parallel workers on one approval: the approval amount is never passed", async () => {
  const j = await freshJournal("fin_f02a");
  try {
    const apr = await approve(j.admin, { amount: 1000, maxRequest: 500 });
    const res = await race(j, 20, (c, k) => intent(c, apr, { key: `lab_image:env${k}:hd#1`, dims: [{ name: "i", price: "1.00", max: "1" }], fx: "1.21" }));
    // worst = 1.00 / 1.21 x 1.05 x 1.21 = 105 cents -> at most 9 (945)
    eq(res.filter((r) => r.ok).length, 9, "reservations that fit");
    const used = (await j.admin.query("select sum(reserved_cents)::int s from fin.v_money where approval = $1", [apr])).rows[0].s;
    ok(used <= 1000, "approval passed: " + used);
  } finally { await j.close(); }
});

test("F02: 20 parallel workers on LAB: 38.00 usable of 40.00 is never passed", async () => {
  const j = await freshJournal("fin_f02b");
  try {
    const apr = await approve(j.admin, { amount: 3800, maxRequest: 600 });
    const res = await race(j, 20, (c, k) => intent(c, apr, { key: `lab_image:lab${k}:hd#1`, dims: [{ name: "i", price: "5.00", max: "1" }], fx: "1.21" }));
    eq(res.filter((r) => r.ok).length, 7, "7 x 5.25 = 36.75 fits, an 8th does not");
    const b = await balance(j.admin, "INITIAL/LAB");
    ok(b.committed <= 3800, "LAB passed: " + b.committed);
    ok(res.filter((r) => !r.ok).every((r) => r.deferred), "the rest is deferred, not lost");
  } finally { await j.close(); }
});

test("F02: LAB and CREATION racing under the 140.00 INITIAL cap (with an unmatched charge on INITIAL)", async () => {
  const j = await freshJournal("fin_f02c");
  try {
    const rc = await j.as("fin_reconciler");
    // An unmatched 40.00 charge booked on INITIAL freezes it; the owner reviews and unfreezes.
    const recon = (await rc.query("select fin.recon_open('test') id")).rows[0].id;
    await rc.query("select fin.recon_line($1, 'other-provider', null, null, 4000, 694, 'inv-x')", [recon]);
    await rc.query("select fin.recon_close($1, 'test', '{}', 'differences booked')", [recon]);
    eq((await balance(j.admin, "INITIAL")).frozen, true, "frozen after the unmatched charge");
    await j.admin.query("select fin.unfreeze('INITIAL', 'test: reviewed')");
    await j.admin.query("select fin.unfreeze(null, 'test: run total reviewed')");
    const lab = await approve(j.admin, { account: "INITIAL/LAB", amount: 3800, maxRequest: 600 });
    const cre = await approve(j.admin, { account: "INITIAL/CREATION", amount: 9500, maxRequest: 600, categories: ["lab_image"] });
    const dims = [{ name: "i", price: "5.00", max: "1" }];
    const res = await race(j, 40, (c, k) => intent(c, k % 2 ? cre : lab, { key: `lab_image:mix${k}:hd#1`, dims, fx: "1.21" }));
    const all = await balance(j.admin, "INITIAL");
    // INITIAL usable 133.00, minus the 40.00 charge = 93.00 -> at most 17 x 5.25 = 89.25 on top
    ok(all.committed <= 13300, "INITIAL passed: " + all.committed);
    eq(res.filter((r) => r.ok).length, 17, "exactly what fits under INITIAL");
    ok((await balance(j.admin, "INITIAL/LAB")).committed <= 3800, "LAB");
    ok((await balance(j.admin, "INITIAL/CREATION")).committed <= 9500, "CREATION");
  } finally { await j.close(); }
});

test("F02: a month raised 10 -> 20 EUR: a raise is a new total, and 20 racing workers never pass it", async () => {
  const j = await freshJournal("fin_f02d");
  try {
    await j.admin.query("select fin.operational_start('test: go live')");
    // The standing approval's own monthly amount is a cap too (closeout): 20.00 here, so the month total governs.
    const st = await approve(j.admin, { account: "OPERATIONAL", amount: 2000, maxRequest: 300, standing: true });
    const win = (await j.admin.query("select fin.brussels_month(now()) m")).rows[0].m;
    await j.admin.query("select fin.raise_month($1, 1500, 'test: allow 15')", [win]);
    eq((await balance(j.admin, "OPERATIONAL/" + win)).ceiling, 1500, "15.00 means 15.00, not 10 + 15");
    await j.admin.query("select fin.raise_month($1, 2000, 'test: allow 20')", [win]);
    await rejects(j.admin.query("select fin.raise_month($1, 2100, 'x')", [win]), /never exceed 20/, "above 20");
    const res = await race(j, 20, (c, k) => intent(c, st, { key: `lab_image:month${k}:hd#1`, dims: [{ name: "i", price: "1.50", max: "1" }], fx: "1.21" }));
    // worst 158 cents; usable 20.00 - 1.00 = 19.00 -> 12 x 1.58 = 18.96
    eq(res.filter((r) => r.ok).length, 12, "fits under the raised month");
    ok((await balance(j.admin, "OPERATIONAL/" + win)).committed <= 1900, "month passed");
  } finally { await j.close(); }
});

// F02 control (P4-14, test-only fix). Earlier version: the sabotaged _lock() was a barrier at the START of reserve().
// On the slow CI runner that still let the reservations run one after another now and then (7 reservations, 36.75,
// twice on 2026-12-12), so the control failed although the real lock was never in place. Fix: the barrier now sits
// right before the WRITE (fin._append, which every reservation and deferral goes through): every reserve() reads the
// caps first, and nobody writes before the same instant. That is the worst case a missing lock allows, and it no
// longer depends on when the 20 calls arrive. A paired run keeps the real lock with the same write barrier and must
// still stop at 7: the over-reservation comes from the missing lock, not from the barrier.
async function controlRace(name, { removeLock }) {
  const j = await freshJournal(name);
  try {
    // Sabotage (superuser, throwaway database only).
    if (removeLock) {
      await j.su.query(`create or replace function fin._lock() returns void language plpgsql volatile security definer
        set search_path = fin, pg_catalog as $$ begin end $$`);
    }
    const appendDef = (await j.su.query("select pg_get_functiondef('fin._append(text,text,text,text,text,text,bigint,text,jsonb)'::regprocedure) d")).rows[0].d;
    ok(appendDef.split("\nbegin\n").length === 2, "fin._append has one plain begin (the barrier can be placed)");
    const apr = await approve(j.admin, { amount: 3800, maxRequest: 600 });
    const res = await race(j, 20, (c, k) => intent(c, apr, { key: `lab_image:ctl${k}:hd#1`, dims: [{ name: "i", price: "5.00", max: "1" }], fx: "1.21" }), {
      beforeReserve: async () => {
        const at = (await j.su.query("select (clock_timestamp() + interval '3 seconds')::text t")).rows[0].t;
        await j.su.query(appendDef.replace("\nbegin\n", `\nbegin\n  perform pg_sleep_until('${at}'::timestamptz);\n`));
      },
    });
    return { reserved: res.filter((r) => r.ok).length, committed: (await balance(j.admin, "INITIAL/LAB")).committed };
  } finally { await j.close(); }
}

test("F02 control: with the journal lock removed the same race DOES over-reserve (the test can catch it)", async () => {
  const without = await controlRace("fin_f02ctl", { removeLock: true });
  ok(without.reserved > 7 && without.committed > 3800, "expected an over-reservation without the lock, got " + without.reserved + " reservations, " + without.committed);
  const withLock = await controlRace("fin_f02ctl2", { removeLock: false });
  eq(withLock.reserved, 7, "the real lock, same write barrier: still only what fits");
  ok(withLock.committed <= 3800, "the real lock, same write barrier: LAB passed " + withLock.committed);
});

await run("f01-f02");
