package com.example.island

import java.util.Locale

/** Türkçe cihazda Türkçe, diğerlerinde İngilizce. */
fun tr(turkish: String, english: String): String =
    if (Locale.getDefault().language == "tr") turkish else english
