package app.foldhome

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** One thing on the home screen or dock: an app or a folder. */
sealed class Entry {
    abstract val id: String
}

data class AppEntry(val key: String) : Entry() {
    override val id: String get() = "a:$key"
}

data class FolderEntry(val folderId: String, val name: String, val keys: List<String>) : Entry() {
    override val id: String get() = "f:$folderId"
}

/** An invisible empty cell. It lets icons sit anywhere on the grid with gaps, like iOS. */
data class SpacerEntry(val uid: String) : Entry() {
    override val id: String get() = "s:$uid"
}

/** A widget. hostId < 0 means one of our built-in widgets; w/h are size in grid cells. */
data class WidgetEntry(
    val uid: String,
    val provider: String,
    val hostId: Int,
    val w: Int,
    val h: Int,
) : Entry() {
    override val id: String get() = "w:$uid"
    val isBuiltin: Boolean get() = hostId < 0
}

/** Home screen is one flat ordered list; pages are cut from it to fit whichever screen is active. */
data class Layout(val home: List<Entry>, val dock: List<Entry>)

/** Inserts [e] at [index]; the first blank cell after it is used up so only the icons in between shift. */
fun insertConsuming(list: List<Entry>, index: Int, e: Entry): List<Entry> {
    val m = list.toMutableList()
    val i = index.coerceIn(0, m.size)
    val j = (i until m.size).firstOrNull { m[it] is SpacerEntry }
    if (j != null) m.removeAt(j)
    m.add(i.coerceAtMost(m.size), e)
    return m
}

fun trimTrailing(list: List<Entry>): List<Entry> = list.dropLastWhile { it is SpacerEntry }

fun newFolderId(): String = UUID.randomUUID().toString().take(8)

object LayoutJson {
    private fun entryToJson(e: Entry): JSONObject = when (e) {
        is AppEntry -> JSONObject().put("t", "a").put("k", e.key)
        is FolderEntry -> JSONObject().put("t", "f").put("id", e.folderId).put("n", e.name)
            .put("k", JSONArray(e.keys))
        is SpacerEntry -> JSONObject().put("t", "s").put("u", e.uid)
        is WidgetEntry -> JSONObject().put("t", "w").put("u", e.uid).put("p", e.provider)
            .put("i", e.hostId).put("w", e.w).put("h", e.h)
    }

    private fun entryFromJson(o: JSONObject): Entry? = when (o.optString("t")) {
        "a" -> AppEntry(o.getString("k"))
        "f" -> {
            val arr = o.getJSONArray("k")
            FolderEntry(o.getString("id"), o.optString("n", "Folder"), List(arr.length()) { arr.getString(it) })
        }
        "s" -> SpacerEntry(o.optString("u", newFolderId()))
        "w" -> WidgetEntry(o.getString("u"), o.getString("p"), o.optInt("i", -1), o.optInt("w", 2), o.optInt("h", 2))
        else -> null
    }

    fun listToJson(list: List<Entry>): JSONArray {
        val a = JSONArray()
        list.forEach { a.put(entryToJson(it)) }
        return a
    }

    fun listFromJson(a: JSONArray?): List<Entry> {
        if (a == null) return emptyList()
        return (0 until a.length()).mapNotNull { entryFromJson(a.getJSONObject(it)) }
    }
}
