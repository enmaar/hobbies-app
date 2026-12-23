package com.hobbies.tracker.ui.screens

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.rpg.CardShelf
import com.hobbies.tracker.rpg.RpgState

/**
 * Hobbies Test only (owner 2026-12-23): show about a third of the cards (every rarity) as owned in the card book, so the
 * book can be looked at right away. Display only: [CardShelf.preview] never touches the save, rewards or favourites.
 * The switch lives on this phone only (Settings > Appearance), on by default in Hobbies Test, always off in the real app.
 */
object TestCards {
    private const val FILE = "test_cards_local"
    var on by mutableStateOf(false)
        private set

    fun load(ctx: Context) {
        on = BuildConfig.IS_TEST && ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean("on", true)
    }

    fun set(ctx: Context, v: Boolean) {
        if (!BuildConfig.IS_TEST) return
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean("on", v).commit()
        on = v
    }

    /** The card book's entries, with the test preview when it is on. */
    fun entries(st: RpgState): List<CardShelf.Entry> = CardShelf.entries(st).let { if (BuildConfig.IS_TEST && on) CardShelf.preview(it) else it }
}
