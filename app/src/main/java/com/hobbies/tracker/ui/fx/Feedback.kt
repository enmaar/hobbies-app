package com.hobbies.tracker.ui.fx

import android.content.Context

/**
 * B16: the optional sound and vibration of big moments (level-up, boss defeated, new home, rare sticker).
 *
 * The two switches (Settings › Appearance › Motion and shine) are kept on this phone only, like the Continue bar's
 * choices (D56): they are not in Hobbies backups and not synced. Losing them only brings back the defaults.
 * Defaults: sound on (as before B16), vibration on.
 *
 * Whatever the switches say, nothing is heard or felt at night or while driving, and no sound plays when the phone is
 * on silent or vibrate. Pure rules in [allowSound] / [allowVibration] (unit tested in MotionTest).
 */
object Feedback {
    private const val FILE = "fx_local"
    private const val SOUND = "sound"
    private const val VIBRATE = "vibrate"

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun soundOn(c: Context): Boolean = runCatching { prefs(c).getBoolean(SOUND, true) }.getOrDefault(true)
    fun vibrateOn(c: Context): Boolean = runCatching { prefs(c).getBoolean(VIBRATE, true) }.getOrDefault(true)
    fun setSound(c: Context, on: Boolean) { prefs(c).edit().putBoolean(SOUND, on).apply() }
    fun setVibrate(c: Context, on: Boolean) { prefs(c).edit().putBoolean(VIBRATE, on).apply() }

    /** The phone's ringer is on normal (not silent or vibrate). */
    fun ringerNormal(c: Context): Boolean = runCatching {
        (c.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager).ringerMode == android.media.AudioManager.RINGER_MODE_NORMAL
    }.getOrDefault(true)

    fun allowSound(switchOn: Boolean, nightOrDriving: Boolean, ringerNormal: Boolean, celebration: CelebrationStyle): Boolean =
        switchOn && !nightOrDriving && ringerNormal && celebration == CelebrationStyle.FULL

    /** Vibration also stays off for a quiet (still) card: Motion Reduced/Off or Remove animations mean "calm". */
    fun allowVibration(switchOn: Boolean, nightOrDriving: Boolean, celebration: CelebrationStyle): Boolean =
        switchOn && !nightOrDriving && celebration == CelebrationStyle.FULL

    /** One short, soft buzz (a level-up or a boss kill). Never throws. */
    fun buzz(c: Context) {
        runCatching {
            val v = if (android.os.Build.VERSION.SDK_INT >= 31) {
                (c.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as android.os.VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                c.getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator
            }
            if (!v.hasVibrator()) return
            v.vibrate(android.os.VibrationEffect.createWaveform(longArrayOf(0, 40, 70, 60), intArrayOf(0, 140, 0, 200), -1))
        }
    }
}
