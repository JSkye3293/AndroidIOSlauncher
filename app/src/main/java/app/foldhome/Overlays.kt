package app.foldhome

import androidx.compose.foundation.layout.navigationBarsPadding
import android.appwidget.AppWidgetProviderInfo
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun Overlays(
    vm: LauncherViewModel,
    onSetDefault: () -> Unit,
    onScan: () -> Unit,
    onPickFile: () -> Unit,
    onAddAppWidget: (AppWidgetProviderInfo, Int, Int) -> Unit,
    onReadScreen: () -> Unit,
) {
    // Folder
    val fid = vm.openFolderId
    if (fid != null) {
        val folder = (vm.home + vm.dock).filterIsInstance<FolderEntry>().firstOrNull { it.folderId == fid }
        if (folder != null) {
            KeysOverlay(
                title = folder.name,
                keys = folder.keys,
                vm = vm,
                editableTitle = true,
                onRename = { vm.renameFolder(folder.folderId, it) },
                onLongPressApp = { vm.removeFromFolder(folder.folderId, it) },
                hint = "Long-press an app to move it out of the folder",
            )
        }
    }

    // App Library category
    val cat = vm.openCategory
    if (cat != null) {
        val list = vm.categories().firstOrNull { it.first == cat }?.second.orEmpty()
        KeysOverlay(
            title = cat, keys = list.map { it.key }, vm = vm,
            editableTitle = false, onRename = {}, onLongPressApp = null, hint = null,
        )
    }

    if (vm.searchOpen) SearchOverlay(vm)
    if (vm.allAppsOpen) AllAppsOverlay(vm)
    if (vm.showWidgetPicker) WidgetPicker(vm, onAddAppWidget)
    if (vm.showImport) ImportDialog(vm, onScan, onPickFile, onReadScreen)
    if (vm.needsOnboarding) OnboardingDialog(vm, onSetDefault)
    vm.pendingRemove?.let { RemoveDialog(vm, it) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun KeysOverlay(
    title: String,
    keys: List<String>,
    vm: LauncherViewModel,
    editableTitle: Boolean,
    onRename: (String) -> Unit,
    onLongPressApp: ((String) -> Unit)?,
    hint: String?,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x66000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                vm.openFolderId = null
                vm.openCategory = null
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(0.88f)
                .clip(RoundedCornerShape(32.dp))
                .background(Color(0x8C2A2A2E))
                .blockTouches()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (editableTitle) {
                var text by remember(title) { mutableStateOf(title) }
                BasicTextField(
                    value = text,
                    onValueChange = { text = it; onRename(it) },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                    cursorBrush = SolidColor(Color.White),
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Text(title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(14.dp))
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                modifier = Modifier.heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                gridItems(keys, key = { it }) { k ->
                    Column(
                        Modifier.combinedClickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                vm.launch(k)
                                vm.openFolderId = null
                                vm.openCategory = null
                            },
                            onLongClick = { onLongPressApp?.invoke(k) },
                        ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        AppIconImage(vm.icons[k], 56.dp)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            vm.apps[k]?.label ?: "", color = Color.White, fontSize = 11.sp,
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (hint != null) {
                Spacer(Modifier.height(10.dp))
                Text(hint, color = Color(0x99FFFFFF), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun SearchOverlay(vm: LauncherViewModel) {
    var q by remember { mutableStateOf("") }
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { fr.requestFocus() }
    val results = remember(q, vm.apps) { vm.search(q) }
    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xB3000000))
            .blockTouches()
            .statusBarsPadding()
            .imePadding()
            .padding(16.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(RoundedCornerShape(23.dp))
                .background(Color(0x33FFFFFF))
                .padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = q,
                onValueChange = { q = it },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 17.sp),
                cursorBrush = SolidColor(Color.White),
                modifier = Modifier.weight(1f).focusRequester(fr),
                decorationBox = { inner ->
                    if (q.isEmpty()) Text("Search", color = Color(0x99FFFFFF), fontSize = 17.sp)
                    inner()
                },
            )
            TextButton(onClick = { vm.searchOpen = false }) { Text("Cancel", color = Color.White) }
        }
        Spacer(Modifier.height(10.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(results, key = { it.key }) { a ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            vm.launch(a.key)
                            vm.searchOpen = false
                        }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIconImage(vm.icons[a.key], 44.dp)
                    Spacer(Modifier.padding(start = 14.dp))
                    Text(a.label, color = Color.White, fontSize = 17.sp)
                }
            }
        }
    }
}

@Composable
private fun ImportDialog(vm: LauncherViewModel, onScan: () -> Unit, onPickFile: () -> Unit, onReadScreen: () -> Unit) {
    val report = vm.importReport
    AlertDialog(
        onDismissRequest = { vm.showImport = false },
        title = { Text("Import home screen layout") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Reads the home screen and dock arrangement of your current launcher " +
                        "(e.g. One UI Home) and rebuilds it here. Widgets aren't imported.",
                    fontSize = 14.sp,
                )
                Spacer(Modifier.height(12.dp))
                Button(onClick = onScan, enabled = !vm.importBusy, modifier = Modifier.fillMaxWidth()) {
                    Text("Scan my current launcher")
                }
                Spacer(Modifier.height(8.dp))
                Button(onClick = onReadScreen, enabled = !vm.importBusy, modifier = Modifier.fillMaxWidth()) {
                    Text("Read my old home screen (Samsung)")
                }
                vm.readerHint?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, fontSize = 12.sp)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onPickFile, enabled = !vm.importBusy, modifier = Modifier.fillMaxWidth()) {
                    Text("Open adb export file…")
                }
                if (vm.importBusy) {
                    Spacer(Modifier.height(12.dp))
                    CircularProgressIndicator()
                }
                if (report != null) {
                    Spacer(Modifier.height(14.dp))
                    val l = report.layout
                    if (l != null) {
                        val folders = l.home.count { it is FolderEntry } + l.dock.count { it is FolderEntry }
                        Text(
                            "Found ${l.home.size} home items (${folders} folders) and ${l.dock.size} dock items " +
                                "via ${report.source}.",
                            fontSize = 14.sp, fontWeight = FontWeight.Medium,
                        )
                        val skipped = buildList {
                            if (report.widgetsSkipped > 0) add("${report.widgetsSkipped} widgets")
                            if (report.shortcutsSkipped > 0) add("${report.shortcutsSkipped} shortcuts")
                            if (report.notInstalled > 0) add("${report.notInstalled} apps not installed on this phone")
                        }
                        if (skipped.isNotEmpty()) {
                            Text("Skipped: ${skipped.joinToString(", ")}.", fontSize = 13.sp)
                        }
                        Text(
                            "Apps that weren't on your old home screen go to the App Library.",
                            fontSize = 13.sp,
                        )
                    } else {
                        Text("Couldn't read the old layout directly.", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        report.notes.forEach { Text("• $it", fontSize = 12.sp, fontFamily = FontFamily.Monospace) }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Fallback: on a computer with USB debugging run\n" +
                                "adb shell content query --uri content://com.sec.android.app.launcher.settings/favorites > favorites.txt\n" +
                                "copy favorites.txt to this phone and choose “Open adb export file”.",
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        },
        confirmButton = {
            val ok = report?.layout != null
            TextButton(onClick = { vm.applyImport() }, enabled = ok) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = { vm.showImport = false }) { Text("Close") } },
    )
}

@Composable
private fun OnboardingDialog(vm: LauncherViewModel, onSetDefault: () -> Unit) {
    AlertDialog(
        onDismissRequest = { vm.needsOnboarding = false },
        title = { Text("Welcome to Fold Home") },
        text = {
            Column {
                Text(
                    "Bring your current home screen over, or start with every app laid out alphabetically.",
                    fontSize = 14.sp,
                )
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = {
                        vm.needsOnboarding = false
                        vm.showImport = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Import my current layout") }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onSetDefault, modifier = Modifier.fillMaxWidth()) {
                    Text("Make Fold Home my home app")
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.needsOnboarding = false }) { Text("Start fresh") } },
    )
}

@Composable
private fun RemoveDialog(vm: LauncherViewModel, entry: Entry) {
    val name = vm.labelOf(entry)
    AlertDialog(
        onDismissRequest = { vm.pendingRemove = null },
        title = { Text(if (entry is WidgetEntry) "Remove widget?" else "Remove “$name”?") },
        text = {
            Text(
                when (entry) {
                    is AppEntry -> "Removing it from the Home Screen keeps the app in your App Library."
                    is FolderEntry -> "The apps in this folder stay in your App Library."
                    is WidgetEntry -> "This removes the widget from your Home Screen."
                    is SpacerEntry -> ""
                },
                fontSize = 14.sp,
            )
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = {
                    vm.removeFromHome(entry)
                    vm.pendingRemove = null
                }) { Text("Remove from Home Screen") }
                if (entry is AppEntry) {
                    TextButton(onClick = {
                        vm.uninstall(entry.key)
                        vm.pendingRemove = null
                    }) { Text("Delete App") }
                }
            }
        },
        dismissButton = { TextButton(onClick = { vm.pendingRemove = null }) { Text("Cancel") } },
    )
}

