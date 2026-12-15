# Roadmap plan: P5-07 to P7-13 (all remaining batches after P5-06)

**Status:** EARLY PLAN (paper only), written 2026-12-15 by the roadmap planning thread for the owner's speed-ups
(D199, owner 2026-12-14 23:46 UTC "I want 2 3 4 5 6"): (2) every remaining plan written ahead, (4) small
same-screen batches combined. Nothing is cut or deferred (the owner did not pick speed-up 1). No code, builds, tests
or spending. Each build still needs its dependencies integrated and its GO (D198: approving a plan = its build GO once
the batch before it is merged). P5-05 and P5-06 are planned in their own thread and are not covered here.

**D-numbers:** D210–D289 reserved for these designs (blocks: P5-07..P5-10 D210–D224, P5-11..P5-15 D225–D239,
P6-01..P6-04 D240–D254, P6-05..P6-12 D255–D269, P7 D270–D289). D200–D209 are left for P5-05/P5-06; new threads start
at D290. Small technical picks in the designs are marked "(D198)" and count as decided unless the owner changes them.
Money, privacy, taste and gate/number choices stay owner cards (list in §4).

## 1. Design files

| Batches | File | Design check |
|---|---|---|
| P5-07 | [P5-07_design.md](P5-07_design.md) | 5 findings, all taken |
| P5-08, P5-09, P5-10 | [P5-08-10_design.md](P5-08-10_design.md) | 9 findings, all taken |
| P5-11, P5-12, P5-13, P5-14 | [P5-11-14_design.md](P5-11-14_design.md) | 8 findings, all taken |
| P5-14b | [P5-14b_design.md](P5-14b_design.md) | 6 findings, all taken |
| P5-15 | [P5-15_plan.md](P5-15_plan.md) | 2 findings, all taken |
| P6-01, P6-04 | [P6-01_P6-04_design.md](P6-01_P6-04_design.md) | 12 findings, all taken |
| P6-02, P6-03 | [P6-02_P6-03_design.md](P6-02_P6-03_design.md) | 4 findings, all taken |
| P6-05, P6-06, P6-07 | [P6-05-07_design.md](P6-05-07_design.md) | 5 findings, all taken |
| P6-08, P6-09 | [P6-08-09_design.md](P6-08-09_design.md) | 6 findings, all taken |
| P6-10, P6-11 | [P6-10-11_design.md](P6-10-11_design.md) | 4 findings, all taken |
| P6-12 | [P6-12_plan.md](P6-12_plan.md) | 2 findings, all taken |
| P7-01, P7-02 | [P7-01-02_design.md](P7-01-02_design.md) | in the group check below |
| P7-03 | [P7-03_design.md](P7-03_design.md) | ″ |
| P7-04, P7-05, P7-06 | [P7-04-06_design.md](P7-04-06_design.md) | ″ |
| P7-07, P7-08 | [P7-07-08_design.md](P7-07-08_design.md) | ″ |
| P7-09 … P7-13 | [P7-09-13_plan.md](P7-09-13_plan.md) | P7 group: 13 findings, all taken |

