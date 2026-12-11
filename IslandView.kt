package com.example.island

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Ada. Üç hali var:
 *  IDLE     - sadece hap, kamera deliğini örter
 *  PEEK     - genişler, ikon + başlık, birkaç saniye sonra kapanır
 *  EXPANDED - tam kart: metin, düğmeler, müzik kontrolü, bildirim yığını, yanıt kutusu
 * Hareketler: dokun = aç, yukarı kaydır = kapat, aşağı kaydır = aç, sağa/sola kaydır = yığında gez.
 */
class IslandView(context: Context) : FrameLayout(context) {

    enum class State { IDLE, PEEK, EXPANDED }

    var onWindowSize: ((Int, Int) -> Unit)? = null
    var onFocusRequest: ((Boolean) -> Unit)? = null
    var onStackNav: ((Int) -> Unit)? = null
    var idleTapProvider: (() -> IslandItem?)? = null

    var idleW: Int = context.dp(90)
        private set
    var idleH: Int = context.dp(32)
        private set

    private val ui = Handler(Looper.getMainLooper())
    private val bg = GradientDrawable().apply {
        setColor(Color.BLACK)
        cornerRadius = idleH / 2f
    }
    private val pill = FrameLayout(context)
    private val column = LinearLayout(context)
    private val icon = ImageView(context)
    private val title = TextView(context)
    private val body = TextView(context)
    private val actionsRow = LinearLayout(context)
    private val controls = LinearLayout(context)
    private val btnPrev = ImageButton(context)
    private val btnPlay = ImageButton(context)
    private val btnNext = ImageButton(context)
    private val stackRow = LinearLayout(context)
    private val stackPrev = TextView(context)
    private val stackCount = TextView(context)
    private val stackNext = TextView(context)
    private val replyRow = LinearLayout(context)
    private val edit = EditText(context)
    private val cancelBtn = TextView(context)
    private val sendBtn: TextView = pillButton(tr("Gönder", "Send"), 0xFF0A84FF.toInt(), Color.WHITE) { doSend() }

