# Emulator smoke sections (D390)

`scripts/smoke.sh` runs the core set (installation, update, startup, +1, backup and restore), then sources every
file here in file-name order, then the B02b summary. One file per batch section, so parallel batches each add a
**new file** instead of editing the same lines of one long script.

- **Name:** `NNNN-<section>.sh`, where `<section>` is the name used in `[smoke-only:<section>]` and NNNN (4 digits)
  fixes the order. A new section takes a free number above the last batch section (below `9000-Screenshots.sh`,
  which always runs last). Two parallel batches picking the same number is harmless: the names sort them.
- **Content:** exactly one block, `if smoke_want "<section>"; then` … `fi`, as before the split. Helpers shared by
  several sections stay in `smoke.sh` (the block above "Hero tab"); state from earlier sections is visible as before
  (the files are sourced into the same shell).
- **Checks:** `bash scripts/smoke-select.sh --self-test` (also run by CI before the emulator) stops on a file with no
  or two sections, a section named unlike its file, a section in two files, a section written into `smoke.sh` itself,
  invalid bash, or anything after Screenshots. Shard lists (`smoke-select.sh`) still name sections, not files.
