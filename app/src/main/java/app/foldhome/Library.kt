package app.foldhome

import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The last page: every app, grouped by category (like the iOS App Library). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppLibraryPage(vm: LauncherViewModel, wide: Boolean) {
    val cats = remember(vm.apps) { vm.categories() }
    // Swiping up past the end of the library opens the sortable list of every app.
    val swipeUp = remember {
        object : NestedScrollConnection {
            var acc = 0f
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (available.y < 0f) {
                    acc += available.y
                    if (acc < -140f) {
                        acc = 0f
                        vm.allAppsOpen = true
                    }
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                acc = 0f
                return Velocity.Zero
            }
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("App Library", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(
                "All apps ›", color = Color(0xCCFFFFFF), fontSize = 14.sp,
                modifier = Modifier.clickable { vm.allAppsOpen = true }.padding(8.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(RoundedCornerShape(21.dp))
                .background(Color(0x40FFFFFF))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    vm.searchOpen = true
                }
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text("Search apps", color = Color(0xCCFFFFFF), fontSize = 16.sp)
        }
        Spacer(Modifier.height(14.dp))
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (wide) 4 else 2),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(bottom = 12.dp),
            modifier = Modifier.fillMaxSize().nestedScroll(swipeUp),
        ) {
            items(cats, key = { it.first }) { (name, list) ->
                CategoryCard(name, list, vm)
            }
        }
    }
}

@Composable
private fun CategoryCard(name: String, list: List<AppInfo>, vm: LauncherViewModel) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(26.dp))
                .background(Color(0x40FFFFFF)),
        ) {
            val cell = maxWidth / 2
            val ic = cell * 0.70f
            val overflow = list.size > 4
            for (i in 0 until 4) {
                val r = i / 2
                val c = i % 2
                Box(
                    Modifier.offset(cell * c, cell * r).size(cell),
                    contentAlignment = Alignment.Center,
                ) {
                    if (overflow && i == 3) {
                        // small cluster -> opens the whole category
                        Box(
                            Modifier
                                .size(ic)
                                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                                    vm.openCategory = name
                                },
                        ) {
                            val mini = ic * 0.46f
                            for (j in 0 until 4) {
                                val a = list.getOrNull(3 + j) ?: continue
                                Box(Modifier.offset(mini * 1.08f * (j % 2), mini * 1.08f * (j / 2))) {
                                    AppIconImage(vm.icons[a.key], mini)
                                }
                            }
                        }
                    } else {
                        val a = list.getOrNull(i)
                        if (a != null) {
                            AppIconImage(
                                vm.icons[a.key], ic,
                                Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                                    vm.launch(a.key)
                                },
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(name, color = Color.White, fontSize = 12.sp)
    }
}
