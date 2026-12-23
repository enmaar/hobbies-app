#!/usr/bin/env bash
# D145 (owner 2026-12-09): targeted emulator runs. Sourced by scripts/smoke.sh; also runnable on its own as a self-test.
#
# Full run (default): every section of smoke.sh runs, exactly as before.
# Targeted run: "[smoke-only:P4-07,B17]" in the commit message (next to "[smoke]") runs the CORE set plus only the named
# sections. The core set always runs: (1) installation, (2) update over the previous Hobbies Test build (with its own
# backup restored), (3) app startup (Hero tab, no hero yet, first adventure), (4) a +1, (5) the backup and restore round
# trip (B02b). Section names are the first word of each section title in smoke.sh (for example B17, P4-03, B12-B14).
# An unknown name stops the run (a typo must never silently run less). Skipped sections are listed in the log.
# The full run stays mandatory at each phase end and in the Ultimate Bug Check (RELEASE_GATE.md).
#
# D164 (owner 2026-12-13; six since D435, seven since D714): a FULL run is split into shards that run side by side on the same commit (smoke.yml
# starts one emulator job per shard with SMOKE_SHARD=1 .. SMOKE_SHARDS). Each shard runs the core set plus its own sections, in
# the usual order. A section not named in any list below runs in the LAST shard, so every section runs exactly once
# (the self-test proves it). SMOKE_SHARD empty or 0 = not sharded (a targeted run, or the whole suite in one job).
# Shard 1 starts its update test from Hobbies Test 228, the Phase 3 build (D164: proves the direct Phase 3 -> 4 update).
# Lists balanced by the measured section times (master-kit/reports/P4-17a_sharding.md; six shards since D435,
# master-kit/reports/P5-15_prep.md: about 96 minutes of sections no longer fit three 33-minute jobs; seven since D714,
# master-kit/reports/P6-12b.md: about 141 minutes at the Phase 6 end, the proof sections still carry unique renderer
# stress checks, so none is retired; each shard ~20-21 min of sections). smoke.yml reads
# the shard count from here (--matrix), so a rebalance or a new shard count needs no workflow change. Sections that share counters
# stay in one shard: P4-02's totals count the exact restore checks of B04a, B19, B20, B21 and B04b (SMOKE_SHARD_TOGETHER).
# D876 (2026-12-23): eleven. The Phase 8 sections (W1, F1, P1, Mythic, big test) all fell into the last shard, which
# then ran past its 37-minute limit (run 51413361412); P1-SKIN alone needs ~20 minutes (run 51421988331). Shard 8 takes
# the Wave 1 and F1 checks, 9 P1-SKIN, 10 the other P1 checks, the last shard Mythic, the big test and new sections.
SMOKE_SHARDS=11
SMOKE_SHARD_1="B03a B03b B04a B17 B18 B19 B20 B21 B22 B23 B24 B25 B04b B05a P4-02 Screenshots P6-03 P5-06b P7-08p SEASON0 MEDIA-A MEDIA-B MEDIA-C P7-04 P7-06"
SMOKE_SHARD_2="P4-03 P4-04 P4-05 P4-07 P4-09b B12-B14 B15-B16 P4-10 P4-14b P4-13b P5-02b P5-06a P5-09 P5-PIC P7-03 P6-02b P6-02a"
SMOKE_SHARD_3="P4-15 P5-03a P5-05a P5-11 P5-12 P6-05p P6-10 P7-02 P7-09 SIGNIN"
SMOKE_SHARD_4="P4-11 P4-12b P4-17 P4-SAFE P5-02a P5-02c P5-04a P6-04p P6-06p P6-07p P7-01"
SMOKE_SHARD_5="P4-10m P4-13 P4-16 P5-01 P5-02n P5-03b P5-04b P5-07a P5-PAID P5-PAIDIMP P6-02p CARDART P5-PICB2"
SMOKE_SHARD_6="P4-12 P4-15b P5-08a P5-08p P5-10 P6-01p P6-01a P6-01a2 P6-04a P6-04a2 P6-01bs P6-01b"
SMOKE_SHARD_7="P7-07 P6-11 P6-05 P6-06 P5-14 P5-14b P6-08p P6-08 P6-09 P6-12 P7-09F P7-09M"
SMOKE_SHARD_8="W1-HOME W1-B1A W1-SANCT W1-B1B F1-SKIN"
SMOKE_SHARD_9="P1-SKIN"
SMOKE_SHARD_10="P1-LOOK P1-ORBITC"
SMOKE_SHARD_TOGETHER="B04a B19 B20 B21 B04b P4-02"
SMOKE_BASELINE_SHARD=1
SMOKE_BASELINE_TAG=hobbies-test-228