private class WidgetChoice(val label: String, val builtin: String?, val info: AppWidgetProviderInfo?)

@Composable
private fun WidgetPicker(vm: LauncherViewModel, onAddAppWidget: (AppWidgetProviderInfo, Int, Int) -> Unit) {
    val ctx = LocalContext.current
    val pm = ctx.packageManager
    var chosen by remember { mutableStateOf<WidgetChoice?>(null) }
    val groups = remember {
        vm.widgets.providers()
            .groupBy { it.provider.packageName }
            .map { (pkg, list) ->
                val appLabel = try {
                    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                } catch (_: Exception) {
                    pkg
                }
                appLabel to list.sortedBy { it.loadLabel(pm).lowercase() }
            }
            .sortedBy { it.first.lowercase() }
    }
    val builtins = listOf(
        WidgetChoice("Clock", BUILTIN_CLOCK, null),
        WidgetChoice("Calendar", BUILTIN_CALENDAR, null),
        WidgetChoice("Battery", BUILTIN_BATTERY, null),
    )

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xE61C1C1E))
            .blockTouches()
            .statusBarsPadding()
            .padding(16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Widgets", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.showWidgetPicker = false }) { Text("Cancel", color = Color.White) }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Text("Fold Home", color = Color(0xB3FFFFFF), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
            }
            items(builtins, key = { it.label }) { b ->
                PickerRow(b.label, "Built in", null) { chosen = b }
            }
            groups.forEach { (app, list) ->
                item(key = "h:$app") {
                    Spacer(Modifier.height(14.dp))
                    Text(app, color = Color(0xB3FFFFFF), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                }
                items(list, key = { it.provider.flattenToString() }) { info ->
                    val label = info.loadLabel(pm)
                    val preview = remember(info) {
                        try {
                            info.loadPreviewImage(ctx, 0)?.toBitmap(256, 256)?.asImageBitmap()
                        } catch (_: Throwable) {
                            null
                        }
                    }
                    PickerRow(label, app, preview) { chosen = WidgetChoice(label, null, info) }
                }
            }
        }
    }

    chosen?.let { c ->
        AlertDialog(
            onDismissRequest = { chosen = null },
            title = { Text(c.label) },
            text = { Text("Choose a size", fontSize = 14.sp) },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    listOf("Small  (2×2)" to (2 to 2), "Medium  (4×2)" to (4 to 2), "Large  (4×4)" to (4 to 4)).forEach { (name, sz) ->
                        TextButton(onClick = {
                            chosen = null
                            val builtin = c.builtin
                            val info = c.info
                            if (builtin != null) vm.addBuiltinWidget(builtin, sz.first, sz.second)
                            else if (info != null) {
                                vm.showWidgetPicker = false
                                onAddAppWidget(info, sz.first, sz.second)
                            }
                        }) { Text(name) }
                    }
                }
            },
            dismissButton = { TextButton(onClick = { chosen = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PickerRow(title: String, subtitle: String, preview: ImageBitmap?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x1FFFFFFF))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x33FFFFFF)),
            contentAlignment = Alignment.Center,
        ) {
            if (preview != null) Image(bitmap = preview, contentDescription = null, modifier = Modifier.fillMaxSize())
            else Text(title.take(1), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = Color(0x99FFFFFF), fontSize = 12.sp)
        }
    }
}


