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

/** Home screen is one flat ordered list; pages are cut from it to fit whichever screen is active. */
data class Layout(val home: List<Entry>, val dock: List<Entry>)

fun newFolderId(): String = UUID.randomUUID().toString().take(8)

object LayoutJson {
    private fun entryToJson(e: Entry): JSONObject = when (e) {
        is AppEntry -> JSONObject().put("t", "a").put("k", e.key)
        is FolderEntry -> JSONObject().put("t", "f").put("id", e.folderId).put("n", e.name)
            .put("k", JSONArray(e.keys))
    }

    private fun entryFromJson(o: JSONObject): Entry? = when (o.optString("t")) {
        "a" -> AppEntry(o.getString("k"))
        "f" -> {
            val arr = o.getJSONArray("k")
            FolderEntry(o.getString("id"), o.optString("n", "Folder"), List(arr.length()) { arr.getString(it) })
        }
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
