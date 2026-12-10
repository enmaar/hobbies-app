// P4-09b: the journal and the runner survive a database restart (P4-09 prompt "mock pipeline survives restarts").
// CI runs:   node restart.test.mjs before   ->   docker restart <postgres service>   ->   node restart.test.mjs after
// "before" leaves a settled, a held and an in-flight attempt; "after" (a new process) finds them exactly as they were,
// the sweep handles the in-flight one, and spending continues on the same chain.
import { writeFileSync, readFileSync } from "node:fs";
import { freshJournal, connect, test, run, eq, approve, intent, head } from "./harness.mjs";
import { Gateway } from "../gateway.mjs";
import { mockProvider } from "../mock-provider.mjs";
import { exportRows, compareWithLive } from "../verify.mjs";
import { assertDisposable } from "../../supabase/tests/disposable-db.mjs";
import { pg } from "./harness.mjs";

const phase = process.argv[2];
const STATE = "/tmp/fin-restart-state.json";
const DB = "fin_restart";

if (phase === "before") {
  test("before restart: settled + held + in-flight attempts written", async () => {
    const j = await freshJournal(DB);
    try {
      const gw = await j.as("fin_gateway");
      const apr = await approve(j.admin);
      const g = new Gateway({ db: gw, provider: mockProvider([{ kind: "ok", cost: "0.04" }, { kind: "timeout" }]), worker: "w" });
      await g.run(await intent(gw, apr, { key: "lab_image:restart1:hd#1" }));
      await g.run(await intent(gw, apr, { key: "lab_image:restart2:hd#1" }));
      const i3 = await intent(gw, apr, { key: "lab_image:restart3:hd#1" });
      const r = (await gw.query("select fin.reserve($1, 'w#test-lease-secret') r", [i3])).rows[0].r;
      await gw.query("select fin.mark_sending($1, 'w#test-lease-secret', 'mock-provider', 'mock-image-1')", [r.attempt]);
      await j.su.query("update fin.config set sending_hold_seconds = 0");
      writeFileSync(STATE, JSON.stringify({ head: (await head(gw)).head, apr, inflight: r.attempt }));
    } finally { await j.close(); }
  });
} else if (phase === "after") {
  test("after restart: same head, same state, in-flight held by the sweep, spending continues on the chain", async () => {
    await assertDisposable(pg);
    const s = JSON.parse(readFileSync(STATE, "utf8"));
    const gw = await connect(DB, "fin_gateway", "throwaway-fin_gateway");
    const admin = await connect(DB, "fin_owner_admin", "throwaway-fin_owner_admin");
    try {
      eq((await head(gw)).ok, true, "chain verifies");
      eq((await head(gw)).head, s.head, "head unchanged by the restart");
      eq((await compareWithLive(admin, await exportRows(admin))).length, 0, "state equals the chain");
      const g = new Gateway({ db: gw, provider: mockProvider(), worker: "w-new-process" });
      await g.start();
      eq((await gw.query("select state from fin.v_attempt where id = $1", [s.inflight])).rows[0].state, "HELD", "in-flight held, not re-sent");
      eq((await g.run(await intent(gw, s.apr, { key: "lab_image:restart4:hd#1" }))).status, "settled", "spending continues");
      eq((await gw.query("select (fin.verify_chain()->>'ok')::boolean ok")).rows[0].ok, true, "chain still verifies");
    } finally { await gw.end(); await admin.end(); }
  });
} else {
  throw new Error("usage: node restart.test.mjs before|after");
}

await run("restart-" + phase);
