package com.ezmenu.app

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ezmenu.app.data.local.EzMenuDatabase
import com.ezmenu.app.data.local.dao.TagTriple
import com.ezmenu.app.data.local.entity.*
import com.ezmenu.app.data.repository.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SearchDataRegressionTest {
    private lateinit var db: EzMenuDatabase

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), EzMenuDatabase::class.java).build()
    }

    @After fun close() = db.close()

    @Test fun pinyinSearchRespectsRecipeScopeAndCombinesTitleIngredientsAndTags(): Unit = runBlocking {
        val dao = db.recipeDao()
        val recipe = RecipeEntity(title = "番茄炒蛋")
        val personal = dao.saveFullGraph(recipe,
            listOf(IngredientGroupEntity(recipeId = 0, name = "主料")),
            listOf(listOf(IngredientEntity(groupId = 0, recipeId = 0, name = "鸡蛋"))),
            emptyList(), listOf(TagTriple("高蛋白", TagKind.DIET)))
        val inspiration = dao.insertRecipe(recipe.copy(origin = "BUILTIN"))
        val synonym = dao.insertRecipe(recipe.copy(title = "无油西红柿炒蛋", origin = "BUILTIN"))
        dao.insertRecipe(recipe.copy(isDraft = true))
        dao.insertRecipe(recipe.copy(trashedAt = 1))
        dao.insertRecipe(RecipeEntity(title = "青椒炒蛋"))
        val repo = RecipeRepository(dao)
        for (query in listOf("fqcd", "FQCD", "fanqiechaodan", "fan qie chao dan")) {
            val rows = db.browsePages(flowOf(10), query).first()
            assertEquals(query, personal, rows.single().recipe.id)
            val builtins = repo.browse(query, scope = 2).first().map { it.recipe.id }
            assertEquals(query, inspiration, builtins.first())
            if (query != "fan qie chao dan") assertEquals(listOf(inspiration, synonym), builtins)
        }
        assertEquals(personal, repo.search("fqcd jidan gdb").first().single().id)
        assertTrue(repo.search("fqcd qingjiao").first().isEmpty())
    }

    @Test fun pinyinMatchesSavedDraftsCurrentEditsAndJournalReflections(): Unit = runBlocking {
        val recipes = db.recipeDao()
        val journal = db.journalDao()
        val saved = recipes.insertRecipe(RecipeEntity(title = "番茄炒蛋", isDraft = true))
        val edited = recipes.insertRecipe(RecipeEntity(title = "清蒸鲈鱼", isDraft = true))
        val payload = """{"category":"晚餐","ingredients":[{"name":"香葱"}]}"""
        journal.saveDraft(EditorDraftEntity("recipe:$edited", edited, payload, "番茄炒蛋", 2))
        assertEquals(setOf(saved, edited), db.searchDrafts("fqcd", 10).first().map { it.recipeId }.toSet())
        assertEquals(edited, db.pendingDrafts("fanqiechaodan xiangcong", "晚餐", 1).first().single().recipeId)
        assertTrue(db.searchDrafts("qingzhengluyu", 10).first().isEmpty())

        val id = recipes.insertRecipe(RecipeEntity(title = "番茄炒蛋"))
        val entry = journal.insertEntry(CookLogEntity(recipeId = id, cookedAt = 1,
            recipeTitle = "番茄炒蛋", note = "小火慢炒", nextTime = "少放盐"))
        val repo = JournalRepository(journal)
        assertEquals(entry, repo.search("fqcd xhmc shaofangyan", null, null, 10).first().single().id)
        assertEquals(id, repo.dishes("fanqiechaodan", 10).first().single().recipeId)
    }

    @Test fun searchesBeforePagingAndRetainsFiltersAndTieOrdering(): Unit = runBlocking {
        val dao = db.recipeDao()
        val repo = RecipeRepository(dao)
        val base = RecipeEntity(title = "番茄炒蛋", category = "晚餐", isFavorite = true)
        val exact = dao.insertRecipe(base.copy(cookTimeMinutes = 30))
        val fast = dao.insertRecipe(base.copy(cookTimeMinutes = 10))
        val typo = dao.insertRecipe(base.copy(title = "番茄炒鸡蛋", cookTimeMinutes = 5))
        val builtin = dao.insertRecipe(base.copy(origin = "BUILTIN"))
        dao.insertRecipe(base.copy(category = "早餐"))
        dao.insertRecipe(base.copy(isFavorite = false))
        dao.insertRecipe(base.copy(isDraft = true))
        dao.insertRecipe(base.copy(trashedAt = 1))
        db.withTransaction {
            repeat(45) { dao.insertRecipe(base.copy(title = "排骨汤$it", updatedAt = 100L + it)) }
        }
        val windows = withTimeout(10_000) {
            db.browsePages(flowOf(1, 2), "番茄炒蛋", mode = "favorites", category = "晚餐", sort = "time")
                .take(2).toList()
        }
        assertEquals(listOf(fast, exact), windows.first().map { it.recipe.id })
        assertEquals(listOf(fast, exact, typo), windows.last().map { it.recipe.id })
        assertEquals(builtin, repo.browse("番茄抄蛋", scope = 2, limit = 1).first().single().recipe.id)
        assertEquals(1, repo.browse("番茄炒蛋", scope = 3, mode = "trash").first().size)
    }

    @Test fun tagsAndIngredientsAreMatchedOnTheSameRecipeOnly(): Unit = runBlocking {
        val dao = db.recipeDao()
        val id = dao.saveFullGraph(RecipeEntity(title = "汤", story = "小火慢炖"),
            listOf(IngredientGroupEntity(recipeId = 0, name = "主料")),
            listOf(listOf(IngredientEntity(groupId = 0, recipeId = 0, name = "西红柿"))),
            emptyList(), listOf(TagTriple("高蛋白", TagKind.DIET)))
        dao.insertRecipe(RecipeEntity(title = "番茄"))
        val rows = RecipeRepository(dao).search("高蛋白 番茄 小火慢炖").first()
        assertEquals(id, rows.single().id)
    }

    @Test fun editsSupersedeSavedDraftValuesAndMergeWithOtherDrafts(): Unit = runBlocking {
        val saved = RecipeEntity(title = "旧菜名", isDraft = true, updatedAt = 1)
        val edited = db.recipeDao().insertRecipe(saved)
        val other = db.recipeDao().insertRecipe(saved.copy(title = "清蒸鲈鱼"))
        val payload = """{"category":"晚餐","ingredients":[{"name":"马铃薯","original":{"name":"洋葱"}}],"tags":["家常"]}"""
        db.journalDao().saveDraft(EditorDraftEntity("recipe:$edited", edited, payload, "清蒸鲈鱼", 2))
        assertTrue(db.searchDrafts("旧菜名", 10).first().isEmpty())
        assertTrue(db.searchDrafts("洋葱", 10).first().isEmpty())
        assertEquals(edited, db.pendingDrafts("土豆 家常", "晚餐", 1).first().single().recipeId)
        assertTrue(db.pendingDrafts("土豆", "早餐", 1).first().isEmpty())
        assertEquals(listOf(edited, other), db.searchDrafts("清蒸卢鱼", 2).first().map { it.recipeId })
    }

    @Test fun journalRetainsHistoryCurrentNamesAndChronology(): Unit = runBlocking {
        val id = db.recipeDao().insertRecipe(RecipeEntity(title = "番茄浓汤"))
        val dao = db.journalDao()
        val repo = JournalRepository(dao)
        val old = CookLogEntity(recipeId = id, cookedAt = 1, recipeTitle = "旧菜名", note = "小火慢炖", nextTime = "加盐")
        val first = dao.insertEntry(old)
        val last = dao.insertEntry(old.copy(cookedAt = 2, note = "小火慢顿"))
        assertEquals(listOf(last, first), repo.search("西红柿 小火慢炖 加盐", id, null, 5).first().map { it.id })
        assertEquals(last, repo.search("旧菜名", null, null, 1).first().single().id)
        assertEquals(2, repo.dishes("番茄农汤", 1).first().single().meals)
    }
}
