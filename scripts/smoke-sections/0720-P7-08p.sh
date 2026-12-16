# shellcheck shell=bash
# Sourced by scripts/smoke.sh in file-name order (see scripts/smoke-sections/README.md).
if smoke_want "P7-08p"; then
step "P7-08p: history import PREVIEW and export files (Hobbies Test only, synthetic fixtures, nothing imported)"
# Save-free part of P7-08 (D485): the strict readers (Goodreads CSV, MyAnimeList XML/.gz, Steam answer, the app's own
# portable zip) and the preview run on the device against the real save, which must stay exactly as it was (titles + logs
# fingerprint, hero file). Whole-file refusals, a 10 000-row file, cancel, the portable export (verified temp route,
# same-save reimport = all matches, nothing excluded leaks, an interrupted export leaves nothing) and the asset pack
# (byte-exact round trip, one changed byte refuses the whole pack). Numbers only in the log (public repository).
p708_fail=0
p708() { if [ "$2" = "$3" ]; then echo "P7-08p ok: $1"; else echo "P7-08p FAILED: $1 (got '$2', expected '$3')"; p708_fail=$((p708_fail + 1)); fi; }
r=$(hook --es test_p708 "reset,get"); echo "$r" | grep -E "^(ALLOWED|ITEMS|LOGS)="
p708 "the proof page is allowed in Hobbies Test" "$(val "$r" ALLOWED)" "true"
p708 "the save hash was read" "$([ -n "$(val "$r" FP)" ] && echo yes || echo no)" "yes"
items0=$(val "$r" ITEMS); logs0=$(val "$r" LOGS); fp0=$(val "$r" FP); hero0=$(val "$r" HERO_FP)
# Whole-file refusals: nothing read, nothing changed.
r=$(hook --es test_p708 "reset,fixture:mal-doctype.xml,get")
p708 "a DOCTYPE/ENTITY file is refused whole" "$(val "$r" FILES):$(echo "$r" | grep -c '^REFUSED=.*DOCTYPE')" "0:1"
r=$(hook --es test_p708 "reset,fixture:goodreads-broken-quote.csv,get")
p708 "broken quoting is refused whole" "$(val "$r" FILES):$(echo "$r" | grep -c '^REFUSED=.*quot')" "0:1"
r=$(hook --es test_p708 "reset,fixture:goodreads-conflict.csv,get")
p708 "the same Goodreads id with different details is refused whole" "$(val "$r" FILES):$(echo "$r" | grep -c '^REFUSED=.*twice')" "0:1"
# The exact plan, file by file (fixture titles are invented, so none is in the emulator's save: MATCH 0).
r=$(hook --es test_p708 "reset,fixture:goodreads.csv,get"); echo "$r" | grep -E "^(ROWS|NEW|MATCH|CONFLICT|SKIPPED|DUPS|TICKED)="
p708 "Goodreads: rows/skipped/repeats/conflicts" "$(val "$r" ROWS):$(val "$r" SKIPPED):$(val "$r" DUPS):$(val "$r" CONFLICT):$(val "$r" MATCH)" "7:5:1:2:0"
r=$(hook --es test_p708 "fixture:mal-anime.xml,fixture:mal-manga.xml.gz,fixture:steam-owned.json,get"); echo "$r" | grep -E "^(FILES|ROWS|NEW|MATCH|CONFLICT|SKIPPED|DUPS|TICKED)="
p708 "four files together: files/rows/skipped" "$(val "$r" FILES):$(val "$r" ROWS):$(val "$r" SKIPPED)" "4:19:9"
p708 "same save hash as before the previews" "$(val "$r" FP)" "$fp0"
p708 "new/conflict (Goodreads + MyAnimeList same book = a choice)/ticked (Steam under 60 min unticked)" "$(val "$r" NEW):$(val "$r" CONFLICT):$(val "$r" TICKED)" "15:4:13"
p708 "the preview wrote nothing (titles, logs, hero)" "$(val "$r" FP_SAME):$(val "$r" HERO_SAME):$(val "$r" ITEMS):$(val "$r" LOGS)" "true:true:$items0:$logs0"
# The page, for the owner.
adb shell wm size 720x1440; adb shell wm density 300; sleep 3
timeout 60 adb shell am start -W -n $ACT --es open_route settings/importproof > /dev/null; sleep 6
adb exec-out screencap -p > smoke/p708-preview.png; show_png p708-preview
adb shell wm size reset; adb shell wm density reset; sleep 3
# A 10 000-row file is read and previewed; cancel stops it with nothing changed.
r=$(hook --es test_p708 "big,cancel"); [ -z "$r" ] && r=$(hook_late 120)
echo "$r" | grep -E "^(BIG_|CANCEL)"
p708 "10 000 rows read and previewed" "$(val "$r" BIG_ROWS)" "10000"
if [ "$(val "$r" BIG_MS)" -lt 60000 ] 2>/dev/null; then echo "P7-08p ok: 10 000 rows in $(val "$r" BIG_MS) ms"; else p708 "10 000 rows within 60 s" "$(val "$r" BIG_MS)" "<60000"; fi
p708 "cancel stops the read, nothing changed" "$(val "$r" CANCELLED):$(val "$r" CANCEL_FP_SAME)" "true:true"
# Portable export: verified temp route, exact round trip, nothing excluded inside, no leftover on failure, tamper refused.
r=$(hook --es test_p708 "export"); [ -z "$r" ] && r=$(hook_late 90)
echo "$r" | grep -E "^EXP_"
t=$(val "$r" EXP_TITLES)
p708 "same-save reimport: every title already there" "$(val "$r" EXP_SAME_MATCH):$(val "$r" EXP_SAME_NEW)" "$t:0"
p708 "into an empty save: every title comes back exactly" "$(val "$r" EXP_FRESH_NEW):$(val "$r" EXP_EXACT)" "$t:true"
p708 "no keys, operation ids, sync, hero or reward data in the file" "$(val "$r" EXP_CLEAN):$(val "$r" EXP_ENTRIES)" "true:4"
p708 "an interrupted export leaves no file; a changed file is refused" "$(val "$r" EXP_FAIL_LEFTOVER):$(val "$r" EXP_TAMPER_REFUSED)" "0:true"
# Asset pack: the lab pictures (P4-11 hook downloads them), byte-exact through the strict reader; one changed byte refuses all.
hook --es test_p411 import > /dev/null
r=$(hook --es test_p708 "assets"); [ -z "$r" ] && r=$(hook_late 120)
echo "$r" | grep -E "^AS_"
if [ "$(val "$r" AS_READY)" -gt 0 ] 2>/dev/null; then
  p708 "every ready picture packed once and read back byte-exact" "$(val "$r" AS_ENTRIES):$(val "$r" AS_BYTE_EQUAL)" "$(val "$r" AS_READY):true"
else echo "P7-08p info: no ready pictures on this runner; pack round trip has 0 entries"; fi
p708 "one changed byte refuses the whole pack; nothing kept" "$(val "$r" AS_TAMPER_REFUSED):$(val "$r" AS_STAGE_EMPTY)" "true:true"
r=$(hook --es test_p708 "reset,get")
p708 "the save is still exactly as it was (titles + logs hash, counts)" "$(val "$r" FP):$(val "$r" ITEMS):$(val "$r" LOGS)" "$fp0:$items0:$logs0"
echo "P7-08p info: hero file hash first/last $hero0/$(val "$r" HERO_FP) (start-up work may touch the hero; compared within each hook)"
check p708
echo "P7-08p device checks failed: $p708_fail"
crashes=$((crashes + p708_fail))
fi
