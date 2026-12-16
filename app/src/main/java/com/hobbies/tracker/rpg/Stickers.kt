package com.hobbies.tracker.rpg

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Which kind of card a sticker is. Each kind has its own icon (used when a sticker has no picture). */
enum class Kind(val label: String, val emoji: String) {
    CHARACTER("Character", "🧑"),
    SUMMON("Summon", "✨"),
    MONSTER("Monster", "👾"),
    BOSS("Boss", "💀"),
    SUPERBOSS("Optional boss", "🐉"),
}

enum class StickerSet(val label: String, val short: String, val title: String, val frame: Long) {
    FF9("Final Fantasy IX", "FF IX", "Keeper of the Crystal", 0xFFE5B94E),
    FFX("Final Fantasy X", "FF X", "Hero of Spira", 0xFF5EC8FF),
    SO3("Star Ocean: Till the End of Time", "Star Ocean 3", "Breaker of the Sphere", 0xFFB57BFF),
}

/**
 * A sticker. [asset] is the path of its picture inside the app's assets (for example "stickers/so3/freya.webp"),
 * or null when there is no picture yet; then [icon] (the kind's emoji) is shown instead.
 *
 * P5-14b: a card of an installed card pack ([PackCatalog]) has no built-in [set] (null) but its [pack] namespace and
 * [packSet]; its picture is the library file [file] (null = missing: the rarity template is shown, ownership unchanged).
 */
data class Sticker(
    val id: String,
    val set: StickerSet?,
    val name: String,
    val kind: Kind,
    val rarity: Rarity,
    val icon: String = kind.emoji,
    val asset: String? = null,
    val pack: String? = null,
    val packSet: String? = null,
    val packLabel: String? = null,
    val file: String? = null,
    /** Pack cards only: not in the pack's newest version, or the pack was removed (owned copies stay). */
    val retired: Boolean = false,
    val spoiler: Boolean = false,
    val mythic: Boolean = false,
) {
    /** The short collection name shown on a card (built-in set short name, or the pack set's title). */
    val short: String get() = set?.short ?: packLabel ?: pack.orEmpty()
    /** The card book's collection key: the built-in set's name, or `<namespace>/<set id>` for a pack set. */
    val collection: String get() = set?.name ?: "$pack/$packSet"
    /** The tag colour of its collection. */
    val frame: Long get() = set?.frame ?: PackCatalog.FRAME
}

@Serializable
private data class StickerFile(val set: String, val title: String? = null, val stickers: List<StickerEntry> = emptyList())

@Serializable
private data class StickerEntry(val id: String? = null, val name: String, val kind: String = "CHARACTER", val rarity: String = "COMMON", val file: String? = null)

/**
 * All stickers. Each set's list comes from assets/stickers/<folder>/stickers.json (read once at startup by [load]).
 * Adding or changing stickers only needs new files in that folder, no code changes.
 * Entries without a picture ("file": null) are skipped.
 * A set without a stickers.json falls back to the old hand-written list.
 */
object Stickers {
    fun idFor(set: StickerSet, name: String) = "${set.name}:" + name.lowercase().replace(Regex("[^a-z0-9]+"), "_")

    @Volatile var all: List<Sticker> = LegacyStickers.all
        private set
    @Volatile var byId: Map<String, Sticker> = all.associateBy { it.id }
        private set
    /** Sets whose list came from a stickers.json (only these are cleaned up by the save migration). */
    @Volatile var fromJson: Set<StickerSet> = emptySet()
        private set
    @Volatile private var bySet: Map<StickerSet, List<Sticker>> = all.groupBy { it.set!! }
    @Volatile private var byRarity: Map<Rarity, List<Sticker>> = all.groupBy { it.rarity }

    fun inSet(set: StickerSet): List<Sticker> = bySet[set].orEmpty()
    fun ofRarity(r: Rarity): List<Sticker> = byRarity[r].orEmpty()

