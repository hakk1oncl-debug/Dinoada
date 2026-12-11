package com.example.island

import android.app.Notification
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Merkez servis (bildirim erişimi). Her şey bu işlemin içinde, cihazda kalır:
 *  - bildirimler, aramalar, alarmlar, ödeme bildirimleri, (isteğe bağlı) navigasyon
 *  - bildirim yığını ve adadan yanıt
 *  - müzik oturumları
 *  - zamanlayıcı ve sistem durumu kartları
 * Uygulamanın internet izni yoktur; okunan hiçbir şey dışarı gönderilemez ve diske yazılmaz.
 */
class IslandListener : NotificationListenerService() {

    private var controller: IslandController? = null
    private var timer: TimerEngine? = null
    private var events: SystemEvents? = null
    private var sessions: MediaSessionManager? = null
    private val bound = HashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()

    private var lastMediaKey = ""
    private var lastNotifSig = ""
    private var lastNavAt = 0L
    private var lastNavTitle = ""

    /** Son bildirimler (yalnızca bellekte, en çok 10). */
    private val stack = ArrayList<IslandItem>()
    private var stackIdx = 0

    /** Arama/alarm gibi "yapışkan" kartlara bağlı bildirim anahtarları. */
    private val stickyKeys = HashSet<String>()

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { list -> bindSessions(list ?: emptyList()) }

