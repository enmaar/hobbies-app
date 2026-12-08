package com.hobbies.tracker.data

import com.hobbies.tracker.net.LinkInfo
import com.hobbies.tracker.net.MetaResult
import com.hobbies.tracker.net.ShareEntry
import com.hobbies.tracker.net.SharedLink
import java.text.Normalizer

/** B19: where a quick-added title goes. NOW = the current pick (the old pick moves to the top of Up next). */
enum class QuickDest(val label: String) { NOW("Now"), UP_NEXT("Up next"), SOMEDAY("✨ Someday") }

/** CHOOSE: matches were found, but they don't match the title the person typed, so none is used until one is tapped. */
enum class LookupState { NONE, LOADING, FOUND, CHOOSE, NOT_FOUND, OFFLINE }

/**
 * B19 closeout F02: "Add it anyway" for exactly these duplicates. It holds the draft, its title, its info and the ids of
 * the library titles (and earlier drafts of the same share) it was given for; when any of them changes it no longer
 * counts and Add waits again.
 */
data class DupAck(val draftKey: Int, val titleNorm: String, val metaKey: String?, val ids: Set<Long>, val repeatOf: Set<Int>)

/** B19 final closeout C02: how a save attempt ended, kept in the session so a recreated screen still gets it. */
sealed class SaveOutcome {
    data class Added(val message: String) : SaveOutcome()
    /** The duplicates of [title] changed meanwhile: nothing saved, the library is read again. */
    data class DuplicatesChanged(val title: String) : SaveOutcome()
    /** A backup is being restored: nothing saved. */
    object Busy : SaveOutcome()
    /** The save failed (an error): nothing saved. */
    object Error : SaveOutcome()
}

/** B19 closeout F04: where saving stands. Only EDITING can be changed, cancelled or saved. */
enum class SavePhase { EDITING, SAVING, DONE, CANCELLED }

/**
 * B19 closeout F04: one save at a time. [begin] lets exactly one Add through (a second tap, or "Add all" twice, gets
 * false); while SAVING, Cancel / back / edits are refused; a failed or refused save goes back to EDITING with the drafts
 * kept; DONE and CANCELLED are final.
 */
class QuickSaveGate {
    @Volatile var phase: SavePhase = SavePhase.EDITING
        private set
    val editable: Boolean get() = phase == SavePhase.EDITING
    @Synchronized fun begin(): Boolean { if (phase != SavePhase.EDITING) return false; phase = SavePhase.SAVING; return true }
    @Synchronized fun saved() { if (phase == SavePhase.SAVING) phase = SavePhase.DONE }
    @Synchronized fun notSaved() { if (phase == SavePhase.SAVING) phase = SavePhase.EDITING }
    @Synchronized fun cancel(): Boolean { if (phase != SavePhase.EDITING) return false; phase = SavePhase.CANCELLED; return true }
}

/**
 * B19: one title being prepared in Quick Add. Nothing here is saved until the person taps Add.
 * [rev] goes up with every change of the title or type made by the person. [lookId] names the look-up running now
 * (LOADING): a result is used only when it is for that look-up and the draft is still LOADING, so an edit (which stops
 * the look-up) or a newer search always wins and a draft never stays "looking up". [dupAck]: the person chose "Add
 * anyway" for exactly these duplicates (see [DupAck]).
 */
data class QuickDraft(
    val key: Int,
    val link: SharedLink? = null,
    val malformed: Boolean = false,
    val hint: String? = null,
    val title: String = "",
    val titleEdited: Boolean = false,
    val type: MediaType,
    val moment: Moment,
    val dest: QuickDest = QuickDest.UP_NEXT,
    val meta: MetaResult? = null,
    val choices: List<MetaResult> = emptyList(),
    val lookup: LookupState = LookupState.NONE,
    val note: String? = null,
    val rev: Int = 0,
    val lookId: Int = 0,
    val selected: Boolean = true,
    val dupAck: DupAck? = null,
    /**
     * P4-04 (D112, DEF-22): a name look-up found several possible titles. Add stays blocked for this draft until the person
     * taps a match or "No info" ([QuickAddRules.pick]), types their own title, or changes the type.
     */
    val needsChoice: Boolean = false,
    /** P4-04 closeout: the title the pending question was asked for; typing it again brings the question back. */
    val askedTitle: String? = null,
) {
    val ready: Boolean get() = title.isNotBlank()
}

