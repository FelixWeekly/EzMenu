package com.ezmenu.app.domain

import java.text.Normalizer

/** Match every term, allowing the terms to occur in different fields of the same record. */
internal class SearchQuery(input: String) {
    enum class Match { TITLE, TITLE_PART, PINYIN_TITLE, PINYIN_PART, FIELD, PINYIN_FIELD, ALIAS, TYPO }

    private class Term(val text: String) {
        val pinyin = PinyinTerm.from(text)
        // A lone “土” must not match “马铃薯” just because the whole word means “土豆”.
        val canonical = canonicalize(text).takeIf { key -> aliases.values.any { it in key } }
        // Select replacements once, rather than transliterating every synonym for every row.
        private val replacements = buildList {
            if (pinyin != null) for ((alias, name) in aliases) {
                if (pinyin.containsWord(name)) add(alias to name)
                if (pinyin.containsWord(alias)) add(name to alias)
            }
        }

        fun matchesAlias(field: String): Boolean {
            if (canonical != null) return canonical in canonicalize(field)
            if (pinyin == null || replacements.isEmpty()) return false
            val expanded = replacements.fold(field) { value, (from, to) -> value.replace(from, to) }
            return expanded != field && pinyin.match(expanded) != null
        }

        // Quantities, IDs, literal punctuation and short keywords need exact matches.
        val allowTypo = text.length in 3..32 && text.all(Char::isLetter)
    }

    private val terms = normalize(input).split(separators).filter(String::isNotEmpty).distinct().map(::Term)

    fun match(title: String, fields: List<String> = emptyList()): Match? {
        val heading = normalize(title)
        if (terms.size == 1 && heading == terms.first().text) return Match.TITLE
        val others = fields.map(::normalize)
        var weakest = Match.TITLE_PART
        for (term in terms) {
            val titleMatch = when {
                term.text in heading -> Match.TITLE_PART
                else -> term.pinyin?.match(heading)
            }
            val rank = when {
                titleMatch != null -> titleMatch
                others.any { term.text in it } -> Match.FIELD
                term.pinyin != null && others.any { term.pinyin.match(it) != null } -> Match.PINYIN_FIELD
                term.matchesAlias(heading) || others.any(term::matchesAlias) -> Match.ALIAS
                term.allowTypo && (near(term.text, heading) || others.any { near(term.text, it) }) -> Match.TYPO
                else -> return null
            }
            weakest = maxOf(weakest, rank)
        }
        return weakest
    }

    private companion object {
        val separators = Regex("[\\s\\p{Z}]+")
        fun normalize(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase()
        val aliases = mapOf("西红柿" to "番茄", "马铃薯" to "土豆", "青瓜" to "黄瓜",
            "早饭" to "早餐", "午饭" to "午餐", "晚饭" to "晚餐", "宵夜" to "夜宵")
        fun canonicalize(value: String) = aliases.entries.fold(value) { text, (alias, name) ->
            text.replace(alias, name)
        }

        // One edit within a substring. Compare the suffix after the first mismatch
        // instead of allocating a distance matrix for every ingredient or long note.
        fun near(term: String, field: String): Boolean {
            val n = term.length
            for (start in 0..field.length - n + 1) {
                var i = 0
                while (i < n && start + i < field.length && term[i] == field[start + i]) i++
                if (i == n) return true
                val at = start + i
                // Dropping either end turns e.g. 红烧肉 into a match for plain 红烧.
                if (i in 1 until n - 1 && field.regionMatches(at, term, i + 1, n - i - 1)) return true
                if (at >= field.length || !field[at].isLetter()) continue
                if (field.regionMatches(at + 1, term, i + 1, n - i - 1) ||
                    field.regionMatches(at + 1, term, i, n - i)) return true
                if (i + 1 < n && at + 1 < field.length && field[at] == term[i + 1] &&
                    field[at + 1] == term[i] && field.regionMatches(at + 2, term, i + 2, n - i - 2)) return true
            }
            return false
        }
    }
}
