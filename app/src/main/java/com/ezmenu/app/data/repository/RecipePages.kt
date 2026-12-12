package com.ezmenu.app.data.repository

import com.ezmenu.app.data.local.EzMenuDatabase
import com.ezmenu.app.data.local.relation.RecipeListing
import com.ezmenu.app.domain.searchPattern
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** Retain rows while growing a window. A database change rebuilds the visible window in one read. */
@OptIn(ExperimentalCoroutinesApi::class)
fun EzMenuDatabase.browsePages(
    limits: Flow<Int>, query: String = "", scope: Int = 1, mode: String = "all",
    category: String = "", sort: String = "updated",
): Flow<List<RecipeListing>> {
    val pattern = searchPattern(query)
    val tables = listOf("recipes", "ingredients", "tags", "recipe_tags", "cook_logs") +
        if (mode == "drafts") listOf("editor_drafts") else emptyList()
    return invalidationTracker.createFlow(*tables.toTypedArray())
        .flatMapLatest {
            flow {
                var rows = emptyList<RecipeListing>()
                var exhausted = false
                limits.distinctUntilChanged().collect { limit ->
                    val wanted = limit + 1
                    if (rows.size < wanted && !exhausted) {
                        val count = wanted - rows.size
                        val extra = recipeDao().browse(pattern, scope, mode, category, sort, count, rows.size, hidePending = mode == "drafts").first()
                        rows = rows + extra
                        exhausted = extra.size < count
                    }
                    emit(rows.take(wanted))
                }
            }
        }.flowOn(Dispatchers.Default)
}

/** Auto-saves use structured JSON. Search the edited fields, never the stale published version. */
fun EzMenuDatabase.pendingDrafts(query: String, category: String, limit: Int) =
    journalDao().draftListings(if (query.isBlank() && category.isEmpty()) limit else Int.MAX_VALUE,
        editsOnly = true).map { rows ->
        val term = query.trim()
        if (term.isEmpty() && category.isEmpty()) return@map rows.take(limit)
        buildList {
            for (row in rows) {
                val draft = journalDao().draft(row.listKey.removePrefix("edit:")) ?: continue
                val json = try { org.json.JSONObject(draft.payload) } catch (_: org.json.JSONException) { continue }
                val name = json.optString("category", RecipeCategories.UNCATEGORIZED)
                if (category.isNotEmpty() && name != category) continue
                val ingredients = json.optJSONArray("ingredients")
                val tags = json.optJSONArray("tags")
                if (term.isEmpty() || listOf(row.title, json.optString("story"), name).any { it.contains(term, true) } ||
                    (0 until (ingredients?.length() ?: 0)).any {
                        ingredients?.optJSONObject(it)?.optString("name")?.contains(term, true) == true
                    } || (0 until (tags?.length() ?: 0)).any { tags?.optString(it)?.contains(term, true) == true }) {
                    add(row)
                    if (size >= limit) break
                }
            }
        }
    }.flowOn(Dispatchers.Default)