    override fun onListenerConnected() {
        super.onListenerConnected()
        val c = IslandController(this)
        c.onStackNav = { d -> navigateStack(d) }
        c.start()
        controller = c

        val t = TimerEngine(
            this,
            show = { item -> c.show(item) },
            update = { item -> c.update(item) },
            dismiss = { key -> c.dismiss(key) },
        )
        t.start()
        timer = t
        c.idleTap = { t.liveItem() }

        val e = SystemEvents(this, show = { item -> c.show(item) }, dismiss = { key -> c.dismiss(key) })
        e.start()
        events = e

        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        sessions = msm
        val me = ComponentName(this, IslandListener::class.java)
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, me)
            bindSessions(msm.getActiveSessions(me))
        } catch (ex: SecurityException) {
            // bildirim erişimi kapatılmış
        }
    }

    override fun onListenerDisconnected() {
        cleanup()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        try {
            sessions?.removeOnActiveSessionsChangedListener(sessionsListener)
        } catch (e: Exception) {
        }
        for ((c, cb) in bound.values) c.unregisterCallback(cb)
        bound.clear()
        timer?.stop()
        timer = null
        events?.stop()
        events = null
        controller?.stop()
        controller = null
        stack.clear()
        stickyKeys.clear()
    }

    // ---- Bildirimler -------------------------------------------------------------

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        if (n.visibility == Notification.VISIBILITY_SECRET) return // gizli bildirimler gösterilmez
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        val ongoing = n.flags and Notification.FLAG_ONGOING_EVENT != 0

        when {
            n.category == Notification.CATEGORY_CALL -> handleCall(sbn, n, title, text)
            n.category == Notification.CATEGORY_ALARM -> handleAlarm(sbn, n, title, text)
            n.category == Notification.CATEGORY_TRANSPORT -> Unit // müzik ayrı işleniyor
            ongoing -> handleNav(sbn, n, title, text)
            else -> handleNormal(sbn, n, title, text)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        val k = sbn.key
        if (stickyKeys.remove(k)) controller?.dismiss(k)
        val idx = stack.indexOfFirst { it.key == k }
        if (idx >= 0) {
            stack.removeAt(idx)
            if (stackIdx >= stack.size) stackIdx = (stack.size - 1).coerceAtLeast(0)
        }
    }

    /** Gelen arama: bildirimdeki Cevapla/Reddet düğmeleri adaya taşınır. Ek izin gerekmez. */
    private fun handleCall(sbn: StatusBarNotification, n: Notification, title: String, text: String) {
        if (!Prefs.calls(this)) return
        val incoming = if (Build.VERSION.SDK_INT >= 31 && n.extras.containsKey(Notification.EXTRA_CALL_TYPE)) {
            n.extras.getInt(Notification.EXTRA_CALL_TYPE) == Notification.CallStyle.CALL_TYPE_INCOMING
        } else {
            (n.actions?.size ?: 0) >= 2
        }
        if (!incoming) return
        stickyKeys.add(sbn.key)
        controller?.show(
            IslandItem(
                key = sbn.key,
                title = "📞 " + title.ifEmpty { appLabel(sbn.packageName) },
                text = text.ifEmpty { tr("Gelen arama", "Incoming call") },
                icon = smallIcon(n),
                kind = Kind.CALL,
                sticky = true,
                onClick = { sendQuietly(n.contentIntent) },
                actions = actionsOf(n),
            )
        )
    }

    /** Saat uygulamasının çalan alarmı: Ertele/Kapat düğmeleri adaya taşınır. */
    private fun handleAlarm(sbn: StatusBarNotification, n: Notification, title: String, text: String) {
        if (!Prefs.calls(this)) return
        val acts = actionsOf(n)
        if (acts.isEmpty()) return
        stickyKeys.add(sbn.key)
        controller?.show(
            IslandItem(
                key = sbn.key,
                title = "⏰ " + title.ifEmpty { appLabel(sbn.packageName) },
                text = text,
                icon = smallIcon(n),
                kind = Kind.ALARM,
                sticky = true,
                onClick = { sendQuietly(n.contentIntent) },
                actions = acts,
            )
        )
    }

    private val navPackages = setOf(
        "com.google.android.apps.maps", "com.waze", "ru.yandex.yandexnavi",
        "ru.yandex.yandexmaps", "com.here.app.maps",
    )

    /** Navigasyon: haritanın süregelen bildiriminden yön bilgisi (en iyi çaba, seyrek gösterilir). */
    private fun handleNav(sbn: StatusBarNotification, n: Notification, title: String, text: String) {
        if (!Prefs.nav(this) || sbn.packageName !in navPackages) return
        if (title.isEmpty() && text.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        if (title == lastNavTitle || now - lastNavAt < 20000L) return
        lastNavTitle = title
        lastNavAt = now
        controller?.show(
            IslandItem(
                key = "nav-" + sbn.packageName,
                title = "🧭 " + title.ifEmpty { appLabel(sbn.packageName) },
                text = text,
                icon = null,
                kind = Kind.NAV,
                peekMs = 3500L,
                onClick = { sendQuietly(n.contentIntent) },
            )
        )
    }

    private fun handleNormal(sbn: StatusBarNotification, n: Notification, title: String, text: String) {
        if (!Prefs.notifs(this)) return
        if (title.isEmpty() && text.isEmpty()) return
        val sig = sbn.key + "|" + title + "|" + text
        if (sig == lastNotifSig) return
        lastNotifSig = sig

        val icon = smallIcon(n)
        val label = appLabel(sbn.packageName)

        // Ödeme bildirimi: tutarı büyük göster
        if (Prefs.payment(this)) {
            val amount = detectPayment(title, text)
            if (amount != null) {
                controller?.show(
                    IslandItem(
                        key = sbn.key,
                        title = "💳 $amount",
                        text = if (title.isNotEmpty()) "$label · $title" else label,
                        icon = icon,
                        kind = Kind.PAYMENT,
                        onClick = { sendQuietly(n.contentIntent) },
                    )
                )
                return
            }
        }

        val item = IslandItem(
            key = sbn.key,
            title = title.ifEmpty { label },
            text = text,
            icon = icon,
            kind = Kind.NOTIFICATION,
            onClick = { sendQuietly(n.contentIntent) },
            reply = if (Prefs.reply(this)) findReply(n) else null,
        )
        if (!Prefs.stack(this)) {
            stack.clear()
        }
        val existing = stack.indexOfFirst { it.key == sbn.key }
        if (existing >= 0) {
            stack[existing] = item
        } else {
            stack.add(item)
            if (stack.size > 10) stack.removeAt(0)
        }
        stackIdx = stack.indexOfFirst { it.key == sbn.key }.coerceAtLeast(0)
        controller?.show(item.copy(stackPos = stackIdx, stackSize = stack.size))
    }

    /** Yığında gez: d = +1 sonraki, -1 önceki. */
    private fun navigateStack(d: Int) {
        if (stack.isEmpty()) return
        stackIdx = (stackIdx + d).mod(stack.size)
        controller?.show(stack[stackIdx].copy(stackPos = stackIdx, stackSize = stack.size))
    }

    // ---- Yardımcılar ---------------------------------------------------------------

    private val amountRegex = Regex(
        """(?:[₺$€£]\s?\d[\d.,]*|\d[\d.,]*\s?(?:₺|TL|TRY|USD|EUR|[$€£]))""",
        RegexOption.IGNORE_CASE,
    )
    private val payWords = listOf(
        "ödeme", "harcama", "alışveriş", "işlem", "kartınız", "payment", "purchase",
        "paid", "spent", "charged", "debit", "transaction",
    )

    private fun detectPayment(title: String, text: String): String? {
        val all = "$title $text"
        val lower = all.lowercase()
        if (payWords.none { lower.contains(it) }) return null
        return amountRegex.find(all)?.value?.trim()
    }

    private fun actionsOf(n: Notification): List<IslandAction> {
        val acts = n.actions ?: return emptyList()
        return acts.mapNotNull { a ->
            val label = a.title?.toString() ?: return@mapNotNull null
            if (a.actionIntent == null) return@mapNotNull null
            IslandAction(label) { sendQuietly(a.actionIntent) }
        }
    }

    /** Bildirimdeki serbest metinli yanıt eylemini bul (mesajlaşma uygulamaları). */
    private fun findReply(n: Notification): ((String) -> Boolean)? {
        val act = n.actions?.firstOrNull { a ->
            a.remoteInputs?.any { it.allowFreeFormInput } == true
        } ?: return null
        val inputs = act.remoteInputs ?: return null
        val ri = inputs.first { it.allowFreeFormInput }
        val pi = act.actionIntent ?: return null
        return { reply ->
            try {
                val intent = Intent()
                val bundle = Bundle()
                bundle.putCharSequence(ri.resultKey, reply)
                RemoteInput.addResultsToIntent(inputs, intent, bundle)
                pi.send(this, 0, intent)
                true
            } catch (e: Exception) {
                false
            }
        }
    }

    private fun sendQuietly(pi: android.app.PendingIntent?) {
        try {
            pi?.send()
        } catch (e: Exception) {
        }
    }

    private fun smallIcon(n: Notification): Drawable? = try {
        n.smallIcon?.loadDrawable(this)?.mutate()
    } catch (e: Exception) {
        null
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg
    }

    // ---- Müzik -------------------------------------------------------------------

    private fun bindSessions(list: List<MediaController>) {
        val current = list.map { it.sessionToken }.toSet()
        val gone = bound.keys.filter { it !in current }
        for (tok in gone) {
            bound.remove(tok)?.let { (c, cb) -> c.unregisterCallback(cb) }
        }
        for (c in list) {
            val tok = c.sessionToken
            if (bound.containsKey(tok)) continue
            val cb = MediaCb(c)
            c.registerCallback(cb)
            bound[tok] = c to cb
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) announce(c)
        }
        if (bound.isEmpty()) lastMediaKey = ""
    }

    private inner class MediaCb(private val c: MediaController) : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            if (state?.state == PlaybackState.STATE_PLAYING) announce(c)
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) announce(c)
        }
    }

    private fun announce(c: MediaController) {
        if (!Prefs.media(this)) return
        val md = c.metadata ?: return
        val title = md.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: return
        val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        val key = c.packageName + "|" + title + "|" + artist
        if (key == lastMediaKey) return
        lastMediaKey = key

        val art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
        controller?.show(
            IslandItem(
                key = key,
                title = title,
                text = artist,
                icon = art?.let { BitmapDrawable(resources, it) },
                kind = Kind.MEDIA,
                controller = c,
                onClick = { sendQuietly(c.sessionActivity) },
            )
        )
    }
}
