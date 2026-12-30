package dev.lmnaide.calendar.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lmnaide.calendar.domain.EventIndex
import dev.lmnaide.calendar.ui.common.EventBar
import dev.lmnaide.calendar.ui.common.Fmt
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val DateHeaderHeight = 32.dp
private val ChipHeight = 18.dp
private val ChipSpacing = 2.dp
private val CellGap = 2.dp
private val CellCorner = 8.dp
private const val MONTH_WEEKS = 6

@Composable
fun MonthView(
    selectedDate: LocalDate,
    weekStart: DayOfWeek,
    index: EventIndex,
    now: LocalDateTime,
    onSelectDate: (LocalDate) -> Unit,
    onVisibleRange: (ClosedRange<LocalDate>) -> Unit,
    onOpenDay: (LocalDate) -> Unit,
) {
    val today = now.toLocalDate()
    val pagerState = rememberPagerState(initialPage = MonthPaging.pageOf(selectedDate)) { PAGE_COUNT }
    PagerDateSync(pagerState, selectedDate, today, MonthPaging::pageOf, MonthPaging::rangeOf, onSelectDate, onVisibleRange)

    Column(Modifier.fillMaxSize().padding(horizontal = CellGap)) {
        WeekdayHeader(weekStart, fullAbbrev = true, highlightDay = today.dayOfWeek)
        HorizontalPager(
            state = pagerState,
            key = { it },
            modifier = Modifier.weight(1f),
        ) { page ->
            MonthPage(MonthPaging.monthOf(page), weekStart, index, today, now, onOpenDay)
        }
    }
}

@Composable
internal fun WeekdayHeader(
    weekStart: DayOfWeek,
    modifier: Modifier = Modifier,
    fullAbbrev: Boolean = false,
    highlightDay: DayOfWeek? = null,
) {
    Row(modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        for (i in 0L until 7L) {
            val day = weekStart.plus(i)
            val label = Fmt.weekdayShort(day)
            val highlighted = highlightDay == day
            Text(
                if (fullAbbrev) label else label.take(1),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
                color = if (highlighted) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MonthPage(
    month: YearMonth,
    weekStart: DayOfWeek,
    index: EventIndex,
    today: LocalDate,
    now: LocalDateTime,
    onOpenDay: (LocalDate) -> Unit,
) {
    val firstCell = month.atDay(1).with(TemporalAdjusters.previousOrSame(weekStart))
    val lanesByWeek by produceState(
        initialValue = List(MONTH_WEEKS) { emptyList<LaneItem>() },
        index, month, weekStart,
    ) {
        value = withContext(Dispatchers.Default) {
            val all = index.occurrences(firstCell, firstCell.plusWeeks(MONTH_WEEKS.toLong()).minusDays(1))
            List(MONTH_WEEKS) { week -> assignLanes(all, firstCell.plusWeeks(week.toLong()), 7) }
        }
    }
    Column(Modifier.fillMaxSize()) {
        for (week in 0 until MONTH_WEEKS) {
            WeekRow(
                firstDay = firstCell.plusWeeks(week.toLong()),
                month = month,
                items = lanesByWeek[week],
                today = today,
                now = now,
                onOpenDay = onOpenDay,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun WeekRow(
    firstDay: LocalDate,
    month: YearMonth,
    items: List<LaneItem>,
    today: LocalDate,
    now: LocalDateTime,
    onOpenDay: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val cellShape = RoundedCornerShape(CellCorner)
    val sameSurface = colors.surfaceContainerLow == colors.surface
    val borderColor = colors.outlineVariant.copy(alpha = 0.35f)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columnWidth = maxWidth / 7
        val maxLanes = ((maxHeight - DateHeaderHeight - CellGap) / (ChipHeight + ChipSpacing)).toInt().coerceAtLeast(1)
        val laneCount = (items.maxOfOrNull { it.lane } ?: -1) + 1
        // When everything doesn't fit, the last visible lane becomes a "+N" summary.
        val shownLanes = if (laneCount <= maxLanes) laneCount else maxLanes - 1

        Row(Modifier.fillMaxSize()) {
            for (d in 0L until 7L) {
                val date = firstDay.plusDays(d)
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(CellGap / 2)
                        .clip(cellShape)
                        .background(colors.surfaceContainerLow)
                        .then(if (sameSurface) Modifier.border(0.5.dp, borderColor, cellShape) else Modifier)
                        .clickable { onOpenDay(date) },
                    contentAlignment = Alignment.TopCenter,
                ) {
                    MonthDayNumber(
                        date = date,
                        today = today,
                        dimmed = YearMonth.from(date) != month,
                        modifier = Modifier.padding(top = 5.dp),
                    )
                }
            }
        }

        items.filter { it.lane < shownLanes }.forEach { item ->
            EventBar(
                occurrence = item.occurrence,
                now = now,
                fontSize = 11,
                compactMonth = true,
                modifier = Modifier
                    .offset(x = columnWidth * item.startCol, y = DateHeaderHeight + (ChipHeight + ChipSpacing) * item.lane)
                    .width(columnWidth * (item.endCol - item.startCol + 1))
                    .height(ChipHeight)
                    .padding(horizontal = 2.dp),
            )
        }

        if (shownLanes < laneCount) {
            for (col in 0 until 7) {
                val hidden = items.count { it.lane >= shownLanes && col in it.startCol..it.endCol }
                if (hidden > 0) {
                    Text(
                        "+$hidden",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier
                            .offset(x = columnWidth * col, y = DateHeaderHeight + (ChipHeight + ChipSpacing) * shownLanes)
                            .width(columnWidth)
                            .height(ChipHeight)
                            .padding(start = 5.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MonthDayNumber(
    date: LocalDate,
    today: LocalDate,
    dimmed: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val isToday = date == today
    val content = when {
        isToday -> colors.onPrimary
        dimmed -> colors.onSurfaceVariant.copy(alpha = 0.55f)
        else -> colors.onSurface
    }
    Box(
        modifier
            .widthIn(min = 34.dp)
            .height(21.dp)
            .clip(RoundedCornerShape(50))
            .background(if (isToday) colors.primary else Color.Transparent),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            date.dayOfMonth.toString(),
            fontSize = 12.sp,
            fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Medium,
            fontFamily = MaterialTheme.typography.bodyLarge.fontFamily,
            color = content,
        )
    }
}
