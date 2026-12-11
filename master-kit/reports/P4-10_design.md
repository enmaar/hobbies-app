# P4-10 stage 1: design and spending plan (real AI art test)

Status: **APPROVED** by the owner (card 2026-12-10 22:42 UTC, "Approve plan + €11 limit") = **D148**. No paid call yet.
Branch `claude/project-thread-ej70w8` from `integration` `5dc37c7`. Kit files read (read-only, hashes match
`v1.1/MANIFEST.tsv`): `prompts/P4-10.md`, `specs/AI_GENERATION_AND_BUDGET.md`, `specs/ART_DIRECTION_BIBLE.md`.

## 1. Authorization and label
- Owner: "ok lets go" (project thread, 2026-12-10 21:50 UTC) to the offer "start P4-10, the first step that spends
  money, within the €140 creation budget". That is the GO for P4-10 and G07 spending **in principle**. G07 needs an
  envelope that names amount, scope, limits and expiry (D133): that is the card this design asks for.
- Label: **LOW-RISK** under D144 (no backup format, migration, signing or release; the kit's older "RISKY" label is
  replaced by D144). No sync, ID or save-format change, so no per-batch ChatGPT review: two fresh-context internal
  reviewers (D110). Owner stops kept: spending (this card), taste (art picks), phone test of the Hobbies Test build.
- Shared contract: this batch gives the financial gateway (C02) its **first real provider adapter**. No other open
  batch touches `finance/`, so the one-at-a-time rule for financial contracts holds.

## 2. Provider and models (checked 2026-12-10 on OpenAI's own docs)
OpenAI is the main image source (owner direction 2026-12-07). Two models, one OpenAI project:

| Use | Model | Why |
|---|---|---|
| Painted, opaque art (identity, equipment, boss, background plate, manga, rarity) | `gpt-image-2.6-sunburst` | newest line, "detailed, intricate visual work", best editing precision |
| Transparent layers (sprite sheets, midground plate) | `gpt-image-2.5-sunburst` | the API reference documents transparent backgrounds (and custom sizes such as 1536×512) for the 2.5 line; it says nothing for 2.6 |

Standard prices (pricing page, 2026-12-10): image input $8, text input $5, image output $30 per million tokens, the
same for both models. A high-quality 1024×1024 image is about 1,750 output tokens (≈ $0.05); reference images add
input tokens. Organization verification may be required before GPT Image models work.

