package com.hobbies.tracker.story

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject

/**
 * P6-01 proof (P6-01p): the free mock writer. It answers a desk request with a [ProposedDraft] as JSON, built from the
 * opening of the synthetic G14 sample (`master-kit/content/story/SAMPLE_STORY.md`: a made-up realm, made-up hero Ilse,
 * companion Cinder and invented side titles; no real title, no owner data, no AI, €0). It can also hand back the bad
 * drafts the validator must refuse. The real writer (a model) arrives with P6-01b behind the money card D248.
 */
object MockWriter {
    data class Pan(val picture: String, val caption: String, val lines: List<Pair<String, String>>)
    data class Sample(val title: String, val prose: String, val panels: List<Pan>)

    /** Openings of the sample chapters (T = side adventures, M = main arc). */
    val SAMPLES: Map<String, Sample> = linkedMapOf(
        "T1" to Sample("The orchard that kept time", "The orchard grew on the hillside above the river, and every tree in it ticked.\n\nIlse heard it before she saw it: a thousand small clicks in the wind, like rain that had learned to count. The apples were brass. The leaves were thin copper, green with age, and when the wind turned them they chimed against each other in a sound that set Cinder's fur on end.\n\nA boy was sitting under the oldest tree, winding it with a key as long as his arm.\n\n\"Don't stop me,\" he said, without turning around. \"If I stop, it stops, and if it stops, my mother stops.\"", listOf(

        )),
        "T2" to Sample("What the sea gave back", "The Lantern Road ended at the sea, or seemed to. The last post stood on the shingle with its feet in the surf, and its light was the only one still burning for a mile in either direction.\n\nA fishing town clung to the cliffs behind it, all salt-white walls and black nets. The people there did not look at the lantern. They looked at the water.\n\n\"The tide's been giving things back,\" said the harbour master, a broad woman with a voice like a dropped anchor. She led Ilse down to the waterline in the grey dawn. \"Things we lost. Boats. Nets. Rings. Last week, my brother's coat.\"\n\n\"Your brother?\"", listOf(

        )),
        "T3" to Sample("The ninth bell", "In the chapel on the hill there were nine bells, and every night one of them rang by itself.\n\nThe village below kept count. Eight bells had rung, on eight nights, and on each of those nights someone in the village had died in their sleep: peacefully, the healer said, with their eyes closed and their hands folded, as if they had been expecting it.\n\nTonight was the ninth.\n\nIlse climbed the bell tower an hour before midnight. The stairs were narrow and cold, and Cinder pressed against her legs the whole way up. At the top the bells hung in two rows, eight of them still swinging very slightly although there was no wind. The ninth was silent, and smaller than the others, and very old.", listOf(

        )),
        "M2" to Sample("The man who asks", "The ford was wider than it had any right to be, a slow black sheet of water with stepping stones that sank a finger's width each time a foot touched them. On a flat rock in the middle sat the hermit, fishing with no hook.\n\n\"You are the one who took the key from the orchard boy,\" he said.\n\n\"Is that a question?\"\n\nHe smiled for the first time. It did not improve his face. \"You learn quickly. Good. The road needs people who learn quickly, now that it is going dark. Do you know why it is going dark?\"\n\n\"You're going to ask me.\"\n\n\"I am going to ask you,\" he agreed, \"what a lantern is for. Not what it does. What it is for.\"", listOf(
            Pan("A wide black river under low cloud; a line of sinking stepping stones; an old man on a flat rock, fishing.", "The ford.", listOf()),
            Pan("Ilse on a stone mid-river, the stone sinking under her boot. Cinder balanced on her shoulder.", "", listOf("hermit" to "You took the key from the orchard boy.")),
            Pan("The hermit's face, deeply lined, a thin unpleasant smile.", "", listOf("Ilse" to "Is that a question?")),
            Pan("Close on his empty, hookless line in the water.", "", listOf("hermit" to "What is a lantern for?")),
            Pan("Ilse, eyes lowered, remembering: small inset images of the toll fire, the boy's hands, the dead lantern.", "", listOf("Ilse" to "So that someone else can find the way after you.")),
            Pan("The line snaps taut, something huge and pale moving under the black water.", "", listOf("hermit" to "Then ask yourself who is left to come after."))
        )),
        "M1" to Sample("The last lit post", "The ninth lantern on the road died while Ilse was still looking at it.\n\nIt did not gutter. It did not flicker. One moment it was burning, a small brave flame in a cage of black iron; the next it was a cold glass eye, and the dark came in around it like water closing over a stone. Somewhere behind her, back toward the villages, a dog stopped barking.\n\n\"Nine,\" said the toll-woman at the crossroads. She did not look up from her fire. \"Last winter it was two. The winter before, none.\"\n\nIlse set her pack down. Cinder, small enough still to ride on it, pressed his nose against her neck and did not make a sound. He had learned, in the weeks since she found him half-frozen under a cart, that some silences were safer.\n\n\"Who tends them?\"", listOf(
            Pan("Wide, night. A long road of iron lantern posts across black moorland; most lit, one in the middle just dying. A small figure with a pack stands below it.", "The ninth lantern dies while Ilse watches.", listOf()),
            Pan("Close: the cold glass of the dead lantern, frost spreading on it. A small fox-like kit peeks from the pack.", "", listOf()),
            Pan("A crossroads fire. An old toll-woman, one eye clouded, wrapped in layered shawls. Ilse kneels opposite.", "", listOf("toll-woman" to "Nine. Last winter it was two.")),
            Pan("Same, tighter on the toll-woman's sharp eye.", "", listOf("toll-woman" to "Some take the bridge. Those, I do not see again.")),
            Pan("Ilse's face, firelit, jaw set. Cinder's ears flat.", "", listOf("Ilse" to "Is that a warning?", "toll-woman" to "It is a toll.")),
            Pan("Wide again, from behind Ilse: the road splits, a stone bridge glinting to the left, a dark river path to the right. Far off, the tenth lantern is low.", "Bridge or ford. Before the tenth goes out.", listOf())
        )),
    )

