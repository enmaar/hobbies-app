package com.hobbies.tracker.rpg

/**
 * P7-04a (design `reports/P7-04_design.md` §4.1, D277, D530): the hero section contract.
 *
 * For EVERY field of [RpgState] and [StableRewards] this table says what happens when the online hero replaces this
 * phone's (writer handover, profile recovery: [HeroBook.replaceFromCloud]) and whether it goes online in the hero row
 * ([RpgStore.cloudJson]). It encodes the rules `replaceFromCloud` had before P7-04a exactly (golden test
 * `P704aGoldenTest`); the guard test (`P704aGuardTest`) fails when a field is added, removed or renamed without being
 * classified here, and when the hero's encoding changes without a [HERO_FORMAT] raise.
 *
 * Rules for later save batches: a new hero section is classified in the same commit, and [HERO_FORMAT] rises with every
 * change of the hero's field list or encoding (the snapshot `app/src/test/resources/p704a/hero-formats.tsv` gets a new
 * line). A new exception to "claims, gold and stamps come from one source" is its own rule-5 change with a "from"
 * timestamp and an owner-visible decision, never a side effect of this table.
 */
object HeroSections {
    /**
     * The online hero's format (the `heroFormat` envelope key next to `summary`, never inside [RpgState], so no backup
     * format change). 1 = P7-04a's field list. 2 = P6-09 (`stable.collectionsFrom`, `colDone`, `collectionsOff`, with
     * backup format 29). 3 = media cards A (format 30). 4 = media cards C2 (format 31: media card backs; phone-only, the online
     * row's content is unchanged). 5 = P6-11b (format 32: `stable.ascend`, the opt-in ascension marks, sent online).
     * A missing `heroFormat` means 1.
     */
    const val HERO_FORMAT = 5

    /** The envelope key. */
    const val FORMAT_KEY = "heroFormat"

    enum class Policy {
        /** The online writer's value replaces this phone's. */
        ONLINE,
        /** Taken as the online copy has it (absent = empty), but never sent online by this phone. */
        ONLINE_NOT_SENT,
        /** Starts again from a checkpoint (the full old value stays in the checked kept copy first). */
        RESET,
        /** Never taken from online. */
        PHONE,
        /** An existing checked rule (named in [Field.rule]). */
        CUSTOM,
    }

    /** How a hero field goes online in the hero row. */
    enum class Sent { YES, NO, PART }

    /** [rule]: the checked function of a CUSTOM field (documentation and the golden test's exception list). */
    data class Field(val name: String, val policy: Policy, val sent: Sent, val rule: String = "")

    private fun on(vararg names: String) = names.map { Field(it, Policy.ONLINE, Sent.YES) }

    /** Every field of [RpgState], in declaration order. */
    val hero: List<Field> = on("heroClass", "name", "startedAt", "seed", "gold", "goldEarned", "shards", "home", "freezesBought",
        "packsOpened", "perks", "stickers", "claimed", "title", "lastLevel") +
        Field("pending", Policy.ONLINE_NOT_SENT, Sent.NO) +
        on("log", "surprisesFrom", "recentSurprises", "stash") +
        Field("stable", Policy.CUSTOM, Sent.YES, "per field: STABLE (Companions.forReplace for the companion fields)") +
        Field("ledger", Policy.RESET, Sent.NO, "D141 recovery checkpoint (Ledger.afterRestore through the import mark)") +
        Field("vault", Policy.PHONE, Sent.NO) +
        Field("identity", Policy.CUSTOM, Sent.YES, "Identity.forReplace + IdentityAnchor reservation") +
        Field("wardrobe", Policy.CUSTOM, Sent.PART, "Wardrobe.forReplace; Wardrobe.forCloud leaves out the key") +
        Field("cards", Policy.CUSTOM, Sent.PART, "Cards.forReplace + Cards.alignEnts + MediaCards.align (also revoke vault lines); Cards.forCloud sends shown parts only (never media)")

    /** The companion fields of [StableRewards] (one rule: [Companions.forReplace]). */
    val companionFields = setOf("companions", "companionsFrom", "giftsFrom")
    /** P6-09: the collection fields of [StableRewards] (taken from online as one set, only when they pass [CollectionBook.problem]). */
    val collectionFields = setOf("collectionsFrom", "colDone", "collectionsOff")
    /** P6-11b: the ascension marks (taken from online only when they pass [Ascension.problem] on the online hero). */
    val ascensionFields = setOf("ascend")

    /** Every field of [StableRewards], in declaration order. */
    val stable: List<Field> = listOf("version", "from", "fromDay", "peakLevel", "xpAdjust", "xp", "tokens", "frostGranted", "quests",
        "golden", "tiers", "surpriseFloor", "surpriseDays", "sinceChest", "pityOwed", "migration", "dayRule", "dayRuleAt", "zones",
        "bosses", "runs", "runsFrom", "speedFrom", "undoShort", "favs", "looks", "modes", "assign", "raids", "questsFrom", "raidsFrom",
        "goals", "questFloor", "raidFloor", "winsFrom", "winsFloor", "encounters", "encountersFrom", "companions", "companionsFrom",
        "giftsFrom", "collectionsFrom", "colDone", "collectionsOff", "ascend").map {
            when (it) {
                in companionFields -> Field(it, Policy.CUSTOM, Sent.YES, "Companions.forReplace")
                in collectionFields -> Field(it, Policy.CUSTOM, Sent.YES, "CollectionBook.forReplace")
                in ascensionFields -> Field(it, Policy.CUSTOM, Sent.YES, "Ascension.forReplace")
                else -> Field(it, Policy.ONLINE, Sent.YES)
            }
        }

