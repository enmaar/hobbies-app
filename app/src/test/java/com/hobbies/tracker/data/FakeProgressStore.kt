package com.hobbies.tracker.data

/**
 * B04a: an in-memory [ProgressStore] with real transaction semantics (everything a failed transaction wrote is put
 * back) and switches to make a write fail, so atomicity can be tested without a phone. Log ids are given like the
 * phone's Repository since P4-06: [Ids.phoneNext] from the phone's floor ([seq], never lowered) and the highest
 * phone-band id, so a large id pulled from the web never moves new numbers into the web band.
 */
class FakeProgressStore(items: List<Item> = emptyList(), logs: List<LogEntry> = emptyList()) : ProgressStore {
    val items = LinkedHashMap<Long, Item>().apply { items.forEach { put(it.id, it) } }
    val logs = LinkedHashMap<Long, LogEntry>().apply { logs.forEach { put(it.id, it) } }
    private var seq = (logs.filter { it.id < Ids.PHONE_END }.maxOfOrNull { it.id } ?: 0L)
    var failOnInsertLog = false
    var failOnUpdate = false
    var failOnDeleteLog = false
    /** B04b: operation records and the outbox, rolled back with everything else. */
    val ops = LinkedHashMap<String, OpRecord>()
    val outbox = mutableListOf<OutboxEntry>()
    var outboxOn = true
    private var outSeq = 0L
    var transactions = 0
    private var depth = 0

    override suspend fun <T> transaction(block: suspend () -> T): T {
        val i = LinkedHashMap(items); val l = LinkedHashMap(logs); val s = seq
        val o = LinkedHashMap(ops); val ob = outbox.toList(); val os = outSeq
        depth++
        try {
            val r = block()
            transactions++
            return r
        } catch (e: Throwable) {
            items.clear(); items.putAll(i); logs.clear(); logs.putAll(l); seq = s
            ops.clear(); ops.putAll(o); outbox.clear(); outbox.addAll(ob); outSeq = os
            throw e
        } finally { depth-- }
    }

    private fun inTx() { check(depth > 0) { "write outside a transaction" } }
    override suspend fun item(id: Long) = items[id]
    override suspend fun update(item: Item) { inTx(); if (failOnUpdate) throw IllegalStateException("injected: update"); items[item.id] = item }
    override suspend fun insertLog(log: LogEntry): Long {
        inTx()
        if (failOnInsertLog) throw IllegalStateException("injected: insert log")
        if (log.opId != null && logs.values.any { it.opId == log.opId }) throw IllegalStateException("UNIQUE constraint failed: logs.opId")
        seq = Ids.phoneNext(seq, null, logs.keys.filter { it < Ids.PHONE_END }.maxOrNull()) ?: throw IllegalStateException("no phone number left")
        logs[seq] = log.copy(id = seq)
        return seq
    }
    override suspend fun logExists(id: Long) = logs.containsKey(id)
    override suspend fun deleteLog(id: Long) { inTx(); if (failOnDeleteLog) throw IllegalStateException("injected: delete log"); logs.remove(id) }

    override suspend fun log(id: Long) = logs[id]
    override suspend fun findOp(opId: String) = ops[opId]
    override suspend fun saveOp(r: OpRecord) { inTx(); ops.putIfAbsent(r.opId, r) }
    override suspend fun enqueue(e: OutboxEntry) { inTx(); if (outboxOn) outbox += e.copy(seq = ++outSeq) }
    override suspend fun cancelQueuedPlus(logId: Long): Boolean { inTx(); return outbox.removeAll { it.kind == "PLUS" && it.logId == logId } }

    override suspend fun pickAndQueue(moment: Moment) = items.values.filter { it.moment == moment && (it.status == Status.ACTIVE || it.status == Status.UP_NEXT) }

    /** B04b: like raising the phone's number floor (D43 block): new logs get ids from [next] on. */
    fun reserve(next: Long) { seq = maxOf(seq, next - 1) }

    /** Like an app version before P4-06 (or a fresh install): no floor of its own, only the numbers in the save. */
    fun forgetFloor() { seq = logs.keys.filter { it < Ids.PHONE_END }.maxOrNull() ?: 0L }

    /** Like importing rows from the web or a backup: kept with their own ids. */
    fun import(l: LogEntry) { logs[l.id] = l }
}
