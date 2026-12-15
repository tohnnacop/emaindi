package com.tohnna.emaindi

/** Finds web links in message text. Plain Kotlin, so it can be tested without a phone. */
object Links {
    class Link(val start: Int, val end: Int, val url: String)

    private val pattern = Regex(
        "(?i)(?<![\\w@.-])(?:https?://[^\\s<>\"]+|www\\.[^\\s<>\"]+|" +
            "(?:[a-z0-9-]+\\.)+(?:com|in|org|net|io|app|dev|ai|co|me|edu|gov)(?![\\w.-]*@)(?![\\w-])(?:/[^\\s<>\"]*)?)"
    )

    fun find(text: String): List<Link> = pattern.findAll(text).mapNotNull { m ->
        var shown = m.value.trimEnd('.', ',', '!', '?', ':', ';', '\'')
        // a closing bracket belongs to the sentence unless the link opened one
        while (shown.endsWith(")") && shown.count { it == '(' } < shown.count { it == ')' }) shown = shown.dropLast(1)
        if (shown.isEmpty()) return@mapNotNull null
        val url = if (shown.startsWith("http://", true) || shown.startsWith("https://", true)) shown
        else "https://$shown"
        Link(m.range.first, m.range.first + shown.length, url)
    }.toList()
}
