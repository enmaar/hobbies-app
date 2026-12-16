# Media cards: cards from the title you are enjoying (DESIGN, read-only)

Status: **design APPROVED by owner cards 2026-12-16 14:55–14:56 UTC** (D535–D538, picks D539). No code yet.
Owner idea (2026-12-16): the media you consume unlocks cards *from that media*. Starting a title unlocks 5 cards, every 20 % unlocks 5 more. Rarity follows who the character is in its story (a party member is Common, the main villain Legendary, a superboss Deity). Some cards are won by progress, some sit in shop packs, some drop at random while you enjoy other media. Same look as the approved sticker remakes (D232 gold frame, rarity plate on top, name below, own lore scene, D318 cut-out figure).

## 1. Where it fits
- **Cards** already exist: milestone cards (P5-11, D335/D338), the card book (P5-12+13, D346), card packs (P5-14b, D475–D479: installable pack files, registry, drop pool). Media cards reuse the **pack registry**: every started title gets its own private pack `media.<title-key>` with up to 30 cards. No new card store.
- **Pictures** come from the paid picture route (P5-PIC, gateway + journal, rule 14) and the D511 card recipe (one painted full card per character; the figure cut-out per D318 inside the scene).
- **Milestone cards stay as they are** (Rule A, D338). Media cards are a separate, additional set; no old history pays again (rule 5).

## 2. Proposed rules (owner cards decide the starred lines)
| # | Rule | Proposal |
|---|------|----------|
| 1* | Card list + rarity source | When a title starts, an AI text call drafts its list (≤ 30 entries: name, role, short lore scene, rarity, story position 0–100 %). The list is **frozen** once written (a stable id per entry), so rarity never changes later (D477). Small titles get fewer cards, never filler. |
| 2 | What is "start" | The first logged progress on the title (a +1, chapter, episode or session), not adding it to the library. |
| 3 | Progress per type | The app's existing progress % per media type (chapters, episodes, volumes, pages, game hours vs. length estimate, or manual %). Steps at 20/40/60/80/100 %, each paid once per title (stable event id `media:<title-key>:s<step>`); replays and rewatches never unlock again; an Undo inside its window takes the step back like milestone cards. |
| 4* | Split per batch of 5 | Recommended: 2 earned at once, 2 go into this title's shop pack, 1 joins the cross-media random pool (drops from packs earned on other titles). |
| 5* | Story order | Recommended: entries are sorted by story position, so each step only unlocks cards up to where you are; Legendary/Deity mostly arrive at 60–100 %. Spoiler cards follow the existing spoiler switch (D234/D479). |
| 4b | Shop packs | Bought with in-game gold only, never real money (kit: no paid randomized packs). |
| 6 | Duplicates | A duplicate gives the usual rarity gold refund (`Rarity.refund`), as stickers do. |
| 7 | Offline / failure | The card is yours at once (saved in the same reward round) with the free drawn D232 frame and its name; the painting fills in later. A failed or refused picture retries under the same request id and is never charged twice (journal, C02); a failure never blocks or removes the card. |
| 8 | Already-running titles | At switch-on, titles already in progress get their 5 start cards; steps passed before switch-on do not pay (a `mediaFrom` timestamp, rule 5). |
| 9 | Painting timing (money) | Only unlocked cards are painted (5 per step). Rough cost ≈ EUR 0.15 per step, ≈ EUR 0.75 per finished title (D510 samples: ≈ 2.5 US cents a card). Before go-live: a G07 envelope card per test run. After go-live: inside the EUR 10–20 monthly cap, automatic, asking only near the cap. Widgets never trigger painting (rule 14). |

## 3. Privacy and copyright
- Title names, character lists, lore lines and pictures are **never committed** to this public repository. They live only on the phone (pack registry, P4-11 picture library, backups) and in the owner's private files (Drive / project files, like the paid packs).
- The public repo holds only the generic code, the schema and fake test fixtures (invented titles and characters).
- What is sent to the AI provider: only the title name, media type and the progress step. Never habits, prayer, notes, moods or other private records.

