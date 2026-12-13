# P4-15b design: optional prayer reminders

Status: **APPROVED** = **D166** (owner card 2026-12-13 23:19 UTC, "Discreet + on time (recommended)": §2 discreet wording, §3 exact alarms). Short design, as D161 asked for P4-15b.
**Authorization record (C01):** owner "Yes start both" (project chat, 2026-12-13 23:15 UTC) to the coordinator's
suggestion "Prayer reminders (P4-15b) … can be built now"; parallel beside P4-17a (sharding tooling) and P5-01 (design
only) under D99 (max three, no shared persistence contract changed by two batches at once). Branch
`claude/project-thread-7q3q53` from `integration` `9fd3a78` (P4-15a #36 and P4-16 #39 integrated).
Kit files read (read-only, to `/tmp` only, hashes match `v1.1/MANIFEST.tsv`): `prompts/P4-15.md` ("optional reminders"),
`specs/AUDIT_CORRECTIVE_CONTRACTS.md` C09 (isolated background validation). Binding: D161 (+ its privacy rules), D159,
D162 (the 14-day test-switch pattern), D144, D145, D165; gates G09, G12 (C09 before background activation); rules 3, 10, 16, 24.

**Privacy (rule 16):** generic feature, for any user. No owner prayer choices, times or place in this file or the repository.

## 1. What it does
- **Off by default.** On the prayer screen, under the setup: "Reminders" with one switch per tracked prayer, or per
  combined group (a group gets one reminder at the group's start). Saved in the private box with the prayer settings.
- **When:** at the start of that prayer's own time (the same window the screen uses), optionally a few minutes later
  (0, 5, 10, 15 or 30 min, one setting for all). One reminder per prayer per day, never a second one.
- **Never guilt:** no reminder for a prayer already marked; a posted reminder disappears when the prayer is marked or
  its time ends (`setTimeoutAfter` to the window end); no "missed" text, follow-up, count or list; no reward or penalty
  for reminders.
- **Tap** opens the prayer screen. No action buttons (marking stays on the calm screen; no box write from a notification).
- **Calm (rule 10):** silent (no sound or vibration) during quiet hours 21:00–04:00 and while driving (`Fx.driving`);
  otherwise the channel's normal sound, which the owner can change in Android settings.

## 2. Privacy (D161 said nothing prayer-derived reaches notifications; this batch is the owner-approved exception)
- **Discreet wording (recommended):** title "A gentle reminder", text "Tap to open." No prayer name, time or count.
  Channel name "Personal reminders". `setLocalOnly(true)` (not mirrored to a watch), `VISIBILITY_SECRET` on the lock screen.
- **Named (alternative):** title "<Prayer> time" only when the phone is unlocked (`VISIBILITY_PRIVATE` with a neutral
  public version "Hobbies · reminder"); still local only.
- The alarm carries **no data** (no prayer key in the intent): at fire time the app re-reads the box and works out what is
  due. Nothing in logs, CrashLog, sync, widgets, the web, the connector or AI requests. Reminder settings live only in
  the box (an optional field of the prayer settings record; an older box restores with reminders off).

## 3. On time
- **Recommended:** exact alarms (`setExactAndAllowWhileIdle`) through `USE_EXACT_ALARM` (Android 13+, granted at install,
  no prompt; the app is side-loaded, so the Play policy on it does not apply) and `SCHEDULE_EXACT_ALARM` (max SDK 32,
  granted by default there). If exact alarms are not allowed, it falls back to a 10-minute window (`setWindow`; Android 12+ makes shorter windows 10 minutes anyway), later in deep sleep.
- **Alternative:** no new permission, a 5-minute window (`setWindow`), so a reminder can come a few minutes late (more in
  deep sleep).
- One alarm at a time (the next due reminder). Re-armed after: app start, a settings change, a mark or unmark, a box
  restore or delete, reboot / app update, time or time-zone change, and after each reminder fires. Turning reminders
  off (the kill switch) cancels the alarm and any shown reminder. Notification permission is asked when the first switch is turned on (Android 13+).

## 4. Hobbies Test (C09, rule 3)
- Hobbies Test runs no background reminders unless the owner turns on a **test switch** (confirmation dialog) that turns
  itself off after **14 days** (checked inside the receiver too), with the reminder switches as the kill switch and cleanup
  (alarm cancelled, notification removed). Same pattern as P4-16 (D162).
- Hobbies Test also gets a "Send a test reminder in 1 minute" button, so the phone test does not wait for a prayer time.
- Emulator: test hooks (no real waiting) for the schedule, skip-when-marked, dismissal, quiet/driving silence, test-switch
  expiry and restore re-arm, in smoke section `P4-15b`.

## 5. Acceptance criteria
| # | Criterion | Evidence |
|---|-----------|----------|
| 1 | `PrayerReminders.next()` gives the right next reminder: single and combined groups, delay, offsets, DST days, time-zone change, late evening past midnight, polar/no-times days (none), nothing switched on (none) | unit tests |
| 2 | No reminder for a marked prayer; a shown one is removed on mark and at window end; at most one per prayer per day (re-fire after reboot/time change does not repeat) | unit + smoke |
| 3 | Wording per the owner's choice; no prayer data in the intent, logs, CrashLog, sync, widget, web, connector | unit (text builder) + code review + smoke |
| 4 | Quiet hours and driving: posted silently | unit + smoke |
| 5 | Re-arm on start, settings, mark, restore/delete, boot/update, time/zone change; kill switch cancels everything | unit + smoke |
| 6 | Hobbies Test: nothing scheduled without the test switch; auto-off after 14 days in the receiver; cleanup | unit + smoke |
| 7 | Old box (no reminder field) restores with reminders off; a box with reminders read by P4-15a code is unharmed | unit |
| 8 | Real look, sound, lock screen and on-time arrival on the phone | owner phone test (D165, tap by tap) |

## 6. Label and review
LOW-RISK (D144: no new backup format, migration, signing or release). Two fresh internal reviewers (rule 19). No
sync, no ID scheme and no save-format version change (one optional field inside the box settings), so **no per-batch
ChatGPT review** unless the owner wants one. Targeted emulator run `[smoke][smoke-only:P4-15b]` with the core set.
Short owner phone test (D165).

## 7. Not in this batch
Reminders for fitness or any other habit (P7-02 rituals and reminders), notification action buttons, a "before the end"
nudge, adhan sounds, widgets, any server change.
