package com.hobbies.tracker.shots

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import com.hobbies.tracker.MainActivity
import com.hobbies.tracker.repo
import com.hobbies.tracker.data.Moment as M
import com.hobbies.tracker.data.MediaType as T
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.theme.Skin
import com.hobbies.tracker.ui.theme.Skins
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/**
 * D850: local-only captures of the Mythic screens in the three skins (hobbies.shots=true; never in CI). The real app
 * runs in Robolectric (native graphics) at the S26 Ultra's shape (411 × 891 dp, 1080 × 2340 px), with Hobbies Test's
 * seeded titles and a hero made the way "Begin the adventure" makes one. Optional: -Dshots.only=<skin> and
 * -Dshots.views=<comma list>.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class MythicShots {
    @get:Rule(order = 0) val perms = org.junit.rules.TestRule { base, _ -> object : org.junit.runners.model.Statement() {
        override fun evaluate() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            app.getSharedPreferences(Skins.FILE, 0).edit().putString("skin", System.getProperty("shots.only") ?: "ARENA").commit()
            base.evaluate()
        } } }
    @get:Rule(order = 1) val rule = androidx.compose.ui.test.junit4.createEmptyComposeRule()
    private lateinit var activity: MainActivity

    private fun settle(ms: Int) {
        val steps = ms / 100
        repeat(steps) { Thread.sleep(60); shadowOf(android.os.Looper.getMainLooper()).idle(); rule.mainClock.advanceTimeBy(100) }
    }

    private fun tap(text: String, desc: Boolean = false) {
        val n = if (desc) rule.onAllNodesWithContentDescription(text, substring = true) else rule.onAllNodesWithText(text)
        n[0].performClick()
        settle(1800)
    }

    /** Clears a celebration that a seeded log brought up (media card reveal, "Something is coming"), like a person would. */
    private fun dismiss() {
        repeat(4) {
            val n = listOf("Tap to continue", "Skip").firstNotNullOfOrNull { t ->
                runCatching { rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().takeIf { it.isNotEmpty() }?.let { t } }.getOrNull()
            } ?: return
            runCatching { rule.onAllNodesWithText(n, substring = true)[0].performTouchInput { click() } }
            settle(1500)
        }
    }

    private fun shot(name: String) { dismiss(); ShotKit.save(activity, name) }

    private fun prop(k: String): String? = System.getProperty(k) ?: System.getenv(k.uppercase().replace('.', '_'))

    private fun back() { activity.onBackPressedDispatcher.onBackPressed(); settle(1500) }

    /** Generic sample content (no private titles): seven titles in the six moments, a long title, some time, cards. */
    private suspend fun seed(app: android.app.Application) {
        val repo = app.repo
        val have = repo.allItemsOnce()
        // The long-title check always gets its title; the rest only on an empty library.
        if (have.none { it.title.startsWith("The Extraordinarily Long") } && have.isNotEmpty()) { val id = repo.add("The Extraordinarily Long Chronicle of the Lantern Keepers of the Northern Sea", com.hobbies.tracker.data.MediaType.MANGA, com.hobbies.tracker.data.Moment.QUICK); repo.moveTo(id, com.hobbies.tracker.data.Place.UP_NEXT) }
        if (have.isNotEmpty()) { have.filter { it.status == com.hobbies.tracker.data.Status.ACTIVE }.take(5).forEachIndexed { i, it -> repo.logTime(it.id, 20 + i * 25) }; return }
        val rows = listOf(
            Triple("Iron Fist Saga", T.MANGA, M.QUICK), Triple("Northern Roads", T.AUDIOBOOK, M.CAR), Triple("Crystal Frontier", T.GAME, M.DECK),
            Triple("The Night Shift", T.SERIES, M.BEDTIME), Triple("Neon City Nights", T.GAME, M.BIG_SCREEN),
            Triple("The Extraordinarily Long Chronicle of the Lantern Keepers of the Northern Sea", T.MANGA, M.QUICK),
            Triple("Moonlit Harbour", T.ANIME, M.BEDTIME), Triple("Paper Lanterns", T.EBOOK, M.KOBO),
        )
        rows.forEachIndexed { i, (title, type, m) ->
            val id = repo.add(title, type, m, someday = i == 7)
            repo.get(id)?.let { repo.save(it.copy(chapter = 40 + i * 37, totalChapters = 120 + i * 90, episode = 3 + i, lastActivityAt = System.currentTimeMillis() - i * 3_600_000L)) }
            if (i < 5) repo.moveTo(id, com.hobbies.tracker.data.Place.NOW) else if (i < 7) repo.moveTo(id, com.hobbies.tracker.data.Place.UP_NEXT)
            if (i < 5) repo.logTime(id, 20 + i * 25)
        }
    }

    @Test fun views() {
        rule.mainClock.autoAdvance = false
        val ctl = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup()
        ctl.windowFocusChanged(true)
        activity = ctl.get()
        settle(3000)
        val app = RuntimeEnvironment.getApplication()
        kotlinx.coroutines.runBlocking {
            seed(app)
            val store = app.rpgStore
            if (store.state.value.cls == null) store.create(com.hobbies.tracker.rpg.HeroClass.MONK, prop("shots.name") ?: "Hero")
            store.process(firstTime = true)
            store.process()
            if (store.state.value.stickers.isEmpty()) store.updateForTest { st -> st.copy(stickers = com.hobbies.tracker.rpg.Stickers.all.take(9).associate { it.id to 1 }) }
            for (id in store.state.value.stickers.keys.sorted().take(5)) store.changeCards(store.identityToken()) { com.hobbies.tracker.rpg.CardShelf.toggleFav(it, id) }
        }
        if (prop("shots.samples") != "0") com.hobbies.tracker.ui.screens.MythicSanctuaryState.samples = true
        // Motion VI.2 (D873): shots.vi2=0 shows the current look (the switch off), for before/after sheets.
        if (prop("shots.vi2") == "0") com.hobbies.tracker.ui.screens.Vi2.set(app, false)
        // Daytime (like the approved targets): quiet hours would rest the wardrobe and calm the scenes.
        com.hobbies.tracker.system.QuietHours.clockForTest = java.time.LocalTime.of(10, 24)
        settle(3000)
        val skins = (prop("shots.skins") ?: "ARENA,ARCHIPELAGO,ORBIT").split(',').map { Skin.valueOf(it) }
        val views = prop("shots.views")?.split(',')?.toSet()
        val legacy = prop("shots.legacy") == "1"
        com.hobbies.tracker.ui.screens.Mythic.legacyForShots = legacy
        fun want(v: String) = (views == null || v in views) && (!legacy || v != "sanctuary")
        // The current look's own screen for a view (its "before"): opened as the app's shortcuts open it.
        fun open(route: String) { ctl.newIntent(android.content.Intent(activity, MainActivity::class.java).putExtra("open_route", route)); settle(2500) }
        fun safe(name: String, f: () -> Unit) = runCatching(f).onFailure { System.err.println("SHOT FAILED $name: $it"); it.printStackTrace() }
        for (s in skins) {
            Skins.set(app, s)
            settle(1500)
            val k = s.name.lowercase()
            safe("home") { if (want("home")) { tap("Home"); settle(2500); shot("01_home_$k") } }
            safe("hero") { tap("Hero"); settle(2000); if (want("hero")) shot("02_hero_$k") }
            if (legacy) {
                safe("companions") { if (want("companions")) { open("hero/companions"); shot("03_companions_$k") } }
                safe("wardrobe") { if (want("wardrobe")) { open("hero/wardrobe"); shot("05_wardrobe_$k") } }
                safe("cards") { if (want("cards")) { open("hero/stickers"); shot("07_cardbook_$k") } }
                safe("village") { if (want("village")) { open("world"); shot("04_village_$k"); back() } }
            } else safe("companions") { if (want("companions") || want("sanctuary")) {
                tap("Companions"); settle(1500); shot("03_companions_$k")
                if (want("sanctuary")) { tap("Visit Sanctuary"); settle(2500); shot("10_sanctuary_$k"); back() }
                back()
            } }
            if (!legacy) safe("village") { if (want("village")) { tap("Village"); settle(2500); shot("04_village_$k"); back() } }
            if (!legacy) safe("wardrobe") { if (want("wardrobe")) { tap("Wardrobe"); settle(2000); shot("05_wardrobe_$k"); back() } }
            if (!legacy) safe("cards") { if (want("cards")) { tap("Card book"); settle(2500); shot("07_cardbook_$k"); back() } }
            safe("library") { if (want("library")) { tap("Library"); settle(2000); shot("06_library_$k") } }
            safe("stats") { if (want("stats")) { tap("Stats"); settle(2500); shot("08_stats_$k") } }
            safe("settings") { if (want("settings")) { tap("Settings"); settle(2000); shot("09_settings_$k") } }
        }
    }
}
