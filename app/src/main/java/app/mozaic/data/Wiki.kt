package app.mozaic.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Person(val title: String, val description: String, val imageUrl: String)

private const val AGENT = "Mozaic/1.0 (personal Android app)"

private val personWords = Regex(
    "born|\\(\\d{4}|\\b(actor|actress|singer|rapper|musician|composer|cricketer|footballer|" +
        "player|athlete|boxer|wrestler|driver|politician|president|minister|monarch|king|queen|" +
        "director|producer|author|writer|poet|painter|artist|scientist|physicist|entrepreneur|" +
        "businessman|businesswoman|comedian|model|host|presenter|dancer|youtuber|magician|activist)\\b",
    RegexOption.IGNORE_CASE
)

fun download(url: String): ByteArray {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = 10_000
    connection.readTimeout = 20_000
    connection.setRequestProperty("User-Agent", AGENT)
    try {
        if (connection.responseCode != 200) throw IOException("Server error ${connection.responseCode}")
        return connection.inputStream.use { it.readBytes() }
    } finally {
        connection.disconnect()
    }
}

/** People matching [name] that have a free portrait on Wikipedia, best match first. */
suspend fun findPeople(name: String): List<Person> = withContext(Dispatchers.IO) {
    val url = "https://en.wikipedia.org/w/api.php?action=query&format=json&formatversion=2" +
        "&generator=search&gsrlimit=8&gsrenablerewrites=1&redirects=1" +
        "&prop=pageimages%7Cdescription&piprop=thumbnail&pithumbsize=960" +
        "&gsrsearch=" + URLEncoder.encode(name, "UTF-8")
    val pages = JSONObject(String(download(url), Charsets.UTF_8))
        .optJSONObject("query")?.optJSONArray("pages") ?: return@withContext emptyList()
    val found = (0 until pages.length()).map { pages.getJSONObject(it) }
        .sortedBy { it.optInt("index", 99) }
        .mapNotNull { page ->
            val image = page.optJSONObject("thumbnail")?.optString("source").orEmpty()
            val description = page.optString("description")
            if (image.isEmpty() || !personWords.containsMatchIn(description)) null
            else Person(page.getString("title"), description, image)
        }
    // An exact title beats search order.
    found.sortedByDescending { it.title.equals(name, ignoreCase = true) }
}
