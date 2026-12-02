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

/** Retain rows while growing a window. A database change rebuilds the visible window in one read. */
@OptIn(ExperimentalCoroutinesApi::class)
fun EzMenuDatabase.browsePages(
    limits: Flow<Int>, query: String = "", scope: Int = 1, mode: String = "all",
    category: String = "", sort: String = "updated",
): Flow<List<RecipeListing>> {
    val pattern = searchPattern(query)
    return invalidationTracker.createFlow("recipes", "ingredients", "tags", "recipe_tags", "cook_logs")
        .flatMapLatest {
            flow {
                var rows = emptyList<RecipeListing>()
                var exhausted = false
                limits.distinctUntilChanged().collect { limit ->
                    val wanted = limit + 1
                    if (rows.size < wanted && !exhausted) {
                        val count = wanted - rows.size
                        val extra = recipeDao().browse(pattern, scope, mode, category, sort, count, rows.size).first()
                        rows = rows + extra
                        exhausted = extra.size < count
                    }
                    emit(rows.take(wanted))
                }
            }
        }.flowOn(Dispatchers.Default)
}
