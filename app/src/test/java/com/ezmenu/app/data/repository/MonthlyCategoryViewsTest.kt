package com.ezmenu.app.data.repository

import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

class MonthlyCategoryViewsTest {
    private val december = YearMonth.of(2026, 12)
    private val january = december.plusMonths(1)
    private val names = listOf("早餐", "家常菜", "简餐")

    @Test fun startsWithCreationOrderAndUsesItForTies() {
        val empty = MonthlyCategoryViews()
        assertEquals(names, empty.ordered(names, december))

        val first = empty.record("简餐", names, december)
        assertEquals(listOf("简餐", "早餐", "家常菜"), first.ordered(names, december))
        val tied = first.record("早餐", names, december)
        assertEquals(listOf("早餐", "简餐", "家常菜"), tied.ordered(names, december))
    }

    @Test fun renamingKeepsRankAndDeletingResetsItEvenIfRecreated() {
        val view = MonthlyCategoryViews().record(names.last(), names, december)
        val renamed = view.replace(names.last(), "新名字")
        val updated = names.dropLast(1) + "新名字"
        assertEquals(updated, renamed.startingOrder)
        assertEquals("新名字", renamed.ordered(updated, january).first())
        val deleted = renamed.replace("新名字", null)
        assertEquals(emptyMap<String, Long>(), deleted.counts)
        assertEquals(updated, deleted.ordered(updated, december))
    }

    @Test fun newMonthKeepsLastOrderForTiesAndStartsItsOwnCounts() {
        val previous = MonthlyCategoryViews().record("简餐", names, december).record("简餐", names, december)
        val changedNames = listOf("早餐", "简餐", "便当")
        assertEquals(listOf("简餐", "早餐", "便当"), previous.ordered(changedNames, january))
        assertEquals(changedNames, previous.ordered(changedNames, january.plusMonths(1)))

        val first = previous.record("早餐", changedNames, january)
        assertEquals(mapOf("早餐" to 1L), first.counts)
        assertEquals(listOf("早餐", "简餐", "便当"), first.ordered(changedNames, january))
        val tied = first.record("简餐", changedNames, january)
        assertEquals(listOf("简餐", "早餐", "便当"), tied.ordered(changedNames, january))
    }
}
