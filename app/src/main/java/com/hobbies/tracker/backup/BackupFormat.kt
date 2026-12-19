package com.hobbies.tracker.backup

import com.hobbies.tracker.data.BackupData
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.rpg.RpgState
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.security.MessageDigest

/**
 * B02b: the backup file format, checks and fingerprints. Pure Kotlin (no Android), so every rule
 * here is covered by unit tests.
 *
 * Format history:
 * - v1: items and logs.
 * - v2: + the hero (`rpg`, the whole rpg_state.json).
 * - v3: + `format`, `environment` (production/test), `createdAt`, `appVersion`, portable `settings`
 *   (incl. achievements, milestones and break days), `extras` (room for future sections) and a
 *   SHA-256 `checksum` over everything else, so a damaged or cut-off file is always noticed.
 * - v4 (B03a): the same layout; the hero now carries `rpg.stable` (freezes with their dates, XP per title, fixed quests,
 *   golden days, boss tiers, surprise bookkeeping, the freeze compensation). The version goes up so that an app from
 *   before B03a refuses the file ("made by a newer version", before anything changes) instead of reading the hero
 *   without these records and later saving it without them. v1–v3 files still restore; their hero is migrated once.
 *   (v3 files written by the B03a test builds 102–107 may already hold `rpg.stable`; they restore exactly as well.)
 * - v5 (B03b): the same layout; `rpg.stable` also holds the one day rule: the switch-over moment (`dayRule`, `dayRuleAt`),
 *   the time zones the phone was in (`zones`, so a settled game day never moves after travelling) and when each rolled
 *   log happened (`surpriseDays.*.times`, for redo just after 04:00). The B03a test builds (format 4) read hero JSON
 *   leniently and would drop these fields without a word, so the version goes up and they refuse the file instead.
 *   v1–v4 files still restore; their hero switches to the day rule once, from the restore on.
 * - v6 (B04b): the same layout; logs carry the operation that made them (`opId`, also Claude's operation_id) and items
 *   and logs keep fields from the online profile this app doesn't know (`extra`); `extras.operations` holds the phone's
 *   operation records. An app from before B04b would drop all of these without a word (and could then count a retried
 *   operation twice), so the version goes up and those apps refuse the file. v1–v5 files still restore.
 *   NOT in backups, on purpose: the outbox (operations not yet sent), sync cursors and the device id: they belong to one
 *   phone and one save history, and are never carried into another one.
 * - v7 (B17 closeout F06): the same layout; titles may carry a favourite `quote`. A title without one is written exactly
 *   as before (`@EncodeDefault(NEVER)`), so older files and their seals are unchanged. An app from before B17 would drop a
 *   quote without a word (and its recomputed seal could not match), so the version goes up and those apps refuse the file
 *   ("made by a newer version", before anything changes). v1–v6 files still restore (including v6 files from Hobbies
 *   Test build 163, which could already hold a quote).
 * - v8 (B18): the same layout; titles may carry a `shelf` (Someday / abandoned, for ON_HOLD titles) and a `favorite`.
 *   Titles without them are written exactly as before, so older files and their seals are unchanged. An app from before
 *   B18 would drop both without a word (a Someday title would come back as a plain paused one), so the version goes up
 *   and those apps refuse the file. v1–v7 files still restore; their ON_HOLD titles read as Paused.
 * - v9 (B20, D63/D64, owner-approved 2026-12-03): the same layout; titles may carry a `length` estimate and the hero's
 *   stable rewards may hold `bosses` (one boss run per title). Titles without a length are written exactly as before, so
 *   older files and their seals are unchanged. An app from before B20 would drop both without a word, so the version
 *   goes up and those apps refuse the file. v1–v8 files still restore (no lengths; bosses get a run on the next round).
 * - v10 (B21, D66–D70, owner-approved 2026-12-04): the same layout; the hero's stable rewards may hold `runs` (each
 *   title's runs and its completion records: dates, progress, rating, note, quote, rewards) and `runsFrom`, and replay
 *   boss runs/tiers under `<id>:r<n>`; titles may be on the `CAUGHT_UP` shelf. An app from before B21 would drop the
 *   history without a word (and read a caught-up title as paused), so the version goes up and those apps refuse the file.
 *   v1–v9 files still restore; their finished titles get a run-1 record on the next round (nothing earned changes).
 * - v11 (B22, D74/D77): the same layout; titles may carry `tags`. Titles without tags are written exactly as before, so
 *   older files and their seals are unchanged. An app from before B22 would drop the tags without a word, so the version
 *   goes up and those apps refuse the file. v1–v10 files still restore (no tags).
 * - v12 (P4-03 closeout F07, owner-approved 2026-12-07): the same layout; the appearance settings may carry `kobo`
 *   (whether the Kobo moment is on) and titles may sit on the `ARCHIVED` / `ARCHIVED_PICK` shelves of a switched-off
 *   moment. A format-11 app (Hobbies Test 231–237) would drop `kobo` without a word (a restored "Kobo on" would come back
 *   as off and archive the Kobo titles), so the version goes up and those apps refuse the file. v1–v11 files still
 *   restore exactly; a v11 file without `kobo` means Kobo off, as since P4-03.
 * - v13 (P4-07, D141, owner-approved 2026-12-09): the same layout; the hero may carry `ledger` (the audit ledger of its
 *   rewards and spends, and `stable.speedFrom`). A format-12 app would drop both without a word, so the version goes up and
 *   those apps refuse the file. v1–v12 files still restore exactly (their seal is unchanged: an empty ledger is not
 *   written); their hero gets a `restore` checkpoint at the first change after the restore.
 * - v14 (P4-12a, D153, owner-approved 2026-12-11): the same layout; `extras.library` holds the picture manifest (see
 *   [com.hobbies.tracker.pictures.PictureEntry]): every owned picture, and whether its bytes must come along. A save
 *   without pictures writes no section. The bytes themselves are never inside this file: they are the phone's picture
 *   store, and copies in the backup folder's picture subfolder. A format-13 app would ignore the section (and a restore
 *   would keep pictures the save no longer has, or lose the ones it has), so the version goes up and those apps refuse
 *   the file. v1–v13 files still restore exactly; they leave the phone's current pictures as they are.
 * - v15 (P4-14b, D157/D158, owner-approved 2026-12-13): the same layout; the hero may carry `stable.favs` (favourite-hobby
 *   picks), `stable.looks` (class changes) and `stable.modes` (Cozy switches). A format-14 app would drop them without a
 *   word (the favourite's +20 % and the forgiven Cozy days would be lost), so the version goes up and those apps refuse
 *   the file. v1–v14 files still restore exactly (their seal is unchanged: empty lists are not written) and mean no
 *   favourite and Adventure.
 * - v16 (P5-01, D170, owner-approved 2026-12-13): the same layout; `extras.story` holds the story canon (see
 *   [com.hobbies.tracker.story.StoryBackup]): arcs, owed and unlocked chapters, locked and unlocked nodes, facts, choices,
 *   unlock records, media frontiers and `storyFrom`. A save whose story was never switched on writes no section (= no
 *   story). A format-15 app would ignore the section (and a restore would keep a story the save doesn't have), so the
 *   version goes up and those apps refuse the file. v1–v15 files still restore exactly; they hold no story: the story goes
 *   back to empty (only its switch-on moment stays) and owed chapters are rebuilt from the restored hero's triggers.
 * - v17 (P5-02b, D182/D183, owner GO 2026-12-14): the same layout; the hero may carry `stable.assign` / `stable.raids`
 *   (saved daily quests and weekly raids), `stable.questsFrom` / `stable.raidsFrom` (the switch-over) and `stable.goals`
 *   (personal goals, ids `goal_<32 hex>`), `stable.questFloor` / `stable.raidFloor` (past the newest dropped day / week, never moved back; closeout F01),
 *   and the ledger checkpoint `foldedIds` (`hash` = paid once net, `hash:n` = any other net count; closeout F05). A format-16 app would drop them without
 *   a word (saved days re-judged by the old rules, goals lost), so the version goes up and those apps refuse the file.
 *   v1–v16 files still restore exactly (empty fields are not written); they mean "not switched yet": the next reward
 *   round switches again from the next day, and days with claims but no record are rebuilt from the claims and closed.
 * - v18 (P5-03a, D184–D186, owner GO 2026-12-14): the same layout; the hero may carry `stable.winsFrom` (first wins and
 *   combos count from there; 0 = off, as P5-03a ships), per day `stable.surpriseDays.<day>.moms` / `.wins` (the moments
 *   seen and the frozen first-win/combo gold) and per recent gift `log` / `need` (what Undo checks). A format-17 app would
 *   drop them without a word (a redo could pay a different amount, Undo could not find a first win), so the version goes
 *   up and those apps refuse the file. v1–v17 files still restore exactly (empty fields are not written) and mean "off".
 *   ChatGPT closeout F02 (same format, unreleased): `stable.winsFloor` (days before it never pay a first win or combo;
 *   never moved back) and `stable.undoShort` entries now kept 8 days (a win's also while its day is open).
 * - v19 (P5-03b, D184/D187–D189, build GO under D198 after P5-03a merged): the same layout; the hero may carry `vault`
 *   (the reward vault: one line per shown reward, `vault:<rewardId>` / `vault:level:<n>` / `vault:shop:…` /
 *   `vault:legacy:<n>`, its state waiting / ready / revealed / revoked, its visibility level 1–4, and a folded count).
 *   A format-18 app would drop it without a word (unseen night / car rewards would be lost from view and big moments
 *   played again), so the version goes up and those apps refuse the file. v1–v18 files still restore exactly (an empty
 *   vault is not written); their night stash and big-moment queue move into the vault once, after a checked safety copy.
 */