Every kit file used was read from the private Drive kit and its sha256 was equal to `v1.1/MANIFEST.tsv`; no kit text is
copied. Each design was checked by one fresh-context reviewer against the current code (76 findings in total, all
fixed in the files; each file's last section lists them).

## 2. Combined builds (speed-up 4)

33 kit batches become **26 builds** plus a few free prototype/simulation steps. Each combined build keeps every
batch's own acceptance criteria and evidence.

| Build | Combines | Why |
|---|---|---|
| P5-09+10 | companion lifecycle + expeditions | same companion record and Hero sections; P5-08a creates the fields |
| P5-12+13 | card book + acquisition history/favourites | same Collection screens; only fields P5-11 defines |
| P6-01b+P6-04b | paid story text + paid chat | same paid text route and envelope |
| P6-02b+P6-03 | readers + celebration reveal | same cinematic player and effects layer |
| P6-06+07 | regions + sanctuary presentation | same map and renderer, read-only |
| P6-08+09 | museum + monuments | same history index and village buildings |
| P7-01 (+P7-03 build) | discovery + small Mihon action | same Discover/item screens |
| P7-09+10 | hardening + final polish | one stack; any persistence fix splits out as a RISKY child |

Kept apart on purpose: P6-10 / P6-11 (different code; P6-11 is RISKY), P7-07 / P7-08 (no shared code; P7-08 is
RISKY), P7-04 / P7-05 / P7-06 (sync: one ChatGPT pack, but separate merges), and P7-11 / P7-12 / P7-13 (never sampled,
never combined; `main` only on the owner's word "merge").

## 3. Parallel table (up to 5 builds at once, D199)

Rule that sets the pace: **never two RISKY batches touching the save at once** (rule 18, kept by D199). These builds
form one chain that must run one after another (each takes the next free backup format number at build time):
P5-02b → P5-03a → P5-03b → P5-04a → (P5-05/P5-06 if RISKY) → **P5-08a → P5-11 → P5-14b → P6-01a → P6-04a →
P6-08+09 → P6-11 → P7-08**. Everything else is LOW-RISK and can stack beside that chain.

| Build | Depends on | Risk (D144) | Review | Shared-contract conflicts | Stack with |
|---|---|---|---|---|---|
| P5-07a stages + boss screens | P5-06 | LOW (RISKY if P5-06's record has no room for the stage plan) | 2 + ChatGPT (IDs) | encounter record (P5-06), I04 | P5-08p, P5-12+13 |
| P5-07b paid stage art | P5-07a, D213 card, picture route | LOW, paid | 2 + ChatGPT | gateway/journal (C02) | one paid run with P5-08b |
| P5-08p rig proof (Test only) | P4-10 | LOW | 2 | none | anything; can start early |
| P5-08a companion record | P5-05, P5-06, P5-08p | **RISKY** | 2 + ChatGPT | save chain | LOW builds only |
| P5-08b paid companion art | P5-08a, D221 card | LOW, paid | 2 + ChatGPT | C02 | P5-07b |
| P5-09+10 | P5-08a, P5-03, D224 gate card | LOW | 2 + ChatGPT (IDs, rewards) | reward ledger (C05) | P5-12+13 |
| P5-11 card migration | P5-06, P5-03 | **RISKY** | 2 + ChatGPT | save chain, sticker IDs | LOW builds only |
| P5-12+13 | P5-11 | LOW | 2 | Hero tab with P5-04/05 | P5-09+10, P5-07a |
| P5-14 sim → build | P5-13, numbers card | LOW | 2 + ChatGPT (IDs, ledger) | C05 | P5-12+13 tail |
| P5-14b packs | P5-14, P4-12 | **RISKY** | 2 + ChatGPT | save chain, picture DB (rule 7) | LOW builds only |
| P5-15 phase end | all Phase 5 | LOW | full 3-shard run + ChatGPT audit | none | none (phase stop) |
| P6-01a story engine | P5-15 | **RISKY** | 2 + ChatGPT | save chain, story format | P6-02a, P6-05p |
| P6-02a manga prototype | P6-01a, D250 card | LOW | 2 | C02 if paid | P6-05p |
| P6-04a talk + memories | P6-01a, P5-04, P5-09, G21 | **RISKY** | 2 + ChatGPT | save chain | P6-02b+03 |
| P6-01b+04b paid text | P6-01a, P6-04a, D248 card | LOW, paid (owner-merged) | 2 + ChatGPT | C02, privacy D246/D247 | P6-05 |
| P6-02b+03 | P6-01a, P5-07, P5-09, P5-13, P5-03b | LOW | 2 | vault reveal (I08) | P6-04a, P6-05 |
| P6-05p → P6-05 world | P6-02, P5-08, G22 | LOW | 2 | renderer | P6-02b+03, P6-10 |
| P6-06+07 | P6-05, P6-04, P5-10 | LOW | 2 | renderer | P6-10 |
| P6-08+09 | P6-03, P6-07, P5-13, P5-14 | **RISKY** (P6-09) | 2 + ChatGPT | save chain | P6-10 |
| P6-10 yearly review | P6-08, P4-04 | LOW | 2 | goals (P5-02) | P6-08+09 |
| P6-11s sim → P6-11 prestige | P6-09, P5-05 | **RISKY** | 2 + ChatGPT | save chain, economy (G05) | P6-10 |
| P6-12 phase end | all Phase 6 | LOW | full run + ChatGPT audit | none | none |
| P7-01 (+P7-03) discovery | P6-12, P4-04 | LOW | 2 | none | P7-04, P7-07 |
| P7-02 rituals | P7-01, P4-15, P4-16 | LOW | 2 | wording table with P7-07 | P7-04 |
| P7-04 hero sync + staging | P6-12, D280 card | LOW (build setup: owner-merged) | 2 + ChatGPT (sync pack) | sync contract | P7-01, P7-07 |
| P7-05 web/Claude tracker | P7-04, P7-02, P7-03 | LOW | 2 + ChatGPT (sync pack) | sync contract | P7-07 |
| P7-06 web fantasy | P7-05 | LOW | 2 + ChatGPT (sync pack) | sync contract | P7-07 |
| P7-07 widgets | P7-06, P7-02 | LOW | 2 | wording table | P7-08 |
| P7-08 import/export | P7-06, P4-12, P6-08 | **RISKY** | 2 + ChatGPT | save chain (last format bump) | P7-07 |
| P7-09+10 | P7-07, P7-08 | LOW | 2 | none | none |
| P7-11 audit → P7-12 bug check → P7-13 release | in order | DESIGN / RISKY / RELEASE | never sampled | release | none |

**Integration order** follows the table top to bottom inside each phase. Stacked builds are brought up to date with
`integration` and re-checked on their final head before merging (D199).

**Honest note on speed:** the RISKY chain above (about 9 builds after P5-06, each with an owner merge, ChatGPT review
and phone test) is the part that can't run in parallel; the LOW-RISK builds can fill the other 4 slots around it.

## 4. Owner choices

**Decided by Claude under D198 (small technical picks; listed in each design §6):** D210–D212, D215–D220, D225–D230,
D234–D236, D238–D245, D249, D253–D257, D261–D262, D265–D267, D270–D271, D273, D276–D278, D281–D282, D284, D286,
D288–D289. One pick removes something visible and is named for the owner: **D230** retires the gold-bought random
sticker pack in the shop from P5-11 on (the kit forbids gold-bought random packs). **D243** drops D173's example
"a full gym week" as a story scene trigger, because D174 (later) says private habit milestones never trigger scenes.

**Owner cards (money, privacy, taste, gate/number approvals).** Asked just in time, before the build that needs them;
the six Phase 5 ones that needed no pictures or simulations were answered by the owner on 2026-12-15 (D213, D221, D223, D231 option A; D233 and D237 option C).

| D | Question | Recommended | When |
|---|---|---|---|
| D213 | Boss stage picture schedule (money, G16) | ~15 % / 10 % steps, one stage prepared ahead | **chosen 2026-12-15:** A |
| D214 | Boss look on Home (taste, VDES-04) | face-and-shoulders card + full overview | before P5-07a, with mock pictures |
| D221 | Companion art (money) | paid art for active/new titles; free local creature for older finishes | **chosen 2026-12-15:** A |
| D222 | Companion look and number of forms (taste, VDES-05/07) | painted puppet pieces, 4 forms | after P5-08p proof |
| D223 | Title name in picture prompts (privacy) | title + genre only, never notes/ratings/dates/habits | **chosen 2026-12-15:** A |
| D224 | Companion lifecycle and gift rules (G17 + G05 gate) | max 2 small gifts a game day | before P5-09+10 |
| D231 | Where the card book lives (taste, D58) | keep the tile on Hero | **chosen 2026-12-15:** A |
| D232 | Six-tier card look (taste) | metal/gem frames | before P5-12+13, with a mock |
| D233 | Card art (money) | €0: local templates + existing sticker art | **chosen 2026-12-15:** C |
| D237 | Rights for pack art (privacy) | rights line required, owner confirms | **chosen 2026-12-15:** C |
| — | Milestone rarity / odds / crafting numbers (G05/G19) | after the P5-14 simulation | before P5-11 activation and P5-14 |
| D246, D247 | What paid story/chat may send; what is remembered (privacy) | minimal fields; bookmarks + big events | before P6-01b |
| D248, D250 | AI text; manga prototype (money) | mock first, then small pilot; small paid sample run | before P6-01b / P6-02a |
| D251, D252 | Manga style; celebration feel (taste) | after samples; full scene with Skip, quiet hours wait | after P6-02a |
| D258, D259, D260 | World look; world art money; how buildings unlock (taste, money, G22) | side-scrolling HD-2D village + map; free first; real achievements only | before P6-05p |
| D263, D264 | Collection milestone pay; museum look (numbers, taste) | cosmetic only; list + timeline first | before P6-08+09 |
| D268 | What the annual share may contain (privacy) | preview with toggles, habits and notes off | before P6-10 |
| D269 | Prestige (numbers, taste) | cosmetic ranks only | after P6-11s |
| D272, D274, D275 | AI in discovery; ritual nudges; Mihon scope | free first, AI on tap; off until a ritual exists; supported links only | before P7-01 |
| D279, D280 | Online profile contents; staging project (privacy, money/provider, rule 8) | hobby-only numbers; separate free Supabase project | before P7-04 |
| D283, D285, D287 | Widget styles; imports/export; performance default | Cozy dark default; Goodreads/MAL/Steam; Balanced | before P7-07 / P7-08 / P7-09 |

## 5. Open points (not decided by this plan)

1. **Picture route:** D192 promised an in-app picture route "as its own batch before P5-07". It is not a kit batch and
   is not designed here. Until it exists, the paid parts (P5-07b, P5-08b, P5-12 art) use the lab route like P5-04b.
2. **P5-05 / P5-06 assumptions:** P5-07a, P5-08a, P5-11 and several Phase 6 designs assume P5-06 provides encounter/run
   ids, room for a stage plan and the caught-up vs true-finish signal, and P5-05 a house/wardrobe pointer. Each build
   re-checks this first; if P5-06 differs, the affected design is refreshed before its build.
3. **Risk relabels:** the kit calls most of these batches RISKY; under D144 only save-format, migration, signing and
   release work is RISKY. The labels in §3 apply D144 and are recorded as reclassifications with this plan.
4. **New ID kinds** for the D128 registry (phone, web and connector lists): `bst`, `cmp`, `evo`, `cml`, `exp`, `crd`,
   `mem`, `col`, `asc`, `imp` (and catalog-only `rgn`, `bld`, `dec`), each added by the build that first writes it.
5. **Release blocker:** the B04b real-save hero read-back stays OPEN until P7-12 (staging-only test build or a local
   disposable database, never CI or live) and the owner's approval.
