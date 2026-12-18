package com.hobbies.tracker.rpg

import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.descriptors.elementNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * P7-04a AC1 (R1, D530): every hero field is classified, and the hero's encoding never changes without a HERO_FORMAT raise.
 *
 * - The field lists of [RpgState] and [StableRewards] (read from their serializers) must equal [HeroSections]' tables.
 * - The whole encoding signature (every type reachable from [RpgState]: names, kinds, field names, nested types) is
 *   hashed; `app/src/test/resources/p704a/hero-formats.tsv` holds one line per hero format. The line for the current
 *   [HeroSections.HERO_FORMAT] must hold today's hash, and every line's hash must differ: a changed field list or
 *   encoding therefore needs a new format number (and the new section classified in the same commit).
 *
 * To raise: bump HERO_FORMAT, add the line `N<TAB><hash>` printed by the failure, classify any new field.
 */
class P704aGuardTest {
    companion object {
        /** The encoding signature: every reachable descriptor once (its serial name, kind and named elements). */
        fun signature(root: SerialDescriptor): String {
            val seen = LinkedHashMap<String, String>()
            fun walk(d: SerialDescriptor) {
                // Media cards C2: a list or map is keyed with its element types too; before, every `ArrayList` shared one key,
                // so a class reached only through a list (like MediaCard) was never walked and its fields never hashed.
                val key = if (d.kind == kotlinx.serialization.descriptors.StructureKind.LIST || d.kind == kotlinx.serialization.descriptors.StructureKind.MAP)
                    d.serialName + d.elementDescriptors.joinToString(",", "<", ">") { it.serialName } else d.serialName
                if (key in seen) return
                seen[key] = ""
                val els = d.elementNames.toList()
                val kids = d.elementDescriptors.toList()
                seen[key] = "${d.kind}|" + els.indices.joinToString(",") { i -> "${els[i]}:${kids[i].serialName}${if (d.isElementOptional(i)) "?" else ""}" }
                kids.forEach { walk(it) }
            }
            walk(root)
            return seen.entries.joinToString("\n") { "${it.key}=${it.value}" }
        }

        fun sha(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

        /** The problems of a hero contract (empty = fine). Pure, so the failing cases can be tested too. */
        fun problems(heroFields: List<String>, stableFields: List<String>, heroTable: List<String>, stableTable: List<String>,
                     format: Int, hash: String, snapshot: Map<Int, String>): List<String> {
            val out = mutableListOf<String>()
            (heroFields - heroTable.toSet()).forEach { out += "unclassified hero field '$it' (add it to HeroSections.hero)" }
            (heroTable - heroFields.toSet()).forEach { out += "HeroSections.hero lists '$it', which RpgState doesn't have" }
            (stableFields - stableTable.toSet()).forEach { out += "unclassified stable field '$it' (add it to HeroSections.stable)" }
            (stableTable - stableFields.toSet()).forEach { out += "HeroSections.stable lists '$it', which StableRewards doesn't have" }
            val line = snapshot[format]
            if (line == null) out += "no snapshot line for HERO_FORMAT $format: add `$format\t$hash`"
            else if (line != hash) out += "the hero's encoding changed without a HERO_FORMAT raise: raise HERO_FORMAT to ${format + 1} and add `${format + 1}\t$hash`"
            if (snapshot.values.toSet().size != snapshot.size) out += "two hero formats with the same encoding"
            if (snapshot.keys.sorted() != (1..(snapshot.keys.maxOrNull() ?: 0)).toList() || (snapshot.keys.maxOrNull() ?: 0) != format) out += "snapshot formats must be 1..HERO_FORMAT with no gaps"
            return out
        }

        fun snapshot(): Map<Int, String> {
            val f = listOf(File("src/test/resources/p704a/hero-formats.tsv"), File("app/src/test/resources/p704a/hero-formats.tsv")).first { it.exists() }
            return f.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.associate { l -> l.split('\t').let { it[0].trim().toInt() to it[1].trim() } }
        }
    }

    private val heroFields = RpgState.serializer().descriptor.elementNames.toList()
    private val stableFields = StableRewards.serializer().descriptor.elementNames.toList()
    private val hash = sha(signature(RpgState.serializer().descriptor))

    @Test fun ac1_everyFieldClassified_andTheEncodingMatchesTheFormatSnapshot() {
        val p = problems(heroFields, stableFields, HeroSections.hero.map { it.name }, HeroSections.stable.map { it.name }, HeroSections.HERO_FORMAT, hash, snapshot())
        assertTrue(p.joinToString("\n"), p.isEmpty())
        // Review C2: a class reached only through a list or map is hashed too (MediaCard's back fields were invisible before).
        val sig = signature(RpgState.serializer().descriptor)
        assertTrue("MediaCard is in the hero's signature", sig.lines().any { it.startsWith("com.hobbies.tracker.rpg.MediaCard=") && "scene:" in it && "why:" in it })
        assertEquals(HeroSections.hero.map { it.name }.toSet().size, HeroSections.hero.size)
        assertEquals(HeroSections.stable.map { it.name }.toSet().size, HeroSections.stable.size)
    }

    @Test fun ac1_failingFirst_anUnclassifiedField_aChangedEncodingWithoutRaise_andARaiseThatPasses() {
        val snap = snapshot()
        val table = HeroSections.hero.map { it.name }
        val st = HeroSections.stable.map { it.name }
        // A new hero section nobody classified.
        assertTrue(problems(heroFields + "story", stableFields, table, st, HeroSections.HERO_FORMAT, hash, snap).any { "unclassified hero field 'story'" in it })
        assertTrue(problems(heroFields, stableFields + "relics", table, st, HeroSections.HERO_FORMAT, hash, snap).any { "unclassified stable field 'relics'" in it })
        // Classified, but the encoding changed and HERO_FORMAT stayed.
        val newHash = sha(signature(RpgState.serializer().descriptor) + "\nstory=CLASS|x:kotlin.Int")
        assertTrue(problems(heroFields + "story", stableFields, table + "story", st, HeroSections.HERO_FORMAT, newHash, snap).any { "without a HERO_FORMAT raise" in it })
        // Snapshot updated in place (same number, new hash): the old line no longer matches anything recorded = refused.
        assertTrue(problems(heroFields, stableFields, table, st, HeroSections.HERO_FORMAT, newHash, snap).isNotEmpty())
        // A raise with its new line passes.
        assertTrue(problems(heroFields + "story", stableFields, table + "story", st, HeroSections.HERO_FORMAT + 1, newHash, snap + (HeroSections.HERO_FORMAT + 1 to newHash)).isEmpty())
        // A raise that reuses an old encoding (same hash twice) is refused.
        assertTrue(problems(heroFields, stableFields, table, st, HeroSections.HERO_FORMAT + 1, hash, snap + (HeroSections.HERO_FORMAT + 1 to hash)).isNotEmpty())
        // The signature does see a nested change (a renamed field deep inside a section).
        assertTrue(signature(RpgState.serializer().descriptor).contains("companions:"))
    }
}
