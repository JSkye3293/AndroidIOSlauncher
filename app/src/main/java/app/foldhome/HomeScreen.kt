package app.foldhome

import android.appwidget.AppWidgetProviderInfo
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ============================================================================================
// Geometry + drag state
// ============================================================================================

/** Measured rectangles, all in root coordinates. */
class Geo {
    var origin by mutableStateOf(Offset.Zero)
    var grid by mutableStateOf(Rect.Zero)
    var dock by mutableStateOf(Rect.Zero)
}

class DragState {
    var entryId by mutableStateOf<String?>(null)
    var pointer by mutableStateOf(Offset.Zero) // root-box local
    var grab by mutableStateOf(Offset.Zero)    // pointer -> item centre
    var fromDock by mutableStateOf(false)
    var overDock by mutableStateOf(false)
    var hoverIndex by mutableIntStateOf(-1)
    var hoverReplace by mutableStateOf(false) // the drop takes over a blank cell instead of shifting icons
    var hoverPad by mutableIntStateOf(0)       // blank cells to add so the drop lands exactly where released
    var mergeTargetId by mutableStateOf<String?>(null)

    fun reset() {
        entryId = null
        mergeTargetId = null
        hoverIndex = -1
        hoverReplace = false
        hoverPad = 0
        overDock = false
    }
}

/**
 * Grid sizing derived purely from the space available, so the same code lays out the cover
 * screen, the unfolded inner screen and tabletop mode without any device-specific branches.
 */
class GridSpec(
    val cols: Int,
    val rows: Int,
    val cellW: Float,
    val cellH: Float,
    val iconPx: Float,
    val dockMax: Int,
) {
    val perPage: Int get() = cols * rows

    companion object {
        fun compute(w: Float, h: Float, density: Float): GridSpec {
            val wDp = w / density
            val hDp = h / density
            val cols = (wDp / 110f).toInt().coerceIn(4, 8)
            val rows = (hDp / 104f).toInt().coerceIn(4, 7)
            val cellW = w / cols
            val cellH = h / rows
            val icon = min(64f * density, min(cellW * 0.62f, cellH * 0.60f))
            return GridSpec(cols, rows, cellW, cellH, icon, if (cols >= 6) 6 else 4)
        }
    }
}

/** A cell-aligned rectangle on a page. entry == null marks the drop gap shown while dragging. */
class Placed(val entry: Entry?, val index: Int, val page: Int, val col: Int, val row: Int, val w: Int, val h: Int) {
    fun contains(p: Int, c: Int, r: Int): Boolean =
        p == page && c >= col && c < col + w && r >= row && r < row + h
}

/** The list with the dragged item lifted out: icons leave a blank cell behind, widgets just close up. */
fun liftList(list: List<Entry>, dragged: Entry?): List<Entry> = when {
    dragged == null -> list
    dragged is WidgetEntry -> list.filter { it.id != dragged.id }
    else -> list.map { if (it.id == dragged.id) SpacerEntry("lift") else it }
}

fun spanOf(e: Entry?, spec: GridSpec, gapW: Int, gapH: Int): Pair<Int, Int> = when (e) {
    null -> gapW.coerceAtMost(spec.cols) to gapH.coerceAtMost(spec.rows)
    is WidgetEntry -> e.w.coerceAtMost(spec.cols) to e.h.coerceAtMost(spec.rows)
    else -> 1 to 1
}

private fun isFree(occ: BooleanArray, cols: Int, c: Int, r: Int, w: Int, h: Int): Boolean {
    for (dy in 0 until h) for (dx in 0 until w) if (occ[(r + dy) * cols + c + dx]) return false
    return true
}

/**
 * Lays the flat list out on pages, in order, placing widgets (multi-cell) and icons next to
 * each other the way iOS does. Optionally reserves a gap of the dragged item's size.
 */
