package com.hobbies.tracker.data

/**
 * P4-05 closeout round 2 (correction 3): every title update in the library (the app, quick actions, widgets, cloud sync)
 * goes through [ItemDao.update] / [ItemDao.upsert]; [wrap] runs [hook] with the row as it is and as it will be, before
 * it is written. The app uses it so release memory notices a title leaving its list at once, even when it comes back
 * faster than the library observer can see (ReleaseChecker.titleWrite). The hook never blocks a write: a failure in
 * it is reported and the write goes ahead.
 */
object ItemWrites {
    @Volatile var hook: (suspend (old: Item?, new: Item) -> Unit)? = null
    @Volatile var onError: ((Throwable) -> Unit)? = null

    fun wrap(d: ItemDao): ItemDao = object : ItemDao by d {
        override suspend fun update(item: Item) { before(item); d.update(item) }
        override suspend fun upsert(item: Item) { before(item); d.upsert(item) }

        private suspend fun before(n: Item) {
            val h = hook ?: return
            try { h(d.get(n.id), n) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { onError?.invoke(e) }
        }
    }
}