## 4. Build split (after owner approval)
1. **Media cards A (RISKY, save format, save chain):** frozen per-title list in the save, step events, split, duplicates, `mediaFrom`, backup/restore checks. Runs after P5-14b (format 26) in the save chain, one at a time; ChatGPT review (save format).
2. **Media cards B (LOW-RISK):** card book and shop screens for media sets, silhouettes for locked cards (spoiler-aware).
3. **Media cards C (money):** list + painting through the paid picture route; needs its own envelope card and the P5-PICb switch-on.

## 5. Owner answers
1. D535: AI drafts the list, fully automatic.
2. D536: 2 earned, 2 shop, 1 random.
3. D537: follow story order.
4. D538: paid test set for one title, up to EUR 2 (30 cards).

## 6. Paid test set (D538, D545, D546)
- D546: the last 9 cards, without the franchise phrase and with gentler wording, all painted at the first try (no refusals). Final set: 26 of 30.
- First runs: 17 of 30 test cards painted in the approved style (pictures only in the owner's private files); about EUR 1 real cost.
- 7 of 30 prompts were refused by the provider's moderation, at random-looking places (some named characters pass, some don't). In the lab every refusal stays held at its worst case, which used up two envelopes early.
- **For build C (in-app):** release a documented free refusal at once; retry once with a gentler, name-light scene; never let a refused card block other cards; show the card with the free frame until its picture arrives (D539 (5)).

## 7. Rarity guide and web check (owner 2026-12-16 19:34 UTC: "the rarities are crucial"; D547 owner card 2026-12-16 19:39 UTC "Web search + second AI check")
The owner wants every tier grounded in real knowledge of the title, from the web or an AI that looked it up.

**Tier guide (fixed text, sent with every list request; the tier says how big the figure is in its own story):**
| Tier | Who gets it |
|------|-------------|
| Common | Main cast and everyday faces met early (party members, regular allies, early bosses and grunts). |
| Rare | Notable side characters, named henchmen, mid-story bosses, a party member with a special story weight. |
| Very rare | Key supporting figures and major bosses that shape a story arc. |
| Epic | Turning-point figures, the strongest helpers/summons, late major bosses, secret heroes. |
| Legendary | The main villain(s) and their true forms, figures the whole story turns on, top-tier optional bosses. |
| Deity | At most 2–3 per title: the strongest beings in that world (the final form, the hardest optional bosses, gods). |

**How a list is made (D547):**
1. Draft: the AI text call (D535) **searches the web** about the title and returns each entry with tier, a one-line reason and 1–2 source links.
2. Check: a second, independent AI call gets the same guide and the draft, verifies each tier with its own lookup, and flags disagreements.
3. Settle: where they agree, the tier stands. Where they differ by one tier, the check's tier wins only if it cites a source; otherwise the draft stays. A difference of two or more tiers is re-asked once with both reasons. The list is then frozen (D477).
4. Show: each card's back shows the short reason, so the owner can see why it has its tier.
5. Limits: Deity ≤ 3, Legendary ≤ 4 per list; no filler; spoiler rules (D234/D479) still apply.

Cost per title: about EUR 0.02–0.05 (two text calls with web search), through the same gateway and journal (rule 14). Only the title name and the tier guide go out; nothing private.

**FF7 test check (lab, 2026-12-16):** a web check found 4 of 30 tiers off: the two strongest optional bosses were one tier low (now Deity), the weakest of the three optional bosses was two tiers high (now Epic), and a final-boss form was one tier low (now Legendary). D548 fixed the list and D549 (EUR 1) repainted those 4 cards in lab run #62: 4 of 4 painted, about EUR 0.20. Lesson: in the lab every request holds about EUR 0.50 at worst, so an envelope must leave room for refusals.