fun pack(
    list: List<Entry>,
    spec: GridSpec,
    gapIndex: Int = -1,
    gapW: Int = 1,
    gapH: Int = 1,
    gapReplace: Boolean = false,
): List<Placed> {
    val seq = ArrayList<Entry?>(list)
    var gapAt = -1
    if (gapIndex >= 0) {
        gapAt = gapIndex.coerceAtMost(list.size)
        if (gapReplace && seq.getOrNull(gapAt) is SpacerEntry) {
            seq[gapAt] = null
        } else {
            val j = (gapAt until seq.size).firstOrNull { seq[it] is SpacerEntry }
            if (j != null) seq.removeAt(j)
            seq.add(gapAt.coerceAtMost(seq.size), null)
        }
    }
    val occ = ArrayList<BooleanArray>()
    var cursor = 0
    val out = ArrayList<Placed>(seq.size)
    for ((si, e) in seq.withIndex()) {
        val (w, h) = spanOf(e, spec, gapW, gapH)
        var pos = cursor
        while (true) {
            val page = pos / spec.perPage
            val inPage = pos % spec.perPage
            val r = inPage / spec.cols
            val c = inPage % spec.cols
            while (occ.size <= page) occ.add(BooleanArray(spec.perPage))
            if (c + w <= spec.cols && r + h <= spec.rows && isFree(occ[page], spec.cols, c, r, w, h)) {
                for (dy in 0 until h) for (dx in 0 until w) occ[page][(r + dy) * spec.cols + c + dx] = true
                val idx = if (e == null) gapAt else si
                out += Placed(e, idx, page, c, r, w, h)
                cursor = pos + 1
                break
            }
            pos++
        }
    }
    return out
}

class Frame(val spec: GridSpec?, val home: List<Entry>, val dock: List<Entry>, val homePages: Int)

class Hit(val entry: Entry, val fromDock: Boolean, val center: Offset)

// ============================================================================================
// Drag controller (hit testing, hover logic, page-edge switching, drop)
// ============================================================================================

