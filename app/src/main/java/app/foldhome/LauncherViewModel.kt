package app.foldhome

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class ImportWidget(
    val label: String,
    val w: Int,
    val h: Int,
    val provider: android.appwidget.AppWidgetProviderInfo?,
    val builtin: String?,
)

class LauncherViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context = app.applicationContext
    private val repo = AppRepository(ctx)
    val widgets = WidgetManager(ctx)
    var profile = "main"
        private set
    private fun fileFor(p: String) = File(ctx.filesDir, if (p == "cover") "layout_cover.json" else "layout.json")
    private val file get() = fileFor(profile)

    var apps by mutableStateOf<Map<String, AppInfo>>(emptyMap())
        private set
    val icons = mutableStateMapOf<String, ImageBitmap>()
    var home by mutableStateOf<List<Entry>>(emptyList())
        private set
    var dock by mutableStateOf<List<Entry>>(emptyList())
        private set

    private var known: Set<String> = emptySet()
    private var fresh = true

    var ready by mutableStateOf(false)
        private set
    var needsOnboarding by mutableStateOf(false)
    var editing by mutableStateOf(false)
    var openFolderId by mutableStateOf<String?>(null)
    var openCategory by mutableStateOf<String?>(null)
    var searchOpen by mutableStateOf(false)
    var showImport by mutableStateOf(false)
    var showWidgetPicker by mutableStateOf(false)
    var scrollToLastSignal by mutableIntStateOf(0)
    var pendingRemove by mutableStateOf<Entry?>(null)
    var homeSignal by mutableIntStateOf(0)

    var importReport by mutableStateOf<LayoutImporter.Report?>(null)
    var importBusy by mutableStateOf(false)
    var readerHint by mutableStateOf<String?>(null)
    var allAppsOpen by mutableStateOf(false)
    var allSort by mutableIntStateOf(0)
    var importProfile by mutableStateOf("main")
    private var importWidgets: List<ImportWidget> = emptyList()
    val importQueue = ArrayDeque<ImportWidget>()
    var importWidgetSignal by mutableIntStateOf(0)

    val overlayActive: Boolean
        get() = openFolderId != null || openCategory != null || searchOpen || showImport ||
            showWidgetPicker || needsOnboarding || pendingRemove != null || allAppsOpen

    init {
        loadSaved()
        refresh()
    }

    // ------------------------------------------------------------ persistence

    private fun loadSaved() {
        try {
            if (!file.exists()) return
            val o = JSONObject(file.readText())
            home = LayoutJson.listFromJson(o.optJSONArray("home"))
            dock = LayoutJson.listFromJson(o.optJSONArray("dock"))
            val k = o.optJSONArray("known")
            known = if (k == null) emptySet() else (0 until k.length()).map { k.getString(it) }.toSet()
            fresh = false
        } catch (_: Exception) {
            fresh = true
        }
    }

    private fun snapshotJson() = JSONObject()
        .put("home", LayoutJson.listToJson(home))
        .put("dock", LayoutJson.listToJson(dock))
        .put("known", JSONArray(known.toList()))
        .toString()

    /** Each Fold screen (cover / main) keeps its own layout. */
    fun setProfile(p: String) {
        if (p == profile) return
        if (!fresh) try { file.writeText(snapshotJson()) } catch (_: Exception) { }
        profile = p
        home = emptyList()
        dock = emptyList()
        known = emptySet()
        fresh = true
        loadSaved()
        openFolderId = null
        openCategory = null
        editing = false
        reconcile()
        needsOnboarding = false
        homeSignal++
    }

    private fun save() {
        val snapshot = snapshotJson()
        val f = file
        viewModelScope.launch(Dispatchers.IO) {
            try {
                f.writeText(snapshot)
            } catch (_: Exception) {
            }
        }
    }

    // ------------------------------------------------------------ app list

    fun refresh() {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.Default) { repo.load() }
            apps = loaded.apps.associateBy { it.key }
            (icons.keys.toList() - loaded.icons.keys).forEach { icons.remove(it) }
            icons.putAll(loaded.icons)
            reconcile()
            ready = true
        }
    }

    fun packageChanged(pkg: String) {
        repo.invalidate(pkg)
        refresh()
    }

    private fun pickDock(list: List<AppInfo>): List<String> {
        val groups = listOf(
            listOf("com.samsung.android.dialer", "com.google.android.dialer", "com.android.dialer"),
            listOf("com.samsung.android.messaging", "com.google.android.apps.messaging"),
            listOf("com.sec.android.app.sbrowser", "com.android.chrome"),
            listOf("com.sec.android.app.camera", "com.google.android.GoogleCamera"),
        )
        return groups.mapNotNull { g -> list.firstOrNull { it.component.packageName in g }?.key }
    }

    /** Drops entries for uninstalled apps, de-duplicates, and appends brand-new apps. */
    private fun reconcile() {
        val valid = apps.keys
        if (fresh) {
            if (valid.isEmpty()) return
            val sorted = apps.values.toList()
            val dockKeys = pickDock(sorted)
            dock = dockKeys.map { AppEntry(it) }
            home = sorted.map { it.key }.filter { it !in dockKeys }.map { AppEntry(it) }
            known = valid.toSet()
            fresh = false
            needsOnboarding = true
            save()
            return
        }
        val seen = HashSet<String>()
        fun clean(list: List<Entry>): List<Entry> = list.mapNotNull { e ->
            when (e) {
                is AppEntry -> if (e.key in valid && seen.add(e.key)) e else null
                is SpacerEntry -> e
                is WidgetEntry -> if (e.isBuiltin || widgets.isValid(e.hostId)) e else null
                is FolderEntry -> {
                    val ks = e.keys.filter { it in valid && seen.add(it) }
                    when {
                        ks.isEmpty() -> null
                        ks.size == 1 -> AppEntry(ks[0])
                        ks.size == e.keys.size -> e
                        else -> e.copy(keys = ks)
                    }
                }
            }
        }
        val h = clean(home)
        val d = clean(dock)
        val added = valid.filter { it !in known && it !in seen }
        val newHome = h + added.map { AppEntry(it) }
        val newKnown = known + valid
        if (newHome != home || d != dock || newKnown != known) {
            home = newHome
            dock = d
            known = newKnown
            save()
        }
    }

    fun launch(key: String) = repo.launch(key)

    fun uninstall(key: String) {
        val pkg = ComponentName.unflattenFromString(key)?.packageName ?: return
        ctx.startActivity(
            Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    fun labelOf(e: Entry): String = when (e) {
        is AppEntry -> apps[e.key]?.label ?: ""
        is FolderEntry -> e.name
        is WidgetEntry -> widgets.labelFor(e)
        is SpacerEntry -> ""
    }

    // ------------------------------------------------------------ library / search

    fun categoryOf(a: AppInfo): String = when (a.category) {
        ApplicationInfo.CATEGORY_SOCIAL -> "Social"
        ApplicationInfo.CATEGORY_GAME -> "Games"
        ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_NEWS -> "Entertainment"
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> "Productivity"
        ApplicationInfo.CATEGORY_IMAGE -> "Creativity"
        ApplicationInfo.CATEGORY_MAPS -> "Travel"
        else -> "Utilities"
    }

    fun categories(): List<Pair<String, List<AppInfo>>> {
        val order = listOf("Social", "Productivity", "Entertainment", "Creativity", "Travel", "Games", "Utilities")
        val g = apps.values.groupBy { categoryOf(it) }
        return order.mapNotNull { n -> g[n]?.takeIf { it.isNotEmpty() }?.let { n to it } }
    }

    /** Sections for the All Apps list: 0 = A-Z, 1 = by type, 2 = newest first. */
    fun allAppsSections(): List<Pair<String, List<AppInfo>>> = when (allSort) {
        1 -> categories().map { (n, l) -> n to l.sortedBy { it.label.lowercase() } }
        2 -> listOf("Recently installed" to apps.values.sortedByDescending { it.installTime })
        else -> apps.values.sortedBy { it.label.lowercase() }
            .groupBy { a -> a.label.trim().firstOrNull()?.takeIf { it.isLetter() }?.uppercase() ?: "#" }
            .toList()
            .sortedWith(compareBy({ it.first == "#" }, { it.first }))
    }

    fun search(q: String): List<AppInfo> {
        val s = q.trim()
        if (s.isEmpty()) return apps.values.toList()
        return apps.values
            .filter { it.label.contains(s, ignoreCase = true) }
            .sortedWith(compareBy({ !it.label.startsWith(s, ignoreCase = true) }, { it.label.lowercase() }))
    }

    // ------------------------------------------------------------ layout edits

    private fun find(id: String): Entry? = (home + dock).firstOrNull { it.id == id }

    /** [index] is a position in the target list (dragged item lifted out, [pad] blank cells appended). */
    fun commitDrop(entryId: String, toDock: Boolean, index: Int, dockMax: Int, replace: Boolean = false, pad: Int = 0) {
        val entry = find(entryId) ?: return
        if (toDock && entry is WidgetEntry) return
        val d = dock.filter { it.id != entryId }.toMutableList()
        var h: List<Entry> =
            if (entry is WidgetEntry) home.filter { it.id != entryId }
            else home.map { if (it.id == entryId) SpacerEntry(newFolderId()) else it }
        if (toDock) {
            if (d.size >= dockMax) return
            d.add(index.coerceIn(0, d.size), entry)
        } else {
            h = h + List(pad) { SpacerEntry(newFolderId()) }
            val i = index.coerceIn(0, h.size)
            h = if (replace && h.getOrNull(i) is SpacerEntry) h.toMutableList().also { it[i] = entry }
            else insertConsuming(h, i, entry)
        }
        home = trimTrailing(h)
        dock = d
        save()
    }

    fun mergeInto(draggedId: String, targetId: String) {
        if (draggedId == targetId) return
        val dragged = find(draggedId) as? AppEntry ?: return
        val target = find(targetId) ?: return
        val merged: FolderEntry = when (target) {
            is FolderEntry -> target.copy(keys = target.keys + dragged.key)
            is AppEntry -> {
                val a = apps[target.key]
                val b = apps[dragged.key]
                val name = if (a != null && b != null && categoryOf(a) == categoryOf(b)) categoryOf(a) else "Folder"
                FolderEntry(newFolderId(), name, listOf(target.key, dragged.key))
            }
            is WidgetEntry -> return
            is SpacerEntry -> return
        }
        home = trimTrailing(
            home.map {
                when (it.id) {
                    draggedId -> SpacerEntry(newFolderId())
                    targetId -> merged
                    else -> it
                }
            },
        )
        dock = dock.filter { it.id != draggedId }.map { if (it.id == targetId) merged else it }
        save()
    }

    fun renameFolder(folderId: String, name: String) {
        fun r(list: List<Entry>) = list.map { if (it is FolderEntry && it.folderId == folderId) it.copy(name = name) else it }
        home = r(home)
        dock = r(dock)
        save()
    }

    fun removeFromFolder(folderId: String, key: String) {
        fun r(list: List<Entry>, extra: MutableList<Entry>): List<Entry> {
            val out = ArrayList<Entry>()
            for (e in list) {
                if (e is FolderEntry && e.folderId == folderId) {
                    val ks = e.keys - key
                    when {
                        ks.size >= 2 -> out += e.copy(keys = ks)
                        ks.size == 1 -> out += AppEntry(ks[0])
                    }
                    extra += AppEntry(key)
                } else out += e
            }
            return out
        }
        val moved = ArrayList<Entry>()
        val h = r(home, moved)
        val d = r(dock, moved)
        home = h + moved
        dock = d
        openFolderId = null
        save()
    }

    /** Takes it off the home screen; the app stays reachable in the App Library. */
    fun removeFromHome(entry: Entry) {
        if (entry is WidgetEntry && !entry.isBuiltin) widgets.delete(entry.hostId)
        home = trimTrailing(home.map { if (it.id == entry.id) SpacerEntry(newFolderId()) else it })
        dock = dock.filter { it.id != entry.id }
        save()
    }

    /** Drops pages that contain nothing but blank cells. */
    fun compactPages(spec: GridSpec) {
        var cur = home
        var changed = false
        while (true) {
            val placed = pack(cur, spec)
            val last = placed.maxOfOrNull { it.page } ?: break
            val empty = (0 until last).firstOrNull { p ->
                val l = placed.filter { it.page == p }
                l.isNotEmpty() && l.all { it.entry is SpacerEntry }
            } ?: break
            val ids = placed.filter { it.page == empty }.mapNotNull { it.entry?.id }.toSet()
            cur = cur.filter { it.id !in ids }
            changed = true
        }
        if (changed) {
            home = trimTrailing(cur)
            save()
        }
    }

    // ------------------------------------------------------------ widgets

    fun addWidget(e: WidgetEntry) {
        home = home + e
        showWidgetPicker = false
        editing = true
        save()
        scrollToLastSignal++
    }

    fun addBuiltinWidget(provider: String, w: Int, h: Int) =
        addWidget(WidgetEntry(newFolderId(), provider, -1, w, h))

    // ------------------------------------------------------------ import

    fun scanOldLauncher() {
        importBusy = true
        importReport = null
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { LayoutImporter.fromProviders(ctx, apps) }
            importReport = r
            importBusy = false
        }
    }

    fun importFromUri(uri: Uri) {
        importBusy = true
        importReport = null
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) {
                val text = try {
                    ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                } catch (_: Exception) {
                    ""
                }
                LayoutImporter.fromAdbText(text, apps)
            }
            importReport = r
            importBusy = false
        }
    }

    /** Called when the app comes back to the front after an on-screen reading session. */
    fun consumeReaderResult() {
        val l = ImportBridge.take() ?: return
        val prof = ImportBridge.profile
        val pm = ctx.packageManager
        val provs = widgets.providers()
        val resolved = ImportBridge.widgets.map { r ->
            val t = r.label.lowercase()
            val p = provs.firstOrNull { pr ->
                val pl = try { pr.loadLabel(pm).lowercase() } catch (_: Exception) { "" }
                pl.isNotEmpty() && (pl == t || t.contains(pl) || pl.contains(t))
            }
            val b = when {
                p != null -> null
                t.contains("clock") -> BUILTIN_CLOCK
                t.contains("calendar") -> BUILTIN_CALENDAR
                t.contains("battery") -> BUILTIN_BATTERY
                else -> null
            }
            ImportWidget(r.label, r.w, r.h, p, b)
        }
        importWidgets = resolved.filter { it.provider != null || it.builtin != null }
        val screen = if (prof == "cover") "cover screen" else "main screen"
        val notes = ArrayList<String>()
        notes += "Read the $screen. Each screen keeps its own layout. To capture the other one, switch to it and run the reader again."
        if (resolved.isNotEmpty()) {
            notes += "Widgets seen: ${resolved.size}. " + (
                if (prof != profile) "They can only be added on that screen, so re-run the reader there."
                else "${importWidgets.size} will be added after Apply (Android may ask permission for each); resize or move them afterwards."
                )
            resolved.filter { it.provider == null && it.builtin == null }.forEach { notes += "Couldn't match widget: ${it.label}" }
        }
        importProfile = prof
        importReport = LayoutImporter.Report(
            l, "on-screen reader ($screen)", resolved.size - importWidgets.size, 0, 0, notes,
        )
        readerHint = null
        needsOnboarding = false
        showImport = true
    }

    fun applyImport() {
        val l = importReport?.layout ?: return
        if (importProfile != profile) {
            try {
                fileFor(importProfile).writeText(
                    JSONObject()
                        .put("home", LayoutJson.listToJson(l.home))
                        .put("dock", LayoutJson.listToJson(l.dock))
                        .put("known", JSONArray(apps.keys.toList()))
                        .toString(),
                )
            } catch (_: Exception) {
            }
            importReport = null
            showImport = false
            return
        }
        val keepWidgets = home.filterIsInstance<WidgetEntry>()
        home = l.home + keepWidgets
        dock = l.dock
        known = known + apps.keys // apps not in the old layout stay in the App Library only
        fresh = false
        reconcile()
        save()
        importReport = null
        showImport = false
        needsOnboarding = false
        editing = false
        homeSignal++
        if (importWidgets.isNotEmpty()) {
            importQueue.addAll(importWidgets)
            importWidgets = emptyList()
            importWidgetSignal++
        }
    }

    // ------------------------------------------------------------ navigation

    fun onBack() {
        when {
            pendingRemove != null -> pendingRemove = null
            showImport -> showImport = false
            showWidgetPicker -> showWidgetPicker = false
            allAppsOpen -> allAppsOpen = false
            searchOpen -> searchOpen = false
            openFolderId != null -> openFolderId = null
            openCategory != null -> openCategory = null
            editing -> editing = false
            else -> homeSignal++
        }
    }

    fun onHomePressed() {
        pendingRemove = null
        showImport = false
        showWidgetPicker = false
        searchOpen = false
        openFolderId = null
        openCategory = null
        editing = false
        homeSignal++
    }
}