/** A title already in the library (any moment, any place) that looks like the one being added. */
data class DupHit(val id: Long, val title: String, val moment: Moment, val place: Place, val sameSource: Boolean)

object QuickAddRules {
    /** The moment a kind of title goes to first (the person can change it). */
    fun momentFor(type: MediaType): Moment = when (type) {
        MediaType.AUDIOBOOK -> Moment.CAR
        MediaType.MANGA -> Moment.QUICK
        MediaType.EBOOK -> Moment.KOBO
        MediaType.GAME -> Moment.DECK
        MediaType.ANIME, MediaType.SERIES -> Moment.BEDTIME
    }

    /** The drafts for a share (or one empty draft for the "+" shortcut). [fallback]: the moment when nothing tells. */
    fun drafts(entries: List<ShareEntry>, fallback: Moment = Moment.QUICK): List<QuickDraft> =
        if (entries.isEmpty()) listOf(QuickDraft(key = 0, type = fallback.defaultType, moment = fallback))
        else entries.mapIndexed { n, e ->
            val type = e.link?.type ?: fallback.defaultType
            val moment = if (e.link?.type != null) momentFor(type) else fallback
            val canLook = e.link != null && e.link.kind != com.hobbies.tracker.net.LinkKind.UNSUPPORTED
            QuickDraft(
                key = n, link = e.link, malformed = e.malformed, hint = e.hint,
                title = (e.link?.slugTitle ?: e.hint).orEmpty(),
                type = type, moment = moment,
                lookup = if (canLook) LookupState.LOADING else LookupState.NONE,
                note = when {
                    e.malformed -> "This link looks broken, so nothing was looked up. Type the title."
                    e.link?.kind == com.hobbies.tracker.net.LinkKind.UNSUPPORTED -> "Hobbies doesn't know links from ${e.link.host}. Type the title."
                    else -> null
                },
            )
        }

    // ---------- Changes made by the person ----------

    /**
     * The person edits the title (B19 closeout F01). A running look-up stops (its answer is dropped). Info that no longer
     * matches the new title is removed (cover, ids, description), stays offered under "Info from" so the person can
     * keep it on purpose with one tap, and a new search can be started.
     */
    fun editTitle(d: QuickDraft, t: String): QuickDraft {
        val title = t.take(200)
        val stale = d.meta?.takeIf { !sameTitle(it.title, title) }
        val stopped = d.lookup == LookupState.LOADING
        // P4-04 closeout (D112): only a real change of title answers a pending "which one?" question; going back to the
        // title it was asked for (same type) asks again. Retyping the same title doesn't count as typing your own.
        val asked = d.askedTitle
        val stillAsk = asked != null && d.choices.isNotEmpty() && title.trim().equals(asked.trim(), ignoreCase = true)
        if (stillAsk) return d.copy(title = title, titleEdited = d.titleEdited || title.trim() != d.title.trim(), rev = d.rev + 1, dupAck = null,
            meta = null, needsChoice = true, lookup = LookupState.CHOOSE, note = com.hobbies.tracker.net.LinkLookup.WHICH_ONE)
        return d.copy(
            title = title, titleEdited = true, rev = d.rev + 1, dupAck = null, needsChoice = false,
            meta = if (stale != null) null else d.meta,
            choices = if (stale != null && stale !in d.choices) listOf(stale) + d.choices else d.choices,
            lookup = when { stopped -> LookupState.NONE; stale != null -> LookupState.CHOOSE; else -> d.lookup },
            note = when {
                stale != null -> "The info for \"${stale.title}\" was removed because your title is different. Tap it under Info from to keep it anyway."
                stopped -> null
                // The question was answered by the new title: its "which one?" note goes too.
                else -> d.note?.takeIf { it != com.hobbies.tracker.net.LinkLookup.WHICH_ONE }
            },
        )
    }

