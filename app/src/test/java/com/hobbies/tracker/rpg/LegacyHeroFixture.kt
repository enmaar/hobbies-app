package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import kotlinx.serialization.Serializable

/**
 * B03a: the shape of test-fixtures/b03a/legacy-heroes.json, made by the pre-B03a engine
 * (see test-fixtures/b03a/FixtureGen.kt.txt). [Expected] is what that engine showed at [LegacyHero.now].
 */
@Serializable
data class Expected(
    val xp: Int, val level: Int, val gold: Int, val shards: Int, val home: Int, val weaponTier: Int, val armorTier: Int,
    val skillPoints: Int, val freezesLeft: Int, val missedDays: List<String>, val hp: Int, val stickers: Map<String, Int>,
    val claimedCount: Int, val bossTiers: Map<String, Int>, val todayQuestIds: List<String>, val streak: Int,
)

@Serializable
data class LegacyHero(
    val name: String, val about: String, val now: Long, val freezeOn: Boolean, val pauseDays: String,
    val unlocked: List<String>, val items: List<Item>, val logs: List<LogEntry>, val hero: RpgState, val expected: Expected,
)

@Serializable
data class LegacyFile(val note: String, val engine: String, val zone: String, val heroes: List<LegacyHero>)