    /**
     * P5-14b: any card by id, built-in first, then installed card packs (every card a pack ever had, so an owned retired
     * card still shows). The built-in lists above ([all], [byId], [ofRarity], [inSet]) never include pack cards (B37-T03).
     */
    fun card(id: String): Sticker? = byId[id] ?: PackCatalog.byId[id]

    /** P5-14b: the cards of a card's collection (its built-in set, or its pack set's current cards). */
    fun inCollection(s: Sticker): List<Sticker> = s.set?.let { inSet(it) } ?: PackCatalog.inSet(s.pack.orEmpty(), s.packSet.orEmpty())

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Reads the stickers.json in every folder under assets/stickers. Safe to call more than once. */
    fun load(context: Context) {
        val found = mutableMapOf<StickerSet, List<Sticker>>()
        val folders = runCatching { context.assets.list("stickers")?.toList() }.getOrNull().orEmpty()
        for (folder in folders) {
            runCatching {
                val text = context.assets.open("stickers/$folder/stickers.json").bufferedReader().use { it.readText() }
                parse(text, "stickers/$folder")?.let { (set, list) -> if (list.isNotEmpty()) found[set] = list }
            }
        }
        apply(found)
    }

    /** Turns one stickers.json into a set and its stickers. [dir] is the asset folder the pictures are in. */
    internal fun parse(text: String, dir: String): Pair<StickerSet, List<Sticker>>? {
        val f = json.decodeFromString(StickerFile.serializer(), text)
        val set = StickerSet.entries.firstOrNull { it.name.equals(f.set.trim(), ignoreCase = true) } ?: return null
        val seen = HashSet<String>()
        val list = f.stickers.mapNotNull { e ->
            val name = e.name.trim().ifEmpty { return@mapNotNull null }
            // A sticker without a picture is left out (you chose this). Add its picture and it appears.
            val file = e.file?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val id = e.id?.trim()?.takeIf { it.isNotEmpty() } ?: idFor(set, name)
            if (!seen.add(id)) return@mapNotNull null
            val kind = Kind.entries.firstOrNull { it.name.equals(e.kind.trim(), true) } ?: Kind.CHARACTER
            val rarity = Rarity.entries.firstOrNull { it.name.equals(e.rarity.trim(), true) } ?: Rarity.COMMON
            Sticker(id, set, name, kind, rarity, kind.emoji, "$dir/$file")
        }
        return set to list
    }

    internal fun apply(found: Map<StickerSet, List<Sticker>>) {
        val list = StickerSet.entries.flatMap { set -> found[set] ?: LegacyStickers.all.filter { it.set == set } }
        all = list
        byId = list.associateBy { it.id }
        bySet = list.groupBy { it.set!! }
        byRarity = list.groupBy { it.rarity }
        fromJson = found.keys.toSet()
    }
}

/** The old hand-written lists (before the picture stickers). Only used when a set has no stickers.json, and to know the rarity of old stickers for refunds. */
internal object LegacyStickers {
    private fun s(set: StickerSet, list: List<Triple<String, Kind, Rarity>>, icons: Map<String, String> = emptyMap()) =
        list.map { (n, k, r) -> Sticker("${set.name}:" + n.lowercase().replace(Regex("[^a-z0-9]+"), "_"), set, n, k, r, icons[n] ?: k.emoji) }

    private val C = Rarity.COMMON
    private val R = Rarity.RARE
    private val V = Rarity.VERY_RARE
    private val E = Rarity.EPIC
    private val L = Rarity.LEGENDARY
    private val D = Rarity.DEITY
    private val CH = Kind.CHARACTER
    private val SU = Kind.SUMMON
    private val MO = Kind.MONSTER
    private val BO = Kind.BOSS
    private val SB = Kind.SUPERBOSS

