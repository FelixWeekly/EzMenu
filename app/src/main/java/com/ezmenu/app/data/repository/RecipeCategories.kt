package com.ezmenu.app.data.repository

import androidx.room.withTransaction
import com.ezmenu.app.data.local.EzMenuDatabase
import com.ezmenu.app.data.local.dao.RecipeCategoryCreation
import com.ezmenu.app.data.local.entity.AppMeta
import java.time.YearMonth
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

// Keep the v1.3 settings representation for older archives. On first write the database
// becomes authoritative so the list, ranking, recipes and drafts commit together.
internal data class CategoryState(
    val saved: List<RecipeCategoryCreation>,
    val views: MonthlyCategoryViews,
) {
    fun encode(): JSONObject {
        val times = JSONObject()
        saved.forEach { times.put(it.name, it.createdAt) }
        val ranking = JSONObject().put("month", views.month?.toString())
            .put("order", JSONArray(views.startingOrder)).put("counts", JSONObject(views.counts))
        return JSONObject().put(NAMES, JSONArray(saved.map { it.name }).toString())
            .put(TIMES, times.toString()).put(VIEWS, ranking.toString())
    }

    companion object {
        const val KEY = "recipe.categories.v1"
        const val NAMES = "recipe_categories"
        const val TIMES = "recipe_category_created_at"
        const val VIEWS = "recipe_category_views"

        fun decode(value: JSONObject): CategoryState {
            val names = runCatching { JSONArray(value.optString(NAMES, "[]")) }.getOrDefault(JSONArray())
            val times = runCatching { JSONObject(value.optString(TIMES, "{}")) }.getOrDefault(JSONObject())
            val saved = List(names.length()) {
                val name = names.optString(it)
                RecipeCategoryCreation(name, times.optLong(name, Long.MIN_VALUE))
            }
            val ranking = runCatching { JSONObject(value.getString(VIEWS)) }.getOrNull()
            val month = ranking?.optString("month")?.takeIf { it.isNotBlank() }
                ?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
            val order = ranking?.optJSONArray("order") ?: JSONArray()
            val counts = ranking?.optJSONObject("counts") ?: JSONObject()
            return CategoryState(saved, MonthlyCategoryViews(month,
                List(order.length()) { order.optString(it) },
                counts.keys().asSequence().associateWith { counts.optLong(it).coerceAtLeast(0L) }))
        }
    }
}

class RecipeCategories(
    private val db: EzMenuDatabase,
    private val settings: SettingsRepository,
    private val currentMonth: () -> YearMonth = { YearMonth.now() },
) {
    private val journal = db.journalDao()
    private val recipes = db.recipeDao()

    private suspend fun readState(legacy: CategoryState? = null): CategoryState =
        journal.meta(CategoryState.KEY)?.let { CategoryState.decode(JSONObject(it)) }
            ?: legacy ?: settings.legacyCategories.first()

    private suspend fun save(state: CategoryState) =
        journal.saveMeta(AppMeta(CategoryState.KEY, state.encode().toString()))

    private suspend fun catalog(state: CategoryState) = (state.saved + recipes.categories())
        .filter { isCategoryName(it.name) }.distinctBy { it.name }.sortedBy { it.createdAt }

    private val categories = combine(db.invalidationTracker.createFlow("app_meta", "recipes"),
        settings.legacyCategories) { _, legacy ->
        db.withTransaction {
            val state = readState(legacy)
            catalog(state).map { it.name } to state.views
        }
    }.distinctUntilChanged()
    val names = categories.map { it.first }.distinctUntilChanged()
    private val calendarMonth = flow {
        while (true) {
            emit(currentMonth())
            delay(60_000 - System.currentTimeMillis().mod(60_000L))
        }
    }.distinctUntilChanged()
    val rankedNames = combine(categories, calendarMonth) { (names, views), month ->
        views.ordered(names, month)
    }.distinctUntilChanged()

    suspend fun add(input: String): String = db.withTransaction {
        val name = input.trim()
        require(isAvailableName(name))
        val state = readState()
        val entry = catalog(state).firstOrNull { it.name.trim() == name }
            ?: RecipeCategoryCreation(name, System.currentTimeMillis())
        if (entry !in state.saved) save(state.copy(saved = state.saved + entry))
        entry.name
    }

    suspend fun rename(name: String, input: String) = replace(name, input.trim())
    suspend fun delete(name: String) = replace(name, null)

    private suspend fun replace(name: String, replacement: String?) = db.withTransaction {
        require(isCategoryName(name))
        val state = readState()
        val catalog = catalog(state)
        val old = requireNotNull(catalog.find { it.name == name }) { "分类已不存在" }
        if (replacement != null) {
            require(isAvailableName(replacement))
            require(catalog.none { it.name.trim() == replacement }) { "已有同名分类" }
        }
        val target = replacement ?: UNCATEGORIZED
        // Includes trashed rows. Built-ins, cooking sessions and meal snapshots stay intact.
        recipes.replaceCategory(name, target)
        // Android 8 does not guarantee SQLite JSON functions. Only rewrite the top-level
        // category, preserving unknown fields, timestamps and free-form text verbatim.
        for (key in journal.draftKeys()) {
            val draft = journal.draft(key) ?: continue
            val updated = updatePayload(draft.payload, name, target)
            if (updated != draft.payload) journal.updateDraftPayload(key, updated)
        }
        val saved = state.saved.toMutableList()
        val index = saved.indexOfFirst { it.name == name }
        saved.removeAll { it.name == name }
        if (replacement != null) saved.add(if (index < 0) saved.size else index, old.copy(name = replacement))
        save(CategoryState(saved, state.views.replace(name, replacement)))
    }

    suspend fun recordView(name: String) = db.withTransaction {
        val state = readState()
        val names = catalog(state).map { it.name }
        if (name in names) save(state.copy(views = state.views.record(name, names, currentMonth())))
    }

    companion object {
        const val UNCATEGORIZED = "全部"
        const val UNCATEGORIZED_LABEL = "未分类"
        val presets = listOf("家常菜", "快手便当", "元气早餐", "轻卡减脂", "旬味暖炖", "空气炸锅", "周末宴客")

        internal fun updatePayload(payload: String, name: String, target: String): String {
            val json = JSONObject(payload)
            return if (json.optString("category") == name) json.put("category", target).toString() else payload
        }

        fun isCategoryName(name: String): Boolean = name.trim() !in
            listOf("", UNCATEGORIZED, UNCATEGORIZED_LABEL, "所有分类")

        fun isAvailableName(name: String) = isCategoryName(name) && name.trim() != "全部食谱"
    }
}
