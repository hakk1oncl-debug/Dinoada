package com.example.island

import android.content.Context
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager

/** Ada penceresini ekler/çıkarır, kamera çentiğine hizalar. */
class IslandController(private val context: Context) {

    companion object {
        /** Ayar ekranındaki "Dene" düğmesi için. */
        @Volatile
        var current: IslandController? = null
    }

    /** Yığında gezinme isteği: +1 sonraki, -1 önceki. */
    var onStackNav: ((Int) -> Unit)? = null

    /** Boşta olan adaya dokunulunca gösterilecek canlı kart (ör. zamanlayıcı). */
    var idleTap: (() -> IslandItem?)? = null

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private var view: IslandView? = null
    private var params: WindowManager.LayoutParams? = null
    private var cutout: Rect? = null

    // Güçlü referans tutulmalı, yoksa çöp toplayıcı dinleyiciyi siler.
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.ENABLED) {
            if (Prefs.enabled(context)) attach() else detach()
        } else if (key != null && key in Prefs.GEOMETRY_KEYS) {
            applyGeometry()
        }
    }

    fun start() {
        current = this
        Prefs.of(context).registerOnSharedPreferenceChangeListener(prefsListener)
        if (Prefs.enabled(context)) attach()
    }

    fun stop() {
        Prefs.of(context).unregisterOnSharedPreferenceChangeListener(prefsListener)
        detach()
        if (current === this) current = null
    }

    fun show(item: IslandItem) {
        main.post { view?.show(item) }
    }

    fun update(item: IslandItem) {
        main.post { view?.update(item) }
    }

    fun dismiss(key: String) {
        main.post { view?.dismissKey(key) }
    }

    private fun attach() {
        if (view != null) return
        if (!Settings.canDrawOverlays(context)) return

        val v = IslandView(context)
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        val p = WindowManager.LayoutParams(
            v.idleW,
            v.idleH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT,
        )
        p.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        if (Build.VERSION.SDK_INT >= 30) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= 28) {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        p.setTitle("Benim Ada")

        v.onWindowSize = { w, h ->
            p.width = w
            p.height = h
            if (v.isAttachedToWindow) wm.updateViewLayout(v, p)
        }
        // Yanıt yazarken klavye için pencereyi odaklanabilir yap, bitince geri al.
        v.onFocusRequest = { on ->
            p.flags = if (on) {
                p.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            } else {
                p.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            }
            if (v.isAttachedToWindow) wm.updateViewLayout(v, p)
        }
        v.onStackNav = { d -> onStackNav?.invoke(d) }
        v.idleTapProvider = { idleTap?.invoke() }
        v.setOnApplyWindowInsetsListener { _, insets ->
            readCutout(insets)
            insets
        }

        try {
            wm.addView(v, p)
        } catch (e: Exception) {
            return
        }
        view = v
        params = p
        applyGeometry()
    }

    private fun detach() {
        val v = view ?: return
        v.release()
        try {
            wm.removeView(v)
        } catch (e: Exception) {
            // zaten kaldırılmış
        }
        view = null
        params = null
    }

    /** Sistemin bildirdiği kamera deliği dikdörtgenini bul (üst orta). */
    private fun readCutout(insets: WindowInsets) {
        if (Build.VERSION.SDK_INT < 28) return
        val dc = insets.displayCutout ?: return
        val screenW = context.resources.displayMetrics.widthPixels
        val r = dc.boundingRects.firstOrNull {
            it.top <= context.dp(4) && it.exactCenterX() in (screenW * 0.25f)..(screenW * 0.75f)
        } ?: return
        if (r != cutout) {
            cutout = Rect(r)
            main.post { applyGeometry() }
        }
    }

    private fun applyGeometry() {
        val v = view ?: return
        val p = params ?: return
        val r = cutout?.takeIf { Prefs.auto(context) }
        val w: Int
        val h: Int
        val y: Int
        if (r != null) {
            w = r.width() + context.dp(14)
            h = r.height() + context.dp(8)
            y = (r.top - context.dp(4)).coerceAtLeast(0)
        } else {
            w = context.dp(Prefs.width(context))
            h = context.dp(Prefs.height(context))
            y = context.dp(Prefs.top(context))
        }
        p.y = y
        v.applyTheme()
        v.setIdleSize(w, h)
        if (v.isAttachedToWindow) wm.updateViewLayout(v, p)
    }
}
