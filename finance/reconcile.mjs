// P4-09b: reconciliation (design §7). Compares the journal with the provider's usage/billing lines (in P4-09b only
// the mock provider's usage log), settles held attempts, books differences as ADJUST, unmatched charges as
// UNMATCHED_CHARGE, and freezes on any mismatch above max(0.10 EUR, 2 %), overcharge or billed "free" refusal.
// db: a client logged in as fin_reconciler.

/** lines: [{ idemKey?, requestId?, grossCents, vatCents, ref, final? }] (final: the provider's invoice says this request's
 *  charge total is complete; until then a zero or partial line never lowers a usage-settled amount) (real gross in euro cents at the invoice's real rate;
 *  ref = the provider's own reference of that line, required: a replayed line is never booked twice).
 *  coversUntil: the moment up to which this usage export is complete (needed after a recovery).
 *
 *  Durable freezing (external review closeout): the run is OPENED in its own committed step (RECON_OPEN), which
 *  freezes the journal until the run is closed. The lines and the close are one transaction. If anything fails, even a
 *  lost connection between the rollback and anything after it, the run stays open and spending stays frozen until the
 *  owner aborts the run (fin.recon_abort) and unfreezes. */
export async function reconcile(db, { providerAccount, source, lines, coversUntil = null }) {
  const recon = (await db.query("select fin.recon_open($1) as id", [source])).rows[0].id;   // committed on its own
  const out = { recon, results: {}, totalGross: 0 };
  await db.query("begin");
  try {
    for (const l of lines) {
      const r = (await db.query("select fin.recon_line($1, $2, $3, $4, $5, $6, $7, $8) as r",
        [recon, providerAccount, l.idemKey ?? null, l.requestId ?? null, l.grossCents, l.vatCents ?? 0, l.ref ?? null, l.final === true])).rows[0].r;
      out.results[r] = (out.results[r] ?? 0) + 1;
      out.totalGross += l.grossCents;
    }
    const result = out.results.REF_CONFLICT || out.results.NEEDS_OWNER ? "needs the owner (frozen)"
      : out.results.UNMATCHED || out.results.ADJUSTED ? "differences booked" : "matched";
    await db.query("select fin.recon_close($1, $2, $3, $4)",
      [recon, source, JSON.stringify({ lines: lines.length, ...out.results, ...(coversUntil ? { covers_until: coversUntil } : {}) }), result]);
    await db.query("commit");
    return out;
  } catch (e) {
    await db.query("rollback").catch(() => {});
    // The open run already keeps the journal frozen; the explicit freeze below only adds the reason to the record.
    await db.query("select fin.freeze(null, $1)", ["reconciliation run failed; the owner must look: " + String(e.message).slice(0, 120)]).catch(() => {});
    throw e;
  }
}
