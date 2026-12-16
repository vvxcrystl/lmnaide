package dev.lmnaide.calendar.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import dev.lmnaide.calendar.MainActivity
import dev.lmnaide.calendar.R
import dev.lmnaide.calendar.container
import dev.lmnaide.calendar.data.Importance
import androidx.compose.ui.graphics.toArgb
import dev.lmnaide.calendar.ui.theme.AppTheme
import dev.lmnaide.calendar.domain.EventIndex
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.domain.RecurrenceExpander
import dev.lmnaide.calendar.ui.common.Fmt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class AgendaWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) { refreshBroadcast(context) }
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) { refreshBroadcast(context) }
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action in listOf(Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)) refreshBroadcast(context)
    }
    private fun refreshBroadcast(context: Context) {
        val pending = goAsync()
        refresh(context) { pending.finish() }
    }
    companion object {
        fun refresh(context: Context, onFinished: () -> Unit = {}) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, AgendaWidgetProvider::class.java))
            if (ids.isEmpty()) { onFinished(); return }
            context.container.appScope.launch {
                try {
                val rows = loadRows(context)
                ids.forEach { id ->
                    val views = RemoteViews(context.packageName, R.layout.widget_agenda)
                    val palette = widgetPalette(context)
                    views.setInt(android.R.id.background, "setBackgroundResource", R.drawable.widget_background)
                    views.setTextColor(R.id.widget_month, palette.foreground)
                    views.setTextColor(R.id.widget_empty, palette.secondary)
                    // Soften where the list is cut off at the bottom, in the widget's own background color.
                    views.setInt(R.id.widget_fade, "setColorFilter", palette.background)
                    views.setInt(R.id.widget_add, "setBackgroundResource", R.drawable.widget_today)
                    views.setInt(R.id.widget_add, "setColorFilter", palette.addForeground)
                    applyBackground(context, views, android.R.id.background, palette.background, "background")
                    applyBackground(context, views, R.id.widget_add, palette.addBackground, "add")
                    views.setTextViewText(R.id.widget_month, LocalDate.now().format(DateTimeFormatter.ofPattern("MMMM")))
                    val open = Intent(context, MainActivity::class.java)
                    views.setOnClickPendingIntent(R.id.widget_month, PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                    views.setOnClickPendingIntent(R.id.widget_add, PendingIntent.getActivity(context, 1, Intent(context, WidgetQuickAddActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                    views.setPendingIntentTemplate(R.id.widget_list, PendingIntent.getActivity(context, 2, open, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                    if (Build.VERSION.SDK_INT >= 31) {
                        val items = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(false).setViewTypeCount(1)
                        rows.forEachIndexed { index, row -> items.addItem(index.toLong(), rowView(context, row)) }
                        views.setRemoteAdapter(R.id.widget_list, items.build())
                    } else {
                        views.setRemoteAdapter(R.id.widget_list, Intent(context, AgendaWidgetService::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).setData(android.net.Uri.parse("agenda://$id")))
                    }
                    views.setEmptyView(R.id.widget_list, R.id.widget_empty)
                    manager.updateAppWidget(id, views)
                    if (Build.VERSION.SDK_INT < 31) manager.notifyAppWidgetViewDataChanged(id, R.id.widget_list)
                }
                } finally { onFinished() }
            }
        }
    }
}

/** Use the same color roles as the app for every widget surface. */
private data class WidgetPalette(
    val background: Int,
    val foreground: Int,
    val secondary: Int,
    val addBackground: Int,
    val addForeground: Int,
    val todayBackground: Int,
    val todayForeground: Int,
    val taskSliceBackground: Int,
)

private fun widgetPalette(context: Context): WidgetPalette {
    val settings = context.container.settings.settings.value
    val dark = settings.appTheme.isDark(settings.themeMode,
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
    val colors = settings.appTheme.colorScheme(dark, context)
    return WidgetPalette(
        colors.surfaceContainer.toArgb(), colors.onSurface.toArgb(), colors.onSurfaceVariant.toArgb(),
        colors.primaryContainer.toArgb(), colors.onPrimaryContainer.toArgb(),
        colors.primary.toArgb(), colors.onPrimary.toArgb(),
        colors.surfaceContainerHigh.toArgb(),
    )
}

private fun applyBackground(context: Context, views: RemoteViews, id: Int, color: Int, role: String) {
    if (Build.VERSION.SDK_INT >= 31) {
        views.setColorStateList(id, "setBackgroundTintList", ColorStateList.valueOf(color))
    } else {
        // Background tint actions require Android 12. Older launchers use matching rounded resources.
        val settings = context.container.settings.settings.value
        val theme = settings.appTheme.takeIf { it.isAvailable } ?: AppTheme.MATERIAL_YOU
        val dark = theme.isDark(settings.themeMode,
            context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
        val index = when (role) {
            "background" -> 0
            "add" -> 1
            else -> 2
        }
        val resource = widgetThemeResources.getValue(theme to dark)[index]
        views.setInt(id, "setBackgroundResource", resource)
    }
}

internal sealed interface AgendaRow {
    val date: LocalDate
    val showDate: Boolean

    data class Event(override val date: LocalDate, override val showDate: Boolean, val occurrence: Occurrence) : AgendaRow
    data class HighTask(override val date: LocalDate, override val showDate: Boolean, val occurrence: Occurrence) : AgendaRow
    data class PendingTasks(override val date: LocalDate, override val showDate: Boolean, val count: Int) : AgendaRow
    data class EmptyToday(override val date: LocalDate) : AgendaRow {
        override val showDate: Boolean = true
    }
}

internal fun buildAgendaRows(occurrences: List<Occurrence>, today: LocalDate, limit: Int = 100): List<AgendaRow> {
    val byDay = occurrences
        .sortedWith(compareBy<Occurrence> { maxOf(today, it.startDate) }.then(EventIndex.OccurrenceOrder))
        .groupBy { maxOf(today, it.startDate) }
    val rows = mutableListOf<AgendaRow>()
    if (today !in byDay) {
        rows += AgendaRow.EmptyToday(today)
    }
    for ((date, dayItems) in byDay) {
        if (rows.size >= limit) break
        var first = true
        val (tasks, events) = dayItems.partition { it.isTask }
        val (highTasks, otherTasks) = tasks.partition { it.event.importance == Importance.HIGH }
        for (task in highTasks) {
            if (rows.size >= limit) break
            rows += AgendaRow.HighTask(date, first, task)
            first = false
        }
        if (otherTasks.isNotEmpty() && rows.size < limit) {
            rows += AgendaRow.PendingTasks(date, first, otherTasks.size)
            first = false
        }
        for (event in events) {
            if (rows.size >= limit) break
            rows += AgendaRow.Event(date, first, event)
            first = false
        }
    }
    return rows
}

internal suspend fun loadRows(context: Context): List<AgendaRow> {
    val today = LocalDate.now()
    val calendars = context.container.repository.calendars.first().filter { it.visible }.associateBy { it.id }
    val settings = context.container.settings.settings.value
    val occurrences = context.container.repository.getAllEvents().flatMap { event ->
        val calendar = calendars[event.calendarId] ?: return@flatMap emptyList()
        RecurrenceExpander.expand(event, event.displayColor(calendar.color), calendar.name, today, today.plusDays(30))
    }.filter { !it.completed && (!it.isTask || settings.showTasks) && (it.allDay || it.end >= LocalDateTime.now() || it.isTask) }
    return buildAgendaRows(occurrences, today)
}

private fun applyCardColor(views: RemoteViews, color: Int) {
    // Tint a rounded drawable instead of tinting the rectangular layout background.
    views.setInt(R.id.widget_card, "setBackgroundResource", R.drawable.widget_card)
    if (Build.VERSION.SDK_INT >= 31) views.setColorStateList(R.id.widget_card, "setBackgroundTintList", ColorStateList.valueOf(color))
    else views.setInt(R.id.widget_card, "setBackgroundResource", when (color) {
        0xFFD50000.toInt() -> R.drawable.widget_color_tomato
        0xFFE67C73.toInt() -> R.drawable.widget_color_flamingo
        0xFFF4511E.toInt() -> R.drawable.widget_color_tangerine
        0xFFF6BF26.toInt() -> R.drawable.widget_color_banana
        0xFF33B679.toInt() -> R.drawable.widget_color_sage
        0xFF0B8043.toInt() -> R.drawable.widget_color_basil
        0xFF039BE5.toInt() -> R.drawable.widget_color_peacock
        0xFF3F51B5.toInt() -> R.drawable.widget_color_blueberry
        0xFF7986CB.toInt() -> R.drawable.widget_color_lavender
        0xFF8E24AA.toInt() -> R.drawable.widget_color_grape
        0xFF616161.toInt() -> R.drawable.widget_color_graphite
        Importance.LOW.argb -> R.drawable.widget_color_importance_low
        Importance.MEDIUM.argb -> R.drawable.widget_color_importance_medium
        Importance.HIGH.argb -> R.drawable.widget_color_importance_high
        else -> R.drawable.widget_color_peacock
    })
}

internal fun rowView(context: Context, row: AgendaRow): RemoteViews {
    val views = RemoteViews(context.packageName, R.layout.widget_agenda_row)
    val palette = widgetPalette(context)
    val today = row.date == LocalDate.now()
    views.setTextViewText(R.id.widget_date, if (!row.showDate) "" else row.date.format(DateTimeFormatter.ofPattern(if (today) "EEEEE\nd" else "EEE\nd")))
    views.setInt(R.id.widget_date, "setBackgroundResource", if (today && row.showDate) R.drawable.widget_today else 0)
    views.setTextColor(R.id.widget_date, if (today) palette.todayForeground else palette.foreground)
    if (today && row.showDate) applyBackground(context, views, R.id.widget_date, palette.todayBackground, "today")

    val density = context.resources.displayMetrics.density
    val padX = (10 * density).toInt()
    val compactPadY = (8 * density).toInt()
    val fullPadY = (7 * density).toInt()

    when (row) {
        is AgendaRow.EmptyToday -> {
            views.setInt(R.id.widget_card, "setBackgroundResource", 0)
            views.setViewPadding(R.id.widget_card, padX, compactPadY, padX, compactPadY)
            views.setViewVisibility(R.id.widget_importance, View.GONE)
            views.setViewVisibility(R.id.widget_task, View.GONE)
            views.setViewVisibility(R.id.widget_time, View.GONE)
            views.setTextViewText(R.id.widget_title, "Nothing planned for today")
            views.setTextColor(R.id.widget_title, palette.secondary)
            views.setOnClickFillInIntent(R.id.widget_row, Intent())
        }
        is AgendaRow.PendingTasks -> {
            views.setInt(R.id.widget_card, "setBackgroundResource", R.drawable.widget_card)
            if (Build.VERSION.SDK_INT >= 31) {
                views.setColorStateList(R.id.widget_card, "setBackgroundTintList", ColorStateList.valueOf(palette.taskSliceBackground))
            }
            views.setViewPadding(R.id.widget_card, padX, compactPadY, padX, compactPadY)
            views.setViewVisibility(R.id.widget_importance, View.GONE)
            views.setViewVisibility(R.id.widget_task, View.VISIBLE)
            views.setInt(R.id.widget_task, "setColorFilter", palette.todayBackground)
            views.setViewVisibility(R.id.widget_time, View.GONE)
            val label = if (row.count == 1) "1 pending task" else "${row.count} pending tasks"
            views.setTextViewText(R.id.widget_title, label)
            views.setTextColor(R.id.widget_title, palette.foreground)
            views.setOnClickFillInIntent(R.id.widget_row, MainActivity.tasksIntent(context))
        }
        is AgendaRow.HighTask -> {
            val occurrence = row.occurrence
            val color = occurrence.color
            applyCardColor(views, color)
            views.setViewPadding(R.id.widget_card, padX, compactPadY, padX, compactPadY)
            val luminance = Color.red(color) * 0.299 + Color.green(color) * 0.587 + Color.blue(color) * 0.114
            val text = if (luminance > 160) Color.BLACK else Color.WHITE
            views.setViewVisibility(R.id.widget_task, View.VISIBLE)
            views.setInt(R.id.widget_task, "setColorFilter", text)
            views.setViewVisibility(R.id.widget_importance, View.VISIBLE)
            views.setImageViewResource(R.id.widget_importance, R.drawable.widget_importance_high)
            views.setContentDescription(R.id.widget_importance, "${Importance.HIGH.label} importance")
            views.setViewVisibility(R.id.widget_time, View.GONE)
            val use24h = context.container.settings.settings.value.use24Hour
            val baseTitle = occurrence.event.title.ifBlank { "(No title)" }
            val title = if (occurrence.allDay) baseTitle else "$baseTitle · ${Fmt.time(occurrence.start.toLocalTime(), use24h)}"
            views.setTextViewText(R.id.widget_title, title)
            views.setTextColor(R.id.widget_title, text)
            views.setOnClickFillInIntent(R.id.widget_row, MainActivity.eventIntent(context, occurrence.event.id, occurrence.instanceId))
        }
        is AgendaRow.Event -> {
            val occurrence = row.occurrence
            val color = occurrence.color
            applyCardColor(views, color)
            views.setViewPadding(R.id.widget_card, padX, fullPadY, padX, fullPadY)
            val importance = occurrence.event.importance
            views.setViewVisibility(R.id.widget_importance, if (importance == null) View.GONE else View.VISIBLE)
            importance?.let {
                val drawable = when (it) {
                    Importance.LOW -> R.drawable.widget_importance_low
                    Importance.MEDIUM -> R.drawable.widget_importance_medium
                    Importance.HIGH -> R.drawable.widget_importance_high
                }
                views.setImageViewResource(R.id.widget_importance, drawable)
                views.setContentDescription(R.id.widget_importance, "${it.label} importance")
            }
            val luminance = Color.red(color) * 0.299 + Color.green(color) * 0.587 + Color.blue(color) * 0.114
            val text = if (luminance > 160) Color.BLACK else Color.WHITE
            views.setViewVisibility(R.id.widget_task, View.GONE)
            views.setViewVisibility(R.id.widget_time, View.VISIBLE)
            views.setTextViewText(R.id.widget_title, occurrence.event.title.ifBlank { "(No title)" })
            views.setTextColor(R.id.widget_title, text)
            views.setTextColor(R.id.widget_time, text)
            val use24h = context.container.settings.settings.value.use24Hour
            views.setTextViewText(R.id.widget_time, Fmt.occurrenceTime(occurrence, use24h))
            views.setOnClickFillInIntent(R.id.widget_row, MainActivity.eventIntent(context, occurrence.event.id, occurrence.instanceId))
        }
    }
    return views
}

class AgendaWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = object : RemoteViewsFactory {
        private var rows = emptyList<AgendaRow>()
        override fun onCreate() {}
        override fun onDataSetChanged() { rows = runBlocking { loadRows(applicationContext) } }
        override fun onDestroy() { rows = emptyList() }
        override fun getCount() = rows.size
        override fun getViewAt(position: Int) = rows.getOrNull(position)?.let { rowView(applicationContext, it) }
        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount() = 1
        override fun getItemId(position: Int) = position.toLong()
        override fun hasStableIds() = false
    }
}
