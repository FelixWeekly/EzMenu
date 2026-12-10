package com.ezmenu.app.data.repository

import com.ezmenu.app.data.local.dao.RecipeDao
import java.time.YearMonth
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

class RecipeCategories(
    recipes: RecipeDao,
    private val settings: SettingsRepository,
    private val currentMonth: () -> YearMonth = { YearMonth.now() },
) {
    private val catalog = combine(settings.recipeCategoryCreations, recipes.categories()) { saved, used ->
        (saved + used).distinctBy { it.name }.filter { isCategoryName(it.name) }.sortedBy { it.createdAt }
    }
    val names = catalog.map { entries -> entries.map { it.name } }.distinctUntilChanged()
    private val calendarMonth = flow {
        while (true) {
            emit(currentMonth())
            delay(60_000 - System.currentTimeMillis().mod(60_000L))
        }
    }.distinctUntilChanged()
    val rankedNames = combine(names, settings.recipeCategoryViews, calendarMonth) { names, views, month ->
        views.ordered(names, month)
    }.distinctUntilChanged()

    suspend fun add(input: String): String {
        val name = input.trim()
        require(isCategoryName(name))
        val existing = catalog.first().firstOrNull { it.name.trim() == name }
        return settings.saveRecipeCategory(existing?.name ?: name, existing?.createdAt ?: System.currentTimeMillis())
    }

    suspend fun recordView(name: String) {
        val names = names.first()
        if (name in names) settings.recordRecipeCategoryView(name, names, currentMonth())
    }

    companion object {
        const val UNCATEGORIZED = "全部"
        const val UNCATEGORIZED_LABEL = "未分类"
        val presets = listOf("家常菜", "快手便当", "元气早餐", "轻卡减脂", "旬味暖炖", "空气炸锅", "周末宴客")

        fun isCategoryName(name: String): Boolean = name.trim() !in
            listOf("", UNCATEGORIZED, UNCATEGORIZED_LABEL, "所有分类")
    }
}
