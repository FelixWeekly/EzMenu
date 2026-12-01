package com.ezmenu.app

import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ezmenu.app.data.local.EzMenuDatabase
import com.ezmenu.app.data.local.entity.RecipeEntity
import com.ezmenu.app.data.repository.RecipeRepository
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class IngredientRecommendationRegressionTest {
    @Test fun pagesReadOnlyMatchingCardsBeyondTenThousand(): Unit = runBlocking {
        val candidateQueries = AtomicInteger()
        val cardQueries = AtomicInteger()
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), EzMenuDatabase::class.java)
            .setQueryCallback(object : RoomDatabase.QueryCallback {
                override fun onQuery(sqlQuery: String, bindArgs: List<Any?>) {
                    if (sqlQuery.contains("AS recipeId,i.name")) candidateQueries.incrementAndGet()
                    if (sqlQuery.contains("coverImageRef, cookTimeMinutes FROM recipes WHERE id IN")) cardQueries.incrementAndGet()
                }
            }, Executor { it.run() }).build()
        try {
            val dao = db.recipeDao()
            db.withTransaction {
                val sql = db.openHelper.writableDatabase
                // The three oldest entries would fall outside the old 10,000-card window.
                for (id in 1L..10005L) {
                    dao.insertRecipe(RecipeEntity(id=id, title="规模食谱$id", updatedAt=id,
                        origin=if (id == 2L) "BUILTIN" else "USER",
                        isDraft=id == 4L, trashedAt=if (id == 5L) 1L else null))
                }
                sql.execSQL("INSERT INTO ingredient_groups(id,recipeId,name,sortOrder) SELECT id,id,'主料',0 FROM recipes")
                sql.execSQL("""INSERT INTO ingredients(recipeId,groupId,name,unitLabel,sortOrder)
                    SELECT id,id,CASE WHEN id<=5 THEN '番茄' ELSE '苹果' END,'',0 FROM recipes""")
            }
            assertEquals(10003, dao.recommendationIngredients().first().size)
            candidateQueries.set(0)
            val repo = RecipeRepository(dao)
            val page = MutableStateFlow(0)
            assertTrue(repo.recommendationPage(emptyList(), true, page).first().recipes.isEmpty())
            assertEquals(0, candidateQueries.get())
            assertEquals(0, cardQueries.get())
            val pages = Channel<List<Long>>(Channel.UNLIMITED)
            val collector = launch {
                repo.recommendationPage(listOf("西红柿"), false, page).collect { result ->
                    assertEquals(2, result.groupCount)
                    pages.send(result.recipes.map { it.card.id })
                }
            }
            try {
                withTimeout(30000) {
                    assertEquals(listOf(1L, 2L), pages.receive())
                    page.value = 1
                    assertEquals(listOf(3L), pages.receive())
                    page.value = 0
                    assertEquals(listOf(1L, 2L), pages.receive())
                }
                assertEquals(1, candidateQueries.get())
                assertEquals(3, cardQueries.get())
            } finally {
                collector.cancel()
                collector.join()
            }
        } finally { db.close() }
    }
}