    /**
     * The one-source list (design §4.1, N2): these come from the online hero as one set, so claims, gold and the stamps
     * that decide what is paid never mix two sources (R1 + R3). Asserted exactly by the golden test.
     */
    val oneSource: Set<String> = setOf("claimed", "gold", "goldEarned", "shards", "perks", "surprisesFrom", "recentSurprises", "stash") +
        stable.filter { it.name !in companionFields }.map { "stable.${it.name}" }

    /**
     * The phone's hero [cur] replaced by the online one [online] (design §4.1). [kept] is the identity already decided by
     * [Identity.forReplace] (its anchor reservation is written by [HeroBook] before this, because it touches a file).
     * The result is what was written before P7-04a, byte for byte (golden test), with one tightening: the ledger is
     * always the empty "start again" value (before, an online row carrying a ledger would have been taken; no client
     * ever sends one, [Ledger.forCloud]).
     */
    fun compose(cur: RpgState, online: RpgState, kept: HeroIdentity): RpgState {
        val sameHero = online.identity.empty || kept.id == online.identity.id
        // Applied in table order on top of the online hero (every ONLINE field is already the online value). `cards` goes
        // last: Cards.alignEnts reads the composed claims and vault.
        var acc = online
        for (f in hero) acc = when (f.policy) {
            Policy.ONLINE, Policy.ONLINE_NOT_SENT -> acc
            Policy.RESET -> acc.copy(ledger = RewardLedger())
            Policy.PHONE -> when (f.name) { "vault" -> acc.copy(vault = cur.vault); else -> error("unknown PHONE field ${f.name}") }
            Policy.CUSTOM -> when (f.name) {
                "stable" -> acc.copy(stable = Ascension.forReplace(online, CollectionBook.forReplace(Companions.forReplace(cur.stable, online.stable, sameHero = sameHero), online.claimed)))
                "identity" -> acc.copy(identity = kept)
                "wardrobe" -> acc.copy(wardrobe = Wardrobe.forReplace(cur.wardrobe, online.wardrobe, sameHero = sameHero))
                "cards" -> acc
                else -> error("unknown CUSTOM field ${f.name}")
            }
        }
        return MediaCards.align(Cards.alignEnts(acc.copy(cards = Cards.forReplace(cur.cards, online.cards))))
    }

    /**
     * What this phone sends online in the hero row (before the summary and [FORMAT_KEY] are added), driven by the table's
     * [Sent] column (ChatGPT closeout F05): YES as it is, NO as the empty value, PART through the field's own cloud rule.
     * A field marked NO or PART without a rule here stops every upload (and every test) at once. Byte-equal to the old
     * `Ledger.forCloud(st).copy(pending = emptyList())` (golden test).
     */
    fun forCloud(st: RpgState): RpgState {
        var acc = st
        for (f in hero) acc = when (f.sent) {
            Sent.YES -> acc
            Sent.NO -> when (f.name) {
                "pending" -> acc.copy(pending = emptyList())
                "ledger" -> acc.copy(ledger = RewardLedger())
                "vault" -> acc.copy(vault = RewardVault())
                else -> error("no cloud rule for the unsent field ${f.name}")
            }
            Sent.PART -> when (f.name) {
                "wardrobe" -> acc.copy(wardrobe = Wardrobe.forCloud(st.wardrobe))
                "cards" -> acc.copy(cards = Cards.forCloud(st.cards))
                else -> error("no cloud rule for the partly sent field ${f.name}")
            }
        }
        return acc
    }

    /**
     * ChatGPT F02 (P6-11b): the online hero as this phone reads it (one decoder for `RpgStore.canRead` and
     * `replaceFromCloud`). When only `stable.ascend` is malformed (wrong types, missing fields), the hero is read without
     * it (cosmetic marks; the ranks stay reached; [Ascension.forReplace] then checks well-formed marks). Any other damage
     * still refuses the hero. Backups stay strict: they never come through here.
     */
    fun decodeOnline(json: kotlinx.serialization.json.Json, o: kotlinx.serialization.json.JsonObject): RpgState? {
        val body = kotlinx.serialization.json.JsonObject(o - "summary")
        runCatching { json.decodeFromJsonElement(RpgState.serializer(), body) }.getOrNull()?.let { return it }
        val stable = body["stable"] as? kotlinx.serialization.json.JsonObject ?: return null
        if (Ascension.FIELD !in stable) return null
        val without = kotlinx.serialization.json.JsonObject(body + ("stable" to kotlinx.serialization.json.JsonObject(stable - Ascension.FIELD)))
        return runCatching { json.decodeFromJsonElement(RpgState.serializer(), without) }.getOrNull()
    }

    // ------------------------------------------------------------------ the format gate (design §4.2)

    /**
     * The format of an online hero envelope: missing = 1; a whole number >= 1 (also as text, parsed like `wireMin`) = that
     * number; anything else (malformed) = null, which counts as "newer than me".
     */
    fun formatOf(e: kotlinx.serialization.json.JsonElement?): Int? {
        val o = e as? kotlinx.serialization.json.JsonObject ?: return null
        // A missing key is format 1 (every hero before P7-04a). An explicit null is malformed (ChatGPT closeout F07).
        val v = o[FORMAT_KEY] ?: return 1
        if (v is kotlinx.serialization.json.JsonNull) return null
        val p = v as? kotlinx.serialization.json.JsonPrimitive ?: return null
        val text = p.content.trim()
        if (!Regex("[0-9]{1,6}").matches(text)) return null
        return text.toInt().takeIf { it >= 1 }
    }

    /** True when this app may not take over (replace with, claim or upload over) the online hero [e]: newer or malformed. */
    fun newerThanMe(e: kotlinx.serialization.json.JsonElement?): Boolean = formatOf(e)?.let { it > HERO_FORMAT } ?: true
}