SMOKE_SCRIPT=${SMOKE_SCRIPT:-$(dirname "${BASH_SOURCE[0]}")/smoke.sh}
# Each section is its own file, NNNN-<section>.sh, which smoke.sh sources in file-name order (smoke-sections/README.md).
SMOKE_SECTIONS_DIR=${SMOKE_SECTIONS_DIR:-$(dirname "${BASH_SOURCE[0]}")/smoke-sections}

# smoke_section_files: the section files, in the order smoke.sh runs them (the same glob as smoke.sh's loop).
smoke_section_files() { local f; for f in "$SMOKE_SECTIONS_DIR"/[0-9][0-9][0-9][0-9]-*.sh; do [ -f "$f" ] && printf '%s\n' "$f"; done; }

# The section names smoke.sh can skip or select, in order, read from the files (smoke_layout_check always reads afresh).
smoke_sections_scan() {
  local files; mapfile -t files < <(smoke_section_files)
  [ ${#files[@]} -gt 0 ] && grep -o -h '^if smoke_want "[^"]*"' "${files[@]}" | cut -d'"' -f2
}
# smoke_sections: the same list, read once per section folder (D870: the self-test asked for it about a thousand times,
# about 100 greps each, so the CI selector step took 3-5 minutes). The cache is tied to SMOKE_SECTIONS_DIR: a scratch
# folder (the layout self-test) is always read afresh. smoke_sections_load fills it in the calling shell (a $(...) can't).
smoke_sections_load() { SMOKE_SECTIONS_CACHE=$(smoke_sections_scan); SMOKE_SECTIONS_CACHE_DIR=$SMOKE_SECTIONS_DIR; }
smoke_sections() {
  if [ "${SMOKE_SECTIONS_CACHE_DIR-}" = "$SMOKE_SECTIONS_DIR" ]; then printf '%s\n' "$SMOKE_SECTIONS_CACHE"; else smoke_sections_scan; fi
}

# smoke_layout_check: every section file holds exactly one section, named like the file; no section is named twice;
# smoke.sh itself holds none (a section written there would run but could never be selected); Screenshots runs last.
smoke_layout_check() {
  local f base n names bad=0
  [ -n "$(smoke_section_files)" ] || { echo "SMOKE LAYOUT ERROR: no section files in $SMOKE_SECTIONS_DIR"; return 2; }
  for f in "$SMOKE_SECTIONS_DIR"/*.sh; do
    case "$(basename "$f")" in [0-9][0-9][0-9][0-9]-*.sh) ;; *) echo "SMOKE LAYOUT ERROR: $f is not named NNNN-<section>.sh, so it would never run"; bad=1 ;; esac
  done
  # One grep over all files for the counts and one for the names (D870: four programs per file made it slow).
  local files line; mapfile -t files < <(smoke_section_files)
  local -A count=() named=()
  while IFS= read -r line; do count[${line%:*}]=${line##*:}; done < <(grep -c -H '^if smoke_want "' "${files[@]}")
  while IFS= read -r line; do f=${line#*:if smoke_want \"}; named[${line%%:if smoke_want *}]=${f%\"}; done \
    < <(grep -o -H '^if smoke_want "[^"]*"' "${files[@]}")
  for f in "${files[@]}"; do
    base=${f##*/}; base=${base%.sh}; n=${count[$f]:-0}
    [ "$n" = 1 ] || { echo "SMOKE LAYOUT ERROR: $f holds $n sections (exactly one expected)"; bad=1; continue; }
    [ "${named[$f]:-}" = "${base#*-}" ] || { echo "SMOKE LAYOUT ERROR: $f's section is not named ${base#*-}"; bad=1; }
    bash -n "$f" || { echo "SMOKE LAYOUT ERROR: $f is not valid bash"; bad=1; }
  done
  names=$(smoke_sections_scan | sort | uniq -d | tr '\n' ' ')
  [ -z "$names" ] || { echo "SMOKE LAYOUT ERROR: sections named twice: $names"; bad=1; }
  [ "$(grep -c '^if smoke_want "' "$SMOKE_SCRIPT")" = 0 ] || { echo "SMOKE LAYOUT ERROR: $SMOKE_SCRIPT holds a section; move it to its own file"; bad=1; }
  [ "$(smoke_sections_scan | tail -1)" = Screenshots ] || { echo "SMOKE LAYOUT ERROR: Screenshots must run last (9000-Screenshots.sh)"; bad=1; }
  return $((bad * 2))
}

# smoke_shard_list <n>: the sections named for shard n.
smoke_shard_list() { eval "printf '%s' \"\${SMOKE_SHARD_$1:-}\""; }

# smoke_shard_of <section>: the shard that runs it (an unlisted section runs in the last shard).
smoke_shard_of() {
  local n v
  for n in $(seq 1 "$SMOKE_SHARDS"); do
    v=SMOKE_SHARD_$n
    case " ${!v:-} " in *" $1 "*) echo "$n"; return 0 ;; esac
  done
  echo "$SMOKE_SHARDS"
}

# smoke_shard_check: the shard lists name only real sections, each once (a renamed section must never move silently).
smoke_shard_check() {
  local known name n seen="," bad=0
  known=",$(smoke_sections | tr '\n' ',')"
  for n in $(seq 1 "$SMOKE_SHARDS"); do
    for name in $(smoke_shard_list "$n"); do
      case "$known" in *",$name,"*) ;; *) echo "SMOKE SHARD ERROR: shard $n names '$name', which is not a section of smoke.sh"; bad=1 ;; esac
      case "$seen" in *",$name,"*) echo "SMOKE SHARD ERROR: '$name' is named in more than one shard"; bad=1 ;; esac
      seen="$seen$name,"
    done
  done
  return $((bad * 2))
}

