package com.hobbies.tracker.backup

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.appScope
import com.hobbies.tracker.cloud
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import kotlinx.coroutines.async
import com.hobbies.tracker.data.QuickAddRules
import com.hobbies.tracker.data.QuickDest as B19Dest
import com.hobbies.tracker.data.Moment as B19Moment
import com.hobbies.tracker.data.MediaType as B19Type
import com.hobbies.tracker.data.Place as B19Place
import kotlinx.coroutines.launch
import java.io.File

/**
 * Hobbies Test only (B02b): lets the emulator smoke test make, restore and compare backups without tapping.
 *
 * Locked down:
 * - This file and its receiver exist only in the debug build (src/debug); the real app doesn't contain them (CI checks).
 * - The receiver requires android.permission.DUMP, which only the system and `adb shell` have; other apps can't call it.
 * - A file name must be a plain name of a file in Hobbies Test's own private folder: no paths, no other apps' files.
 *
 *   adb shell am broadcast -n com.hobbies.tracker.test/com.hobbies.tracker.backup.TestHookReceiver --es <extra> <value>
 *   test_backup_now 1 · test_restore_file <name> · test_fingerprint 1     → files/test_hook_result.txt
 *   test_create_hero MONK (like "Begin the adventure") · test_plus_one 1 (one +1 on the first title that is going, like the +1 button) · test_buy_freeze 1 (the shop's freeze)
 *   test_progress 1 (B04a: adds two test e-books in "Kobo reading" and runs the progress rules through the real app:
 *   +5%, a double tap, Undo twice, the same timer twice, Finish twice; see [progressScenario])
 *   B04b, with the isolated test server of the emulator check (files/test_cloud.json, see cloud/TestCloud.kt):
 *   test_sync now|status|replace|recover (sync now / only report / the two choices of the Online profile screen)
 *   test_notif_plus <opId> (the notification's +1 button: the same call as ActionReceiver.PLUS_ONE)
 *   test_log_time <opId> (the "log this drive" button: ActionReceiver.LOG_TIME, 20 minutes)
 *   test_timer_stop <start ms> (a session timer that started at <start> is stopped: Repository.stopTimer)
 *   B05a: test_security plant (an old-style RAWG key in the backed-up settings + an error text with made-up secrets)
 *   test_security check (after a restart: key moved, error text, phone status and a new backup hold no secret)
 *   B12–B14: test_ui get | set:key=value,… (lists with |) (look and Home preferences, as Settings saves them; also what sync would send)
 *   B14: test_bar get | set:key=value,… (the Continue bar's own choices, this phone only; "today" = today's date)
 *   B18: test_b18 run (Someday / Paused / Abandoned, favourites, queue reorder, search through the real app, see
 *        [b18Step]) | state (the B18 titles after a backup round trip)
 *   B19: test_b19 run (Quick add through the real repository: Up next, Now, Someday, duplicates in every place, a batch
 *        that is all or nothing, see [b19Step]) | live (the real link look-ups against the real services, no mocks)
 *        | count (titles, for the cancel checks) | state (the B19 titles after a backup round trip)
 *   B20: test_b20 run (lengths and the boss of a game through the real repository and reward round: a longer, a shorter
 *        and a cleared length never give HP back or pay a drop twice, see [b20Step]) | state (after a backup round trip)
 *   B21: test_b21 run (Caught up, replay runs and completion history through the real repository and reward round, see
 *        [b21Step]) | state (after a backup round trip)
 *   B22: test_b22 run (tags, mood/time ranking, night window, car, Library tag filter and the opt-out through the real
 *        repository and settings, see [b22Step]) | state (after a backup round trip)
 *   B23: test_b23 run (the scroll catcher's pop-up history, outcome, opt-out, driving, deletion and the card's plan
 *        through the real store, see [b23Step]) | state (pop-ups remembered, learning switch)
 *   B24: test_b24 run (honest weekly totals from a known +1, the recap text without "saved" claims, scrolling not
 *        measured without usage access, the next recap time, the phone-only weekly goal, see [b24Step]) | state (goal)
 *   B25: test_b25 run (release tracking with fake provider answers through the real checker and phone-only store: silent
 *        baseline, simulated releases, duplicate answer, moved date, offline, refused key, digest timing / quiet hours /
 *        driving, snooze, opt-out, caught-up title untouched, see [b25Step]) | state (enabled, titles, notified, pending)
 *   P4-02: test_restore_file now also prints EXACT_* (the save read inside the restore guard, see [P402Hooks]) ·
 *        test_restore_settled 1 (the screen's clean-up, then the strict settled check) · test_legacy_room <fixture.json>
 *        (a synthetic Room v2 database migrated by the app's real migrations to v7, compared row by row) ·
 *        test_backup_checked 1 (closeout F02: settle, then source save == backup file, strictly)
 *   P4-10 (D148-D151): test_artlab get | decode | set:set=0|1,hp=0..100 (see P410Hooks)
 *   P4-12b (D159): test_p412b <commands> (private box, encrypted copies, recovery code, crash points; see P412bHooks)
 *   P4-15 (D161): test_p415 <commands> (prayer marks through the real habit store on the box; see P415Hooks)
 *   P4-17a (D164): test_p417 <commands> (the C06 vertical slice: +1, entitlement, picture job, offline view, backup/restore, reveal; see P417Hooks)
 *   P4-15b (D166): test_p415b <commands> (prayer reminders: alarm, discreet notification, test window; see P415bHooks)
 *   P5-01 (D170): test_p501 <commands> (the story rails: on, seed, finish, reconcile, backup, restore, get; see P501Hooks)
 *   P5-02b (D182): test_p502b <commands> (saved quests and raids, switch-over copy, swap/skip, goals, format 17; see P502bHooks)
 *   P5-02a (D178): test_p502a <commands> (the next reward bar on the real hero: home:on|off, pin:<key>, get; see P502aHooks)
 *   P5-04a (D191-D195): test_p504a <commands> (hero creator, identity, anchor, format 20; see P504aHooks)
 *   P5-14 (D229): test_p514 <commands> (craft, Undo, refusals, backup round trip; see P514Hooks)
 *   P5-14b (D475): test_p514b <commands> (card packs: hostile files, install, crash, update, drops, remove, backup; see P514bHooks)
 *   P7-07 (D282/D283/D461-D464): test_p707 get | setup | group:n | cycle:<slot> | set:<slot>:<look> | cap:<n> | drive:on|off | reset | wording (see P707Hooks)
 *   P5-05a (D200-D203): test_p505a <commands> (wardrobe, home Undo, evolution looks, format 21; see P505aHooks)
 *   P5-12/13 (D346): test_p512 <commands> (card book cabinet, spoilers, backup round trip; see P512Hooks)
 *   P5-11 (D225-D228): test_p511 <commands> (card migration: rollout with safety copy, records, pack, format 24; see P511Hooks)
 *   P5-08a (D215-D217): test_p508a <commands> (real companions, rollout, forms, scene, format 23; see P508aHooks)
 *   P5-09+10 (D218, D219, D224): test_p50910 <commands> (companion fall / wait / revival, memorial, expeditions; see P50910Hooks)
 *   P5-06a (D205-D208): test_p506a <commands> (encounters, catch-up win, new-season fight, format 22; see P506aHooks)
 *   P5-03b (D184, D187-D189): test_p503b <commands> (reward vault, one-time move, reveal, format 19; see P503bHooks)
 *   P5-03a (D184-D186): test_p503a <commands> (first win, combo, streak tier, format 18; see P503aHooks)
 *   P5-02c (D181): test_p502c <commands> (the local game master on the real hero: gm:on|off, get; see P502cHooks)
 *   P4-16 (D162): test_p416 <commands> (gym visits, rest weeks, the one-tap check and automatic stays on a synthetic sample spot; see P416Hooks)
 *   P4-14b (D158): test_p414b <commands> (favourite hobby, Cozy, safety copy, backup format 15; see P414bHooks)
 *   P4-13a (D154): test_p413 <commands> (generation queue on the free mock: plan, run, script:..., offline:..., cancel:..., get; see P413Hooks)
 *   P4-12a (D153): test_p412 <commands> (pictures in backups, new phone, exact restore, faults, crash points; see P412Hooks)
 *   P4-11 (D152): test_p411 <commands> (picture library: register, import, fault:..., die:..., free:..., verify, open_all; see P411Hooks)
 *   D990-D993: test_donecard sample:<FULL|CALM|STILL>[:found] | stop | close | state (the done card; see DoneCardHooks)
 *   P6-08p: test_p608p get | set:tab=...,demo=1|0,rows=N,filter=all|real|rpg,scroll=N,force=,still=,off= | page:N (the museum proof, read-only; see P608pHooks)
 *   P6-08: test_p608 get | set:tab=..,room=1,real=..,sort=..,family=..,stars=N,spoiler=1,query=..,export=1,scroll=N (museum, see P608Hooks)
 *   P6-07p: test_p607p get | set:view=SANCTUARY|GROUNDS|MEMORIAL,sky=..,size=N,painted=1,tour=1,style=..,query=..,family=..,state=..,stats=reset | walk:<x> | tap:<x> | probe (see P607pHooks)
 *   P6-06+07: test_p606 get | set:facts=save | set:on=..,finished=CAR:1+..,chapters=N | tap:<id> | home | view:SANCTUARY|GROUNDS|MEMORIAL (see P606Hooks)
 *   P6-06 proof: test_p606p reset | finish:<MOMENT> | kobo:on|off | story:on|off | tap:<id> | get (see P606pHooks)
 *   P6-12 (D711): test_p612 get | set:saver=on|off|auto (battery mode of the living scenes; see P612Hooks)
 *   Phase 6 audit F02: test_p6f02 run (fresh-restore number floors from every kept reference; see P6F02Hooks)
 *   P6-05 (village): test_p605 get | set:mode=MAP,crowd=N,motion=FULL,sky=dusk,facts=save,ach=a+b,kills=N,story=N,tier=N,preview=1 | walk:<x> | select:<id> | tap:<fx>,<fy> | probe (see P605Hooks)
 *   P6-05p (D255/D256): test_p605p get | set:sky=dusk,weather=PETALS,crowd=N,tour=1,companions=1,gate=1,tier=N,style=CINEMATIC | walk:<x> | probe (see P605pHooks)
 *   P6-10: test_p610 get | set:demo=1|0,year=YYYY,month=N,parts=…,welcome=1|0,breakdays=N (year in review; see P610Hooks)
 *   P7-02 proof: test_p702 <steps> (Rituals page: reset, load, sample, clock:, drive:, notify:, add:, idea:, fire, nottoday, get; see P702Hooks)
 *   Pop-up deal/swipe (D1000-D1002): test_popup run | card | card_deal | reset (see PopupDealHooks)
 *   P7-03: test_p703 target:<paste> | open:ok|failfirst|failall|missing[:<paste>] | pending (see P703Hooks)
 *   P6-04a: test_p604a on | off | get | get:awake | get:normal | get:silent (see P604aHooks)
 *   P6-04a save part: test_p604m get | v2 | failcopy | events | talk | keep | edit | del (memories; see P604a2Hooks)
 *   P6-04 proof: test_p604p get | set:temp=,role=,form=,moment= | react:… | ask:… | inject | character | bookmark | delete | copy | restore | restorenew (see P604pHooks)
 *   P6-01 proof: test_p601p get | reset | plan | write | finish | stage | level | week (see P601pHooks)
 *   P6-01a: test_p601a get | on | on:all | run | off (story engine on the real hero, in memory; see P601aHooks)
 *   P6-02/03 proof: test_p602p get | set:situation=…,still=1|0,start=1..3 | play:scene|reveal|manga|novel | close | reset | revoke (see P602pHooks)
 *   P6-03 (D252/D254): test_p603 pause|resume|clock:HH:MM|clock:real|drive:1|0|line:<1..4>|waitline|big:<kind>[:<RARITY>]|open|tap:next|all|later|done|revoke|settle|slow:<n>|clean|get (see P603Hooks)
 *   P6-02b (D426): test_p602b world|art|land|open:<n>:<novel|manga|watch>|cmd:<c>|close|drive:1|0|newphone|clean|get (see P602bHooks)
 *   P6-02a (D516): test_p602a tamper|fixture|open:<novel|manga|watch>|cmd:<c>|close|clean|get (same-scene reader; see P602aHooks)
 *   D375 paid picture preview: test_p5paid sample | tampered | boxed | clear | get (read only; see P5PaidHooks)
 *   D565-D567 sticker card pictures: test_cardart reset | import | tampered | fault:<point> (see CardArtHooks)
 *   P5-PICb2 paid text wire: test_picb2 reset | plan | check | run | nosave | script:<step> | kill | lose | redeliver | done (see PicB2Hooks)
 *   D385-D387 paid picture import: test_p5paidi reset | map | import | tampered | refresh | fault:<point> | restoreold | racerestore | ... (see P5PaidImportHooks)
 *   P5-08p (D217): test_p508p get | set:on=1|0,action=IDLE|WALK|SLEEP|JUMP|SIGNATURE,forms=3|4|5,form=N | evolve (see P508pHooks)
 *   P4-10m (D146): test_scene get | set:style=GENTLE|LIVELY|CINEMATIC|STILL,sky=dawn|day|dusk|night|now (see P410mHooks)
 *   P7-01 proof: test_p701 <steps> (Discover page: reset, load, refresh, offline, cat:, like, dislike:, clear, get; see P701Hooks)
 *   P7-08p: test_p708 <steps> (history import preview + export files: reset, fixture:, big, cancel, export, assets, get; see P708pHooks)
 *   P7-08: test_p708s <steps> (confirmed import on the real save: import:, stale, wake, finplus, undo, pack, get; see P708Hooks)
 *   P7-04a: test_p704a <steps> (hero contract, format gate and display row on the real hero: view, newer, bad, same; see P704aHooks)
 *   P7-06 C1: test_p706 rows (view v2 sections and today's row built from the real hero; see P706Hooks)
 *   P4-03: test_p403 run (Kobo on -> off -> on through the real repository and settings: archived, never a pick, Up next,
 *        Home card, widget row or suggestion; refusals; the switch wins; exact restore; no log, XP, gold or claim change,
 *        see [p403Step]) | state (switch, archived titles, after a backup round trip) | on | off (closeout F08)
 *   B17: test_b17 run (the completion flow through the real app, see [b17Step]) | state (recaps, shown, questions) | quote (the quote of the B17 boss)
 */
class TestHookReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) = TestHooks.handle(c, intent)
}

