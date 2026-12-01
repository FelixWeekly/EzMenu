package com.ezmenu.app.domain

import java.util.Locale

/** LIKE 的参数按用户输入的字面内容匹配，不把 % 和 _ 当成通配符。 */
fun searchPattern(query: String): String = "%" + query.trim()
    .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

fun initialServings(saved: Int?, preferred: Int): Int =
    ServingsRules.clampDetail(saved ?: preferred)

fun cookingStepIndex(requested: Int, count: Int): Int? =
    if (count <= 0) null else requested.coerceIn(0, count - 1)

data class SavedRecipeResult(val recipeId: Long, val isDraft: Boolean)

data class RecipeIngredients(val id: Long, val names: List<String>)

data class IngredientMatch(
    val recipeId: Long,
    val available: List<String>,
    val missing: List<String>,
    val explicitHits: Int,
)

object IngredientRecommendations {
    private val staples = mapOf(
        "盐" to setOf("盐", "食盐", "海盐", "粗粒海盐", "天然海盐", "研磨海盐", "细盐", "粗盐"),
        "油" to setOf("油", "食用油", "植物油", "普通食用油"),
        "水" to setOf("水", "清水", "饮用水", "温水", "热水", "凉水", "开水"),
    ).flatMap { (kind, names) -> names.map { it to kind } }.toMap()

    private fun normalize(name: String): String {
        val value = name.trim().lowercase(Locale.ROOT).replace("番茄", "西红柿").replace("嫩豆腐", "豆腐")
        return staples[value] ?: value
    }

    fun distinctNames(names: List<String>): List<String> =
        names.map(String::trim).filter(String::isNotEmpty).distinctBy(::normalize)

    fun parseInput(text: String): List<String> = distinctNames(text.split(',', '，', '、', '\n', '\r'))

    private val derivedTypes = setOf('酱', '醋', '油', '汁', '粉', '奶', '酒', '面', '丸')

    private fun matches(selected: String, required: String): Boolean {
        if (selected == required) return true
        // A generic oil or salt must not match 酱油、无盐黄油 or a seasoned sauce.
        if (selected in staples || required in staples) return false
        if (selected.last() != required.last() && (selected.last() in derivedTypes || required.last() in derivedTypes)) return false
        return required.contains(selected) || selected.contains(required)
    }

    fun match(candidates: List<RecipeIngredients>, leftovers: List<String>, includeStaples: Boolean): List<IngredientMatch> {
        val selected = distinctNames(leftovers).map(::normalize)
        if (selected.isEmpty()) return emptyList()
        return candidates.mapNotNull { candidate ->
            val names = distinctNames(candidate.names.flatMap { it.split("与", "、", " 和 ") })
            val hits = mutableSetOf<String>()
            val (available, missing) = names.partition { name ->
                val required = normalize(name)
                val matched = selected.filter { matches(it, required) }
                hits.addAll(matched)
                matched.isNotEmpty() || (includeStaples && required in staples)
            }
            if (hits.isEmpty()) null else IngredientMatch(candidate.id, available, missing, hits.size)
        }.sortedWith(compareBy<IngredientMatch> { it.missing.size }
            .thenByDescending { it.explicitHits }.thenBy { it.recipeId })
    }

    fun rank(candidates: List<RecipeIngredients>, leftovers: List<String>): List<Long> =
        match(candidates, leftovers, includeStaples = false).map { it.recipeId }
}
