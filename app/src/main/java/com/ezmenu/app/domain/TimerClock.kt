package com.ezmenu.app.domain

interface TimerClock {
    fun elapsedMillis(): Long
    fun wallMillis(): Long
    fun bootCount(): Int
}

object TimerMath {
    fun remaining(storedMillis: Long, deadline: Long?, now: Long, running: Boolean): Long =
        (if (running && deadline != null) deadline - now else storedMillis).coerceAtLeast(0)
}

fun stepDurationLabel(seconds: Int): String {
    val minutes = seconds / 60
    val remainder = seconds % 60
    return when {
        minutes == 0 -> "$seconds 秒"
        remainder == 0 -> "$minutes 分钟"
        else -> "$minutes 分 $remainder 秒"
    }
}