class DragController(
    private val vm: LauncherViewModel,
    private val drag: DragState,
    private val geo: Geo,
    private val pager: PagerState,
    private val scope: CoroutineScope,
    private val density: Density,
) {
    private var candId: String? = null
    private var candSince = 0L
    private var edgeSince = 0L

    private fun dockLeft(spec: GridSpec): Float =
        geo.dock.left + (geo.dock.width - spec.dockMax * spec.cellW) / 2f

    fun hitAt(f: Frame, p: Offset): Hit? {
        val spec = f.spec ?: return null
        if (geo.dock.contains(p)) {
            val i = floor((p.x - dockLeft(spec)) / spec.cellW).toInt()
            if (i < 0 || i >= min(spec.dockMax, f.dock.size)) return null
            val cx = dockLeft(spec) + i * spec.cellW + spec.cellW / 2f
            return Hit(f.dock[i], true, Offset(cx, geo.dock.center.y))
        }
        if (!geo.grid.contains(p)) return null
        if (abs(pager.currentPageOffsetFraction) > 0.05f) return null
        val page = pager.currentPage
        if (page >= f.homePages) return null
        val col = floor((p.x - geo.grid.left) / spec.cellW).toInt().coerceIn(0, spec.cols - 1)
        val row = floor((p.y - geo.grid.top) / spec.cellH).toInt().coerceIn(0, spec.rows - 1)
        val pl = pack(f.home, spec).firstOrNull { it.entry != null && it.entry !is SpacerEntry && it.contains(page, col, row) } ?: return null
        val e = pl.entry ?: return null
        val c = Offset(
            geo.grid.left + (pl.col + pl.w / 2f) * spec.cellW,
            geo.grid.top + (pl.row + pl.h / 2f) * spec.cellH,
        )
        return Hit(e, false, c)
    }

    fun onHomePage(f: Frame): Boolean = pager.currentPage < f.homePages

    fun begin(hit: Hit, startLocal: Offset) {
        drag.entryId = hit.entry.id
        drag.fromDock = hit.fromDock
        drag.pointer = startLocal
        drag.grab = hit.center - (startLocal + geo.origin)
        drag.overDock = hit.fromDock
        drag.mergeTargetId = null
        val list = if (hit.fromDock) vm.dock else vm.home
        drag.hoverIndex = list.indexOfFirst { it.id == hit.entry.id }
        drag.hoverReplace = !hit.fromDock && hit.entry !is WidgetEntry
        drag.hoverPad = 0
        candId = null
        edgeSince = 0L
    }

    private fun visualEntryAt(list: List<Entry>, gap: Int, slot: Int): Entry? = when {
        gap < 0 -> list.getOrNull(slot)
        slot < gap -> list.getOrNull(slot)
        slot == gap -> null
        else -> list.getOrNull(slot - 1)
    }

    /** Index in [list] (dragged item removed) that a drop on this cell should insert at. */
    private fun indexAtCell(list: List<Entry>, spec: GridSpec, page: Int, col: Int, row: Int): Int {
        val lin = page * spec.perPage + row * spec.cols + col
        for (pl in pack(list, spec)) {
            if (pl.contains(page, col, row)) return pl.index
            if (pl.page * spec.perPage + pl.row * spec.cols + pl.col > lin) return pl.index
        }
        return list.size
    }

    /** How many blank cells must precede the dropped item for it to land on cell [lin]. */
    private fun spacersNeeded(base: List<Entry>, spec: GridSpec, dragged: Entry, lin: Int): Int {
        for (k in 0..(lin + spec.perPage)) {
            val l = base + List(k) { SpacerEntry("t$it") } + dragged
            val last = pack(l, spec).lastOrNull() ?: return 0
            if (last.page * spec.perPage + last.row * spec.cols + last.col >= lin) return k
        }
        return 0
    }

    fun update(f: Frame, now: Long) {
        val spec = f.spec ?: return
        val id = drag.entryId ?: return
        val dragged = (f.home + f.dock).firstOrNull { it.id == id } ?: return
        val homeL = liftList(f.home, dragged)
        val dockL = f.dock.filter { it.id != id }
        val p = drag.pointer + geo.origin

        val inDockZone = geo.dock.width > 0f && p.y >= geo.dock.top - with(density) { 8.dp.toPx() }
        val over = inDockZone && dockL.size < spec.dockMax && dragged !is WidgetEntry
        if (over != drag.overDock) {
            drag.overDock = over
            drag.hoverIndex = (if (over) dockL else homeL).size
            drag.hoverReplace = false
            drag.hoverPad = 0
            drag.mergeTargetId = null
            candId = null
        }

        val target: Entry?
        val center: Offset
        val newIndex: Int
        var newPad = 0
        var newReplace = false
        if (over) {
            val i = floor((p.x - dockLeft(spec)) / spec.cellW).toInt().coerceIn(0, spec.dockMax - 1)
            center = Offset(dockLeft(spec) + i * spec.cellW + spec.cellW / 2f, geo.dock.center.y)
            target = visualEntryAt(dockL, drag.hoverIndex, i)
            newIndex = i.coerceIn(0, dockL.size)
        } else {
            val col = floor((p.x - geo.grid.left) / spec.cellW).toInt().coerceIn(0, spec.cols - 1)
            val row = floor((p.y - geo.grid.top) / spec.cellH).toInt().coerceIn(0, spec.rows - 1)
            val page = pager.currentPage
            val (gw, gh) = spanOf(dragged, spec, 1, 1)
            val padded = homeL + List(drag.hoverPad) { SpacerEntry("pad$it") }
            val pl = pack(padded, spec, drag.hoverIndex, gw, gh, drag.hoverReplace)
                .firstOrNull { it.contains(page, col, row) }
            target = pl?.entry?.takeIf { it !is SpacerEntry }
            center = if (pl != null) {
                Offset(
                    geo.grid.left + (pl.col + pl.w / 2f) * spec.cellW,
                    geo.grid.top + (pl.row + pl.h / 2f) * spec.cellH,
                )
            } else {
                Offset(
                    geo.grid.left + col * spec.cellW + spec.cellW / 2f,
                    geo.grid.top + row * spec.cellH + spec.cellH / 2f,
                )
            }
            val lin = page * spec.perPage + row * spec.cols + col
            val base = pack(homeL, spec)
            val here = base.firstOrNull { it.contains(page, col, row) }
            val beyond = here == null &&
                base.none { it.page * spec.perPage + it.row * spec.cols + it.col > lin }
            if (beyond) {
                newPad = spacersNeeded(homeL, spec, dragged, lin)
                newIndex = homeL.size + newPad
            } else {
                newIndex = indexAtCell(homeL, spec, page, col, row)
                newReplace = dragged !is WidgetEntry && here?.entry is SpacerEntry
            }
        }

        val near = (p - center).getDistance() < spec.cellW * 0.30f
        val canMerge = dragged is AppEntry && target != null &&
            (target is AppEntry || target is FolderEntry) && target.id != id
        if (near && canMerge && target != null) {
            if (candId != target.id) {
                candId = target.id
                candSince = now
                drag.mergeTargetId = null
            } else if (now - candSince > 450L) {
                drag.mergeTargetId = target.id
            }
        } else {
            candId = null
            drag.mergeTargetId = null
            drag.hoverIndex = newIndex
            drag.hoverPad = newPad
            drag.hoverReplace = newReplace
        }
    }

    fun tickEdge(f: Frame, now: Long) {
        if (drag.entryId == null) return
        val p = drag.pointer + geo.origin
        val edge = with(density) { 28.dp.toPx() }
        val dir = when {
            drag.overDock -> 0
            p.x < geo.grid.left + edge -> -1
            p.x > geo.grid.right - edge -> 1
            else -> 0
        }
        if (dir == 0) {
            edgeSince = 0L
            return
        }
        if (edgeSince == 0L) {
            edgeSince = now
            return
        }
        if (now - edgeSince > 650L && !pager.isScrollInProgress) {
            val target = pager.currentPage + dir
            if (target in 0 until f.homePages) scope.launch { pager.animateScrollToPage(target) }
            edgeSince = now + 600L
        }
    }

    fun finish(f: Frame, cancel: Boolean) {
        val id = drag.entryId
        if (id != null && !cancel) {
            val merge = drag.mergeTargetId
            val dockMax = f.spec?.dockMax ?: 4
            when {
                merge != null -> vm.mergeInto(id, merge)
                drag.overDock -> vm.commitDrop(id, true, drag.hoverIndex, dockMax)
                pager.currentPage < f.homePages ->
                    vm.commitDrop(id, false, drag.hoverIndex, dockMax, drag.hoverReplace, drag.hoverPad)
            }
            f.spec?.let { vm.compactPages(it) }
        }
        candId = null
        edgeSince = 0L
        drag.reset()
    }
}

