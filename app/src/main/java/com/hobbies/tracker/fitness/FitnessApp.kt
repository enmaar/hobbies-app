package com.hobbies.tracker.fitness

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.appScope
import com.hobbies.tracker.data.DayRules
import com.hobbies.tracker.habit.Habits
import com.hobbies.tracker.privatebox.BoxResult
import com.hobbies.tracker.privatebox.PrivateBox
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.resume

/**
 * P4-16 (D162): the app's door to fitness. Screens read [Habits.view] and [FitnessView]; every change goes through
 * [FitnessStore] in one box transaction, then refreshes the view. Nothing here logs, syncs, notifies or sends; a location
 * reading lives only in memory during one check and is dropped (only "Save this spot" keeps a position, in the box).
 */
object FitnessApp {
    const val TEST_WINDOW_MS = 14L * 24 * 60 * 60_000L
    /** Hobbies Test hooks may replace the clock and the location source (never in the real app). */
    @Volatile internal var clock: () -> Long = { System.currentTimeMillis() }
    @Volatile internal var testReading: (suspend () -> Fix?)? = null

    /** A location reading reduced to what the rules need. Never logged, stored or sent. */
    data class Fix(val lat: Double, val lng: Double, val accuracy: Float, val mock: Boolean)

    private val detectLock = Mutex()
    /** Closeout F02: a cleanup's write and the alerts it removes, and a re-arm's read and the alerts it adds, never interleave. */
    private val armLock = Mutex()

    private fun store(c: Context) = FitnessStore(PrivateBox.engine(c), clock)
    fun zone(): ZoneId = ZoneId.systemDefault()
    fun today(): LocalDate = DayRules.gameDay(clock(), zone())

    fun view(): FitnessView = FitnessView.of(Habits.view.value, today())

    private suspend fun run(c: Context, block: suspend (FitnessStore) -> BoxResult): BoxResult {
        if (!PrivateBox.isOn(c)) return BoxResult.fail("BOX-OFF")
        val r = PrivateBox.guarded(c, BoxResult.fail("BOX-E99")) { block(store(c)) }
        Habits.refresh(c)
        FitnessStage.set(view().stage)
        return r
    }

    /** Start-up, the game-day change and after a box restore: writes the claims the records ask for (F05 for fitness). */
    suspend fun reconcile(c: Context): BoxResult = run(c) { it.reconcile(today()) }

    suspend fun setOn(c: Context, on: Boolean, gen: Long): BoxResult {
        val r = run(c) { it.setOn(on, today(), gen.takeIf { g -> g >= 0 }) }
        if (r.ok) rearm(c)
        return r
    }

    suspend fun edit(c: Context, gen: Long, edit: (FitnessSettings) -> FitnessSettings?): BoxResult {
        val r = run(c) { it.editSettings(gen.takeIf { g -> g >= 0 }, today(), edit) }
        if (r.ok) rearm(c)
        return r
    }

    suspend fun visit(c: Context, day: LocalDate, method: String, gen: Long): BoxResult =
        run(c) { it.visit(day, method, zone().id, clock(), today(), gen.takeIf { g -> g >= 0 }) }

    suspend fun unvisit(c: Context, day: LocalDate, gen: Long): BoxResult = run(c) { it.unvisit(day, today(), gen.takeIf { g -> g >= 0 }) }

    suspend fun rest(c: Context, monday: LocalDate, on: Boolean, gen: Long): BoxResult = run(c) { it.rest(monday, on, today(), gen.takeIf { g -> g >= 0 }) }

    suspend fun levels(c: Context, levels: Collection<Int>): BoxResult = run(c) { it.levels(levels, today()) }

    suspend fun delete(c: Context, gen: Long): BoxResult {
        val before = view().settings.spots.map { it.id } + view().presence.keys
        val r = run(c) { it.delete(gen.takeIf { g -> g >= 0 }) }
        // Review F1: the spots are gone from the box, so their alerts are removed by the ids read before the delete.
        if (r.ok) before.distinct().forEach { removeAlert(c, it); cancelAlarm(c, it) }
        return r
    }

    // ------------------------------------------------------------------ spots

    /** Adds a spot (id stable forever; visits never point to it, so removing a gym never changes history). */
    suspend fun addSpot(c: Context, name: String, lat: Double, lng: Double, gen: Long): BoxResult {
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return BoxResult(false, "FIT-E07", "That place isn't valid.")
        if (view().settings.spots.size >= FitnessSettings.MAX_SPOTS) return BoxResult(false, "FIT-E05", FitnessMessages.text("FIT-E05"))
        // P4 safety closeout (ChatGPT F06): the random id is drawn inside the edit, against the spots saved right then, so
        // a new spot never takes the id of one that is already there (and its stay record key stays its own).
        fun newId() = "spot_" + java.util.UUID.randomUUID().toString().replace("-", "").take(12)
        return edit(c, gen) { s ->
            if (s.spots.size >= FitnessSettings.MAX_SPOTS) null
            else s.copy(spots = s.spots + Spot(generateSequence(::newId).first { id -> s.spots.none { it.id == id } },
                name.trim().take(40).ifBlank { "Gym" }, FitnessSettings.round4(lat), FitnessSettings.round4(lng)))
        }
    }

