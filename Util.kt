package com.example.island

import android.content.Context

/** dp -> piksel */
fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
