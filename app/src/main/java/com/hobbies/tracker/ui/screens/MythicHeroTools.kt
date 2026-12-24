package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.rpg.Hero
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.ui.components.LocalMythicFrame

/** Screen fix 5 (D890): the Mythic Hero tools' pure rules (unit-tested). */
internal object MythicHeroToolsRules {
    /** The four short tool pages, in tab order. */
    val TABS = listOf(HeroSection.QUESTS, HeroSection.BOSSES, HeroSection.SKILLS, HeroSection.SHOP)

    /** A part the tabs don't hold (Wardrobe, Card book, Companions from their own Mythic screen's menu) shows alone. */
    fun tabbed(part: HeroSection): Boolean = part in TABS

    /** The page title: the part's name ("Quests"), "Hero details" for the details page, "Card book" for the stickers. */
    fun title(part: HeroSection, details: Boolean): String = when {
        details -> "Hero details"
        part == HeroSection.STICKERS -> "Card book"
        else -> part.label
    }
}

/**
 * Screen fix 5 (D890): the Hero tools in a new skin. Quests, Bosses, Skills and Shop are four short pages behind
 * [MythicTabs] (same hero, same skin header as the Hero page; the gold on the right); a part opened from a Mythic screen's
 * menu (the whole wardrobe, card book or companion list) shows alone. The quiet Hero details page holds the rest of the
 * old overview: your hero, imports, the vault, titles, stats, the loot log, the break, habits and the museum. The old
 * monk scene and the second copies of the Wardrobe, Card book and Companions tiles are gone; every card is the current
 * look's own (no function lost). Back (arrow or gesture) leaves for the new Hero page in one step.
 */
@Composable
internal fun MythicHeroTools(
    padding: PaddingValues, part: HeroSection, details: Boolean, hero: Hero, st: RpgState, readOnly: Boolean, list: LazyListState,
    onBack: () -> Unit, onPick: (HeroSection) -> Unit, onDetails: (() -> Unit)?,
    detailsTop: LazyListScope.() -> Unit, sections: LazyListScope.(HeroSection) -> Unit,
) {
    val t = Mythic.current
    val nf = remember { java.text.NumberFormat.getIntegerInstance() }
    val shown = if (details) HeroSection.OVERVIEW else if (part == HeroSection.OVERVIEW) HeroSection.QUESTS else part
    val tabbed = !details && MythicHeroToolsRules.tabbed(shown)
    MythicPage(MythicHeroToolsRules.title(shown, details), onBack, actions = {
        Row(
            Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Open the shop", enabled = !details) { onPick(HeroSection.SHOP) }
                .semantics(mergeDescendants = true) { contentDescription = "${nf.format(hero.state.gold)} gold" }
                .padding(vertical = 9.dp, horizontal = 4.dp)
                .clip(RoundedCornerShape(20.dp)).background(Color(0xCC060B14)).border(1.dp, t.text.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Restyle (D911): a real gold coin instead of the ring (owner's ask).
            GoldCoin()
            Spacer(Modifier.width(6.dp))
            Text(nf.format(hero.state.gold), color = t.text, style = Mythic.label)
        }
    }) { top ->
        Column(Modifier.fillMaxSize().padding(top = top)) {
            if (tabbed) {
                MythicTabs(MythicHeroToolsRules.TABS.map { it.label }, MythicHeroToolsRules.TABS.indexOf(shown), { onPick(MythicHeroToolsRules.TABS[it]) },
                    Modifier.padding(horizontal = Mythic.SIDE.dp, vertical = 6.dp))
            }
            CompositionLocalProvider(LocalMythicFrame provides true) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    state = list,
                    contentPadding = PaddingValues(start = Mythic.SIDE.dp, end = Mythic.SIDE.dp, top = 8.dp, bottom = padding.calculateBottomPadding() + 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (details) {
                        // The same painted hero as the Hero page (the red scarf), never the old monk scene.
                        item(key = "md-hero") { DetailsHeader(hero, st) }
                        detailsTop()
                    }
                    sections(shown)
                    if (!details && shown == HeroSection.QUESTS && onDetails != null) item(key = "md-more") {
                        MythicPanel(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open hero details") { onDetails?.invoke() }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Info, null, tint = t.text, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(12.dp))
                                Text("Hero details · titles, imports, loot log", color = t.text, style = Mythic.body, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailsHeader(hero: Hero, st: RpgState) {
    val t = LocalMythic.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        val pic = SkinArt.remember(heroPortrait(t, hero.level))
        MythicPicture(pic, Modifier.size(72.dp).border(1.dp, t.line, RoundedCornerShape(11.dp)), radius = 11.dp, alignment = BiasAlignment(0f, -0.55f))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(st.name, color = t.text, style = Mythic.h3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Level ${hero.level} · ${hero.streak}-day streak", color = t.muted, style = Mythic.small)
        }
    }
}

/** Restyle (D911): the gold badge's coin (owner's ask: a real coin, not a ring). Silent: the badge says the amount. */
@Composable
internal fun GoldCoin(diameter: androidx.compose.ui.unit.Dp = 16.dp) = androidx.compose.foundation.Canvas(Modifier.size(diameter).clearAndSetSemantics { }) {
    // Drawn, not an emoji: no font can show it as an empty box (D911).
    val r = size.minDimension / 2f
    drawCircle(Color(0xFF8A5A12), r)
    drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(
        listOf(Color(0xFFFFF1A8), Color(0xFFF2C14E), Color(0xFFC88A1E)),
        center = center.copy(x = center.x - r * 0.3f, y = center.y - r * 0.35f), radius = r * 1.2f), r * 0.86f)
    drawCircle(Color(0xFF9A6614), r * 0.58f, style = androidx.compose.ui.graphics.drawscope.Stroke(width = r * 0.12f))
    drawCircle(Color(0x99FFFFFF), r * 0.16f, center.copy(x = center.x - r * 0.38f, y = center.y - r * 0.4f))
}