    private val ff9 = s(StickerSet.FF9, listOf(
        Triple("Zidane Tribal", CH, L), Triple("Vivi Ornitier", CH, L), Triple("Garnet (Dagger)", CH, L), Triple("Kuja", CH, L),
        Triple("Adelbert Steiner", CH, E), Triple("Freya Crescent", CH, E), Triple("Quina Quen", CH, E), Triple("Eiko Carol", CH, E),
        Triple("Amarant Coral", CH, E), Triple("Beatrix", CH, E),
        Triple("Queen Brahne", CH, V), Triple("Cid Fabool IX", CH, V), Triple("Mikoto", CH, V), Triple("Garland", CH, V),
        Triple("Blank", CH, R), Triple("Marcus", CH, R), Triple("Cinna", CH, R), Triple("Baku", CH, R), Triple("Puck", CH, R), Triple("Stiltzkin", CH, R),
        Triple("Bahamut", SU, E), Triple("Alexander", SU, L), Triple("Odin", SU, V), Triple("Leviathan", SU, V), Triple("Ark", SU, V),
        Triple("Shiva", SU, R), Triple("Ifrit", SU, R), Triple("Ramuh", SU, R), Triple("Atomos", SU, R), Triple("Fenrir", SU, R),
        Triple("Phoenix", SU, V), Triple("Carbuncle", SU, R), Triple("Madeen", SU, V),
        Triple("Goblin", MO, C), Triple("Fang", MO, C), Triple("Mu", MO, C), Triple("Bomb", MO, C), Triple("Cactuar", MO, C),
        Triple("Flan", MO, C), Triple("Mandragora", MO, C), Triple("Skeleton", MO, C), Triple("Zaghnol", MO, C), Triple("Ironite", MO, C),
        Triple("Malboro", MO, R), Triple("Tonberry", MO, R), Triple("Grand Dragon", MO, V), Triple("Ragtimer", MO, V), Triple("Ochu", MO, R),
        Triple("Black Waltz No. 3", BO, V), Triple("Zorn & Thorn", BO, R), Triple("Lani", BO, R), Triple("Ralvurahva", BO, V),
        Triple("Lich", BO, V), Triple("Kraken", BO, V), Triple("Marilith", BO, V), Triple("Tiamat", BO, V), Triple("Deathguise", BO, E),
        Triple("Necron", BO, L),
        Triple("Ozma", SB, D), Triple("Hades", SB, D), Triple("Tantarian", SB, E),
    ), mapOf("Vivi Ornitier" to "🧙", "Kuja" to "🌙", "Freya Crescent" to "🐉", "Quina Quen" to "🍴", "Bomb" to "💣", "Cactuar" to "🌵",
        "Bahamut" to "🐲", "Shiva" to "❄️", "Ifrit" to "🔥", "Ramuh" to "⚡", "Phoenix" to "🐦‍🔥", "Leviathan" to "🌊", "Stiltzkin" to "🎒"))

