package com.example.island

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator

/**
 * Zamanlayıcı. Bitiş zamanı ayarlarda tutulur, saniyede bir kontrol edilir.
 * Son 10 saniyede ada geri sayımı gösterir; süre dolunca çalar, titrer ve "Kapat" ister.
 * Not: bildirim servisi sistem tarafından öldürülürse süre dolana kadar çalışmaz (bkz. README).
 */
class TimerEngine(
    private val ctx: Context,
    private val show: (IslandItem) -> Unit,
    private val update: (IslandItem) -> Unit,
    private val dismiss: (String) -> Unit,
) {
    companion object {
        const val KEY = "timer-live"
        const val RING_KEY = "timer-ring"
    }

    private val h = Handler(Looper.getMainLooper())
    private var ringtone: Ringtone? = null
    private var ringing = false

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.TIMER_END) reschedule(true)
    }

    fun start() {
        Prefs.of(ctx).registerOnSharedPreferenceChangeListener(listener)
        reschedule(false)
    }

    fun stop() {
        Prefs.of(ctx).unregisterOnSharedPreferenceChangeListener(listener)
        h.removeCallbacksAndMessages(null)
        stopRing()
    }

    /** Boşta adaya dokunulunca gösterilecek kalan süre kartı. */
    fun liveItem(): IslandItem? {
        val left = remaining()
        if (left <= 0L) return null
        return IslandItem(
            key = KEY,
            title = "⏱ " + fmt(left),
            text = tr("Zamanlayıcı", "Timer"),
            icon = null,
            kind = Kind.TIMER,
            actions = listOf(IslandAction(tr("İptal", "Cancel")) { Prefs.setTimerEnd(ctx, 0L) }),
        )
    }

    private fun remaining(): Long {
        val end = Prefs.timerEnd(ctx)
        return if (end <= 0L) 0L else end - System.currentTimeMillis()
    }

    private fun fmt(ms: Long): String {
        val s = ((ms + 999L) / 1000L).toInt()
        val hh = s / 3600
        val mm = (s % 3600) / 60
        val ss = s % 60
        return if (hh > 0) {
            String.format("%d:%02d:%02d", hh, mm, ss)
        } else {
            String.format("%02d:%02d", mm, ss)
        }
    }

    private fun reschedule(announce: Boolean) {
        h.removeCallbacks(tick)
        val end = Prefs.timerEnd(ctx)
        if (end <= 0L) {
            stopRing()
            dismiss(KEY)
            dismiss(RING_KEY)
            return
        }
        if (announce) {
            liveItem()?.let { show(it.copy(peekMs = 2500L)) }
        }
        h.postDelayed(tick, 1000L)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (Prefs.timerEnd(ctx) <= 0L) return
            val left = remaining()
            if (left <= 0L) {
                ring()
                return
            }
            val item = liveItem()
            if (item != null) {
                if (left <= 10000L) show(item.copy(peekMs = 1500L)) else update(item)
            }
            h.postDelayed(this, 1000L)
        }
    }

    private fun ring() {
        ringing = true
        startRing()
        show(
            IslandItem(
                key = RING_KEY,
                title = "⏰ " + tr("Süre doldu", "Time's up"),
                text = "",
                icon = null,
                kind = Kind.TIMER,
                sticky = true,
                actions = listOf(IslandAction(tr("Kapat", "Stop")) { Prefs.setTimerEnd(ctx, 0L) }),
            )
        )
        // Kimse kapatmazsa 1 dakika sonra kendiliğinden sussun
        h.postDelayed({ if (ringing) Prefs.setTimerEnd(ctx, 0L) }, 60000L)
    }

    private fun startRing() {
        try {
            val vib = ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            vib.vibrate(VibrationEffect.createWaveform(longArrayOf(0L, 500L, 400L), 0))
        } catch (e: Exception) {
        }
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val r = RingtoneManager.getRingtone(ctx, uri)
            r.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            if (Build.VERSION.SDK_INT >= 28) r.isLooping = true
            r.play()
            ringtone = r
        } catch (e: Exception) {
        }
    }

    private fun stopRing() {
        ringing = false
        try {
            ringtone?.stop()
        } catch (e: Exception) {
        }
        ringtone = null
        try {
            (ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator).cancel()
        } catch (e: Exception) {
        }
    }
}