// ============================================================================================
// Gesture handling for the whole home surface
// ============================================================================================

private class SlopResult(val kind: Int, val delta: Offset) // kind: 0 = released, 1 = moved past slop, 2 = lost

private suspend fun AwaitPointerEventScope.waitSlopOrUp(
    id: PointerId,
    start: Offset,
    slop: Float,
    consumeOnSlop: Boolean,
): SlopResult {
    var result: SlopResult? = null
    while (result == null) {
        val ev = awaitPointerEvent(PointerEventPass.Initial)
        val c = ev.changes.firstOrNull { it.id == id }
        if (c == null) {
            result = SlopResult(2, Offset.Zero)
        } else if (c.changedToUpIgnoreConsumed()) {
            result = SlopResult(0, c.position - start)
        } else if ((c.position - start).getDistance() > slop) {
            if (consumeOnSlop) ev.changes.forEach { it.consume() }
            result = SlopResult(1, c.position - start)
        }
    }
    return result
}

private suspend fun PointerInputScope.homeGestures(
    vm: LauncherViewModel,
    drag: DragState,
    ctl: DragController,
    latest: State<Frame>,
    haptic: HapticFeedback,
    geo: Geo,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (vm.overlayActive) return@awaitEachGesture
        val f = latest.value
        if (f.spec == null) return@awaitEachGesture
        val hit = ctl.hitAt(f, down.position + geo.origin)
        // On the App Library page only icons in the dock take part; its grid scrolls normally.
        if (hit == null && !ctl.onHomePage(f)) return@awaitEachGesture
        val slop = viewConfiguration.touchSlop
        val longPress = viewConfiguration.longPressTimeoutMillis

        var startDrag = false
        if (vm.editing) {
            if (hit != null) {
                val r = waitSlopOrUp(down.id, down.position, slop, true)
                if (r.kind == 1) startDrag = true
            }
        } else {
            val r = withTimeoutOrNull(longPress) { waitSlopOrUp(down.id, down.position, slop, false) }
            if (r == null) {
                vm.editing = true
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                startDrag = hit != null
            } else if (r.kind == 1 && r.delta.y > 0f && abs(r.delta.y) > abs(r.delta.x) * 1.5f) {
                vm.searchOpen = true // swipe down anywhere on the home screen -> search
            }
        }
        if (!startDrag || hit == null) return@awaitEachGesture

        ctl.begin(hit, down.position)
        var done = false
        var lost = false
        while (!done) {
            val ev = withTimeoutOrNull(60L) { awaitPointerEvent(PointerEventPass.Initial) }
            if (ev != null) {
                val c = ev.changes.firstOrNull { it.id == down.id }
                if (c == null) {
                    lost = true
                    done = true
                } else if (c.changedToUpIgnoreConsumed()) {
                    done = true
                } else {
                    drag.pointer = c.position
                }
                ev.changes.forEach { it.consume() }
            }
            val now = System.currentTimeMillis()
            val fr = latest.value
            ctl.update(fr, now)
            ctl.tickEdge(fr, now)
        }
        ctl.finish(latest.value, lost)
    }
}

