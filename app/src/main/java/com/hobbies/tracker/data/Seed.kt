package com.hobbies.tracker.data

/**
 * The user's "up next" lists (sent as photos on 2026-11-27). Added once, in this order,
 * to the end of each queue. Titles already in the app are skipped.
 * Kobo books that were started keep their % read as "time left" progress.
 */
object Seed {
    const val VERSION = 3

    data class Entry(
        val title: String,
        val type: MediaType,
        val moment: Moment,
        val percentRead: Int? = null,
        val hoursToGo: Int? = null,
        val creator: String? = null,
        val chapter: Int = 0,
    )

    private fun book(t: String, by: String, pct: Int? = null, hrs: Int? = null) =
        Entry(t, MediaType.EBOOK, Moment.KOBO, pct, hrs, by)
    private fun manga(t: String, ch: Int) = Entry(t, MediaType.MANGA, Moment.QUICK, chapter = ch)
    private fun deck(t: String) = Entry(t, MediaType.GAME, Moment.DECK)
    private fun big(t: String) = Entry(t, MediaType.GAME, Moment.BIG_SCREEN)
    private fun series(t: String) = Entry(t, MediaType.SERIES, Moment.BEDTIME)
    private fun anime(t: String) = Entry(t, MediaType.ANIME, Moment.BEDTIME)

    val entries: List<Entry> = listOf(
        // Quick moments: manga from Mihon history, at the chapter shown there
        manga("Kill the Hero", 3),
        manga("Solo Leveling: Ragnarok", 1),
        manga("The Skeleton Soldier Failed to Defend the Dungeon", 21),
        manga("Fray", 0),
        manga("Return Survival", 1),
        manga("Omniscient Reader's Viewpoint", 1),
        manga("Haikyu!! (Color)", 1),
        manga("All You Need Is Kill", 1),

        // Steam Deck: the RPGs
        deck("Disco Elysium"),
        deck("Tales of Arise"),
        deck("Cyberpunk 2077"),
        deck("Elden Ring: Shadow of the Erdtree"),
        // Big screen
        big("Ghost of Tsushima"),
        big("Ghost of Yōtei"), // the "Ghost of Tsushima 2" on the list

        // Bedtime: series and anime, alternating
        series("Dirk Gently's Holistic Detective Agency"),
        anime("Made in Abyss"),
        series("Dark"),
        anime("Violet Evergarden"),
        series("Game of Thrones"),
        anime("The King's Avatar"), // only season 1 + the OVA
        series("Jury Duty Presents: Company Retreat"),
        anime("No Game No Life"),
        series("The White Lotus"),
        anime("Haikyu!!"),
        series("Widow's Bay"),
        anime("Attack on Titan"),
        series("Andor"),
        anime("Fire Force"),
        anime("Tokyo Revengers"),
        anime("Dororo"),

        // Kobo books: the ones already started first, then the rest in Kobo order
        book("How to Win Friends and Influence People", "Dale Carnegie", 12, 6),
        book("The Art Thief", "Michael Finkel", 4, 4),
        book("Return of the Lazy Dungeon Master", "Michael E. Shea", 1, 2),
        book("This Is How You Lose the Time War", "Amal El-Mohtar", 1, 2),
        book("The Three-Body Problem", "Cixin Liu", 1, 9),
        book("Hyperion", "Dan Simmons", 1, 12),
        book("H. P. Lovecraft: The Complete Collection", "H. P. Lovecraft"),
        book("Empire of the Vampire", "Jay Kristoff"),
        book("Orconomics", "J. Zachary Pike"),
        book("The 7 Habits of Highly Effective People", "Stephen R. Covey"),
        book("Atomic Habits", "James Clear"),
        book("Cigarettes", "Harry Mathews"),
        book("Malice", "John Gwynne"),
        book("The Farseer Trilogy", "Robin Hobb"),
        book("Jade City", "Fonda Lee"),
        book("How to Not Die Alone", "Logan Ury"),
        book("Influence: The Psychology of Persuasion", "Robert B. Cialdini"),
        book("Dance of Thieves", "Mary E. Pearson"),
        book("The Motive", "Patrick M. Lencioni"),
        book("Pre-Suasion", "Robert Cialdini"),
        book("The Psychology of Money", "Morgan Housel"),
        book("The Rage of Dragons", "Evan Winter"),
        book("The Shadow of What Was Lost", "James Islington"),
        book("Six of Crows", "Leigh Bardugo"),
        book("Train Dreams", "Denis Johnson"),
    )

    /** Progress corrections for titles already in the app (only moves forward). */
    val chapterFixes: Map<String, Int> = mapOf("Hajime no Ippo" to 709)
}
