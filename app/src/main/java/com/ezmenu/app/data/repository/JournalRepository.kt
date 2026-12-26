package com.ezmenu.app.data.repository

import com.ezmenu.app.data.local.dao.JournalDao
import com.ezmenu.app.domain.SearchQuery
import com.ezmenu.app.domain.model.RecipeSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import org.json.JSONArray

class JournalRepository(private val dao: JournalDao) {
    fun timeline(recipeId: Long? = null, limit: Int = 60) = dao.timeline(recipeId, limit)
    suspend fun delete(id: Long) = dao.deleteEntry(id)
    fun entry(id: Long) = dao.observeEntry(id)
    fun search(query: String, recipeId: Long?, detachedTitle: String?, limit: Int) =
        dao.searchEntries("%", recipeId, detachedTitle, if (query.isBlank()) limit else Int.MAX_VALUE)
            .matching(query, limit) { row ->
                match(row.recipeTitle.ifBlank { "旧版料理记录" },
                    listOf(row.currentTitle.orEmpty(), row.note, row.nextTime)) != null
            }
    fun dishes(query: String, limit: Int) =
        dao.dishes("%", if (query.isBlank()) limit else Int.MAX_VALUE).matching(query, limit) { dish ->
            match(dish.title.ifBlank { "旧版料理记录" }) != null
        }

    // Retain the timeline order across months, filtering before the requested page limit.
    private fun <T> Flow<List<T>>.matching(query: String, limit: Int, accepts: SearchQuery.(T) -> Boolean): Flow<List<T>> {
        if (query.isBlank()) return this
        return map { rows ->
            val context = currentCoroutineContext()
            val search = SearchQuery(query)
            rows.asSequence().filter { context.ensureActive(); search.accepts(it) }.take(limit).toList()
        }.flowOn(Dispatchers.Default)
    }
    fun hasPublishedRecipe(id: Long) = dao.hasPublishedRecipe(id)
    fun latest(recipeId: Long) = dao.latest(recipeId)
    suspend fun saveReflection(id: Long, note: String, nextTime: String, photos: List<String>) {
        require(photos.size <= 3) { "最多保存三张照片" }
        check(dao.reflection(id, note.trim(), nextTime.trim(), JSONArray(photos).toString()) == 1) { "手记不存在" }
    }
    companion object {
        fun photos(json: String): List<String> = runCatching {
            val a = JSONArray(json); (0 until a.length()).map { a.getString(it) }
        }.getOrDefault(emptyList())
        fun snapshot(json: String?) = json?.let { runCatching { RecipeSnapshot.decode(it) }.getOrNull() }
    }
}