// ============================================================================================
// Screen
// ============================================================================================

@Composable
fun HomeScreen(
    vm: LauncherViewModel,
    tabletopTopPx: Int,
    onSetDefault: () -> Unit,
    onScan: () -> Unit,
    onPickFile: () -> Unit,
    onAddAppWidget: (AppWidgetProviderInfo, Int, Int) -> Unit,
    onReadScreen: () -> Unit,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val geo = remember { Geo() }
    val drag = remember { DragState() }
    val editing = vm.editing

    val gridW = geo.grid.width
    val gridH = geo.grid.height
    val spec = remember(gridW, gridH, density.density) {
        if (gridW > 1f && gridH > 1f) GridSpec.compute(gridW, gridH, density.density) else null
    }

    val homeAll = vm.home
    val dockAll = vm.dock
    val dragId = drag.entryId
    val dragEntry = if (dragId != null) (homeAll + dockAll).firstOrNull { it.id == dragId } else null
    val homeList = if (dragEntry != null) {
        liftList(homeAll, dragEntry) + List(drag.hoverPad) { SpacerEntry("pad$it") }
    } else homeAll
    val dockList = if (dragEntry != null) dockAll.filter { it.id != dragEntry.id } else dockAll
    val homeGap = if (dragEntry != null && !drag.overDock) drag.hoverIndex else -1
    val dockGap = if (dragEntry != null && drag.overDock) drag.hoverIndex else -1

    val dragSpan = if (spec != null && dragEntry != null) spanOf(dragEntry, spec, 1, 1) else (1 to 1)
    val placedHome = if (spec != null) pack(homeList, spec, homeGap, dragSpan.first, dragSpan.second, drag.hoverReplace) else emptyList()
    val usedPages = (placedHome.maxOfOrNull { it.page } ?: 0) + 1
    val homePages = max(1, usedPages + (if (dragEntry != null) 1 else 0))

    val pagerState = rememberPagerState { homePages + 1 }
    val latest = rememberUpdatedState(Frame(spec, homeAll, dockAll, homePages))
    val ctl = remember(pagerState) { DragController(vm, drag, geo, pagerState, scope, density) }

    LaunchedEffect(vm.homeSignal) {
        if (vm.homeSignal > 0) pagerState.animateScrollToPage(0)
    }
    LaunchedEffect(vm.scrollToLastSignal) {
        if (vm.scrollToLastSignal > 0) pagerState.animateScrollToPage(max(0, homePages - 1))
    }
    BackHandler(enabled = true) { vm.onBack() }

    fun slotFor(i: Int, gap: Int) = if (gap >= 0 && i >= gap) i + 1 else i

    val topPad = if (tabletopTopPx > 0) with(density) { tabletopTopPx.toDp() } else 0.dp

    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { geo.origin = it.positionInRoot() }
            .pointerInput(Unit) { homeGestures(vm, drag, ctl, latest, haptic, geo) },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = topPad)
                .then(if (topPad == 0.dp) Modifier.statusBarsPadding() else Modifier)
                .navigationBarsPadding(),
        ) {
            Spacer(Modifier.height(44.dp)) // room for the Done / Import bar

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onGloballyPositioned { geo.grid = it.boundsInRoot() },
            ) {
                if (spec != null) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                        userScrollEnabled = dragEntry == null,
                    ) { page ->
                        if (page >= homePages) {
                            AppLibraryPage(vm, wide = spec.cols >= 6)
                        } else {
                            HomePage(page, spec, placedHome, vm, drag, editing, density)
                        }
                    }
                }
            }

            PageDots(count = homePages + 1, current = pagerState.currentPage)

            Box(
                Modifier
                    .fillMaxWidth()
                    .height(96.dp)
                    .onGloballyPositioned { geo.dock = it.boundsInRoot() },
            ) {
                if (spec != null && geo.dock.width > 0f) {
                    val itemsW = spec.cellW * spec.dockMax
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .width(with(density) { itemsW.toDp() } + 24.dp)
                            .height(84.dp)
                            .clip(RoundedCornerShape(30.dp))
                            .background(Color(0x40FFFFFF)),
                    )
                    val left = (geo.dock.width - itemsW) / 2f
                    val ic = with(density) { spec.iconPx.toDp() }
                    val cw = with(density) { spec.cellW.toDp() }
                    val y = ((geo.dock.height - spec.iconPx) / 2f).roundToInt()
                    dockList.forEachIndexed { i, e ->
                        val slot = slotFor(i, dockGap)
                        if (slot < spec.dockMax) {
                            key(e.id) {
                                val target = IntOffset((left + slot * spec.cellW).roundToInt(), y)
                                val off by animateIntOffsetAsState(target, tween(200), label = "dockSlot")
                                Box(
                                    Modifier.offset { off }.size(cw, ic),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    EntryCell(e, vm, ic, false, editing, e.id.hashCode(), drag.mergeTargetId == e.id)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Edit-mode bar
        if (editing) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = topPad)
                    .then(if (topPad == 0.dp) Modifier.statusBarsPadding() else Modifier)
                    .height(44.dp)
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row {
                    TextButton(onClick = { vm.showWidgetPicker = true }) {
                        Text("+ Widgets", color = Color.White, fontSize = 15.sp)
                    }
                    TextButton(onClick = { vm.showImport = true }) {
                        Text("Import layout", color = Color.White, fontSize = 15.sp)
                    }
                }
                TextButton(onClick = { vm.editing = false }) {
                    Text("Done", color = Color.White, fontSize = 16.sp)
                }
            }
        }

        // The icon / widget under the finger
        if (dragEntry != null && spec != null) {
            val dsp = spanOf(dragEntry, spec, 1, 1)
            val fw = spec.cellW * dsp.first
            val fh = spec.cellH * dsp.second
            val cw = with(density) { spec.cellW.toDp() }
            val ch = with(density) { spec.cellH.toDp() }
            val ic = with(density) { spec.iconPx.toDp() }
            Box(
                Modifier
                    .offset {
                        IntOffset(
                            (drag.pointer.x + drag.grab.x - fw / 2f).roundToInt(),
                            (drag.pointer.y + drag.grab.y - fh / 2f).roundToInt(),
                        )
                    }
                    .size(cw * dsp.first, ch * dsp.second)
                    .graphicsLayer {
                        scaleX = 1.08f
                        scaleY = 1.08f
                        alpha = 0.93f
                    },
                contentAlignment = if (drag.fromDock) Alignment.Center else Alignment.TopCenter,
            ) {
                if (dragEntry is WidgetEntry) {
                    WidgetCell(dragEntry, vm, false, Modifier.fillMaxSize().padding(6.dp))
                } else {
                    EntryCell(
                        dragEntry, vm, ic, !drag.fromDock, false, 0, false,
                        if (drag.fromDock) Modifier else Modifier.padding(top = ((ch - ic - 18.dp) / 2).coerceAtLeast(0.dp)),
                    )
                }
            }
        }

        // Overlays & dialogs
        Overlays(vm, onSetDefault, onScan, onPickFile, onAddAppWidget, onReadScreen)
    }
}