# smoke_select "<commit message>": sets SMOKE_MODE (full|targeted) and SMOKE_ONLY (",A,B,"). Returns 2 on a bad list.
# Reads SMOKE_SHARD (0/empty = not sharded, else 1..SMOKE_SHARDS; only in a full run).
# D871: "|" splits a targeted list into parts that run as separate jobs side by side, each with the core set
# ("[smoke-only:F1-SKIN,P1-SKIN|MYTHIC]" = two jobs). SMOKE_PART picks one (1..SMOKE_PARTS); 0/empty = every part in
# this one job (a local run). Every name in every part is checked in every job, so a typo stops all of them.
smoke_select() {
  local msg=$1 list all name known seen="," p
  SMOKE_MODE=full; SMOKE_ONLY=; SMOKE_PARTS=1
  SMOKE_SHARD=${SMOKE_SHARD:-0}; SMOKE_PART=${SMOKE_PART:-0}
  case "$SMOKE_SHARD" in 0) ;; [1-9]|[1-9][0-9]) [ "$SMOKE_SHARD" -le "$SMOKE_SHARDS" ] || { echo "SMOKE SELECT ERROR: shard $SMOKE_SHARD of $SMOKE_SHARDS"; return 2; } ;;
    *) echo "SMOKE SELECT ERROR: bad shard '$SMOKE_SHARD'"; return 2 ;; esac
  case "$SMOKE_PART" in 0|[1-9]) ;; *) echo "SMOKE SELECT ERROR: bad part '$SMOKE_PART'"; return 2 ;; esac
  if [ -z "${SMOKE_LAYOUT_OK:-}" ]; then smoke_layout_check || return 2; SMOKE_LAYOUT_OK=1; smoke_sections_load; fi
  if [ "$SMOKE_SHARD" != 0 ]; then smoke_shard_check || return 2; fi
  all=$(printf '%s' "$msg" | grep -o '\[smoke-only:[^]]*\]' | head -1 | sed 's/^\[smoke-only://; s/\]$//' | tr -d ' ')
  if [ -z "$(printf '%s' "$msg" | grep -o '\[smoke-only:')" ]; then
    [ "$SMOKE_PART" != 0 ] && { echo "SMOKE SELECT ERROR: a full run has no parts (part $SMOKE_PART)"; return 2; }
    return 0
  fi
  [ "$SMOKE_SHARD" != 0 ] && { echo "SMOKE SELECT ERROR: a targeted run is never sharded (shard $SMOKE_SHARD)"; return 2; }
  [ -z "$all" ] && { echo "SMOKE SELECT ERROR: [smoke-only:] names no section"; return 2; }
  # Only a list with parts is checked for empty parts; a one-part list behaves exactly as before D871.
  case "$all" in *"|"*) case "|$all|" in *"||"*|*"|,"*|*",|"*) echo "SMOKE SELECT ERROR: an empty part in [smoke-only:$all]"; return 2 ;; esac ;; esac
  SMOKE_PARTS=$(( $(printf '%s' "$all" | tr -cd '|' | wc -c) + 1 ))
  [ "$SMOKE_PARTS" -le 9 ] || { echo "SMOKE SELECT ERROR: at most 9 parts"; return 2; }
  [ "$SMOKE_PART" -le "$SMOKE_PARTS" ] || { echo "SMOKE SELECT ERROR: part $SMOKE_PART of $SMOKE_PARTS"; return 2; }
  known=",$(smoke_sections | tr '\n' ',')"
  for name in $(printf '%s' "$all" | tr ',|' '  '); do
    case "$known" in *",$name,"*) ;; *) echo "SMOKE SELECT ERROR: unknown section '$name' (known: $(smoke_sections | tr '\n' ' '))"; return 2 ;; esac
    [ "$SMOKE_PARTS" -gt 1 ] && case "$seen" in *",$name,"*) echo "SMOKE SELECT ERROR: '$name' is named twice in a list with parts"; return 2 ;; esac
    seen="$seen$name,"
  done
  if [ "$SMOKE_PART" = 0 ]; then list=$(printf '%s' "$all" | tr '|' ',')
  else list=$(printf '%s' "$all" | cut -d'|' -f"$SMOKE_PART"); fi
  SMOKE_MODE=targeted; SMOKE_ONLY=",$list,"
  return 0
}

