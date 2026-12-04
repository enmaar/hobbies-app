package com.hobbies.tracker.rpg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** Loads the real stickers.json files and runs the save migration on an old save full of monsters and summons. */
class StickerMigrationTest {
    private fun asset(folder: String) = listOf("src/main/assets/stickers/$folder/stickers.json", "app/src/main/assets/stickers/$folder/stickers.json")
        .map(::File).first { it.exists() }

    @Before
    fun loadLists() {
        val found = listOf("so3", "ff9", "ffx").associate { f -> Stickers.parse(asset(f).readText(), "stickers/$f")!! }
        Stickers.apply(found)
    }

    @Test
    fun listsComeFromJson() {
        assertEquals(setOf(StickerSet.SO3, StickerSet.FF9, StickerSet.FFX), Stickers.fromJson)
        assertEquals(49, Stickers.inSet(StickerSet.SO3).size) // 72 in the file, 23 without a picture
        assertEquals(60, Stickers.inSet(StickerSet.FF9).size)
        assertEquals(55, Stickers.inSet(StickerSet.FFX).size) // 58 in the file, 3 without a picture
        val freya = Stickers.byId.getValue("SO3:freya")
        assertEquals(Rarity.DEITY, freya.rarity)
        assertEquals(Kind.SUPERBOSS, freya.kind)
        assertEquals("stickers/so3/freya.webp", freya.asset)
        // No old monsters, summons or aeons.
        assertTrue(Stickers.all.none { it.kind == Kind.MONSTER || it.kind == Kind.SUMMON })
        assertTrue(Stickers.all.all { it.asset != null })
        assertNull(Stickers.byId["FFX:yu_yevon"])
        // Every picture named in the lists exists.
        Stickers.all.mapNotNull { it.asset }.forEach { a ->
            assertTrue("missing $a", listOf(File("src/main/assets/$a"), File("app/src/main/assets/$a")).any { it.exists() })
        }
        // Every rarity can be pulled.
        Rarity.entries.forEach { assertTrue(Stickers.ofRarity(it).isNotEmpty()) }
    }

    @Test
    fun oldSaveIsMigrated() {
        val old = RpgState(
            heroClass = "MONK", gold = 100, goldEarned = 400,
            stickers = mapOf(
                "FF9:zidane_tribal" to 2,      // kept
                "FF9:kuja" to 1,               // kept
                "FF9:bahamut" to 1,            // old summon, epic: +100
                "FF9:goblin" to 3,             // old monster, common x3: +15
                "FF9:marilith" to 1,           // renamed to maliris
                "SO3:peppita_rosetti" to 1,    // renamed
                "SO3:gabriel_celeste" to 1,    // renamed
                "SO3:luther_final_form_" to 1, // renamed to luther_lansfeld
                "SO3:iseria_queen" to 1,       // renamed to ethereal_queen, which is owned already: duplicate, deity +500
                "SO3:ethereal_queen" to 1,
                "SO3:slime" to 1,              // old monster: +5
                "FFX:tidus" to 1,
                "FFX:seymour_flux" to 1,
                "FFX:penance" to 1,
                "FFX:valefor" to 1,            // old aeon, rare: +15
                "FFX:piranha" to 2,            // old monster: +10
                "FFX:yu_yevon" to 1,           // no picture, so removed: legendary +250
            ),
        )
        val r = StickerMigration.migrate(old)
        val s = r.state.stickers
        assertTrue(r.changed)
        assertEquals(5, r.moved)
        assertEquals(6, r.removed)
        assertEquals(100 + 15 + 5 + 15 + 10 + 500 + 250, r.refund)
        assertEquals(100 + r.refund, r.state.gold)
        assertEquals(400 + r.refund, r.state.goldEarned)
        assertEquals(2, s["FF9:zidane_tribal"])
        listOf("FF9:kuja", "FF9:maliris", "SO3:peppita_rossetti", "SO3:gabriel_celesta", "SO3:luther_lansfeld", "SO3:ethereal_queen", "FFX:tidus", "FFX:seymour_flux", "FFX:penance")
            .forEach { assertEquals(it, 1, s[it]) }
        listOf("FF9:bahamut", "FF9:goblin", "FF9:marilith", "SO3:slime", "SO3:iseria_queen", "FFX:valefor", "FFX:piranha", "FFX:yu_yevon").forEach { assertNull(it, s[it]) }
        assertTrue(s.keys.all { it in Stickers.byId })

        // Running it again (for example on an old cloud backup that was already cleaned) changes nothing.
        val again = StickerMigration.migrate(r.state)
        assertFalse(again.changed)
        assertEquals(r.state, again.state)
    }

    @Test
    fun setWithoutJsonIsLeftAlone() {
        // If FFX had no stickers.json, its old stickers stay as they are.
        Stickers.apply(mapOf(StickerSet.FF9 to Stickers.inSet(StickerSet.FF9), StickerSet.SO3 to Stickers.inSet(StickerSet.SO3)))
        val old = RpgState(stickers = mapOf("FFX:valefor" to 1, "FF9:goblin" to 1))
        val r = StickerMigration.migrate(old)
        assertEquals(1, r.state.stickers["FFX:valefor"])
        assertNull(r.state.stickers["FF9:goblin"])
        assertNotNull(Stickers.byId["FFX:valefor"])
    }
}
