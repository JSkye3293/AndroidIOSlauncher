package app.foldhome

import android.app.Activity
import android.app.role.RoleManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Color
import android.os.Bundle
import android.os.UserHandle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker

class MainActivity : ComponentActivity() {
    private val vm: LauncherViewModel by viewModels()

    private val launcherCallback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) = vm.packageChanged(packageName)
        override fun onPackageAdded(packageName: String, user: UserHandle) = vm.packageChanged(packageName)
        override fun onPackageChanged(packageName: String, user: UserHandle) = vm.packageChanged(packageName)
        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) =
            vm.refresh()

        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) =
            vm.refresh()
    }

    // Ask for the old launcher's READ_SETTINGS permissions (a no-op if they don't exist), then scan.
    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.scanOldLauncher() }

    private val filePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) vm.importFromUri(uri)
        }

    private class PendingWidget(val id: Int, val info: AppWidgetProviderInfo, val w: Int, val h: Int)

    private var pendingWidget: PendingWidget? = null

    private val widgetBindLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val p = pendingWidget ?: return@registerForActivityResult
            if (r.resultCode == Activity.RESULT_OK) configureOrFinish(p) else dropPending(p)
        }

    private val roleLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        getSystemService(LauncherApps::class.java).registerCallback(launcherCallback)

        vm.setProfile(if (isCoverScreen(this)) "cover" else "main")

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val cfg = androidx.compose.ui.platform.LocalConfiguration.current
                val cover = androidx.compose.runtime.remember(cfg) { isCoverScreen(this@MainActivity) }
                LaunchedEffect(cover) { vm.setProfile(if (cover) "cover" else "main") }
                LaunchedEffect(vm.importWidgetSignal) { if (vm.importWidgetSignal > 0) drainImportWidgets() }
                val layoutInfo by WindowInfoTracker.getOrCreate(this@MainActivity)
                    .windowLayoutInfo(this@MainActivity)
                    .collectAsState(initial = null)
                val fold = layoutInfo?.displayFeatures?.filterIsInstance<FoldingFeature>()?.firstOrNull()
                // Half-open with a horizontal hinge ("tabletop"): keep everything on the lower half.
                val tabletopTop =
                    if (fold != null &&
                        fold.state == FoldingFeature.State.HALF_OPENED &&
                        fold.orientation == FoldingFeature.Orientation.HORIZONTAL
                    ) fold.bounds.bottom else 0

                // Blur the wallpaper behind folders / search / dialogs (Android 12+, if the device allows).
                val blur = vm.overlayActive
                LaunchedEffect(blur) {
                    try {
                        window.setBackgroundBlurRadius(if (blur) 80 else 0)
                    } catch (_: Throwable) {
                    }
                }

                HomeScreen(
                    vm = vm,
                    tabletopTopPx = tabletopTop,
                    onSetDefault = ::requestDefaultHome,
                    onScan = ::scan,
                    onPickFile = { filePicker.launch(arrayOf("*/*")) },
                    onAddAppWidget = ::addAppWidget,
                    onReadScreen = ::startReader,
                )
            }
        }
    }

    private fun addAppWidget(info: AppWidgetProviderInfo, w: Int, h: Int) {
        val id = vm.widgets.host.allocateAppWidgetId()
        val p = PendingWidget(id, info, w, h)
        pendingWidget = p
        val allowed = try {
            vm.widgets.awm.bindAppWidgetIdIfAllowed(id, info.provider)
        } catch (_: Exception) {
            false
        }
        if (allowed) {
            configureOrFinish(p)
        } else {
            // Android asks the user once for permission to bind this widget.
            widgetBindLauncher.launch(
                Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider),
            )
        }
    }

    private fun configureOrFinish(p: PendingWidget) {
        if (p.info.configure != null) {
            try {
                vm.widgets.host.startAppWidgetConfigureActivityForResult(this, p.id, 0, REQ_CONFIGURE, null)
            } catch (_: Exception) {
                finishWidget(p)
            }
        } else {
            finishWidget(p)
        }
    }

    private fun finishWidget(p: PendingWidget) {
        vm.addWidget(WidgetEntry(newFolderId(), p.info.provider.flattenToString(), p.id, p.w, p.h))
        pendingWidget = null
        drainImportWidgets()
    }

    private fun dropPending(p: PendingWidget) {
        vm.widgets.delete(p.id)
        pendingWidget = null
        drainImportWidgets()
    }

    /** Adds the widgets found by the reader one at a time (each may need a permission tap). */
    private fun drainImportWidgets() {
        while (pendingWidget == null) {
            val w = vm.importQueue.removeFirstOrNull() ?: return
            val b = w.builtin
            val pr = w.provider
            if (b != null) {
                vm.addBuiltinWidget(b, w.w, w.h)
            } else if (pr != null) {
                addAppWidget(pr, w.w, w.h)
                return
            }
        }
    }

    @Deprecated("Needed for the widget configure screen")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CONFIGURE) {
            val p = pendingWidget ?: return
            if (resultCode == Activity.RESULT_OK) finishWidget(p) else dropPending(p)
        }
    }

    override fun onStart() {
        super.onStart()
        vm.widgets.start()
    }

    override fun onStop() {
        vm.widgets.stop()
        super.onStop()
    }

    private fun homeActivities() = packageManager.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0,
    ).filter { it.activityInfo.packageName != packageName }

    private fun startReader() {
        val svc = ScreenReaderService.instance
        if (svc == null) {
            vm.readerHint = "First turn on “Fold Home layout reader” under Settings > Accessibility > Installed apps, " +
                "then come back and tap this again. If Android says the setting is restricted: " +
                "Settings > Apps > Fold Home > ⋮ menu > Allow restricted settings."
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val homes = homeActivities()
        if (homes.isEmpty()) {
            vm.readerHint = "Couldn't find your old launcher."
            return
        }
        vm.readerHint = null
        val map = LinkedHashMap<String, String>()
        vm.apps.values.forEach { map.putIfAbsent(it.label.lowercase(), it.key) }
        ImportBridge.labels = map
        svc.startCapture(homes.map { it.activityInfo.packageName }.toSet())
        val h = homes.first().activityInfo
        startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .setClassName(h.packageName, h.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    override fun onResume() {
        super.onResume()
        vm.consumeReaderResult()
    }

    private fun scan() {
        permissionLauncher.launch(LayoutImporter.PERMISSIONS)
    }

    private fun requestDefaultHome() {
        val rm = getSystemService(RoleManager::class.java)
        if (rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
            roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_HOME))
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_HOME)) {
            vm.onHomePressed()
        }
    }

    override fun onDestroy() {
        getSystemService(LauncherApps::class.java).unregisterCallback(launcherCallback)
        super.onDestroy()
    }

    companion object {
        private const val REQ_CONFIGURE = 7001
    }
}
