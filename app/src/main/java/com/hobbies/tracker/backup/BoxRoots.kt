package com.hobbies.tracker.backup

/**
 * P4-12b closeout F02: the private box copies the game backups in the backup folder point to. Every `.json` file in the
 * folder is read (whatever its name, so a renamed backup counts too); a file that isn't a backup simply names nothing.
 * Null when they can't all be established (the listing is incomplete or a file can't be read): then nothing is pruned.
 */
object BoxRoots {
    fun inFolder(folder: DocStore?): Set<String>? {
        if (folder == null) return emptySet()
        val docs = runCatching { folder.listComplete() }.getOrNull() ?: return null
        val names = mutableSetOf<String>()
        // A file bigger than any backup can be is not a backup (it can never hold a root), so it doesn't stop pruning.
        for (d in docs.filter { it.name.endsWith(".json") && it.size <= BackupFormat.MAX_BYTES }) {
            val bytes = try { folder.readBytes(d.id, BackupFormat.MAX_BYTES.toLong()) } catch (e: Exception) { return null }
            val data = runCatching { BackupFormat.decode(String(bytes, Charsets.UTF_8)) }.getOrNull() ?: continue
            BackupFormat.privateBoxOf(data)?.let { names += it.name }
        }
        return names
    }
}
