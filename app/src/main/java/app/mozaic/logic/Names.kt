package app.mozaic.logic

/** A recognised line of text and its height in pixels (bigger writing is more likely the name). */
data class OcrLine(val text: String, val height: Int)

private val noise = setOf(
    "search", "google", "images", "videos", "news", "all", "home", "wikipedia", "youtube",
    "instagram", "share", "follow", "following", "more", "settings", "cancel", "back",
    "overview", "shopping", "maps", "www", "com", "http", "https", "lte", "volte", "wifi"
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
    val joined = cleaned.joinToString(" ") { it.text }
    val stacked = cleaned.size in 2..3 && joined.split(' ').size <= 4
    return (if (stacked) listOf(joined) + ranked else ranked).distinct().take(4)
}
