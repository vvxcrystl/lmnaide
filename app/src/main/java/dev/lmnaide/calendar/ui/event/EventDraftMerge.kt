package dev.lmnaide.calendar.ui.event

import dev.lmnaide.calendar.data.EventEntity

/** Applies only fields changed in the editor over the newest database version. */
internal fun mergeEventDraft(
    latest: EventEntity,
    opened: EditorState,
    draftState: EditorState,
    draft: EventEntity,
): EventEntity {
    val allDayChanged = draftState.allDay != opened.allDay
    val startChanged = allDayChanged || draftState.startDate != opened.startDate || draftState.startTime != opened.startTime
    val endChanged = allDayChanged || draftState.endDate != opened.endDate || draftState.endTime != opened.endTime

    return latest.copy(
        calendarId = if (draftState.calendarId != opened.calendarId) draft.calendarId else latest.calendarId,
        title = if (draftState.title != opened.title) draft.title else latest.title,
        description = if (draftState.description != opened.description) draft.description else latest.description,
        location = if (draftState.location != opened.location) draft.location else latest.location,
        start = if (startChanged) draft.start else latest.start,
        end = if (endChanged) draft.end else latest.end,
        allDay = if (allDayChanged) draft.allDay else latest.allDay,
        color = if (draftState.color != opened.color) draft.color else latest.color,
        recurrence = if (draftState.recurrence != opened.recurrence) draft.recurrence else latest.recurrence,
        recurrenceUntil = if (draftState.recurrenceUntil != opened.recurrenceUntil) draft.recurrenceUntil else latest.recurrenceUntil,
        reminders = if (draftState.reminders != opened.reminders) draft.reminders else latest.reminders,
        kind = if (draftState.kind != opened.kind) draft.kind else latest.kind,
        importance = if (draftState.importance != opened.importance) draft.importance else latest.importance,
        people = if (draftState.people != opened.people) draft.people else latest.people,
        // These fields are not edited here; retain completions and exceptions from the newest row.
        exceptions = latest.exceptions,
        completions = latest.completions,
    )
}
