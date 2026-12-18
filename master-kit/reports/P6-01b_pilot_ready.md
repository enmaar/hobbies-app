# P6-01b pilot-ready: dispatch re-check (F04), fact provenance (F05) and the pilot runner (2026-12-18)

**Risk:** LOW-RISK under D144 (no backup format, migration, signing or release; no save, sync or ID change). Money code on
the phone side (the text queue's dispatch), so two internal reviewers at high effort with R1–R7. No ChatGPT round (no sync,
IDs or save format). The lab runner is a separate PR into the owner-only `lab` branch (owner-merged).
**Money:** €0 here. The paid app route stays `approved: false`; the pilot spends only from the D699 envelope (€2) once the
owner merges the lab PR, raises the OpenAI lab project's monthly limit and starts the run.
**Reviewers:** A 9.2 / B 9.3 (fixes applied, one round).
**Decisions:** D700 (dispatch re-check + choice step), D701 (fact provenance), D702 (pilot runner), D703 (B-F6: v1 canon only). D704 stays reserved (the sizing card).
**Coordinator GO:** 2026-12-18 19:08 UTC (after P6-01b #238/#241/#242 merged).

## What changed (app, PR into `integration`)
| File | Change |
|---|---|
| `generation/TextQueue.kt` | `runOnce(sink, only, dispatch)`: the consumer's re-check right before the DISPATCHED record (false or an error = held, nothing sent; `Run.held`). `exclusive { }`: runs a consumer step while no pass runs; a pass that is running sends nothing more once one waits. `cancel` split into `cancelLocked` (also used inside `exclusive`). |
| `story/PaidStoryWriter.kt` | `dispatchable` (D700), `choose` (choice + cancel of the other branch's requests in one `exclusive` step), `prepare` cancels never-sent requests of gone/cancelled beats (review A-3); `factSource` / `sentWording` / `PLANNER_WORDING` (D701/D703), used by `brief`. |
| `story/Story.kt` | The queue run passes `dispatchCheck` (story lock, same save generation); new `Story.choose` (no screen yet). |
| `story/StoryPlanner.kt` | `sideFact(itemId)` names the planner's fixed sentence (text unchanged). |
| Tests | `PaidStoryWriterTest` +6 (F05 ×3, F04 ×3 incl. a choice tapped during a running pass), existing tests use writer-provenance facts; new `PilotBriefsTest` pins `finance/fixtures/p6-01b/pilot.json` to `PaidStoryWriter.brief`. |

## Lab runner (PR into `lab`, owner-merged)
`finance/lab-p6-01b.mjs` + `finance/tests/lab-p6-01b.test.mjs`, variant `p6-01b-pilot` in `run.mjs` / `lab.yml` (drafts
encrypted into the log like C3b), twin route `openai-lab-text-story-pilot`, the integration story recipe and fixtures
copied. Envelope (D699 words "Up to €2, 15 story beats"): INITIAL/LAB, 200 cents, 30 requests, 1 attempt a key,
8 cents a request (worst case 6.6 cents at 1.16 USD/EUR), 7 days, category `story`, written once.

## Acceptance criteria → evidence
1. **F04: a cancelled/written/refused/unrecorded/re-briefed beat is never dispatched** → `PaidStoryWriterTest` "F04 - the dispatch check refuses…", "F04 - a beat cancelled after the pass's snapshot is held at dispatch…" (held = 1, no send, cancelled next prepare, nothing booked).
2. **F04: a choice can't land between the check and the send** → "F04 - a choice tapped during a running pass stops the pass before its next send…" (gateway blocked mid-pass; the choice waits; the next job is not asked; its request is cancelled with nothing sent).
3. **F05: only proven wording leaves** → "F05 - a brief sends fact wording only from a proven source…", "F05 D703 - a foreshadowed truth … and a fact from a scene never leave", "F05 - over the real fact sources … every brief sent holds no title, hero, companion or item id".
4. **Pilot briefs = phone briefs** → `PilotBriefsTest` (file equal to the phone's output, valid, ≥ 10 distinct questions, planner and writer facts, no names or ids); the lab runner re-checks hash and target.
5. **Pilot bounded** → `lab-p6-01b.test.mjs` 7/7: exact words once; fixed limits; 15 clean beats, rerun sends nothing; billed failed check → try 2 (own key), never a third; unclear answer stops; low exchange rate refused by the journal; no draft, fact or key in the log; ≤ €2 committed.
6. **No regression** → full Kotlin unit run, finance suites on the lab branch (`p6-01b` 7/0, `lab-c3b` 7/0, `p5-picb2` 32/0, `closeout` 44/0), targeted emulator run `P6-01a2,P6-01bs,P6-01b`.

## Executed results
- Local: Kotlin unit tests 2768/0 before the pilot test's final form; `PaidStoryWriterTest` 18/0, `PilotBriefsTest` 1/0; lab tests above. CI build and emulator: see the PR.

## Review round (two fresh reviewers, high effort, R1–R7)
Reviewer A 9.2 ACCEPT WITH FIXES, reviewer B 9.3 ACCEPT; no blocker, no money, privacy, data-loss or restore finding; lock
order queue → story everywhere, no ungated story dispatch. Applied (LOW-RISK, one round): `prepare` also cancels a never-sent
request whose beat now asks another question (A-M1/B-L3) and only for the save it read (A-L1, `stillOurs`), and no longer
re-cancels SENT jobs every pass (A-L2); the F05 scene case builds its own scene node (A-L3/B-L1); wording of D701's limit
(B-L4) and the lab header's money sentence (B-L5). New test "review M1 - …". Deferred: DEFERRED "P6-01b" pilot-ready row.

## Owner steps (pilot)
1. Raise the OpenAI **hobbies-lab** project's monthly limit (now $9.05 of $10 used): the pilot can cost up to €2.
2. Merge the lab PR into `lab`.
3. Lab workflow: `approve`, variant `p6-01b-pilot`, words `Up to €2, 15 story beats`, source `owner card 2026-12-18 16:46 UTC`.
4. Lab workflow: `generate`, variant `p6-01b-pilot`. Then tell Claude: it reads the numbers, decrypts the drafts, runs the phone's checks on them and brings the sizing card (D704).

## Residual risks / notes
See DEFERRED "P6-01b" (pilot-ready row): phone-only refusal rate measured after the run; sizing card; no choice screen yet; a choice waits for the running pass; planner facts are one fixed sentence.