/*
 * - v20 (P5-04a, D191–D195, build GO under D198 after P5-03b merged): the same layout; the hero may carry `identity` (the
 *   universal hero: `hid_` id, append-only versions with words, spec, candidate and sheet picture ids + SHA-256, and the
 *   `shown` pointer). A format-19 app would drop it without a word (the hero id would be lost, so a new one could be made
 *   and paid for again), so the version goes up and those apps refuse the file. v1–v19 files still restore exactly (an
 *   empty identity is not written); the sheet pictures themselves travel in the picture part (P4-12) as before.
 * - v21 (P5-05a, D200–D203, build GO under D198 after P5-04b merged): the same layout; the hero may carry `wardrobe` (owned
 *   peak tiers, worn pointers per slot, append-only evolution looks `wlk_<32 hex>` with their picture asset ids + SHA-256,
 *   per identity version the baseline peak, the last home purchase for its 2-minute Undo, undone-purchase counts and
 *   earned auras). Fitness looks are never in this file (only in the private box). A format-20 app would drop it without a
 *   word (owned tiers could flicker, a worn look and the evolution looks would be lost, a home Undo could pay twice), so the
 *   version goes up and those apps refuse the file. v1–v20 files still restore exactly (an empty wardrobe is not written);
 *   the wardrobe starts again at the next reward round (after its checked safety copy) and re-attaches looks whose
 *   pictures already exist (same job key, nothing asked again).
 * - v22 (P5-06a, D205–D208, D321, owner GO 2026-12-15): the same layout; the hero may carry `stable.encounters` (each
 *   title's fights: derived ids `enc:<item>[:r<k>]:s<ord>`, state, cause, family and tier fixed at the win, the locked stage
 *   plan, the frozen drop cap of a fight whose next season opened) and `stable.encountersFrom` (the activation moment).
 *   A format-21 app would drop them without a word (won fights and their frozen caps lost, so a new-season fight's drops
 *   could pay beside the old fight's), so the version goes up and those apps refuse the file. v1–v21 files still restore
 *   exactly (empty fields are not written) and mean "encounters off": nothing is rebuilt until the activation stamps again,
 *   and then only from saved records (same derived ids, nothing paid for the past).
 * - v23 (P5-08a, D215–D217, D222, D322, owner GO 2026-12-15): the same layout; the hero may carry `stable.companions` (each
 *   title's one companion: derived id `cmp:<item>`, trait seed, name, highest form, the forms reached `cfm:<item>:<form>`
 *   with their baseline and clip-shown flags), `stable.companionsFrom` (the rollout moment) and `stable.giftsFrom` (P5-10,
 *   0 until then). A format-22 app would drop them without a word (renames and waiting clips lost), so the version goes up
 *   and those apps refuse the file. v1–v22 files still restore exactly (empty fields are not written) and mean "no
 *   companions yet": the next round makes the rollout again (after its own checked safety copy), all baseline, no clips.
 *   P5-09 + P5-10 (D218, D219, D224) fill the two v23 fields reserved for them, `companions[*].life` (`cml:<item>:<n>`
 *   fell / revived) and `stable.giftsFrom`, without a new number (v24 below keeps them as they are): the first v23 app already refuses a file carrying either
 *   ("from a newer version of Hobbies", [com.hobbies.tracker.rpg.Companions.problem]), so no older app drops them silently.
 *   Expedition gifts are ordinary claims (`exp:<log>`) and ledger entries (class "companion").
 * - v24 (P5-11, D225–D228, D335, D336, owner GO 2026-12-15): the same layout; the hero may carry `cards` (the card book:
 *   rollout time, `legacy` counts, per-copy `acq` records, `used` lines, folded counts, milestone entitlements
 *   `ent:card:…` with their derived `crd_` cards, catalog lines, favourites / revealed / spoiler fields and the switched-off
 *   milestone stamp). A format-23 app would drop it without a word (provenance lost, and a milestone grant could later
 *   look unexplained), so the version goes up and those apps refuse the file. v1–v23 files still restore exactly (an
 *   empty book is not written) and mean "cards not rolled out yet": the next round rolls out again after its own checked
 *   safety copy (back-filled from that file's ledger, the rest legacy). Sticker ids and counts never change.
 * - v25 (paid picture import, D385, P5-05a ChatGPT F05): the same layout; the hero's `wardrobe` may carry `key` (the hero's
 *   random look key, 64 hex, minted once; never online). Looks and jobs made after it are named with it, so none can be
 *   worked out from the hero id. A format-24 app would drop it without a word (new looks would then be named from the hero
 *   id again and a lost look could be asked for again), so the version goes up and those apps refuse the file. v1–v24 files
 *   still restore exactly (no key is written): their looks keep their ids (rule 4), and the next look gets the key this
 *   phone kept outside the save for that hero (`wardrobe-keys.json`), or a new one. Imported paid pictures themselves add
 *   nothing new: wardrobe looks use the v21 fields, bosses and companions only the picture library (P4-12 picture part).
 */
