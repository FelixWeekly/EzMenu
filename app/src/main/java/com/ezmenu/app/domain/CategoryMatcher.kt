package com.ezmenu.app.domain

import java.text.Normalizer
import kotlin.math.abs

/** Only suggestions use these keys. Category identity and spelling stay unchanged. */
internal class CategoryMatcher(names: List<String>) {
    private class Entry(val name: String) {
        val key = Normalizer.normalize(name, Normalizer.Form.NFKC).lowercase()
            .filter { it.isLetterOrDigit() }
        val canonical = key.replace("早饭", "早餐").replace("午饭", "午餐")
            .replace("晚饭", "晚餐").replace("宵夜", "夜宵")
    }

    private enum class Match { FORMATTING, ALIAS, CONTAINS, TYPO, SHARED_PHRASE }

    private val entries = names.distinct().map(::Entry)

    fun suggestions(input: String): List<String> {
        val name = input.trim()
        if (name.isEmpty() || entries.any { it.name.trim() == name }) return emptyList()
        val query = Entry(name)
        if (query.key.isEmpty()) return emptyList()
        return entries.mapNotNull { entry -> match(query, entry)?.let { it to entry } }
            // Stable ties follow the catalog's creation order.
            .sortedWith(compareBy<Pair<Match, Entry>> { it.first }
                .thenBy { abs(it.second.canonical.length - query.canonical.length) })
            .take(3).map { it.second.name }
    }

    private fun match(query: Entry, candidate: Entry): Match? {
        if (query.key == candidate.key) return Match.FORMATTING
        val a = query.canonical
        val b = candidate.canonical
        if (a == b) return Match.ALIAS
        if (minOf(a.length, b.length) < 2) return null
        if (a in b || b in a) return Match.CONTAINS

        // One insertion, deletion, substitution or adjacent swap. Never match 早餐
        // with 晚餐 just because they differ by one character.
        val length = maxOf(a.length, b.length)
        if (length < 3) return null
        val prefix = a.commonPrefixWith(b).length
        val suffix = a.commonSuffixWith(b).length
        if (abs(a.length - b.length) <= 1 && prefix + suffix >= length - 1) return Match.TYPO
        if (a.length == b.length && prefix + suffix == length - 2 &&
            a[prefix] == b[prefix + 1] && a[prefix + 1] == b[prefix]) return Match.TYPO

        // Short names can move a whole phrase, e.g. 轻卡减脂 / 减脂餐.
        if (length <= 4 && a.windowed(2).any { it in b }) return Match.SHARED_PHRASE
        // For longer names require a shared prefix or suffix covering at least half.
        return if (maxOf(prefix, suffix) * 2 >= length) Match.SHARED_PHRASE else null
    }
}