# smoke_jobs "<commit message>": the emulator jobs of a run as a JSON matrix include list (smoke.yml's plan job, D871):
# a full run = one job per shard; a targeted run = one job, or one per part. Nothing is printed for a bad list (exit 2).
smoke_jobs() {
  local n out=""
  SMOKE_SHARD=0 SMOKE_PART=0 smoke_select "$1" > /dev/null || return 2
  if [ "$SMOKE_MODE" = full ]; then
    for n in $(seq 1 "$SMOKE_SHARDS"); do out="$out{\"shard\":$n,\"part\":0,\"of\":$SMOKE_SHARDS},"; done
  elif [ "$SMOKE_PARTS" = 1 ]; then out='{"shard":0,"part":0,"of":1},'
  else
    for n in $(seq 1 "$SMOKE_PARTS"); do out="$out{\"shard\":0,\"part\":$n,\"of\":$SMOKE_PARTS},"; done
  fi
  echo "[${out%,}]"
}

# smoke_runs <section>: true when the section runs in this job (no output).
smoke_runs() {
  if [ "${SMOKE_MODE:-full}" = full ]; then
    [ "${SMOKE_SHARD:-0}" = 0 ] && return 0
    [ "$(smoke_shard_of "$1")" = "$SMOKE_SHARD" ]; return
  fi
  case "$SMOKE_ONLY" in *",$1,"*) return 0 ;; esac
  return 1
}

# smoke_want <section>: true when the section runs in this job; a skipped section is named in the log.
smoke_want() {
  smoke_runs "$1" && return 0
  if [ "${SMOKE_MODE:-full}" = full ]; then echo "SKIPPED (runs in shard $(smoke_shard_of "$1") of $SMOKE_SHARDS): section $1"
  else echo "SKIPPED (targeted run): section $1"; fi
  return 1
}

