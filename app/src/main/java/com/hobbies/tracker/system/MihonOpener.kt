package com.hobbies.tracker.system

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Opens one manga's own page in your Mihon library.
 *
 * Mihon has no public link that opens a library manga by its title, so the app opens Mihon's Library,
 * and the scroll catcher (Hobbies' accessibility helper) then types the title into Mihon's library search
 * and taps the matching manga. Library search only shows manga in your library, so it lands on your own copy
 * (with your chapters and the Resume button). Then it taps that Resume (or Start) button, so the reader opens
 * at your next chapter (owner ask 2026-12-24, D974). Nothing on screen is stored or sent.
 *
 * Steps run on Mihon's screen events, for at most [WINDOW_MS] after the request.
 */
object MihonOpener {
    private const val WINDOW_MS = 15_000L

    @Volatile private var pkg: String? = null
    @Volatile private var title: String? = null
    @Volatile private var until = 0L
    private const val RESUME_MS = 6_000L // after the manga opens: how long to look for its Resume button
    private var step = 0          // 0 = open search, 1 = type title, 2 = tap result, 3 = tap Resume
    private var stepAt = 0L
    private var shortQuery = false

    /** Called right before Mihon's Library is opened. */
    fun request(mihonPkg: String, mangaTitle: String) {
        pkg = mihonPkg; title = mangaTitle; until = System.currentTimeMillis() + WINDOW_MS
        step = 0; stepAt = 0L; shortQuery = false
    }

    fun cancel() { until = 0L; title = null }

    fun isPending(): Boolean = title != null && System.currentTimeMillis() < until

    fun isActiveFor(eventPkg: String): Boolean = title != null && eventPkg == pkg && System.currentTimeMillis() < until

    private val searchLabels = listOf("search", "zoek", "recherch", "such", "buscar", "cerca", "pesquis")

    /** Mihon's Resume / Start button words (action_resume, action_start) in the languages a phone here may use. */
    private val resumeLabels = setOf(
        "resume", "start", "hervatten", "beginnen", "fortfahren", "starten", "reprendre", "commencer",
        "reanudar", "empezar", "riprendi", "inizia", "retomar", "iniciar",
    )

    /** True for exactly the label of Mihon's Resume / Start button (never a chapter name that merely contains it). */
    fun isResumeLabel(text: CharSequence?): Boolean = text != null && norm(text.toString()) in resumeLabels

    /** Where Mihon's Resume button sits: the lower part of the screen, away from the left edge where chapter rows start. */
    fun inResumeSpot(left: Int, top: Int, screenW: Int, screenH: Int): Boolean = top > screenH * 0.6f && left > screenW * 0.3f

    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /** The query to type: the full title, or (after no results) its first meaningful words. */
    private fun query(t: String): String {
        if (!shortQuery) return t
        val words = t.split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotBlank() }
        return words.take(2).joinToString(" ").ifBlank { t }
    }

    fun onEvent(service: AccessibilityService) {
        val t = title ?: return
        val now = System.currentTimeMillis()
        if (now > until) { cancel(); return }
        if (now - stepAt < 350) return // let Mihon draw the last step first
        val root = runCatching { service.rootInActiveWindow }.getOrNull() ?: return
        if (root.packageName?.toString() != pkg) return
        val screenH = service.resources.displayMetrics.heightPixels

        val field = find(root) { it.isEditable && it.isVisibleToUser }
        when (step) {
            0 -> {
                if (field != null) { step = 1; onEvent(service); return }
                val button = find(root) { n ->
                    val d = n.contentDescription?.toString()?.lowercase() ?: return@find false
                    if (!n.isVisibleToUser || searchLabels.none { d.contains(it) }) return@find false
                    val r = Rect(); n.getBoundsInScreen(r); r.top < screenH * 0.25f
                } ?: return
                clickable(button)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                step = 1; stepAt = now
            }
            1 -> {
                field ?: return
                val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query(t)) }
                field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                step = 2; stepAt = now
            }
            2 -> {
                val want = norm(t)
                val first = want.split(" ").firstOrNull().orEmpty()
                val r = Rect()
                val hit = find(root) { n ->
                    if (n.isEditable || !n.isVisibleToUser) return@find false
                    val txt = norm((n.text ?: n.contentDescription)?.toString() ?: return@find false)
                    if (txt.isEmpty()) return@find false
                    n.getBoundsInScreen(r)
                    if (r.top < screenH * 0.12f) return@find false // skip the search bar and title
                    txt == want || txt.startsWith(want) || want.startsWith(txt) || (shortQuery && first.length >= 3 && txt.startsWith(first))
                }
                if (hit != null) {
                    if (clickable(hit)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
                        step = 3; stepAt = now; until = minOf(until, now + RESUME_MS)
                    } else cancel()
                } else if (!shortQuery && now - stepAt > 2_500) {
                    // Mihon may name it slightly differently: search again with the first words only.
                    shortQuery = true; step = 1; stepAt = now
                }
            }
            3 -> {
                // The manga's own page: its round Resume button sits at the bottom right. Only that exact label there
                // is tapped; when it isn't shown (all read, or a different screen), nothing is tapped and the window ends.
                val w = service.resources.displayMetrics.widthPixels
                val r = Rect()
                val fab = find(root) { n ->
                    if (!n.isVisibleToUser || !isResumeLabel(n.text)) return@find false
                    n.getBoundsInScreen(r); inResumeSpot(r.left, r.top, w, screenH)
                } ?: return
                clickable(fab)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                cancel()
            }
        }
    }

    private fun clickable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var c: AccessibilityNodeInfo? = n
        var depth = 0
        while (c != null && !c.isClickable && depth < 6) { c = c.parent; depth++ }
        return c?.takeIf { it.isClickable }
    }

    private fun find(root: AccessibilityNodeInfo, test: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        var seen = 0
        while (stack.isNotEmpty() && seen < 2500) {
            val n = stack.removeFirst()
            seen++
            if (test(n)) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        return null
    }
}