    suspend fun renameSpot(c: Context, id: String, name: String, gen: Long): BoxResult =
        edit(c, gen) { s -> s.copy(spots = s.spots.map { if (it.id == id) it.copy(name = name.trim().take(40).ifBlank { it.name }) else it }) }

    /** Removes a spot: its alert is removed and an open stay record for it is closed without a visit. */
    suspend fun removeSpot(c: Context, id: String, gen: Long): BoxResult {
        val r = edit(c, gen) { s -> s.copy(spots = s.spots.filter { it.id != id }) }
        // Review F1: the system alert for the removed spot goes too (Android keeps no removed place).
        if (r.ok) { closeStay(c, id); removeAlert(c, id); cancelAlarm(c, id) }
        return r
    }

    // ------------------------------------------------------------------ location

    fun hasFine(c: Context) = ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun hasBackground(c: Context) = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    /**
     * One current reading (fused on API 31+, then network, then GPS; 20 s). Null on any refusal or no fix.
     * P7-09 BAT-3: [background] (automatic detection) never starts the GPS itself when the fused provider is there: fused
     * already uses the GPS when it needs to, so a separate GPS try only costs battery indoors.
     */
    suspend fun readOnce(c: Context, background: Boolean = false): Fix? {
        testReading?.let { return it() }
        // Review F4: one 20 s budget for all providers together (well inside a background receiver's time).
        return withTimeoutOrNull(20_000) { readProviders(c, background) }
    }

