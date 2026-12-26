package dev.lmnaide.calendar.domain

import dev.lmnaide.calendar.data.Recurrence
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.Month
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** Local, deterministic English event entry. Dates are resolved against the device's local day. */
data class SmartEventDraft(
    val title: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val allDay: Boolean,
    val recurrence: Recurrence,
)

sealed interface SmartEventResult {
    data class Success(val event: SmartEventDraft) : SmartEventResult
    data class NeedsDetails(val message: String) : SmartEventResult
}

object SmartEventParser {
    fun cleanTitle(title: String): String = title
        .replace(Regex("\\band\\s+i\\b", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s+"), " ")
        .trim(' ', ',', '.', '-', '–')

    private val weekdays = buildMap {
        DayOfWeek.entries.forEach { day ->
            val name = day.name.lowercase(Locale.US)
            put(name, day)
            put(name.take(3), day)
        }
    }
    private val months = buildMap {
        Month.entries.forEach { month ->
            val name = month.name.lowercase(Locale.US)
            put(name, month)
            put(name.take(3), month)
        }
        put("sept", Month.SEPTEMBER)
    }
    private val dayNames = weekdays.keys.joinToString("|")
    private val monthNames = months.keys.joinToString("|")
    private const val CLOCK = "(?:noon|midnight|\\d{1,2}(?::\\d{2})?\\s*(?:am|pm)?)"
    private fun regex(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

    /** True when the text reads like a to-do with a deadline, such as "Pay rent by Friday". */
    fun looksLikeTask(input: String): Boolean =
        regex("\\bby\\s+(?:\\d|noon|midnight|today|tomorrow|next\\b|$dayNames|$monthNames)").containsMatchIn(input)

    /**
     * [defaultDate] is used when the text names a time but no date, such as the day open in the
     * calendar; relative words like "tomorrow" are always resolved against [today].
     */
    fun parse(
        input: String,
        today: LocalDate = LocalDate.now(),
        defaultDurationMinutes: Int = 60,
        task: Boolean = false,
        defaultDate: LocalDate = today,
        now: LocalDateTime = today.atTime(LocalTime.now()),
    ): SmartEventResult {
        if (input.isBlank()) return problem("Describe an event, including a date or time.")
        if (input.length > 500) return problem("Keep the event description under 500 characters.")
        if (regex("^(?:please\\s+)?(?:delete|cancel|remove|move|reschedule)\\b").containsMatchIn(input.trim()))
            return problem("Create new events or tasks here. Open an existing item to change it.")
        if (!task && regex("\\bby\\s+(?:\\d|noon|midnight)").containsMatchIn(input))
            return problem("Use “at” for an event start time, or create a Smart Task with a due time.")
        var text = input.trim().replace(Regex("\\s+"), " ")
            .replace(regex("^(?:please\\s+)?(?:add|create|schedule)\\s+(?:an?\\s+)?"), "")
        fun remove(match: MatchResult) { text = text.removeRange(match.range).trim() }
        val allDayMatch = regex("\\ball[- ]day\\b").find(text)
        if (allDayMatch != null) remove(allDayMatch)
        var date: LocalDate? = null
        var recurrence = Recurrence.NONE
        val repeat = regex("\\bevery\\s+(weekday|day|week|month|year|$dayNames)s?\\b|\\b(daily|weekly|monthly|yearly)\\b").find(text)
        if (repeat != null) {
            val rule = repeat.groupValues[1].ifEmpty { repeat.groupValues[2] }.lowercase(Locale.US)
            recurrence = when (rule) {
                "day", "daily" -> Recurrence.DAILY
                "weekday" -> Recurrence.WEEKDAYS
                "month", "monthly" -> Recurrence.MONTHLY
                "year", "yearly" -> Recurrence.YEARLY
                else -> Recurrence.WEEKLY
            }
            weekdays[rule]?.let { date = today.with(TemporalAdjusters.nextOrSame(it)) }
            if (recurrence == Recurrence.WEEKDAYS) {
                date = today
                while (date!!.dayOfWeek in listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)) date = date.plusDays(1)
            }
            remove(repeat)
        }
        var endDate: LocalDate? = null
        // Consume both endpoints before the single-date ambiguity check. Bare ending days
        // inherit the starting month; named months and weekdays resolve against the start.
        val dateAtom = "(?:\\d{4}-\\d{2}-\\d{2}|(?:$monthNames)\\s+\\d{1,2}(?:st|nd|rd|th)?(?:,?\\s+\\d{4})?|(?:next\\s+)?(?:$dayNames)|the day after tomorrow|day after tomorrow|tomorrow|today|\\d{1,2}(?:st|nd|rd|th))"
        val dateRange = regex("\\b(?:from\\s+|on\\s+)?($dateAtom)(?:\\s+(?:at\\s+)?($CLOCK))?\\s*(?:to|[-–])\\s*($dateAtom|\\d{1,2})(?![\\w:])(?:\\s+(?:at\\s+)?($CLOCK)(?![\\w:]))?").find(text)?.takeUnless {
            regex("\\d{1,2}").matches(it.groupValues[3]) &&
                !regex("(?:$monthNames)\\s+.*|\\d{1,2}(?:st|nd|rd|th)").matches(it.groupValues[1])
        }
        if (dateRange != null) {
            if (task) return problem("Use one due date for a task.")
            val first = dateRange.groupValues[1].lowercase(Locale.US)
            val last = dateRange.groupValues[3].lowercase(Locale.US)
            val parsedStart: LocalDate
            val parsedEnd: LocalDate
            try {
                parsedStart = resolveDate(first, today)
                parsedEnd = if (regex("\\d{1,2}(?:st|nd|rd|th)?").matches(last)) {
                    parsedStart.withDayOfMonth(last.takeWhile { it.isDigit() }.toInt())
                } else resolveDate(last, parsedStart, rangeEnd = true, relativeDay = today)
            } catch (_: RuntimeException) {
                return problem("Check the date range. Try “October 23 to October 25”.")
            }
            if (parsedEnd < parsedStart) return problem("The end date must be on or after the start date.")
            if (date != null && date != parsedStart) return problem("Use one start date for this event.")
            date = parsedStart
            endDate = parsedEnd
            val firstTime = dateRange.groupValues[2]
            val lastTime = dateRange.groupValues[4]
            if (firstTime.isNotEmpty() != lastTime.isNotEmpty())
                return problem("Add both a start time and an end time for the date range.")
            text = text.replaceRange(dateRange.range,
                if (firstTime.isEmpty()) "" else " from $firstTime to $lastTime ").trim()
        }
        val datePrefix = if (task) "(?:on|at|by)" else "(?:on|at)"
        val datePattern = regex("\\b(?:$datePrefix\\s+)?(?:the\\s+)?(the day after tomorrow|day after tomorrow|tomorrow|today|in\\s+(?:\\d+|a|an|one)\\s+(?:days?|weeks?)(?![\\w'-])|\\d{4}-\\d{2}-\\d{2}|(?:next\\s+)?(?:$dayNames)|(?:$monthNames)\\s+\\d{1,2}(?:st|nd|rd|th)?(?:,?\\s+\\d{4})?|\\d{1,2}(?:st|nd|rd|th))\\b")
        // A concrete date refines casual relative wording, e.g. "tomorrow on the 23rd".
        val dateMatches = datePattern.findAll(text).toList()
        val explicitDates = dateMatches.filter {
            val raw = it.groupValues[1]
            regex("^(?:\\d|$monthNames)").containsMatchIn(raw)
        }
        if (endDate == null && explicitDates.size == 1) {
            dateMatches.filter { it != explicitDates.single() &&
                it.groupValues[1].lowercase(Locale.US) in listOf("today", "tomorrow", "day after tomorrow", "the day after tomorrow")
            }.sortedByDescending { it.range.first }.forEach(::remove)
        }
        val dateMatch = datePattern.find(text)
        if (dateMatch != null) {
            if (endDate != null) return problem("Use one start date for this event.")
            val raw = dateMatch.groupValues[1].lowercase(Locale.US)
            if (raw.startsWith("in ") && raw.split(" ")[1].toLongOrNull()?.let { it > 36500 } == true)
                return problem("That date is too far away. Use a specific date.")
            if (regex("\\d{1,2}(?:st|nd|rd|th)").matches(raw) && raw.takeWhile { it.isDigit() }.toInt() !in 1..31)
                return problem("Check the day. Use a number from 1 to 31.")
            val parsed = try { resolveDate(raw, today) }
            catch (_: RuntimeException) { return problem("Check the date. Try “October 20” or “2026-10-20”.") }
            if (date != null && date != parsed) return problem("Use one start date for this event.")
            date = parsed
            remove(dateMatch)
            if (datePattern.containsMatchIn(text)) return problem("Use one start date for this event.")
        }
        if (recurrence != Recurrence.NONE && date == null) date = today
        val durationMatch = regex("\\bfor\\s+(\\d+)\\s*(minutes?|mins?|hours?|hrs?)\\b").find(text)
        var duration = defaultDurationMinutes.toLong().coerceIn(1, 1440)
        if (durationMatch != null && task) return problem("Tasks have a due time. Try “by 9pm today”.")
        if (durationMatch != null) {
            val amount = durationMatch.groupValues[1].toLongOrNull() ?: return problem("Check the duration.")
            duration = amount * if (durationMatch.groupValues[2].lowercase(Locale.US).startsWith("h")) 60 else 1
            if (amount !in 1..10080 || duration !in 1..10080) return problem("Use a duration between 1 minute and 7 days.")
            remove(durationMatch)
        }
        val isToday = (date ?: defaultDate) == now.toLocalDate()
        val range = regex("(?<![\\w:])(?:from\\s+|at\\s+)?($CLOCK)\\s*(?:to|[-–])\\s*($CLOCK)(?![\\w:])").find(text)
        var startTime: LocalTime? = null
        var endTime: LocalTime? = null
        if (range != null && task) return problem("Use one due time for a task, for example “by 9pm today”.")
        if (range != null) {
            if (durationMatch != null) return problem("Use either an end time or a duration.")
            val first = range.groupValues[1].trim()
            val last = range.groupValues[2].trim()
            val suffix = regex("(am|pm)$").find(last)?.value?.lowercase(Locale.US)
            startTime = clock(first, suffix) ?: bareHour(first)?.let { likelyTime(it, isToday, now.toLocalTime()) }
                ?: return problem("Check the start time, for example “3 to 5pm”.")
            // A bare end hour is the next one after the start: 9 to 5 means 9am to 5pm.
            endTime = clock(last) ?: bareHour(last)?.let { nextAfter(it, startTime) }
                ?: return problem("Check the end time, or use 24-hour time like “17:00”.")
            // With no am or pm anywhere, prefer the reading that ends the same day: 6 to 2 is a day shift.
            val firstHour = bareHour(first)
            if ((endDate == null || endDate == date) && suffix == null && firstHour in 1..12 && bareHour(last) in 1..12 && endTime < startTime) {
                val flipped = startTime.plusHours(12)
                val flippedEnd = nextAfter(bareHour(last)!!, flipped)
                if (flippedEnd > flipped) { startTime = flipped; endTime = flippedEnd }
            }
            // Shared suffix: 11 to 1pm means 11am to 1pm, rather than an overnight range.
            if ((endDate == null || endDate == date) && suffix != null && !regex("am|pm|noon|midnight").containsMatchIn(first) && first.substringBefore(':').trim().toIntOrNull() in 1..12 && endTime <= startTime) {
                startTime = if (startTime.hour >= 12) startTime.minusHours(12) else startTime.plusHours(12)
            }
            if ((endDate == null || endDate == date) && endTime == startTime) return problem("The start and end times are the same. Add an end time or duration.")
            remove(range)
        } else {
            val timePrefix = if (task) "(?:at|by)" else "at"
            val single = regex("\\b$timePrefix\\s+($CLOCK)(?![\\w:])|(?<![\\w:])((?:\\d{1,2}(?::\\d{2})?\\s*(?:am|pm)|\\d{1,2}:\\d{2}|noon|midnight))(?![\\w:])").find(text)
            if (single != null) {
                val raw = single.groupValues[1].ifEmpty { single.groupValues[2] }
                startTime = clock(raw) ?: bareHour(raw)?.let { likelyTime(it, isToday, now.toLocalTime()) }
                    ?: return problem("Check the time, or use 24-hour time like “15:00”.")
                remove(single)
            }
        }
        val relativeMatch = regex("\\bin\\s+(\\d+|a|an|one)\\s+(minutes?|mins?|hours?|hrs?)(?![\\w'-])").find(text)
        if (relativeMatch != null) {
            if (date != null || startTime != null)
                return problem("Use either a relative time or a specific date and time.")
            val rest = text.substring(relativeMatch.range.last + 1)
            if (regex("^,?\\s+(?:and\\s+)?(?:\\d+|a|an|one)\\s+(?:minutes?|mins?|hours?|hrs?)\\b").containsMatchIn(rest))
                return problem("Use one amount, like “in 90 minutes”.")
            val word = relativeMatch.groupValues[1].lowercase(Locale.US)
            val amount = when (word) {
                "a", "an", "one" -> 1L
                else -> word.toLongOrNull() ?: return problem("That time is too far away. Use a date instead.")
            }
            if (amount < 1) return problem("Check the relative time.")
            val hours = relativeMatch.groupValues[2].lowercase(Locale.US).startsWith("h")
            if (amount > if (hours) 10080 / 60 else 10080) return problem("That time is too far away. Use a date instead.")
            val offset = if (hours) amount * 60 else amount
            val relativeStart = now.plusMinutes(offset).truncatedTo(ChronoUnit.MINUTES)
            date = relativeStart.toLocalDate()
            startTime = relativeStart.toLocalTime()
            remove(relativeMatch)
        }
        if (regex("\\b(?:today|tomorrow|every|daily|weekly|monthly|yearly|next|in\\s+(?:\\d+|(?:a|an|one)\\s+(?:days?|weeks?|minutes?|mins?|hours?|hrs?))(?!['\\w-])|for\\s+\\d+|at\\s+\\d|from\\s+\\d|am|pm|noon|midnight)\\b|\\d+:\\d+|\\d+\\s*(?:am|pm)\\b|\\b\\d{1,2}[/-]\\d{1,2}\\b").containsMatchIn(text)) {
            return problem(if (task) "I couldn't read all the due-date details. Try “Call doctor by 9pm today”."
                else "I couldn't read all the date or time details. Try “Work tomorrow from 3 to 5pm”.")
        }
        if (endDate != null && startTime != null && endTime == null)
            return problem("Add both a start time and an end time for the date range.")
        if (endDate != null && durationMatch != null)
            return problem("Use either an end date or a duration.")
        if (allDayMatch != null && startTime != null) return problem("Use either all-day or a start time.")
        val title = cleanTitle(text)
        if (title.isBlank()) return problem("Add an event title, for example “Work tomorrow at 3pm”.")
        if (date == null && startTime == null) return problem("Add a date or time, for example “tomorrow” or “at 3pm”.")
        if (durationMatch != null && startTime == null) return problem("Add a start time for the duration.")
        val start = (date ?: defaultDate).atTime(startTime ?: LocalTime.MIDNIGHT)
        val end = when {
            startTime == null -> (endDate ?: start.toLocalDate()).plusDays(1).atStartOfDay()
            task -> start
            endTime == null -> start.plusMinutes(duration)
            endDate != null -> endDate.atTime(endTime)
            else -> start.toLocalDate().atTime(endTime).let { if (it < start) it.plusDays(1) else it }
        }
        if (end <= start && !task) return problem("The end must be after the start of the event.")
        return SmartEventResult.Success(SmartEventDraft(title, start, end, startTime == null, recurrence))
    }

    /** Resolve range ends relative to their start, including week/year rollover. */
    private fun resolveDate(
        raw: String, reference: LocalDate, rangeEnd: Boolean = false, relativeDay: LocalDate = reference,
    ): LocalDate = when {
        raw.endsWith("day after tomorrow") -> relativeDay.plusDays(2)
        raw == "tomorrow" -> relativeDay.plusDays(1)
        raw == "today" -> relativeDay
        raw.startsWith("in ") -> {
            val word = raw.split(" ")[1]
            val amount = when (word) {
                "a", "an", "one" -> 1L
                else -> word.toLong()
            }
            require(amount <= 36500)
            if (raw.contains("week")) reference.plusWeeks(amount) else reference.plusDays(amount)
        }
        regex("\\d{4}-\\d{2}-\\d{2}").matches(raw) -> LocalDate.parse(raw)
        regex("\\d{1,2}(?:st|nd|rd|th)").matches(raw) -> {
            val day = raw.takeWhile { it.isDigit() }.toInt()
            require(day in 1..31)
            var month = java.time.YearMonth.from(reference)
            while (day > month.lengthOfMonth() || month.atDay(day).isBefore(reference)) month = month.plusMonths(1)
            month.atDay(day)
        }
        weekdays.containsKey(raw.removePrefix("next ")) -> {
            val weekday = weekdays.getValue(raw.removePrefix("next "))
            reference.with(if (rangeEnd && !raw.startsWith("next ")) TemporalAdjusters.nextOrSame(weekday)
                else TemporalAdjusters.next(weekday))
        }
        else -> {
            val parts = raw.replace(",", "").replace(regex("(\\d)(st|nd|rd|th)\\b"), "$1").split(" ")
            val month = months.getValue(parts[0])
            val year = parts.getOrNull(2)?.toInt() ?: reference.year
            val day = parts[1].toInt()
            if (parts.size > 2 || (rangeEnd && month == reference.month)) LocalDate.of(year, month, day) else {
                val md = java.time.MonthDay.of(month, day)
                var candidateYear = year
                while (!md.isValidYear(candidateYear) || md.atYear(candidateYear).isBefore(reference)) candidateYear++
                md.atYear(candidateYear)
            }
        }
    }

    private fun clock(raw: String, inheritedSuffix: String? = null): LocalTime? {
        val text = raw.lowercase(Locale.US).replace(" ", "")
        if (text == "noon") return LocalTime.NOON
        if (text == "midnight") return LocalTime.MIDNIGHT
        val match = Regex("(\\d{1,2})(?::(\\d{2}))?(am|pm)?").matchEntire(text) ?: return null
        var hour = match.groupValues[1].toInt()
        val minute = match.groupValues[2].ifEmpty { "0" }.toInt()
        val suffix = match.groupValues[3].ifEmpty { if (hour in 1..12) inheritedSuffix.orEmpty() else "" }
        if (minute !in 0..59) return null
        if (suffix.isNotEmpty()) {
            if (hour !in 1..12) return null
            hour = hour % 12 + if (suffix == "pm") 12 else 0
        } else if (match.groupValues[2].isEmpty() || hour !in 0..23) return null
        return LocalTime.of(hour, minute)
    }

    private fun bareHour(raw: String): Int? = raw.trim().toIntOrNull()?.takeIf { it in 0..23 }

    /**
     * Guesses am or pm for a bare hour the way people usually mean it: 7 to 11 are mornings
     * (or evenings when scheduling for today in the afternoon), 12 is noon, and 1 to 6 are
     * afternoons. Hours past 12 are already 24-hour times.
     */
    private fun likelyTime(hour: Int, isToday: Boolean, now: LocalTime): LocalTime = when {
        hour in 1..6 -> LocalTime.of(hour + 12, 0)
        hour in 7..11 && isToday && now.hour >= 12 -> LocalTime.of(hour + 12, 0)
        else -> LocalTime.of(hour, 0)
    }

    /** The first time after [start] with this hour on the clock face, wrapping past midnight if needed. */
    private fun nextAfter(hour: Int, start: LocalTime): LocalTime {
        if (hour !in 1..12) return LocalTime.of(hour, 0)
        val am = LocalTime.of(hour % 12, 0)
        val pm = am.plusHours(12)
        return listOf(am, pm).firstOrNull { it > start } ?: am
    }

    private fun problem(message: String) = SmartEventResult.NeedsDetails(message)
}