    private val ffx = s(StickerSet.FFX, listOf(
        Triple("Tidus", CH, L), Triple("Yuna", CH, L), Triple("Auron", CH, L), Triple("Jecht", CH, L),
        Triple("Wakka", CH, E), Triple("Lulu", CH, E), Triple("Kimahri Ronso", CH, E), Triple("Rikku", CH, E), Triple("Seymour Guado", CH, E),
        Triple("Lord Braska", CH, V), Triple("Cid", CH, V), Triple("Brother", CH, R), Triple("Maester Mika", CH, V), Triple("Kinoc", CH, R),
        Triple("Belgemine", CH, R), Triple("Rin", CH, R), Triple("Isaaru", CH, R), Triple("Dona", CH, R), Triple("O'aka XXIII", CH, C),
        Triple("Valefor", SU, R), Triple("Ifrit", SU, R), Triple("Ixion", SU, R), Triple("Shiva", SU, R), Triple("Bahamut", SU, E),
        Triple("Yojimbo", SU, V), Triple("Anima", SU, E), Triple("Magus Sisters", SU, V),
        Triple("Piranha", MO, C), Triple("Dingo", MO, C), Triple("Condor", MO, C), Triple("Water Flan", MO, C), Triple("Bomb", MO, C),
        Triple("Coeurl", MO, C), Triple("Cactuar", MO, R), Triple("Tonberry", MO, R), Triple("Malboro", MO, R), Triple("Sinscale", MO, C),
        Triple("Sahagin", MO, C), Triple("Ragora", MO, C), Triple("Garuda", MO, R), Triple("Behemoth", MO, V),
        Triple("Sinspawn Ammes", BO, R), Triple("Klikk", BO, R), Triple("Tros", BO, R), Triple("Oblitzerator", BO, R), Triple("Chocobo Eater", BO, R),
        Triple("Extractor", BO, R), Triple("Spherimorph", BO, V), Triple("Crawler", BO, V), Triple("Evrae", BO, V), Triple("Defender X", BO, V),
        Triple("Spectral Keeper", BO, V), Triple("Sanctuary Keeper", BO, V), Triple("Seymour Flux", BO, E), Triple("Braska's Final Aeon", BO, L),
        Triple("Sin", BO, L), Triple("Yu Yevon", BO, L),
        Triple("Penance", SB, D), Triple("Nemesis", SB, D), Triple("Dark Bahamut", SB, D), Triple("Omega Weapon", SB, E), Triple("Ultima Weapon", SB, E),
        Triple("Dark Valefor", SB, E), Triple("Dark Yojimbo", SB, D), Triple("Geosgaeno", SB, V),
    ), mapOf("Wakka" to "🏐", "Lulu" to "🧸", "Rikku" to "🔧", "Auron" to "🍶", "Yuna" to "🌸", "Tidus" to "⚽", "Bahamut" to "🐲",
        "Shiva" to "❄️", "Ifrit" to "🔥", "Ixion" to "⚡", "Piranha" to "🐟", "Bomb" to "💣", "Cactuar" to "🌵", "Condor" to "🦅", "Sin" to "🐋"))

    private val so3 = s(StickerSet.SO3, listOf(
        Triple("Fayt Leingod", CH, L), Triple("Sophia Esteed", CH, L), Triple("Maria Traydor", CH, L), Triple("Luther Lansfeld", CH, L),
        Triple("Cliff Fittir", CH, E), Triple("Nel Zelpher", CH, E), Triple("Albel Nox", CH, E), Triple("Mirage Koas", CH, E), Triple("Blair Lansfeld", CH, E),
        Triple("Adray Lasbard", CH, V), Triple("Roger S. Huxley", CH, V), Triple("Peppita Rosetti", CH, V), Triple("Robert Leingod", CH, V),
        Triple("Clair Lasbard", CH, R), Triple("Ryoko Leingod", CH, R), Triple("Lieber", CH, R), Triple("Tynave", CH, R), Triple("Farleen", CH, R),
        Triple("Vendeeni Soldier", MO, C), Triple("Aquarian Soldier", MO, C), Triple("Gremlin Lizard", MO, C), Triple("Killer Bee", MO, C),
        Triple("Slime", MO, C), Triple("Skeleton Warrior", MO, C), Triple("Wolf", MO, C), Triple("Ghost", MO, C), Triple("Golem", MO, R),
        Triple("Executioner", MO, R), Triple("Dragon Rider", MO, R), Triple("Behemoth", MO, V),
        Triple("Banil", BO, R), Triple("Biwig", BO, V), Triple("Dion Landers", BO, R), Triple("Crosell", BO, V), Triple("Vox", BO, E),
        Triple("Berial", BO, V), Triple("Arch Angel", BO, E), Triple("Luther (Final Form)", BO, L),
        Triple("Gabriel Celeste", SB, D), Triple("Ethereal Queen", SB, D), Triple("Freya", SB, D), Triple("Iseria Queen", SB, D),
    ), mapOf("Fayt Leingod" to "⚔️", "Sophia Esteed" to "💫", "Maria Traydor" to "🔫", "Cliff Fittir" to "👊", "Albel Nox" to "🗡️",
        "Peppita Rosetti" to "🎪", "Roger S. Huxley" to "🦝", "Killer Bee" to "🐝", "Wolf" to "🐺", "Ghost" to "👻", "Slime" to "🫧", "Crosell" to "🐲"))

    val all: List<Sticker> = ff9 + ffx + so3
    val byId: Map<String, Sticker> = all.associateBy { it.id }
}