    private var fg = Color.WHITE
    private var state = State.IDLE
    private var item: IslandItem? = null
    private var animator: ValueAnimator? = null
    private var replying = false
    private val autoCollapse = Runnable { collapse() }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            onTap()
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (abs(vy) > abs(vx)) {
                if (vy < -400f && state != State.IDLE) {
                    collapse()
                    return true
                }
                if (vy > 400f && state != State.EXPANDED) {
                    onTap()
                    return true
                }
            } else if (abs(vx) > 400f) {
                val cur = item
                if (state == State.EXPANDED && cur != null && cur.stackSize > 1) {
                    onStackNav?.invoke(if (vx < 0) 1 else -1)
                    return true
                }
                if (state == State.PEEK) {
                    collapse()
                    return true
                }
            }
            return false
        }
    })

    private fun px(v: Int) = context.dp(v)
    private fun screenW() = resources.displayMetrics.widthPixels

    init {
        pill.background = bg

        column.orientation = LinearLayout.VERTICAL
        column.gravity = Gravity.CENTER_VERTICAL
        column.visibility = View.INVISIBLE
        setPeekLook()

        // --- başlık satırı
        val header = LinearLayout(context)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        icon.scaleType = ImageView.ScaleType.CENTER_CROP
        icon.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, px(6).toFloat())
            }
        }
        icon.clipToOutline = true
        val iconLp = LinearLayout.LayoutParams(px(22), px(22))
        iconLp.rightMargin = px(10)
        header.addView(icon, iconLp)
        title.textSize = 13f
        title.typeface = Typeface.DEFAULT_BOLD
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        column.addView(header, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // --- gövde metni
        body.textSize = 12f
        body.maxLines = 3
        body.ellipsize = TextUtils.TruncateAt.END
        body.visibility = View.GONE
        val bodyLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        bodyLp.topMargin = px(6)
        column.addView(body, bodyLp)

        // --- eylem düğmeleri (Cevapla, Reddet, Kapat, Yanıtla...)
        actionsRow.orientation = LinearLayout.HORIZONTAL
        actionsRow.gravity = Gravity.CENTER
        actionsRow.visibility = View.GONE
        val actionsLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        actionsLp.topMargin = px(10)
        column.addView(actionsRow, actionsLp)

        // --- müzik kontrolleri
        controls.orientation = LinearLayout.HORIZONTAL
        controls.gravity = Gravity.CENTER
        controls.visibility = View.GONE
        val pairs = listOf(
            btnPrev to android.R.drawable.ic_media_previous,
            btnPlay to android.R.drawable.ic_media_pause,
            btnNext to android.R.drawable.ic_media_next,
        )
        for ((btn, res) in pairs) {
            btn.setImageResource(res)
            btn.setBackgroundColor(Color.TRANSPARENT)
            controls.addView(btn, LinearLayout.LayoutParams(px(56), px(44)))
        }
        val controlsLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        controlsLp.topMargin = px(4)
        column.addView(controls, controlsLp)

        // --- bildirim yığını gezinmesi:  ‹  2/5  ›
        stackRow.orientation = LinearLayout.HORIZONTAL
        stackRow.gravity = Gravity.CENTER
        stackRow.visibility = View.GONE
        stackPrev.text = "‹"
        stackNext.text = "›"
        stackPrev.textSize = 20f
        stackNext.textSize = 20f
        stackCount.textSize = 12f
        stackPrev.setPadding(px(16), 0, px(16), 0)
        stackNext.setPadding(px(16), 0, px(16), 0)
        stackRow.addView(stackPrev)
        stackRow.addView(stackCount)
        stackRow.addView(stackNext)
        val stackLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        stackLp.topMargin = px(4)
        column.addView(stackRow, stackLp)

        // --- yanıt kutusu
        replyRow.orientation = LinearLayout.HORIZONTAL
        replyRow.gravity = Gravity.CENTER_VERTICAL
        replyRow.visibility = View.GONE
        edit.setSingleLine(true)
        edit.textSize = 14f
        edit.hint = tr("Yanıt yaz…", "Type a reply…")
        edit.background = null
        edit.imeOptions = EditorInfo.IME_ACTION_SEND
        edit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                doSend()
                true
            } else {
                false
            }
        }
        cancelBtn.text = "✕"
        cancelBtn.textSize = 16f
        cancelBtn.setPadding(px(10), px(6), px(14), px(6))
        cancelBtn.setOnClickListener { collapse() }
        replyRow.addView(edit, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        replyRow.addView(cancelBtn)
        replyRow.addView(sendBtn)
        val replyLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        replyLp.topMargin = px(8)
        column.addView(replyRow, replyLp)

        pill.addView(column, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(pill, FrameLayout.LayoutParams(idleW, idleH, Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        pill.setOnTouchListener { _, e ->
            gestures.onTouchEvent(e)
            true
        }

        stackPrev.setOnClickListener { onStackNav?.invoke(-1) }
        stackNext.setOnClickListener { onStackNav?.invoke(1) }
        btnPrev.setOnClickListener {
            item?.controller?.transportControls?.skipToPrevious()
            extend()
        }
        btnNext.setOnClickListener {
            item?.controller?.transportControls?.skipToNext()
            extend()
        }
        btnPlay.setOnClickListener {
            val c = item?.controller ?: return@setOnClickListener
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) {
                c.transportControls.pause()
            } else {
                c.transportControls.play()
            }
            ui.postDelayed({ refreshPlayIcon() }, 200L)
            extend()
        }

        applyTheme()
    }

    // ---- Dışarıdan çağrılanlar -------------------------------------------------

    /** Renk temasını ayarlardan uygula. */
    fun applyTheme() {
        val bgc: Int
        val sub: Int
        when (Prefs.theme(context)) {
            1 -> { bgc = 0xFF1C1C1E.toInt(); fg = Color.WHITE; sub = 0xFFB8B8B8.toInt() }
            2 -> { bgc = 0xFF0B1F3A.toInt(); fg = Color.WHITE; sub = 0xFFB5C2D6.toInt() }
            3 -> { bgc = Color.WHITE; fg = Color.BLACK; sub = 0xFF55555A.toInt() }
            else -> { bgc = Color.BLACK; fg = Color.WHITE; sub = 0xFFB8B8B8.toInt() }
        }
        bg.setColor(bgc)
        title.setTextColor(fg)
        body.setTextColor(sub)
        stackPrev.setTextColor(fg)
        stackNext.setTextColor(fg)
        stackCount.setTextColor(sub)
        cancelBtn.setTextColor(sub)
        edit.setTextColor(fg)
        edit.setHintTextColor(sub)
        for (b in listOf(btnPrev, btnPlay, btnNext)) b.setColorFilter(fg)
        item?.let { if (it.icon != null && it.kind != Kind.MEDIA) icon.setColorFilter(fg) }
    }

    /** Boştaki (kapalı) ada boyutu: kamera deliğini örtecek kadar. */
    fun setIdleSize(w: Int, h: Int) {
        idleW = w
        idleH = h
        if (state == State.IDLE) {
            val lp = pill.layoutParams
            lp.width = w
            lp.height = h
            pill.layoutParams = lp
            bg.cornerRadius = h / 2f
            onWindowSize?.invoke(w, h)
        }
    }

    /** Yeni kart göster. Önceki kartın yerini alır. */
    fun show(newItem: IslandItem) {
        if (replying && !newItem.sticky) return // yanıt yazarken yeni kart gelirse yazılanı bozma
        bindItem(newItem)
        if (newItem.sticky || state == State.EXPANDED) {
            expand()
        } else {
            peek(newItem.peekMs ?: Prefs.peekMs(context))
        }
    }

    /** Aynı anahtarlı kartın yalnızca metnini yenile (zamanlayıcı sayacı için). */
    fun update(newItem: IslandItem) {
        if (item?.key != newItem.key) return
        item = newItem
        title.text = newItem.title
        body.text = newItem.text
    }

    /** Bildirim kaldırıldıysa ve o an gösteriliyorsa kapat. */
    fun dismissKey(key: String) {
        if (item?.key == key && state != State.IDLE) collapse()
    }

    fun release() {
        ui.removeCallbacksAndMessages(null)
        animator?.cancel()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        // Adanın dışına dokunulursa kapat (klavye açıkken sayılmaz)
        if (e.action == MotionEvent.ACTION_OUTSIDE && state == State.EXPANDED && !replying) {
            collapse()
            return true
        }
        return super.onTouchEvent(e)
    }

    // ---- İçerik ------------------------------------------------------------------

    private fun bindItem(i: IslandItem) {
        item = i
        title.text = i.title
        body.text = i.text
        if (i.icon != null) {
            icon.setImageDrawable(i.icon)
            if (i.kind == Kind.MEDIA) icon.clearColorFilter() else icon.setColorFilter(fg)
            icon.visibility = View.VISIBLE
        } else {
            icon.visibility = View.GONE
        }
        bindActions(i)
        refreshPlayIcon()
    }

    private fun bindActions(i: IslandItem) {
        actionsRow.removeAllViews()
        val all = ArrayList<IslandAction>(i.actions)
        if (i.reply != null) all.add(IslandAction(tr("Yanıtla", "Reply"), true) { startReply() })
        val neutral = if (fg == Color.BLACK) 0x1F000000 else 0x33FFFFFF
        for ((idx, a) in all.withIndex()) {
            val colored: Int? = when {
                i.kind == Kind.CALL && all.size >= 2 && idx == 0 -> 0xFFE5484D.toInt()
                i.kind == Kind.CALL && idx == all.size - 1 -> 0xFF30B454.toInt()
                else -> null
            }
            val btn = pillButton(a.label, colored ?: neutral, if (colored != null) Color.WHITE else fg) {
                a.run()
                if (!a.keepOpen) collapse()
            }
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.leftMargin = px(4)
            lp.rightMargin = px(4)
            actionsRow.addView(btn, lp)
        }
    }

    private fun pillButton(label: String, color: Int, textColor: Int, onClick: () -> Unit): TextView {
        val t = TextView(context)
        t.text = label
        t.setTextColor(textColor)
        t.textSize = 13f
        t.typeface = Typeface.DEFAULT_BOLD
        t.gravity = Gravity.CENTER
        t.maxLines = 1
        t.ellipsize = TextUtils.TruncateAt.END
        t.setPadding(px(14), px(9), px(14), px(9))
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = px(18).toFloat()
        t.background = d
        t.setOnClickListener { onClick() }
        return t
    }

    private fun refreshPlayIcon() {
        val playing = item?.controller?.playbackState?.state == PlaybackState.STATE_PLAYING
        btnPlay.setImageResource(
            if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
    }

    // ---- Yanıt -------------------------------------------------------------------

    private fun startReply() {
        replying = true
        ui.removeCallbacks(autoCollapse)
        onFocusRequest?.invoke(true) // klavye için pencere odaklanabilir olmalı
        layoutExpanded()
        ui.postDelayed({
            edit.requestFocus()
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT)
        }, 200L)
    }

    private fun doSend() {
        val text = edit.text.toString().trim()
        if (text.isEmpty()) return
        item?.reply?.invoke(text)
        collapse()
    }

    private fun stopReply() {
        if (!replying) return
        replying = false
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(edit.windowToken, 0)
        edit.setText("")
        replyRow.visibility = View.GONE
        onFocusRequest?.invoke(false)
    }

    // ---- Durum geçişleri ---------------------------------------------------------

    private fun onTap() {
        when (state) {
            State.EXPANDED -> {
                item?.onClick?.invoke()
                collapse()
            }
            State.PEEK -> expand()
            State.IDLE -> {
                val live = idleTapProvider?.invoke()
                if (live != null) {
                    bindItem(live)
                    expand()
                } else if (item != null) {
                    expand()
                }
            }
        }
    }

    private fun peek(durationMs: Long) {
        state = State.PEEK
        ui.removeCallbacks(autoCollapse)
        column.visibility = View.VISIBLE
        setPeekLook()
        body.visibility = View.GONE
        actionsRow.visibility = View.GONE
        controls.visibility = View.GONE
        stackRow.visibility = View.GONE
        replyRow.visibility = View.GONE
        val w = minOf(px(260), screenW() - px(24)).coerceAtLeast(idleW)
        onWindowSize?.invoke(w + px(40), idleH + px(6))
        animatePill(w, idleH, true, null)
        ui.postDelayed(autoCollapse, durationMs)
    }

    fun expand() {
        val cur = item ?: return
        state = State.EXPANDED
        ui.removeCallbacks(autoCollapse)
        column.visibility = View.VISIBLE
        setExpandedLook()
        layoutExpanded()
        if (!replying) {
            val hold = when {
                cur.sticky -> 90000L
                cur.controller != null -> 10000L
                else -> 7000L
            }
            ui.postDelayed(autoCollapse, hold)
        }
    }

    private fun layoutExpanded() {
        val cur = item ?: return
        body.visibility = if (cur.text.isEmpty()) View.GONE else View.VISIBLE
        actionsRow.visibility = if (actionsRow.childCount > 0 && !replying) View.VISIBLE else View.GONE
        controls.visibility = if (cur.controller != null) View.VISIBLE else View.GONE
        stackRow.visibility = if (cur.stackSize > 1) View.VISIBLE else View.GONE
        stackCount.text = (cur.stackPos + 1).toString() + "/" + cur.stackSize
        replyRow.visibility = if (replying) View.VISIBLE else View.GONE

        val w = minOf(px(340), screenW() - px(24))
        column.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val h = maxOf(column.measuredHeight, idleH)
        onWindowSize?.invoke(w + px(40), h + px(28))
        animatePill(w, h, true, null)
    }

    fun collapse() {
        if (state == State.IDLE) return
        stopReply()
        state = State.IDLE
        ui.removeCallbacks(autoCollapse)
        body.visibility = View.GONE
        actionsRow.visibility = View.GONE
        controls.visibility = View.GONE
        stackRow.visibility = View.GONE
        setPeekLook()
        animatePill(idleW, idleH, false) {
            if (state == State.IDLE) {
                column.visibility = View.INVISIBLE
                onWindowSize?.invoke(idleW, idleH)
            }
        }
    }

    private fun extend() {
        ui.removeCallbacks(autoCollapse)
        ui.postDelayed(autoCollapse, 8000L)
    }

    private fun setPeekLook() = column.setPadding(px(14), 0, px(14), 0)
    private fun setExpandedLook() = column.setPadding(px(16), px(12), px(16), px(10))

    private fun animatePill(toW: Int, toH: Int, expanding: Boolean, end: (() -> Unit)?) {
        animator?.cancel()
        val lp = pill.layoutParams
        val fromW = lp.width
        val fromH = lp.height
        val minPx = px(8)
        val anim = ValueAnimator.ofFloat(0f, 1f)
        var cancelled = false
        val base = if (expanding) 420L else 280L
        anim.duration = (base * Prefs.animScale(context)).toLong()
        anim.interpolator = if (expanding) OvershootInterpolator(0.8f) else DecelerateInterpolator()
        anim.addUpdateListener { a ->
            val t = a.animatedValue as Float
            lp.width = (fromW + (toW - fromW) * t).toInt().coerceAtLeast(minPx)
            lp.height = (fromH + (toH - fromH) * t).toInt().coerceAtLeast(minPx)
            bg.cornerRadius = minOf(lp.height / 2f, px(26).toFloat())
            pill.layoutParams = lp
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationCancel(animation: Animator) {
                cancelled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (!cancelled) end?.invoke()
            }
        })
        animator = anim
        anim.start()
    }
}
