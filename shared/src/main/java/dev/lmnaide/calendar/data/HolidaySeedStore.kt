package dev.lmnaide.calendar.data

/** Remembers whether the built-in holidays calendar was seeded and recolored. */
interface HolidaySeedStore {
    var holidaysSeeded: Boolean
    var holidaysRecolored: Boolean
}
