package com.example.island

import android.content.Context
import android.content.SharedPreferences

/** Ayarlar yalnızca telefonda, bu uygulamanın kendi özel dosyasında tutulur. */
object Prefs {
    const val ENABLED = "enabled"
    const val NOTIFS = "show_notifications"
    const val MEDIA = "show_media"
    const val CALLS = "show_calls"
    const val SYSTEM = "show_system"
    const val CAMERA = "show_camera"
    const val PAYMENT = "show_payment"
    const val NAV = "show_nav"
    const val REPLY = "allow_reply"
    const val STACK = "notification_stack"
    const val AUTO = "auto_cutout"
    const val WIDTH = "width_dp"
    const val HEIGHT = "height_dp"
    const val TOP = "top_dp"
    const val THEME = "theme"
    const val PEEK_S = "peek_seconds"
    const val ANIM = "anim_speed"
    const val TIMER_END = "timer_end_ms"

    /** Bu anahtarlar değişince ada yeniden yerleştirilir/boyanır. */
    val GEOMETRY_KEYS = setOf(AUTO, WIDTH, HEIGHT, TOP, THEME)

    fun of(c: Context): SharedPreferences = c.getSharedPreferences("island", Context.MODE_PRIVATE)

    fun enabled(c: Context) = of(c).getBoolean(ENABLED, true)
    fun notifs(c: Context) = of(c).getBoolean(NOTIFS, true)
    fun media(c: Context) = of(c).getBoolean(MEDIA, true)
    fun calls(c: Context) = of(c).getBoolean(CALLS, true)
    fun system(c: Context) = of(c).getBoolean(SYSTEM, true)
    fun camera(c: Context) = of(c).getBoolean(CAMERA, true)
    fun payment(c: Context) = of(c).getBoolean(PAYMENT, true)
    fun nav(c: Context) = of(c).getBoolean(NAV, false)
    fun reply(c: Context) = of(c).getBoolean(REPLY, true)
    fun stack(c: Context) = of(c).getBoolean(STACK, true)
    fun auto(c: Context) = of(c).getBoolean(AUTO, true)
    fun width(c: Context) = of(c).getInt(WIDTH, 90)
    fun height(c: Context) = of(c).getInt(HEIGHT, 32)
    fun top(c: Context) = of(c).getInt(TOP, 6)
    fun theme(c: Context) = of(c).getInt(THEME, 0)
    fun peekMs(c: Context): Long = of(c).getInt(PEEK_S, 4) * 1000L

    /** 0 = yavaş, 1 = normal, 2 = hızlı -> süre çarpanı */
    fun animScale(c: Context): Float = when (of(c).getInt(ANIM, 1)) {
        0 -> 1.6f
        2 -> 0.6f
        else -> 1.0f
    }

    fun timerEnd(c: Context): Long = of(c).getLong(TIMER_END, 0L)
    fun setTimerEnd(c: Context, v: Long) {
        of(c).edit().putLong(TIMER_END, v).apply()
    }
}
