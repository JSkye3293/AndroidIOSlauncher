package app.foldhome

import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Color
import android.os.Bundle
import android.os.UserHandle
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

    private val roleLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        getSystemService(LauncherApps::class.java).registerCallback(launcherCallback)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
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
                )
            }
        }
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
}
