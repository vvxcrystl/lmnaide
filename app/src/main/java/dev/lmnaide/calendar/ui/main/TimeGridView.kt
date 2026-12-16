package dev.lmnaide.calendar.ui.main

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.lmnaide.calendar.data.Recurrence
import dev.lmnaide.calendar.domain.EditScope
import dev.lmnaide.calendar.domain.EventIndex
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.ui.common.DayNumber
import dev.lmnaide.calendar.ui.common.EventBar
import dev.lmnaide.calendar.ui.common.Fmt
import dev.lmnaide.calendar.ui.common.GridEventBlock
import dev.lmnaide.calendar.ui.common.Motion
import dev.lmnaide.calendar.ui.common.OptionsDialog
import dev.lmnaide.calendar.ui.common.rememberLastNonNull
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val GutterWidth = 52.dp
private val HourHeight = 56.dp
private val LaneHeight = 22.dp
private const val COLLAPSED_LANES = 2
private const val SELECT_STEP = 15

/** Day, 3-day and week views: an hourly grid paged horizontally by [days]. */
@Composable
fun TimeGridView(
    days: Int,
    selectedDate: LocalDate,
    weekStart: DayOfWeek,
    index: EventIndex,
    use24h: Boolean,
    now: LocalDateTime,
    onSelectDate: (LocalDate) -> Unit,
    onVisibleRange: (ClosedRange<LocalDate>) -> Unit,
    onOpenEvent: (Occurrence) -> Unit,
    onOpenDay: (LocalDate) -> Unit,
    onCreateAt: (LocalDateTime) -> Unit,
    onCreateRange: (start: LocalDateTime, end: LocalDateTime) -> Unit,
    onMoveEvent: (Occurrence, start: LocalDateTime, EditScope?) -> Unit,
    defaultMinutes: Int,
) {
    val today = now.toLocalDate()
    // Saved with the pager's page, so coming back from another screen shows the same days instead
    // of counting the restored page from a new anchor.
    val anchorDay = rememberSaveable(days, weekStart) {
        (if (days == 7) selectedDate.with(TemporalAdjusters.previousOrSame(weekStart)) else selectedDate).toEpochDay()
    }
    val paging = remember(anchorDay, days) { DayPaging(LocalDate.ofEpochDay(anchorDay), days) }
    val pagerState = rememberPagerState(initialPage = paging.pageOf(selectedDate)) { PAGE_COUNT }
    PagerDateSync(pagerState, selectedDate, today, paging::pageOf, paging::rangeOf, onSelectDate, onVisibleRange)

    // One scroll position shared by all pages, so swiping keeps the same hours in view.
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    LaunchedEffect(Unit) {
        val hour = if (today in paging.rangeOf(pagerState.currentPage)) (now.hour - 1).coerceIn(0, 15) else 7
        scroll.scrollTo(with(density) { (HourHeight * hour).roundToPx() })
    }

    var draftSlot by remember { mutableStateOf<LocalDateTime?>(null) }
    var allDayExpanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(pagerState.settledPage) { draftSlot = null }

    // Hold an event to pick it up, then drag it to another time or day on the page.
    var drag by remember { mutableStateOf<EventDrag?>(null) }
    val hourPx = with(density) { HourHeight.toPx() }
    val drop: (EventDrag) -> Unit = { d ->
        val start = d.start(hourPx)
        if (start == d.occurrence.start) {
            drag = null
        } else {
            d.dropped = start
            // A repeating event asks which events to move first; the preview waits at the new time.
            if (d.occurrence.event.recurrence == Recurrence.NONE) {
                d.committed = true
                onMoveEvent(d.occurrence, start, null)
            }
        }
    }
    // The preview stays at the new time until the saved event replaces it.
    val committed = drag?.takeIf { it.committed }
    LaunchedEffect(index) { if (drag?.committed == true) drag = null }
    LaunchedEffect(committed) {
        if (committed == null) return@LaunchedEffect
        delay(1_000)
        if (drag === committed) drag = null
    }
    DragAutoScroll(drag?.takeIf { it.hasMoved && it.dropped == null }, scroll)

    HorizontalPager(state = pagerState, key = { it }) { page ->
        val range = paging.rangeOf(page)
        val dates = remember(range) { (0 until days).map { range.start.plusDays(it.toLong()) } }
        val occurrences by produceState(emptyList<Occurrence>(), index, range) {
            value = withContext(Dispatchers.Default) { index.occurrences(range.start, range.endInclusive) }
        }
        TimeGridPage(
            dates = dates,
            occurrences = occurrences,
            today = today,
            now = now,
            use24h = use24h,
            scroll = scroll,
            draftSlot = draftSlot,
            allDayExpanded = allDayExpanded,
            onToggleAllDay = { allDayExpanded = !allDayExpanded },
            onSlotTap = { slot -> draftSlot = slot },
            onCreateAt = { draftSlot = null; onCreateAt(it) },
            onSelectStart = { draftSlot = null },
            onCreateRange = onCreateRange,
            defaultMinutes = defaultMinutes,
            onOpenEvent = onOpenEvent,
            onOpenDay = onOpenDay,
            drag = drag,
            onPickUp = { drag = it },
            onDrop = drop,
            onCancelDrag = { if (drag === it) drag = null },
        )
    }

    drag?.takeIf { it.dropped != null && !it.committed }?.let { d ->
        OptionsDialog(
            title = "Move recurring event",
            options = EditScope.entries,
            selected = null,
            label = { it.label },
            onSelect = { scope ->
                d.committed = true
                onMoveEvent(d.occurrence, d.dropped!!, scope)
            },
            onDismiss = { if (!d.committed) drag = null },
        )
    }
}