    @SuppressLint("MissingPermission")
    private suspend fun readProviders(c: Context, background: Boolean): Fix? {
        if (!hasFine(c)) return null
        val lm = c.getSystemService(LocationManager::class.java) ?: return null
        val enabled = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER); add(LocationManager.GPS_PROVIDER)
        }.filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        val providers = Presence.providersFor(enabled, background)
        for (p in providers) {
            val l = try { one(c, lm, p) } catch (e: SecurityException) { null } catch (e: IllegalArgumentException) { null }
            if (l != null) {
                val mock = if (Build.VERSION.SDK_INT >= 31) l.isMock else @Suppress("DEPRECATION") l.isFromMockProvider
                return Fix(l.latitude, l.longitude, if (l.hasAccuracy()) l.accuracy else Float.MAX_VALUE, mock)
            }
        }
        return null
    }

    @SuppressLint("MissingPermission")
    private suspend fun one(c: Context, lm: LocationManager, provider: String): Location? = withTimeoutOrNull(8_000) { // review A N1: each provider gets a share of the 20 s
        suspendCancellableCoroutine { cont ->
            if (Build.VERSION.SDK_INT >= 30) {
                val cancel = android.os.CancellationSignal()
                cont.invokeOnCancellation { cancel.cancel() }
                lm.getCurrentLocation(provider, cancel, ContextCompat.getMainExecutor(c)) { if (cont.isActive) cont.resume(it) }
            } else {
                val l = object : LocationListener {
                    override fun onLocationChanged(loc: Location) { lm.removeUpdates(this); if (cont.isActive) cont.resume(loc) }
                    @Deprecated("API 26-28") override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) {}
                    override fun onProviderEnabled(p: String) {}
                    override fun onProviderDisabled(p: String) {}
                }
                cont.invokeOnCancellation { lm.removeUpdates(l) }
                @Suppress("DEPRECATION") lm.requestSingleUpdate(provider, l, Looper.getMainLooper())
            }
        }
    }

    /** "I'm at the gym" (V2): a checked visit for today when the reading confirms a saved spot, else FIT-E04. */
    suspend fun checkIn(c: Context, gen: Long): BoxResult {
        val s = view().settings
        val f = readOnce(c)
        val ok = f != null && Presence.checks(s.spots, f.lat, f.lng, f.accuracy, f.mock)
        return if (ok) visit(c, today(), "checked", gen) else BoxResult(false, "FIT-E04", FitnessMessages.text("FIT-E04"))
    }

    /** "Save this spot (I'm at the gym now)": only a precise, real reading. */
    suspend fun saveHere(c: Context, name: String, gen: Long): BoxResult {
        val f = readOnce(c) ?: return BoxResult(false, "FIT-E04", "No location came in. Try again, or type the place.")
        if (f.mock || f.accuracy > Presence.SAVE_ACCURACY_M) return BoxResult(false, "FIT-E06", FitnessMessages.text("FIT-E06"))
        return addSpot(c, name, f.lat, f.lng, gen)
    }

    // ------------------------------------------------------------------ automatic detection (V6)

    /** Is automatic detection allowed now (switched on, permissions, and in Hobbies Test the 14-day window)? */
    fun autoActive(c: Context, s: FitnessSettings, now: Long = clock()): Boolean =
        s.on && s.auto && s.spots.isNotEmpty() && hasFine(c) && hasBackground(c) &&
            (!BuildConfig.IS_TEST || (s.testUntil != null && now < s.testUntil))

    /** Switches automatic detection on (Hobbies Test: for 14 days) or off (kill switch: cleanup). */
    suspend fun setAuto(c: Context, on: Boolean, gen: Long): BoxResult {
        val until = clock() + TEST_WINDOW_MS
        val r = edit(c, gen) { s -> s.copy(auto = on, testUntil = if (on && BuildConfig.IS_TEST) until else null) }
        if (r.ok && !on) cleanup(c, testSpots = BuildConfig.IS_TEST)
        return r
    }

    /**
     * Kill switch, 14-day auto-off (Hobbies Test) or permission gone: alerts and alarms removed, open stay records deleted;
     * in Hobbies Test the saved real gym spots are deleted too (C09).
     */
    suspend fun cleanup(c: Context, testSpots: Boolean) = armLock.withLock { cleanupLocked(c, testSpots) }

    private suspend fun cleanupLocked(c: Context, testSpots: Boolean) {
        if (!PrivateBox.isOn(c)) return
        val v = PrivateBox.guarded(c, null) { store(c).fresh(today()) } ?: return
        val s = v.settings
        // Review N1: decided on this fresh read only: the kill switch wipes while it is still off, the test window only once it ended.
        val wipe = (testSpots && !s.auto) || (BuildConfig.IS_TEST && s.testUntil != null && clock() >= s.testUntil)
        val ids = PrivateBox.guarded(c, emptyList<String>()) { FitnessDetect.cleanup(store(c), v, wipe, today()).second }
        ids.forEach { removeAlert(c, it); cancelAlarm(c, it) }
        Habits.refresh(c)
    }

    /** (Re)registers one proximity alert per spot while detection is allowed; otherwise removes them (and cleans up). */
    suspend fun rearm(c: Context) = armLock.withLock { rearmLocked(c) }

    private suspend fun rearmLocked(c: Context) {
        if (!PrivateBox.isOn(c)) return
        Habits.refresh(c)
        val v = view()
        val s = v.settings
        if (!autoActive(c, s)) {
            s.spots.forEach { removeAlert(c, it.id); cancelAlarm(c, it.id) }
            if (BuildConfig.IS_TEST && s.testUntil != null && clock() >= s.testUntil) cleanupLocked(c, testSpots = false)
            return
        }
        // Review F2: in Hobbies Test the system drops the alerts by itself when the 14-day window ends.
        val expires = if (BuildConfig.IS_TEST) (s.testUntil ?: clock()) - clock() else -1L
        s.spots.forEach { addAlert(c, it, expires) }
        // Open stays are resumed (their alarm again) or closed when their spot is gone.
        v.presence.forEach { (id, p) ->
            if (s.spots.none { it.id == id }) closeStay(c, id)
            else setAlarm(c, id, maxOf(clock() + 60_000L, p.enteredAt + Presence.STAY_MS))
        }
    }

    /** Ends the stay record of a spot that is no longer saved, only on the box as just read (closeout F01). */
    private suspend fun closeStay(c: Context, spotId: String) {
        PrivateBox.guarded(c, Unit) {
            val v = store(c).fresh(today()) ?: return@guarded
            if (v.presence[spotId] != null && v.settings.spots.none { it.id == spotId })
                store(c).detect(spotId, v, Presence.Next.Close, { true }, today(), today(), requireSpot = false)
        }
        Habits.refresh(c)
    }

    private fun proximityIntent(c: Context, spotId: String, create: Boolean): PendingIntent? {
        val i = Intent(c, FitnessReceiver::class.java).setAction(ACTION_PROXIMITY).setData(android.net.Uri.parse("hobbies-fit://p/$spotId"))
        // API 31+: mutable so the system can add the "entering" extra.
        val flags = (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0) or
            (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE)
        return PendingIntent.getBroadcast(c, 0, i, flags)
    }

    private fun alarmIntent(c: Context, spotId: String, create: Boolean): PendingIntent? {
        val i = Intent(c, FitnessReceiver::class.java).setAction(ACTION_ALARM).setData(android.net.Uri.parse("hobbies-fit://a/$spotId"))
        return PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_IMMUTABLE or (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE))
    }

    @SuppressLint("MissingPermission")
    private fun addAlert(c: Context, s: Spot, expires: Long) {
        if (testReading != null) return // Hobbies Test hooks drive the events by hand; no system alert is registered
        val lm = c.getSystemService(LocationManager::class.java) ?: return
        val pi = proximityIntent(c, s.id, true) ?: return
        try { lm.addProximityAlert(s.lat, s.lng, Presence.RADIUS_M, expires, pi) } catch (e: SecurityException) { } catch (e: IllegalArgumentException) { }
    }

    private fun removeAlert(c: Context, spotId: String) {
        val lm = c.getSystemService(LocationManager::class.java) ?: return
        proximityIntent(c, spotId, false)?.let { runCatching { lm.removeProximityAlert(it) }; it.cancel() }
    }

    private fun setAlarm(c: Context, spotId: String, at: Long) {
        if (testReading != null) return // Hobbies Test hooks drive the alarm by hand
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        // Inexact and battery friendly, but allowed in Doze (review A F5: a phone lying still in a locker).
        alarmIntent(c, spotId, true)?.let { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, it) }
    }

    private fun cancelAlarm(c: Context, spotId: String) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        alarmIntent(c, spotId, false)?.let { am.cancel(it); it.cancel() }
    }

    /** One detection event for [spotId] ([kind] = enter | exit | alarm), decided by [Presence] on a fresh reading. */
    suspend fun onEvent(c: Context, spotId: String, kind: String): String = detectLock.withLock {
        if (!PrivateBox.isOn(c)) { removeAlert(c, spotId); cancelAlarm(c, spotId); return "off" }
        val o = PrivateBox.guarded(c, FitnessDetect.Outcome("error")) {
            FitnessDetect.event(store(c), spotId, kind, clock, ::today, zone().id, { s, now -> autoActive(c, s, now) }) { spot ->
                readOnce(c, background = true)?.let { Presence.reading(spot, it.lat, it.lng, it.accuracy, it.mock) }
            }
        }
        Habits.refresh(c)
        FitnessStage.set(view().stage)
        if (o.removeAlert) removeAlert(c, spotId)
        when (val a = o.alarm) {
            is FitnessDetect.Alarm.Set -> setAlarm(c, spotId, a.at)
            FitnessDetect.Alarm.Cancel -> cancelAlarm(c, spotId)
            null -> {}
        }
        // Review N2: "stale" can mean detection was no longer allowed at the write: re-arm decides on the box as it is now.
        if (o.code == "inactive" || o.code == "stale") rearm(c)
        o.code
    }

    /**
     * App start, the game-day change and after a box restore (review F2/F7): claims the records ask for, then the alerts
     * again (or the cleanup when automatic detection is no longer allowed, e.g. the Hobbies Test window ended).
     */
    suspend fun onDayChange(c: Context) {
        if (!PrivateBox.isOn(c)) return
        reconcile(c)
        rearm(c)
    }

    /**
     * After a reboot or an app update. Hobbies Test runs no background work (rule 3) unless the owner's 14-day test switch
     * is on or its cleanup is still due (review B F6).
     */
    suspend fun onBoot(c: Context) {
        if (BuildConfig.IS_TEST) {
            Habits.refresh(c)
            if (view().settings.testUntil == null) return
        }
        onDayChange(c)
    }

    const val ACTION_PROXIMITY = "com.hobbies.tracker.fitness.PROXIMITY"
    const val ACTION_ALARM = "com.hobbies.tracker.fitness.ALARM"
}

/** Proximity alerts and stay alarms (not exported: only the system's PendingIntents reach it). Every count reads again. */
class FitnessReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val spot = intent.data?.lastPathSegment ?: return
        val kind = when (intent.action) {
            FitnessApp.ACTION_PROXIMITY -> if (intent.getBooleanExtra(LocationManager.KEY_PROXIMITY_ENTERING, false)) "enter" else "exit"
            FitnessApp.ACTION_ALARM -> "alarm"
            else -> return
        }
        val pending = goAsync()
        context.appScope.launch {
            try { PrivateBox.guarded(context, Unit) { FitnessApp.onEvent(context, spot, kind) } } finally { pending.finish() }
        }
    }
}

/** After a reboot (first unlock) or an app update: alerts and open stays are registered again, or cleaned up. */
class FitnessBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!PrivateBox.isOn(context)) return
        val pending = goAsync()
        context.appScope.launch {
            try { PrivateBox.guarded(context, Unit) { FitnessApp.onBoot(context) } } finally { pending.finish() }
        }
    }
}
