package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.privatebox.BoxEngine
import com.hobbies.tracker.privatebox.PrivateBox
import com.hobbies.tracker.privatebox.PrivateClaim
import com.hobbies.tracker.ui.screens.addFakeRecords
import java.io.File

/**
 * P4-12b private box (D159), Hobbies Test only. Synthetic records only (marker text "P412B-SYNTHETIC"). KEY=value lines.
 * The test's recovery codes are kept in `noBackupFilesDir/p412b-test-code*.txt` (Hobbies Test only, a throwaway test box).
 * Commands, comma-separated, in order:
 *   reset            : "a new phone" and the stand-in folder's private copies removed (a clean start).
 *   on               : switches the box on (the code is "typed back" by the hook) and keeps the code.
 *   add:<n>          : n fake records.          claim:<id> : one private claim (false = already there).
 *   backup           : Backups.backupNow (phone copy + the stand-in folder `files/test-backup-folder`), then the pointer.
 *   newphone         : PrivateBox.simulateNewPhone (the box folder moved aside, the Keystore key forgotten).
 *   restore:<right|old|wrong|mistyped|none> : "Restore private box" with that code.
 *   checkcode:<right|old> : "Check my code".
 *   rotate           : "Make a new recovery code" (the old code is kept as "old").
 *   gamerestore      : restores the newest daily backup, game only: the box must not change.
 *   combined:<right|wrong> : the newest daily backup, game AND box (the box copy is opened before the game commits).
 *   forgetkey        : forgets only this phone's Keystore key (the box files stay): a Keystore reset.
 *   foldercut        : cuts the newest container in the stand-in folder in half (the phone copy stays).
 *   crash_at:<step>  : the next box restore or new code kills the app at that step (restore-safety, restore-intent, restore-keys,
 *                      restore-committed, rotate-key-added, rotate-copy-written, rotate-activated).
 *   recover          : PrivateBox.recoverOnStart (what the app does on start).
 *   free:<bytes|off> : pretend free space.
 *   leakcheck        : no marker, record id or key in any backed-up or shared place; the box lives under no_backup.
 *   get              : the box status (always printed last).
 */
object P412bHooks {
    private fun folder(c: Context) = FileDocStore(File(c.filesDir, "test-backup-folder"))
    private fun codeFile(c: Context, which: String) = File(c.noBackupFilesDir, if (which == "old") "p412b-test-code-old.txt" else "p412b-test-code.txt")
    private fun code(c: Context, which: String): String? = when (which) {
        "right", "old" -> codeFile(c, which).takeIf { it.exists() }?.readText()
        "wrong" -> com.hobbies.tracker.privatebox.RecoveryCode.format(com.hobbies.tracker.privatebox.RecoveryCode.newSecret())
        "mistyped" -> codeFile(c, "right").takeIf { it.exists() }?.readText()?.let { t -> t.substring(0, 2) + (if (t[2] == 'A') 'B' else 'A') + t.substring(3) }
        else -> null
    }

