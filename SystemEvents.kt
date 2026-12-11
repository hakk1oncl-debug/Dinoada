package com.example.island

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock

/**
 * Sistem durumu kartları: şarj, pil, uçak modu, sessiz/titreşim, rahatsız etme, pil tasarrufu,
 * fener, kamera kullanımı. Hepsi izin gerektirmeyen yerel sistem yayınlarıdır.
 */
class SystemEvents(
    private val ctx: Context,
    private val show: (IslandItem) -> Unit,
    private val dismiss: (String) -> Unit,
) {
    private val h = Handler(Looper.getMainLooper())
    private val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager

    private var startedAt = 0L
    private var plugged: Boolean? = null
    private var lastLevel = -1
    private var ringer = audio.ringerMode
    private var dnd = isDnd()
    private var saver = pm.isPowerSaveMode
    private var torchOn = false
    private var lastCamAt = 0L

    private fun isDnd(): Boolean {
        val f = nm.currentInterruptionFilter
        return f != NotificationManager.INTERRUPTION_FILTER_ALL &&
            f != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }

    private fun card(title: String, text: String = "", id: String = "sys-$title", actions: List<IslandAction> = emptyList()) {
        if (!Prefs.system(ctx)) return
        show(IslandItem(id, title, text, null, Kind.SYSTEM, actions = actions, peekMs = 2800L))
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_BATTERY_CHANGED -> battery(i)
                Intent.ACTION_AIRPLANE_MODE_CHANGED -> {
                    val on = i.getBooleanExtra("state", false)
                    card("✈️ " + (if (on) tr("Uçak modu açık", "Airplane mode on") else tr("Uçak modu kapalı", "Airplane mode off")))
                }
                AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                    val m = i.getIntExtra(AudioManager.EXTRA_RINGER_MODE, ringer)
                    if (m != ringer) {
                        ringer = m
                        val t = when (m) {
                            AudioManager.RINGER_MODE_SILENT -> "🔕 " + tr("Sessiz", "Silent")
                            AudioManager.RINGER_MODE_VIBRATE -> "📳 " + tr("Titreşim", "Vibrate")
                            else -> "🔔 " + tr("Zil açık", "Ringer on")
                        }
                        card(t, "", "sys-ringer")
                    }
                }
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                    val on = pm.isPowerSaveMode
                    if (on != saver) {
                        saver = on
                        card("🔋 " + (if (on) tr("Pil tasarrufu açık", "Battery saver on") else tr("Pil tasarrufu kapalı", "Battery saver off")), "", "sys-saver")
                    }
                }
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> {
                    val on = isDnd()
                    if (on != dnd) {
                        dnd = on
                        card("🌙 " + (if (on) tr("Rahatsız etme açık", "Do Not Disturb on") else tr("Rahatsız etme kapalı", "Do Not Disturb off")), "", "sys-dnd")
                    }
                }
            }
        }
    }

    private fun battery(i: Intent) {
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / scale
        val nowPlugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val prevPlugged = plugged
        val prevLevel = lastLevel
        plugged = nowPlugged
        lastLevel = level
        if (prevPlugged == null) return // ilk (yapışkan) yayın: sadece mevcut durumu öğren
        when {
            nowPlugged && !prevPlugged ->
                card("🔌 " + tr("Şarj oluyor", "Charging"), "%$level", "sys-charge")
            !nowPlugged && prevPlugged ->
                card("🔋 " + tr("Şarj kesildi", "Unplugged"), "%$level", "sys-charge")
            nowPlugged && level >= 100 && prevLevel in 0..99 ->
                card("🔋 " + tr("Şarj tamam", "Fully charged"), "%100", "sys-charge")
            !nowPlugged && level <= 15 && prevLevel > 15 ->
                card("🪫 " + tr("Pil düşük", "Battery low"), "%$level", "sys-low")
        }
    }

    private val torchCb = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (enabled == torchOn) return
            torchOn = enabled
            if (SystemClock.elapsedRealtime() - startedAt < 1500L) return // başlangıçtaki ilk bildirimleri yut
            if (enabled) {
                card(
                    "🔦 " + tr("Fener açık", "Flashlight on"), "", "sys-torch",
                    listOf(IslandAction(tr("Kapat", "Turn off")) {
                        try {
                            cm.setTorchMode(cameraId, false)
                        } catch (e: Exception) {
                        }
                    }),
                )
            } else {
                dismiss("sys-torch")
            }
        }
    }

    private val camCb = object : CameraManager.AvailabilityCallback() {
        override fun onCameraUnavailable(cameraId: String) {
            val now = SystemClock.elapsedRealtime()
            if (now - startedAt < 1500L || torchOn) return
            if (!Prefs.camera(ctx) || now - lastCamAt < 5000L) return
            lastCamAt = now
            card("📷 " + tr("Kamera kullanılıyor", "Camera in use"), "", "sys-cam")
        }
    }

    fun start() {
        startedAt = SystemClock.elapsedRealtime()
        val f = IntentFilter()
        f.addAction(Intent.ACTION_BATTERY_CHANGED)
        f.addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
        f.addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
        f.addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        f.addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED)
        } else {
            ctx.registerReceiver(receiver, f)
        }
        try {
            cm.registerTorchCallback(torchCb, h)
            cm.registerAvailabilityCallback(camCb, h)
        } catch (e: Exception) {
        }
    }

    fun stop() {
        try {
            ctx.unregisterReceiver(receiver)
        } catch (e: Exception) {
        }
        try {
            cm.unregisterTorchCallback(torchCb)
            cm.unregisterAvailabilityCallback(camCb)
        } catch (e: Exception) {
        }
    }
}
