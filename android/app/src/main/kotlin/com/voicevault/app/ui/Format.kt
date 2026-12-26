package com.voicevault.app.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun formatSize(bytes: Long): String {
    if (bytes < 0) return ""
    if (bytes < 1024) return "$bytes B"
    var value = bytes / 1024.0
    for (unit in listOf("KB", "MB", "GB")) {
        if (value < 1024 || unit == "GB") return String.format(Locale.US, if (value < 10 && unit != "KB") "%.1f %s" else "%.0f %s", value, unit)
        value /= 1024
    }
    error("unreachable")
}

fun formatDate(time: Instant, today: LocalDate = LocalDate.now()): String {
    val date = time.atZone(ZoneId.systemDefault()).toLocalDate()
    return when {
        date == today -> "Today"
        date == today.minusDays(1) -> "Yesterday"
        date.year == today.year -> date.format(DateTimeFormatter.ofPattern("d MMM"))
        else -> date.format(DateTimeFormatter.ofPattern("d MMM yyyy"))
    }
}

fun formatDateTime(time: Instant): String =
    time.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMMM yyyy, h:mm a"))

fun formatDuration(ms: Long): String {
    val seconds = (ms + 500) / 1000
    val (h, m, s) = Triple(seconds / 3600, seconds / 60 % 60, seconds % 60)
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
}

fun files(count: Int) = if (count == 1) "1 file" else "$count files"
