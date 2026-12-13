# P4-13b: design (AI Workshop screen on top of the P4-13a queue)

Status: **proposed** (owner card pending; decision number on approval: **D160**, reserved; D158 = P4-14b, D159 = P4-12b).
Branch `claude/project-thread-69hkmi` from `integration` `fea7634` (includes P4-13a #22 and P4-14a #23).
Kit files read (read-only, `/tmp` only, hashes match `v1.1/MANIFEST.tsv`): `prompts/P4-13.md`,
`specs/AI_GENERATION_AND_BUDGET.md` (§3, §5: "Show spoiler-safe job categories/ready/pending/failed and owner priority
controls in AI Workshop"; "on cap or failure, text/local generic immediate reward presentation + notice pending
personalized art"), `registers/NEW_FEATURES.md` (A11, Idea-A11). Binding repo decisions: D154 (P4-13 split, priority,
2 tries, owner re-queue), D105–D107 (design system A for everyday screens), D57, D144, D110.

## 1. Authorization and label
- Owner, 2026-12-13 00:17 UTC (P4-14b thread): "Go for the three that can run side by side. If you need my approval for a
  card tonight just pick recommended you have my approval" = P4-14b + P4-12b design + **P4-13b**, in parallel (D99).
  D154 (a) already decided P4-13b comes as its own batch with its own card, before P4-17.
- Dependencies: P4-13a accepted + integrated (#22). Nothing else.
- Label: **LOW-RISK** (D144). No backup format, no migration (no Room schema change: the owner's "do first" uses the
  existing `gen_jobs.priority` column), no signing, no release. It touches no sync, no ID scheme and no save format (jobs
  are device-only and outside every backup, D154), so **no external ChatGPT review**; two internal reviewers (D110).
- Spending: **none**. No provider, no paid route, no server or Supabase change. Hobbies Test keeps the free mock.
- Parallel work (D99): P4-14b (hero save, backup format 15, rewards) and P4-12b (paper design) don't share any file or
  contract with this batch. P4-13b does not touch the backup format, reward rules, hero save, `Rpg*`, `backup/` or
  `finance/`. Merge order: P4-14b, P4-13b, P4-12b.

## 2. What P4-13b builds

| Part | What it does |
|---|---|
| **AI Workshop page** | A new Settings page "AI Workshop" (group "Data", own row). The owner's view of the picture queue: a summary line (ready / on its way / needs you), then three sections: **Needs you** (failed after two tries, cancelled), **On its way** (planned, asked, waiting for budget, provider offline, held, second try, being checked/downloaded), **Ready** (a count + one line per job). Jobs of another save history are only counted ("n from another save"), never listed. Design system A (`Ds.kt` cards, pills, buttons; D105), dark cozy, no new colours. |
| **Spoiler-safe texts** | Every visible text and accessibility label comes from a fixed table per category and state: "Hero picture", "Boss victory picture", "Companion evolution", otherwise "New picture"; states in plain words. Today every job is for an already **earned** entitlement (preparation horizon 0), so its category is not a spoiler. **Phase 5 obligation** (recorded in DEFERRED): once jobs are planned ahead of earning (horizon > 0), a job whose reward is not yet earned/revealed shows only as "New picture" (or is only counted). The page never shows a target asset ID, entitlement ID, job ID, file name, raw reason text or a thumbnail (a READY job is not yet revealed: the picture is shown where the reward is revealed, Phase 5). A unit test proves no listed string contains any of those values. |
| **Owner priority control** | Per job that is still on its way: **"Do this first"** / **"Back to normal order"**. New `GenQueue.setOwnerFirst(jobId, on)`, under the queue's own lock (so a running pass can't write an older copy back over it): it re-reads the row and changes only `priority` (stored **`-1`** = owner first; off = `GenRules.priorityOf(category)` again, D154 (c)) plus one `gen-priority` audit row whose detail is fixed text ("owner first" / "normal order"), never a key or target. `GenRules.ORDER` already sorts `-1` first; several marked jobs keep oldest-first among themselves. **Wire encoding:** wire format 1 accepts priority 0..9 on both sides (`GenWire.parseJobBatch`, `finance/product.mjs`), so `GenWire.jobBatch` sends `-1` as **`0`**; the phone already sends each batch in `ORDER`, and the gateway's sort by priority is stable (`runBatch`), so the marked job still runs first. The in-app mock gateway is aligned with `runBatch` (stable sort by priority only, instead of `ORDER` with age), which it should mirror anyway. Golden fixtures and the wire format stay unchanged. Same job, same keys, no new money intent, no send. Refused for a final job, a delivered step (checking/storing) or another save's job. **Re-queue keeps the mark:** `requeue` passes the old job's priority to `plan` (new optional `priority` argument, only `-1` or the class); the STALE revive path already keeps the row and its mark. (No downgrade path reads `-1`: Android refuses an older build over a newer one.) |
| **Manual requests** | **"Check now"** (one queue pass; on Hobbies Test against the free mock), **"Cancel"** on a job that is on its way (with a confirm sheet: what was already booked stays in the journal), **"Try again"** on a failed or cancelled job (the owner's re-queue = a new request with the next ordinal, D154 (d); the confirm sheet says it is a new request that counts against the monthly limit once AI pictures are live). No free-form "make me a picture of …" request: a picture always belongs to something already earned (the model or server never creates earned state). |
| **"Your art is on its way" placeholder** | A small private `PendingArt` composable on each Workshop line (a generic local icon per category in the existing design-system colours + "Your art is on its way" / "Your art is ready"; kit §5 fallback). Made public for the Phase 5 reward screens only when they need it. Local drawing only. No money read-out on this page: the mock month stays on the lab page; the real money read-out and the €8/€10 pop-ups come with the gateway card (D154 (b)). |
| **Where it shows** | Settings › group "Data", own row. Row and route are gated on **`Generation.enabled`** (today = Hobbies Test only, I14 "disabled if unsupported"), tested with both values. The real app shows neither row nor page; the future gateway card must list "switch the real-app Workshop on" in its own scope (it never turns on as a side effect). "Check now" does nothing (no queue, no message beyond "not available") when `Generation.get` returns null. |
| **Hobbies Test lab page** | "Generation queue" (P4-13a) stays unchanged as the test page with the mock controls (damaged next try, gateway off). |
| **Test hook + smoke** | A Hobbies Test-only hook `P413B_WORKSHOP` (plan the three samples, mark the companion first, run one pass on the mock, report the order the mock answered in and the page's visible texts from the fixed table only, since CI logs are public) and a `scripts/smoke.sh` section **P4-13b** (D145). |

## 3. Acceptance criteria
1. The AI Workshop page lists every job of the current save in the right section with a plain status, and counts (not
   lists) jobs of another save.
2. No visible text, accessibility label or test-hook output of the page contains a target asset ID, entitlement ref,
   job ID, logical key, raw reason text or SHA; unknown categories read "New picture" (unit test over every state and
   the three sample jobs, plus a hostile category/target/reason).
3. "Do this first" moves a job ahead of every class, also ahead of a hero job, through the phone's `ORDER`, the
   in-app mock gateway and `runBatch`'s ordering; "Back to normal order" restores its class priority; the job's ID,
   request key and logical key are unchanged; one `gen-priority` audit row with fixed detail text; a final job, a
   delivered step or another save's job is refused (unit tests).
4. A batch holding an owner-first job passes `GenWire.parseJobBatch` and the finance batch check (priority sent as 0);
   the P4-13 golden fixtures are byte-for-byte unchanged (unit + Node tests).
5. The mark survives a queue pass that runs at the same time (interleaving unit test) and the owner's re-queue; the
   STALE revive keeps it; the D154 (c) order is unchanged for jobs without a mark (unit tests).
6. Cancel and Try again behave exactly as P4-13a (`GenQueue.cancel` / `requeue`), behind a confirm sheet.
7. With `Generation.enabled` false the Workshop row is absent and its route refused; with it true both exist (unit
   tests on the routing helper); "Check now" with no queue does nothing.
8. Accessibility labels of the job lines come from the same fixed table (checked by the spoiler unit test and the
   hook's output).
9. Unit tests pass locally and on CI; the P4-13b smoke section passes on a targeted emulator run with the core set
   (`[smoke][smoke-only:P4-13b]`, D145); the P4-13 section is not re-run (no queue logic change besides priority).
10. Owner phone check: part of the combined LOW-RISK group phone test (D144), Hobbies Test only, a few steps (report §7).

## 4. Decisions for the owner (one card)
| # | Question | Proposal |
|---|---|---|
| a | Scope | Workshop page with status sections, "Do this first", Check now / Cancel / Try again, "art is on its way" placeholder; no free-form requests |
| b | Real app | Hidden until the gateway card switches the real queue on (Hobbies Test only for now) |
| c | Label and review | LOW-RISK, 2 internal reviewers, no ChatGPT, targeted emulator run, combined group phone test |
| d | Look and words (taste) | Settings › Data row "AI Workshop"; design system A cards; generic category icons (no new art); words "Your art is on its way", "Do this first", "Back to normal order", "Check now", "Try again" |

## 4b. Fresh design check (rule 25, one reviewer, 8.0 ACCEPT WITH FIXES): all 8 findings applied
1 High: the "owner first" encoding (stored -1, sent as 0 so wire format 1 and the gateway accept it) → §2. 2 Medium:
change under the queue lock → §2. 3 Medium: re-queue keeps the mark (named path) → §2. 4 Medium: Phase 5 reveal rule →
§2 + DEFERRED. 5 Medium: taste items on the card → §4 d. 6 Low: gate on `Generation.enabled` → §2, AC 7. 7 Low: lab-page
copy and budget line dropped, `PendingArt` private → §2. 8 Low: accessibility, no-queue, public-log and event-text
criteria → AC 3, 7, 8 and the hook row.

## 5. Out of scope
Paid requests, the always-on gateway and its €8/€10 pop-ups, background work (C09), real categories and the preparation
horizon (Phase 5), showing or revealing generated pictures (the reward screens, Phase 5), backup format, hero save,
reward rules, `finance/`, any server or Supabase change.
