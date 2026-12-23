package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Checkroom
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.rpg.Gear
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.theme.Skin
import com.hobbies.tracker.world.World
import kotlin.math.PI
import kotlin.math.sin

/** Village A's map pins: the catalog place and where its label sits on the painted map (fractions of the map box). */
object MythicVillageRules {
    data class Pin(val id: String, val fx: Float, val fy: Float)
    /** Positions from the approved V layout (390 × 844 reference, map 358 × 449 at 16, 160). */
    val PINS = listOf(Pin("bld:observatory", 0.65f, 0.19f), Pin("bld:library", 0.06f, 0.43f), Pin("bld:vault", 0.79f, 0.48f), Pin("bld:home", 0.46f, 0.78f))

    /** The tabs: Map, Walk, Regions, Sanctuary (Sanctuary opens its own screen). */
    val TABS = listOf("Map", "Walk", "Regions", "Sanctuary")

    /** The eyebrow over the chosen place. */
    fun eyebrow(id: String): String = if (id == "bld:home") "YOUR HOME" else "PLACE"
    /** The 3.9 s light cycle: 0..1..0 (window glow), smooth. */
    fun light(t: Float): Float = (0.5f - 0.5f * kotlin.math.cos(2.0 * PI * ((t % 3.9f) / 3.9f)).toFloat())
}

/**
 * Village A · Map (D850): Map / Walk / Regions / Sanctuary; the painted village with four live pins (Home, Library, Vault,
 * Observatory, each from the world catalog with its real locked state), lights breathing on a 3.9 s cycle and the Arena
 * rain; the chosen place with its name and its action (Home: Open wardrobe). Walk and Regions are the living village and
 * the regions map as they are today; every place stays in the list below (the text equivalent), with "Small village on Home".
 */
@Composable
fun MythicVillageScreen(state: AppState, padding: PaddingValues, onBack: () -> Unit, onOpen: (String) -> Unit, onSanctuary: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    remember { WorldPrefs.load(ctx); true }
    DeriveWorld()
    val data by rememberMythicHero()
    var tab by rememberSaveable { mutableStateOf(if (WorldLive.mode == WorldLive.Mode.STRIP) 1 else if (WorldLive.mode == WorldLive.Mode.REGIONS) 2 else 0) }
    var chosen by rememberSaveable { mutableStateOf("bld:home") }
    var list by rememberSaveable { mutableStateOf(false) }
    MythicPage("Village", onBack, actions = { MythicIconButton(Icons.Outlined.Explore, if (list) "Hide every place" else "Every place as a list", { list = !list }) }) { top ->
        val t = LocalMythic.current
        if (!WorldLive.live) { Box(Modifier.padding(top = top + 16.dp, start = 16.dp, end = 16.dp)) { MythicPanel(Modifier.fillMaxWidth()) { Text("The village is not switched on yet.", color = t.muted, style = Mythic.body) } }; return@MythicPage }
        val pickTab: (Int) -> Unit = { i ->
            when (i) {
                3 -> onSanctuary()
                else -> { tab = i; WorldPrefs.setMode(ctx, listOf(WorldLive.Mode.MAP, WorldLive.Mode.STRIP, WorldLive.Mode.REGIONS)[i]) }
            }
        }
        if (tab == 2) {
            LazyColumn(contentPadding = PaddingValues(top = top + 6.dp, bottom = padding.calculateBottomPadding() + 16.dp, start = 16.dp, end = 16.dp)) {
                item(key = "tabs") { MythicTabs(MythicVillageRules.TABS, 2, pickTab); Spacer(Modifier.height(12.dp)) }
                if (!RegionsLive.ready) item(key = "wait") { Text("Reading your places…", color = t.muted, style = Mythic.body) }
                else regionsMapItems(RegionsLive, "Regions", "A region opens when you finish a title in its moment; the far ford opens with your story. Never with gold.",
                    listOf("Log" to "home", "Library" to "library", "Hero" to "hero", "Stats" to "stats"), onOpen)
            }
            return@MythicPage
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = top + 6.dp, bottom = padding.calculateBottomPadding() + 16.dp).padding(horizontal = Mythic.SIDE.dp)) {
            MythicTabs(MythicVillageRules.TABS, tab, pickTab)
            Spacer(Modifier.height(Mythic.GAP.dp + 17.dp))
            val art = SkinArt.remember("my_map${t.index}")
            if (tab == 0 && art != null) PaintedMap(art, t.skin, chosen) { chosen = it }
            else Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(Mythic.PIC_RADIUS.dp))) {
                // The living village (map or walk) as drawn today, where no painted map exists or for Walk.
                WorldPicture(preview = false, onTapPlace = { mp -> mp?.let { p -> WorldLive.select(p.id); chosen = p.id } })
            }
            Spacer(Modifier.height(25.dp))
            val v = WorldLive.view
            val place = WorldLive.place(chosen)
            if (tab == 1) Text("Tap the picture to walk. Walking and visiting never change your progress.", color = t.muted, style = Mythic.small)
            else if (place != null) {
                Text(MythicVillageRules.eyebrow(place.id), color = t.accent, style = Mythic.eyebrow)
                Spacer(Modifier.height(4.dp))
                val homeName = data?.let { d -> Gear.homes.getOrNull(com.hobbies.tracker.rpg.Wardrobe.worn(d.st, com.hobbies.tracker.rpg.Tiers(d.hero.weaponTier, d.hero.armorTier, d.st.home)).home) }
                val name = if (!place.open) World.LOCKED else if (place.id == "bld:home") homeName ?: place.name ?: "" else place.name ?: ""
                Text(name, color = t.text, style = Mythic.h2, modifier = Modifier.semantics { heading() }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!place.open) Text("It opens from real progress and story, never from gold or visits.", color = t.muted, style = Mythic.small)
                else place.blurb?.let { Text(it, color = t.muted, style = Mythic.small, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                Spacer(Modifier.height(22.dp))
                if (place.open) place.opens?.let { r ->
                    val home = r == "hero:wardrobe"
                    MythicPrimary(if (home) "Open wardrobe" else "Open " + routeLabel(r).removePrefix("the "), { onOpen(r) }, Modifier.fillMaxWidth(),
                        icon = if (home) Icons.Outlined.Checkroom else Icons.AutoMirrored.Outlined.OpenInNew)
                }
            }
            if (list && v != null) {
                Spacer(Modifier.height(24.dp))
                Text("Every place", color = t.text, style = Mythic.h3, modifier = Modifier.semantics { heading() })
                Spacer(Modifier.height(8.dp))
                World.search(WorldLive.rows(), "").forEach { r ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(12.dp)).clickable(enabled = WorldLive.place(r.id) != null) { chosen = r.id; WorldLive.select(r.id) }.padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(r.label, color = t.text, style = Mythic.bodyBold); Text(r.kind, color = t.muted, style = Mythic.small) }
                        r.opens?.let { route -> Text("Open", color = t.accent, style = Mythic.bodyBold, modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { onOpen(route) }.padding(14.dp)) }
                    }
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Small village on Home", color = t.text, style = Mythic.bodyBold); Text("A still picture of your village with quick links.", color = t.muted, style = Mythic.small) }
                    Switch(WorldPrefs.preview, { WorldPrefs.setPreview(ctx, it) }, colors = SwitchDefaults.colors(checkedTrackColor = t.accent, checkedThumbColor = t.onAccent))
                }
            }
        }
    }
}

