package app.foldhome

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Swallows touches so a full-screen overlay doesn't leak them to the home screen below it. */
fun Modifier.blockTouches(): Modifier = this.pointerInput(Unit) { detectTapGestures { } }

@Composable
fun AppIconImage(bitmap: ImageBitmap?, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.225f))
            .background(Color(0x33FFFFFF)),
    ) {
        if (bitmap != null) {
            Image(bitmap = bitmap, contentDescription = null, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
fun FolderGlyph(keys: List<String>, icons: Map<String, ImageBitmap>, size: Dp) {
    val mini = size * 0.25f
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.225f))
            .background(Color(0x59FFFFFF)),
        contentAlignment = Alignment.Center,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(size * 0.05f)) {
            for (r in 0 until 3) {
                Row(horizontalArrangement = Arrangement.spacedBy(size * 0.05f)) {
                    for (c in 0 until 3) {
                        val bmp = keys.getOrNull(r * 3 + c)?.let { icons[it] }
                        Box(Modifier.size(mini).clip(RoundedCornerShape(mini * 0.22f))) {
                            if (bmp != null) Image(bitmap = bmp, contentDescription = null, modifier = Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
    }
}

private val labelStyle = TextStyle(
    color = Color.White,
    fontSize = 11.sp,
    fontWeight = FontWeight.Medium,
    textAlign = TextAlign.Center,
    shadow = Shadow(Color(0x99000000), Offset(0f, 1f), 3f),
)

/** One icon (+ label) as it appears on a home page, the dock, or floating under a finger. */
@Composable
fun EntryCell(
    entry: Entry,
    vm: LauncherViewModel,
    iconSize: Dp,
    showLabel: Boolean,
    editing: Boolean,
    phase: Int,
    highlight: Boolean,
    modifier: Modifier = Modifier,
) {
    val rot: State<Float>? = if (editing) {
        val t = rememberInfiniteTransition(label = "jiggle")
        t.animateFloat(
            initialValue = -1.8f,
            targetValue = 1.8f,
            animationSpec = infiniteRepeatable(
                tween(120 + (phase and 0x7fffffff) % 5 * 13, easing = LinearEasing),
                RepeatMode.Reverse,
            ),
            label = "rot",
        )
    } else null
    val scale = animateFloatAsState(if (highlight) 1.15f else 1f, label = "merge")

    Column(
        modifier.graphicsLayer {
            rotationZ = rot?.value ?: 0f
            scaleX = scale.value
            scaleY = scale.value
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(iconSize)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    when (entry) {
                        is AppEntry -> if (!editing) vm.launch(entry.key)
                        is FolderEntry -> vm.openFolderId = entry.folderId
                        is WidgetEntry -> Unit
                        is SpacerEntry -> Unit
                    }
                },
        ) {
            when (entry) {
                is AppEntry -> AppIconImage(vm.icons[entry.key], iconSize)
                is FolderEntry -> FolderGlyph(entry.keys, vm.icons, iconSize)
                is WidgetEntry -> Unit
                is SpacerEntry -> Unit
            }
            if (editing) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .offset(x = (-5).dp, y = (-5).dp)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFE5E5EA))
                        .clickable { vm.pendingRemove = entry },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("–", color = Color(0xFF3A3A3C), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (showLabel) {
            Spacer(Modifier.height(4.dp))
            Text(
                vm.labelOf(entry),
                style = labelStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