@Composable
private fun HomePage(
    page: Int,
    spec: GridSpec,
    placed: List<Placed>,
    vm: LauncherViewModel,
    drag: DragState,
    editing: Boolean,
    density: Density,
) {
    val cw = with(density) { spec.cellW.toDp() }
    val ch = with(density) { spec.cellH.toDp() }
    val ic = with(density) { spec.iconPx.toDp() }
    Box(Modifier.fillMaxSize()) {
        for (pl in placed) {
            val e = pl.entry ?: continue
            if (e is SpacerEntry) continue
            if (pl.page != page) continue
            key(e.id) {
                val target = IntOffset((pl.col * spec.cellW).roundToInt(), (pl.row * spec.cellH).roundToInt())
                val off by animateIntOffsetAsState(target, tween(200), label = "slot")
                Box(
                    Modifier.offset { off }.size(cw * pl.w, ch * pl.h),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    if (e is WidgetEntry) {
                        WidgetCell(e, vm, editing, Modifier.fillMaxSize().padding(6.dp))
                    } else {
                        EntryCell(
                            e, vm, ic, true, editing, e.id.hashCode(), drag.mergeTargetId == e.id,
                            Modifier.padding(top = ((ch - ic - 18.dp) / 2).coerceAtLeast(0.dp)),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PageDots(count: Int, current: Int) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(22.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(count) { i ->
            Box(
                Modifier
                    .padding(horizontal = 4.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (i == current) Color.White else Color(0x59FFFFFF)),
            )
        }
    }
}