/*
 * - v26 (P5-14b, D236–D238, D475–D479, owner G20 card 2026-12-16; numbered after the paid picture import's v25): the same
 *   layout; `extras.packs` holds the card packs on the phone (see [com.hobbies.tracker.rpg.CardPacks.Registry]): every
 *   installed or removed pack with its version, title, rights line, sets, every card it ever had (retired ones kept) with
 *   its picture's SHA-256 and library version, and its append-only drop steps (which cards were in earned drop pools from
 *   when). The pictures themselves travel in the picture part (P4-12) as `pack.<ns>.<id>` rows. A phone that never had a
 *   pack writes no section. A format-25 app would ignore the section (an exact restore would keep packs the save doesn't
 *   have, and a redo could draw from another pool), so the version goes up and those apps refuse the file. v1–v25 files
 *   still restore exactly; they say nothing about packs, so the phone's packs stay as they are (like pictures before v14).
 * - v27 (P6-01a turn 2, D241, D243, D447, D448; save chain after P5-14b): the same layout; `extras.story` is story
 *   version 2 (see [com.hobbies.tracker.story.StoryBackup]): a node may carry `lang`, `src` (the writer job id and validator
 *   version that produced its text) and `panels` (its panel script), and the canon may carry `scenesFrom` (the story
 *   engine's scene clock) and `tickets` (the story desk's writer requests: tries, stored job ids, open requests). A
 *   format-26 app would refuse the new fields only by luck of its strict decoder and could not tell the versions apart, so
 *   the version goes up and those apps refuse the file. v16–v26 story sections (version 1) still restore exactly: read
 *   with P5-01's exact spelling and upgraded in memory (defaults: `lang` en, no `src`, no panels, engine off, no tickets).
 * - v28 (P6-04a save part, D244, D247, D403; save chain after P6-01a turn 2): the same layout; `extras.story` is story
 *   version 3: the canon may carry `memoriesFrom` (the memory clock) and `memories` (what the characters remember: minted
 *   `mem_` ids, character, source, event ref, time, a short summary, scope and state; a deleted memory keeps only its id,
 *   source and ref). A format-27 app would refuse the new fields only by luck of its strict decoder, so the version goes
 *   up and those apps refuse the file. v27 story sections (version 2) are read with P6-01a turn 2's exact spelling and
 *   v16–v26 ones (version 1) with P5-01's, then upgraded in memory (no memories, clock off). After a restore this phone's
 *   deleted-memory list (kept outside the save) deletes those memories again.
 * - v29 (P6-08+09 save part, D263, D430, D443; save chain after P6-04a): the same layout; the hero's `stable` may carry
 *   `collectionsFrom` (the collection reward clock, stamped once when the museum switches on), `colDone` (one mark per
 *   completed collection set: slug, the time it was first seen complete and whether its completion gold was paid) and
 *   `collectionsOff` (the player's opt-out). Collection rewards themselves are ordinary claimed ids (`col:<set>:<n>`) and
 *   ledger lines of class `collection`. A format-28 app would drop the new fields when it rewrites the hero (its
 *   decoder skips unknown keys), so a later redo could pay a set twice; the version goes up and those apps refuse the
 *   file. v1–v28 files still restore exactly: they carry none of the fields, so the clock is off until this phone stamps
 *   it again after the restore (only completions after that new stamp pay). A collection field in a file older than 29 is
 *   refused, like cards before 24.
 * - v30 (media cards A, D630–D634; save chain after P6-08+09): the same layout; the hero's `cards` may carry `media` (the
 *   phone-only media card block, see [com.hobbies.tracker.rpg.MediaCards]): its switch-on time, each title's frozen card
 *   list (card names, tiers, unlock steps, routes), the step each title had reached when first judged, and every media card
 *   granted (earned, dropped or bought, with its claim). The online hero row never carries it. A format-29 app would drop
 *   the block when it rewrites the hero (its decoder skips unknown keys), so its cards would lose their source and a redo
 *   could pay twice; the version goes up and those apps refuse the file. v1–v29 files still restore exactly with an empty
 *   block; a `media` key in a file older than 30 is refused.
 * - v31 (media cards C2, D650–D657): the same layout; a frozen media card may carry its back texts (`why` the settled tier
 *   reason, `src` 0–2 https sources, `role`, `scene`). A format-30 app would drop them when it rewrites the hero, so the
 *   version goes up and those apps refuse the file. v1–v30 files restore exactly (cards without backs); any of these
 *   keys in a file older than 31 is refused.
 * - v32 (P6-11b, D269 A, D685–D687; save chain after media cards C2): the same layout; the hero's `stable` may carry
 *   `ascend`, the owner's opt-in ascension marks (rank, time, rules version, cancel), append-only and looks only (no
 *   claim, gold or number). A format-31 app would drop them when it rewrites the hero, so a held rank would vanish; the
 *   version goes up and those apps refuse the file. v1–v31 files restore exactly with no marks (ranks stay reached and
 *   can be taken again); an `ascend` key in a file older than 32 is refused, and damaged marks refuse the file.
 * - v33 (P7-08 history import, D351, D720–D724; save chain after P6-11b): the same layout; a title may carry `importId`
 *   (`imp_<32 hex>`, the history import it came from) and `importBase` (what it was like at that import, see
 *   [com.hobbies.tracker.importx.Imports.Base]); both are left out while null, so every other title is written exactly as
 *   before. A format-32 app would drop them when it rewrites a title, so imported history would start paying as if it
 *   had been done in Hobbies; the version goes up and those apps refuse the file. v1–v32 files restore exactly (no
 *   imports); an import key in a file older than 33 is refused, and a damaged marker (one part only, a wrong id or base)
 *   refuses the file.
 */