@Composable
private fun AllAppsOverlay(vm: LauncherViewModel) {
    val sections = remember(vm.apps, vm.allSort) { vm.allAppsSections() }
    val df = remember { java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM) }
    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xE6000000))
            .blockTouches()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("All Apps", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.allAppsOpen = false }) { Text("Done", color = Color.White) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("A–Z", "Type", "Date installed").forEachIndexed { i, t ->
                val sel = vm.allSort == i
                Box(
                    Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (sel) Color.White else Color(0x33FFFFFF))
                        .clickable { vm.allSort = i }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) { Text(t, color = if (sel) Color.Black else Color.White, fontSize = 14.sp) }
            }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            sections.forEach { (title, list) ->
                item(key = "h:$title") {
                    Text(
                        title, color = Color(0xB3FFFFFF), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 14.dp, bottom = 6.dp),
                    )
                }
                items(list, key = { title + "|" + it.key }) { a ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                vm.allAppsOpen = false
                                vm.launch(a.key)
                            }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIconImage(vm.icons[a.key], 44.dp)
                        Spacer(Modifier.size(14.dp))
                        Text(a.label, color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
                        if (vm.allSort == 2 && a.installTime > 0L) {
                            Text(df.format(java.util.Date(a.installTime)), color = Color(0x99FFFFFF), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
