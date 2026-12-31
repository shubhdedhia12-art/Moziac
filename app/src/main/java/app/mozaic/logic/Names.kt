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

// Words that surround a name in English, Hindi, Gujarati and Marathi speech.
private val filler = (
    "i you he she we the a an is are am was what who how why yes no ok okay and or my your his her this that " +
        "of to it its me can do so im it's i'm name named celebrity actor actress cricketer player singer " +
        "think thinking thought about choose chose chosen pick picked select selected say saying said tell " +
        "want wanted have has got one person someone doing hello hi hey sir please now like " +
        "mera meri mere naam nam hai hain ka ki ke ko se hu hoon main maine mai socha soch raha rahi liya " +
        "wala wali yeh ye woh wo aur toh to ek bhai ji aap apna " +
        "maru mari che chhe chu chhu ane mein hun majha majhe maza aahe ahe mi"
    ).split(' ').toSet()

/** Possible names in speech, most likely first: the words left once the surrounding talk is removed. */
fun spokenCandidates(phrases: List<String>): List<String> {
    val main = ArrayList<String>()
    val extra = ArrayList<String>()
    for (phrase in phrases) {
        val words = cleanName(phrase).split(' ').filter { it.isNotEmpty() }
        val runs = ArrayList<List<String>>()
        var run = ArrayList<String>()
        for (word in words + "the") {
            if (word.lowercase() in filler) {
                if (run.isNotEmpty()) runs.add(run)
                run = ArrayList()
            } else run.add(word)
        }
        for (r in runs.sortedByDescending { it.size }) {
            if (r.size in 2..4) main.add(r.joinToString(" "))
            else if (r.size > 4) main.addAll(r.windowed(2).map { it.joinToString(" ") }.takeLast(3))
            else if (runs.size == 1 && r[0].length >= 3) main.add(r[0])
        }
        // Stage names such as "The Rock" contain ordinary words, so also try a short phrase whole.
        if (words.size in 2..3 && words.any { it.lowercase() !in filler }) extra.add(words.joinToString(" "))
    }
    return (main + extra).distinct().take(8)
}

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
