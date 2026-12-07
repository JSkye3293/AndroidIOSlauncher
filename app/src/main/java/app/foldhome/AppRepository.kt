package app.foldhome

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Process
import android.os.UserHandle
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

class AppInfo(
    val key: String,
    val label: String,
    val component: ComponentName,
    val category: Int,
    val installTime: Long = 0L,
)

class AppRepository(private val ctx: Context) {
    private val launcherApps = ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps
    private val user: UserHandle = Process.myUserHandle()
    private val iconCache = HashMap<String, ImageBitmap>()

    class Loaded(val apps: List<AppInfo>, val icons: Map<String, ImageBitmap>)

    @Synchronized
    fun load(): Loaded {
        val list = launcherApps.getActivityList(null, user)
            .filter { it.componentName.packageName != ctx.packageName }
        val out = ArrayList<AppInfo>(list.size)
        val liveKeys = HashSet<String>()
        for (info: LauncherActivityInfo in list) {
            val key = info.componentName.flattenToString()
            liveKeys += key
            out += AppInfo(key, info.label.toString(), info.componentName, info.applicationInfo.category, info.firstInstallTime)
            if (key !in iconCache) {
                iconCache[key] = renderIcon(info.getIcon(0)).asImageBitmap()
            }
        }
        iconCache.keys.retainAll(liveKeys)
        return Loaded(out.sortedBy { it.label.lowercase() }, HashMap(iconCache))
    }

    @Synchronized
    fun invalidate(pkg: String) {
        iconCache.keys.removeAll { it.startsWith("$pkg/") }
    }

    fun launch(key: String) {
        val c = ComponentName.unflattenFromString(key) ?: return
        try {
            launcherApps.startMainActivity(c, user, null, null)
        } catch (_: Exception) {
        }
    }

    /**
     * Draws the icon onto a square bitmap with no system mask so the UI can clip every icon
     * to one uniform rounded-square shape, like iOS does.
     */
    private fun renderIcon(d: Drawable): Bitmap {
        val size = ICON_PX
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        if (d is AdaptiveIconDrawable) {
            // Adaptive layers are 108dp with the visible area being the centre 72dp.
            val full = (size * 1.5f).toInt()
            val off = (size - full) / 2
            c.drawColor(0xFF2C2C2E.toInt())
            d.background?.let {
                it.setBounds(off, off, off + full, off + full)
                it.draw(c)
            }
            d.foreground?.let {
                it.setBounds(off, off, off + full, off + full)
                it.draw(c)
            }
        } else {
            c.drawColor(0xFFFFFFFF.toInt())
            val pad = (size * 0.12f).toInt()
            d.setBounds(pad, pad, size - pad, size - pad)
            d.draw(c)
        }
        return bmp
    }

    companion object {
        const val ICON_PX = 192
    }
}
