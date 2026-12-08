---
name: hobbies-privacy-guard
description: Use before committing, pushing or publishing anything in the public Hobbies repository (reports, fixtures, docs, screenshots, prompts, PR text) and before sending app data to any AI or outside service.
---

# Hobbies privacy guard

`enmaar/hobbies-app` is **public**. Anything pushed is visible to everyone and stays in history.

## Never in the repository (rules 0, 9, 16)
- Keys, passwords, tokens, keystores (only `app/hobbies-test.keystore` is allowed), service keys.
  The Supabase *anon* key in `cloud.properties` / `web/config.js` is public by design.
- Real saves, backups, `rpg_state.json`, exports, logs from the owner's phone.
- Original questionnaire answers, sensitive prompt wording, actual routines or times, private records.
- Screenshots (of the real app or the owner's devices) and identifying owner details (email, names, paths).
- Content of the private Drive kit beyond what a just-in-time prompt may copy (rule 17); private_sources never.
Habit features (prayer, fitness) and their generic code **may** be public.

## How to check
1. Before `git commit`, the safety lock runs `.claude/hooks/privacy_scan.py --staged` automatically
   (generic secret patterns + the owner's private term list, which lives outside the repo at
   `/mnt/project-files/private/hobbies-private-terms.txt`). A block means: remove the value, don't work around it.
2. For a whole branch before a PR: `python3 .claude/hooks/privacy_scan.py --range origin/integration..HEAD`.
3. For a report or file before adding it: `python3 .claude/hooks/privacy_scan.py --files <path>`.
4. Read new text yourself too: the scanner can't recognise routines, times or descriptions of the owner's life.
   When unsure, keep it in the project files (private), not the repo, and ask the owner.
5. Never print a matched secret in a report, log, commit or comment; refer to file and line only.

## Outside services and AI
- Send only what the task needs: media titles/progress and fictional identity. Never habit records, routines,
  questionnaire history or identifying details to any model or provider (C04, FQ05, G09).
- Paid providers only through the approved gateway and G07 envelope; paid tiers only where free tiers train on data.
- If something private was already pushed: stop, tell the owner at once (history rewrite and key rotation are
  owner decisions).
