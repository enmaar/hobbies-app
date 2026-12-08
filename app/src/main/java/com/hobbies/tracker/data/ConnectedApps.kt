package com.hobbies.tracker.data

/**
 * P4-04 (D111, DEF-14): the Connected apps page's overview. One plain status per service, worked out only from what is
 * saved on this phone (settings and the secrets store). Pure: no network, no key is ever returned or shown.
 */
object ConnectedApps {
    enum class State(val label: String) {
        SET("✓ Connected"),
        ATTENTION("⚠ Needs attention"),
        NOT_SET("Not set up"),
    }

    enum class Service(val emoji: String, val title: String, val does: String) {
        ANILIST("📖", "Mihon and anime (AniList)", "Your manga chapters and anime episodes come in from your AniList list."),
        TRAKT("📺", "Nuvio and series (Trakt)", "The episodes you watch in Nuvio come in through Trakt."),
        LISTEN("🎧", "Listen (audiobooks)", "Follows the chapter and time left while Listen plays."),
        STEAM("🎮", "Steam", "Your Steam playtime comes in by itself."),
        PSN("🕹️", "PlayStation", "Your PlayStation playtime comes in by itself (unofficial)."),
        RAWG("🖼️", "Game info (RAWG)", "Better game covers and a rough average length. Optional."),
        IGDB("⏱️", "Game lengths (IGDB)", "Real \"time to beat\" lengths for games. Optional."),
    }

    /** What the page knows. Booleans only for secrets: the rules never see a key itself. */
    data class Input(
        val anilistUser: Boolean = false,
        val traktConnected: Boolean = false,
        val traktClientId: Boolean = false,
        val traktUser: Boolean = false,
        val listenOn: Boolean = false,
        val listenAccess: Boolean = false,
        val steamKey: Boolean = false,
        val steamId: Boolean = false,
        val psnRefresh: Boolean = false,
        val psnCode: Boolean = false,
        /** Days until the PlayStation sign-in runs out, when known. */
        val psnDaysLeft: Int? = null,
        val psnWarnDays: Int = 7,
        val rawgKey: Boolean = false,
        val igdbId: Boolean = false,
        val igdbSecret: Boolean = false,
    )

    fun state(s: Service, i: Input): State = when (s) {
        Service.ANILIST -> if (i.anilistUser) State.SET else State.NOT_SET
        Service.TRAKT -> when {
            i.traktConnected -> State.SET
            i.traktClientId && i.traktUser -> State.SET
            // A Client ID alone: Connect or a user name is still missing.
            i.traktClientId || i.traktUser -> State.ATTENTION
            else -> State.NOT_SET
        }
        Service.LISTEN -> when {
            !i.listenOn -> State.NOT_SET
            i.listenAccess -> State.SET
            else -> State.ATTENTION
        }
        Service.STEAM -> when {
            i.steamKey && i.steamId -> State.SET
            i.steamKey || i.steamId -> State.ATTENTION
            else -> State.NOT_SET
        }
        Service.PSN -> when {
            i.psnRefresh && (i.psnDaysLeft == null || i.psnDaysLeft > i.psnWarnDays) -> State.SET
            i.psnRefresh || i.psnCode -> State.ATTENTION
            else -> State.NOT_SET
        }
        Service.RAWG -> if (i.rawgKey) State.SET else State.NOT_SET
        Service.IGDB -> when {
            i.igdbId && i.igdbSecret -> State.SET
            i.igdbId || i.igdbSecret -> State.ATTENTION
            else -> State.NOT_SET
        }
    }

    /** The overview lines, in page order. */
    fun overview(i: Input): List<Pair<Service, State>> = Service.entries.map { it to state(it, i) }

    /** "3 of 7 connected · 1 needs attention" */
    fun summary(i: Input): String {
        val o = overview(i)
        val set = o.count { it.second == State.SET }
        val att = o.count { it.second == State.ATTENTION }
        return "$set of ${o.size} connected" + if (att > 0) " · $att need${if (att == 1) "s" else ""} attention" else ""
    }
}