/** An event picked up in the hour grid. [grabY] and [y] are pixels from the top of the grid. */
@Stable
private class EventDrag(val occurrence: Occurrence, val fromDate: LocalDate, val grabY: Float) {
    var toDate by mutableStateOf(fromDate)
    var y by mutableFloatStateOf(grabY)
    var hasMoved by mutableStateOf(false)

    /** The new start once the event is let go somewhere new. */
    var dropped by mutableStateOf<LocalDateTime?>(null)

    /** Set when the move has been handed off to be saved. */
    var committed by mutableStateOf(false)

    fun start(hourPx: Float): LocalDateTime = dropped ?: dropStart(
        occurrence.start,
        ChronoUnit.DAYS.between(fromDate, toDate),
        ((y - grabY) / hourPx * 60).roundToInt(),
        SELECT_STEP,
    )
}

/** Scrolls the grid while a held event is near its top or bottom edge, so it can go to any hour. */
@Composable
private fun DragAutoScroll(drag: EventDrag?, scroll: ScrollState) {
    val density = LocalDensity.current
    LaunchedEffect(drag) {
        val d = drag ?: return@LaunchedEffect
        val edge = with(density) { 48.dp.toPx() }
        val fastest = with(density) { 12.dp.toPx() }
        val bottom = with(density) { (HourHeight * 24).toPx() }
        while (true) {
            withFrameNanos { }
            val inView = d.y - scroll.value
            val speed = when {
                inView < edge -> -fastest * ((edge - inView) / edge).coerceAtMost(1f)
                inView > scroll.viewportSize - edge -> fastest * ((inView - scroll.viewportSize + edge) / edge).coerceAtMost(1f)
                else -> 0f
            }
            if (speed != 0f) d.y = (d.y + scroll.scrollBy(speed)).coerceIn(0f, bottom)
        }
    }
}

