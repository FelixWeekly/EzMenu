package com.ezmenu.app.domain

import com.ezmenu.app.domain.SearchQuery.Match
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchQueryTest {
    @Test fun pinyinFindsRecipesWithInitialsFullSpellingAndSyllables() {
        for (query in listOf("fqcd", "ＦＱＣＤ", "fanqiechaodan", "FanQieChaoDan", "fānqiéchǎodàn")) {
            assertEquals(query, Match.PINYIN_TITLE, SearchQuery(query).match("番茄炒蛋"))
            assertEquals(query, Match.PINYIN_PART, SearchQuery(query).match("家常番茄炒蛋盖饭"))
            assertNull(query, SearchQuery(query).match("青椒炒蛋"))
        }
        for (query in listOf("fan qie chao dan", "fq 炒蛋", "番茄 chaodan", "qieChao", "fq")) {
            assertEquals(query, Match.PINYIN_PART, SearchQuery(query).match("番茄炒蛋"))
        }
        assertEquals(Match.PINYIN_TITLE, SearchQuery("yxrs").match("鱼香肉丝"))
        assertEquals(Match.PINYIN_TITLE, SearchQuery("hongshaoniurou").match("红烧牛肉"))
        assertEquals(Match.PINYIN_TITLE, SearchQuery("danchaofan").match("蛋炒饭"))
    }

    @Test fun pinyinExpandsWholeAliasesInBothDirections() {
        for (query in listOf("fqcd", "fanqiechaodan", "fanqie chaodan")) {
            assertEquals(Match.ALIAS, SearchQuery(query).match("无油西红柿炒蛋"))
        }
        assertEquals(Match.ALIAS, SearchQuery("xhscd").match("番茄炒蛋"))
        assertEquals(Match.ALIAS, SearchQuery("tudou").match("汤", listOf("马铃薯")))
        assertNull(SearchQuery("hong").match("番茄"))
    }

    @Test fun pinyinReadsCookingPhrasesAndUmlauts() {
        for ((query, name) in listOf("cqxm" to "重庆小面", "chongqingxiaomian" to "重庆小面",
            "galijifan" to "咖喱鸡饭", "tiaoliao" to "调料", "laobing" to "烙饼",
            "lv dou" to "绿豆", "lǜdòu" to "绿豆", "lüdou" to "绿豆")) {
            assertNotNull(query, SearchQuery(query).match(name))
        }
    }

    @Test fun pinyinRespectsFieldsSyllableBoundariesAndLiteralMatches() {
        val search = SearchQuery("fqcd")
        assertEquals(Match.TITLE, search.match("FQCD"))
        assertEquals(Match.PINYIN_FIELD, search.match("晚餐", listOf("番茄炒蛋")))
        assertEquals(Match.PINYIN_FIELD, SearchQuery("niurou ks").match("牛肉面", listOf("快手")))
        assertNull(search.match("番茄", listOf("炒蛋")))
        assertNull(search.match("番茄123炒蛋"))
        assertNull(SearchQuery("an").match("番茄"))
        assertNull(SearchQuery("f").match("番茄"))
        assertNull(SearchQuery("fqcd1").match("番茄炒蛋"))
        assertNull(SearchQuery("fqcd%").match("番茄炒蛋"))
        assertTrue(Match.TITLE < Match.PINYIN_TITLE && Match.PINYIN_TITLE < Match.PINYIN_PART)
    }

    @Test fun normalizesWidthCaseAndWhitespaceAndRequiresEveryTerm() {
        val search = SearchQuery("  ｓＯＵＰ　番茄   高蛋白  ")
        assertEquals(Match.FIELD, search.match("Tomato Soup", listOf("番茄", "高蛋白")))
        assertNull(search.match("Tomato Soup", listOf("番茄")))
        assertEquals(Match.TITLE, SearchQuery("COFFEE").match("Ｃoffee"))
    }

    @Test fun distinguishesTitleOtherFieldsAliasesAndTypos() {
        val search = SearchQuery("番茄炒蛋")
        assertEquals(Match.TITLE, search.match("番茄炒蛋"))
        assertEquals(Match.TITLE_PART, search.match("家常番茄炒蛋"))
        assertEquals(Match.FIELD, search.match("晚餐", listOf("番茄炒蛋")))
        assertEquals(Match.ALIAS, search.match("西红柿炒蛋"))
        assertEquals(Match.TYPO, search.match("番茄炒鸡蛋"))
        assertEquals(Match.ALIAS, SearchQuery("马铃薯").match("土豆炖肉"))
        assertNull(search.match("番茄", listOf("炒蛋")))
    }

    @Test fun toleratesOneSubstitutionInsertionDeletionOrSwapWithinLongerText() {
        for (query in listOf("番茄抄蛋", "番茄蛋", "番茄快炒蛋", "番炒茄蛋")) {
            assertEquals(query, Match.TYPO, SearchQuery(query).match("家常番茄炒蛋盖饭"))
        }
        assertEquals(Match.TYPO, SearchQuery("chikcen").match("grilled chicken"))
        assertNull(SearchQuery("番茄酱汁").match("番茄炒蛋"))
        assertNull(SearchQuery("红烧肉").match("红烧"))
    }

    @Test fun shortTermsNumbersAndLiteralSymbolsNeverBecomeWildcards() {
        assertNull(SearchQuery("牛肉").match("猪肉"))
        assertNull(SearchQuery("葱").match("姜"))
        assertNull(SearchQuery("土").match("马铃薯"))
        assertNull(SearchQuery("草稿123甲").match("草稿123乙"))
        assertNull(SearchQuery("10%").match("100"))
        for (term in listOf("%", "_", "\\", "%_\\")) {
            assertNull(SearchQuery(term).match("其他"))
            assertEquals(Match.TITLE_PART, SearchQuery(term).match("100%_\\完成"))
        }
    }
}
