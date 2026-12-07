package app.foldhome

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.format.TextStyle as JTextStyle
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

const val BUILTIN_CLOCK = "builtin:clock"
const val BUILTIN_CALENDAR = "builtin:calendar"
const val BUILTIN_BATTERY = "builtin:battery"

/** Owns the AppWidgetHost. Widgets are real Android app widgets, drawn by the host. */
class WidgetManager(private val ctx: Context) {
    val awm: AppWidgetManager = AppWidgetManager.getInstance(ctx)
    val host = AppWidgetHost(ctx, HOST_ID)

    fun start() {
        try {
            host.startListening()
        } catch (_: Exception) {
        }
    }

    fun stop() {
        try {
            host.stopListening()
        } catch (_: Exception) {
        }
    }

    fun isValid(hostId: Int): Boolean = try {
        awm.getAppWidgetInfo(hostId) != null
    } catch (_: Exception) {
        false
    }

    fun delete(hostId: Int) {
        try {
            host.deleteAppWidgetId(hostId)
        } catch (_: Exception) {
        }
    }

    fun providers(): List<AppWidgetProviderInfo> = try {
        awm.installedProviders
    } catch (_: Exception) {
        emptyList()
    }

    fun labelFor(e: WidgetEntry): String = when (e.provider) {
        BUILTIN_CLOCK -> "Clock"
        BUILTIN_CALENDAR -> "Calendar"
        BUILTIN_BATTERY -> "Battery"
        else -> try {
            awm.getAppWidgetInfo(e.hostId)?.loadLabel(ctx.packageManager) ?: "Widget"
        } catch (_: Exception) {
            "Widget"
        }
    }

    companion object {
        const val HOST_ID = 4242
    }
}

@Composable
private fun jiggle(editing: Boolean, phase: Int): State<Float>? {
    if (!editing) return null
    val t = rememberInfiniteTransition(label = "wjiggle")
    return t.animateFloat(
        initialValue = -0.8f,
        targetValue = 0.8f,
        animationSpec = infiniteRepeatable(
            tween(130 + (phase and 0x7fffffff) % 5 * 11, easing = LinearEasing),
            RepeatMode.Reverse,
        ),
        label = "wrot",
    )
}

/** A widget on the home screen: rounded card, jiggle + remove badge in edit mode. */
@Composable
fun WidgetCell(e: WidgetEntry, vm: LauncherViewModel, editing: Boolean, modifier: Modifier = Modifier) {
    val rot = jiggle(editing, e.uid.hashCode())
    Box(modifier.graphicsLayer { rotationZ = rot?.value ?: 0f }) {
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(22.dp))) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wDp = maxWidth.value.toInt()
                val hDp = maxHeight.value.toInt()
                when (e.provider) {
                    BUILTIN_CLOCK -> ClockWidget()
                    BUILTIN_CALENDAR -> CalendarWidget(wDp > hDp * 1.4f)
                    BUILTIN_BATTERY -> BatteryWidget()
                    else -> AppWidgetView(vm, e, wDp, hDp)
                }
            }
            if (editing) Box(Modifier.fillMaxSize().blockTouches())
        }
        if (editing) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .offset(x = (-5).dp, y = (-5).dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFE5E5EA))
                    .clickable { vm.pendingRemove = e },
                contentAlignment = Alignment.Center,
            ) {
                Text("–", color = Color(0xFF3A3A3C), fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun AppWidgetView(vm: LauncherViewModel, e: WidgetEntry, wDp: Int, hDp: Int) {
    val info = remember(e.hostId) {
        try {
            vm.widgets.awm.getAppWidgetInfo(e.hostId)
        } catch (_: Exception) {
            null
        }
    }
    if (info == null) {
        Box(Modifier.fillMaxSize().background(Color(0x55000000)), contentAlignment = Alignment.Center) {
            Text("Widget unavailable", color = Color.White, fontSize = 12.sp)
        }
        return
    }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { c ->
            vm.widgets.host.createView(c, e.hostId, info).also { it.setPadding(0, 0, 0, 0) }
        },
        update = { v -> v.updateAppWidgetSize(null, wDp, hDp, wDp, hDp) },
    )
}

// ------------------------------------------------------------------ built-in widgets

private fun point(c: Offset, deg: Float, len: Float): Offset {
    val a = deg * PI.toFloat() / 180f
    return Offset(c.x + len * sin(a), c.y - len * cos(a))
}

private fun DrawScope.hand(c: Offset, deg: Float, len: Float, width: Float, color: Color) {
    drawLine(color, c, point(c, deg, len), strokeWidth = width, cap = StrokeCap.Round)
}

@Composable
fun ClockWidget() {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF1C1C1E)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(10.dp)) {
            val c = center
            val r = min(size.width, size.height) / 2f
            drawCircle(Color.Black, r, c)
            for (i in 0 until 12) {
                val deg = i * 30f
                drawLine(
                    Color.White, point(c, deg, r * 0.84f), point(c, deg, r * 0.95f),
                    strokeWidth = if (i % 3 == 0) 5f else 2.5f, cap = StrokeCap.Round,
                )
            }
            val cal = Calendar.getInstance().apply { timeInMillis = now }
            val sec = cal.get(Calendar.SECOND).toFloat()
            val minutes = cal.get(Calendar.MINUTE) + sec / 60f
            val hr = (cal.get(Calendar.HOUR) % 12) + minutes / 60f
            hand(c, hr * 30f, r * 0.50f, 9f, Color.White)
            hand(c, minutes * 6f, r * 0.76f, 6f, Color.White)
            hand(c, sec * 6f, r * 0.82f, 3f, Color(0xFFFF9F0A))
            drawCircle(Color(0xFFFF9F0A), 7f, c)
        }
    }
}

@Composable
fun CalendarWidget(wide: Boolean) {
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            today = LocalDate.now()
            delay(60_000)
        }
    }
    Box(Modifier.fillMaxSize().background(Color.White)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                today.dayOfWeek.getDisplayName(JTextStyle.SHORT, Locale.getDefault()).uppercase(),
                color = Color(0xFFFF3B30), fontSize = 13.sp, fontWeight = FontWeight.Bold,
            )
            Text("${today.dayOfMonth}", color = Color.Black, fontSize = 46.sp, fontWeight = FontWeight.Light)
            if (wide) {
                Text(
                    today.month.getDisplayName(JTextStyle.FULL, Locale.getDefault()) + " " + today.year,
                    color = Color(0xFF6E6E73), fontSize = 14.sp,
                )
            }
        }
    }
}

@Composable
fun BatteryWidget() {
    val ctx = LocalContext.current
    var pct by remember { mutableIntStateOf(0) }
    var charging by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (i != null) {
                val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
                val s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                pct = l * 100 / s
                val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
            }
            delay(30_000)
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF1C1C1E)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(18.dp)) {
            val d = min(size.width, size.height)
            val stroke = d * 0.11f
            val tl = Offset((size.width - d) / 2f + stroke / 2f, (size.height - d) / 2f + stroke / 2f)
            val sz = Size(d - stroke, d - stroke)
            drawArc(Color(0x33FFFFFF), -90f, 360f, false, tl, sz, style = Stroke(stroke))
            drawArc(
                if (charging) Color(0xFF30D158) else if (pct <= 20) Color(0xFFFF453A) else Color(0xFF30D158),
                -90f, 360f * pct / 100f, false, tl, sz, style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
        Text(
            "$pct%" + if (charging) " ⚡" else "",
            color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
        )
    }
}