    private fun newestDaily(c: Context): File? = Backups.dir(c).listFiles().orEmpty().filter { it.name.startsWith("hobbies-") && it.name.endsWith(".json") }.maxByOrNull { it.lastModified() }

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        Backups.testFolder = folder(app)
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            when {
                cmd == "reset" -> {
                    PrivateBox.simulateNewPhone(app)
                    File(folder(app).dir, BoxEngine.folderName(true)).deleteRecursively()
                    codeFile(app, "right").delete(); codeFile(app, "old").delete()
                    line("RESET", "ok")
                }
                cmd == "on" -> {
                    val e = PrivateBox.engine(app)
                    val n = e.beginSetup()
                    val r = e.finishSetup(n, mapOf(1 to n.groups[1], 6 to n.groups[6]))
                    if (r.ok) codeFile(app, "right").writeText(n.formatted)
                    line("ON_RESULT", r.code)
                }
                cmd.startsWith("add:") -> line("ADD_RESULT", addFakeRecords(app, cmd.removePrefix("add:").toInt()).code)
                cmd.startsWith("claim:") -> line("CLAIM_ADDED", PrivateBox.engine(app).addClaim(PrivateClaim(cmd.removePrefix("claim:"), System.currentTimeMillis(), 3)))
                cmd == "backup" -> {
                    val r = Backups.backupNow(app)
                    line("BACKUP", if (r.isSuccess) "ok" else "failed")
                    val p = newestDaily(app)?.let { runCatching { BackupFormat.privateBoxOf(BackupFormat.decode(it.readText())) }.getOrNull() }
                    line("DAILY_HAS_POINTER", p != null)
                    line("FOLDER_HAS_COPY", p != null && File(File(folder(app).dir, BoxEngine.folderName(true)), p.name).isFile)
                    line("PHONE_HAS_COPY", p != null && File(PrivateBox.engine(app).copiesDir, p.name).isFile)
                    // P4-17c (D168): the key age in the newest folder copy's plain header (0 = none).
                    line("FOLDER_KEY_GEN", File(folder(app).dir, BoxEngine.folderName(true)).listFiles().orEmpty()
                        .filter { com.hobbies.tracker.privatebox.BoxContainer.parseName(it.name) != null }.maxByOrNull { it.name }
                        ?.let { (com.hobbies.tracker.privatebox.BoxContainer.read(it.readBytes()) as? com.hobbies.tracker.privatebox.BoxContainer.Read.Ok)?.parts?.header?.keyGen } ?: "none")
                }
                cmd == "newphone" -> line("NEWPHONE", PrivateBox.simulateNewPhone(app))
                // Only this phone's Keystore key goes (a Keystore reset); the box files stay.
                cmd == "forgetkey" -> line("FORGOT_KEY", runCatching { com.hobbies.tracker.privatebox.KeystoreWrapper("hobbies.test.box.v1").forget() }.isSuccess)
                cmd.startsWith("restoreolder:") -> BoxRestore.restoreLatest(app, code(app, cmd.removePrefix("restoreolder:")), allowOlderKey = true).let { rr ->
                    line("RESTORE_CODE", rr.code); line("RESTORE_KEEPS_CODE", rr.message.contains("keeps using its current recovery code")) }
                cmd.startsWith("restore:") -> BoxRestore.restoreLatest(app, code(app, cmd.removePrefix("restore:"))).let { rr ->
                    line("RESTORE_CODE", rr.code); line("RESTORE_KEEPS_CODE", rr.message.contains("keeps using its current recovery code")) }
                cmd.startsWith("checkcode:") -> line("CHECK_CODE", PrivateBox.engine(app).checkCode(code(app, cmd.removePrefix("checkcode:")).orEmpty()).code)
                cmd == "rotate" -> {
                    val e = PrivateBox.engine(app)
                    val n = e.beginRotation(e.status().boxId ?: "")
                    val r = e.finishRotation(n, mapOf(0 to n.groups[0], 7 to n.groups[7]), folder(app), true)
                    if (r.ok) { codeFile(app, "right").copyTo(codeFile(app, "old"), overwrite = true); codeFile(app, "right").writeText(n.formatted) }
                    line("ROTATE_RESULT", r.code)
                }
                cmd == "gamerestore" -> {
                    val before = boxHash(app)
                    val f = newestDaily(app)
                    val r = f?.let { Backups.restore(app, BackupFormat.decode(it.readText())) }
                    line("GAME_RESTORE", r?.let { it::class.simpleName })
                    line("BOX_UNCHANGED", before == boxHash(app))
                }
                cmd.startsWith("combined:") -> {
                    val data = newestDaily(app)?.let { BackupFormat.decode(it.readText()) }
                    val p = data?.let { BackupFormat.privateBoxOf(it) }
                    if (data == null || p == null) { line("COMBINED", "no-pointer"); continue }
                    val gameBefore = Backups.build(app).let { it.items to it.logs }
                    when (val prep = BoxRestore.prepare(app, p, code(app, cmd.removePrefix("combined:")))) {
                        is BoxEngine.Prep.Failed -> {
                            line("COMBINED", "box-refused:" + prep.result.code)
                            line("GAME_UNCHANGED", gameBefore == Backups.build(app).let { it.items to it.logs })
                        }
                        is BoxEngine.Prep.Ready -> {
                            val r = Backups.restore(app, data)
                            line("COMBINED_GAME", r::class.simpleName)
                            if (r is RestoreResult.Restored) line("COMBINED", BoxRestore.commit(app, prep.prepared).code)
                        }
                    }
                }
                cmd == "foldercut" -> {
                    val f = File(folder(app).dir, BoxEngine.folderName(true)).listFiles().orEmpty().maxByOrNull { it.name }
                    f?.writeBytes(f.readBytes().copyOf((f.length() / 2).toInt()))
                    line("FOLDER_CUT", f?.name)
                }
                cmd.startsWith("crash_at:") -> {
                    val at = cmd.removePrefix("crash_at:")
                    PrivateBox.testCheckpoint = { s -> if (s == at) { PrivateBox.testCheckpoint = null; Runtime.getRuntime().halt(9) } }
                    line("CRASH_AT", at)
                }
                cmd == "recover" -> line("RECOVER", PrivateBox.recoverOnStart(app)?.code ?: "none")
                cmd.startsWith("free:") -> {
                    PrivateBox.testFreeBytes = cmd.removePrefix("free:").takeIf { it != "off" }?.toLongOrNull()
                    line("FREE", PrivateBox.testFreeBytes ?: "real")
                }
                cmd == "leakcheck" -> leakCheck(app, ::line)
                cmd == "get" -> {}
                else -> line("UNKNOWN", cmd)
            }
        }
        val st = if (PrivateBox.isOn(app)) PrivateBox.guarded(app, null) { PrivateBox.engine(app).status() } else null
        line("BOX_ON", st?.on == true)
        line("RECORDS", st?.records ?: 0)
        line("CLAIMS", st?.claims ?: 0)
        line("KEY_READABLE", st?.keyReadable == true)
        line("OLD_KEYS", st?.oldKeys ?: 0)
        line("COPY_ERROR", st?.copyError ?: "none")
        line("BLOCKED", st?.blocked == true)
        line("KEY_GEN", st?.keyGen ?: 0)
        line("MAX_KEY_GEN", st?.maxKeyGen ?: 0)
        line("BOX_HASH", boxHash(app))
    }

    private suspend fun boxHash(c: Context): String =
        if (!PrivateBox.isOn(c)) "none" else PrivateBox.guarded(c, "error") { PrivateBox.engine(c).contentHash() }

    /** Every backed-up or shared place must be free of the box's markers, record ids and keys. */
    private fun leakCheck(c: Context, line: (String, Any?) -> Unit) {
        val keyFile = File(PrivateBox.dir(c), "key.json").takeIf { it.exists() }?.readText().orEmpty()
        val wraps = Regex("\"wrapR\":\"([^\"]+)\"").findAll(keyFile).map { it.groupValues[1] }.toList()
        val places = buildList {
            addAll(Backups.dir(c).listFiles().orEmpty())
            addAll(folder(c).dir.listFiles().orEmpty().filter { it.isFile })
            File(c.filesDir, "datastore").listFiles()?.let { addAll(it) }
            add(File(c.filesDir, "last_crash.txt")); add(File(c.filesDir, "last_error.txt")); add(File(c.filesDir, "rpg_state.json"))
            c.databaseList().forEach { add(c.getDatabasePath(it)) }
        }.filter { it.isFile }
        var hits = 0
        for (f in places) {
            val t = runCatching { String(f.readBytes(), Charsets.ISO_8859_1) }.getOrDefault("")
            if (t.contains("P412B-SYNTHETIC") || Regex("prv_[0-9a-f]{32}").containsMatchIn(t) || wraps.any { t.contains(it) }) { hits++; line("LEAK_IN", f.name) }
        }
        line("LEAK_PLACES_CHECKED", places.size)
        line("LEAKS", hits)
        line("BOX_UNDER_NO_BACKUP", PrivateBox.dir(c).absolutePath.startsWith(c.noBackupFilesDir.absolutePath))
        line("NO_BOX_IN_DATABASES", c.databaseList().none { it.startsWith("box") })
    }
}