    /** Another type: the old match was for the old type, so it is dropped (a new look-up may start). */
    fun changeType(d: QuickDraft, t: MediaType): QuickDraft {
        if (t == d.type) return d
        val moment = if (t in d.moment.types) d.moment else momentFor(t)
        return d.copy(type = t, moment = moment, rev = d.rev + 1, meta = null, choices = emptyList(), lookup = LookupState.NONE, note = null, dupAck = null, needsChoice = false, askedTitle = null)
    }

    fun changeMoment(d: QuickDraft, m: Moment): QuickDraft = d.copy(moment = m, type = if (d.type in m.types) d.type else m.defaultType).let {
        if (it.type != d.type) it.copy(rev = d.rev + 1, meta = null, choices = emptyList(), lookup = LookupState.NONE, note = null, dupAck = null, needsChoice = false, askedTitle = null) else it
    }

    /** "Not this one?": the person picks another match (its title too, unless they typed their own). */
    /**
     * "Info from": the person picks a match, or No info. This is the explicit choice that keeps a typed title with info
     * under another name (F01). A running look-up stops.
     */
    fun pick(d: QuickDraft, m: MetaResult?) = d.copy(
        meta = m, title = if (m != null && !d.titleEdited) m.title else d.title, rev = d.rev + 1, dupAck = null, needsChoice = false, askedTitle = null,
        lookup = when { m != null -> LookupState.FOUND; d.choices.isNotEmpty() -> LookupState.CHOOSE; else -> LookupState.NONE },
        note = if (d.lookup == LookupState.LOADING) null else d.note,
    )

    /**
     * C01: a different link pasted into an existing draft. The draft becomes the new link's draft (same key and place),
     * but its look-up ids keep counting up from the old draft's (never back to 0), and any running look-up stops, so an
     * answer for the old link (or an older answer for the new one) can never land. Returns the draft, not yet looking up.
     */
    fun replaceLink(cur: QuickDraft, e: ShareEntry): QuickDraft =
        drafts(listOf(e), cur.moment).first().copy(key = cur.key, rev = cur.rev + 1, dest = cur.dest, lookId = cur.lookId, lookup = LookupState.NONE)

    /**
     * C02: after a save that didn't go through, a draft whose look-up answer was dropped while saving is usable again:
     * no longer "looking up", with a note that the info can be searched again.
     */
    fun afterFailedSave(d: QuickDraft): QuickDraft =
        if (d.lookup != LookupState.LOADING) d
        else d.copy(lookup = LookupState.NONE, lookId = d.lookId + 1, note = "The look-up stopped while saving. Tap \"Find cover & info\" to try again.")

    /** Starts a look-up: returns the draft (LOADING, a new [QuickDraft.lookId]) and the id its result must carry. */
    fun startLookup(d: QuickDraft): Pair<QuickDraft, Int> = (d.lookId + 1).let { id -> d.copy(lookup = LookupState.LOADING, note = null, lookId = id) to id }

