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
| **Spoiler-safe texts** | Every visible text and accessibility label comes from a fixed table per category and state: "Hero picture", "Boss victory picture", "Companion evolution", otherwise "New picture"; states in plain words. The page never shows a target asset ID, entitlement ID, job ID, file name, raw reason text or a thumbnail (a READY job is not yet revealed: the picture is shown where the reward is revealed, Phase 5). A unit test proves no listed string contains any of those values. |
| **Owner priority control** | Per job that is still on its way: **"Do this first"** / **"Back to normal order"**. It sets the job's queue priority to "owner first" (ahead of every class), or back to its class (D154 (c): hero, boss victories, companion evolutions, the rest; oldest first). Nothing else changes: same job, same logical keys, no new money intent, no send. Several jobs marked "first" keep their oldest-first order among themselves. A finished job, a job being checked/stored, or a job of another save can't be changed. The owner's re-queue keeps the mark. |
| **Manual requests** | **"Check now"** (one queue pass; on Hobbies Test against the free mock), **"Cancel"** on a job that is on its way (with a confirm sheet: what was already booked stays in the journal), **"Try again"** on a failed or cancelled job (the owner's re-queue = a new request with the next ordinal, D154 (d); the confirm sheet says it is a new request that counts against the monthly limit once AI pictures are live). No free-form "make me a picture of …" request: a picture always belongs to something already earned (the model or server never creates earned state). |
| **Budget line** | Hobbies Test: the mock month (used / limit / kept free), as the lab page shows it. The real app has no money read-out yet (the always-on gateway and the in-app €8/€10 pop-ups come with its own card, D154 (b)). |
| **"Your art is on its way" placeholder** | A small reusable `PendingArt` composable (generic local picture per category + "Your art is on its way" / "Your art is ready"), used on each Workshop job line now and by the Phase 5 reward screens later (kit §5 fallback). Local drawing only; no network, no spending. |
| **Where it shows** | Hobbies Test: in Settings › Data. **Real app: hidden** while the real app has no queue (`Generation.enabled` = Hobbies Test only, I14 "disabled if unsupported"); it appears by itself once the gateway card switches the real queue on. A route to the page is refused in the real app, like the other lab pages. |
| **Hobbies Test lab page** | "Generation queue" (P4-13a) stays as the test page with the mock controls (damaged next try, gateway off). Its job list gets the same "Do this first" control so the smoke test can use either. |
| **Test hook + smoke** | A Hobbies Test-only hook `P413B_WORKSHOP` (plan the three samples, mark the companion first, report the queue order and the page's visible texts) and a `scripts/smoke.sh` section **P4-13b** (D145). |

## 3. Acceptance criteria
1. The AI Workshop page lists every job of the current save in the right section with a plain status, and counts (not
   lists) jobs of another save.
2. No visible text, accessibility label or test-hook output of the page contains a target asset ID, entitlement ref,
   job ID, logical key, raw reason text or SHA; unknown categories read "New picture" (unit test over every state and
   the three sample jobs, plus a hostile category/target/reason).
3. "Do this first" moves a job ahead of every class on the next pass; "Back to normal order" restores its class
   priority; the job's ID, request key and logical key are unchanged; no event besides one `gen-priority` audit row; a
   final job, a delivered step or another save's job is refused (unit tests).
4. The re-queue of a "first" job keeps "first"; the D154 (c) order is unchanged for jobs without a mark (unit tests).
5. Cancel and Try again behave exactly as P4-13a (`GenQueue.cancel` / `requeue`), behind a confirm sheet.
6. The real app shows no Workshop row and refuses its route (unit test on `SettingsRoutes`); no queue is created there.
7. Unit tests pass locally and on CI; the P4-13b smoke section passes on a targeted emulator run with the core set
   (`[smoke][smoke-only:P4-13b]`, D145); the P4-13 section is not re-run (no queue logic change besides priority).
8. Owner phone check: part of the combined LOW-RISK group phone test (D144), Hobbies Test only, a few steps (report §7).

## 4. Decisions for the owner (one card)
| # | Question | Proposal |
|---|---|---|
| a | Scope | Workshop page with status sections, "Do this first", Check now / Cancel / Try again, "art is on its way" placeholder; no free-form requests |
| b | Real app | Hidden until the gateway card switches the real queue on (Hobbies Test only for now) |
| c | Label and review | LOW-RISK, 2 internal reviewers, no ChatGPT, targeted emulator run, combined group phone test |

## 5. Out of scope
Paid requests, the always-on gateway and its €8/€10 pop-ups, background work (C09), real categories and the preparation
horizon (Phase 5), showing or revealing generated pictures (the reward screens, Phase 5), backup format, hero save,
reward rules, `finance/`, any server or Supabase change.
