package app.mozaic.logic

data class Place(val words: String, val label: String, val region: String, val flag: String, val sketch: String)

private val places = listOf(
    Place("bombay stock exchange|bombay|mumbai", "Bombay Stock Exchange", "Mumbai, Maharashtra", "in", "tower"),
    Place("india gate|delhi", "India Gate", "Delhi", "in", "arch"),
    Place("kashmir", "Dal Lake", "Kashmir", "in", "hills"),
    Place("jammu", "Jammu hills", "Jammu", "in", "hills"),
    Place("ladakh", "Ladakh", "Ladakh", "in", "hills"),
    Place("goa", "Goa beach", "Goa", "in", "palm"),
    Place("jaipur|rajasthan", "Hawa Mahal", "Rajasthan", "in", "arch"),
    Place("kerala", "Backwaters", "Kerala", "in", "palm"),
    Place("gujarat", "Gujarat", "Gujarat", "in", "arch"),
    Place("pakistan", "Minar-e-Pakistan", "Pakistan", "pk", "tower"),
    Place("china", "Pagoda", "China", "cn", "pagoda"),
    Place("japan", "Mount Fuji", "Japan", "jp", "hills"),
    Place("dubai", "Burj Khalifa", "Dubai, UAE", "ae", "spire"),
    Place("paris|france", "Eiffel Tower", "France", "fr", "spire"),
    Place("india", "India", "India", "in", "arch")
)

private val things = listOf(
    "starbucks|coffee|chai|tea" to "cup",
    "mercedes|benz|bmw|audi|ferrari|lamborghini|porsche|tesla|jaguar|thar|car" to "car",
    "rolex|omega|titan|watch" to "watch",
    "iphone|phone" to "phone",
    "pizza|burger" to "food"
)

private fun found(words: String, keys: String): String? {
    val text = " " + words.lowercase().replace(Regex("[^a-z]+"), " ") + " "
    return keys.split('|').firstOrNull { text.contains(" $it ") }
}

fun placeIn(words: String): Place? = places.firstOrNull { found(words, it.words) != null }

/** The item's drawing and the word to label it with. */
fun thingIn(words: String): Pair<String, String>? = things.firstNotNullOfOrNull { (keys, sketch) ->
    found(words, keys)?.let { sketch to it.replaceFirstChar(Char::uppercase) }
}
