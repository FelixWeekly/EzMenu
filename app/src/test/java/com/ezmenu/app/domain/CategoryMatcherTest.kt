package com.ezmenu.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryMatcherTest {
    @Test fun emptyOrExactInputNeedsNoAlternatives() {
        val matcher = CategoryMatcher(listOf(" 早餐 ", "元气早餐", "早餐便当"))
        for (name in listOf("", "   ", "·-", "早餐", " 早餐  ")) {
            assertTrue(matcher.suggestions(name).isEmpty())
        }
        assertTrue(CategoryMatcher(emptyList()).suggestions("元气早餐").isEmpty())
    }

    @Test fun formattingAndAliasesAreOnlyHintsAndKeepOriginalSpelling() {
        val matcher = CategoryMatcher(listOf("ABC早饭便当", "ABC·早餐", "ＡＢＣ 早饭"))
        assertEquals(listOf("ＡＢＣ 早饭", "ABC·早餐", "ABC早饭便当"), matcher.suggestions("abc-早饭"))
        assertEquals(listOf("夜宵"), CategoryMatcher(listOf("夜宵")).suggestions("宵夜"))
    }

    @Test fun findsContainmentInEitherDirectionBeforeWeakerSharedPhrases() {
        val matcher = CategoryMatcher(listOf("健康早餐", "早餐", "元气早餐便当", "午餐"))
        assertEquals(listOf("早餐", "元气早餐便当", "健康早餐"), matcher.suggestions("元气早餐"))
        assertEquals(listOf("早餐", "健康早餐", "元气早餐便当"), matcher.suggestions("早饭"))
    }

    @Test fun findsSingleEditsAndAdjacentSwapsWithoutNeedingASharedPrefix() {
        val matcher = CategoryMatcher(listOf("家常菜"))
        for (name in listOf("家小常菜", "家菜", "家尝菜", "常家菜")) {
            assertEquals(name, listOf("家常菜"), matcher.suggestions(name))
        }
    }

    @Test fun recognizesAMovedPhraseInShortNamesInBothDirections() {
        assertEquals(listOf("轻卡减脂"), CategoryMatcher(listOf("轻卡减脂", "一周减脂计划")).suggestions("减脂餐"))
        assertEquals(listOf("减脂餐"), CategoryMatcher(listOf("减脂餐")).suggestions("轻卡减脂"))
    }

    @Test fun ignoresOneCharacterOverlapAndUnrelatedNames() {
        val matcher = CategoryMatcher(listOf("午餐", "晚饭", "早茶", "低脂沙拉", "餐"))
        for (name in listOf("早餐", "早", "面条", "低糖甜品", "低脂高蛋白便当")) {
            assertTrue(name, matcher.suggestions(name).isEmpty())
        }
    }

    @Test fun onlyThreeClosestDistinctNamesWithCatalogOrderBreakingTies() {
        val matcher = CategoryMatcher(listOf("周末早餐便当", "西式早餐", "早餐粥", "早餐粥", "中式早餐", "早餐饼"))
        assertEquals(listOf("早餐粥", "早餐饼", "西式早餐"), matcher.suggestions("早餐"))
    }
}
