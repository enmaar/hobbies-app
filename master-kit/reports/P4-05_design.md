# P4-05 Release tracking reliability: design for owner approval

**Status:** APPROVED by the owner 2026-12-08 16:40 UTC (decision card, "Approve as proposed").

RISKY (gate G03). Branch `claude/project-thread-uzae9q` from integration `c4ecc9e`. Kit prompt and 6 supporting kit files hash-verified against MANIFEST.tsv.
Scope = DEF-36 to DEF-41 + "caught-up titles never auto-resume" + versioned release file. No Room change, no backup format change, no sync/server change, no spending. releases.json stays phone-only (D90 unchanged).

## Proposed decisions (D118-D123)

**D118 High-water marks (DEF-36).** Each linked title remembers the highest count it has ever seen for that link ("high"), and games remember "was already out". An alert happens only when a count goes ABOVE the high (or a game becomes out for the first time). A provider that lowers its count (correction) and then raises it again can never repeat an alert. High is reset only when you pick another link. Old B25 files get their high from the last answer and the release ids already announced or queued.

**D119 Recheck before the digest (DEF-37).** Each queued release remembers which episode/chapter it reaches. Just before the daily digest, anything you already watched or read is dropped (and never comes back); if you watched part of it, the line is rewritten ("2 new" becomes "1 new"). Titles you finished, paused or dropped are already left out.

**D120 Fresh start after a pause (DEF-38).** When New releases is turned back on, the old queue is cleared and every title takes its next answer as a silent new baseline (high still moves up). The same happens to one title whose own switch was off, or that left and came back to a followed list. Nothing that came out during the pause is announced afterwards; the in-app "N new out" badge still shows it.

**D121 Honest game dates (DEF-39).** Game rows say where the date comes from and its limits: "Steam store date (US store)", "RAWG: earliest date, any platform, region unknown", "IGDB: earliest date, any platform, region unknown". Shown on the title page and the Releases screen. No platform or region guessing.

**D122 One rule for problems (DEF-40).** One pure health check decides both the title-page line and the Releases screen group: "needs you" (no link, key not accepted, not found) and "couldn't check for 3+ days" both go under "Can't check" with the same reason text; a single failed try with a recent good answer keeps its normal group.

**D123 Releases follow the right save (DEF-41).** Each title's release memory is stamped with a fingerprint of the title (its type + the moment it was added, which never changes). After a restore, and at every check, memory whose fingerprint does not match the title with that number (a different save) is dropped with its queue: that title starts again with a silent baseline. The same save restored keeps everything. Old files adopt the fingerprint of the title they sit on.

**Kept (no change):** a release never moves, progresses, finishes or rewards a title (D88), so a caught-up title is never resumed automatically: now covered by a test. releases.json gets a version number (2); an older app reading it still works as before (unknown fields ignored).

## Proof planned
- Unit tests with synthetic provider sequences: 10 -> 8 -> 10 -> 11 (one alert, for 11 only); game out -> not out -> out (one alert); consumed before digest (dropped / rewritten); off -> on (queue cleared, silent baseline); per-title switch off/on; different-save restore fixture (same ids, other titles -> dropped) vs same save (kept); region unknown text; legacy v1 file migration; caught-up title untouched.
- Hobbies Test emulator hooks driving the real release store with a fake provider (no network), plus the D32 core set (install, update over 251, startup, +1, backup/restore round trip).
- Kept open for the final gate (C09, P7-12): real-device background check, digest notification and driving retry (Hobbies Test has no background runs).

## Risks
- Low: release memory is phone-only; worst case of a bug is a missed or extra alert, never save data. Restore code only gets one extra call after a successful restore.
- Titles re-added in a restored save lose a manually picked link (they must be linked again): intended.