object TestHooks {
    private val plainName = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,80}\\.json$")

    /**
     * The hooks that share [handle]'s run, one per line, in the order they run (after test_ui, test_bar,
     * test_create_hero and test_plus_one; before the +1 actions, backups and restores). Several may be named in one
     * broadcast. A new hook is one more line here (or in [solo]) that calls its own XxxHooks file.
     */
    private val steps: List<Pair<String, suspend (Context, String, StringBuilder) -> Unit>> = listOf(
        "test_progress" to { app, _, out -> progressScenario(app, out) },
        "test_b17" to { app, arg, out -> b17Step(app, arg, out) },
        "test_b18" to { app, arg, out -> b18Step(app, arg, out) },
        "test_b19" to { app, arg, out -> b19Step(app, arg, out) },
        "test_b20" to { app, arg, out -> b20Step(app, arg, out) },
        "test_b21" to { app, arg, out -> b21Step(app, arg, out) },
        "test_b22" to { app, arg, out -> b22Step(app, arg, out) },
        "test_b23" to { app, arg, out -> b23Step(app, arg, out) },
        "test_b24" to { app, arg, out -> b24Step(app, arg, out) },
        "test_b25" to { app, arg, out -> b25Step(app, arg, out) },
        // P4-03 (D100-D104): the Kobo switch, archive and exact restore, and one eligibility rule everywhere.
        "test_p403" to { app, arg, out -> p403Step(app, arg, out) },
        // P4-04 (D111-D117): metadata matching, keys, ranking, the re-created card and future logs (see P404Hooks).
        "test_p404" to { app, arg, out -> P404Hooks.step(app, arg, out) },
        // P4-05 (D118-D123): release tracking reliability through the real checker and store (see P405Hooks).
        "test_p405" to { app, arg, out -> P405Hooks.step(app, arg, out) },
        // P4-06 (D126): new phone numbers stay in the phone band on the real database (see P406Hooks).
        "test_p406" to { app, arg, out -> P406Hooks.step(app, arg, out) },
        // P4-07 (D139-D143): the audit ledger through the real store, backup and restore (see P407Hooks).
        "test_p407" to { app, arg, out -> P407Hooks.step(app, arg, out) },
        // D146 free motion test (P4-10m): the living Hero scene's look and frame count (see P410mHooks).
        "test_scene" to { _, arg, out -> P410mHooks.step(arg, out) },
        // P5-08p (D217): the companion rig proof beside the hero (see P508pHooks).
        "test_p508p" to { _, arg, out -> P508pHooks.step(arg, out) },
        // P6-10: the year in review page (see P610Hooks).
        "test_p610" to { app, arg, out -> P610Hooks.step(app, arg, out) },
        // P7-02 proof: the Rituals page's controller (see P702Hooks).
        "test_p702" to { app, arg, out -> P702Hooks.step(app, arg, out) },
        // P6-02/P6-03 proof: the Cinematic proof page (see P602pHooks).
        "test_p602p" to { app, arg, out -> P602pHooks.step(app, arg, out) },
        // P6-01 proof: the Story engine proof page (see P601pHooks).
        "test_p601p" to { _, arg, out -> P601pHooks.step(arg, out) },
        // P6-04 proof: the Characters proof page (see P604pHooks).
        "test_p604p" to { _, arg, out -> P604pHooks.step(arg, out) },
        // D375: the paid picture preview page, read only (see P5PaidHooks).
        "test_p5paid" to { app, arg, out -> P5PaidHooks.step(app, arg, out) },
        // P7-03: "Open in Mihon" targets and fallbacks (see P703Hooks).
        "test_p703" to { app, arg, out -> P703Hooks.step(app, arg, out) },
        // P4-10 (D148-D151): the Art lab page and its bundled test pictures (see P410Hooks).
        "test_artlab" to { app, arg, out -> P410Hooks.step(app, arg, out) },
        // P4-11 (D152): the picture library through its real store and download path (see P411Hooks).
        "test_p411" to { app, arg, out -> P411Hooks.step(app, arg, out) },
        // P4-12a (D153): pictures in backups and exact restore (see P412Hooks).
        "test_p412" to { app, arg, out -> P412Hooks.step(app, arg, out) },
        // P4-13a (D154): the generation queue on the free in-app mock gateway (see P413Hooks).
        "test_p413" to { app, arg, out -> P413Hooks.step(app, arg, out) },
        // P4-14b (D157, D158): favourite hobby and the Cozy switch through the real store and backup (see P414bHooks).
        "test_p414b" to { app, arg, out -> P414bHooks.step(app, arg, out) },
        // P4-12b (D159): the private box, its encrypted copies and the recovery code (see P412bHooks).
        "test_p412b" to { app, arg, out -> P412bHooks.step(app, arg, out) },
        // P4-15 (D161): prayer marks and private XP through the real habit store (see P415Hooks).
        "test_p415" to { app, arg, out -> P415Hooks.step(app, arg, out) },
        // P4-16 (D162): gym visits through the real fitness store on the box (see P416Hooks).
        "test_p416" to { app, arg, out -> P416Hooks.step(app, arg, out) },
        // P4-17a (D164, C06): the Phase 4 vertical slice from a real +1 to the reveal (see P417Hooks).
        "test_p417" to { app, arg, out -> P417Hooks.step(app, arg, out) },
        // P4-15b (D166): prayer reminders through the real alarm code and notification (see P415bHooks).
        "test_p415b" to { app, arg, out -> P415bHooks.step(app, arg, out) },
        // P5-01 (D170): the story rails on the device (see P501Hooks).
        "test_p501" to { app, arg, out -> P501Hooks.step(app, arg, out) },
        // P5-02a (D178): the next reward bar on the real hero and settings (see P502aHooks).
        "test_p502a" to { app, arg, out -> P502aHooks.step(app, arg, out) },
        // P5-02b (D182): saved quests, raids and goals on the device (see P502bHooks).
        "test_p502b" to { app, arg, out -> P502bHooks.step(app, arg, out) },
        // P5-02c (D181): the local game master on the real hero (see P502cHooks).
        "test_p502c" to { app, arg, out -> P502cHooks.step(app, arg, out) },
        // P5-03a (D184): first win, combo and streak tier on the device (see P503aHooks).
        "test_p503a" to { app, arg, out -> P503aHooks.step(app, arg, out) },
        "test_p503b" to { app, arg, out -> P503bHooks.step(app, arg, out) },
        // P5-04a (D191-D195): the hero creator on the device (see P504aHooks).
        "test_p504a" to { app, arg, out -> P504aHooks.step(app, arg, out) },
        // P5-05a (D200-D203): the wardrobe on the device (see P505aHooks).
        "test_p505a" to { app, arg, out -> P505aHooks.step(app, arg, out) },
        // P5-06a (D205-D208): encounters on the device (see P506aHooks).
        "test_p506a" to { app, arg, out -> P506aHooks.step(app, arg, out) },
        // P5-08a (D215-D217): real companions on the device (see P508aHooks).
        "test_p508a" to { app, arg, out -> P508aHooks.step(app, arg, out) },
        "test_p50910" to { app, arg, out -> P50910Hooks.step(app, arg, out) },
        // P5-11 (D225-D228): the card migration on the device (see P511Hooks).
        "test_p511" to { app, arg, out -> P511Hooks.step(app, arg, out) },
        // P5-12/13 (D346): the card book's display writes (cabinet, spoilers) on the device (see P512Hooks).
        "test_p512" to { app, arg, out -> P512Hooks.step(app, arg, out) },
    )

    fun handle(c: Context, intent: Intent) {
        if (!BuildConfig.IS_TEST) return
        // P7-09a: its own entry, kept apart from the shared list below so parallel batches don't collide on it.
        intent.getStringExtra("test_p709")?.let { P709Hooks.run(c, it); return }
        intent.getStringExtra("test_p611")?.let { P611Hooks.run(c, it); return }
        // A hook of the [solo] list runs on its own path and nothing else in the broadcast runs (first one named wins).
        for ((extra, step) in solo) intent.getStringExtra(extra)?.let { soloHook(c.applicationContext, it, step); return }
        val backup = intent.getStringExtra("test_backup_now")
        val restore = intent.getStringExtra("test_restore_file")
        val fp = intent.getStringExtra("test_fingerprint")
        val plus = intent.getStringExtra("test_plus_one")
        val buy = intent.getStringExtra("test_buy_freeze")
        val create = intent.getStringExtra("test_create_hero")
        val sync = intent.getStringExtra("test_sync")
        val notifPlus = intent.getStringExtra("test_notif_plus")
        val logTime = intent.getStringExtra("test_log_time")
        val timerStop = intent.getStringExtra("test_timer_stop")
        val metaRace = intent.getStringExtra("test_meta_race")
        val security = intent.getStringExtra("test_security")
        val ui = intent.getStringExtra("test_ui")
        val bar = intent.getStringExtra("test_bar")
        // P4-02 (D98): the save after a restore settles the way the screen settles it, checked strictly (see P402Hooks).
        val restoreSettled = intent.getStringExtra("test_restore_settled")
        // P4-02 (AM-07): the direct Room v2 -> v7 migration of a synthetic production-schema database (see P402Hooks).
        val legacyRoom = intent.getStringExtra("test_legacy_room")
        // P4-02 closeout F02: settle, read the source save, back up, decode the file: source == file, strictly.
        val backupChecked = intent.getStringExtra("test_backup_checked")
        // The hooks of the [steps] list that this broadcast names, read now, run in the list's order below.
        val named = steps.mapNotNull { (extra, step) -> intent.getStringExtra(extra)?.let { step to it } }
        // P4-06: the cold-start number check skips the start-up wait (that is what it checks).
        val p406 = intent.getStringExtra("test_p406")
        if (named.isEmpty() &&
            backupChecked == null && restoreSettled == null && legacyRoom == null && bar == null && ui == null && security == null && backup == null && restore == null && fp == null && plus == null && buy == null && create == null && sync == null && notifPlus == null && logTime == null && timerStop == null && metaRace == null) return
        val app = c.applicationContext
        app.appScope.launch {
            val out = StringBuilder()
            // B04b closeout: the checks start only after the app's own start-up work (cover look-ups, rewards) has
            // finished, so a check compares what it did, not what start-up happened to do at the same moment.
            // P4-06 closeout: the cold-start number check runs at once (that is what it checks).
            if (p406 != "cold_insert") kotlinx.coroutines.withTimeoutOrNull(45_000) { (app as com.hobbies.tracker.HobbiesApp).startupDone.await() }
                ?: out.append((app as com.hobbies.tracker.HobbiesApp).startupStillRunning())
            runCatching {
                if (ui != null) {
                    // B12–B14: "set:<json>" saves look/Home preferences the way Settings does; every call reports them.
                    // "set:density=COMPACT,covers=false,momentOrder=BEDTIME|CAR" (no quotes, so adb passes it as is).
                    if (ui.startsWith("set:")) {
                        val obj = kotlinx.serialization.json.buildJsonObject {
                            ui.removePrefix("set:").split(',').filter { '=' in it }.forEach { kv ->
                                val (k, v) = kv.split('=', limit = 2)
                                when {
                                    v == "true" || v == "false" -> put(k, kotlinx.serialization.json.JsonPrimitive(v == "true"))
                                    '|' in v || k in setOf("momentOrder", "hidden", "barScreens") ->
                                        put(k, kotlinx.serialization.json.JsonArray(v.split('|').filter { it.isNotEmpty() }.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                                    else -> put(k, kotlinx.serialization.json.JsonPrimitive(v))
                                }
                            }
                        }
                        app.repo.prefs.setUi(com.hobbies.tracker.data.UiPrefs.fromJson(obj) ?: com.hobbies.tracker.data.UiPrefs())
                    }
                    out.append("UI=").append(app.repo.prefs.uiText()).append('\n')
                    // B15 review: the break (pause) state, so a check can prove a dialog changed nothing.
                    out.append("PAUSED=").append(app.repo.prefs.get().pausedSince.ifEmpty { "none" }).append('\n')
                    // What the online profile would get (the prefs row's "ui.*" fields), read back the way another phone reads it.
                    val sent = com.hobbies.tracker.cloud.AndroidLocalSave.prefsJson(app.repo.prefs.get())
                    out.append("UI_SYNC=").append(com.hobbies.tracker.data.UiPrefs.encode(com.hobbies.tracker.data.UiPrefs.fromSyncFields(sent, com.hobbies.tracker.data.UiPrefs()))).append('\n')
                    out.append("UI_SYNC_FIELDS=").append(sent.keys.count { it.startsWith("ui.") }).append(if (sent.containsKey("ui")) " +nested" else "").append('\n')
                }
                if (bar != null) {
                    if (bar.startsWith("set:")) {
                        val kv = bar.removePrefix("set:").split(',').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
                        val today = java.time.LocalDate.now().toString()
                        app.repo.prefs.updateBar {
                            com.hobbies.tracker.data.BarPrefs(
                                onHome = kv["onHome"]?.let { it == "true" } ?: true,
                                onHero = kv["onHero"]?.let { it == "true" } ?: true,
                                small = kv["small"]?.let { it == "true" } ?: false,
                                hiddenOn = kv["hiddenOn"]?.let { if (it == "today") today else it } ?: "",
                            )
                        }
                    }
                    out.append("BAR=").append(com.hobbies.tracker.data.BarPrefs.encode(app.repo.prefs.get().bar)).append('\n')
                    // The bar's choices must never reach the online profile or a backup.
                    out.append("BAR_SYNCED=").append(com.hobbies.tracker.cloud.AndroidLocalSave.prefsJson(app.repo.prefs.get()).toString().contains("hiddenOn")).append('\n')
                }
                if (create != null) {
                    // The same call as "Begin the adventure" on the class picker.
                    val cls = runCatching { com.hobbies.tracker.rpg.HeroClass.valueOf(create) }.getOrNull()
                    if (cls == null) out.append("CREATE=Refused: unknown class\n")
                    else { app.rpgStore.create(cls, "Test"); out.append("CREATE=").append(app.rpgStore.state.value.cls?.name ?: "none").append('\n') }
                }
                if (plus != null) {
                    // The same path as the +1 button: one progress step, then the reward round.
                    val item = app.repo.activeNow().minByOrNull { it.id }
                    val r = item?.let { app.repo.plusOne(it.id) }
                    runCatching { app.rpgStore.process() }
                    out.append("PLUS=").append(if (r != null) "ok" else "none").append('\n')
                    out.append("LOGS=").append(app.repo.snapshotNow().logs.size).append('\n')
                    if (sync == null) out.append("PENDING=").append(app.cloud.pendingNow()).append('\n')
                }
                for ((step, arg) in named) step(app, arg, out)
                if (notifPlus != null || logTime != null || timerStop != null) {
                    val item = app.repo.activeNow().minByOrNull { it.id }
                    if (item == null) out.append("ACTION=none\n")
                    else {
                        if (notifPlus != null) {
                            // (A refused duplicate still answers with the title, as the button shows it; so count the sessions.)
                            val n0 = app.repo.allLogsOnce().size
                            app.repo.addProgress(item.id, null, notifPlus)
                            out.append("NOTIF_PLUS=").append(if (app.repo.allLogsOnce().size > n0) "ok" else "refused").append('\n')
                        }
                        if (logTime != null) { app.repo.logTime(item.id, 20, logTime); out.append("LOG_TIME=sent\n") }
                        if (timerStop != null) {
                            app.repo.prefs.setTimer(item.id, timerStop.toLong())
                            out.append("TIMER_SAVED=").append(app.repo.stopTimer()).append('\n')
                        }
                        runCatching { app.rpgStore.process() }
                    }
                }
                if (metaRace != null) {
                    // B04b closeout: a cover look-up starts for a title, a backup is restored before it finishes, then the
                    // look-up's result arrives. It must not land on the restored save (same id, another save).
                    val before = app.repo.allItemsOnce().minByOrNull { it.id }
                    val gen = RestoreGuard.generation
                    val ok = if (plainName.matches(metaRace)) Backups.inspectFile(File(app.filesDir, metaRace)) as? Inspection.Ok else null
                    if (before == null || ok == null) out.append("META_RACE=not run\n")
                    else {
                        // P4-02 (DEF-44): the restored save is read inside the restore guard, before the screen may tidy it.
                        val exactOut = StringBuilder()
                        out.append("RESTORE=").append(P402Hooks.restoreExact(app, ok.data, exactOut).javaClass.simpleName).append('\n')
                        out.append(exactOut)
                        val restored = exactOut.lineSequence().firstOrNull { it.startsWith("EXACT_FINGERPRINT=") }?.substringAfter('=') ?: "none"
                        val wrote = app.repo.applyLookup(before, gen, com.hobbies.tracker.net.MetaResult(title = "Looked up", source = "test",
                            coverUrl = "https://example.invalid/cover.jpg", description = "from a look-up that started before the restore"))
                        out.append("META_RACE=").append(if (wrote) "applied" else "refused").append('\n')
                        out.append("RESTORED_FINGERPRINT=").append(restored).append('\n')
                        out.append("AFTER_LOOKUP_FINGERPRINT=").append(fingerprintNow(app)).append('\n')
                        // P4-02: after the refused look-up, the save may differ from the restored one only as the screen's rules allow.
                        P402Hooks.settled(app, out)
                    }
                }
                if (security != null) securityStep(app, security, out)
                if (sync != null) syncStep(app, sync, out)
                if (buy != null) out.append("BUY=").append(app.rpgStore.buyFreeze().javaClass.simpleName).append('\n')
                if (backup != null) {
                    out.append("BACKUP=").append(if (Backups.backupNow(app).isSuccess) "ok" else "failed").append('\n')
                    // The save right after the backup (what the backup holds, unless something changed it in between).
                    out.append("BACKUP_FINGERPRINT=").append(fingerprintNow(app)).append('\n')
                    // B21 acceptance: the hero field by field (test-only diagnostics, see heroFields).
                    out.append("HERO_FIELDS=").append(heroFields(app)).append('\n')
                    // And what the newest daily backup file itself holds.
                    val f = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
                    val i = f?.let { Backups.inspectFile(it) }
                    if (i is Inspection.Ok) out.append("BACKUP_FILE_FINGERPRINT=").append(BackupFormat.fingerprint(
                        i.data.items, i.data.logs, i.data.rpg?.let { BackupFormat.decodeHero(it) }, i.data.settings)).append('\n')
                    out.append("PARTS=").append(partsNow(app)).append('\n')
                }
                if (restore != null) {
                    if (!plainName.matches(restore)) {
                        out.append("RESTORE=Refused: not a plain file name\n")
                    } else {
                        when (val i = Backups.inspectFile(File(app.filesDir, restore))) {
                            is Inspection.Problem -> out.append("RESTORE=Rejected: ").append(i.reason).append('\n')
                            // P4-02 (DEF-44): EXACT_* = the save as committed, read inside the restore guard (see P402Hooks).
                            is Inspection.Ok -> {
                                val exactOut = StringBuilder()
                                out.append("RESTORE=").append(P402Hooks.restoreExact(app, i.data, exactOut).javaClass.simpleName).append('\n')
                                out.append(exactOut)
                            }
                        }
                    }
                }
                if (backupChecked != null) P402Hooks.backupChecked(app, out)
                if (restoreSettled != null) P402Hooks.settled(app, out)
                if (legacyRoom != null) {
                    if (!plainName.matches(legacyRoom)) out.append("LEGACY=Refused: not a plain file name\n")
                    else P402Hooks.legacyRoom(app, legacyRoom, out)
                }
                if (fp != null || restore != null) {
                    out.append("FINGERPRINT=").append(fingerprintNow(app)).append('\n')
                    out.append("HERO_FIELDS=").append(heroFields(app)).append('\n')
                    out.append("PARTS=").append(partsNow(app)).append('\n')
                }
                out.append("HOLD=").append(app.repo.prefs.get().cloudHoldSince > 0).append('\n')
                if (sync != null || notifPlus != null || logTime != null || timerStop != null) {
                    val a = app.repo.activeNow().minByOrNull { it.id }
                    out.append("LOGS=").append(app.repo.snapshotNow().logs.size).append('\n')
                    if (sync == null) out.append("PENDING=").append(app.cloud.pendingNow()).append('\n')
                    out.append("TITLES=").append(app.repo.allNow().size).append('\n')
                    out.append("ITEM=").append(a?.id ?: -1).append('\n')
                    out.append("TITLE=").append(a?.title ?: "").append('\n')
                    out.append("PROGRESS=").append(a?.let { "${it.chapter}/${it.season}x${it.episode}/${it.percent}/${it.minutesLeft}/${it.hoursPlayed}" } ?: "").append('\n')
                }
            }.onFailure { out.append("ERROR=").append(it.javaClass.simpleName).append(' ').append(it.message).append('\n') }
            File(app.filesDir, "test_hook_result.txt").writeText(out.toString())
        }
    }

    /**
     * Hooks that run on their own path, one per line (P6-05p village, P7-07 widget lab, P6-06p regions, P6-07p sanctuary, P7-01 discover): [handle]'s
     * coroutine body is at the JVM method size limit, so a NEW hook goes here (or in [steps]), never as more code in
     * [handle]. Each one waits for start-up, runs alone and writes files/test_hook_result.txt, like [handle].
     */
    private val solo: List<Pair<String, suspend (Context, String, StringBuilder) -> Unit>> = listOf(
        "test_p605p" to { _, arg, out -> P605pHooks.step(arg, out) },
        // P6-05: the product village (see P605Hooks).
        "test_p605" to { app, arg, out -> P605Hooks.step(app, arg, out) },
        // P6-12 (D711): battery mode of the living scenes (see P612Hooks).
        "test_p612" to { app, arg, out -> P612Hooks.step(app, arg, out) },
        // Phase 6 audit F02: a deleted title's media records never pass to a new title after a fresh restore (see P6F02Hooks).
        "test_p6f02" to { app, arg, out -> P6F02Hooks.step(app, arg, out) },
        // P7-07 (D282/D283): the real widgets in the Widget lab (see P707Hooks).
        "test_p707" to { app, arg, out -> P707Hooks.step(app, arg, out) },
        "test_p606p" to { _, arg, out -> P606pHooks.step(arg, out) },
        // P6-06+07 (D411/D412): the village's Regions and Sanctuary views on the save (see P606Hooks).
        "test_p606" to { app, arg, out -> P606Hooks.step(app, arg, out) },
        "test_p607p" to { app, arg, out -> P607pHooks.step(app, arg, out) },
        // P6-08p proof: the museum, read-only (see P608pHooks).
        "test_p608p" to { _, arg, out -> P608pHooks.step(arg, out) },
        "test_p608" to { app, arg, out -> P608Hooks.step(app, arg, out) },
        // P6-08+09 save part: collection rewards, marks, opt-out and format 29 on the real hero (see P609Hooks).
        "test_p609" to { app, arg, out -> P609Hooks.step(app, arg, out) },
        // P7-01 proof: the Discover page's controller, store and free sources (see P701Hooks).
        "test_p701" to { app, arg, out -> P701Hooks.step(app, arg, out) },
        // P6-01a (save-free): the story engine on the real hero, in memory (see P601aHooks).
        "test_p601a" to { app, arg, out -> P601aHooks.step(app, arg, out) },
        // P6-03 (D252/D254): the celebration reveal and big moments (see P603Hooks).
        "test_p603" to { app, arg, out -> P603Hooks.step(app, arg, out) },
        // P6-02b (D426): the story readers on a made-up story in memory (see P602bHooks).
        "test_p602b" to { app, arg, out -> P602bHooks.step(app, arg, out) },
        // P6-02a (D516): the same-scene reader prototype with the manga sample pack (see P602aHooks).
        "test_p602a" to { app, arg, out -> P602aHooks.step(app, arg, out) },
        // P5-14 (D229): crafting on the real hero, store and backup (see P514Hooks).
        "test_p514" to { app, arg, out -> P514Hooks.step(app, arg, out) },
        "test_p514b" to { app, arg, out -> P514bHooks.step(app, arg, out) },
        // P7-08p (D485): history import preview and the export files, synthetic fixtures only (see P708pHooks).
        "test_p708" to { app, arg, out -> P708pHooks.step(app, arg, out) },
        // P7-08 (D720-D724): the confirmed import, wake, undo and asset pack add on the real save (see P708Hooks).
        "test_p708s" to { app, arg, out -> P708Hooks.step(app, arg, out) },
        // D520: a season-0 series no longer stops the reward round (see SeasonZeroHooks).
        "test_season0" to { app, arg, out -> SeasonZeroHooks.step(app, arg, out) },
        // Media cards B (D571): fills the switched-off media shelves with made-up titles (see MediaCardsHooks).
        "test_mediacards" to { app, arg, out -> MediaCardsHooks.step(app, arg, out) },
        "test_mediaa" to { app, arg, out -> MediaAHooks.step(app, arg, out) },
        // Media cards C1 (D650-D655): the list pipeline on made-up mock answers and the mock picture pass (see MediaCHooks).
        "test_mediac" to { app, arg, out -> MediaCHooks.step(app, arg, out) },
        // P6-04a: characters talk on the real Hero screen (see P604aHooks).
        "test_p604a" to { app, arg, out -> P604aHooks.step(app, arg, out) },
        // P6-04a save part (D403): the characters' memories in story.db, backup format 28 (see P604a2Hooks).
        "test_p604m" to { app, arg, out -> P604a2Hooks.step(app, arg, out) },
        // D385-D387: the paid picture import on the real hero, library and stash (see P5PaidImportHooks).
        "test_p5paidi" to { app, arg, out -> P5PaidImportHooks.step(app, arg, out) },
        // P7-04a (D530-D533): the hero section contract, format gate and display row on the real hero (see P704aHooks).
        "test_p704a" to { app, arg, out -> P704aHooks.step(app, arg, out) },
        // P7-06 C1 (D606): both display rows built from the real hero (see P706Hooks).
        "test_p706" to { app, arg, out -> P706Hooks.step(app, arg, out) },
        // D565-D567: the sticker card pictures, a made-up pack through the real import (see CardArtHooks).
        "test_cardart" to { app, arg, out -> CardArtHooks.step(app, arg, out) },
        // P5-PICb2 (D660-D668): the paid text wire against the free mock, made-up titles (see PicB2Hooks).
        "test_picb2" to { app, arg, out -> PicB2Hooks.step(app, arg, out) },
        // P7-09 proper (D772): speed measurements on a large made-up library (see P709mHooks).
        "test_p709m" to { app, arg, out -> P709mHooks.step(app, arg, out) },
        // Phase 8 B1a Sanctuary (D788): a made-up manga with a real Ink Wyrm fight for the Home boss pictures (see P8HomeHooks).
        "test_p8home" to { app, arg, out -> P8HomeHooks.step(app, arg, out) },
        // Pop-up deal and swipe (D1000-D1002, see PopupDealHooks).
        "test_popup" to { app, arg, out -> PopupDealHooks.step(app, arg, out) },
        // Phase 8 F1 (D816): the skin switch and its safety check (see SkinHooks).
        "test_skin" to { app, arg, out -> SkinHooks.step(app, arg, out) },
        // D938: the private Blender pack, a made-up two-part pack through the real import (see BlenderPackHooks).
        "test_blenderpack" to { app, arg, out -> BlenderPackHooks.step(app, arg, out) },
        // D970: a noted trip to Mihon for the Quick pick, so the run checks "How far?" on the way back (see StartFirstHooks).
        "test_startfirst" to { app, arg, out -> StartFirstHooks.step(app, arg, out) },
        // Fresh-eyes idea 7 (D990-D993): the done card at the end of a timed session (see DoneCardHooks).
        "test_donecard" to { app, arg, out -> DoneCardHooks.step(app, arg, out) },
        // Fresh-eyes idea 8 (D980-D983): "Still into it?" on made-up titles (see QuietHooks).
        "test_quiet" to { app, arg, out -> QuietHooks.step(app, arg, out) },
        // Fresh-eyes idea 5 (D984-D987): the forgotten timer's quiet note and "Save about X" (see TimerNudgeHooks).
        "test_tnudge" to { app, arg, out -> TimerNudgeHooks.step(app, arg, out) },
    )

    private fun soloHook(app: Context, arg: String, step: suspend (Context, String, StringBuilder) -> Unit) {
        app.appScope.launch {
            val out = StringBuilder()
            kotlinx.coroutines.withTimeoutOrNull(45_000) { (app as com.hobbies.tracker.HobbiesApp).startupDone.await() }
                ?: out.append((app as com.hobbies.tracker.HobbiesApp).startupStillRunning())
            runCatching { step(app, arg, out) }
                .onFailure { out.append("ERROR=").append(it.javaClass.simpleName).append(' ').append(it.message).append('\n') }
            File(app.filesDir, "test_hook_result.txt").writeText(out.toString())
        }
    }

    // B05a: made-up secrets only (never real ones). They must end up nowhere outside the secrets store.
    private const val FAKE_KEY = "b05a-fake-rawg-KEY123"
    private const val FAKE_TOKEN = "b05aBearerTOKEN123456"
    private suspend fun securityStep(app: Context, step: String, out: StringBuilder) {
        val prefs = app.repo.prefs
        fun clean(text: String?) = if (text == null) "none" else if ("KEY123" in text || "TOKEN123" in text) "LEAK" else "clean"
        when (step) {
            "plant" -> {
                prefs.testPlantLegacyRawg(FAKE_KEY)
                com.hobbies.tracker.system.CrashLog.error(app, "b05a probe",
                    Exception("java.io.FileNotFoundException: https://api.rawg.io/api/games?key=$FAKE_KEY&search=x (Authorization: Bearer $FAKE_TOKEN)"))
                out.append("SECURITY=").append(if (prefs.testLegacyRawg() == FAKE_KEY) "planted" else "not planted").append('\n')
            }
            "check" -> {
                out.append("LEGACY_RAWG=").append(if (prefs.testLegacyRawg() == null) "gone" else "present").append('\n')
                out.append("SECRET_RAWG=").append(if (prefs.secrets.get().rawgKey == FAKE_KEY) "kept" else "missing").append('\n')
                out.append("LAST_ERROR=").append(clean(com.hobbies.tracker.system.CrashLog.lastError(app))).append('\n')
                out.append("STATUS=").append(clean(app.cloud.statusTextForTest())).append('\n')
                Backups.backupNow(app)
                val f = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
                out.append("BACKUP=").append(if (f == null) "none" else clean(f.readText())).append('\n')
            }
            else -> out.append("SECURITY=unknown step\n")
        }
    }


    /**
     * B04a: the same calls as the buttons (+1, Undo, the session timer's end, Finish) on two new test e-books.
     * Writes one line per result; the smoke script compares them with what the contract says.
     */
    private suspend fun progressScenario(app: Context, out: StringBuilder) {
        val repo = app.repo
        val stamp = System.currentTimeMillis()
        // P4-03 (D100): Kobo reading is off by default now; this older check uses Kobo, so it switches it on first.
        repo.setMomentOn(com.hobbies.tracker.data.Moment.KOBO, true)
        val book = repo.add("B04a Book $stamp", com.hobbies.tracker.data.MediaType.EBOOK, com.hobbies.tracker.data.Moment.KOBO)
        val next = repo.add("B04a Next $stamp", com.hobbies.tracker.data.MediaType.EBOOK, com.hobbies.tracker.data.Moment.KOBO)
        repo.makeActive(book)
        // "Next" goes to the front of Up next, before any other queued e-book.
        repo.moveToTop(next)
        suspend fun logsOf(id: Long) = repo.allLogsOnce().filter { it.itemId == id }
        // 1. One +5%: 5 units and 20 minutes (the Android reference the web and Claude now share).
        repo.plusOne(book)
        val l1 = logsOf(book)
        out.append("EBOOK_LOG=").append(l1.firstOrNull()?.let { "${it.kind}/${it.units.toInt()}/${it.minutes}" } ?: "none").append('\n')
        out.append("EBOOK_PERCENT=").append(repo.get(book)?.percent).append('\n')
        // 2. A double tap (two +1 within 600 ms) counts once.
        kotlinx.coroutines.delay(800)
        // Two taps 150 ms apart, as a real double tap arrives (the second while the first may still be saving).
        kotlinx.coroutines.coroutineScope {
            val first = async { repo.plusOne(book) }
            kotlinx.coroutines.delay(150)
            val second = async { repo.plusOne(book) }
            first.await(); second.await()
        }
        out.append("DOUBLE_TAP_LOGS=").append(logsOf(book).size).append('\n')
        out.append("AFTER_DOUBLE_PERCENT=").append(repo.get(book)?.percent).append('\n')
        // 3. Undo puts back the last +5% and its log; a second Undo does nothing.
        val u1 = repo.undoLast()
        val u2 = repo.undoLast()
        out.append("UNDO=").append(u1?.percent ?: "none").append('/').append(logsOf(book).size).append('\n')
        out.append("UNDO_AGAIN=").append(if (u2 == null) "nothing" else "undid").append('\n')
        // 3b. B04a closeout: a +1 right after Undo is a new tap, not a double tap.
        repo.plusOne(book)
        out.append("PLUS_AFTER_UNDO=").append(repo.get(book)?.percent).append('/').append(logsOf(book).size).append('\n')
        // 4. The session timer, stopped twice (notification + app): saved once, and only then cleared.
        repo.prefs.setTimer(book, System.currentTimeMillis() - 15 * 60_000L)
        val m1 = com.hobbies.tracker.system.Timer.stop(app); val m2 = com.hobbies.tracker.system.Timer.stop(app)
        out.append("TIMER_STOPS=").append(m1).append('/').append(m2).append('/').append(repo.prefs.get().timerItemId).append('\n')
        out.append("TIMER_LOGS=").append(logsOf(book).count { it.kind == "TIMER" }).append('/').append(logsOf(book).filter { it.kind == "TIMER" }.sumOf { it.minutes }).append('\n')
        // 5. Finish: one FINISH log; B17: the next title becomes the current pick in the same save (nothing is opened);
        //    twice = once.
        val s1 = repo.finish(book)
        val s2 = repo.finish(book)
        out.append("FINISH=").append(repo.get(book)?.status).append('/').append(logsOf(book).count { it.kind == "FINISH" }).append('\n')
        out.append("SUGGESTED=").append(if ((s1?.promoted ?: s1?.suggested)?.id == next) "next" else ((s1?.promoted ?: s1?.suggested)?.title ?: "none")).append('\n')
        out.append("FINISH_AGAIN=").append(if (s2 == null) "nothing" else "suggested").append('\n')
        out.append("NEXT_STATUS=").append(repo.get(next)?.status).append('\n')
        out.append("KOBO_ACTIVE=").append(repo.activeNow().count { it.moment == com.hobbies.tracker.data.Moment.KOBO }).append('\n')
        runCatching { app.rpgStore.process() }
        // Leave Kobo reading as it would be after the owner picks the next book.
        repo.makeActive(next)
    }

    /**
     * B17 on the device, through the same calls as the screens (Hobbies Test only):
     * run   - a Steam Deck boss with a queued title: finished at an exact earlier time (one FINISH log, the queued title is
     *         the new current pick in the same save, nothing opened), finished again (nothing), one recap queued, the boss
     *         reward claimed once and kept for that recap; a Bedtime show with a queued show (nothing promoted, recap waits
     *         for the next game day); rating, note and quote saved without touching the completion; a linked app reaching
     *         the last chapter asks once, and "Yes" finishes it at the time the app reported.
     * state - the saved recap inbox (for the restart check: nothing lost, nothing twice).
     * quote - the B17 boss's quote and status (after a backup round trip).
     */
    /**
     * B18 through the real repository (the same calls as the Library and title screens):
     * run   - old ON_HOLD titles read as Paused; Add to Someday never makes a current pick; one tap Someday → end of Up
     *         next and back; favourite on/off/on; abandoning the current pick keeps its progress and leaves no pick;
     *         a dragged queue order is saved; one current pick per moment everywhere; global search finds the test
     *         titles in several moments.
     * state - the B18 titles (after a backup and restore).
     */
    private suspend fun b19Step(app: Context, step: String, out: StringBuilder) {
        val repo = app.repo
        // ack = "Add it anyway" for the duplicates the library has right now (as the screen gives it, closeout F02).
        suspend fun save(title: String, type: B19Type, m: B19Moment, dest: B19Dest, ack: Boolean = false, meta: com.hobbies.tracker.net.MetaResult? = null) =
            QuickAddRules.Save(title, type, m, dest, meta, if (ack) QuickAddRules.duplicates(repo.allItemsOnce(), title, meta).map { it.id }.toSet() else emptySet())
        suspend fun mine() = repo.allItemsOnce().filter { it.title.startsWith("B19 ") }
        when (step) {
            "sync-add" -> {
                // Quick add saves through the normal library path, so the online profile gets it with the next sync.
                val t = "B19 Synced ${System.currentTimeMillis()}"
                val r = repo.quickAdd(listOf(save(t, B19Type.SERIES, B19Moment.BEDTIME, B19Dest.UP_NEXT)))
                out.append("SYNC_ADD=").append(if (r is com.hobbies.tracker.data.Repository.QuickResult.Added) "ok" else r.javaClass.simpleName).append('\n')
                out.append("SYNC_TITLE=").append(t).append('\n')
            }
            "count" -> {
                out.append("TITLES=").append(repo.allItemsOnce().size).append('\n')
                out.append("B19_TITLES=").append(mine().size).append('\n')
            }
            "run" -> {
                val stamp = System.currentTimeMillis()
                out.append("STAMP=").append(stamp).append('\n')
                // 1. Up next on a moment that has a current pick (Steam Deck gets one first if it has none).
                if (repo.activeNow().none { it.moment == B19Moment.DECK }) repo.quickAdd(listOf(save("B19 Deck pick $stamp", B19Type.GAME, B19Moment.DECK, B19Dest.NOW)))
                val pick = repo.activeNow().first { it.moment == B19Moment.DECK }
                val r1 = repo.quickAdd(listOf(save("B19 Steam game $stamp", B19Type.GAME, B19Moment.DECK, B19Dest.UP_NEXT,
                    meta = com.hobbies.tracker.net.MetaResult(title = "From Steam", source = "steam", externalId = "B19$stamp", coverUrl = "https://example.invalid/c.jpg"))))
                val up = (r1 as? com.hobbies.tracker.data.Repository.QuickResult.Added)?.ids?.firstOrNull()?.let { repo.get(it) }
                val q = repo.queued(B19Moment.DECK)
                out.append("UP_NEXT=").append(up?.place).append('/').append(if (q.lastOrNull()?.id == up?.id) "last" else "not last").append('\n')
                out.append("UP_NEXT_KEEPS_TITLE=").append(up?.title == "B19 Steam game $stamp" && up.source == "steam" && up.coverUrl != null).append('\n')
                out.append("UP_NEXT_PICK_KEPT=").append(repo.activeNow().first { it.moment == B19Moment.DECK }.id == pick.id).append('\n')
                // 2. Now: the new title is the pick; the old pick is the first of Up next with its progress untouched.
                repo.save(repo.get(pick.id)!!.copy(hoursPlayed = 3.5, percent = 12))
                val logs0 = repo.allLogsOnce().size
                val oldPick = repo.get(pick.id)!!
                val r2 = repo.quickAdd(listOf(save("B19 New pick $stamp", B19Type.GAME, B19Moment.DECK, B19Dest.NOW)))
                val now = (r2 as? com.hobbies.tracker.data.Repository.QuickResult.Added)?.ids?.firstOrNull()?.let { repo.get(it) }
                val old = repo.get(pick.id)
                out.append("NOW=").append(now?.place).append('/').append(repo.activeNow().count { it.moment == B19Moment.DECK }).append('\n')
                out.append("OLD_PICK=").append(old?.place).append('/').append(if (repo.queued(B19Moment.DECK).firstOrNull()?.id == pick.id) "first" else "not first").append('\n')
                out.append("OLD_PICK_PROGRESS_KEPT=").append(old?.hoursPlayed == oldPick.hoursPlayed && old?.percent == oldPick.percent && old?.startedAt == oldPick.startedAt).append('\n')
                out.append("NO_LOG_WRITTEN=").append(repo.allLogsOnce().size == logs0).append('\n')
                // 3. Someday: on the Someday shelf, never the pick (also on a moment with no pick).
                val carHadPick = repo.activeNow().any { it.moment == B19Moment.CAR }
                val r3 = repo.quickAdd(listOf(save("B19 Wish $stamp", B19Type.AUDIOBOOK, B19Moment.CAR, B19Dest.SOMEDAY)))
                val wish = (r3 as? com.hobbies.tracker.data.Repository.QuickResult.Added)?.ids?.firstOrNull()?.let { repo.get(it) }
                out.append("SOMEDAY=").append(wish?.place).append('/').append(wish?.status).append('\n')
                out.append("SOMEDAY_NOT_PICK=").append(repo.activeNow().any { it.moment == B19Moment.CAR } == carHadPick).append('\n')
                // 4. Duplicates are found in every place (Up next, Now, Someday, Paused, Abandoned, Finished) and across moments.
                val paused = repo.add("B19 Paused $stamp", B19Type.MANGA, B19Moment.QUICK); repo.moveTo(paused, B19Place.PAUSED)
                val dropped = repo.add("B19 Dropped $stamp", B19Type.MANGA, B19Moment.QUICK); repo.moveTo(dropped, B19Place.ABANDONED)
                // Finished 5 days ago (as an old finish: no Boss defeated recap that would cover the screen in later checks).
                val done = repo.add("B19 Done $stamp", B19Type.ANIME, B19Moment.BEDTIME, someday = true)
                repo.save(repo.get(done)!!.copy(status = com.hobbies.tracker.data.Status.FINISHED, shelf = "", finishedAt = stamp - 5 * 86_400_000L))
                val lib = repo.allItemsOnce()
                fun placeOf(t: String) = QuickAddRules.duplicates(lib, t, null).firstOrNull()?.place
                out.append("DUP_PLACES=").append(listOf("B19 Steam game $stamp", "B19 New pick $stamp", "B19 Wish $stamp", "B19 Paused $stamp", "B19 Dropped $stamp", "B19 Done $stamp").joinToString("/") { "${placeOf(it)}" }).append('\n')
                out.append("DUP_OTHER_MOMENT=").append(QuickAddRules.duplicates(lib, "b19 wish $stamp!", null).firstOrNull()?.moment).append('\n')
                out.append("DUP_SAME_SOURCE=").append(QuickAddRules.duplicates(lib, "A different name", com.hobbies.tracker.net.MetaResult(title = "x", source = "steam", externalId = "B19$stamp")).firstOrNull()?.sameSource).append('\n')
                // 5. A duplicate is never added silently: refused without "Add anyway", added as a separate title with it.
                val n0 = repo.allItemsOnce().size
                val r5 = repo.quickAdd(listOf(save("B19 Done $stamp", B19Type.ANIME, B19Moment.BEDTIME, B19Dest.UP_NEXT)))
                out.append("DUP_REFUSED=").append(if (r5 is com.hobbies.tracker.data.Repository.QuickResult.NewDuplicate && repo.allItemsOnce().size == n0) "refused" else "added").append('\n')
                val doneBefore = repo.get(done)
                val r6 = repo.quickAdd(listOf(save("B19 Done $stamp", B19Type.ANIME, B19Moment.BEDTIME, B19Dest.SOMEDAY, ack = true)))
                out.append("DUP_ANYWAY=").append(if (r6 is com.hobbies.tracker.data.Repository.QuickResult.Added && repo.allItemsOnce().size == n0 + 1) "added" else "not added").append('\n')
                out.append("DUP_ORIGINAL_UNCHANGED=").append(repo.get(done) == doneBefore).append('\n')
                // 6. Several titles: all saved together, or none when one of them has an unconfirmed duplicate.
                val n1 = repo.allItemsOnce().size
                val bad = repo.quickAdd(listOf(save("B19 Batch A $stamp", B19Type.MANGA, B19Moment.QUICK, B19Dest.UP_NEXT), save("B19 Paused $stamp", B19Type.MANGA, B19Moment.QUICK, B19Dest.UP_NEXT)))
                out.append("BATCH_ALL_OR_NOTHING=").append(if (bad is com.hobbies.tracker.data.Repository.QuickResult.NewDuplicate && repo.allItemsOnce().size == n1) "nothing saved" else "partly saved").append('\n')
                val good = repo.quickAdd(listOf(save("B19 Batch A $stamp", B19Type.MANGA, B19Moment.QUICK, B19Dest.UP_NEXT), save("B19 Batch B $stamp", B19Type.MANGA, B19Moment.QUICK, B19Dest.SOMEDAY), save("B19 Batch C $stamp", B19Type.SERIES, B19Moment.BEDTIME, B19Dest.UP_NEXT)))
                out.append("BATCH=").append((good as? com.hobbies.tracker.data.Repository.QuickResult.Added)?.ids?.size ?: 0).append('/').append(repo.allItemsOnce().size - n1).append('\n')
                out.append("ONE_PICK_PER_MOMENT=").append(repo.activeNow().groupBy { it.moment }.values.all { it.size == 1 }).append('\n')
                // 6b (closeout F02). "Add anyway" holds exactly the duplicates it was given for: a duplicate synced in after
                // the confirmation stops the save; nothing of the save is written. A repeat inside one save needs its own
                // confirmation; with it, both are saved.
                // (Own title, so the later "B19 Paused" share on the screen still shows exactly one duplicate.)
                repo.add("B19 Ack $stamp", B19Type.MANGA, B19Moment.QUICK)
                val acked = save("B19 Ack $stamp", B19Type.MANGA, B19Moment.QUICK, B19Dest.UP_NEXT, ack = true)
                repo.add("B19 Ack $stamp", B19Type.MANGA, B19Moment.QUICK) // arrives "from a sync" after the tick
                val n2 = repo.allItemsOnce().size
                val late = repo.quickAdd(listOf(save("B19 Batch D $stamp", B19Type.MANGA, B19Moment.QUICK, B19Dest.UP_NEXT), acked))
                out.append("ACK_STALE_REFUSED=").append(if (late is com.hobbies.tracker.data.Repository.QuickResult.NewDuplicate && repo.allItemsOnce().size == n2) "nothing saved" else "saved").append('\n')
                val rep1 = save("B19 Twice $stamp", B19Type.MANGA, B19Moment.QUICK, B19Dest.UP_NEXT)
                val noAck = repo.quickAdd(listOf(rep1, rep1))
                out.append("REPEAT_UNCONFIRMED=").append(if (noAck is com.hobbies.tracker.data.Repository.QuickResult.NewDuplicate && repo.allItemsOnce().size == n2) "nothing saved" else "saved").append('\n')
                val withAck = repo.quickAdd(listOf(rep1, rep1.copy(ackRepeat = true)))
                out.append("REPEAT_CONFIRMED=").append((withAck as? com.hobbies.tracker.data.Repository.QuickResult.Added)?.ids?.size ?: 0).append('/').append(repo.allItemsOnce().size - n2).append('\n')
                // 7. The shared-text reader on the device (the same code as the Share screen).
                val parsed = com.hobbies.tracker.net.ShareLinks.parse("Check out https://store.steampowered.com/app/1245620/ELDEN_RING/ and https://anilist.co/anime/21 and javascript:alert(1) and https://user:pw@evil.example/x")
                out.append("PARSE=").append(parsed.entries.joinToString("/") { it.link?.kind?.name ?: if (it.malformed) "BROKEN" else "TEXT" }).append('\n')
            }
            "live" -> {
                // Real services, real network: no mocked answers. Each line says what came back.
                // The same transport as the screen: the search by name runs on HttpFetch too (closeout F03).
                val lookup = com.hobbies.tracker.net.LinkLookup(search = { q, t -> com.hobbies.tracker.net.Metadata.search(q, t, "", net = com.hobbies.tracker.net.HttpFetch) })
                val cases = listOf(
                    "STEAM" to "https://store.steampowered.com/app/1245620/ELDEN_RING/",
                    "STEAM_SHORT" to "https://s.team/a/292030",
                    "ANILIST_ANIME" to "https://anilist.co/anime/21/ONE-PIECE/",
                    "ANILIST_MANGA" to "https://anilist.co/manga/30013/ONE-PIECE/",
                    "MAL" to "https://myanimelist.net/anime/5114/Fullmetal_Alchemist__Brotherhood",
                    "YOUTUBE" to "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    "YOUTUBE_SHORT" to "https://youtu.be/dQw4w9WgXcQ",
                    "GOODREADS" to "https://www.goodreads.com/book/show/2767052-the-hunger-games",
                    "IMDB" to "https://www.imdb.com/title/tt0944947/",
                    "STORE_GOG" to "https://www.gog.com/en/game/the_witcher_3_wild_hunt",
                    "STORE_KOBO" to "https://www.kobo.com/us/en/ebook/project-hail-mary",
                    "ANILIST_MISSING" to "https://anilist.co/anime/999999999",
                )
                // All at once (each with its own 20 s limit), so the hook answers in time.
                val lines = kotlinx.coroutines.coroutineScope {
                    cases.map { (name, url) ->
                        async {
                            val link = com.hobbies.tracker.net.ShareLinks.classify(url)
                            val info = link?.let { kotlinx.coroutines.withTimeoutOrNull(20_000) { lookup.lookup(it, null, it.type) } }
                            val line = when {
                                link == null -> "unreadable link"
                                info == null -> "timeout"
                                info.meta != null -> "found|${info.meta?.title}|${info.meta?.source}|${if (info.meta?.coverUrl != null) "cover" else "no cover"}"
                                info.offline -> "offline|${info.note}"
                                else -> "no data|${info.title}|${info.note}"
                            }
                            "LIVE_$name=" + line.replace('\n', ' ')
                        }
                    }.map { it.await() }
                }
                lines.forEach { out.append(it).append('\n') }
            }
            "state" -> {
                val m = mine()
                out.append("B19_TITLES=").append(m.size).append('\n')
                out.append("B19_SOMEDAY=").append(m.count { it.place == B19Place.SOMEDAY }).append('\n')
                out.append("ONE_PICK_PER_MOMENT=").append(repo.activeNow().groupBy { it.moment }.values.all { it.size == 1 }).append('\n')
            }
        }
    }

    private suspend fun b18Step(app: Context, step: String, out: StringBuilder) {
        val repo = app.repo
        suspend fun mine() = repo.allItemsOnce().filter { it.title.startsWith("B18 ") }
        when (step) {
            "run" -> {
                val before = repo.allItemsOnce()
                out.append("OLD_ON_HOLD_PAUSED=").append(before.filter { it.status == com.hobbies.tracker.data.Status.ON_HOLD && it.shelf == null }.all { it.place == com.hobbies.tracker.data.Place.PAUSED }).append('\n')
                val stamp = System.currentTimeMillis()
                // A moment with no current pick: a Someday title must still not become the pick.
                val wish = repo.add("B18 Wish $stamp", com.hobbies.tracker.data.MediaType.AUDIOBOOK, com.hobbies.tracker.data.Moment.CAR, someday = true)
                val w = repo.get(wish)
                out.append("SOMEDAY_ADD=").append(w?.place).append('/').append(w?.status).append('\n')
                val queueBefore = repo.queued(com.hobbies.tracker.data.Moment.CAR).map { it.id }
                repo.moveTo(wish, com.hobbies.tracker.data.Place.UP_NEXT)
                val q = repo.queued(com.hobbies.tracker.data.Moment.CAR)
                out.append("TO_UP_NEXT=").append(repo.get(wish)?.place).append('/').append(if (q.lastOrNull()?.id == wish) "last" else "not last").append('/').append(repo.get(wish)?.shelf == "").append('\n')
                out.append("QUEUE_KEPT=").append(q.map { it.id }.filter { it != wish } == queueBefore).append('\n')
                repo.moveTo(wish, com.hobbies.tracker.data.Place.SOMEDAY)
                out.append("BACK_TO_SOMEDAY=").append(repo.get(wish)?.place).append('\n')
                // B18 closeout F04: a Someday title takes no +1 and no new timer; F01: it stays Someday in another moment.
                val l0 = repo.allLogsOnce().size
                val p = repo.addProgress(wish, null)
                out.append("SOMEDAY_PLUS=").append(if (p == null && repo.allLogsOnce().size == l0) "refused" else "added").append('\n')
                out.append("SOMEDAY_TIMER=").append(if (com.hobbies.tracker.system.Timer.start(app, wish)) "started" else "refused").append('\n')
                repo.changeMoment(wish, com.hobbies.tracker.data.Moment.QUICK)
                val wq = repo.get(wish)
                out.append("SOMEDAY_MOMENT=").append(wq?.moment).append('/').append(wq?.place).append('\n')
                repo.changeMoment(wish, com.hobbies.tracker.data.Moment.CAR)
                repo.toggleFavorite(wish); val f1 = repo.get(wish)?.favorite
                repo.toggleFavorite(wish); val f2 = repo.get(wish)?.favorite
                repo.toggleFavorite(wish); val f3 = repo.get(wish)?.favorite
                out.append("FAVORITE=").append("$f1/$f2/$f3").append('\n')
                // Paused vs abandoned on a current pick (Big screen): progress stays, no pick is left behind.
                val boss = repo.add("B18 Dropped $stamp", com.hobbies.tracker.data.MediaType.GAME, com.hobbies.tracker.data.Moment.BIG_SCREEN)
                repo.makeActive(boss)
                repo.save(repo.get(boss)!!.copy(hoursPlayed = 7.5, percent = 30))
                val logs0 = repo.allLogsOnce().size
                repo.moveTo(boss, com.hobbies.tracker.data.Place.ABANDONED)
                val d = repo.get(boss)
                out.append("ABANDONED=").append(d?.place).append('/').append(d?.hoursPlayed).append('/').append(d?.percent).append('\n')
                out.append("ABANDON_NO_LOG=").append(repo.allLogsOnce().size == logs0).append('\n')
                out.append("BIG_ACTIVE_AFTER_ABANDON=").append(repo.activeNow().count { it.moment == com.hobbies.tracker.data.Moment.BIG_SCREEN }).append('\n')
                val l1 = repo.allLogsOnce().size
                out.append("ABANDONED_PLUS=").append(if (repo.addProgress(boss, null) == null && repo.allLogsOnce().size == l1) "refused" else "added").append('\n')
                repo.changeMoment(boss, com.hobbies.tracker.data.Moment.DECK)
                val bd = repo.get(boss)
                out.append("ABANDONED_MOMENT=").append(bd?.moment).append('/').append(bd?.place).append('/').append(bd?.hoursPlayed).append('\n')
                repo.changeMoment(boss, com.hobbies.tracker.data.Moment.BIG_SCREEN)
                val held = repo.add("B18 Paused $stamp", com.hobbies.tracker.data.MediaType.GAME, com.hobbies.tracker.data.Moment.BIG_SCREEN)
                repo.makeActive(held); repo.putOnHold(held)
                out.append("PAUSED=").append(repo.get(held)?.place).append('\n')
                repo.changeMoment(held, com.hobbies.tracker.data.Moment.DECK)
                out.append("PAUSED_MOMENT=").append(repo.get(held)?.moment).append('/').append(repo.get(held)?.place).append('\n')
                out.append("PAUSED_PLUS=").append(if (repo.addProgress(held, null) != null) "added" else "refused").append('\n')
                repo.changeMoment(held, com.hobbies.tracker.data.Moment.BIG_SCREEN)
                repo.moveTo(boss, com.hobbies.tracker.data.Place.NOW)
                out.append("ANOTHER_GO=").append(repo.get(boss)?.place).append('/').append(repo.activeNow().count { it.moment == com.hobbies.tracker.data.Moment.BIG_SCREEN }).append('\n')
                // Drag reorder of a queue (Kobo): three new titles in reverse order. (P4-03: Kobo switched on first.)
                repo.setMomentOn(com.hobbies.tracker.data.Moment.KOBO, true)
                val k = (1..3).map { repo.add("B18 Queue $it $stamp", com.hobbies.tracker.data.MediaType.EBOOK, com.hobbies.tracker.data.Moment.KOBO) }
                val kq = repo.queued(com.hobbies.tracker.data.Moment.KOBO).map { it.id }
                val wanted = kq.filter { it !in k } + k.reversed()
                repo.reorderQueue(com.hobbies.tracker.data.Moment.KOBO, wanted)
                out.append("REORDERED=").append(repo.queued(com.hobbies.tracker.data.Moment.KOBO).map { it.id } == wanted).append('\n')
                out.append("ONE_PICK_PER_MOMENT=").append(repo.activeNow().groupBy { it.moment }.values.all { it.size == 1 }).append('\n')
                val hits = com.hobbies.tracker.data.LibraryQuery.apply(repo.allItemsOnce(), com.hobbies.tracker.data.LibraryQuery.Filter(text = "b18 $stamp", moment = com.hobbies.tracker.data.Moment.QUICK))
                out.append("SEARCH=").append(hits.size).append('/').append(hits.map { it.moment }.distinct().size).append('\n')
            }
            "state" -> {
                val m = mine()
                out.append("SOMEDAY=").append(m.count { it.place == com.hobbies.tracker.data.Place.SOMEDAY }).append('\n')
                out.append("SOMEDAY_FAV=").append(m.firstOrNull { it.place == com.hobbies.tracker.data.Place.SOMEDAY }?.favorite).append('\n')
                out.append("ABANDONED_OR_NOW=").append(m.count { it.title.startsWith("B18 Dropped") && it.place == com.hobbies.tracker.data.Place.NOW }).append('\n')
                out.append("PAUSED=").append(m.count { it.place == com.hobbies.tracker.data.Place.PAUSED }).append('\n')
                out.append("ONE_PICK_PER_MOMENT=").append(repo.activeNow().groupBy { it.moment }.values.all { it.size == 1 }).append('\n')
            }
        }
    }

    /**
     * B20 (D63–D65) on the device: a game boss through the real repository and the real reward round. Its length changes
     * (longer, shorter, cleared); the boss's max HP stays, its HP never comes back, and no drop is paid twice. A title
     * without a length stays fully usable ("Length unknown", no date). "state" reads it all back after a restore.
     */
    private suspend fun b20Step(app: Context, step: String, out: StringBuilder) {
        val repo = app.repo
        val store = app.rpgStore
        suspend fun mine() = repo.allItemsOnce().firstOrNull { it.title.startsWith("B20 Boss ") }
        suspend fun bossOf(id: Long) = store.hero().bosses.firstOrNull { it.item.id == id }
        suspend fun round() { runCatching { store.process() } }
        fun drops(id: Long) = store.state.value.claimed.filter { it.startsWith("drop:$id:") }.toSet()
        when (step) {
            "run" -> {
                val now = System.currentTimeMillis()
                val id = repo.add("B20 Boss $now", com.hobbies.tracker.data.MediaType.GAME, com.hobbies.tracker.data.Moment.BIG_SCREEN)
                repo.makeActive(id)
                repo.save(repo.get(id)!!.copy(hoursPlayed = 3.0))
                round()
                val b0 = bossOf(id)
                out.append("ITEM=").append(id).append('\n')
                out.append("BOSS=").append(if (b0 != null) "yes" else "no").append('\n')
                out.append("RUN_SAVED=").append(store.state.value.stable.bosses.containsKey(id.toString())).append('\n')
                val d0 = drops(id)
                // Longer: the HP stays where it was (±1 for rounding), the max HP never changes.
                repo.setLength(id) { it.copy(length = com.hobbies.tracker.data.LengthEstimate.manual(600, now)) }
                round()
                val b1 = bossOf(id)
                val l = repo.get(id)?.length
                out.append("LENGTH_SAVED=").append(l?.minutes).append('/').append(l?.isManual).append('\n')
                out.append("LONGER_HP_KEPT=").append(b0 != null && b1 != null && kotlin.math.abs(b1.hp - b0.hp) <= 1).append('\n')
                out.append("MAX_HP_FIXED=").append(b1?.maxHp == b0?.maxHp).append('\n')
                // Shorter (2 h, below the 3 h already played; closeout F02): no jump forward, and later progress still hits.
                repo.setLength(id) { it.copy(length = com.hobbies.tracker.data.LengthEstimate.manual(120, now)) }
                round()
                val b2 = bossOf(id)
                out.append("SHORTER_NO_JUMP=").append(b1 != null && b2 != null && kotlin.math.abs(b2.hp - b1.hp) <= 1).append('\n')
                // Final closeout C02: shorter again (1 h): still no jump, and the boss keeps the work it really had.
                repo.setLength(id) { it.copy(length = com.hobbies.tracker.data.LengthEstimate.manual(60, now, it.length)) }
                round()
                val b2b = bossOf(id)
                out.append("SHORTER_AGAIN_NO_JUMP=").append(b2 != null && b2b != null && kotlin.math.abs(b2b.hp - b2.hp) <= 1).append('\n')
                // Real progress still moves it, by a normal hour (7 h of work were left), not a burst.
                repo.save(repo.get(id)!!.copy(hoursPlayed = 4.0))
                round()
                val b3 = bossOf(id)
                out.append("PROGRESS_HITS=").append(b2b != null && b3 != null && b3.hp < b2b.hp).append('\n')
                out.append("NO_BURST=").append(b2b != null && b3 != null && b3.hp > b2b.hp * 0.75).append('\n')
                // Cleared: the HP never comes back.
                repo.setLength(id) { it.copy(length = com.hobbies.tracker.data.LengthEstimate.CLEARED) }
                round()
                val b4 = bossOf(id)
                out.append("CLEARED_NO_HEAL=").append(b3 != null && b4 != null && b4.hp <= b3.hp + 1).append('\n')
                out.append("CLEARED_SAVED=").append(repo.get(id)?.length?.isSet == false).append('\n')
                val d4 = drops(id)
                out.append("DROPS_KEPT=").append(d4.containsAll(d0)).append('\n')
                out.append("DROPS_ONCE=").append(store.state.value.claimed.size == store.state.value.claimed.toSet().size).append('\n')
                // Leave a length of your own for the backup round trip.
                repo.setLength(id) { it.copy(length = com.hobbies.tracker.data.LengthEstimate.manual(600, now)) }
                round()
                out.append("HP_BEFORE_BACKUP=").append(bossOf(id)?.hp).append('\n')
                // A title with no length: fully usable, says "unknown", gives no date and no zero.
                val u = repo.add("B20 Unknown $now", com.hobbies.tracker.data.MediaType.MANGA, com.hobbies.tracker.data.Moment.QUICK)
                val ui = repo.get(u)!!
                val lines = com.hobbies.tracker.data.LengthText.of(ui, emptyList(), now)
                out.append("UNKNOWN=").append(com.hobbies.tracker.data.Durations.whole(ui.copy(totalChapters = null), now)?.whole?.minutes ?: "none").append('\n')
                out.append("NO_SESSIONS_DATE=").append(lines.finish ?: "none").append('\n')
                out.append("NO_SESSIONS_PACE=").append(com.hobbies.tracker.data.PaceRules.of(ui.copy(status = com.hobbies.tracker.data.Status.ACTIVE), emptyList(), now).state).append('\n')
                out.append("ONE_PICK_PER_MOMENT=").append(repo.activeNow().groupBy { it.moment }.values.all { it.size == 1 }).append('\n')
            }
            "state" -> {
                val i = mine()
                out.append("LENGTH_SAVED=").append(i?.length?.minutes).append('/').append(i?.length?.isManual).append('\n')
                out.append("RUN_SAVED=").append(i != null && store.state.value.stable.bosses.containsKey(i.id.toString())).append('\n')
                out.append("HP=").append(i?.let { bossOf(it.id)?.hp }).append('\n')
            }
        }
    }

    /**
     * B21 (D66–D70) on the device, through the real repository and reward round: an ongoing manga reaches the newest
     * chapter (Caught up, never a finish), more chapters out (badge, pick unchanged), Resume; a manga finished, rated and
     * reread (run 2, the first run's record kept, kill not paid again, XP not lower, own reward ids only for logged
     * progress); double/same-day replay refused; a correction withdraws a finish; a deleted title keeps its history.
     */
    private suspend fun b21Step(app: Context, step: String, out: StringBuilder) {
        val repo = app.repo
        val store = app.rpgStore
        suspend fun round() { runCatching { store.process() } }
        suspend fun named(prefix: String) = repo.allItemsOnce().firstOrNull { it.title.startsWith(prefix) }
        fun claimed() = store.state.value.claimed
        when (step) {
            "run" -> {
                val now = System.currentTimeMillis()
                val Q = com.hobbies.tracker.data.Moment.QUICK
                val M = com.hobbies.tracker.data.MediaType.MANGA
                // --- Caught up (D66)
                val og = repo.add("B21 Ongoing $now", M, Q)
                repo.makeActive(og)
                repo.save(repo.get(og)!!.copy(chapter = 4))
                repo.setLength(og) { it.copy(length = com.hobbies.tracker.data.LengthEstimate(0, null, null, "anilist", "LOW", now, ongoing = true, chapters = 5)) }
                val finishLogs0 = repo.allLogsOnce().count { it.itemId == og && it.kind == "FINISH" }
                val plus = repo.addProgress(og, null)
                round()
                out.append("CAUGHT_PROMPT=").append(plus?.caughtUp).append('\n')
                out.append("NOT_LOOKS_DONE=").append(plus?.reachedEnd == false).append('\n')
                out.append("NO_FINISH_LOG=").append(repo.allLogsOnce().count { it.itemId == og && it.kind == "FINISH" } == finishLogs0).append('\n')
                out.append("NO_KILL=").append("kill:$og" !in claimed()).append('\n')
                val other = repo.add("B21 Waiting $now", M, Q)
                repo.moveTo(og, com.hobbies.tracker.data.Place.CAUGHT_UP)
                val c = repo.get(og)!!
                out.append("CAUGHT_PLACE=").append(c.place).append('\n')
                out.append("NO_AUTO_PROMOTE=").append(repo.get(other)?.status).append('\n')
                val pick0 = repo.activeNow().firstOrNull { it.moment == Q }?.id
                repo.setLength(og) { it.copy(length = it.length!!.copy(chapters = 7)) }
                repo.setLength(og) { it.copy(length = it.length!!.copy(chapters = 7)) } // the same look-up again
                round()
                out.append("NEW_OUT=").append(com.hobbies.tracker.data.CaughtUp.newOut(repo.get(og)!!)).append('\n')
                out.append("PICK_UNCHANGED=").append(repo.activeNow().firstOrNull { it.moment == Q }?.id == pick0).append('\n')
                out.append("STILL_CAUGHT_UP=").append(repo.get(og)?.place).append('\n')
                // --- Closeout F04: Caught up takes no +1 (set aside); a linked app reaching what is out asks "Caught up?"
                val ch0 = repo.get(og)!!.chapter
                // An explicit amount: a second plain +1 within the double-tap window would count as the same tap.
                val cuPlus = repo.addProgress(og, 1.0)
                out.append("CU_NO_PLUS=").append(cuPlus == null && repo.get(og)!!.chapter == ch0).append('\n')
                val lk = repo.add("B21 Linked $now", M, Q)
                repo.moveTo(lk, com.hobbies.tracker.data.Place.UP_NEXT)
                repo.save(repo.get(lk)!!.copy(chapter = 9, linkSource = "mihon", linkId = "b21-$now"))
                repo.setLength(lk) { it.copy(length = com.hobbies.tracker.data.LengthEstimate(0, null, null, "anilist", "LOW", now, ongoing = true, chapters = 10)) }
                val lOld = repo.get(lk)!!
                repo.recordSync(lOld, lOld.copy(chapter = 10), 6, 1.0)
                val inboxNow = (app.applicationContext as com.hobbies.tracker.HobbiesApp).completions.state.value
                out.append("LINKED_CAUGHT_ASK=").append(inboxNow.asks.any { it.itemId == lk && it.caughtUp }).append('\n')
                out.append("LINKED_NO_FINISH_ASK=").append(inboxNow.asks.none { it.itemId == lk && !it.caughtUp }).append('\n')
                out.append("LINKED_UNCHANGED=").append(repo.get(lk)?.let { "${it.status}/${it.chapter}" }).append('\n')
                (app.applicationContext as com.hobbies.tracker.HobbiesApp).completions.answered(lk)
                // --- Replay (D67/D68)
                val rr = repo.add("B21 Reread $now", M, Q)
                repo.save(repo.get(rr)!!.copy(totalChapters = 3))
                repo.makeActive(rr)
                repeat(3) { repo.addProgress(rr, null); kotlinx.coroutines.delay(1200) }
                repo.finish(rr)
                round()
                repo.rate(rr, 5, "B21 note", "B21 quote")
                round()
                val xp0 = store.hero().xp
                out.append("FIRST_KILL=").append("kill:$rr" in claimed()).append('\n')
                val r1 = repo.replay(rr, "b21-op-$now")
                round()
                out.append("REPLAY=").append(if (r1 is com.hobbies.tracker.data.ReplayResult.Started) "started" else r1.toString()).append('\n')
                val again = repo.replay(rr, "b21-op-$now")
                out.append("SAME_OP=").append((again as? com.hobbies.tracker.data.ReplayResult.Refused)?.why).append('\n')
                val tr = store.runsOf(rr)
                out.append("RUN=").append(tr?.run).append('\n')
                val first = tr?.records?.firstOrNull()
                out.append("FIRST_RECORD=").append(first?.run).append('/').append(first?.final).append('/').append(first?.rating).append('/').append(first?.note).append('\n')
                out.append("FIRST_LOOT_LISTED=").append(first?.rewards?.contains("kill:$rr")).append('\n')
                val ri = repo.get(rr)!!
                out.append("RESET=").append(ri.status).append('/').append(ri.chapter).append('/').append(ri.finishedAt == null).append('/').append(ri.rating).append('\n')
                out.append("XP_NOT_LOWER=").append(store.hero().xp >= xp0).append('\n')
                out.append("FRESH_BOSS=").append(store.hero().bosses.firstOrNull { it.item.id == rr }?.let { it.run == 2 && it.hp == it.maxHp }).append('\n')
                // Typed progress pays nothing in a replay; logged progress does, under the run's own ids.
                repo.save(repo.get(rr)!!.copy(chapter = 2)); round()
                out.append("TYPED_NO_LOOT=").append(claimed().none { it.startsWith("drop:$rr:r2:") }).append('\n')
                repo.save(repo.get(rr)!!.copy(chapter = 0))
                repeat(3) { repo.addProgress(rr, null); kotlinx.coroutines.delay(1200) }
                repo.finish(rr)
                round()
                out.append("REPLAY_KILL=").append("kill:$rr:r2" in claimed()).append('\n')
                out.append("FIRST_KILL_ONCE=").append(claimed().count { it == "kill:$rr" }).append('\n')
                out.append("RECORDS=").append(store.runsOf(rr)?.records?.count { !it.withdrawn }).append('\n')
                val today = repo.replay(rr, "b21-op2-$now")
                out.append("SAME_DAY=").append((today as? com.hobbies.tracker.data.ReplayResult.Refused)?.why).append('\n')
                // --- Correction: a finish taken back is withdrawn, not a new run.
                val cr = repo.add("B21 Correction $now", M, com.hobbies.tracker.data.Moment.QUICK)
                repo.finish(cr); round()
                repo.makeActive(cr); round()
                out.append("CORRECTION=").append(store.runsOf(cr)?.let { "${it.run}/${it.records.single().withdrawn}" }).append('\n')
                // --- Delete keeps history (D69).
                val gone = repo.add("B21 Gone $now", M, com.hobbies.tracker.data.Moment.QUICK)
                repo.finish(gone); round()
                repo.delete(gone); round()
                out.append("DELETED_HISTORY=").append(store.history().any { it.title == "B21 Gone $now" }).append('\n')
                out.append("ONE_PICK_PER_MOMENT=").append(repo.activeNow().groupBy { it.moment }.values.all { it.size == 1 }).append('\n')
            }
            "state" -> {
                val og = named("B21 Ongoing ")
                val rr = named("B21 Reread ")
                out.append("CAUGHT_PLACE=").append(og?.place).append('\n')
                out.append("RUN=").append(rr?.let { store.runsOf(it.id)?.run }).append('\n')
                out.append("RECORDS=").append(rr?.let { store.runsOf(it.id)?.records?.count { r -> !r.withdrawn } }).append('\n')
                out.append("FIRST_NOTE=").append(rr?.let { store.runsOf(it.id)?.records?.firstOrNull()?.note }).append('\n')
                out.append("DELETED_HISTORY=").append(store.history().any { it.title.startsWith("B21 Gone ") }).append('\n')
                out.append("REPLAY_KILL=").append(rr != null && "kill:${rr.id}:r2" in claimed()).append('\n')
                // B21 acceptance diagnostics: the hero field by field, and the Boss defeated recaps still waiting.
                out.append("HERO_FIELDS=").append(heroFields(app)).append('\n')
                out.append("RECAPS_WAITING=").append((app.applicationContext as com.hobbies.tracker.HobbiesApp).completions.state.value.recaps.size).append('\n')
            }
            "settle" -> {
                // B21 acceptance: exactly what the app's screen does with the not-yet-shown big moments once it may show
                // them (MainActivity.BigMoments: takePending with the recaps still waiting), done here on purpose so the
                // post-restore clean-up can be compared field by field instead of racing the screen.
                val inbox = (app.applicationContext as com.hobbies.tracker.HobbiesApp).completions
                val shown = store.takePending(inbox.heldItems())
                out.append("SETTLE_SHOWN=").append(shown.size).append('\n')
                out.append("HERO_FIELDS=").append(heroFields(app)).append('\n')
                out.append("FINGERPRINT=").append(fingerprintNow(app)).append('\n')
            }
        }
    }

    /**
     * B22 (D74–D76): a new manga becomes the Quick pick and gets the tags "cozy" and an own tag; the saved tags, the
     * ranking with a mood and a time chip, the night window, the car, the Library tag filter and the opt-out (exactly the
     * old suggestion, synced as its own field) are read back from the real save and settings.
     */
    private suspend fun b22Step(app: Context, step: String, out: StringBuilder) {
        val repo = app.repo
        val W = com.hobbies.tracker.data.WhatNow
        suspend fun named(prefix: String) = repo.allItemsOnce().firstOrNull { it.title.startsWith(prefix) }
        when (step) {
            "run" -> {
                val now = System.currentTimeMillis()
                val Q = com.hobbies.tracker.data.Moment.QUICK
                val id = repo.add("B22 Cozy $now", com.hobbies.tracker.data.MediaType.MANGA, Q)
                repo.makeActive(id)
                repo.toggleTag(id, "Cozy")
                repo.toggleTag(id, "My Own Tag")
                repo.toggleTag(id, "temp")
                repo.toggleTag(id, "temp") // removed again
                out.append("TAGS=").append(repo.get(id)?.tags).append('\n')
                val snap = repo.snapshotNow()
                val nowT = java.time.LocalDateTime.now()
                val zone = java.time.ZoneId.systemDefault()
                // Others' tags (none in this save) never beat the tagged pick for "Cozy" at a daytime hour. Without logs, so
                // the many test logs of the earlier steps (habit, momentum: unit tested) don't decide the device check.
                val noon = nowT.withHour(13).withMinute(0)
                val cozy = W.rank(snap.items, emptyList(), com.hobbies.tracker.data.WhatNow.Ask(mood = com.hobbies.tracker.data.WhatNow.Mood.COZY), noon, now, zone)
                out.append("COZY_TOP=").append(cozy.firstOrNull()?.item?.id == id).append('\n')
                out.append("COZY_REASON=").append(cozy.firstOrNull()?.reasons?.contains("Nice and cozy")).append('\n')
                val five = W.rank(snap.items, emptyList(), com.hobbies.tracker.data.WhatNow.Ask(time = com.hobbies.tracker.data.WhatNow.Time.M5), noon, now, zone)
                out.append("TIME5_TOP=").append(five.firstOrNull()?.moment).append('\n')
                out.append("NO_CAR=").append(W.rank(snap.items, snap.logs, com.hobbies.tracker.data.WhatNow.Ask(), noon, now, zone).none { it.moment == com.hobbies.tracker.data.Moment.CAR }).append('\n')
                val night = W.rank(snap.items, snap.logs, com.hobbies.tracker.data.WhatNow.Ask(), nowT.withHour(23).withMinute(30), now, zone, emptySet(), 22 * 60 + 30).map { it.moment }.toSet()
                val calm = setOf(com.hobbies.tracker.data.Moment.BEDTIME, com.hobbies.tracker.data.Moment.KOBO)
                val hasCalm = snap.items.any { it.status == com.hobbies.tracker.data.Status.ACTIVE && !it.setAside && it.moment in calm }
                out.append("NIGHT_CALM=").append(if (hasCalm) calm.containsAll(night) else night.isNotEmpty()).append('\n')
                out.append("LIB_FILTER=").append(com.hobbies.tracker.data.LibraryQuery.apply(snap.items, com.hobbies.tracker.data.LibraryQuery.Filter(tags = setOf("my own tag"))).map { it.id } == listOf(id)).append('\n')
                // Opt-out: exactly the old suggestion, and the choice is synced as its own field.
                repo.prefs.updateUi { it.copy(smartWhatNow = false) }
                val st = repo.prefs.get()
                val off = W.quickPick(snap.items, snap.logs, st, noon)
                // P4-03 (D103): the plain suggestion over the same eligible moments (hidden and switched-off out), or none.
                val old = com.hobbies.tracker.data.Suggest.pickOrNull(W.suggestable(snap.items, st.ui.outMoments), snap.logs, noon)
                out.append("OFF_IS_OLD=").append(off == old).append('\n')
                val sent = com.hobbies.tracker.cloud.AndroidLocalSave.prefsJson(st)
                out.append("OFF_SYNCED=").append(sent["ui.smartWhatNow"]).append('\n')
                repo.prefs.updateUi { it.copy(smartWhatNow = true) }
                out.append("SMART_BACK_ON=").append(repo.prefs.get().ui.smartWhatNow).append('\n')
                out.append("ONE_PICK_PER_MOMENT=").append(repo.activeNow().groupBy { it.moment }.values.all { it.size == 1 }).append('\n')
            }
            "state" -> {
                out.append("TAGS=").append(named("B22 Cozy ")?.tags).append('\n')
                out.append("PLACE=").append(named("B22 Cozy ")?.place).append('\n')
                out.append("SMART=").append(repo.prefs.get().ui.smartWhatNow).append('\n')
            }
        }
    }

    private suspend fun b23Step(app: Context, step: String, out: StringBuilder) {
        val repo = app.repo
        val SC = com.hobbies.tracker.system.ScrollCatches
        val L = com.hobbies.tracker.data.ScrollLearning
        when (step) {
            "run" -> {
                SC.delete(app); SC.setLearn(app, true)
                val now = System.currentTimeMillis()
                val Q = com.hobbies.tracker.data.Moment.QUICK
                val manga = repo.activeNow().firstOrNull { it.moment == Q } ?: run {
                    val id = repo.add("B23 Manga $now", com.hobbies.tracker.data.MediaType.MANGA, Q); repo.makeActive(id); repo.get(id)!!
                }
                // The card's plan, the way the catcher's card asks for it (day: manga / best fit / none; night: Kobo / phone down).
                val id1 = SC.newId(now)
                val plan = SC.plan(app, id1, "com.instagram.android", L.CARD_OPEN, now)
                val night = com.hobbies.tracker.data.Suggest.interceptMoment(java.time.LocalTime.now(), repo.prefs.get().bedtimeHour, repo.prefs.get().bedtimeMinute, false) != Q
                val okStyle = if (night) plan.style == com.hobbies.tracker.data.ScrollLearning.Style.PHONE_DOWN else plan.style in setOf(com.hobbies.tracker.data.ScrollLearning.Style.MANGA, com.hobbies.tracker.data.ScrollLearning.Style.BEST, com.hobbies.tracker.data.ScrollLearning.Style.NONE)
                out.append("PLAN_OK=").append(okStyle && plan.moment != com.hobbies.tracker.data.Moment.CAR && plan.catch?.id == id1).append('\n')
                // Recorded once, even when the card is re-created with the same id.
                val c1 = com.hobbies.tracker.data.Catch(id1, now - 1_000, java.time.ZoneId.systemDefault().id, "com.instagram.android", L.CARD_OPEN,
                    com.hobbies.tracker.data.ScrollLearning.Style.MANGA.name, manga.id, Q.name, false)
                SC.record(app, c1); SC.record(app, c1)
                out.append("RECORDED=").append(SC.get(app).records.count { it.id == id1 }).append('\n')
                out.append("CATCH_ID=").append(id1).append('\n')
                SC.answer(app, id1, com.hobbies.tracker.data.ScrollLearning.Answer.HOBBY); SC.answer(app, id1, com.hobbies.tracker.data.ScrollLearning.Answer.SNOOZE)
                out.append("ANSWER=").append(SC.get(app).records.first { it.id == id1 }.answer).append('\n')
                // A +1 on the suggested manga right after the pop-up: followed by the suggestion.
                val before = L.outcomes(SC.get(app).records, repo.allLogsOnce(), System.currentTimeMillis())[id1]
                repo.plusOne(manga.id)
                runCatching { app.rpgStore.process() }
                val after = L.outcomes(SC.get(app).records, repo.allLogsOnce(), System.currentTimeMillis())[id1]
                out.append("OUTCOME=").append(before).append('>').append(after).append('\n')
                // A second pop-up a moment later takes over the window: the next log (another title: quick +1s on the same
                // title merge into one log) counts for it, and not for the first pop-up too.
                val id2 = SC.newId(now + 2)
                SC.record(app, c1.copy(id = id2, at = System.currentTimeMillis()))
                val other = repo.activeNow().firstOrNull { it.moment != Q && it.moment != com.hobbies.tracker.data.Moment.CAR } ?: run {
                    val oid = repo.add("B23 Deck $now", com.hobbies.tracker.data.MediaType.GAME, com.hobbies.tracker.data.Moment.DECK); repo.makeActive(oid); repo.get(oid)!!
                }
                repo.plusOne(other.id)
                runCatching { app.rpgStore.process() }
                val o2 = L.outcomes(SC.get(app).records, repo.allLogsOnce(), System.currentTimeMillis())
                out.append("OVERLAP=").append(o2[id1]).append('/').append(o2[id2]).append('\n')
                // A third pop-up with nothing after it yet: waiting, and not in the rate.
                val id3 = SC.newId(now + 3)
                SC.record(app, c1.copy(id = id3, at = System.currentTimeMillis()))
                val sum = L.summary(SC.get(app).records, repo.allLogsOnce(), System.currentTimeMillis(), 0)
                out.append("WAITING=").append(sum.waiting).append('\n')
                out.append("RATE_TOTAL=").append(sum.all.total).append('\n')
                out.append("NOT_ENOUGH=").append(L.lines(sum).first().startsWith("Not enough pop-ups yet (2 of 10)")).append('\n')
                // While driving: the card is the same, nothing is recorded.
                val drive0 = repo.prefs.get().driveStart
                repo.prefs.setDriveStart(System.currentTimeMillis())
                out.append("DRIVING_NOT_RECORDED=").append(SC.plan(app, SC.newId(), "com.instagram.android", L.CARD_OPEN).catch == null).append('\n')
                repo.prefs.setDriveStart(drive0)
                // Learning off: nothing new is recorded, the plan has no catch, the history stays until deleted.
                SC.setLearn(app, false)
                SC.record(app, c1.copy(id = "c:off"))
                out.append("OFF_NOT_RECORDED=").append(SC.get(app).records.none { it.id == "c:off" } && SC.plan(app, SC.newId(), "x", L.CARD_OPEN).catch == null).append('\n')
                out.append("OFF_KEEPS=").append(SC.get(app).records.size).append('\n')
                SC.setLearn(app, true)
                // Delete: records gone, the switch stays.
                SC.record(app, c1.copy(id = "c:gone"))
                SC.delete(app)
                out.append("DELETED=").append(SC.get(app).records.size).append('/').append(SC.get(app).learn).append('\n')
                // Leave two remembered pop-ups for the restore check (the history is phone-only: a restore leaves it as is).
                SC.record(app, c1); SC.record(app, c1.copy(id = id2))
                out.append("ONE_PICK_PER_MOMENT=").append(repo.activeNow().groupBy { it.moment }.values.all { it.size == 1 }).append('\n')
            }
            "state" -> {
                val f = SC.get(app)
                out.append("COUNT=").append(f.records.size).append('\n')
                out.append("LEARN=").append(f.learn).append('\n')
                out.append("IDS=").append(f.records.joinToString(",") { it.id }).append('\n')
            }
        }
    }

    /** B25: answers by URL prefix (longest prefix first); a Throwable is thrown, an unknown address is "not found". */
    internal class B25Fetch(val answers: Map<String, Any>) : com.hobbies.tracker.net.Fetch {
        private fun answer(url: String): String {
            val a = answers.entries.sortedByDescending { it.key.length }.firstOrNull { url.startsWith(it.key) }?.value
                ?: throw com.hobbies.tracker.net.LookupError("not found", notFound = true)
            if (a is Throwable) throw a
            return a as String
        }
        override fun get(url: String) = answer(url)
        override fun post(url: String, body: String) = answer(url)
        override fun post(url: String, body: String, headers: Map<String, String>, contentType: String) = answer(url)
    }

    /**
     * P4-03 (D100-D104): the Kobo switch through the real repository and settings, the way Settings › Home & moments does
     * it. One line per result; the smoke script compares them with the contract.
     */
    private suspend fun p403Step(app: Context, step: String, out: StringBuilder) {
        val repo = app.repo
        val K = com.hobbies.tracker.data.Moment.KOBO
        val W = com.hobbies.tracker.data.WhatNow
        fun archivedOf(items: List<com.hobbies.tracker.data.Item>) = items.filter { it.moment == K && it.status == com.hobbies.tracker.data.Status.ON_HOLD && com.hobbies.tracker.data.Shelf.isArchived(it.shelf) }
        suspend fun settle(want: (List<com.hobbies.tracker.data.Item>) -> Boolean): Boolean {
            repeat(40) { if (want(repo.allItemsOnce())) return true; kotlinx.coroutines.delay(250) }
            return want(repo.allItemsOnce())
        }
        when (step) {
            "run" -> {
                val stamp = System.currentTimeMillis()
                out.append("DEFAULT_OFF=").append(!com.hobbies.tracker.data.UiPrefs().kobo).append('\n')
                repo.setMomentOn(K, true)
                // A Kobo pick (with progress) and two Up next books, next to whatever Kobo titles earlier checks left.
                val a = repo.add("P403 Book A $stamp", com.hobbies.tracker.data.MediaType.EBOOK, K)
                val b = repo.add("P403 Book B $stamp", com.hobbies.tracker.data.MediaType.EBOOK, K)
                val c = repo.add("P403 Book C $stamp", com.hobbies.tracker.data.MediaType.EBOOK, K)
                repo.makeActive(a)
                repo.plusOne(a)
                runCatching { app.rpgStore.process() }
                val before = repo.allItemsOnce().filter { it.moment == K }.associateBy { it.id }
                val logs0 = repo.allLogsOnce().size
                val claims0 = app.rpgStore.state.value.claimed
                val gold0 = app.rpgStore.state.value.gold
                val live0 = before.values.count { it.status == com.hobbies.tracker.data.Status.ACTIVE || it.status == com.hobbies.tracker.data.Status.UP_NEXT }
                out.append("ON_PICK=").append(repo.get(a)?.status).append('\n')

                // Off: archived, never deleted; nothing Kobo is eligible anywhere.
                repo.setMomentOn(K, false)
                val off = repo.allItemsOnce()
                val ui = repo.prefs.get().ui
                out.append("OFF_SYNCED=").append(com.hobbies.tracker.cloud.AndroidLocalSave.prefsJson(repo.prefs.get())["ui.momentOn.KOBO"]).append('\n')
                out.append("ARCHIVED=").append(archivedOf(off).size == live0).append('\n')
                out.append("PICK_SHELF=").append(repo.get(a)?.shelf).append('\n')
                out.append("KEPT_ALL=").append(off.count { it.moment == K } == before.size).append('\n')
                out.append("NO_PICK=").append(repo.activeNow().none { it.moment == K }).append('\n')
                out.append("NO_QUEUE=").append(repo.queued(K).isEmpty()).append('\n')
                out.append("HOME_NO_KOBO=").append(K !in com.hobbies.tracker.data.HomeOrder.visible(ui, null)).append('\n')
                out.append("HOME_FIVE=").append(com.hobbies.tracker.data.HomeOrder.visible(ui, null).size).append('\n')
                val snap = repo.snapshotNow()
                val noon = java.time.LocalDateTime.now().withHour(12)
                val zone = java.time.ZoneId.systemDefault()
                val ranked = W.rank(snap.items, snap.logs, com.hobbies.tracker.data.WhatNow.Ask(), noon, System.currentTimeMillis(), zone, ui.outMoments)
                val smart = W.quickPick(snap.items, snap.logs, true, ui.outMoments, null, noon)
                val plain = W.quickPick(snap.items, snap.logs, false, ui.outMoments, null, noon)
                out.append("SUGGEST_NO_KOBO=").append(ranked.none { it.moment == K } && smart?.moment != K && plain?.moment != K).append('\n')
                out.append("CONTINUE_NO_KOBO=").append(K !in com.hobbies.tracker.data.HomeOrder.continueCandidates(ui, snap.items.filter { it.status == com.hobbies.tracker.data.Status.ACTIVE }.map { it.moment }.toSet())).append('\n')
                // Refusals: no pick, no Up next, no +1 on an archived book; a new Kobo title waits in Someday.
                repo.makeActive(b)
                repo.moveTo(c, com.hobbies.tracker.data.Place.UP_NEXT)
                repo.moveTo(c, com.hobbies.tracker.data.Place.NOW)
                out.append("MOVE_REFUSED=").append(repo.get(b)?.status == com.hobbies.tracker.data.Status.ON_HOLD && repo.get(c)?.status == com.hobbies.tracker.data.Status.ON_HOLD).append('\n')
                // (After the double-tap window, so a refusal can only come from the Archived shelf.)
                kotlinx.coroutines.delay(800)
                val logsBeforePlus = repo.allLogsOnce().size
                out.append("PLUS_REFUSED=").append(repo.plusOne(a) == null && repo.allLogsOnce().size == logsBeforePlus && repo.get(a)?.percent == before[a]?.percent).append('\n')
                val d = repo.add("P403 Book D $stamp", com.hobbies.tracker.data.MediaType.EBOOK, K)
                out.append("ADD_SOMEDAY=").append(repo.get(d)?.place).append('\n')
                // The switch wins: a Kobo title that comes back as Up next (an older client, a sync) is archived again.
                repo.save(repo.get(d)!!.copy(status = com.hobbies.tracker.data.Status.UP_NEXT))
                out.append("SWITCH_WINS=").append(settle { items -> items.first { it.id == d }.let { it.status == com.hobbies.tracker.data.Status.ON_HOLD && it.shelf == com.hobbies.tracker.data.Shelf.ARCHIVED } }).append('\n')
                runCatching { app.rpgStore.process() }
                out.append("OFF_NO_REWARD_CHANGE=").append(repo.allLogsOnce().size == logs0 && app.rpgStore.state.value.claimed == claims0 && app.rpgStore.state.value.gold == gold0).append('\n')

                // On: exactly back (status, queue order, progress), still no log, gold or claim change.
                repo.setMomentOn(K, true)
                val back = repo.allItemsOnce().filter { it.moment == K && it.id != d }.associateBy { it.id }
                val exact = before.all { (id, i) -> back[id]?.let { it.status == i.status && it.queueOrder == i.queueOrder && it.percent == i.percent && it.shelf.orEmpty() == i.shelf.orEmpty() } == true }
                out.append("RESTORED_EXACT=").append(exact).append('\n')
                out.append("D_UP_NEXT=").append(repo.get(d)?.status).append('\n')
                out.append("ONE_PICK_PER_MOMENT=").append(repo.activeNow().groupBy { it.moment }.values.all { it.size == 1 }).append('\n')
                runCatching { app.rpgStore.process() }
                out.append("ON_NO_REWARD_CHANGE=").append(repo.allLogsOnce().size == logs0 && app.rpgStore.state.value.claimed == claims0 && app.rpgStore.state.value.gold == gold0).append('\n')
                // Leave it off (the default) for the backup round trip and the "state" check.
                repo.setMomentOn(K, false)
                out.append("LEFT_OFF_ARCHIVED=").append(archivedOf(repo.allItemsOnce()).size).append('\n')
            }
            "state" -> {
                val items = repo.allItemsOnce()
                out.append("KOBO_ON=").append(repo.prefs.get().ui.kobo).append('\n')
                out.append("ARCHIVED_NOW=").append(archivedOf(items).size).append('\n')
                out.append("KOBO_LIVE=").append(items.count { it.moment == K && (it.status == com.hobbies.tracker.data.Status.ACTIVE || it.status == com.hobbies.tracker.data.Status.UP_NEXT) }).append('\n')
            }
            // Closeout F08: switch on / off through the real coordinator (for the exact restore round trips).
            "on", "off" -> {
                val n = repo.setMomentOn(K, step == "on")
                out.append("SWITCHED=").append(n).append('\n')
                val items = repo.allItemsOnce()
                out.append("KOBO_ON=").append(repo.prefs.get().ui.kobo).append('\n')
                out.append("ARCHIVED_NOW=").append(archivedOf(items).size).append('\n')
                out.append("KOBO_TITLES=").append(items.count { it.moment == K }).append('\n')
            }
            else -> out.append("P403=unknown step\n")
        }
    }

    private suspend fun b25Step(app: Context, step: String, out: StringBuilder) {
        val repo = app.repo
        val R = com.hobbies.tracker.data.Releases
        val S = com.hobbies.tracker.system.ReleaseStore
        val A = com.hobbies.tracker.system.ReleaseAlerts
        val zone = java.time.ZoneId.systemDefault()
        when (step) {
            "run" -> {
                val stamp = System.currentTimeMillis()
                val day = 24 * 3600L
                val future = stamp / 1000 + 3 * day
                // Titles of this check only: every other title is switched off in the release file (phone-only, test app).
                val aId = repo.add("B25 Anime $stamp", com.hobbies.tracker.data.MediaType.ANIME, com.hobbies.tracker.data.Moment.BEDTIME)
                repo.save(repo.get(aId)!!.copy(source = "anilist", externalId = "9001", episode = 5))
                repo.moveTo(aId, com.hobbies.tracker.data.Place.CAUGHT_UP)
                val sId = repo.add("B25 Show $stamp", com.hobbies.tracker.data.MediaType.SERIES, com.hobbies.tracker.data.Moment.BEDTIME)
                repo.save(repo.get(sId)!!.copy(source = "tvmaze", externalId = "9002", season = 1, episode = 3))
                val gId = repo.add("B25 Game $stamp", com.hobbies.tracker.data.MediaType.GAME, com.hobbies.tracker.data.Moment.DECK, someday = true)
                repo.save(repo.get(gId)!!.copy(source = "steam", externalId = "9003"))
                val mId = repo.add("B25 Manga $stamp", com.hobbies.tracker.data.MediaType.MANGA, com.hobbies.tracker.data.Moment.QUICK)
                repo.save(repo.get(mId)!!.copy(chapter = 100))
                val rId = repo.add("B25 Rawg $stamp", com.hobbies.tracker.data.MediaType.GAME, com.hobbies.tracker.data.Moment.BIG_SCREEN, someday = true)
                val mine = setOf(aId, sId, gId, mId, rId)
                val all = repo.allItemsOnce()
                S.update(app) { f0 ->
                    var f = f0.copy(enabled = true, pending = emptyList(), lastDigestDay = "")
                    all.filter { it.id !in mine && R.eligible(it) }.forEach { f = f.withWatch(it.id, f.watch(it.id).copy(follow = false)) }
                    f
                }
                S.link(app, repo.get(mId)!!, com.hobbies.tracker.data.ReleaseLink("mu", "9004", "B25 Manga"))
                S.link(app, repo.get(rId)!!, com.hobbies.tracker.data.ReleaseLink("rawg", "9005", "B25 Rawg"))
                out.append("FOLLOWED=").append(repo.allItemsOnce().filter { it.id in mine }.count { R.following(S.get(app), it) }).append('\n')

                fun answers(aniOut: Int, prevEp: Int, nextAt: Long, steamOut: Boolean, mu: Int): Map<String, Any> = mapOf(
                    "https://graphql.anilist.co" to """{"data":{"Media":{"title":{"english":"B25 Anime"},"status":"RELEASING","episodes":24,"nextAiringEpisode":{"episode":${aniOut + 1},"airingAt":$future}}}}""",
                    "https://api.tvmaze.com/shows/9002/seasons" to """[{"number":1,"episodeOrder":10}]""",
                    "https://api.tvmaze.com/shows/9002" to """{"id":9002,"name":"B25 Show","status":"Running","_embedded":{"previousepisode":{"season":1,"number":$prevEp},"nextepisode":{"season":1,"number":${prevEp + 1},"airstamp":"${java.time.Instant.ofEpochSecond(nextAt)}"}}}""",
                    "https://store.steampowered.com/api/appdetails" to """{"9003":{"success":true,"data":{"name":"B25 Game","release_date":{"coming_soon":${!steamOut},"date":"${if (steamOut) "8 Dec, 2026" else "Q2 2027"}"}}}}""",
                    "https://api.mangaupdates.com/v1/series/9004" to """{"series_id":9004,"title":"B25 Manga","latest_chapter":$mu,"completed":false}""",
                )
                suspend fun run(a: Map<String, Any>) = A.run(app, B25Fetch(a), pause = 0, digest = false)
                fun w(id: Long, f: com.hobbies.tracker.data.ReleaseFile) = f.watch(id)

                val r1 = run(answers(5, 3, future, false, 100))
                var f = S.get(app)
                out.append("BASELINE_QUEUED=").append(r1.queued).append('\n')
                out.append("BASELINE_INFO=").append(listOf(aId, sId, gId, mId).all { w(it, f).info != null }).append('\n')
                out.append("STEAM_ESTIMATED=").append(w(gId, f).info?.date?.certainty == com.hobbies.tracker.data.Certainty.ESTIMATED).append('\n')

                val v2 = answers(7, 4, future, true, 102)
                val r2 = run(v2)
                f = S.get(app)
                out.append("RELEASES_QUEUED=").append(r2.queued).append('\n')
                out.append("QUEUED_IDS=").append(f.pending.map { it.id }.sorted().joinToString(",")).append('\n')
                out.append("DUPLICATE_QUEUED=").append(run(v2).queued).append('\n')
                val r3 = run(answers(7, 4, future + 7 * day, true, 102))
                f = S.get(app)
                out.append("MOVED_QUEUED=").append(r3.queued).append('\n')
                out.append("MOVED_NOTE=").append(w(sId, f).moved?.startsWith("Moved from") == true).append('\n')
                val off = run(mapOf("https://" to java.io.IOException("offline")))
                f = S.get(app)
                out.append("OFFLINE_QUEUED=").append(off.queued).append('\n')
                out.append("OFFLINE_PROBLEM=").append(w(aId, f).problem).append('\n')
                out.append("OFFLINE_KEEPS_INFO=").append(w(aId, f).info?.out == 7).append('\n')
                out.append("KEY_PROBLEM=").append(w(rId, f).problem).append('\n')
                out.append("KEY_LINE=").append(R.statusLine(repo.get(rId)!!, w(rId, f), f, w(rId, f).link, System.currentTimeMillis(), zone).startsWith(com.hobbies.tracker.data.ReleaseProblem.KEY.text)).append('\n')

                // The digest: at 18:30 today, not in quiet hours, not driving; nothing at 21:30 (quiet) or while driving.
                val items = repo.allItemsOnce()
                val today = java.time.LocalDate.now(zone)
                fun t(h: Int, m: Int) = today.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
                val plan = R.digest(f, items, t(18, 30), zone, quiet = com.hobbies.tracker.system.QuietHours.isQuiet(java.time.LocalTime.of(18, 30)), driving = false)
                out.append("DIGEST_LINES=").append(plan?.lines?.size ?: 0).append('\n')
                out.append("DIGEST_BEFORE_TIME=").append(R.digest(f, items, t(17, 0), zone, false, false) == null).append('\n')
                out.append("DIGEST_QUIET=").append(R.digest(f, items, t(21, 30), zone, com.hobbies.tracker.system.QuietHours.isQuiet(java.time.LocalTime.of(21, 30)), false) == null).append('\n')
                out.append("DIGEST_DRIVING=").append(R.digest(f, items, t(18, 30), zone, false, driving = true) == null).append('\n')
                S.snooze(app, repo.get(mId)!!)
                out.append("SNOOZE_LINES=").append(R.digest(S.get(app), items, t(18, 30), zone, false, false)?.lines?.size ?: 0).append('\n')
                S.setFollow(app, repo.get(sId)!!, false)
                out.append("OPTOUT_LINES=").append(R.digest(S.get(app), items, t(18, 30), zone, false, false)?.lines?.size ?: 0).append('\n')
                // P4-05 (D120): switching it back on clears its queue (it rebaselines), so the show is no longer in the digest.
                S.setFollow(app, repo.get(sId)!!, true)
                out.append("REFOLLOW_QUEUE_CLEARED=").append(S.get(app).pending.none { it.itemId == sId }).append('\n')
                // Post it for real (the real notification code), remembering the ids first.
                val p2 = R.digest(S.get(app), items, t(18, 30), zone, false, false)
                if (p2 != null) {
                    S.update(app) { R.afterDigest(it, p2, today) }
                    com.hobbies.tracker.system.Notifier.releaseDigest(app, p2, items.associateBy { it.id })
                }
                kotlinx.coroutines.delay(500)
                val nm = app.getSystemService(android.app.NotificationManager::class.java)
                out.append("NOTIF=").append(if (!com.hobbies.tracker.system.Notifier.canPost(app)) "no-permission" else if (nm.activeNotifications.any { it.id == com.hobbies.tracker.system.Notifier.ID_RELEASES }) "shown" else "missing").append('\n')
                f = S.get(app)
                out.append("NOTIFIED=").append(f.notified.count { it.contains(":900") }).append('\n')
                out.append("SECOND_DIGEST_TODAY=").append(R.digest(f, items, t(19, 0), zone, false, false) == null).append('\n')
                out.append("AFTER_NOTIFY_QUEUED=").append(run(v2).queued).append('\n')
                // The caught-up title is unchanged (no move, no progress); its badge shows what is out.
                val a = repo.get(aId)!!
                out.append("CAUGHT_UP_UNCHANGED=").append(a.place == com.hobbies.tracker.data.Place.CAUGHT_UP && a.episode == 5 && a.finishedAt == null).append('\n')
                out.append("CAUGHT_UP_BADGE=").append(R.newOutText(a, S.get(app).watch(aId))).append('\n')
                out.append("NO_LOGS=").append(repo.allLogsOnce().none { it.itemId in mine }).append('\n')
                out.append("ONE_PICK_PER_MOMENT=").append(repo.activeNow().groupBy { it.moment }.values.all { it.size == 1 }).append('\n')
            }
            "state" -> {
                val f = S.get(app)
                out.append("ENABLED=").append(f.enabled).append('\n')
                out.append("TITLES=").append(f.titles.size).append('\n')
                out.append("NOTIFIED=").append(f.notified.size).append('\n')
                out.append("PENDING=").append(f.pending.size).append('\n')
            }
        }
    }

    private suspend fun b24Step(app: Context, step: String, out: StringBuilder) {
        val repo = app.repo
        val W = com.hobbies.tracker.data.Wellbeing
        val G = com.hobbies.tracker.system.WeekGoals
        val zone = java.time.ZoneId.systemDefault()
        when (step) {
            "run" -> {
                val now = System.currentTimeMillis()
                val Q = com.hobbies.tracker.data.Moment.QUICK
                val manga = repo.activeNow().firstOrNull { it.moment == Q } ?: run {
                    val id = repo.add("B24 Manga $now", com.hobbies.tracker.data.MediaType.MANGA, Q); repo.makeActive(id); repo.get(id)!!
                }
                // Totals from known logs: a +1 adds exactly its own minutes to this week (and to the estimated part).
                val today = java.time.LocalDate.now()
                val before = W.summary(com.hobbies.tracker.data.Wellbeing.Period.WEEK, repo.allItemsOnce(), repo.allLogsOnce(), today, zone)
                val n0 = repo.allLogsOnce().map { it.id }.toSet()
                repo.plusOne(manga.id)
                runCatching { app.rpgStore.process() }
                val logsNow = repo.allLogsOnce()
                // Quick +1s on the same title can merge into one log, so compare the week total with the logs themselves.
                val after = W.summary(com.hobbies.tracker.data.Wellbeing.Period.WEEK, repo.allItemsOnce(), logsNow, today, zone)
                val weekLogs = logsNow.filter { W.dayOf(it.at, zone) in after.range }
                out.append("TOTAL_MATCHES_LOGS=").append(after.time.total == weekLogs.sumOf { it.minutes } && after.time.timed == weekLogs.filter { it.kind == "TIMER" }.sumOf { it.minutes }).append('\n')
                out.append("TOTAL_GREW=").append(after.time.total > before.time.total || logsNow.map { it.id }.toSet() == n0).append('\n')
                out.append("QUICK_IN_BREAKDOWN=").append((after.perMoment[Q] ?: 0) > 0).append('\n')
                // The Sunday recap text through the real snapshot and settings: no "saved" claims, honest scrolling.
                val snap = repo.snapshotNow()
                val week = com.hobbies.tracker.data.WeekSummary.of(snap, repo.prefs.get())
                val scroll = com.hobbies.tracker.system.ScrollTime.minutesBetween(app, repo.prefs.get().scrollApps, W.startOf(week.start, zone))
                val text = W.weeklyText(week, scroll, null)
                out.append("RECAP_HONEST=").append(listOf("saved", "instead of", "won back", "stopped you").none { text.lowercase().contains(it) } && text.contains(" of 7 days")).append('\n')
                out.append("BEST_MOMENT=").append(week.bestMoment != null).append('\n')
                out.append("SCROLL_NOT_MEASURED=").append(scroll == null && !com.hobbies.tracker.system.ScrollTime.hasAccess(app)).append('\n')
                val next = W.nextRecapAt(java.time.LocalDateTime.now())
                out.append("NEXT_RECAP=").append(next.dayOfWeek).append('@').append(next.toLocalTime()).append('\n')
                // The optional goal: kept in the phone-only file, cleared, kept again for the restore check.
                val monday = week.start.plusWeeks(1)
                val idea = W.suggestGoal(week.activeDays.size, week.moments, snap.items.filter { it.status == com.hobbies.tracker.data.Status.ACTIVE }, repo.prefs.get().ui.hiddenMoments, monday)
                G.keep(app, idea)
                out.append("GOAL_KEPT=").append(G.get(app).forWeek(monday.toString())?.text == idea.text).append('\n')
                G.clear(app, monday.toString())
                out.append("GOAL_CLEARED=").append(G.get(app).forWeek(monday.toString()) == null).append('\n')
                G.keep(app, idea.copy(kind = com.hobbies.tracker.data.Wellbeing.GoalKind.DAYS.name, target = 3, moment = null, title = null))
                out.append("GOAL_WEEK=").append(monday).append('\n')
                out.append("ONE_PICK_PER_MOMENT=").append(repo.activeNow().groupBy { it.moment }.values.all { it.size == 1 }).append('\n')
            }
            "state" -> {
                out.append("GOALS=").append(G.get(app).goals.joinToString(",") { "${it.week}:${it.kind}:${it.target}" }).append('\n')
            }
        }
    }

    private suspend fun b17Step(app: Context, step: String, out: StringBuilder) {
        val repo = app.repo
        val inbox = (app.applicationContext as com.hobbies.tracker.HobbiesApp).completions
        fun keysOf(id: Long) = inbox.state.value.recaps.count { it.itemId == id }
        suspend fun boss() = repo.allItemsOnce().firstOrNull { it.title.startsWith("B17 Boss") }
        when (step) {
            "run" -> {
                val stamp = System.currentTimeMillis()
                val a = repo.add("B17 Boss $stamp", com.hobbies.tracker.data.MediaType.GAME, com.hobbies.tracker.data.Moment.DECK)
                val b = repo.add("B17 Next $stamp", com.hobbies.tracker.data.MediaType.GAME, com.hobbies.tracker.data.Moment.DECK)
                // P4-07 (D142, DEF-19): a title finished at a time before it was added is a backfill and gets no recap, so
                // this scenario's titles were added days ago (as a real title being played is).
                suspend fun addedEarlier(id: Long) { repo.get(id)?.let { repo.save(it.copy(addedAt = stamp - 3 * 86_400_000L)) } }
                addedEarlier(a); addedEarlier(b)
                repo.makeActive(a); repo.moveToTop(b)
                val logs0 = repo.allLogsOnce().count { it.itemId == a }
                val at = System.currentTimeMillis() - 90_000
                val f1 = repo.finish(a, at)
                val f2 = repo.finish(a)
                val ai = repo.get(a)
                out.append("FINISH_A=").append(ai?.status).append('/').append(repo.allLogsOnce().count { it.itemId == a && it.kind == "FINISH" } - logs0).append('\n')
                out.append("FINISHED_AT_EXACT=").append(ai?.finishedAt == at).append('\n')
                out.append("FINISH_LOG_AT_EXACT=").append(repo.allLogsOnce().firstOrNull { it.itemId == a && it.kind == "FINISH" }?.at == at).append('\n')
                out.append("PROMOTED=").append(if (f1?.promoted?.id == b) "next" else (f1?.promoted?.title ?: "none")).append('\n')
                out.append("NEXT_STATUS=").append(repo.get(b)?.status).append('\n')
                out.append("DECK_ACTIVE=").append(repo.activeNow().count { it.moment == com.hobbies.tracker.data.Moment.DECK }).append('\n')
                out.append("FINISH_AGAIN=").append(if (f2 == null) "nothing" else "finished").append('\n')
                runCatching { app.rpgStore.process() }
                out.append("RECAPS_A=").append(keysOf(a) + if (a in inbox.state.value.shownItems) 1 else 0).append('\n')
                val expectBed = com.hobbies.tracker.data.CompletionRules.quietAt(at, java.time.ZoneId.systemDefault())
                out.append("RECAP_BEDTIME_OK=").append(inbox.state.value.recaps.firstOrNull { it.itemId == a }?.let { it.bedtime == expectBed } ?: "shown").append('\n')
                val hero = app.rpgStore.state.value
                out.append("HERO=").append(hero.cls != null).append('\n')
                out.append("KILL_CLAIMED=").append(hero.claimed.count { it == "kill:$a" }).append('\n')
                out.append("REWARD_FOR_RECAP=").append(if (hero.cls == null) "no hero" else if (hero.pending.any { it.item == a } || a in inbox.state.value.shownItems) "kept" else "missing").append('\n')
                out.append("SEPARATE_KILL_MOMENTS=").append(hero.pending.count { it.item == null && it.kind == "kill" && it.text.contains("B17 Boss") }).append('\n')
                // Bedtime: nothing promoted, nothing started; the recap waits for the next game day.
                val sh = repo.add("B17 Show $stamp", com.hobbies.tracker.data.MediaType.SERIES, com.hobbies.tracker.data.Moment.BEDTIME)
                addedEarlier(sh)
                val sq = repo.add("B17 Show Next $stamp", com.hobbies.tracker.data.MediaType.SERIES, com.hobbies.tracker.data.Moment.BEDTIME)
                repo.makeActive(sh); repo.moveToTop(sq)
                val fb = repo.finish(sh)
                out.append("BEDTIME_PROMOTED=").append(fb?.promoted?.title ?: "none").append('\n')
                out.append("BEDTIME_NEXT_STATUS=").append(repo.get(sq)?.status).append('\n')
                out.append("BEDTIME_ACTIVE=").append(repo.activeNow().count { it.moment == com.hobbies.tracker.data.Moment.BEDTIME }).append('\n')
                val br = inbox.state.value.recaps.firstOrNull { it.itemId == sh }
                out.append("BEDTIME_RECAP=").append(br?.let { "${it.bedtime}/${com.hobbies.tracker.data.CompletionRules.due(it, System.currentTimeMillis(), java.time.ZoneId.systemDefault())}" } ?: "none").append('\n')
                // Memories: saved on the title, the completion and the rewards untouched.
                val gold0 = app.rpgStore.state.value.gold
                val before = repo.get(a)!!
                val logsBefore = repo.allLogsOnce().count { it.itemId == a }
                val claimsBefore = app.rpgStore.state.value.claimed.size
                repo.rate(a, 4, "B17 note", "B17 quote")
                val rated = repo.get(a)!!
                out.append("RATED=").append("${rated.rating}/${rated.note}/${rated.quote}").append('\n')
                out.append("RATING_KEEPS_COMPLETION=").append(rated.status == before.status && rated.finishedAt == before.finishedAt && repo.allLogsOnce().count { it.itemId == a } == logsBefore && app.rpgStore.state.value.gold == gold0 && app.rpgStore.state.value.claimed.size == claimsBefore).append('\n')
                repo.rate(a, null, null, "")
                val cleared = repo.get(a)!!
                out.append("CLEARED=").append("${cleared.rating}/${cleared.note}/[${cleared.quote}]").append('\n')
                repo.rate(a, 5, "Loved it", "Kept quote")
                // A linked app reaches the last chapter: asked once; "Yes" finishes at the reported time.
                val mg = repo.add("B17 Manga $stamp", com.hobbies.tracker.data.MediaType.MANGA, com.hobbies.tracker.data.Moment.QUICK)
                val m0 = repo.get(mg)!!.copy(chapter = 9, totalChapters = 10)
                repo.save(m0)
                val m1 = repo.get(mg)!!
                repo.recordSync(m1, m1.copy(chapter = 10), 6, 1.0)
                val ask = inbox.state.value.asks.firstOrNull { it.itemId == mg }
                out.append("SYNC_ASK=").append(if (ask != null) "asked" else "none").append('\n')
                out.append("SYNC_DID_NOT_FINISH=").append(repo.get(mg)?.status != com.hobbies.tracker.data.Status.FINISHED).append('\n')
                if (ask != null) {
                    // As the screen does (closeout F05): finished at the report's time, and only then is the question forgotten.
                    val reportAt = repo.get(mg)?.lastActivityAt
                    repo.finish(mg, reportAt)
                    inbox.answered(mg)
                    out.append("SYNC_FINISHED_AT_REPORT=").append(reportAt != null && repo.get(mg)?.finishedAt == reportAt).append('\n')
                }
                // "Not yet" is remembered: the same title reaching its end again is not asked again (F05).
                val mn = repo.add("B17 Manga No $stamp", com.hobbies.tracker.data.MediaType.MANGA, com.hobbies.tracker.data.Moment.QUICK)
                repo.save(repo.get(mn)!!.copy(chapter = 9, totalChapters = 10))
                val n1 = repo.get(mn)!!
                repo.recordSync(n1, n1.copy(chapter = 10), 6, 1.0)
                inbox.declined(mn)
                val n2 = repo.get(mn)!!
                repo.save(n2.copy(chapter = 9))
                val n3 = repo.get(mn)!!
                repo.recordSync(n3, n3.copy(chapter = 10), 6, 1.0)
                out.append("DECLINED_NOT_ASKED_AGAIN=").append(inbox.state.value.asks.none { it.itemId == mn }).append('\n')
            }
            "life" -> {
                // Closeout F02/F03: the recap's life through the screen's own steps (RecapFlow with the phone's real parts;
                // only the night/driving rule is fixed to "day", so the check doesn't depend on the emulator's clock).
                val ports = object : com.hobbies.tracker.ui.RecapFlow.Ports by com.hobbies.tracker.ui.screens.AndroidRecapPorts(app) {
                    override suspend fun style() = com.hobbies.tracker.ui.fx.CelebrationStyle.FULL
                }
                val a = boss()
                val r = a?.let { b -> inbox.state.value.recaps.firstOrNull { it.itemId == b.id } }
                if (a == null || r == null) out.append("LIFE=shown\n") else {
                    out.append("LIFE=tested\n")
                    val hasHero = app.rpgStore.state.value.cls != null
                    // P4-07 (run 48340431040): titles finished right after being added no longer get a recap (D142, DEF-19),
                    // so this recap can be the first in line and the open screen may show it before this step. Then the
                    // hook's prepare is its quiet second showing (the same rule the replay check below proves); a fresh one
                    // must be the full celebration. Which case happened is reported.
                    val screenFirst = r.opened != null
                    val p1 = com.hobbies.tracker.ui.RecapFlow(ports).prepare(r)
                    out.append("LIFE_SCREEN_FIRST=").append(screenFirst).append('\n')
                    out.append("LIFE_PREPARED=").append(p1 != null && p1.replay == screenFirst &&
                        p1.style == (if (screenFirst) com.hobbies.tracker.ui.fx.CelebrationStyle.QUIET else com.hobbies.tracker.ui.fx.CelebrationStyle.FULL)).append('\n')
                    out.append("LIFE_OPENED_SAVED=").append(inbox.state.value.recaps.firstOrNull { it.key == r.key }?.opened != null).append('\n')
                    out.append("LIFE_REWARD=").append(if (!hasHero) "no hero" else if (p1?.reward != null) "with loot" else "missing").append('\n')
                    // The app stops while the recap is on screen: it comes back once more, quietly, with the same rewards.
                    val r2 = inbox.state.value.recaps.first { it.key == r.key }
                    val p2 = com.hobbies.tracker.ui.RecapFlow(ports).prepare(r2)
                    out.append("LIFE_REPLAY=").append("${p2?.replay}/${p2?.style}").append('\n')
                    out.append("LIFE_SAME_REWARD=").append(p2?.reward == p1?.reward).append('\n')
                    com.hobbies.tracker.ui.RecapFlow(ports).close(p2!!, null)
                    out.append("LIFE_ACKED=").append(inbox.state.value.recaps.none { it.itemId == a.id } && a.id in inbox.state.value.shownItems).append('\n')
                    out.append("LIFE_REWARD_TAKEN=").append(app.rpgStore.state.value.pending.none { it.item == a.id }).append('\n')
                    out.append("LIFE_KILL_ONCE=").append(app.rpgStore.state.value.claimed.count { it == "kill:${a.id}" } == if (hasHero) 1 else 0).append('\n')
                }
                // Bedtime: the next-day recap (shown here directly; its 04:00 wait is unit-tested with a clock) is where the
                // next show becomes the pick. A stop before it was closed promotes nothing; closing it later promotes once.
                val all = repo.allItemsOnce()
                val sh = all.lastOrNull { it.title.startsWith("B17 Show ") && !it.title.startsWith("B17 Show Next") }
                val sq = all.lastOrNull { it.title.startsWith("B17 Show Next") }
                val rb = sh?.let { s -> inbox.state.value.recaps.firstOrNull { it.itemId == s.id } }
                if (sh == null || sq == null || rb == null) out.append("BED_LIFE=shown\n") else {
                    out.append("BED_LIFE=tested\n")
                    com.hobbies.tracker.ui.RecapFlow(ports).prepare(rb)
                    out.append("BED_BEFORE_CLOSE=").append(repo.get(sq.id)?.status).append('\n')
                    val rb2 = inbox.state.value.recaps.first { it.key == rb.key }
                    val pb = com.hobbies.tracker.ui.RecapFlow(ports).prepare(rb2)!!
                    val promoted = com.hobbies.tracker.ui.RecapFlow(ports).close(pb, com.hobbies.tracker.ui.RecapFlow.Memories(5, "B17 bedtime", null))
                    out.append("BED_PROMOTED=").append(if (promoted?.id == sq.id) "next" else promoted?.title ?: "none").append('\n')
                    out.append("BED_NEXT_STATUS=").append(repo.get(sq.id)?.status).append('\n')
                    out.append("BED_PROMOTE_AGAIN=").append(if (repo.promoteNext(com.hobbies.tracker.data.Moment.BEDTIME) == null) "nothing" else "promoted").append('\n')
                    out.append("BED_ACTIVE=").append(repo.activeNow().count { it.moment == com.hobbies.tracker.data.Moment.BEDTIME }).append('\n')
                    out.append("BED_RATED=").append(repo.get(sh.id)?.rating).append('\n')
                }
            }
            "state", "quote" -> Unit
            else -> out.append("B17=unknown step\n")
        }
        val st = inbox.state.value
        val a = boss()
        out.append("INBOX_FROM_SET=").append(st.from > 0).append('\n')
        out.append("RECAPS=").append(st.recaps.size).append('\n')
        if (a != null) {
            out.append("BOSS_RECAP_TOTAL=").append(st.recaps.count { it.itemId == a.id } + if (a.id in st.shownItems) 1 else 0).append('\n')
            out.append("BOSS_SEEN=").append(st.seen.count { it == com.hobbies.tracker.data.CompletionRules.key(a.id, a.finishedAt ?: 0) }).append('\n')
            out.append("BOSS=").append("${a.status}/${a.rating}/${a.note}/${a.quote}").append('\n')
        }
        out.append("ASKS=").append(st.asks.size).append('\n')
    }

    /** B04b: one step of the sync check, then what the Online profile screen would show and what this phone holds. */
    private suspend fun syncStep(app: Context, step: String, out: StringBuilder) {
        val cloud = app.cloud
        out.append("TEST_SERVER=").append(cloud.isTestServer).append('\n')
        when (step) {
            "now" -> out.append("SYNC=").append(cloud.syncNow(sendStatus = true)).append('\n')
            "replace", "recover" -> {
                val p = cloud.preview()
                if (p == null) out.append("CHOICE=no preview\n")
                else {
                    out.append("PREVIEW=").append(p.localTitles).append('/').append(p.localLogs).append(" here, ").append(p.onlineTitles).append('/').append(p.onlineLogs).append(" online\n")
                    val r = if (step == "replace") cloud.replaceOnline(p) else cloud.recoverOnline(p)
                    out.append("CHOICE=").append(r.javaClass.simpleName).append('\n')
                    out.append("CHOICE_TEXT=").append(r.toString().replace('\n', ' ')).append('\n')
                    // B19 final closeout: when the read-back check fails, show exactly which fields differ, with both
                    // values (synthetic test data only; Hobbies Test), from the copy the check kept on this phone.
                    if (r is com.hobbies.tracker.cloud.SyncEngine.Choice.Failed) runCatching {
                        val f = Backups.dir(app).listFiles()?.filter { it.name.startsWith("recovery-replace-check-") }?.maxByOrNull { it.lastModified() }
                        val opened = f?.let { RecoveryCopy.open(it.readText()) } as? RecoveryCopy.Opened.Ok
                        val rows = opened?.let { com.hobbies.tracker.cloud.CloudRows.json.parseToJsonElement(it.data) as? kotlinx.serialization.json.JsonArray }
                        rows?.forEach { e ->
                            val o = e as kotlinx.serialization.json.JsonObject
                            val paths = com.hobbies.tracker.cloud.CloudRows.diffPaths(o["sent"]!!, o["online"]!!, max = 40, values = true)
                            out.append("MISMATCH_KEY=").append(o["key"]).append('\n')
                            paths.forEach { out.append("MISMATCH=").append(it.replace('\n', ' ')).append('\n') }
                        }
                    }
                }
            }
            else -> kotlinx.coroutines.delay(1500) // "status": the screen's state after the app's own start
        }
        val st = cloud.state.value
        out.append("STATUS=").append(st.status.name).append('\n')
        out.append("PENDING=").append(cloud.pendingNow()).append('\n')
        out.append("NEEDS=").append(st.needs ?: "").append('\n')
        out.append("HERO_ELSEWHERE=").append(st.heroElsewhere).append('\n')
        out.append("HERO_READ_ONLY=").append(app.rpgStore.readOnly.value).append('\n')
        out.append("NOTES=").append(st.notes.size).append('\n')
        out.append("LAST_GOOD=").append(if (st.lastSync > 0) "yes" else "no").append('\n')
        out.append("ERROR_TEXT=").append(st.error ?: "").append('\n')
        out.append("UNREADABLE=").append(st.unreadable).append('\n')
    }

    /** Which part of the save differs: one short hash each for items, logs, hero and settings. */
    suspend fun partsNow(c: Context): String {
        val s = AndroidSaveStores(c)
        val items = s.readItems(); val logs = s.readLogs(); val hero = s.readHero(); val settings = s.readSettings()
        fun h(x: String) = x.take(8)
        return "items:" + h(BackupFormat.fingerprint(items, emptyList(), null, null)) +
            " logs:" + h(BackupFormat.fingerprint(emptyList(), logs, null, null)) + "(${logs.size})" +
            " hero:" + (if (hero == null) "none" else h(BackupFormat.fingerprint(emptyList(), emptyList(), hero, null))) +
            " settings:" + (if (settings == null) "none" else h(BackupFormat.fingerprint(emptyList(), emptyList(), null, settings)))
    }

    /**
     * B21 acceptance (test-only diagnostics): a short hash of every field of the saved hero (the stable reward inputs one
     * level deeper, as `stable.<field>`), written in a fixed order (object keys and lists of plain values sorted), plus
     * the number of not-yet-shown big moments and stashed surprises. Comparing two of these lines names exactly the
     * fields that changed. The fingerprint checks themselves are unchanged.
     */
    suspend fun heroFields(c: Context): String {
        val hero = AndroidSaveStores(c).readHero() ?: return "none"
        val json = kotlinx.serialization.json.Json { encodeDefaults = true; explicitNulls = true }
        fun canon(e: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement = when (e) {
            is kotlinx.serialization.json.JsonObject -> kotlinx.serialization.json.JsonObject(e.toSortedMap().mapValues { canon(it.value) })
            is kotlinx.serialization.json.JsonArray -> {
                val items = e.map { canon(it) }
                kotlinx.serialization.json.JsonArray(if (items.all { it is kotlinx.serialization.json.JsonPrimitive }) items.sortedBy { it.toString() } else items)
            }
            else -> e
        }
        fun h(e: kotlinx.serialization.json.JsonElement) = BackupFormat.sha256(canon(e).toString()).take(6)
        val obj = json.encodeToJsonElement(com.hobbies.tracker.rpg.RpgState.serializer(), hero) as kotlinx.serialization.json.JsonObject
        val parts = mutableListOf<String>()
        for ((k, v) in obj.toSortedMap()) {
            if (k == "stable" && v is kotlinx.serialization.json.JsonObject) v.toSortedMap().forEach { (sk, sv) -> parts += "stable.$sk:${h(sv)}" }
            else parts += "$k:${h(v)}"
        }
        return parts.joinToString(",") + " pendingN=${hero.pending.size} stashN=${hero.stash.size}"
    }

    suspend fun fingerprintNow(c: Context): String {
        val s = AndroidSaveStores(c)
        return BackupFormat.fingerprint(s.readItems(), s.readLogs(), s.readHero(), s.readSettings())
    }
}
