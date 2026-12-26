package com.ezmenu.app.data.repository

import com.ezmenu.app.data.local.EzMenuDatabase
import com.ezmenu.app.data.local.dao.DraftListing
import com.ezmenu.app.data.local.dao.RecipeDao
import com.ezmenu.app.data.local.relation.RecipeListing
import com.ezmenu.app.data.local.relation.RecipeSearchRow
import com.ezmenu.app.domain.SearchQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import org.json.JSONException
import org.json.JSONObject

/** Read only the additional cards as the window grows. Invalidation starts a fresh window. */
private fun listingWindow(
    limits: Flow<Int>, load: suspend (offset: Int, count: Int) -> List<RecipeListing>,
) = flow {
    var rows = emptyList<RecipeListing>()
    var exhausted = false
    limits.distinctUntilChanged().collect { wanted ->
        if (rows.size < wanted && !exhausted) {
            val count = wanted - rows.size
            val extra = load(rows.size, count)
            rows = rows + extra
            exhausted = extra.size < count
        }
        emit(rows.take(wanted))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
fun EzMenuDatabase.browsePages(
    limits: Flow<Int>, query: String = "", scope: Int = 1, mode: String = "all",
    category: String = "", sort: String = "updated",
): Flow<List<RecipeListing>> {
    val windows = limits.map { it.coerceAtMost(Int.MAX_VALUE - 1) + 1 }
    val hidePending = mode == "drafts"
    if (query.isNotBlank()) return recipeDao().matchingRecipes(windows, query, scope, mode, category, sort, hidePending)
    val tables = listOf("recipes", "ingredients", "tags", "recipe_tags", "cook_logs") +
        if (hidePending) listOf("editor_drafts") else emptyList()
    return invalidationTracker.createFlow(*tables.toTypedArray())
        .flatMapLatest {
            listingWindow(windows) { offset, count ->
                recipeDao().browse("%", scope, mode, category, sort, count, offset, hidePending).first()
            }
        }.flowOn(Dispatchers.Default)
}

private fun SearchQuery.match(row: RecipeSearchRow) = match(row.title, buildList {
    add(row.category)
    add(row.subtitle)
    add(row.story)
    row.author?.let { add(it) }
    addAll(row.ingredients)
    addAll(row.tags)
})

/** Rank before paging. The stable sort preserves the selected ordering within a match tier. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun RecipeDao.matchingRecipes(
    limits: Flow<Int>, query: String, scope: Int, mode: String, category: String, sort: String,
    hidePending: Boolean = false,
): Flow<List<RecipeListing>> {
    val ranked = searchRows(scope, mode, category, sort, hidePending).map { rows ->
        val search = SearchQuery(query)
        rows.mapNotNull { row ->
            currentCoroutineContext().ensureActive()
            search.match(row)?.let { it to row.id }
        }.sortedBy { it.first }.map { it.second }
    }
    return ranked.flatMapLatest { ids ->
        listingWindow(limits) { offset, count ->
            // Stay below the SQLite bind limit on Android 8, even when restoring a deep page.
            ids.subList(offset, minOf(offset + count, ids.size)).chunked(900).flatMap { page ->
                val cards = listings(page).associateBy { it.recipe.id }
                page.mapNotNull(cards::get)
            }
        }
    }.flowOn(Dispatchers.Default)
}

private data class DraftHit(val rank: SearchQuery.Match, val row: DraftListing)

/** Read each autosave's current fields in one query. The JSON also contains stale original values. */
private fun EzMenuDatabase.matchingEdits(query: String, category: String) =
    journalDao().searchableEdits().map { rows ->
        val search = SearchQuery(query)
        rows.mapNotNull { (row, payload) ->
            currentCoroutineContext().ensureActive()
            val json = try { JSONObject(payload) } catch (_: JSONException) { return@mapNotNull null }
            val name = json.optString("category", RecipeCategories.UNCATEGORIZED)
            if (category.isNotEmpty() && category != name) return@mapNotNull null
            if (query.isBlank()) return@mapNotNull DraftHit(SearchQuery.Match.FIELD, row)
            val fields = buildList {
                add(name)
                add(json.optString("story"))
                json.optJSONArray("ingredients")?.let { items ->
                    for (i in 0 until items.length()) items.optJSONObject(i)?.let { add(it.optString("name")) }
                }
                json.optJSONArray("tags")?.let { tags ->
                    for (i in 0 until tags.length()) add(tags.optString(i))
                }
            }
            search.match(row.title, fields)?.let { DraftHit(it, row) }
        }
    }

fun EzMenuDatabase.pendingDrafts(query: String, category: String, limit: Int): Flow<List<DraftListing>> {
    if (query.isBlank() && category.isEmpty()) return journalDao().draftListings(limit, editsOnly = true)
    return matchingEdits(query, category).map { hits ->
        hits.sortedBy { it.rank }.take(limit).map { it.row }
    }.flowOn(Dispatchers.Default)
}

/** The draft drawer merges autosaves and saved drafts, hiding superseded recipe versions. */
fun EzMenuDatabase.searchDrafts(query: String, limit: Int): Flow<List<DraftListing>> {
    if (query.isBlank()) return journalDao().draftListings(limit)
    val saved = recipeDao().searchRows(1, "drafts", "", "updated", hidePending = true)
    return combine(matchingEdits(query, ""), saved) { edits, rows ->
        val search = SearchQuery(query)
        val hits = rows.mapNotNull { row ->
            currentCoroutineContext().ensureActive()
            val rank = search.match(row) ?: return@mapNotNull null
            DraftHit(rank, DraftListing("recipe:${row.id}", row.id, row.title, row.updatedAt, true))
        }
        (edits + hits).sortedWith(compareBy<DraftHit> { it.rank }
            .thenByDescending { it.row.updatedAt }.thenBy { it.row.listKey }).take(limit).map { it.row }
    }.flowOn(Dispatchers.Default)
}
