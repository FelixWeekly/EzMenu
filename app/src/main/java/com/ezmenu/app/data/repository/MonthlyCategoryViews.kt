package com.ezmenu.app.data.repository

import java.time.YearMonth

internal data class MonthlyCategoryViews(
    val month: YearMonth? = null,
    val startingOrder: List<String> = emptyList(),
    val counts: Map<String, Long> = emptyMap(),
) {
    fun ordered(names: List<String>, currentMonth: YearMonth): List<String> {
        val available = names.toSet()
        val base = (startingOrder + names).filter { it in available }.distinct()
        return when (month) {
            currentMonth, currentMonth.minusMonths(1) -> base.sortedByDescending { counts[it] ?: 0L }
            else -> names
        }
    }

    fun replace(name: String, replacement: String?): MonthlyCategoryViews {
        val updated = counts.toMutableMap()
        val count = updated.remove(name)
        if (replacement != null) {
            updated.remove(replacement)
            if (count != null) updated[replacement] = count
        }
        return copy(
            startingOrder = startingOrder.filterNot { it == replacement }
                .mapNotNull { if (it == name) replacement else it },
            counts = updated,
        )
    }

    fun record(name: String, names: List<String>, currentMonth: YearMonth): MonthlyCategoryViews {
        val current = if (month == currentMonth) this
            else MonthlyCategoryViews(month = currentMonth, startingOrder = ordered(names, currentMonth))
        val count = current.counts[name] ?: 0L
        return current.copy(counts = current.counts + (name to (count.coerceAtMost(Long.MAX_VALUE - 1) + 1)))
    }
}
