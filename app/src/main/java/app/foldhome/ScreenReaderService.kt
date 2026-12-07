package app.foldhome

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.TreeMap
import kotlin.math.abs

/** Hands the result of a reading session from the service back to the app. */
object ImportBridge {
    @Volatile var labels: Map<String, String> = emptyMap() // lower-case app label -> app key
    @Volatile var result: Layout? = null

    fun take(): Layout? {
        val r = result
        result = null
        return r
    }
}

/**
 * Reads your old launcher off the screen: while it's running you swipe through the old home
 * screen's pages and it records which app icons it sees, in what order, plus the dock.
 */
class ScreenReaderService : AccessibilityService() {
    private class Item(val key: String, val rect: Rect)

    private val handler = Handler(Looper.getMainLooper())
    private val captureRunnable = Runnable { doCapture() }
    private var capturing = false
    private var homePkgs: Set<String> = emptySet()
    private var overlay: View? = null
    private var status: TextView? = null
    private val numbered = TreeMap<Int, List<Item>>()
    private val inferred = ArrayList<List<Item>>()
    private var bestDock: List<Item> = emptyList()
    private val folders = LinkedHashMap<String, List<String>>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        hideOverlay()
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!capturing || event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg !in homePkgs) return
        // wait until the screen has been quiet for a moment (a swipe has settled)
        handler.removeCallbacks(captureRunnable)
        handler.postDelayed(captureRunnable, 700)
    }

    fun startCapture(pkgs: Set<String>) {
        homePkgs = pkgs
        numbered.clear()
        inferred.clear()
        bestDock = emptyList()
        folders.clear()
        capturing = true
        showOverlay()
        handler.postDelayed(captureRunnable, 1500)
    }

    private fun match(text: String, labels: Map<String, String>): String? {
        val t = text.lowercase()
        labels[t]?.let { return it }
        val first = t.split(',', '\n').first().trim()
        labels[first]?.let { return it }
        // "Messages 2 notifications"
        return labels.entries
            .filter { t.startsWith(it.key + " ") && t.removePrefix(it.key).any { c -> c.isDigit() } }
            .maxByOrNull { it.key.length }?.value
    }

    private fun rowMajor(items: List<Item>): List<Item> {
        val rows = ArrayList<MutableList<Item>>()
        for (i in items.sortedBy { it.rect.centerY() }) {
            val last = rows.lastOrNull()
            if (last != null && abs(i.rect.centerY() - last[0].rect.centerY()) < i.rect.height() * 0.5f) {
                last += i
            } else {
                rows += mutableListOf(i)
            }
        }
        return rows.flatMap { r -> r.sortedBy { it.rect.centerX() } }
    }

    private fun doCapture() {
        if (!capturing) return
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString() ?: return
        if (pkg !in homePkgs) return
        val screen = Rect()
        root.getBoundsInScreen(screen)
        if (screen.height() <= 0) return
        val labels = ImportBridge.labels

        val found = LinkedHashMap<String, Item>()
        val inFolderApps = LinkedHashMap<String, Item>()
        val folderTexts = ArrayList<Triple<String, Rect, Boolean>>() // text, bounds, idLooksLikeName
        var pageNum: Int? = null
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Boolean>>()
        stack.add(root to false)
        while (stack.isNotEmpty()) {
            val (n, parentIn) = stack.removeLast()
            val id = n.viewIdResourceName?.lowercase() ?: ""
            val inFolder = parentIn || id.contains("folder")
            val txt = (n.text ?: n.contentDescription)?.toString()?.trim()
            if (!txt.isNullOrEmpty()) {
                if (pageNum == null && (txt.contains("page", true) || txt.contains("screen", true))) {
                    val m = PAGE_RX.find(txt)
                    if (m != null) {
                        val cur = m.groupValues[1].toIntOrNull()
                        val total = m.groupValues[2].toIntOrNull()
                        if (cur != null && total != null && cur in 1..total && total <= 30) pageNum = cur
                    }
                }
                val key = match(txt, labels)
                val r = Rect()
                n.getBoundsInScreen(r)
                if (n.isVisibleToUser && r.width() > 0 && r.height() > 0) {
                    if (key != null) {
                        if (inFolder) {
                            if (key !in inFolderApps) inFolderApps[key] = Item(key, r)
                        } else if (key !in found) {
                            found[key] = Item(key, r)
                        }
                    } else if (inFolder && txt.length < 40) {
                        folderTexts += Triple(txt, r, id.contains("name") || id.contains("title"))
                    }
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it to inFolder) }
        }

        if (inFolderApps.isNotEmpty()) {
            // a folder is open: its apps are in the tree, plus its name
            val name = (folderTexts.firstOrNull { it.third } ?: folderTexts.firstOrNull())?.first
            if (name != null) {
                val list = rowMajor(inFolderApps.values.toList()).map { it.key }
                val old = folders[name]
                if (old == null || list.size >= old.size) folders[name] = list
            }
        } else {
            // folder icons on the home page: unmatched labels inside folder-ish nodes
            for ((t, r, _) in folderTexts) {
                val k = "folder:" + t
                if (k !in found) found[k] = Item(k, r)
            }
        }

        val dockLine = screen.top + screen.height() * 0.86f
        val dockItems = found.values.filter { it.rect.centerY() > dockLine }.sortedBy { it.rect.centerX() }
        val pageItems = rowMajor(found.values.filter { it.rect.centerY() <= dockLine })
        if (dockItems.size > bestDock.size) bestDock = dockItems

        if (pageItems.isNotEmpty()) {
            val num = pageNum
            if (num != null) {
                val old = numbered[num]
                if (old == null || pageItems.size >= old.size) numbered[num] = pageItems
            } else {
                val keys = pageItems.map { it.key }.toSet()
                val idx = inferred.indexOfFirst { p ->
                    val k = p.map { it.key }.toSet()
                    k.intersect(keys).size.toFloat() / k.union(keys).size >= 0.6f
                }
                if (idx >= 0) {
                    if (pageItems.size >= inferred[idx].size) inferred[idx] = pageItems
                } else {
                    inferred += pageItems
                }
            }
        }
        val pages = if (numbered.isNotEmpty()) numbered.size else inferred.size
        val apps = (if (numbered.isNotEmpty()) numbered.values else inferred).sumOf { it.size }
        status?.text = "Pages: $pages · Apps: $apps\nSwipe through every page and open each folder, then tap Done"
    }

    fun finishCapture() {
        handler.removeCallbacks(captureRunnable)
        capturing = false
        hideOverlay()
        val pages = if (numbered.isNotEmpty()) numbered.values.toList() else inferred.toList()
        val dockKeys = bestDock.map { it.key }
        val seen = HashSet<String>(dockKeys)
        folders.values.forEach { seen += it }
        val home = ArrayList<Entry>()
        val used = HashSet<String>()
        for (p in pages) for (i in p) {
            if (i.key.startsWith("folder:")) {
                val name = i.key.removePrefix("folder:")
                val ks = folders[name]
                if (ks != null && ks.isNotEmpty() && used.add(name)) home += FolderEntry(newFolderId(), name, ks)
            } else if (i.key !in dockKeys && home.none { it is AppEntry && it.key == i.key }) {
                home += AppEntry(i.key)
            }
        }
        // folders opened but whose icon was never seen on a page still get kept
        for ((name, ks) in folders) if (used.add(name) && ks.isNotEmpty()) home += FolderEntry(newFolderId(), name, ks)
        ImportBridge.result = Layout(home, dockKeys.map { AppEntry(it) })
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
    }

    private fun showOverlay() {
        if (overlay != null) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val d = resources.displayMetrics.density
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((16 * d).toInt(), (8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt())
            background = GradientDrawable().apply {
                setColor(0xEE1C1C1E.toInt())
                cornerRadius = 28 * d
            }
        }
        val tv = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            text = "Swipe every page and open each folder, then tap Done"
        }
        val btn = Button(this).apply {
            text = "Done"
            setOnClickListener { finishCapture() }
        }
        row.addView(tv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        row.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (8 * d).toInt()
        }
        wm.addView(row, lp)
        overlay = row
        status = tv
    }

    private fun hideOverlay() {
        val o = overlay ?: return
        try {
            (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(o)
        } catch (_: Exception) {
        }
        overlay = null
        status = null
    }

    companion object {
        @Volatile var instance: ScreenReaderService? = null
        private val PAGE_RX = Regex("(\\d+)\\s*(?:of|/|out of)\\s*(\\d+)", RegexOption.IGNORE_CASE)
    }
}
