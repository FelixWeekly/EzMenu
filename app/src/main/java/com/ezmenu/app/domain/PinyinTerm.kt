package com.ezmenu.app.domain

import java.text.Normalizer
import me.majiajie.tinypinyin.Pinyin

/** An alphabetic search term, prepared once per query. No recipe data is cached or persisted. */
internal class PinyinTerm private constructor(private val key: String) {
    companion object {
        fun from(text: String): PinyinTerm? {
            if (text.length < 2 || !text.all { it in 'a'..'z' || it in "āáǎàēéěèīíǐìōóǒòūúǔùüǖǘǚǜ" }) return null
            // TinyPinyin uses V for ü. Accept both keyboard and tone-marked spellings.
            val plain = Normalizer.normalize(text, Normalizer.Form.NFD)
                .replace("u\u0308", "v")
                .filter { it in 'a'..'z' }
            return PinyinTerm(plain.uppercase())
        }
    }

    /** Only expand a synonym when its entire reading occurs in this query. */
    fun containsWord(word: String): Boolean {
        val readings = word.indices.map { syllable(word, it) }
        return readings.joinToString("") { it.take(1) } in key || readings.joinToString("") in key
    }

    /** Start only at a syllable boundary, so e.g. “an” does not match the end of “fan”. */
    fun match(text: String): SearchQuery.Match? {
        for (start in text.indices) {
            if (!Pinyin.isChinese(text[start])) continue
            val first = syllable(text, start)
            if (first[0] != key[0]) continue

            // Walk the two spellings together. Stop as soon as both diverge,
            // without building two transliterations of every ingredient and journal note.
            var full = 0
            var initials = 0
            for (index in start until text.length) {
                val reading = when {
                    index == start -> first
                    text[index].isWhitespace() -> continue
                    Pinyin.isChinese(text[index]) -> syllable(text, index)
                    else -> break
                }
                full = if (full >= 0 && key.startsWith(reading, full)) full + reading.length else -1
                initials = if (initials >= 0 && key[initials] == reading[0]) initials + 1 else -1
                if (full == key.length || initials == key.length) {
                    return if (start == 0 && index == text.lastIndex) SearchQuery.Match.PINYIN_TITLE
                    else SearchQuery.Match.PINYIN_PART
                }
                if (full < 0 && initials < 0) break
            }
        }
        return null
    }

    // Context-dependent readings in common dish names and cooking instructions.
    private fun syllable(text: String, index: Int): String {
        val char = text[index]
        when (char) {
            '重' -> if (text.getOrNull(index + 1) == '庆') return "CHONG"
            '咖' -> if (text.getOrNull(index + 1) == '喱') return "GA"
            '调' -> if (text.getOrNull(index - 1) == '烹' ||
                text.getOrNull(index + 1)?.let { it in "味料汁匀制和酱" } == true) return "TIAO"
            '烙' -> if (text.getOrNull(index + 1)?.let { it in "饼馍面" } == true) return "LAO"
        }
        return Pinyin.toPinyin(char)
    }
}
