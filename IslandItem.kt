package com.example.island

import android.graphics.drawable.Drawable
import android.media.session.MediaController

enum class Kind { NOTIFICATION, MEDIA, CALL, ALARM, TIMER, SYSTEM, PAYMENT, NAV }

/** Kartın altındaki düğme (Cevapla, Reddet, Kapat...). */
data class IslandAction(
    val label: String,
    val keepOpen: Boolean = false,
    val run: () -> Unit,
)

/** Adada gösterilecek tek bir kart. Yalnızca bellekte yaşar, hiçbir yere kaydedilmez. */
data class IslandItem(
    val key: String,
    val title: String,
    val text: String,
    val icon: Drawable?,
    val kind: Kind = Kind.NOTIFICATION,
    val controller: MediaController? = null,
    val onClick: (() -> Unit)? = null,
    val actions: List<IslandAction> = emptyList(),
    val reply: ((String) -> Boolean)? = null,
    /** Arama/alarm gibi: kullanıcı ilgilenene kadar açık kalır. */
    val sticky: Boolean = false,
    val peekMs: Long? = null,
    val stackPos: Int = 0,
    val stackSize: Int = 1,
)
