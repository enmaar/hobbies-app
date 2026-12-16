package com.hobbies.tracker.importx

import com.hobbies.tracker.sync.Http
import com.hobbies.tracker.sync.a
import com.hobbies.tracker.sync.int
import com.hobbies.tracker.sync.o
import com.hobbies.tracker.sync.obj
import com.hobbies.tracker.sync.str

/**
 * P7-08p (D486): the owned games only (app id, name, total minutes), for the history import PREVIEW. The same documented
 * Steam Web API calls as the Steam sync, kept here so the sync code stays untouched; nothing is paired, logged or written.
 */
internal object SteamLive {
    private const val API = "https://api.steampowered.com"

    private fun resolveId(key: String, input: String): String {
        val t = input.trim().trimEnd('/')
        Regex("(\\d{17})").find(t)?.let { return it.value }
        val vanity = Regex("steamcommunity\\.com/id/([^/?#]+)").find(t)?.groupValues?.get(1) ?: t
        val o = Http.getJson("$API/ISteamUser/ResolveVanityURL/v1/?key=${Http.enc(key)}&vanityurl=${Http.enc(vanity)}").obj?.o("response")
        return o?.str("steamid") ?: throw IllegalStateException("Couldn't find that Steam profile. Paste your profile link or 17-digit SteamID.")
    }

    fun owned(key: String, idInput: String): List<SteamOwned.Game> {
        val id = resolveId(key, idInput)
        val res = Http.getJson("$API/IPlayerService/GetOwnedGames/v1/?key=${Http.enc(key)}&steamid=$id&include_appinfo=1&include_played_free_games=1&format=json").obj?.o("response")
        val games = res?.a("games")?.mapNotNull { it.obj } ?: throw IllegalStateException("No games visible. In Steam, set Profile › Privacy › Game details to Public.")
        return games.mapNotNull { g -> SteamOwned.Game(g.int("appid")?.toString() ?: return@mapNotNull null, g.str("name") ?: return@mapNotNull null, g.int("playtime_forever") ?: 0) }
    }
}
