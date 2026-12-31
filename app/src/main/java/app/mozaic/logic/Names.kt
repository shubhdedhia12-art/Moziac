package app.mozaic.logic

/** A recognised line of text and its height in pixels (bigger writing is more likely the name). */
data class OcrLine(val text: String, val height: Int)

private val noise = setOf(
    "search", "google", "images", "videos", "news", "all", "home", "wikipedia", "youtube",
    "instagram", "share", "follow", "following", "more", "settings", "cancel", "back",
    "internet", "connection", "offline", "overview", "shopping", "maps", "www", "com", "http", "https", "lte", "volte", "wifi"
)

fun cleanName(raw: String): String =
    raw.replace(Regex("[^\\p{L}\\p{M}.'\\- ]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim(' ', '.', '-', '\'')

private fun usable(name: String): Boolean {
    val words = name.split(' ')
    return name.length in 3..40 && words.size <= 5 && words.none { it.lowercase() in noise }
}

/** Returns likely names, best first. */
fun nameCandidates(lines: List<OcrLine>): List<String> {
    val cleaned = lines.map { OcrLine(cleanName(it.text), it.height) }.filter { usable(it.text) }
    val ranked = cleaned.sortedByDescending {
        val words = it.text.split(' ').size
        it.height * (if (words in 2..3) 1.5 else 1.0)
    }.map { it.text }
    // A name written over two or three short lines, e.g. "Taylor" / "Swift".
    val parts = cleaned.distinctBy { it.text.lowercase() }
    val joined = parts.joinToString(" ") { it.text }
    val stacked = parts.size in 2..3 && joined.split(' ').size <= 4
    return (if (stacked) listOf(joined) + ranked else ranked).distinct().take(4)
}

private val leadIn = Regex(
    "^.*?\\b(celebrity is|name is|thinking of|thinking about|i choose|i chose|i pick|i picked|it is|it's)\\s+",
    RegexOption.IGNORE_CASE
)
private val chatter = setOf(
    "i", "you", "the", "a", "an", "is", "are", "am", "what", "who", "how", "why", "yes", "no", "ok",
    "okay", "and", "or", "my", "your", "this", "that", "of", "to", "it", "me", "can", "do", "so"
)

/** Names in speech. Without a lead-in such as "the name is", two or three words are required. */
fun spokenCandidates(phrases: List<String>): List<String> = phrases.mapNotNull { phrase ->
    val led = leadIn.containsMatchIn(phrase)
    val name = cleanName(leadIn.replace(phrase, ""))
    val words = name.lowercase().split(' ')
    val count = if (led) 1..4 else 2..3
    if (name.length >= 3 && words.size in count && words.none { it in chatter }) name else null
}.distinct()

private fun squash(s: String) = s.lowercase().filter { it.isLetter() }
private fun words(s: String) = s.lowercase().split(' ', '-').filter { it.length >= 3 }.toSet()

/** True when what the camera read and what was heard point to the same name. */
fun agrees(a: String, b: String): Boolean =
    squash(a) == squash(b) || words(a).intersect(words(b)).isNotEmpty()

/** Guards against ordinary talk matching an unrelated person. */
fun titleMatches(heard: String, title: String): Boolean {
    val wanted = words(heard)
    return squash(title).contains(squash(heard)) ||
        (wanted.isNotEmpty() && wanted.intersect(words(title)).size >= minOf(2, wanted.size))
}

private fun distance(a: String, b: String): Int {
    var previous = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val current = IntArray(b.length + 1)
        current[0] = i
        for (j in 1..b.length) {
            val change = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
            current[j] = minOf(change, previous[j] + 1, current[j - 1] + 1)
        }
        previous = current
    }
    return previous[b.length]
}

/** Accepts small reading mistakes and initials, but not unrelated text. */
fun looksLike(read: String, title: String): Boolean {
    val plain = title.substringBefore(" (")
    val a = squash(read)
    val b = squash(plain)
    val initials = plain.split(' ').mapNotNull { it.firstOrNull() }.joinToString("").lowercase()
    return titleMatches(read, plain) || distance(a, b) <= maxOf(1, b.length / 4) ||
        (a.length >= 2 && a == initials)
}
