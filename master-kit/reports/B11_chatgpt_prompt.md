# ChatGPT review prompt — B11 (Design system and categorized Settings, LOW-RISK)

Please review B11 as the independent reviewer. Process (D46): LOW-RISK batch, one review only: accept, or accept with a short fix list that Claude applies without a second review.

Read: `master-kit/reports/B11.md` on branch `claude/project-thread-4h6wkv` (diff from B05a final `029923a`), the screenshots ZIP (`B11_screenshots.zip`: `before/` = build 139, `after/` = build 144, same emulator 1080×2400, synthetic save, plus 320 dp narrow and 1.5×/2.0× text; `index.html` lists them side by side), `master-kit/DECISIONS.md` (D50–D52 proposed).

Please check especially:
1. Inventory (report §4): is every control of the old Settings page still reachable? Anything moved to a surprising place?
2. Design system (§3, `ui/theme/Theme.kt`, `ui/components/Ds.kt`, the Design system screenshots): coherent and reusable for B12–B15? Anything missing (focus, pressed, error states)?
3. Readability and accessibility (§5): contrast numbers, 48 dp targets, roles/headings, large text and narrow screenshots. Anything cut off or cramped?
4. Preferences unchanged (§6): convinced no saved setting, backup or sync behaviour changed (LOW-RISK classification)?
5. Redaction (§7): any credential form in a URL fragment still not hidden, or a false positive that hides useful error text?
6. The deviations D50–D52 (no empty Appearance/Home pages yet, bottom bar hidden on pages, Design system page only in Hobbies Test).

Return: score, defects (if any), short fix list / carry-forwards, and accept.
