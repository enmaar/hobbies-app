# Phase 3 closeout summary: Ultimate hobby tracker (B17–B25)

**Status:** PHASE 3 COMPLETE, 2026-12-06. All nine batches were accepted by the independent reviewer and confirmed by the owner. This summary is the starting point for the owner's **Phase 4–7 roadmap rethink**. It changes no roadmap entry and starts no batch.

- Repository `enmaar/hobbies-app` (public, D71). Final branch `claude/project-thread-723rjv`. **Final build 228 (`1a310c4`) = accepted development baseline.**
- **Nothing is merged into `main` and nothing is deployed.** The owner's real app still runs the pre-kit production build. Every change below exists only on Hobbies Test builds until the first production release, which passes the Ultimate Bug Check (`RELEASE_GATE.md`).

## 1. What Phase 3 delivered

| Batch | What the owner gets | Class | Score | Final build | Key decisions |
|---|---|---|---|---|---|
| B17 | One finish flow: finishing a title promotes the next Up next pick (never at Bedtime, D60); a Boss defeated recap you can reopen; Bedtime "Saved. Goodnight." with a next-day recap; ratings, notes, quotes | RISKY | 9.8 | 169 | D60, D61 |
| B18 | Library search across all moments, filters and sorting, List / Compact / Cover grid, favourites, a Someday backlog apart from Up next, Paused vs Abandoned, accessible drag reorder | RISKY | 9.9 | 180 | D62 |
| B19 | Quick add from shared links (Steam, YouTube, AniList / MAL, Goodreads, IMDb, stores), a preview with its source, a duplicate check, a manual fallback | RISKY | 9.8 | 187 | — |
| B20 | Length per title (with source and confidence), pace and a finish range, stable boss HP | RISKY | 9.7 | 196 | D63–D65 |
| B21 | A Caught up shelf for ongoing shows and manga; replay as a new run with immutable completion history; repeat loot under run ids | RISKY | 9.6 | 210 | D66–D70, D72 |
| B22 | Tags on titles, a Library tag filter; an adaptive What now? with time and mood chips and reasons, the same smart pick in the Continue bar, tile and widget (never the car, only Bedtime / Kobo at night) | RISKY | 9.4 | 218 | D74–D77 |
| B23 | The scroll catcher learns which suggestion actually leads to a hobby (phone-only history, 15-minute outcome, opt-out and delete) | LOW-RISK | 9.3 | 223 | D78–D80 |
| B24 | Honest statistics (timed vs estimated, only measured scrolling, no "saved" claims), a Week / Month / Year / All switch, a labelled heatmap, a Sunday recap with an optional weekly goal | LOW-RISK | 9.4 | 226 | D81–D84 |
| B25 | Opt-in New releases: new episodes, chapters and game launches in one calm daily digest, never at night or while driving; a Releases screen; Caught up titles are never moved automatically | LOW-RISK | 9.2 | 228 | D86–D90 |

Process decisions taken during the phase:
- **D71:** the public repository and its new production key.
- **D73:** the review policy. A batch is accepted at 9.0 or more unless there is a data risk. There are at most 2 rounds, and LOW-RISK batches get 1. Deferred items go to one register.
- **D85:** the server and connector deploy waits for the first real release.
- **Design decisions are approved before implementation** (from the B24 review onward).

## 2. Where the data stands
- **Room v7.** It went from v3 to v7 during the phase: v4 in B17, v5 in B18 (`shelf`, `favorite`), v6 in B20 (length) and v7 in B22 (`tags`).
- **Backup format 11.** Older apps refuse newer files.
- **The hero holds the run history** (B21). Rewards are still paid once per stable event id.
- **Phone-only files**, never in backups or sync: Boss defeated recaps (B17), the scroll-catcher history (B23), the weekly goal (B24) and the release state (B25).
- **No Supabase change is deployed.** The phone, the web and the connector code for B17–B21 waits for D85.

## 3. Test evidence at the end of Phase 3
- **Unit tests:** about 684 at the end of Phase 3, up from 402 at the end of B17. CI ran them on every push.
- **Emulator:** the last targeted run (47648019224, on build 227, updating from 226) gave 480 OK, 0 failed and 0 crashes. It covered the core set: install, update, startup, +1, and a backup and restore round trip. The B25 closeout changed only release-tracking logic, and the reviewer did not ask for a new run.
- **Owner phone tests:** each batch had one, and all passed. The exception is B19's retests, which were never confirmed; they are tracked in RELEASE_GATE B19.

## 4. Still open before any production release (RELEASE_GATE.md)
- **B04b hero read-back mismatch.** The probable cause is the test server's UTF-8 chunking, fixed in `542332e`, and the reviewer accepted that explanation. The blocker stays open until the Ultimate Bug Check replay on an isolated copy of the real save passes.
- **B04b / B05a server deploy, in order:** migration, then the connector and the website, then the phone, then the strict step. A staging check comes first, and each step needs the owner's approval. D85 times this deploy with the first real release.
- **D71 first release from the new repository:** a one-time reinstall, because the production key is new.
- **Release checklists:** every batch's phone checklist, including the B17–B25 lines; a real Google Drive folder backup; human TalkBack; predictive Back; low-end rendering; and the B25 background digest and driving retry on a real phone.

## 5. Deferred register at the end of the phase
`DEFERRED.md` holds 44 open items. The main themes for the rethink:
- **Architecture from Phase 1:** global IDs (B03), an operation-level hero merge before B45 (B04), and a full reward ledger before B32 / B34 / B36 (B06).
- **Web and Claude parity, all aimed at B45:** look, Boss defeated, Library, share target, lengths, tags / What now, Caught up / history and releases.
- **Phone polish:** the Connected apps page, widget wording (B46), the Collection tab and shared-element transitions (B33), import / export (B47), and the What now edge cases from B22.
- **Release tracking refinements (B25 review):** high-water marks, a recheck of the queue against progress, a stale queue after re-enable, RAWG / IGDB region limits, error grouping, links after restoring a different save, and the real-device check.
- **Test tooling:** the hook compile slip and the timing of the exact-restore check.

## 6. Inputs for the Phase 4–7 roadmap rethink
- **Current plan:** Phase 4 RPG progression (B26–B32), Phase 5 collectibles (B33–B37), Phase 6 personal fantasy world (B38–B44) and Phase 7 ecosystem (B45–B49). The prompts are in `prompts/B26.md`–`B49.md`.
- **The owner's new ideas (2026-12-05, the idea pack):**
  - prayers with rewards;
  - stickers turned into trading cards;
  - removing the Kobo moment;
  - a character creator with AI images instead of classes;
  - an AI storyline linked to your media;
  - several animated, media-themed pets that evolve;
  - media-based stickers;
  - AI recommendations;
  - Mihon auto-download;
  - AI boss art that shows damage every 25%;
  - a check for a free image API;
  - fitness 2–3 times a week with rewards.
- **Things the rethink must keep:** the standing rules (handover section 5), the testing policy D32, the review policy D73, design approval before implementation, and the open release blockers above.
- **Points the owner may want to place on the new roadmap:**
  - **When the first production release happens.** It would bring Phases 1–3 to the real phone. It needs the Ultimate Bug Check and the D85 deploy.
  - **Whether the architecture items (B04, B06) come before RPG and collectible work.** Today they are due before B32–B36 and B45.
