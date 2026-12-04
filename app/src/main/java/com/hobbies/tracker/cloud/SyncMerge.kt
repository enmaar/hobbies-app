package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry

/**
 * Joins the phone's data with the online profile without dropping anything.
 * - A title or log that exists on only one side is kept.
 * - The same title on both sides: the one used most recently wins (ties go to the phone).
 * - The same log on both sides: the phone's copy is kept (logs don't change after they are made).
 */
object SyncMerge {
    data class Result(val items: List<Item>, val logs: List<LogEntry>)

    fun merge(localItems: List<Item>, localLogs: List<LogEntry>, remoteItems: List<Item>, remoteLogs: List<LogEntry>): Result {
        val items = LinkedHashMap<Long, Item>()
        remoteItems.forEach { items[it.id] = it }
        localItems.forEach { l ->
            val r = items[l.id]
            if (r == null || (l.lastActivityAt ?: 0L) >= (r.lastActivityAt ?: 0L)) items[l.id] = l
        }
        val logs = LinkedHashMap<Long, LogEntry>()
        remoteLogs.forEach { logs[it.id] = it }
        localLogs.forEach { logs[it.id] = it }
        return Result(items.values.toList(), logs.values.toList())
    }
}