## 3. The 18 images (D108 stage 1, unchanged)
References are the committed painted monk pieces and skies in `app/src/main/assets/hero/` (the owner's own art).
Boss stages 2–4 and the midground plate also get the earlier output of the same run as a reference, so the damage
stages and layers are tested for consistency, not drawn from scratch. Job list: `lab/p4-10/jobs.json` (prompt version 1).
Prompts are written for the original monk and an original boss; no copied characters, logos or readable text.

| # | Subject | Model | Count |
|---|---|---|---|
| 1 | Monk identity: portrait, full body, card artwork | 2.6 | 3 |
| 2 | HD-2D sprite sheets, transparent: idle ×2 seeds, walk ×2 seeds | 2.5 | 4 |
| 3 | Equipment: same monk at two weapon/armour tiers | 2.6 | 2 |
| 4 | One original boss: pristine, damaged, critical, defeated | 2.6 | 4 |
| 5 | Region: background plate (2.6) and transparent midground plate (2.5), matching light | 2.6 + 2.5 | 1 + 1 |
| 6 | Coloured manga panel, one style | 2.6 | 1 |
| 7 | Rarity: same subject at Common and Legendary | 2.6 | 2 |

No redo inside stage 1: a rejected image counts as rejected (D108 "all attempts count"). More images = stage 2,
a separate owner decision.

## 4. Spending envelope (what the card approves)
- Account **INITIAL/LAB** (ceiling €40, usable €38 after the safety margin, D132). Nothing from CREATION.
- **Two approvals in the journal**, one per model (the journal binds an approval to one model):
  2.6: 13 requests, at most €0.60 each → €7.80; 2.5: 5 requests, at most €0.60 each → €3.00.
  **Total envelope €10.80** (the card rounds it to "€11"); at most 2 attempts per request (a second attempt only after a documented free refusal
  or a released timeout, never after an uncertain charge, D135). Valid 14 days from the approval run.
- Per-request worst case the journal reserves (D134): text in ≤ 3,000 tokens, image in ≤ 25,000 tokens, image out
  ≤ 8,000 tokens → $0.455, ÷ ECB rate × 1.05 × 1.21, rounded up. About €0.50 at today's rate, under the €0.60 limit.
  (Output tokens can't be capped in the request; a bigger bill settles, freezes the account and stops the run.)
- **Expected real cost: about €2.50–€4** for all 18 (reference inputs included). The envelope is a ceiling, not a target.
- **Provider-side hard stop (the guard Claude can't touch, P4-09b closeout §5.3):** the owner buys **$10 of prepaid
  OpenAI credit with auto-recharge OFF**. When the credit is gone OpenAI refuses further requests, whatever any code does.

## 5. How a paid request runs
1. Claude adds an OpenAI adapter (`finance/openai-provider.mjs`) and lets the gateway accept it **only** inside the
   `lab-send` environment with the key present; tests keep using the mock (CI never has a key).
2. Lab actions (owner-only `lab` branch, owner starts and approves each run, D138):
   `approve` (lab-admin: writes the two approvals with the owner's exact card words) →
   `generate` (lab-send: creates 18 intents from the committed job list `lab/p4-10/jobs.json`, then sends them one by
   one through the journal: reserve → SENDING committed → call → record answer → settle) → `export` (lab-reconcile).
3. The key: one **project key** in a separate OpenAI project "hobbies-lab", stored only as the `OPENAI_API_KEY`
   secret of the `lab-send` environment. Never in the repository, the app, the phone, the chat or a log.
4. Settling: OpenAI answers each image request with its own token counts; the gateway settles tokens × the dated
   prices above. OpenAI gives no per-request invoice lines, so reconciliation is by total: after the run the owner
   reads one number on OpenAI's Usage page for the hobbies-lab project and Claude compares it with the journal;
   a difference above €0.10 freezes the account (proposed **D148**).
5. Images come back as a run artifact (kept 14 days, as long as the envelope). A re-run after a stop inside the boss chain needs the earlier images: Claude would then add a download step for them; until then the run refuses to send. Note: artifacts of a public repository can be downloaded by any
   signed-in GitHub user; the lab art is an original monk and boss with no personal data, and the logs print no
   prompts, amounts or keys. Claude fetches the artifact through the owner's linked computer.

## 6. Judging and showing
- Claude scores every image with the D108 rubric (identity, mature/premium, phone readability, technical fitness,
  world consistency, fit with UI A; essential failures reject) and shows **all 18** to the owner, rejects included.
- Class verdicts proven ≥70 % / conditional 50–69 % / blocked <50 %; blocked HD-2D sprites fall back to painted 2D
  plus the code rig (D105, D146).
- Owner taste card: which images feel right, which style direction goes forward.

## 7. In the app (Hobbies Test only)
A small **Art lab** page under Hero, Hobbies Test only (gated like P4-10m): the accepted images, the sprite sheets
playing at their real frame rate (genuine frames, not a floating still), boss stages side by side, Common vs
Legendary, with frame time and memory shown. The real app, widget, saves, backups and sync are unchanged.
Targeted emulator run `[smoke-only:P4-10]` (D145); one owner phone test of that Hobbies Test build.

## 8. Report (C07)
`reports/P4-10.md`: every attempt with cost, latency, size, verdict; gross cost per accepted asset (rejects and
VAT/FX included); p50/p95 latency; sizes, memory and frame time on the phone; provenance per asset (provider, model,
prompt version, seed/parameters, checksum); reproducible export; and a 1/3/12-month low/ordinary/high capacity
simulation from the measured numbers (synthetic, no further spend).

## 9. Not in this batch
Stage 2 (three manga styles, all six rarities, evolution clips, companion motion, more seeds, a second provider),
switching the art on in the real app, the permanent asset manifest (P4-11), local-PC generation.

## 10. Proposed decision
**D148** (on approval): OpenAI as the stage-1 provider with the two models above; G07 stage-1 envelope €10.80 from
INITIAL/LAB as in §4; settlement from the provider's per-request token counts with a total-level reconciliation
against OpenAI's usage page (freeze above €0.10); provider-side hard stop by prepaid credit without auto-recharge.
G06 and G07 stay OPEN after stage 1.

## 11. Pre-spend review (before the first paid call)
Two fresh-context reviewers on `294720d`: 9.1 and 9.1, "accept with minor follow-up", no money, key or double-pay
finding. Fixes in `66f165b`: output maximum 8,000; unattributed or unpriced tokens are held, not priced; prompts
ASCII and at most 3,000 characters; no token counts in the public results file; provider status kept (bad key /
quota / moderation); an answer without an image stops the run; a re-run checks earlier images by checksum before
sending; late answers are awaited and recorded; an early stop fails the run; the D148 total reconciliation is a
lab action (`reconcile_total`, lab-reconcile). Tests: `finance/tests/p4-10.test.mjs` 19 executed, 0 failed.
