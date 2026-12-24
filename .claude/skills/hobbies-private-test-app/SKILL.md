---
name: hobbies-private-test-app
description: Use when making a private Hobbies Test APK for the owner's phone (private art, combined branches, phone download link), so every thread builds it the same way and it installs over the last one.
---

# Private Hobbies Test app (D1010)

A recipe, not a new rule. Root `CLAUDE.md` (rules 0, 3, 9, 16, 23, 27), `hobbies-privacy-guard` and the owner's
words win where they differ. A **private** test app is a Hobbies Test (debug) build made in the session with private
art that may never enter this public repository or CI. The usual CI build (`hobbies-test-<N>` release) stays the
evidence of record; the private APK is only for the owner's phone look.

## 0. Decide what goes in
- Start from your own branch head (or `origin/integration`). List every other branch the owner should see with it
  (the coordinator or the brief names them). Ask those threads for their head commit when they are still moving.
- Combine locally only: `git checkout -b local-combined-<N> <your head>`, then `git merge --no-edit origin/<branch>`
  per branch. **Never push this branch** to `enmaar/hobbies-app` (it would start CI and mix other threads' work).
- On a conflict: keep both sides' intent, note the file, and tell the owning thread (its PR will hit the same spot).
- Never change another thread's branch.

## 1. Build number
- The phone only installs a version that is **at least** the installed one, so take the highest of:
  the newest CI release (`gh api "repos/enmaar/hobbies-app/releases?per_page=1" --jq '.[0].tag_name'`),
  the newest build run (`gh api "repos/enmaar/hobbies-app/actions/workflows/build.yml/runs?per_page=1" --jq '.workflow_runs[0].run_number'` + 200)
  and the last private build in project memory, then add 1. Call it `N`.
- A later CI build may get the same number; that is fine (same test key, equal version installs).

## 2. Private art folder (outside the repo)
- Make it in `/tmp/private-art-<N>/`, never inside the repo working tree.
- Base: the previous private APK (its copy sits in `/mnt/project-files/`, path in project memory):
  `unzip -q <prev>.apk 'assets/*' -d /tmp/prev-<N>`, then keep only what the repository does not ship: delete
  `assets/dexopt/` and every file that also exists at the same path under `app/src/main/assets/` or
  `app/src/debug/assets/`. Move what is left (for example `skins/media_*`, `bossmotion/`) into the art folder.
- Add new private packs on top with their own scripts (for example `scripts/boss-motion-pack.py --out <dir>`),
  which check digests, sizes and counts.

## 3. Test and build
- Unit tests on the combined code: `VERSION_CODE=<N> ./gradlew testDebugUnitTest` (3–5 min). Never skip or weaken
  a test (rule 2). Run tests and the build as **separate** commands (the tool stops a command after 10 minutes).
- Build:
  `VERSION_CODE=<N> VERSION_NAME=1.0.<N> ./gradlew assembleDebug -Phobbies.smallTest=true -Phobbies.privateArt=/tmp/private-art-<N>`
  → `app/build/outputs/apk/debug/app-debug.apk`.
- Maven Central answering 429: add a script in `~/.gradle/init.d/` that points Maven Central to the
  Google mirror `https://maven-central.storage-download.googleapis.com/maven2`.

## 4. Check before handing it over (all must pass)
`BT=/opt/android-sdk/build-tools/35.0.0`
1. **Right app:** `$BT/aapt2 dump badging app-debug.apk | head -1` shows `package: name='com.hobbies.tracker.test'`
   and `versionCode='<N>'`. Never the real app's package, never the production key (rules 3, 9).
2. **Installs over the last one:** the SHA-256 line of `$BT/apksigner verify --print-certs` is the same for the new
   APK and the previous private APK (the test key, `app/hobbies-test.keystore`).
3. **Small enough for the phone:** at most **53 MB** (the largest that downloaded fine; 57 MB was refused).
   Bigger: check `smallTest` was on, then tell the owner. Never drop art or features silently to fit.
4. **Art is in:** `unzip -l` shows the private folders you meant to add.
5. **Nothing private in the public repo:** `git status` in `hobbies-app` shows no art, APK or private pack, and
   `python3 .claude/hooks/privacy_scan.py --range origin/integration..HEAD` is clean before any push.

## 5. Deliver
- Name: `Hobbies_Test_<N>_<Short_Topic>_PRIVATE.apk`.
- Copy it to `/mnt/project-files/phase8/<topic>/` (or the thread's folder there).
- Private download link: in the clone of the **private** `enmaar/Hobby-Tracker`, on this session's own
  `claude/…` branch started from its `main`, add the APK (`git rm` the private APK it replaces, if any), commit
  `Private Hobbies Test <N> (<topic>)`, push. Link:
  `https://github.com/enmaar/Hobby-Tracker/raw/<branch>/<file>.apk` (the owner is signed in on the phone).
  GitHub refuses files over 100 MB; releases can't be made from sessions.
- Message to the owner (short, action first): the link, the size, which build it replaces, what is inside
  (branches/fixes), and a tap-by-tap list of what to look at (D165). Under the owner's look-round rule, post it as
  soon as build and unit tests are green.
- Save to project memory: number, link, `/mnt/project-files` copy, the branches combined, and the art source,
  so the next thread can build on it.
