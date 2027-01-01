package app.mozaic.data

import android.util.Base64
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private fun call(url: String, token: String, body: String?): Pair<Int, String> {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = 10_000
    connection.readTimeout = 15_000
    connection.setRequestProperty("User-Agent", "Mozaic")
    connection.setRequestProperty("Accept", "application/vnd.github+json")
    connection.setRequestProperty("Authorization", "Bearer $token")
    try {
        if (body != null) {
            connection.requestMethod = "PUT"
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = connection.responseCode
        val stream = if (code < 400) connection.inputStream else connection.errorStream
        return code to (stream?.use { String(it.readBytes()) } ?: "")
    } finally {
        connection.disconnect()
    }
}

/** Writes the words to prediction.json in the site's repository, <name>/<name>.github.io. */
fun sendPrediction(siteName: String, token: String, text: String) {
    val url = "https://api.github.com/repos/$siteName/$siteName.github.io/contents/prediction.json"
    val (found, current) = call(url, token, null)
    if (found != 200 && found != 404) throw IOException("GitHub said $found. Check the token and site name.")
    // The last "in ..." is taken as the place, for the sign on the picture.
    val place = text.substringAfterLast(" in ", "").trim()
    val json = JSONObject().put("text", text).put("place", place).toString()
    val body = JSONObject()
        .put("message", "Update")
        .put("content", Base64.encodeToString(json.toByteArray(), Base64.NO_WRAP))
    if (found == 200) body.put("sha", JSONObject(current).getString("sha"))
    val (code, _) = call(url, token, body.toString())
    if (code !in 200..201) throw IOException("GitHub said $code. The token needs Contents: Read and write.")
}