@Composable
private fun TimeGridPage(
    dates: List<LocalDate>,
    occurrences: List<Occurrence>,
    today: LocalDate,
    now: LocalDateTime,
    use24h: Boolean,
    scroll: ScrollState,
    draftSlot: LocalDateTime?,
    allDayExpanded: Boolean,
    onToggleAllDay: () -> Unit,
    onSlotTap: (LocalDateTime) -> Unit,
    onCreateAt: (LocalDateTime) -> Unit,
    onSelectStart: () -> Unit,
    onCreateRange: (LocalDateTime, LocalDateTime) -> Unit,
    defaultMinutes: Int,
    onOpenEvent: (Occurrence) -> Unit,
    onOpenDay: (LocalDate) -> Unit,
    drag: EventDrag?,
    onPickUp: (EventDrag) -> Unit,
    onDrop: (EventDrag) -> Unit,
    onCancelDrag: (EventDrag) -> Unit,
) {
    val laneItems = remember(occurrences, dates) {
        assignLanes(occurrences.filter { it.inAllDayLane }, dates.first(), dates.size)
    }
    val timed = remember(occurrences) { occurrences.filterNot { it.inAllDayLane } }
    val timedByDay = remember(timed, dates) {
        dates.associateWith { date -> timed.filter { it.occursOn(date) } }
    }
    val lineColor = MaterialTheme.colorScheme.outlineVariant

    Column(Modifier.fillMaxSize()) {
        DayHeaderRow(dates, today, onOpenDay)
        AllDayLanes(dates, laneItems, now, allDayExpanded, onToggleAllDay, onOpenEvent)
        Row(
            Modifier
                .weight(1f)
                .verticalScroll(scroll)
                .padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
        ) {
            HourGutter(use24h)
            Box(
                Modifier
                    .weight(1f)
                    .height(HourHeight * 24),
            ) {
                Row(
                    Modifier
                        .fillMaxSize()
                        .drawBehind {
                            val hour = HourHeight.toPx()
                            for (h in 1 until 24) {
                                drawLine(lineColor, Offset(0f, h * hour), Offset(size.width, h * hour), 1.dp.toPx())
                            }
                            for (d in 1 until dates.size) {
                                val x = size.width * d / dates.size
                                drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                            }
                        },
                ) {
                    dates.forEach { date ->
                        DayColumn(
                            date = date,
                            occurrences = timedByDay.getValue(date),
                            isToday = date == today,
                            now = now,
                            use24h = use24h,
                            draftSlot = draftSlot?.takeIf { it.toLocalDate() == date },
                            onSlotTap = onSlotTap,
                            onCreateAt = onCreateAt,
                            onSelectStart = onSelectStart,
                            onCreateRange = onCreateRange,
                            defaultMinutes = defaultMinutes,
                            onOpenEvent = onOpenEvent,
                            pageDates = dates.first()..dates.last(),
                            drag = drag,
                            onPickUp = onPickUp,
                            onDrop = onDrop,
                            onCancelDrag = onCancelDrag,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                }
                if (drag != null) DragPreview(drag, dates, now, use24h)
            }
        }
    }
}

/** The held event at its new time, with the new time above it. */
@Composable
private fun DragPreview(drag: EventDrag, dates: List<LocalDate>, now: LocalDateTime, use24h: Boolean) {
    val hourPx = with(LocalDensity.current) { HourHeight.toPx() }
    val start = drag.start(hourPx)
    val end = start.plus(Duration.between(drag.occurrence.start, drag.occurrence.end))
    val moved = drag.occurrence.copy(start = start, end = end)
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(start) {
        if (drag.dropped == null && start != drag.occurrence.start) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columnWidth = maxWidth / dates.size
        val compact = columnWidth < 64.dp
        val segments = dates.withIndex().filter { moved.occursOn(it.value) }.map { (i, date) -> i to layoutDay(listOf(moved), date).single() }
        val timeText = if (moved.isTask || compact) Fmt.time(start.toLocalTime(), use24h) else Fmt.timeRange(start.toLocalTime(), end.toLocalTime(), use24h)
        segments.forEach { (i, p) ->
            val height = minutesToDp(p.endMin - p.startMin)
            GridEventBlock(
                occurrence = moved,
                timeText = timeText,
                height = height,
                now = now,
                onClick = {},
                compact = compact,
                modifier = Modifier
                    .offset(x = columnWidth * i, y = minutesToDp(p.startMin))
                    .width(columnWidth)
                    .height(height)
                    .padding(start = 1.dp, end = 2.dp, bottom = 1.dp)
                    // Sets the held event apart from the events it passes over.
                    .border(2.dp, MaterialTheme.colorScheme.surface, RoundedCornerShape(if (compact) 6.dp else 8.dp)),
            )
        }
        val (column, first) = segments.firstOrNull() ?: return@BoxWithConstraints
        val labelHeight = 24.dp
        val above = minutesToDp(first.startMin) - labelHeight - 4.dp
        val labelY = if (above >= 0.dp) above else minutesToDp(first.endMin) + 4.dp
        val labelX = columnWidth * column
        Text(
            if (moved.isTask) Fmt.time(start.toLocalTime(), use24h) else Fmt.timeRange(start.toLocalTime(), end.toLocalTime(), use24h),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimary,
            maxLines = 1,
            modifier = Modifier
                // Starts over the held event's column but stays on screen at the right edge.
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                    layout(constraints.maxWidth, placeable.height) {
                        placeable.place(labelX.roundToPx().coerceAtMost(constraints.maxWidth - placeable.width).coerceAtLeast(0), 0)
                    }
                }
                .offset(y = labelY)
                .height(labelHeight)
                .background(MaterialTheme.colorScheme.primary, CircleShape)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun DayHeaderRow(dates: List<LocalDate>, today: LocalDate, onOpenDay: (LocalDate) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 6.dp),
    ) {
        // A lone date centers on the screen; several dates sit over their grid columns.
        if (dates.size > 1) Spacer(Modifier.width(GutterWidth))
        dates.forEach { date ->
            val isToday = date == today
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = dates.size > 1) { onOpenDay(date) }
                    .padding(vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    Fmt.weekdayShort(date.dayOfWeek),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                DayNumber(date, today, size = 32.dp, fontSize = 16)
            }
        }
    }
}

@Composable
private fun AllDayLanes(
    dates: List<LocalDate>,
    items: List<LaneItem>,
    now: LocalDateTime,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenEvent: (Occurrence) -> Unit,
) {
    if (items.isEmpty()) return
    val laneCount = items.maxOf { it.lane } + 1
    val collapsible = laneCount > COLLAPSED_LANES + 1
    val collapsed = collapsible && !expanded
    val visibleLanes = if (collapsed) COLLAPSED_LANES + 1 else laneCount
    // The lanes unroll and roll back up instead of pushing the grid down in one jump.
    val height by animateDpAsState(LaneHeight * visibleLanes + 4.dp, Motion.move(), label = "all-day height")
    val arrowRotation by animateFloatAsState(if (expanded) 180f else 0f, Motion.move(), label = "all-day arrow")

    Row(Modifier.fillMaxWidth()) {
        Box(Modifier.width(GutterWidth), contentAlignment = Alignment.TopCenter) {
            if (collapsible) {
                IconButton(onClick = onToggle, modifier = Modifier.size(LaneHeight * 2)) {
                    Icon(
                        Icons.Default.KeyboardArrowDown,
                        contentDescription = if (expanded) "Collapse all-day events" else "Expand all-day events",
                        modifier = Modifier.rotate(arrowRotation),
                    )
                }
            }
        }
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .height(height)
                .clipToBounds(),
        ) {
            val columnWidth = maxWidth / dates.size
            items.filter { !collapsed || it.lane < COLLAPSED_LANES }.forEach { item ->
                EventBar(
                    occurrence = item.occurrence,
                    now = now,
                    onClick = { onOpenEvent(item.occurrence) },
                    modifier = Modifier
                        .offset(x = columnWidth * item.startCol, y = LaneHeight * item.lane)
                        .width(columnWidth * (item.endCol - item.startCol + 1))
                        .height(LaneHeight)
                        .padding(1.dp),
                )
            }
            if (collapsed) {
                dates.indices.forEach { col ->
                    val hidden = items.count { it.lane >= COLLAPSED_LANES && col in it.startCol..it.endCol }
                    if (hidden > 0) {
                        Text(
                            "+$hidden",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .offset(x = columnWidth * col, y = LaneHeight * COLLAPSED_LANES)
                                .width(columnWidth)
                                .height(LaneHeight)
                                .clickable(onClick = onToggle)
                                .padding(start = 6.dp, top = 3.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HourGutter(use24h: Boolean) {
    Box(
        Modifier
            .width(GutterWidth)
            .height(HourHeight * 24),
    ) {
        for (hour in 1 until 24) {
            Text(
                Fmt.hourLabel(hour, use24h),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier
                    .offset(y = HourHeight * hour - 8.dp)
                    .width(GutterWidth)
                    .padding(end = 8.dp),
            )
        }
    }
}

@Composable
private fun DayColumn(
    date: LocalDate,
    occurrences: List<Occurrence>,
    isToday: Boolean,
    now: LocalDateTime,
    use24h: Boolean,
    draftSlot: LocalDateTime?,
    onSlotTap: (LocalDateTime) -> Unit,
    onCreateAt: (LocalDateTime) -> Unit,
    onSelectStart: () -> Unit,
    onCreateRange: (LocalDateTime, LocalDateTime) -> Unit,
    defaultMinutes: Int,
    onOpenEvent: (Occurrence) -> Unit,
    pageDates: ClosedRange<LocalDate>,
    drag: EventDrag?,
    onPickUp: (EventDrag) -> Unit,
    onDrop: (EventDrag) -> Unit,
    onCancelDrag: (EventDrag) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Press and hold, then drag, to pick a stretch of time in 15-minute steps.
    var selection by remember { mutableStateOf<IntRange?>(null) }
    val haptics = LocalHapticFeedback.current
    val placed = remember(occurrences, date) { layoutDay(occurrences, date) }
    val currentPlaced by rememberUpdatedState(placed)
    val currentDefaultMinutes by rememberUpdatedState(defaultMinutes)
    val currentDraftSlot by rememberUpdatedState(draftSlot)
    val currentPageDates by rememberUpdatedState(pageDates)
    val currentOnPickUp by rememberUpdatedState(onPickUp)
    val currentOnDrop by rememberUpdatedState(onDrop)
    val currentOnCancelDrag by rememberUpdatedState(onCancelDrag)
    BoxWithConstraints(
        modifier
            .pointerInput(date) {
                detectTapGestures { offset ->
                    val hour = (offset.y / HourHeight.toPx()).toInt().coerceIn(0, 23)
                    onSlotTap(date.atTime(hour, 0))
                }
            }
            .pointerInput(date) {
                fun minuteAt(y: Float) = (y / HourHeight.toPx() * 60).toInt().coerceIn(0, 24 * 60 - 1)
                val lastSlot = 24 * 60 / SELECT_STEP - 1
                var anchor = 0
                var dragged = false
                var moving: EventDrag? = null
                // Short blocks catch a hold anywhere in a touch-target-tall band around them.
                val reach = (48.dp.toPx() / HourHeight.toPx() * 60).toInt()
                detectDragGesturesAfterLongPress(
                    onDragStart = { offset ->
                        val minute = minuteAt(offset.y)
                        // The tapped "New event" box is tapped, not held.
                        val onDraft = currentDraftSlot?.let { minute / 60 == it.hour } == true
                        if (onDraft) return@detectDragGesturesAfterLongPress
                        // Holding an event picks it up; holding empty time starts a selection.
                        val picked = currentPlaced.pickAt(offset.x, size.width.toFloat(), minute, reach)
                        if (picked != null) {
                            moving = EventDrag(picked.occurrence, date, offset.y).also(currentOnPickUp)
                            onSelectStart()
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            return@detectDragGesturesAfterLongPress
                        }
                        anchor = minute / SELECT_STEP
                        dragged = false
                        // Until you drag, the selection is the usual event length.
                        val slots = (currentDefaultMinutes / SELECT_STEP).coerceAtLeast(1)
                        selection = anchor..minOf(anchor + slots - 1, lastSlot)
                        onSelectStart()
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDrag = { change, _ ->
                        moving?.let { m ->
                            change.consume()
                            // A stationary hold near an edge must not start scrolling the calendar.
                            if (kotlin.math.abs(change.position.y - m.grabY) > viewConfiguration.touchSlop) m.hasMoved = true
                            val column = floor(change.position.x / size.width).toLong()
                            val pageDates = currentPageDates
                            m.toDate = date.plusDays(column).coerceIn(pageDates.start, pageDates.endInclusive)
                            m.y = change.position.y.coerceIn(0f, size.height.toFloat())
                            return@detectDragGesturesAfterLongPress
                        }
                        if (selection == null) return@detectDragGesturesAfterLongPress
                        change.consume()
                        val slot = minuteAt(change.position.y) / SELECT_STEP
                        dragged = dragged || slot != anchor
                        if (dragged) selection = minOf(anchor, slot)..maxOf(anchor, slot)
                    },
                    onDragEnd = {
                        moving?.let { m ->
                            moving = null
                            currentOnDrop(m)
                            return@detectDragGesturesAfterLongPress
                        }
                        selection?.let { slots ->
                            val day = date.atStartOfDay()
                            onCreateRange(day.plusMinutes(slots.first * SELECT_STEP.toLong()), day.plusMinutes((slots.last + 1) * SELECT_STEP.toLong()))
                        }
                        selection = null
                    },
                    onDragCancel = {
                        moving?.let(currentOnCancelDrag)
                        moving = null
                        selection = null
                    },
                )
            },
    ) {
        // The now line runs under the events so it never strikes through a title; its dot stays on top.
        val nowY = minutesToDp(now.hour * 60 + now.minute)
        if (isToday) {
            Box(
                Modifier
                    .offset(y = nowY - 1.dp)
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
        placed.forEach { p ->
            val columnWidth = maxWidth / p.columns
            val height = minutesToDp(p.endMin - p.startMin)
            val compact = columnWidth < 64.dp
            val start = p.occurrence.start.toLocalTime()
            GridEventBlock(
                occurrence = p.occurrence,
                timeText = if (compact) Fmt.time(start, use24h) else Fmt.timeRange(start, p.occurrence.end.toLocalTime(), use24h),
                height = height,
                now = now,
                // Letting go of a held event without moving it doesn't open it.
                onClick = { if (drag == null) onOpenEvent(p.occurrence) },
                compact = compact,
                modifier = Modifier
                    .offset(x = columnWidth * p.column, y = minutesToDp(p.startMin))
                    .width(columnWidth * p.span)
                    .height(height)
                    .padding(start = 1.dp, end = 2.dp, bottom = 1.dp)
                    // A held event leaves a faint copy where it was.
                    .alpha(if (drag?.occurrence?.key == p.occurrence.key) 0.35f else 1f),
            )
        }

        // A tapped hour pops in, glides to the next hour tapped, and fades once it's used or dismissed.
        val lastSlot = rememberLastNonNull(draftSlot)
        // Qualified because the enclosing row's scoped overload isn't allowed here.
        androidx.compose.animation.AnimatedVisibility(
            visible = draftSlot != null,
            enter = fadeIn(Motion.enter(Motion.SHORT)),
            exit = fadeOut(Motion.exit()),
        ) {
            val slot = lastSlot ?: return@AnimatedVisibility
            // Read while placing, so gliding doesn't recompose the slot every frame.
            val top = animateDpAsState(minutesToDp(slot.hour * 60), Motion.move(), label = "draft slot")
            val narrow = maxWidth < 96.dp
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = if (narrow) Arrangement.Center else Arrangement.Start,
                modifier = Modifier
                    .offset { IntOffset(0, top.value.roundToPx()) }
                    .animateEnterExit(
                        enter = scaleIn(Motion.enter(), initialScale = 0.9f),
                        exit = scaleOut(Motion.exit(), targetScale = 0.95f),
                    )
                    .fillMaxWidth()
                    .height(HourHeight)
                    .padding(horizontal = 2.dp, vertical = 1.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                    .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp))
                    .clickable { onCreateAt(slot) }
                    .padding(4.dp),
            ) {
                Icon(Icons.Default.Add, contentDescription = "New event", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                if (!narrow) {
                    Text(
                        "New event",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 2.dp, top = 1.dp),
                    )
                }
            }
        }

        selection?.let { slots ->
            val startMin = slots.first * SELECT_STEP
            val endMin = (slots.last + 1) * SELECT_STEP
            // Narrow week columns and short stretches have no room for the times; the box shows it.
            val labelHeight = with(LocalDensity.current) { MaterialTheme.typography.labelMedium.lineHeight.toDp() } + 6.dp
            val showTimes = maxWidth >= 96.dp && minutesToDp(endMin - startMin) >= labelHeight
            Box(
                Modifier
                    .offset(y = minutesToDp(startMin))
                    .fillMaxWidth()
                    .height(minutesToDp(endMin - startMin))
                    .padding(horizontal = 2.dp, vertical = 1.dp)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), RoundedCornerShape(6.dp))
                    .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp))
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            ) {
                if (!showTimes) return@Box
                val midnight = LocalTime.MIDNIGHT
                Text(
                    Fmt.timeRange(midnight.plusMinutes(startMin.toLong()), midnight.plusMinutes(endMin.toLong()), use24h),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }

        if (isToday) {
            Box(
                Modifier
                    .offset(x = (-5).dp, y = nowY - 5.dp)
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

private fun minutesToDp(minutes: Int): Dp = HourHeight * (minutes / 60f)