# smoke_shard_sections: the sections this shard runs, in smoke.sh order.
smoke_shard_sections() { local s; for s in $(smoke_sections); do smoke_runs "$s" && printf '%s ' "$s"; done; }

smoke_self_test() {
  local fails=0
  t() { if [ "$2" = "$3" ]; then echo "ok: $1"; else echo "FAILED self-test: $1 (got '$2', expected '$3')"; fails=$((fails + 1)); fi; }
  # The checks below set their own shard; the job's SMOKE_SHARD (CI sets 1..SMOKE_SHARDS) is put back at the end.
  local job_shard=${SMOKE_SHARD:-0} job_part=${SMOKE_PART:-0}; SMOKE_SHARD=0; SMOKE_PART=0
  t "smoke.sh has selectable sections" "$([ "$(smoke_sections | wc -l)" -ge 20 ] && echo yes)" "yes"
  smoke_layout_check; t "one file per section, named like it; Screenshots last; none left in smoke.sh" "$?" "0"
  t "the core sections are never selectable" "$(smoke_sections | grep -c -E '^(Hero|No|First|B02b)$')" "0"
  smoke_select "P4-07 fixes [smoke]"; t "no list = full run" "$SMOKE_MODE" "full"
  smoke_want B17 > /dev/null; t "full run wants every section" "$?" "0"
  smoke_select "x [smoke][smoke-only:P4-07,B17]"; t "list = targeted run" "$SMOKE_MODE/$SMOKE_ONLY" "targeted/,P4-07,B17,"
  smoke_want P4-07 > /dev/null; t "a named section runs" "$?" "0"
  smoke_want B18 > /dev/null; t "an unnamed section is skipped" "$?" "1"
  smoke_want P4-0 > /dev/null; t "no partial name match" "$?" "1"
  smoke_select "x [smoke-only:P4-07, B17] [smoke-from:hobbies-test-284]"; t "spaces are ignored" "$SMOKE_ONLY" ",P4-07,B17,"
  smoke_select "x [smoke-only:P4-7]" > /dev/null; t "an unknown name stops the run" "$?" "2"
  smoke_select "x [smoke-only:]" > /dev/null; t "an empty list stops the run" "$?" "2"
  smoke_select "docs: [smoke-only:<sections>] [smoke]" > /dev/null; t "a placeholder in the message stops the run (CI run 48417377623)" "$?" "2"
  # D164: the shards of a full run (six since D435, seven since D714).
  local sec n hits union="" missing="" twice="" grp runs_in=()
  smoke_shard_check > /dev/null; t "the shard lists name only real sections, each once" "$?" "0"
  # Each shard's selection once (D870: selecting again for every section and shard took minutes), then every section
  # is looked up in every shard's list of sections that run (smoke_runs, through smoke_shard_sections).
  for n in $(seq 1 "$SMOKE_SHARDS"); do
    SMOKE_SHARD=$n; smoke_select "x [smoke]" > /dev/null || missing="$missing shard-$n-refused"
    runs_in[n]=" $(smoke_shard_sections)"
  done
  for sec in $(smoke_sections); do
    hits=0
    for n in $(seq 1 "$SMOKE_SHARDS"); do
      case "${runs_in[n]}" in *" $sec "*) hits=$((hits + 1)); union="$union$sec " ;; esac
    done
    [ "$hits" = 0 ] && missing="$missing $sec"
    [ "$hits" -gt 1 ] && twice="$twice $sec"
  done
  t "union: no section is left out of the shards" "${missing:-none}" "none"
  t "union: no section runs in two shards" "${twice:-none}" "none"
  t "the cached section list is the files' list (D870)" "$(smoke_sections | tr '\n' ' ')" "$(smoke_sections_scan | tr '\n' ' ')"
  t "union: the shards together are exactly every section, in order" "$union" "$(smoke_sections | tr '\n' ' ')"
  for n in $(seq 1 "$SMOKE_SHARDS"); do
    SMOKE_SHARD=$n; smoke_select "x [smoke]" > /dev/null
    t "shard $n runs at least one section" "$([ -n "$(smoke_shard_sections)" ] && echo yes)" "yes"
  done
  grp=$(for sec in $SMOKE_SHARD_TOGETHER; do smoke_shard_of "$sec"; done | sort -u | wc -l)
  t "sections that share counters (P4-02 totals) are in one shard" "$grp" "1"
  t "an unlisted (new) section runs in the last shard" "$(smoke_shard_of ZZ-NEW)" "$SMOKE_SHARDS"
  local keep1=$SMOKE_SHARD_1; SMOKE_SHARD_1="$keep1 ZZ-10m"
  t "whole names only: ZZ-10 is not matched by ZZ-10m" "$(smoke_shard_of ZZ-10)" "$SMOKE_SHARDS"
  SMOKE_SHARD_1=$keep1
  SMOKE_SHARD=2; smoke_select "x [smoke]" > /dev/null
  t "a sharded full run is still FULL" "$SMOKE_MODE" "full"
  smoke_want B17 > /dev/null; t "shard 2 skips a shard-1 section" "$?" "1"
  smoke_want P4-03 > /dev/null; t "shard 2 runs its own section" "$?" "0"
  t "a skipped section names its shard" "$(smoke_want B17)" "SKIPPED (runs in shard 1 of $SMOKE_SHARDS): section B17"
  SMOKE_SHARD=0; smoke_select "x [smoke]" > /dev/null; smoke_want P4-13b > /dev/null; t "not sharded = every section" "$?" "0"
  SMOKE_SHARD=1; smoke_select "x [smoke][smoke-only:B17]" > /dev/null; t "a targeted run with a shard stops" "$?" "2"
  SMOKE_SHARD=$((SMOKE_SHARDS + 1)); smoke_select "x [smoke]" > /dev/null; t "a shard number past the last stops" "$?" "2"
  SMOKE_SHARD=x; smoke_select "x [smoke]" > /dev/null; t "a bad shard value stops" "$?" "2"
  local keep=$SMOKE_SHARD_2; SMOKE_SHARD_2="$keep P4-7"; SMOKE_SHARD=2; smoke_select "x [smoke]" > /dev/null
  t "a shard list with an unknown name stops" "$?" "2"
  SMOKE_SHARD_2="$keep B17"; smoke_shard_check > /dev/null; t "a section named in two shards stops" "$?" "2"
  SMOKE_SHARD_2=$keep
  # The one-file-per-section layout: a wrong file must stop the run (checked on a copy, in a scratch folder).
  local real_dir=$SMOKE_SECTIONS_DIR tmp; tmp=$(mktemp -d)
  cp "$real_dir"/*.sh "$tmp"/; SMOKE_SECTIONS_DIR=$tmp
  smoke_layout_check > /dev/null; t "layout: an exact copy passes" "$?" "0"
  printf 'if smoke_want "ZZ-A"; then\n:\nfi\n' > "$tmp/0995-ZZ-B.sh"
  smoke_layout_check > /dev/null; t "layout: a file whose section has another name stops" "$?" "2"
  printf 'if smoke_want "ZZ-B"; then\n:\nfi\nif smoke_want "ZZ-C"; then\n:\nfi\n' > "$tmp/0995-ZZ-B.sh"
  smoke_layout_check > /dev/null; t "layout: two sections in one file stops" "$?" "2"
  printf 'if smoke_want "ZZ-B"; then\n:\nfi\n' > "$tmp/9500-ZZ-B.sh"; rm -f "$tmp/0995-ZZ-B.sh"
  smoke_layout_check > /dev/null; t "layout: a section after Screenshots stops" "$?" "2"
  rm -f "$tmp/9500-ZZ-B.sh"; cp "$tmp/0040-B17.sh" "$tmp/ZZ-B.sh"
  smoke_layout_check > /dev/null; t "layout: a section file without its number stops" "$?" "2"
  rm -f "$tmp/ZZ-B.sh"; cp "$tmp/0040-B17.sh" "$tmp/0045-B17.sh"
  smoke_layout_check > /dev/null; t "layout: a section in two files stops" "$?" "2"
  rm -rf "$tmp"; SMOKE_SECTIONS_DIR=$real_dir
  # D871: a targeted list split into parts (separate jobs).
  SMOKE_SHARD=0; SMOKE_PART=0
  smoke_select "x [smoke-only:B17,P4-07|B18]" > /dev/null; t "parts: every part together when no part is picked" "$?/$SMOKE_PARTS/$SMOKE_ONLY" "0/2/,B17,P4-07,B18,"
  SMOKE_PART=1; smoke_select "x [smoke-only:B17,P4-07|B18]" > /dev/null; t "parts: part 1" "$SMOKE_ONLY" ",B17,P4-07,"
  smoke_want B18 > /dev/null; t "parts: part 1 skips part 2's section" "$?" "1"
  SMOKE_PART=2; smoke_select "x [smoke-only:B17,P4-07|B18]" > /dev/null; t "parts: part 2" "$SMOKE_ONLY" ",B18,"
  SMOKE_PART=3; smoke_select "x [smoke-only:B17|B18]" > /dev/null; t "parts: a part number past the last stops" "$?" "2"
  SMOKE_PART=2; smoke_select "x [smoke-only:B17|B18X]" > /dev/null; t "parts: an unknown name in another part stops every part" "$?" "2"
  SMOKE_PART=1; smoke_select "x [smoke-only:B17|B18X]" > /dev/null; t "parts: ... also part 1" "$?" "2"
  SMOKE_PART=0; smoke_select "x [smoke-only:B17||B18]" > /dev/null; t "parts: an empty part stops" "$?" "2"
  smoke_select "x [smoke-only:B17|]" > /dev/null; t "parts: an empty last part stops" "$?" "2"
  smoke_select "x [smoke-only:B17,|B18]" > /dev/null; t "parts: a dangling comma before | stops" "$?" "2"
  smoke_select "x [smoke-only:B17|B17]" > /dev/null; t "parts: a section in two parts stops" "$?" "2"
  smoke_select "x [smoke-only:B17,]" > /dev/null; t "parts: a one-part list with a trailing comma runs as before D871" "$?/$SMOKE_ONLY" "0/,B17,,"
  SMOKE_PART=1; smoke_select "x [smoke]" > /dev/null; t "parts: a full run with a part stops" "$?" "2"
  SMOKE_PART=x; smoke_select "x [smoke-only:B17]" > /dev/null; t "parts: a bad part value stops" "$?" "2"
  SMOKE_PART=0
  t "jobs: targeted, one part" "$(smoke_jobs "x [smoke-only:B17,B18]")" '[{"shard":0,"part":0,"of":1}]'
  t "jobs: targeted, two parts" "$(smoke_jobs "x [smoke-only:B17|B18]")" '[{"shard":0,"part":1,"of":2},{"shard":0,"part":2,"of":2}]'
  t "jobs: full run = every shard" "$(smoke_jobs "x [smoke]" | grep -o '"shard":[0-9]*' | wc -l)" "$SMOKE_SHARDS"
  smoke_jobs "x [smoke-only:NOPE]" > /dev/null; t "jobs: a bad list gives no jobs" "$?" "2"
  SMOKE_SHARD=$job_shard; SMOKE_PART=$job_part; smoke_select "" > /dev/null
  echo "smoke-select self-test failures: $fails"
  return $fails
}

if [ "${BASH_SOURCE[0]}" = "$0" ]; then
  [ "${1:-}" = "--self-test" ] && { smoke_self_test; exit $?; }
  # D435: the shard numbers as a JSON list for smoke.yml's matrix (e.g. [1,2,3,4,5,6]).
  [ "${1:-}" = "--matrix" ] && { echo "[$(seq -s, 1 "$SMOKE_SHARDS")]"; exit 0; }
  # D871: the jobs of this commit's run (smoke.yml's plan job).
  [ "${1:-}" = "--jobs" ] && { smoke_jobs "${HEAD_MSG:-}"; exit $?; }
  smoke_select "${HEAD_MSG:-}"; rc=$?; echo "SMOKE_MODE=$SMOKE_MODE SMOKE_ONLY=$SMOKE_ONLY SMOKE_SHARD=$SMOKE_SHARD SMOKE_PART=$SMOKE_PART of $SMOKE_PARTS"
  [ $rc = 0 ] && [ "$SMOKE_SHARD" != 0 ] && echo "Shard $SMOKE_SHARD of $SMOKE_SHARDS runs: $(smoke_shard_sections)"
  exit $rc
fi
