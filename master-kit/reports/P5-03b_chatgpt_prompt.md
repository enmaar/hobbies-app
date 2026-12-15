You are reviewing batch P5-03b ("reward vault") of my Android hobby tracker app (Kotlin). Attached: P5-03b_report.md (what it does, evidence, deferrals) and P5-03b_diff.txt (the code diff). The batch changes the save format (backup format 19) and moves old data once.

Please check, with evidence from the diff:
1. Nothing earned can be lost or paid twice: the vault only tracks how rewards are shown; revealing never pays.
2. The one-time move of the old night stash and big-moment queue into the vault: only after a checked safety copy, exactly once, nothing dropped or duplicated (Vault.prepare / Vault.migrate, RpgStore.process).
3. Undo / redo: a taken-back reward's line becomes "revoked" and a redo reuses the same line.
4. Restore and recovery: older backups (format 1–18) restore exactly; a reveal from before a restore does nothing; the online profile row never carries the vault and a recovery keeps the phone's own vault (HeroBook.replaceFromCloud, Ledger.afterRestore).
5. Night and car: rewards wait and show later; nothing pops up while driving or at night.
6. Bounds: the caps and the 90-day fold never touch payment.

Give a score out of 10 and a short list of findings (severity, file, why, fix). Mark anything that is a data-loss, corruption, restore or update risk clearly.