    /**
     * A look-up result arrives. Dropped (the draft is returned unchanged) unless it is for the look-up running now
     * ([lookId], still LOADING): an edit, a type change, a pick or a newer search since then always wins. A title typed
     * by the person is never replaced, and info is used with it only when it matches it; otherwise the matches are
     * offered and none is used until the person taps one (F01).
     */
    fun applyLookup(d: QuickDraft, lookId: Int, info: LinkInfo): QuickDraft {
        if (lookId != d.lookId || d.lookup != LookupState.LOADING) return d
        val type = info.type?.takeIf { it != d.type && d.rev == 0 } // a type from the source, only before any change
        val base = if (type != null) d.copy(type = type, moment = if (type in d.moment.types) d.moment else momentFor(type)) else d
        val found = info.meta
        // P4-04 review round 2 (D112): a search again that comes back empty or offline doesn't answer a pending question:
        // the earlier matches stay offered and Add stays blocked until the person taps one (or "No info").
        // P4-04 closeout: once two works were offered for this title and type, a later search can't answer the question
        // either (not with one candidate, e.g. when one provider failed): the matches are merged and still offered.
        if (base.needsChoice) {
            val all = (base.choices + listOfNotNull(found) + info.choices).distinctBy { "${it.source}|${it.externalId}|${it.title}" }
            return base.copy(choices = all.take(6), meta = null, dupAck = null, lookup = LookupState.CHOOSE, note = com.hobbies.tracker.net.LinkLookup.WHICH_ONE)
        }
        val use = found != null && (!base.titleEdited || sameTitle(base.title, found.title))
        val title = if (base.titleEdited) base.title else (found?.title ?: info.title ?: base.title)
        val choices = if (found != null && found !in info.choices) listOf(found) + info.choices else info.choices
        // P4-04 (D112): several possible titles and none chosen: the person picks. Closeout: also after typing a title and
        // tapping "Find cover & info" (the typed title stays; only the cover and info wait for the choice).
        val ask = info.ambiguous && found == null && choices.isNotEmpty()
        return base.copy(
            title = title.take(200), meta = if (use) found else null, choices = choices, dupAck = null, needsChoice = ask,
            askedTitle = if (ask) title.take(200) else null,
            lookup = when { use -> LookupState.FOUND; found != null || (info.ambiguous && choices.isNotEmpty()) -> LookupState.CHOOSE; info.offline -> LookupState.OFFLINE; else -> LookupState.NOT_FOUND },
            note = if (found != null && !use) "Found \"${found.title}\", which isn't your title. Tap it under Info from to use its cover and info." else info.note,
        )
    }

    // ---------- Duplicates ----------

