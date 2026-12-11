package com.example.island

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** Kurulum ve ayar ekranı. XML yok, tüm arayüz burada. */
class MainActivity : Activity() {

    private lateinit var root: LinearLayout
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(20), dp(20), dp(20), dp(40))

        val head = TextView(this)
        head.text = "Benim Ada"
        head.textSize = 24f
        root.addView(head)

        status = TextView(this)
        status.setPadding(0, dp(12), 0, dp(12))
        root.addView(status)

        button(tr("1) Ekranın üstünde göster iznini ver", "1) Allow display over other apps")) {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }
        button(tr("2) Bildirim erişimini ver", "2) Allow notification access")) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        button(tr("Dene: örnek kart göster", "Try: show a sample card")) {
            val c = IslandController.current
            if (c == null) {
                Toast.makeText(this, tr("Önce iki izni de verin.", "Grant both permissions first."), Toast.LENGTH_SHORT).show()
            } else {
                c.show(
                    IslandItem(
                        "test",
                        tr("Merhaba", "Hello"),
                        tr("Bu bir deneme kartıdır. Dokununca açılır.", "This is a sample card. Tap to open."),
                        null,
                    )
                )
            }
        }

        // ---- Zamanlayıcı
        section(tr("Zamanlayıcı", "Timer"))
        val presets = LinearLayout(this)
        presets.orientation = LinearLayout.HORIZONTAL
        for (m in listOf(1, 5, 10, 15)) {
            val b = Button(this)
            b.text = "$m " + tr("dk", "min")
            b.isAllCaps = false
            b.setOnClickListener { startTimer(m) }
            presets.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(presets)
        val custom = LinearLayout(this)
        custom.orientation = LinearLayout.HORIZONTAL
        val minutes = EditText(this)
        minutes.inputType = InputType.TYPE_CLASS_NUMBER
        minutes.hint = tr("dakika (1-600)", "minutes (1-600)")
        custom.addView(minutes, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val go = Button(this)
        go.text = tr("Başlat", "Start")
        go.isAllCaps = false
        go.setOnClickListener {
            val m = minutes.text.toString().toIntOrNull()
            if (m == null || m < 1 || m > 600) {
                Toast.makeText(this, tr("1 ile 600 arası bir sayı girin.", "Enter a number from 1 to 600."), Toast.LENGTH_SHORT).show()
            } else {
                startTimer(m)
            }
        }
        custom.addView(go)
        root.addView(custom)
        button(tr("Zamanlayıcıyı iptal et", "Cancel timer")) { Prefs.setTimerEnd(this, 0L) }
        note(tr("Bitince ada çalar ve titrer. Boşta adaya dokunursanız kalan süreyi gösterir.",
            "When done the island rings and vibrates. Tap the idle island to see the time left."))

        // ---- Özellikler
        section(tr("Özellikler", "Features"))
        toggle(tr("Ada açık", "Island enabled"), Prefs.ENABLED, true)
        toggle(tr("Bildirimler", "Notifications"), Prefs.NOTIFS, true)
        toggle(tr("Bildirim yığını (önceki bildirimlerde gez)", "Notification stack (browse earlier ones)"), Prefs.STACK, true)
        toggle(tr("Adadan yanıt yaz", "Reply from the island"), Prefs.REPLY, true)
        toggle(tr("Müzik", "Music"), Prefs.MEDIA, true)
        toggle(tr("Gelen arama ve alarm", "Incoming calls and alarms"), Prefs.CALLS, true)
        toggle(tr("Ödeme bildirimleri", "Payment notifications"), Prefs.PAYMENT, true)
        toggle(tr("Navigasyon (Harita bildirimlerinden, seyrek)", "Navigation (from map notifications, sparse)"), Prefs.NAV, false)
        toggle(tr("Sistem durumları (şarj, uçak modu, sessiz, RM, fener...)", "System states (charging, airplane, silent, DND, torch...)"), Prefs.SYSTEM, true)
        toggle(tr("Kamera kullanımı uyarısı", "Camera-in-use alert"), Prefs.CAMERA, true)

        // ---- Görünüm
        section(tr("Görünüm", "Appearance"))
        choice(tr("Renk", "Color"), Prefs.THEME,
            listOf(tr("Siyah", "Black"), tr("Koyu gri", "Dark gray"), tr("Lacivert", "Navy"), tr("Beyaz", "White")), 0)
        choice(tr("Animasyon hızı", "Animation speed"), Prefs.ANIM,
            listOf(tr("Yavaş", "Slow"), tr("Normal", "Normal"), tr("Hızlı", "Fast")), 1)
        seek(tr("Kart süresi", "Card duration"), Prefs.PEEK_S, 2, 10, 4, tr("sn", "s"))

        // ---- Konum
        section(tr("Konum", "Position"))
        toggle(tr("Kamera çentiğini otomatik algıla", "Detect the camera cutout automatically"), Prefs.AUTO, true)
        note(tr("Otomatik algılama kapalıysa ya da tutmuyorsa elle ayarlayın:", "If auto-detect is off or off-target, adjust by hand:"))
        seek(tr("Genişlik", "Width"), Prefs.WIDTH, 40, 220, 90, "dp")
        seek(tr("Yükseklik", "Height"), Prefs.HEIGHT, 20, 60, 32, "dp")
        seek(tr("Üstten boşluk", "Top margin"), Prefs.TOP, 0, 40, 6, "dp")

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        val overlay = Settings.canDrawOverlays(this)
        val listeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        val notif = listeners?.contains(packageName) == true
        status.text = tr("Ekran üstü izni: ", "Overlay permission: ") + (if (overlay) "✓" else "✗") +
            "\n" + tr("Bildirim erişimi: ", "Notification access: ") + (if (notif) "✓" else "✗")
    }

    private fun startTimer(min: Int) {
        Prefs.setTimerEnd(this, System.currentTimeMillis() + min * 60000L)
        if (IslandController.current == null) {
            Toast.makeText(this, tr("Önce iki izni de verin, yoksa zamanlayıcı çalışmaz.",
                "Grant both permissions first or the timer will not run."), Toast.LENGTH_LONG).show()
        }
    }

    private fun section(label: String) {
        val t = TextView(this)
        t.text = label
        t.textSize = 18f
        t.setPadding(0, dp(24), 0, dp(6))
        root.addView(t)
    }

    private fun note(text: String) {
        val t = TextView(this)
        t.text = text
        t.textSize = 12f
        t.setPadding(0, dp(4), 0, dp(4))
        root.addView(t)
    }

    private fun button(label: String, onClick: () -> Unit) {
        val b = Button(this)
        b.text = label
        b.isAllCaps = false
        b.setOnClickListener { onClick() }
        root.addView(b)
    }

    private fun toggle(label: String, key: String, def: Boolean) {
        val p = Prefs.of(this)
        val sw = Switch(this)
        sw.text = label
        sw.isChecked = p.getBoolean(key, def)
        sw.setOnCheckedChangeListener { _, on -> p.edit().putBoolean(key, on).apply() }
        sw.setPadding(0, dp(6), 0, dp(6))
        root.addView(sw)
    }

    private fun choice(label: String, key: String, options: List<String>, def: Int) {
        val p = Prefs.of(this)
        val tv = TextView(this)
        tv.text = label
        tv.setPadding(0, dp(8), 0, 0)
        root.addView(tv)
        val rg = RadioGroup(this)
        rg.orientation = LinearLayout.HORIZONTAL
        val ids = options.map { View.generateViewId() }
        for ((i, o) in options.withIndex()) {
            val rb = RadioButton(this)
            rb.id = ids[i]
            rb.text = o
            rg.addView(rb)
        }
        rg.check(ids[p.getInt(key, def).coerceIn(0, options.size - 1)])
        rg.setOnCheckedChangeListener { _, id ->
            val idx = ids.indexOf(id)
            if (idx >= 0) p.edit().putInt(key, idx).apply()
        }
        root.addView(rg)
    }

    private fun seek(label: String, key: String, lo: Int, hi: Int, def: Int, unit: String) {
        val p = Prefs.of(this)
        val tv = TextView(this)
        tv.text = label + ": " + p.getInt(key, def) + " " + unit
        val sb = SeekBar(this)
        sb.max = hi - lo
        sb.progress = p.getInt(key, def) - lo
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, v: Int, fromUser: Boolean) {
                tv.text = label + ": " + (v + lo) + " " + unit
                if (fromUser) p.edit().putInt(key, v + lo).apply()
            }

            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        root.addView(tv)
        root.addView(sb)
    }
}
