package io.github.barksandbytes.workdashboard.sync

import io.github.barksandbytes.leash.sync.RecordType

/** Record types this app syncs through Leash: every collection merges field by field. */
object SyncTypes {
    val ALL: List<RecordType> = listOf("projects", "tasks", "log", "measurements", "settings").map { RecordType.perField(it) }
}