/** The painted map (449 high) with the light cycle, the Arena rain, and the four pins from the catalog. */
@Composable
private fun PaintedMap(art: androidx.compose.ui.graphics.ImageBitmap, skin: Skin, chosen: String, onPick: (String) -> Unit) {
    val t = LocalMythic.current
    val sec = (LocalVi2Clock.current ?: rememberMythicSeconds()) // VI.2: reuse the page's one clock (no second frame loop)
    BoxWithConstraints(Modifier.fillMaxWidth().height(449.dp).clip(RoundedCornerShape(Mythic.PIC_RADIUS.dp)).border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(Mythic.PIC_RADIUS.dp))
        .semantics { contentDescription = "Village map. Every place is also in the list (compass button)." }) {
        Image(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        // Window light breathing on its 3.9 s cycle (warm, added over the lit lower half), and the Arena's rain.
        val vi2 = vi2Lights()
        // VI.2: the map's own lamps, falls, water and weather (they replace the broad window glow and star glints below).
        if (vi2) Box(Modifier.fillMaxSize().vi2Panel(Vi2Fx.Panel.VILLAGE))
        if (vi2) Canvas(Modifier.fillMaxSize()) { if (skin == Skin.ARENA) arenaWeather(sec.value, floor = 1.2f, rain = true, light = false) }
        else Canvas(Modifier.fillMaxSize()) {
            val l = MythicVillageRules.light(sec.value)
            drawRect(Brush.radialGradient(listOf(Color(0xFFFFC46B).copy(alpha = 0.10f + 0.12f * l), Color.Transparent), center = Offset(size.width * 0.5f, size.height * 0.80f), radius = size.width * 0.55f), blendMode = BlendMode.Screen)
            drawRect(Brush.radialGradient(listOf(Color(0xFFFFC46B).copy(alpha = 0.06f + 0.08f * (1f - l)), Color.Transparent), center = Offset(size.width * 0.15f, size.height * 0.50f), radius = size.width * 0.35f), blendMode = BlendMode.Screen)
            if (skin == Skin.ARENA) arenaWeather(sec.value, floor = 1.2f, rain = true)
            if (skin == Skin.ORBIT) {
                // Star glints above the ridge (the Orbit sky), twinkling on their own clocks.
                repeat(14) { i ->
                    val x = ((i * 0.618f) % 1f) * size.width
                    val y = ((i * 0.377f) % 1f) * size.height * 0.28f
                    val a = 0.25f + 0.45f * (0.5f + 0.5f * sin(sec.value * (1.3f + i * 0.17f) + i)).toFloat()
                    drawCircle(Color.White.copy(alpha = a), 1.2.dp.toPx(), Offset(x, y))
                }
            }
        }
        MythicVillageRules.PINS.forEach { pin ->
            val p = WorldLive.place(pin.id) ?: return@forEach
            val on = pin.id == chosen
            Row(
                // 48 dp touch target; the 29 dp pin is drawn in its middle (same place as the V layout).
                Modifier.offset(x = maxWidth * pin.fx, y = maxHeight * pin.fy - 9.5.dp).heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClickLabel = "Show") { onPick(pin.id); WorldLive.select(pin.id) }
                    .semantics { selected = on }
                    .padding(vertical = 9.5.dp).clip(RoundedCornerShape(20.dp))
                    .background(if (on) t.accent else Color(0xE6081220)).border(1.dp, if (on) t.accent else Color.White.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
                    .heightIn(min = 29.dp).padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!p.open) { Icon(Icons.Outlined.Lock, null, tint = if (on) t.onAccent else Color.White, modifier = Modifier.size(13.dp)); Spacer(Modifier.size(4.dp)) }
                Text(if (p.open) p.name ?: p.label else "Locked", color = if (on) t.onAccent else Color.White, style = Mythic.label)
            }
        }
    }
}
