package com.example.core.common

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow

object Formatters {
    private val dateFormat = ThreadLocal.withInitial {
        SimpleDateFormat("MMM dd, yyyy · HH:mm", Locale.getDefault())
    }

    fun bytes(bytes: Long): String {
        if (bytes < 0) return "—"
        if (bytes < 1024) return "$bytes B"
        val exp = (ln(bytes.toDouble()) / ln(1024.0)).toInt().coerceAtMost(5)
        val unit = "KMGTPE"[exp - 1]
        val value = bytes / 1024.0.pow(exp.toDouble())
        return String.format(Locale.US, "%.1f %sB", value, unit)
    }

    fun speed(bytesPerSecond: Long): String {
        if (bytesPerSecond <= 0L) return "0 B/s"
        return "${bytes(bytesPerSecond)}/s"
    }

    fun eta(remainingSeconds: Long): String {
        if (remainingSeconds <= 0L) return "< 1s"
        val mins = remainingSeconds / 60
        val secs = remainingSeconds % 60
        return when {
            mins >= 60 -> "${mins / 60}h ${mins % 60}m"
            mins > 0 -> "${mins}m ${secs}s"
            else -> "${secs}s"
        }
    }

    fun dateTime(millis: Long): String {
        if (millis <= 0L) return "—"
        return dateFormat.get()?.format(Date(millis)) ?: "—"
    }

    fun posixModeToString(mode: Int): String {
        val type = when (mode and 0xF000) {
            0x4000 -> 'd'
            0xA000 -> 'l'
            else -> '-'
        }
        val chars = charArrayOf(
            type,
            if ((mode and 0b100_000_000) != 0) 'r' else '-',
            if ((mode and 0b010_000_000) != 0) 'w' else '-',
            if ((mode and 0b001_000_000) != 0) 'x' else '-',
            if ((mode and 0b000_100_000) != 0) 'r' else '-',
            if ((mode and 0b000_010_000) != 0) 'w' else '-',
            if ((mode and 0b000_001_000) != 0) 'x' else '-',
            if ((mode and 0b000_000_100) != 0) 'r' else '-',
            if ((mode and 0b000_000_010) != 0) 'w' else '-',
            if ((mode and 0b000_000_001) != 0) 'x' else '-'
        )
        return String(chars)
    }
}
