# P6-01b story pilot results (D699, D702, D704)

**Risk:** LOW-RISK (finance route size, no app or save change) · **Money:** the pilot itself, about €0.04 of the €2 envelope · **Owner merges** (finance).

## Pilot run (lab, 2026-12-18)
- Envelope D699 written by the lab `approve` run (owner words "Up to €2, 15 story beats", source "owner card 2026-12-18 16:46 UTC"); the owner approved both deployments.
- `generate`, variant `p6-01b-pilot`, twin route `openai-lab-text-story-pilot` (gpt-6.1-terra, low reasoning, no web search).
- **15 of 15 beats delivered on the first try**, 0 second tries, 0 failed answer checks.
- Input tokens: max 651, average 572. Output tokens (incl. reasoning): max 818, average 441. Reasoning: average 44. Latency: max 13.1 s, average 9.0 s.
- Real cost from the measured tokens: about $0.0086 in + $0.033 out ≈ **$0.04 (≈ €0.04)**, about 0.3 cent a beat. The journal still holds the worst case until the lab's `reconcile_total`.
- The drafts were read (age-encrypted in the log, decrypted privately, not committed): calm, on tone, no names or ids, companion and hero both act, panels cite the brief's facts.

## D704 sizing (owner card 2026-12-18 19:58 UTC "Roomy: 4,000 in / 3,000 out")
- `openai-lab-text-story` v2: `text_out` 3,000 (3.7× the largest beat), `text_in` 8,000.
- Why 8,000 and not 4,000: `openai-text.mjs` refuses before sending when our own request (instructions + input + schema, in UTF-8 bytes) is above its limit. The largest request the story recipe can build (six 240-character facts in 3-byte letters) is 7,226 bytes, so 4,000 would refuse big beats for free and leave them stuck. Input costs $1 per million tokens, so 8,000 adds less than half a cent to the worst case.
- Worst case a try: 8,000 × $0.000001 + 3,000 × $0.000005 = **$0.023** (was $0.06). That keeps the "about 2 cents" of the owner's pick.
- Rule change: a route without web search may use its whole input maximum for its own request (with search, half stays reserved for search results) and must declare at least 4,000 in (with search, 20,000 as before).
- Not approved yet: switching the paid story writer on stays its own owner step (release, D654-style card).

## Evidence
- `finance/tests/p6-01b.test.mjs` 7/0 (new: v2 maxima, the no-search floor, the largest story request fits in bytes, the adapter sends `max_output_tokens` 3,000); `p5-picb2` 32/0, `p5-picb` 22/0, `p4-10` 21/0, `closeout` 44/0 on a disposable Postgres.
