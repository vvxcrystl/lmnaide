package dev.lmnaide.calendar.sync

/** Lets shared cloud sync reach the host application's CloudSync instance. */
interface CloudSyncHost {
    val cloud: CloudSync
}