object BackupFormat {
    const val CURRENT = 33
    /** P7-08: the first format whose titles may carry an import marker. */
    const val IMPORTS_SINCE = 33

    /** C2: whether any saved media card names a format-31 key (`why`, `src`, `role`, `scene`), whatever its value. */
    internal fun backKeys(rpg: kotlinx.serialization.json.JsonElement?): Boolean {
        val sets = (((rpg as? kotlinx.serialization.json.JsonObject)?.get("cards") as? kotlinx.serialization.json.JsonObject)
            ?.get("media") as? kotlinx.serialization.json.JsonObject)?.get("sets") as? kotlinx.serialization.json.JsonObject ?: return false
        return sets.values.any { set ->
            ((set as? kotlinx.serialization.json.JsonObject)?.get("cards") as? kotlinx.serialization.json.JsonArray)?.any { c ->
                (c as? kotlinx.serialization.json.JsonObject)?.keys?.any { it in BACK_KEYS } == true
            } == true
        }
    }
    private val BACK_KEYS = setOf("why", "src", "role", "scene")
    const val FORMAT_ID = "hobbies-backup"
    const val ENV_PRODUCTION = "production"
    const val ENV_TEST = "test"
    /** Far above any real save (a few MB at most), low enough to never run the phone out of memory. */
    const val MAX_BYTES = 50L * 1024 * 1024

    /** For reading: tolerant of fields an older app didn't write. */
    val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    /** For checksums and fingerprints: one fixed, compact spelling. */
    private val canon = Json { encodeDefaults = true; explicitNulls = true }

    fun environment(isTestApp: Boolean) = if (isTestApp) ENV_TEST else ENV_PRODUCTION

    /** A complete, sealed backup in the current format. */
    fun make(
        items: List<Item>,
        logs: List<LogEntry>,
        hero: RpgState,
        settings: PortableSettings,
        isTestApp: Boolean,
        appVersion: String,
        now: Long,
        extras: Map<String, JsonElement> = emptyMap(),
    ): BackupData = seal(
        BackupData(
            version = CURRENT,
            items = items.sortedBy { it.id },
            logs = logs.sortedBy { it.id },
            rpg = canon.encodeToJsonElement(RpgState.serializer(), hero),
            format = FORMAT_ID,
            environment = environment(isTestApp),
            createdAt = now,
            appVersion = appVersion,
            settings = settings,
            extras = extras,
        )
    )

    /**
     * B04a (B03b carry-forward): the one-day-rule switch-over moment of a save WITHOUT a hero (`Settings.dayRuleAt`).
     * It goes in `extras` on purpose, without a new format number: B03b builds (format 5) keep `extras` as they are, so
     * their seal still matches and they restore such a file exactly as before (they just don't use this value, which is
     * what they did anyway). B04a builds put it back on restore. Heroes keep their own moment in `rpg.stable.dayRuleAt`.
     */
    const val EXTRA_DAY_RULE_AT = "dayRuleAt"

    fun dayRuleExtras(dayRuleAt: Long): Map<String, JsonElement> =
        if (dayRuleAt > 0) mapOf(EXTRA_DAY_RULE_AT to kotlinx.serialization.json.JsonPrimitive(dayRuleAt)) else emptyMap()

