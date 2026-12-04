package com.hobbies.tracker.backup

/**
 * What the Backup & recovery header says (pure, unit tested).
 * Green is only used for copies that were written AND checked recently, and "protected" only when there is
 * also a checked copy outside the phone: a copy on the phone alone is lost with the phone.
 */
enum class BackupHealth { PROTECTED, PHONE_ONLY, OLD, PROBLEM, NONE, RESTORE_PENDING }

/** One place a backup is kept: on the phone, or in the picked folder. */
enum class CopyState { VERIFIED, OLD, FAILED, NONE, NOT_SET_UP }

data class BackupSummary(val health: BackupHealth, val phone: CopyState, val folder: CopyState)

object BackupStatus {
    /** A checked backup younger than this counts as recent. */
    const val FRESH_MS = 36L * 60 * 60 * 1000

    private fun state(last: Long, errorAt: Long, now: Long): CopyState = when {
        errorAt > 0 && errorAt >= last -> CopyState.FAILED
        last <= 0 -> CopyState.NONE
        now - last <= FRESH_MS -> CopyState.VERIFIED
        else -> CopyState.OLD
    }

    fun summary(
        lastPhone: Long, phoneErrorAt: Long,
        folderSetUp: Boolean, lastFolder: Long, folderErrorAt: Long,
        restorePending: Boolean, now: Long,
    ): BackupSummary {
        val phone = state(lastPhone, phoneErrorAt, now)
        val folder = if (!folderSetUp) CopyState.NOT_SET_UP else state(lastFolder, folderErrorAt, now)
        val health = when {
            restorePending -> BackupHealth.RESTORE_PENDING
            phone == CopyState.FAILED || folder == CopyState.FAILED -> BackupHealth.PROBLEM
            phone == CopyState.NONE -> BackupHealth.NONE
            phone == CopyState.OLD || folder == CopyState.OLD || folder == CopyState.NONE -> BackupHealth.OLD
            folder == CopyState.NOT_SET_UP -> BackupHealth.PHONE_ONLY
            else -> BackupHealth.PROTECTED
        }
        return BackupSummary(health, phone, folder)
    }
}