    /** "The Witcher 3: Wild Hunt" -> "witcher3wildhunt" (case, accents, punctuation and a leading "the" ignored). */
    fun norm(s: String): String {
        val plain = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "")
        return plain.replace(Regex("^(the|a|an)\\s+"), "").filter { it.isLetterOrDigit() }
    }

    private fun main(s: String) = s.split(':', '–', '—', '(').first()

    /** Same title: equal after [norm], or equal before a subtitle (at least 4 letters, so "It" never matches "It: Welcome"). */
    fun sameTitle(a: String, b: String): Boolean {
        val na = norm(a); val nb = norm(b)
        if (na.isEmpty() || nb.isEmpty()) return false
        if (na == nb) return true
        val ma = norm(main(a)); val mb = norm(main(b))
        return (ma.length >= 4 && ma == nb) || (mb.length >= 4 && mb == na) || (ma.length >= 4 && ma == mb && (ma == na || mb == nb))
    }

    /**
     * Every title in the whole library (all moments; Now, Up next, Someday, Paused, Abandoned and Finished) that looks
     * like [title], or comes from the same page of the same source. Shown to the person; never merged or skipped silently.
     */
    fun duplicates(library: List<Item>, title: String, meta: MetaResult?): List<DupHit> = library.mapNotNull { i ->
        val sameSource = meta?.externalId != null && i.source == meta.source && i.externalId == meta.externalId
        if (sameSource || sameTitle(i.title, title) || (meta != null && sameTitle(i.title, meta.title)))
            DupHit(i.id, i.title, i.moment, i.place, sameSource) else null
    }.sortedByDescending { it.sameSource }

    /** The same title or the same page of the same source (used for repeats inside one share, on screen and when saving). */
    fun sameEntry(aTitle: String, aMeta: MetaResult?, bTitle: String, bMeta: MetaResult?): Boolean =
        sameTitle(aTitle, bTitle) || (aMeta?.externalId != null && aMeta.source == bMeta?.source && aMeta.externalId == bMeta?.externalId)

    /** For each selected draft that repeats an earlier selected draft of the same share: the keys of those earlier drafts. */
    fun repeatPartners(drafts: List<QuickDraft>): Map<Int, Set<Int>> {
        val sel = drafts.filter { it.selected && it.ready }
        return sel.mapIndexedNotNull { n, d ->
            sel.take(n).filter { e -> sameEntry(e.title, e.meta, d.title, d.meta) }.map { it.key }.toSet().takeIf { it.isNotEmpty() }?.let { d.key to it }
        }.toMap()
    }

    /** Keys of the drafts in this same share that look like an earlier selected draft (the same title twice). */
    fun repeatsInBatch(drafts: List<QuickDraft>): Set<Int> = repeatPartners(drafts).keys

    private fun metaKey(m: MetaResult?) = m?.let { "${it.source}:${it.externalId ?: norm(it.title)}" }

    /** The confirmation "Add it anyway" gives for this draft as it is now: these duplicates and these repeats. */
    fun ackFor(d: QuickDraft, dups: List<DupHit>, repeatOf: Set<Int>) = DupAck(d.key, norm(d.title), metaKey(d.meta), dups.map { it.id }.toSet(), repeatOf)

    /** "Add it anyway" still counts: given for this draft, this title, this info and exactly these matches. */
    fun acked(d: QuickDraft, dups: List<DupHit>, repeatOf: Set<Int>): Boolean = d.dupAck != null && d.dupAck == ackFor(d, dups, repeatOf)

    /** What still stops Add for this draft: no title, or duplicates the person has not answered (as they are now). */
    fun blocked(d: QuickDraft, dups: List<DupHit>, repeatOf: Set<Int>): Boolean =
        d.selected && (!d.ready || d.needsChoice || ((dups.isNotEmpty() || repeatOf.isNotEmpty()) && !acked(d, dups, repeatOf)))

    /**
     * P4-04 (D112, DEF-22): the match a search by [query] may use by itself, or null when the person must choose. Only
     * when the top result is the searched title ([sameTitle]) and no two results with that title are different works
     * ([differentWorks]); e.g. the same book from Open Library and Google Books, with the same author, stays clear.
     */
    fun clearMatch(query: String, results: List<MetaResult>): MetaResult? {
        val top = results.firstOrNull() ?: return null
        if (!sameTitle(top.title, query)) return null
        val same = results.filter { sameTitle(it.title, query) }
        val split = same.indices.any { x -> (x + 1 until same.size).any { y -> differentWorks(same[x], same[y]) } }
        return if (split) null else top
    }

    /** P4-04 review round 1 (D112): a match as offered in "Which one is it?": title · year · creator · source. */
    fun choiceLabel(m: MetaResult): String =
        listOfNotNull(m.title.take(28), m.year?.takeIf { it.isNotBlank() }, m.creator?.takeIf { it.isNotBlank() }?.take(20), m.source.takeIf { it.isNotBlank() }?.let(::sourceName))
            .joinToString(" · ")

    private fun sourceName(s: String) = when (s) {
        "openlibrary" -> "Open Library"; "googlebooks" -> "Google Books"; "anilist" -> "AniList"; "tvmaze" -> "TVmaze"
        "rawg" -> "RAWG"; "steam" -> "Steam"; "wikipedia" -> "Wikipedia"; "igdb" -> "IGDB"; else -> s
    }

    /**
     * P4-04 review rounds 1–2 (D112): are two same-titled results different works?
     * - Two different pages of one source are two works (a remake, a sequel, an adaptation: e.g. an anime from 1999 and
     *   its 2011 remake on AniList, even with the same original author), except Google Books, which lists editions.
     * - Otherwise, when both creators are known, they decide (the same book from Open Library and Google Books, which
     *   date it differently, is one work).
     * - Otherwise, different known years mean different works.
     */
    fun differentWorks(a: MetaResult, b: MetaResult): Boolean {
        if (a.source == b.source && a.source != EDITIONS && a.externalId != b.externalId && (a.externalId != null || b.externalId != null)) return true
        val ca = a.creator?.let(::norm)?.takeIf { it.isNotEmpty() }; val cb = b.creator?.let(::norm)?.takeIf { it.isNotEmpty() }
        if (ca != null && cb != null) return ca != cb
        val ya = a.year?.trim()?.takeIf { it.isNotEmpty() }; val yb = b.year?.trim()?.takeIf { it.isNotEmpty() }
        return ya != null && yb != null && ya != yb
    }

    /** The one source whose different pages are editions of the same book rather than different works. */
    private const val EDITIONS = "googlebooks"

    /**
     * Checked again inside the save transaction (F02), before anything is written: each title's duplicates in the
     * library must be exactly the ones the person confirmed, and a title repeating an earlier one of the same save must
     * have been confirmed as a repeat. Returns the first title that fails, or null when all can be saved.
     */
    fun saveProblem(library: List<Item>, saves: List<Save>): String? = saves.withIndex().firstOrNull { (n, s) ->
        s.unchosen || duplicates(library, s.title, s.meta).map { it.id }.toSet() != s.ackIds ||
            (saves.take(n).any { e -> sameEntry(e.title, e.meta, s.title, s.meta) } && !s.ackRepeat)
    }?.value?.title

    // ---------- Saving ----------

    /** One title to save, as the person confirmed it. */
    data class Save(val title: String, val type: MediaType, val moment: Moment, val dest: QuickDest, val meta: MetaResult?,
                    val ackIds: Set<Long> = emptySet(), val ackRepeat: Boolean = false,
                    /** P4-04 (D112): still waiting for the person's choice between matches; never saved. */
                    val unchosen: Boolean = false)

    /** The save for a draft as confirmed on screen: the duplicates it was confirmed for travel with it (F02). */
    fun saveOf(d: QuickDraft, dups: List<DupHit>, repeatOf: Set<Int>): Save {
        val ok = acked(d, dups, repeatOf)
        return Save(d.title.trim(), d.type, d.moment, d.dest, d.meta, if (ok) d.dupAck!!.ids else emptySet(), ok && repeatOf.isNotEmpty(), d.needsChoice)
    }

    /**
     * The changes for adding [new] (already built from the draft) to its moment, whose titles are [moment]: a Someday title
     * goes to the Someday shelf; Up next joins the end of the queue (or becomes the current pick when the moment has none,
     * as every add does); Now becomes the current pick and the old pick moves to the top of Up next (as "Make current").
     * Nothing else changes: no progress, history, rewards or metadata of other titles.
     */
    fun place(moment: List<Item>, new: Item, dest: QuickDest, now: Long): Pair<Item, List<Item>> {
        val active = moment.filter { it.status == Status.ACTIVE }
        val queue = moment.filter { it.status == Status.UP_NEXT }
        return when {
            dest == QuickDest.SOMEDAY -> new.copy(status = Status.ON_HOLD, shelf = Shelf.SOMEDAY, queueOrder = (queue.maxOfOrNull { it.queueOrder } ?: 0) + 1, startedAt = null) to emptyList()
            dest == QuickDest.NOW || active.isEmpty() -> {
                val front = (queue.minOfOrNull { it.queueOrder } ?: 0) - 1
                new.copy(status = Status.ACTIVE, shelf = null, queueOrder = 0, startedAt = now) to active.map { it.copy(status = Status.UP_NEXT, queueOrder = front) }
            }
            else -> new.copy(status = Status.UP_NEXT, shelf = null, queueOrder = (queue.maxOfOrNull { it.queueOrder } ?: 0) + 1, startedAt = null) to emptyList()
        }
    }

    /** The line under the place chips, so the person knows what Add will do. */
    fun placeNote(dest: QuickDest, current: String?, moment: Moment): String = when {
        dest == QuickDest.SOMEDAY -> "Goes to your ${moment.label} Someday list. It won't become a pick by itself."
        dest == QuickDest.NOW && current != null -> "Becomes the current pick. \"$current\" moves to the top of Up next."
        current == null -> "Nothing is on for ${moment.label} yet, so this becomes the current pick."
        else -> "Joins the end of the ${moment.label} Up next queue."
    }
}