    fun dayRuleAtOf(d: BackupData): Long? =
        (d.extras[EXTRA_DAY_RULE_AT] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()?.takeIf { it > 0 }

    /**
     * B12: the appearance preferences ([com.hobbies.tracker.data.UiPrefs]) in `extras.ui`, without a new format number,
     * like [EXTRA_DAY_RULE_AT]: older builds keep `extras` as it is, so their seal still matches and they restore such a
     * file exactly as before (they just don't use the look). A backup without it leaves the current look unchanged.
     */
    const val EXTRA_UI = "ui"

    fun uiExtras(uiText: String?): Map<String, JsonElement> =
        if (uiText == null) emptyMap() else mapOf(EXTRA_UI to json.parseToJsonElement(uiText))

    /** The look a backup holds, in its fixed spelling, or null when it has none (older backups). */
    fun uiOf(d: BackupData): String? =
        com.hobbies.tracker.data.UiPrefs.fromJson(d.extras[EXTRA_UI])?.let { com.hobbies.tracker.data.UiPrefs.encode(it) }

    /** B04b: the phone's operation records in `extras.operations`. */
    const val EXTRA_OPERATIONS = "operations"
    private val opsSerializer = kotlinx.serialization.builtins.ListSerializer(com.hobbies.tracker.data.OpRecord.serializer())

    fun opsExtras(ops: List<com.hobbies.tracker.data.OpRecord>): Map<String, JsonElement> =
        if (ops.isEmpty()) emptyMap() else mapOf(EXTRA_OPERATIONS to canon.encodeToJsonElement(opsSerializer, ops.sortedBy { it.opId }))

    fun opsOf(d: BackupData): List<com.hobbies.tracker.data.OpRecord>? =
        d.extras[EXTRA_OPERATIONS]?.let { runCatching { json.decodeFromJsonElement(opsSerializer, it) }.getOrNull() }

    /** P4-12a (D153): the picture manifest in `extras.library` (format 14 and newer). */
    const val EXTRA_LIBRARY = "library"
    const val LIBRARY_SINCE = 14

    fun libraryExtras(entries: List<com.hobbies.tracker.pictures.PictureEntry>): Map<String, JsonElement> =
        if (entries.isEmpty()) emptyMap() else mapOf(EXTRA_LIBRARY to com.hobbies.tracker.pictures.PictureManifest.encode(entries))

    /**
     * The pictures a backup holds: null for a backup made before format 14 (it says nothing about pictures, so a restore
     * leaves the phone's pictures as they are); an empty list for a format-14 save without pictures. Throws when the
     * section is damaged ([BackupCheck.inspect] refuses such a file before anything changes).
     */
    fun libraryOf(d: BackupData): List<com.hobbies.tracker.pictures.PictureEntry>? {
        if (d.version < LIBRARY_SINCE) return null
        val e = d.extras[EXTRA_LIBRARY] ?: return emptyList()
        return com.hobbies.tracker.pictures.PictureManifest.decode(e)
    }

    /** P5-14b (D475): the card pack registry in `extras.packs` (format 26 and newer). */
    const val EXTRA_PACKS = "packs"
    const val PACKS_SINCE = 26

    fun packsExtras(r: com.hobbies.tracker.rpg.CardPacks.Registry): Map<String, JsonElement> =
        if (r.empty) emptyMap() else mapOf(EXTRA_PACKS to json.parseToJsonElement(com.hobbies.tracker.rpg.CardPacks.encode(r)))

    /**
     * The card packs a backup holds: null for a backup made before format 26 (it says nothing about packs, so a restore
     * leaves the phone's packs as they are); an empty registry for a format-26 save without packs. Throws when the section
     * is damaged or not exactly this app's schema ([BackupCheck.inspect] refuses such a file before anything changes).
     */
    /**
     * ChatGPT F06: the card packs and the picture list of one backup must agree, or the file is refused whole.
     * - Format 26 and newer: every card any pack ever had (retired cards and removed packs too) has its picture row
     *   `pack.<ns>.<id>` at its picture version, with the same SHA-256, size, type, sides, kind `card` and owner
     *   `cpk:<ns>:<id>`; every `pack.*` or `cpk:` row belongs to a known card at that version or an older one (an
     *   update's earlier picture).
     * - Older formats: no `pack.*` row or `cpk:` owner at all (no app before format 26 wrote one), so a restore that keeps
     *   the phone's pack rows can never be overruled by a row of the same name in the file.
     */
    fun packPicturesProblem(packs: com.hobbies.tracker.rpg.CardPacks.Registry?, library: List<com.hobbies.tracker.pictures.PictureEntry>?): String? {
        val CP = com.hobbies.tracker.rpg.CardPacks
        fun packRow(e: com.hobbies.tracker.pictures.PictureEntry) = e.assetId.startsWith("pack.") || e.refs.any { it.startsWith("cpk:") }
        val rows = library.orEmpty()
        if (packs == null) return if (rows.any(::packRow)) "card pack pictures in a file from before card packs" else null
        val byKey = rows.associateBy { it.assetId to it.version }
        val known = HashMap<String, Pair<String, Int>>() // asset id -> (owner ref, newest picture version)
        for (p in packs.packs) for (c in p.cards) {
            val id = CP.assetId(p.ns, c.id)
            val ref = CP.ref(p.ns, c.id)
            known[id] = ref to c.av
            val e = byKey[id to c.av] ?: return "a card pack picture is missing"
            if (e.sha256 != c.sha256 || e.bytes != c.bytes || e.mime != c.mime || e.width != c.width || e.height != c.height || e.kind != com.hobbies.tracker.rpg.CardPackStore.KIND || ref !in e.refs)
                return "a card pack picture doesn't match its card"
        }
        for (e in rows.filter(::packRow)) {
            val k = known[e.assetId] ?: return "a card pack picture without its card"
            if (e.version > k.second || e.refs != listOf(k.first) || e.kind != com.hobbies.tracker.rpg.CardPackStore.KIND) return "a card pack picture without its card"
        }
        return null
    }

    fun packsOf(d: BackupData): com.hobbies.tracker.rpg.CardPacks.Registry? {
        if (d.version < PACKS_SINCE) return if (d.extras[EXTRA_PACKS] != null) throw IllegalArgumentException("card packs in an older file") else null
        val e = d.extras[EXTRA_PACKS] ?: return com.hobbies.tracker.rpg.CardPacks.Registry()
        val r = com.hobbies.tracker.rpg.CardPacks.decode(e.toString())
        if (r.empty) throw IllegalArgumentException("an empty card pack section")
        // Exactly this app's spelling (no quoted numbers, no written-out defaults): what restores is what was saved.
        if (json.parseToJsonElement(com.hobbies.tracker.rpg.CardPacks.encode(r)) != e) throw IllegalArgumentException("a card pack section in another spelling")
        return r
    }

    /** P5-01 (D170): the story canon in `extras.story` (format 16 and newer). */
    const val EXTRA_STORY = "story"
    const val STORY_SINCE = 16

    fun storyExtras(s: com.hobbies.tracker.story.StoryState): Map<String, JsonElement> =
        if (s.isEmpty) emptyMap() else mapOf(EXTRA_STORY to com.hobbies.tracker.story.StoryBackup.encode(s))

    /**
     * The story a backup holds: null for a backup made before format 16 (it knows nothing about the story); the empty
     * canon for a format-16 save without a section. Throws when the section is damaged ([BackupCheck.inspect] refuses
     * such a file before anything changes).
     */
    fun storyOf(d: BackupData): com.hobbies.tracker.story.StoryState? {
        if (d.version < STORY_SINCE) return null
        val e = d.extras[EXTRA_STORY] ?: return com.hobbies.tracker.story.StoryState()
        // P6-01a turn 2 (D448): formats 16–26 hold story version 1 (P5-01's spelling, upgraded on read); 27 version 2; 28+ version 3 (P6-04a save part, D403: memories).
        return com.hobbies.tracker.story.StoryBackup.decode(e, d.version)
    }

    /**
     * P4-12b (D159): which encrypted private box copy belongs with this save, in `extras.privateBox` (no format bump, like
     * [EXTRA_UI]: an older app keeps `extras` as it is, so the seal matches, and it simply restores the game only, which is
     * the default anyway). Only {boxId, keyId, run, sha256}: nothing about the box's contents, size or dates.
     */
    const val EXTRA_PRIVATE_BOX = "privateBox"

    fun privateBoxExtras(p: com.hobbies.tracker.privatebox.BoxPointer?): Map<String, JsonElement> =
        if (p == null) emptyMap() else mapOf(EXTRA_PRIVATE_BOX to canon.encodeToJsonElement(com.hobbies.tracker.privatebox.BoxPointer.serializer(), p))

    /** The box pointer a backup carries, or null (none, or unreadable: a damaged pointer only means "no box part"). */
    fun privateBoxOf(d: BackupData): com.hobbies.tracker.privatebox.BoxPointer? =
        d.extras[EXTRA_PRIVATE_BOX]?.let { runCatching { json.decodeFromJsonElement(com.hobbies.tracker.privatebox.BoxPointer.serializer(), it) }.getOrNull() }

    fun seal(d: BackupData): BackupData = d.copy(checksum = checksumOf(d))

    fun checksumOf(d: BackupData): String = sha256(canon.encodeToString(BackupData.serializer(), d.copy(checksum = null)))

    fun encode(d: BackupData): String = json.encodeToString(BackupData.serializer(), d)

    fun decode(text: String): BackupData = json.decodeFromString(BackupData.serializer(), text)

    fun decodeHero(e: JsonElement): RpgState = json.decodeFromJsonElement(RpgState.serializer(), e)

    internal fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /**
     * One number for "the whole save": items, logs, hero and settings, in a fixed order.
     * Used to prove that what was restored is exactly what the backup holds.
     */
    fun fingerprint(items: List<Item>, logs: List<LogEntry>, hero: RpgState?, settings: PortableSettings?): String {
        val sb = StringBuilder()
        items.sortedBy { it.id }.forEach { sb.append(canon.encodeToString(Item.serializer(), it)).append('\n') }
        sb.append("--logs\n")
        logs.sortedBy { it.id }.forEach { sb.append(canon.encodeToString(LogEntry.serializer(), it)).append('\n') }
        sb.append("--hero\n")
        if (hero != null) sb.append(canon.encodeToString(RpgState.serializer(), hero.normalized()))
        sb.append("\n--settings\n")
        if (settings != null) sb.append(canon.encodeToString(PortableSettings.serializer(), settings.normalized()))
        return sha256(sb.toString())
    }

    private fun RpgState.normalized() = copy(
        perks = perks.toSortedMap(), stickers = stickers.toSortedMap(), claimed = claimed.toSortedSet(),
        recentSurprises = recentSurprises.toSortedMap(),
        // B03a: the stable reward inputs travel inside the hero; their maps get a fixed order too.
        stable = stable.copy(
            xp = stable.xp.toSortedMap(), quests = stable.quests.toSortedMap(), golden = stable.golden.toSortedMap(),
            tiers = stable.tiers.toSortedMap(), surpriseDays = stable.surpriseDays.toSortedMap(),
            bosses = stable.bosses.toSortedMap(), runs = stable.runs.toSortedMap(),
            // P5-02b review F5: the saved quest days and raid weeks get a fixed order too.
            assign = stable.assign.toSortedMap(), raids = stable.raids.toSortedMap(),
        ),
    )
}

/**
 * The settings that belong to "your save" and are the same on any phone. What is NOT here, on purpose:
 * - secrets (game-info key, Steam key, Trakt and PlayStation tokens): they live in the separate secret store;
 * - this phone only: car Bluetooth, chosen backup file or folder, widget choices, running timer, undo, snooze;
 * - permissions (notification access, accessibility, usage access): Android asks for them again on a new phone.
 * Every field is optional, so newer apps can add fields and older backups still read.
 */
@Serializable
data class PortableSettings(
    val dailyGoal: Int? = null,
    val bedtimeEnabled: Boolean? = null,
    val bedtimeHour: Int? = null,
    val bedtimeMinute: Int? = null,
    val bedtimeEpisodes: Int? = null,
    val streakFreeze: Boolean? = null,
    val windDown: Boolean? = null,
    val windDownDnd: Boolean? = null,
    val autoOpenListen: Boolean? = null,
    val driveEndPrompt: Boolean? = null,
    val listenPackage: String? = null,
    val mihonPackage: String? = null,
    val anilistUser: String? = null,
    val steamId: String? = null,
    val listenSync: Boolean? = null,
    val shortsBlock: Boolean? = null,
    val weeklyRecap: Boolean? = null,
    val scrollApps: List<String>? = null,
    /** Achievements unlocked (ids). */
    val achievements: List<String>? = null,
    /** "at|emoji|text" lines. */
    val milestones: List<String>? = null,
    val pauseDays: String? = null,
    val pausedSince: String? = null,
    val caught: Int? = null,
    val caughtWeek: String? = null,
    val caughtPrevWeek: String? = null,
    val choseHobby: Int? = null,
    val blockCount: Int? = null,
) {
    fun normalized() = copy(
        scrollApps = scrollApps?.sorted(), achievements = achievements?.sorted(),
        milestones = milestones?.sortedWith(compareByDescending<String> { it.substringBefore('|').toLongOrNull() ?: 0L }.thenBy { it }),
    )

    /** These values, with [base] filling in every field this one doesn't have. */
    fun over(base: PortableSettings) = PortableSettings(
        dailyGoal = dailyGoal ?: base.dailyGoal, bedtimeEnabled = bedtimeEnabled ?: base.bedtimeEnabled,
        bedtimeHour = bedtimeHour ?: base.bedtimeHour, bedtimeMinute = bedtimeMinute ?: base.bedtimeMinute,
        bedtimeEpisodes = bedtimeEpisodes ?: base.bedtimeEpisodes, streakFreeze = streakFreeze ?: base.streakFreeze,
        windDown = windDown ?: base.windDown, windDownDnd = windDownDnd ?: base.windDownDnd,
        autoOpenListen = autoOpenListen ?: base.autoOpenListen, driveEndPrompt = driveEndPrompt ?: base.driveEndPrompt,
        listenPackage = listenPackage ?: base.listenPackage, mihonPackage = mihonPackage ?: base.mihonPackage,
        anilistUser = anilistUser ?: base.anilistUser, steamId = steamId ?: base.steamId,
        listenSync = listenSync ?: base.listenSync, shortsBlock = shortsBlock ?: base.shortsBlock,
        weeklyRecap = weeklyRecap ?: base.weeklyRecap, scrollApps = scrollApps ?: base.scrollApps,
        achievements = achievements ?: base.achievements, milestones = milestones ?: base.milestones,
        pauseDays = pauseDays ?: base.pauseDays, pausedSince = pausedSince ?: base.pausedSince,
        caught = caught ?: base.caught, caughtWeek = caughtWeek ?: base.caughtWeek,
        caughtPrevWeek = caughtPrevWeek ?: base.caughtPrevWeek, choseHobby = choseHobby ?: base.choseHobby,
        blockCount = blockCount ?: base.blockCount,
    )

    companion object {
        fun from(s: Settings) = PortableSettings(
            dailyGoal = s.dailyGoal, bedtimeEnabled = s.bedtimeEnabled, bedtimeHour = s.bedtimeHour, bedtimeMinute = s.bedtimeMinute,
            bedtimeEpisodes = s.bedtimeEpisodes, streakFreeze = s.streakFreeze, windDown = s.windDown, windDownDnd = s.windDownDnd,
            autoOpenListen = s.autoOpenListen, driveEndPrompt = s.driveEndPrompt, listenPackage = s.listenPackage,
            mihonPackage = s.mihonPackage, anilistUser = s.anilistUser, steamId = s.steamId, listenSync = s.listenSync,
            shortsBlock = s.shortsBlock, weeklyRecap = s.weeklyRecap, scrollApps = s.scrollApps.sorted(),
            achievements = s.unlocked.sorted(), milestones = s.milestones.toList(), pauseDays = s.pauseDays,
            pausedSince = s.pausedSince, caught = s.caught, caughtWeek = s.caughtWeek, caughtPrevWeek = s.caughtPrevWeek,
            choseHobby = s.choseHobby, blockCount = s.blockCount,
        ).normalized()
    }
}

/** What a backup file holds, shown before anything is restored. */
data class BackupPreview(
    val version: Int,
    /** "production", "test" or null for older backups without a label. */
    val environment: String?,
    val createdAt: Long?,
    val appVersion: String?,
    val items: Int,
    val logs: Int,
    val hasHero: Boolean,
    /** The backup has a hero file, even if no hero was chosen yet in it; restoring then replaces the current hero too. */
    val heroIncluded: Boolean,
    val heroName: String?,
    val gold: Int?,
    val stickers: Int?,
    val hasSettings: Boolean,
    val verified: Boolean,
    /** P4-12a: pictures in the save (null = a backup from before format 14, which leaves the phone's pictures as they are). */
    val pictures: Int? = null,
    /** P4-12a: how many of them need their files (the rest are pending downloads). */
    val pictureFiles: Int? = null,
    /** P5-01: story chapters unlocked / owed in the save, counts only (null = a backup from before format 16, no story). */
    val storyUnlocked: Int? = null,
    val storyOwed: Int? = null,
    /** P5-14b: installed card packs in the save (null = a backup from before format 26: the phone's packs stay). */
    val cardPacks: Int? = null,
)

sealed interface Inspection {
    data class Ok(val data: BackupData, val preview: BackupPreview, val warnings: List<String>) : Inspection
    data class Problem(val reason: String) : Inspection
}

/**
 * Every check happens here, on the file's text, before anything on the phone is changed.
 * The seal (checksum) only proves a file wasn't damaged or edited by accident: anyone can recompute it, so it is
 * not proof of who made the file. The environment label inside it is what separates real and test backups.
 */
object BackupCheck {
    /** Test fixtures carry `"synthetic": true`; older ones are recognised by their made-up titles. */
    fun isSynthetic(text: String, data: BackupData): Boolean {
        val marked = runCatching {
            (kotlinx.serialization.json.Json.parseToJsonElement(text) as? kotlinx.serialization.json.JsonObject)
                ?.get("synthetic")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content == "true" } == true
        }.getOrDefault(false)
        val madeUp = data.items.isNotEmpty() && data.items.all { it.title.startsWith("Test ") && it.description == "Synthetic test title" }
        return marked || madeUp
    }

