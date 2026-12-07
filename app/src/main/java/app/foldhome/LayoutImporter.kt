package app.foldhome

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri

/**
 * Reads the home screen layout of another launcher and converts it to our flat layout.
 *
 * Launcher3-family launchers (including Samsung One UI Home) keep their layout in a `favorites`
 * table exposed through a content provider guarded by a READ_SETTINGS permission. Whether the
 * provider is readable by a third-party app depends on the OEM, so there's a second path that
 * parses the output of `adb shell content query` instead.
 */
object LayoutImporter {

    class Report(
        val layout: Layout?,
        val source: String,
        val widgetsSkipped: Int,
        val shortcutsSkipped: Int,
        val notInstalled: Int,
        val notes: List<String>,
    )

    val PERMISSIONS = arrayOf(
        "com.android.launcher.permission.READ_SETTINGS",
        "com.android.launcher3.permission.READ_SETTINGS",
        "com.sec.android.app.launcher.permission.READ_SETTINGS",
    )

    private val KNOWN_AUTHORITIES = listOf(
        "com.sec.android.app.launcher.settings",
        "com.android.launcher3.settings",
        "com.android.launcher2.settings",
        "com.android.launcher.settings",
    )

    private val ADB_COLUMNS = listOf(
        "_id", "title", "intent", "container", "screen", "cellX", "cellY", "spanX", "spanY",
        "itemType", "appWidgetId", "appWidgetProvider", "rank", "profileId", "iconType",
        "iconPackage", "iconResource", "restored", "modified", "appWidgetSource", "options",
    )

    private const val CONTAINER_DESKTOP = "-100"
    private const val CONTAINER_HOTSEAT = "-101"

    // ---------------------------------------------------------------- provider path

