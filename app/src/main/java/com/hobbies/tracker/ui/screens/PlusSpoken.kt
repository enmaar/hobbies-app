package com.hobbies.tracker.ui.screens

/** P7-09 A11Y-1: what TalkBack says for a +1 button: "+1 chapter" -> "Add 1 chapter to <title>". */
fun plusSpoken(step: String, title: String?): String {
    val what = step.trim().removePrefix("+").trim().let { if (it.isEmpty()) "progress" else it }
    return "Add $what" + (title?.takeIf { it.isNotBlank() }?.let { " to $it" } ?: "")
}