    /**
     * Bug Check dry run (D380): a bedtime outside the clock would stop the reminder (and the app start) from working. Such a
     * backup is refused whole, on purpose also an older one (format 1-24) that carries one: the phone reads its own stored
     * bedtime clamped (`Settings.clockHour`), so its own backups and safety copies never carry one.
     */
    fun settingsProblem(data: BackupData): String? {
        val p = data.settings ?: return null
        return if (p.bedtimeHour?.let { it !in 0..23 } == true || p.bedtimeMinute?.let { it !in 0..59 } == true)
            "This backup has a bedtime that isn't a real time of day." else null
    }

    /** [current]: the newest format this app reads (a parameter only so tests can play an older app; always [BackupFormat.CURRENT]). */
    fun inspect(text: String, isTestApp: Boolean, current: Int = BackupFormat.CURRENT): Inspection {
        if (text.length.toLong() > BackupFormat.MAX_BYTES) return Inspection.Problem("This file is too big to be a Hobbies backup.")
        if (text.isBlank()) return Inspection.Problem("This file is empty.")
        val data = try { BackupFormat.decode(text) } catch (e: Exception) {
            return Inspection.Problem("This file isn't a Hobbies backup, or it is damaged or incomplete.")
        }
        if (data.version < 1) return Inspection.Problem("This file isn't a Hobbies backup.")
        if (data.version > current) return Inspection.Problem("This backup was made by a newer version of Hobbies. Update the app first.")
        val warnings = mutableListOf<String>()
        var verified = false
        if (data.version >= 3) {
            if (data.format != BackupFormat.FORMAT_ID) return Inspection.Problem("This file isn't a Hobbies backup.")
            val sum = data.checksum ?: return Inspection.Problem("This backup is incomplete (its seal is missing).")
            if (sum != BackupFormat.checksumOf(data)) return Inspection.Problem("This backup is damaged or incomplete: its contents don't match its seal.")
            verified = true
            when (data.environment) {
                BackupFormat.ENV_TEST -> if (!isTestApp) return Inspection.Problem("This backup comes from Hobbies Test, the test app. It can't be restored into your real Hobbies app.")
                BackupFormat.ENV_PRODUCTION -> if (isTestApp) warnings += "This backup comes from your real Hobbies app. Restoring it here only changes Hobbies Test."
                else -> return Inspection.Problem("This backup has an unknown label.")
            }
        } else {
            warnings += "This is an older backup (format ${data.version}). It has no label and no seal, so Hobbies can't tell which app made it or whether it was changed. Check that it is the file you meant."
        }
        // Made-up test saves (fixtures) are marked, and the real app never accepts them, whatever their format.
        if (!isTestApp && isSynthetic(text, data)) return Inspection.Problem("This is a made-up test save for Hobbies Test. It can't be restored into your real Hobbies app.")
        // The contents must make sense on their own.
        if (data.items.any { it.id <= 0 }) return Inspection.Problem("This backup has titles without a valid number.")
        if (data.items.map { it.id }.toSet().size != data.items.size) return Inspection.Problem("This backup has the same title number twice.")
        if (data.logs.any { it.id <= 0 }) return Inspection.Problem("This backup has history entries without a valid number.")
        if (data.logs.map { it.id }.toSet().size != data.logs.size) return Inspection.Problem("This backup has the same history entry twice.")
        settingsProblem(data)?.let { return Inspection.Problem(it) }
        // P7-08 (D720): import markers only in a format-33 (or newer) file, and only whole and valid ones.
        if (data.items.any { com.hobbies.tracker.importx.Imports.isImported(it) } && data.version < BackupFormat.IMPORTS_SINCE)
            return Inspection.Problem("The titles in this backup are damaged: import marks in a format ${data.version} file.")
        if (data.items.any { !com.hobbies.tracker.importx.Imports.markerOk(it) })
            return Inspection.Problem("The titles in this backup are damaged: a broken import mark.")
        val ids = data.items.map { it.id }.toSet()
        val orphans = data.logs.count { it.itemId !in ids }
        if (orphans > 0) warnings += "$orphans history entr${if (orphans == 1) "y belongs" else "ies belong"} to titles that are no longer in the backup. They are kept as they are."
        val hero = data.rpg?.let { e ->
            try { BackupFormat.decodeHero(e) } catch (x: Exception) { return Inspection.Problem("The hero in this backup is damaged.") }
        }
        // P5-06a ChatGPT closeout F03: the saved fights must be valid, or nothing is restored.
        hero?.let { com.hobbies.tracker.rpg.Encounters.problem(it.stable) }?.let {
            return Inspection.Problem("The fights in this backup are damaged: $it.")
        }
        // P5-08a: the saved companions must be valid too, or nothing is restored.
        hero?.let { com.hobbies.tracker.rpg.Companions.problem(it.stable) }?.let {
            return Inspection.Problem("The companions in this backup are damaged: $it.")
        }
        // P5-11: the card book must be valid, and only a format-24 (or newer) file can carry one (strict: an older format
        // with cards is not a file any Hobbies made).
        hero?.let { com.hobbies.tracker.rpg.Cards.problem(it) }?.let {
            return Inspection.Problem("The cards in this backup are damaged: $it.")
        }
        if (hero != null && !hero.cards.empty && data.version < 24) return Inspection.Problem("The cards in this backup are damaged: cards in a format ${data.version} file.")
        // P6-08+09 save part (D430): the collection marks must be valid, and only a format-29 (or newer) file can carry them.
        hero?.let { com.hobbies.tracker.rpg.CollectionBook.problem(it) }?.let {
            return Inspection.Problem("The collections in this backup are damaged: $it.")
        }
        // ChatGPT F06: by the saved keys, not their values (a format 1-28 file never wrote any of them, not even a default).
        val stableKeys = ((data.rpg as? kotlinx.serialization.json.JsonObject)?.get("stable") as? kotlinx.serialization.json.JsonObject)?.keys.orEmpty()
        if (hero != null && data.version < 29 && (com.hobbies.tracker.rpg.CollectionBook.present(hero.stable) || stableKeys.any { it in com.hobbies.tracker.rpg.CollectionBook.FIELDS }))
            return Inspection.Problem("The collections in this backup are damaged: collection marks in a format ${data.version} file.")
        // P6-11b (D687): the ascension marks must be valid, and only a format-32 (or newer) file can carry them (by key too).
        hero?.let { com.hobbies.tracker.rpg.Ascension.problem(it) }?.let {
            return Inspection.Problem("The ascension ranks in this backup are damaged: $it.")
        }
        if (hero != null && data.version < 32 && (com.hobbies.tracker.rpg.Ascension.present(hero.stable) || com.hobbies.tracker.rpg.Ascension.FIELD in stableKeys))
            return Inspection.Problem("The ascension ranks in this backup are damaged: ascension marks in a format ${data.version} file.")
        // Media cards A (D630): only a format-30 (or newer) file can carry the media block, by its saved key (not its value).
        val cardKeys = (((data.rpg as? kotlinx.serialization.json.JsonObject)?.get("cards") as? kotlinx.serialization.json.JsonObject)?.keys).orEmpty()
        if (hero != null && data.version < 30 && (!hero.cards.media.empty || "media" in cardKeys))
            return Inspection.Problem("The cards in this backup are damaged: media cards in a format ${data.version} file.")
        // Media cards C2 (format 31): a card's back texts only in a format-31 (or newer) file, by the saved keys too.
        if (hero != null && data.version < 31 && (hero.cards.media.sets.values.any { s -> s.cards.any { com.hobbies.tracker.rpg.MediaCards.hasBack(it) } } ||
                BackupFormat.backKeys(data.rpg)))
            return Inspection.Problem("The cards in this backup are damaged: media card backs in a format ${data.version} file.")
        // D385: a look key appears only in format 25+; a malformed key is refused (never "fixed" into a new name).
        if (hero != null && hero.wardrobe.key.isNotEmpty() && (data.version < 25 || !com.hobbies.tracker.rpg.Wardrobe.KEY.matches(hero.wardrobe.key)))
            return Inspection.Problem("The hero looks in this backup are damaged: a wrong look key.")
        // P4-12a (D153): the picture manifest must be whole and valid, or nothing is restored.
        val pictures = try { BackupFormat.libraryOf(data) } catch (e: Exception) {
            return Inspection.Problem("The pictures list in this backup is damaged.")
        }
        if (pictures != null) com.hobbies.tracker.pictures.PictureManifest.problem(pictures)?.let {
            return Inspection.Problem("The pictures list in this backup is damaged: $it.")
        }
        // P5-01 (D170): the story canon must be exact and valid, or nothing is restored.
        val story = try { BackupFormat.storyOf(data) } catch (e: Exception) {
            return Inspection.Problem("The story in this backup is damaged.")
        }
        // P5-14b (D475): the card packs must be exact and valid, or nothing is restored.
        val packs = try { BackupFormat.packsOf(data) } catch (e: Exception) {
            return Inspection.Problem("The card packs in this backup are damaged.")
        }
        // ChatGPT F06: and they must match the picture list (a pack without its pictures would restore without art).
        BackupFormat.packPicturesProblem(packs, pictures)?.let { return Inspection.Problem("The card packs in this backup don't match its pictures ($it).") }
        if (data.items.isEmpty() && data.logs.isEmpty()) warnings += "This backup has no titles and no history."
        if (data.version < 2 || data.rpg == null) warnings += "This backup has no hero. Your current hero stays as it is."
        if (data.settings == null) warnings += "This backup has no settings or achievements. Your current ones stay as they are."
        val preview = BackupPreview(
            version = data.version,
            environment = data.environment,
            createdAt = data.createdAt.takeIf { it > 0 },
            appVersion = data.appVersion,
            items = data.items.size,
            logs = data.logs.size,
            hasHero = hero?.heroClass != null,
            heroIncluded = hero != null,
            heroName = hero?.takeIf { it.heroClass != null }?.name,
            gold = hero?.gold,
            stickers = hero?.stickers?.values?.count { it > 0 },
            hasSettings = data.settings != null,
            verified = verified,
            pictures = pictures?.size,
            pictureFiles = pictures?.let { com.hobbies.tracker.pictures.PictureManifest.neededFiles(it).size },
            storyUnlocked = story?.let { com.hobbies.tracker.story.StoryBackup.counts(it).unlocked },
            storyOwed = story?.let { com.hobbies.tracker.story.StoryBackup.counts(it).owed },
            cardPacks = packs?.packs?.count { it.installed },
        )
        return Inspection.Ok(data, preview, warnings)
    }
}