    @Suppress("DEPRECATION")
    private fun discoverAuthorities(ctx: Context): List<String> {
        val found = LinkedHashSet<String>()
        val pm = ctx.packageManager
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        try {
            for (ri in pm.queryIntentActivities(homeIntent, 0)) {
                val pkg = ri.activityInfo.packageName
                if (pkg == ctx.packageName) continue
                try {
                    val pi = pm.getPackageInfo(pkg, PackageManager.GET_PROVIDERS)
                    pi.providers?.forEach { p ->
                        p.authority?.split(';')?.forEach { a ->
                            if (a.endsWith(".settings") || a.contains("launcher", ignoreCase = true)) found += a
                        }
                    }
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
        found.addAll(KNOWN_AUTHORITIES)
        return found.toList()
    }

    fun fromProviders(ctx: Context, apps: Map<String, AppInfo>): Report {
        val notes = ArrayList<String>()
        for (auth in discoverAuthorities(ctx)) {
            try {
                val rows = ctx.contentResolver
                    .query(Uri.parse("content://$auth/favorites"), null, null, null, null)
                    ?.use { readRows(it) }
                if (rows == null) {
                    notes += "$auth: no such provider"
                    continue
                }
                if (rows.isEmpty()) {
                    notes += "$auth: readable but empty"
                    continue
                }
                return buildReport(rows, apps, auth, notes)
            } catch (e: SecurityException) {
                notes += "$auth: permission denied"
            } catch (e: Exception) {
                notes += "$auth: ${e.javaClass.simpleName}"
            }
        }
        return Report(null, "", 0, 0, 0, notes)
    }

    private fun readRows(c: Cursor): List<Map<String, String?>> {
        val names = c.columnNames
        val out = ArrayList<Map<String, String?>>()
        while (c.moveToNext()) {
            val m = HashMap<String, String?>()
            for (i in names.indices) {
                m[names[i]] = when (c.getType(i)) {
                    Cursor.FIELD_TYPE_NULL, Cursor.FIELD_TYPE_BLOB -> null
                    else -> c.getString(i)
                }
            }
            out += m
        }
        return out
    }

    // ---------------------------------------------------------------- adb text path

    /** Parses output of: adb shell content query --uri content://<authority>/favorites */
    fun fromAdbText(text: String, apps: Map<String, AppInfo>): Report {
        val keyRx = Regex("(?:^|, )(" + ADB_COLUMNS.joinToString("|") + ")=")
        val rows = ArrayList<Map<String, String?>>()
        for (line in text.lineSequence()) {
            val t = line.trim()
            if (!t.startsWith("Row:")) continue
            val body = t.replace(Regex("^Row:\\s*\\d+\\s*"), "")
            val ms = keyRx.findAll(body).toList()
            val m = HashMap<String, String?>()
            for ((i, match) in ms.withIndex()) {
                val start = match.range.last + 1
                val end = if (i + 1 < ms.size) ms[i + 1].range.first else body.length
                val v = body.substring(start, end).trim()
                m[match.groupValues[1]] = if (v == "NULL") null else v
            }
            if (m.isNotEmpty()) rows += m
        }
        if (rows.isEmpty()) {
            return Report(null, "file", 0, 0, 0, listOf("No 'Row:' lines found in that file."))
        }
        return buildReport(rows, apps, "adb export", emptyList())
    }

    // ---------------------------------------------------------------- shared conversion

    private fun Map<String, String?>.int(k: String, d: Int = 0): Int = this[k]?.toIntOrNull() ?: d

    private val byPosition = Comparator<Map<String, String?>> { a, b ->
        val s = a.int("screen").compareTo(b.int("screen"))
        if (s != 0) s else {
            val y = a.int("cellY").compareTo(b.int("cellY"))
            if (y != 0) y else a.int("cellX").compareTo(b.int("cellX"))
        }
    }

    private val byHotseatSlot = Comparator<Map<String, String?>> { a, b ->
        val s = a.int("screen").compareTo(b.int("screen"))
        if (s != 0) s else a.int("cellX").compareTo(b.int("cellX"))
    }

    private fun buildReport(
        rows: List<Map<String, String?>>,
        apps: Map<String, AppInfo>,
        source: String,
        notes: List<String>,
    ): Report {
        var widgets = 0
        var shortcuts = 0
        var missing = 0

        fun resolve(row: Map<String, String?>): String? {
            val s = row["intent"] ?: return null
            val intent = try {
                Intent.parseUri(s, 0)
            } catch (_: Exception) {
                return null
            }
            val comp = intent.component
            if (comp != null) {
                val k = comp.flattenToString()
                if (k in apps) return k
                return apps.values.firstOrNull { it.component.packageName == comp.packageName }?.key
            }
            val pkg = intent.`package` ?: return null
            return apps.values.firstOrNull { it.component.packageName == pkg }?.key
        }

        fun folderOf(row: Map<String, String?>): Entry? {
            val id = row["_id"] ?: return null
            val kids = rows
                .filter { it["container"] == id && it.int("itemType", -1) == 0 }
                .sortedWith(byPosition)
                .mapNotNull { resolve(it) }
                .distinct()
            return when (kids.size) {
                0 -> null
                1 -> AppEntry(kids[0])
                else -> FolderEntry(newFolderId(), row["title"]?.takeIf { it.isNotBlank() } ?: "Folder", kids)
            }
        }

        fun convert(list: List<Map<String, String?>>): List<Entry> {
            val out = ArrayList<Entry>()
            for (row in list) {
                when (row.int("itemType", -1)) {
                    0 -> {
                        val k = resolve(row)
                        if (k != null) out += AppEntry(k) else missing++
                    }
                    2 -> folderOf(row)?.let { out += it }
                    4, 5 -> widgets++
                    else -> shortcuts++
                }
            }
            return out
        }

        val desktop = rows.filter { it["container"] == CONTAINER_DESKTOP }.sortedWith(byPosition)
        val hotseat = rows.filter { it["container"] == CONTAINER_HOTSEAT }.sortedWith(byHotseatSlot)
        val layout = Layout(convert(desktop), convert(hotseat))
        return Report(layout, source, widgets, shortcuts, missing, notes)
    }
}