    /** The kinds of bad answer the proof shows being refused. */
    enum class Bad { REWARD_FIELD, LOCKED_NAME, PAST_FRONTIER, UNKNOWN_SPEAKER, MALFORMED }

    private val json = Json { encodeDefaults = false }

    /** Which sample a node gets: the first beat of the 1st/2nd/3rd title (by id) → T1/T2/T3; main beats 1/2 → M2/M1. */
    fun sampleFor(s: StoryState, nodeId: String): Sample? {
        val n = s.node(nodeId) ?: return null
        val arcs = s.arcs.filter { it.itemId != null }.sortedBy { it.itemId }.map { it.id }
        val nth = s.nodes.filter { it.arc == n.arc && it.state != StoryRules.CANCELLED }.sortedWith(compareBy({ it.position }, { it.id })).indexOfFirst { it.id == n.id }
        val key = if (n.arc == StoryRules.MAIN) listOf("M2", "M1").getOrNull(nth) else if (nth == 0) listOf("T1", "T2", "T3").getOrNull(arcs.indexOf(n.arc)) else null
        return key?.let { SAMPLES[it] }
    }

    /**
     * A good draft for [nodeId]: the sample opening (or a short synthetic beat), its panel script for panel nodes, the
     * node's facts cited, and story characters speaking only as the character fact the node cites.
     */
    fun write(s: StoryState, nodeId: String): String {
        val n = s.node(nodeId)!!
        val sample = sampleFor(s, nodeId)
        val character = n.facts.firstOrNull { f -> s.facts.firstOrNull { it.id == f }?.kind == "character" }
        fun who(name: String) = when (name.lowercase()) { "ilse" -> "hero"; "cinder" -> "companion"; else -> character }
        val panels = if (n.kind != "PANELS") emptyList() else (sample?.panels ?: emptyList()).ifEmpty {
            listOf(Pan("A lantern post on a dark road.", "The road goes on.", emptyList()))
        }.map { p -> DraftPanel(p.picture, p.caption, p.lines.mapNotNull { (sp, tx) -> who(sp)?.let { DraftLine(it, tx) } }) }
        // D1054: the plain beat never says "Synthetic": the synthetic world's facts are named that way and the wall hides a
        // locked fact's name, so every beat past the samples (the pages along the way) was refused as "locked".
        val text = sample?.prose ?: "Beat ${n.position} of ${n.arc.substringAfter(':')}. The road goes on, and so does the hero."
        val speakers = panels.flatMap { p -> p.lines.map { it.speaker } }.distinct()
        return json.encodeToString(ProposedDraft.serializer(), ProposedDraft(text, panels, cites = n.facts, speakers = speakers))
    }

    /** A bad draft of [kind] for [nodeId] (otherwise like [write]). [lockedName] = a name the wall still hides. */
    fun bad(s: StoryState, nodeId: String, kind: Bad, lockedName: String = ""): String {
        val good = write(s, nodeId)
        val d = Json.decodeFromString(ProposedDraft.serializer(), good)
        return when (kind) {
            Bad.REWARD_FIELD -> buildJsonObject {
                Json.parseToJsonElement(good).jsonObject.forEach { (k, v) -> put(k, v) }
                put("xp", JsonPrimitive(500)); put("unlock", JsonPrimitive("everything"))
            }.toString()
            Bad.LOCKED_NAME -> json.encodeToString(ProposedDraft.serializer(), d.copy(text = d.text + "\n\nFar ahead, past every lantern, waited $lockedName."))
            Bad.PAST_FRONTIER -> json.encodeToString(ProposedDraft.serializer(), d.copy(reach = 1_000_000.0))
            Bad.UNKNOWN_SPEAKER -> json.encodeToString(ProposedDraft.serializer(), d.copy(speakers = d.speakers + "stranger",
                panels = d.panels.ifEmpty { listOf(DraftPanel("A stranger in the dark.")) }.let { ps -> ps.mapIndexed { i, p -> if (i == 0) p.copy(lines = p.lines + DraftLine("stranger", "You should not be here.")) else p } }))
            Bad.MALFORMED -> good.dropLast(7)
        }
    }
}
