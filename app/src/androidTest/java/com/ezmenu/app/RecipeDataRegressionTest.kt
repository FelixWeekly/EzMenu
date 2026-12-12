package com.ezmenu.app

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ezmenu.app.data.local.EzMenuDatabase
import com.ezmenu.app.data.local.dao.TagTriple
import com.ezmenu.app.data.local.entity.*
import com.ezmenu.app.data.repository.RecipeRepository
import com.ezmenu.app.data.repository.SettingsRepository
import com.ezmenu.app.data.repository.RecipeCategories
import com.ezmenu.app.data.repository.pendingDrafts
import com.ezmenu.app.domain.model.RecipeSnapshot
import com.ezmenu.app.domain.searchPattern
import com.ezmenu.app.navigation.Routes
import com.ezmenu.app.data.repository.CookingSessionRepository
import com.ezmenu.app.ui.screens.editor.RecipeEditorViewModel
import com.ezmenu.app.util.CoverReferences
import com.ezmenu.app.util.ImageStorage
import com.ezmenu.app.util.RecipeExport
import java.time.YearMonth
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecipeDataRegressionTest {
    private lateinit var context: Context
    private lateinit var db: EzMenuDatabase
    private lateinit var repo: RecipeRepository
    private lateinit var settings: SettingsRepository
    private var oldServings = 2
    private val models = mutableListOf<ViewModel>()

    @Before fun setUp(): Unit = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, EzMenuDatabase::class.java).build()
        repo = RecipeRepository(db.recipeDao())
        settings = (context as EzMenuApplication).services.settingsRepository
        oldServings = settings.defaultServings.first()
        settings.setDefaultServings(4)
    }

    @After fun tearDown() = runBlocking {
        models.forEach { it.viewModelScope.cancel() }
        settings.setDefaultServings(oldServings)
        db.close()
    }

    private suspend fun createRecipe(draft: Boolean = false, emptySteps: Boolean = false): Long =
        db.recipeDao().saveFullGraph(
            RecipeEntity(title = "回归炖菜", subtitle = "原副标题", story = "原故事", category = "旬味暖炖",
                baseServings = 4, cookTimeMinutes = 90, isDraft = draft, isFavorite = true,
                cookCount = 6, author = "测试厨师", editorial = EditorialMeta(chefTipBody = "保留贴士")),
            listOf(IngredientGroupEntity(recipeId = 0, name = "主料"), IngredientGroupEntity(recipeId = 0, name = "调味")),
            listOf(listOf(IngredientEntity(groupId = 0, recipeId = 0, name = "牛肉", baseAmount = 600.0, unitLabel = "g", gramsPerUnit = 1.0)),
                listOf(IngredientEntity(groupId = 0, recipeId = 0, name = "盐", rawDisplay = "少许"))),
            if (emptySteps) emptyList() else listOf(StepEntity(recipeId = 0, title = "炖煮", body = "小火慢炖",
                timerSeconds = 180, timerLabel = "炖煮计时", chipLabel = "小火",
                bulletsJson = "[\"保留要点\"]", materialChipsJson = "[\"牛肉\"]")),
            listOf(TagTriple("暖炖", TagKind.CATEGORY), TagTriple("高蛋白", TagKind.DIET)),
        )

    private fun editor(id: Long?) = RecipeEditorViewModel(repo,
        SavedStateHandle(if (id == null) emptyMap() else mapOf(Routes.ARG_RECIPE_ID to id)), settings).also { models += it }

    @Test fun editRoundTripPreservesAmountsMetadataAndConcurrentChanges() = runBlocking {
        val id = createRecipe()
        val original = repo.getForEditing(id)!!
        val vm = editor(id)
        val loaded = withTimeout(10_000) { vm.uiState.first { !it.loading } }
        assertEquals("600", loaded.ingredients.first().amountText)
        assertEquals(4, loaded.servings)
        vm.onTitleChange("新标题")
        repo.setFavorite(id, false)
        repo.recordCook(id, 3)
        vm.onPublish()
        withTimeout(10_000) { vm.uiState.first { it.savedAndExit } }
        val saved = repo.getForEditing(id)!!
        assertEquals(600.0, saved.orderedGroups.first().second.first().baseAmount!!, 0.0)
        assertEquals("少许", saved.orderedGroups.last().second.first().rawDisplay)
        assertEquals(1.0, saved.ingredients.first { it.name == "牛肉" }.gramsPerUnit!!, 0.0)
        assertFalse(saved.recipe.isFavorite)
        assertEquals(7, saved.recipe.cookCount)
        assertEquals(original.recipe.createdAt, saved.recipe.createdAt)
        assertEquals(original.recipe.subtitle, saved.recipe.subtitle)
        assertEquals(original.recipe.story, saved.recipe.story)
        assertEquals(original.recipe.editorial, saved.recipe.editorial)
        assertEquals(original.recipe.category, saved.recipe.category)
        assertEquals(original.orderedGroups.map { it.first.name }, saved.orderedGroups.map { it.first.name })
        assertEquals(original.tags.map { it.name }.toSet(), saved.tags.map { it.name }.toSet())
        assertEquals(original.steps.first().bulletsJson, saved.steps.first().bulletsJson)
        assertEquals(original.steps.first().materialChipsJson, saved.steps.first().materialChipsJson)
        assertEquals(original.steps.first().timerLabel, saved.steps.first().timerLabel)
        assertEquals(original.steps.first().chipLabel, saved.steps.first().chipLabel)
        assertEquals("300g (约300g)", repo.getDetailOnce(id, 2)!!.groups.first().items.first().amountLabel)
        assertEquals(1, db.recipeDao().observeCookLogCount().first())
    }

    @Test fun draftCanBeReopenedPublishedAndSavedOnlyOnce() = runBlocking {
        val vm = editor(null)
        withTimeout(10_000) { vm.uiState.first { !it.loading } }
        assertEquals(4, vm.uiState.value.servings)
        vm.onTitleChange("草稿回归")
        vm.onSaveDraft()
        vm.onSaveDraft()
        val result = withTimeout(10_000) { vm.uiState.first { it.savedAndExit } }.savedResult!!
        assertTrue(result.isDraft)
        vm.onExitHandled()
        vm.onSaveDraft()
        assertEquals(1, repo.observeDrafts().first().size)
        assertTrue(repo.observeLibrary().first().isEmpty())
        val reopened = editor(result.recipeId)
        withTimeout(10_000) { reopened.uiState.first { !it.loading } }
        val step = reopened.uiState.value.steps.firstOrNull()
        if (step == null) reopened.onAddStep()
        reopened.onStepChange(reopened.uiState.value.steps.first().uid) { it.copy(body = "炒熟") }
        reopened.onPublish()
        val published = withTimeout(10_000) { reopened.uiState.first { it.savedAndExit } }.savedResult!!
        assertEquals(result.recipeId, published.recipeId)
        assertFalse(published.isDraft)
        assertTrue(repo.observeDrafts().first().isEmpty())
        assertEquals(1, repo.observeLibrary().first().size)
    }

    @Test fun titleIsRequiredButStepsAreOptionalAndDeletedRecipeCannotBeOverwritten() = runBlocking {
        val vm = editor(null)
        withTimeout(10_000) { vm.uiState.first { !it.loading } }
        assertTrue(vm.uiState.value.steps.isEmpty())
        vm.onPublish()
        assertFalse(vm.uiState.value.savedAndExit)
        assertEquals("请先填写菜谱名称", vm.uiState.value.toast)
        vm.onTitleChange("只有标题")
        vm.onAddStep()
        vm.onPublish()
        val saved = withTimeout(10_000) { vm.uiState.first { it.savedAndExit } }.savedResult!!
        assertFalse(saved.isDraft)
        val savedGraph = requireNotNull(repo.getForEditing(saved.recipeId))
        assertTrue(savedGraph.steps.isEmpty())
        val exported = RecipeExport(context).markdown(RecipeSnapshot(savedGraph, 2))
        assertFalse(exported.readText().contains("## 做法"))
        val id = createRecipe()
        val editing = editor(id)
        withTimeout(10_000) { editing.uiState.first { !it.loading } }
        repo.delete(id)
        editing.onPublish()
        withTimeout(10_000) { editing.uiState.first { !it.isSaving && it.toast != null } }
        assertFalse(editing.uiState.value.savedAndExit)
        assertEquals("回归炖菜", editing.uiState.value.title)
    }

    @Test fun nonTextStepsPersistAndClearingStepsKeepsAnActiveSnapshot() = runBlocking {
        val id = createRecipe()
        val vm = editor(id)
        withTimeout(10_000) { vm.uiState.first { !it.loading } }
        vm.uiState.value.steps.forEach { vm.onRemoveStep(it.uid) }
        vm.onAddStep()
        val uid = vm.uiState.value.steps.single().uid
        vm.onStepChange(uid) { it.copy(imageRef = "drawable:recipe_beef_stew", noteText = "稍放凉", timerSeconds = 30) }
        vm.onPublish()
        withTimeout(10_000) { vm.uiState.first { it.savedAndExit } }
        val step = requireNotNull(repo.getForEditing(id)).steps.single()
        assertEquals("drawable:recipe_beef_stew", step.imageRef)
        assertEquals("稍放凉", step.noteText)
        assertEquals(30, step.timerSeconds)

        val sessions = CookingSessionRepository(db, CookingSessionRepository.clock(context))
        val active = sessions.start(id, 2)
        val reopened = editor(id)
        withTimeout(10_000) { reopened.uiState.first { !it.loading } }
        reopened.onRemoveStep(reopened.uiState.value.steps.single().uid)
        reopened.onPublish()
        withTimeout(10_000) { reopened.uiState.first { it.savedAndExit } }
        assertTrue(requireNotNull(repo.getForEditing(id)).steps.isEmpty())
        val resumed = sessions.start(id, 2)
        assertEquals(active.id, resumed.id)
        assertEquals(30, RecipeSnapshot.decode(resumed.snapshot).graph.steps.single().timerSeconds)
    }

    @Test fun categoryCreationOrderAndViewsCarryIntoTheNextMonth() = runBlocking {
        val before = settings.exportSettings()
        var month = YearMonth.of(2000, 12)
        val categories = RecipeCategories(db, settings) { month }
        val suffix = System.nanoTime()
        val first = "早餐$suffix"
        val second = "便当$suffix"
        suspend fun order() = categories.rankedNames.first().filter { it == first || it == second }
        try {
            categories.add(first)
            categories.add(second)
            assertEquals(listOf(first, second), order())
            categories.recordView(second)
            categories.recordView(second)
            assertEquals(listOf(second, first), order())
            month = month.plusMonths(1)
            assertEquals(listOf(second, first), order())
            categories.recordView(first)
            assertEquals(listOf(first, second), order())
        } finally {
            settings.importSettings(before)
        }
    }

    @Test fun categoryChangesAreAtomicAcrossLegacySettingsRecipesDraftsAndTrash(): Unit = runBlocking {
        val before = settings.exportSettings()
        try {
            val old = "旬味暖炖"
            val renamed = "暖锅%_"
            settings.importSettings(org.json.JSONObject().put("recipe_categories", "[\"旧分类\"]"))
            val categories = RecipeCategories(db, settings)
            val recipes = db.recipeDao()
            val journal = db.journalDao()
            val id = createRecipe()
            val draft = createRecipe(draft = true)
            val trashed = createRecipe()
            recipes.trash(trashed, 123)
            val builtin = recipes.insertRecipe(RecipeEntity(title = "原版", category = old, origin = "BUILTIN"))
            val sessions = CookingSessionRepository(db, CookingSessionRepository.clock(context))
            val session = sessions.start(id, 2)
            val log = sessions.complete(session.id)
            val keys = listOf("new", "recipe:$draft", "recipe:$trashed")
            for (key in keys) {
                val payload = org.json.JSONObject().put("category", old).put("story", old).toString()
                journal.saveDraft(EditorDraftEntity(key, key.substringAfter(':').toLongOrNull(), payload, "标题", 123))
            }
            assertEquals(listOf("旧分类", old), categories.names.first())
            for (invalid in listOf("  ", " 全部 ", "未分类", "所有分类", "全部食谱", " 旧分类 ", old)) {
                assertTrue(runCatching { categories.rename(old, invalid) }.isFailure)
            }
            categories.recordView(old)
            val sql = db.openHelper.writableDatabase
            sql.execSQL("CREATE TRIGGER fail_category BEFORE UPDATE ON editor_drafts BEGIN SELECT RAISE(ABORT, 'failed'); END")
            assertTrue(runCatching { categories.delete(old) }.isFailure)
            assertEquals(old, recipes.getById(id)!!.recipe.category)
            assertEquals(old, categories.rankedNames.first().first())
            sql.execSQL("DROP TRIGGER fail_category")

            categories.rename(old, " $renamed ")
            val reopened = RecipeCategories(db, settings)
            assertEquals(listOf(renamed, "旧分类"), reopened.rankedNames.first())
            assertEquals(listOf(id), repo.browse(category = renamed).first().map { it.recipe.id })
            assertEquals(listOf(id), repo.browse(renamed).first().map { it.recipe.id })
            assertEquals(listOf(draft), repo.browse(mode = "drafts", category = renamed).first().map { it.recipe.id })
            assertEquals(2, db.pendingDrafts("标题", renamed, 40).first().size)
            assertTrue(db.pendingDrafts("", old, 40).first().isEmpty())
            assertEquals(1, repo.observeFavoriteCount().first())
            assertEquals(1, repo.observeCategoryCount(renamed).first())
            assertEquals(renamed, recipes.getById(trashed)!!.recipe.category)
            for (key in keys) assertEquals(renamed, org.json.JSONObject(journal.draft(key)!!.payload).getString("category"))
            reopened.delete(renamed)
            recipes.trash(trashed, null)
            assertEquals(listOf("旧分类"), categories.names.first())
            for (row in listOf(id, draft, trashed)) {
                assertEquals(RecipeCategories.UNCATEGORIZED, recipes.getById(row)!!.recipe.category)
            }
            for (key in keys) {
                val saved = journal.draft(key)!!
                assertEquals(123L, saved.updatedAt)
                val json = org.json.JSONObject(saved.payload)
                assertEquals(RecipeCategories.UNCATEGORIZED, json.getString("category"))
                assertEquals(old, json.getString("story"))
            }
            assertEquals(old, recipes.getById(builtin)!!.recipe.category)
            assertEquals(session.snapshot, journal.entry(log)!!.snapshot)
            reopened.add(renamed)
            assertEquals(listOf("旧分类", renamed), reopened.rankedNames.first())
        } finally { settings.importSettings(before) }
    }

    @Test fun removingGroupsKeepsIngredientsAndClearingPicturesPersists(): Unit = runBlocking {
        val id = createRecipe()
        val vm = editor(id)
        val state = withTimeout(10000) { vm.uiState.first { !it.loading } }
        vm.onCoverChange("cover:cover.jpg")
        vm.onStepChange(state.steps.single().uid) { it.copy(imageRef = "cover:step.jpg") }
        vm.onPublish()
        withTimeout(10000) { vm.uiState.first { it.savedAndExit } }
        val second = editor(id)
        val loaded = withTimeout(10000) { second.uiState.first { !it.loading } }
        assertNotNull(loaded.coverRef)
        assertNotNull(loaded.steps.single().imageRef)
        second.onCoverChange(null)
        second.onStepChange(loaded.steps.single().uid) { it.copy(imageRef = null) }
        second.onRemoveGroup(loaded.groups.first().id)
        second.onRemoveGroup(loaded.groups.last().id)
        second.onPublish()
        withTimeout(10000) { second.uiState.first { it.savedAndExit } }
        val saved = repo.getForEditing(id)!!
        assertEquals(listOf("牛肉", "盐"), saved.orderedGroups.single().second.map { it.name })
        assertEquals(600.0, saved.orderedGroups.single().second.first().baseAmount!!, 0.0)
        assertNull(saved.recipe.coverImageRef)
        assertNull(saved.steps.single().imageRef)
    }

    @Test fun databaseSearchMatchesAllFieldsAndLiteralWildcardsWithoutDraftsOrDuplicates() = runBlocking {
        val id = createRecipe()
        createRecipe(draft = true)
        for (q in listOf("牛肉", "测试厨师", "暖炖", "原副标题", "高蛋白")) {
            assertEquals(listOf(id), repo.search(q).first().map { it.id })
        }
        assertTrue(repo.search("%").first().isEmpty())
        assertTrue(repo.search("_").first().isEmpty())
        assertTrue(repo.search("\\").first().isEmpty())
        val row = repo.getForEditing(id)!!.recipe
        db.recipeDao().updateRecipe(row.copy(title = "100%_\\完成"))
        assertEquals(id, db.recipeDao().search(searchPattern("%_\\")).first().single().recipe.id)
    }

    @Test fun suggestionsReactToIngredientsAndDoNotFallBackToUnrelatedRecipes() = runBlocking {
        val id = createRecipe()
        assertEquals(listOf(id), repo.observeSuggestions(listOf("牛肉")).first().map { it.id })
        assertTrue(repo.observeSuggestions(listOf("苹果")).first().isEmpty())
        assertTrue(repo.observeSuggestions(emptyList()).first().isEmpty())
    }

    @Test fun sessionKeepsSelectedServingsAndRecordsCompletionOnce() = runBlocking {
        val id = createRecipe()
        val sessions = CookingSessionRepository(db, CookingSessionRepository.clock(context))
        val chosen = settings.defaultServings.first() - 1
        val active = sessions.start(id, chosen, startStep = 99)
        settings.setDefaultServings(1)
        assertEquals(0, active.stepIndex)
        assertEquals(chosen, sessions.start(id, 1).servings)
        val entry = sessions.complete(active.id)
        assertEquals(entry, sessions.complete(active.id))
        assertEquals(chosen, db.journalDao().entry(entry)!!.servings)
        assertEquals(1, db.recipeDao().observeCookLogCount().first())
    }

    @Test fun emptyAndMissingRecipesCannotStartACookingSession() = runBlocking {
        val sessions = CookingSessionRepository(db, CookingSessionRepository.clock(context))
        for (id in listOf(createRecipe(emptySteps = true), 99999L)) {
            assertTrue(runCatching { sessions.start(id, 4) }.isFailure)
            assertNull(sessions.recoverCurrent())
        }
        assertEquals(0, db.recipeDao().observeCookLogCount().first())
    }

    @Test fun coverImportSurvivesReferencesAndReportsInvalidInput() = runBlocking {
        val source = File(context.cacheDir, "regression-cover.png")
        val bitmap = Bitmap.createBitmap(2400, 1200, Bitmap.Config.ARGB_8888)
        try {
            source.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val ref = ImageStorage.copyIntoAppStorage(context, Uri.fromFile(source))!!
            val cover = CoverReferences.resolve(context.filesDir, ref)!!
            try {
                assertTrue(ref.startsWith("cover:"))
                assertEquals(cover, CoverReferences.resolve(context.filesDir, "/data/old/files/covers/" + cover.name))
                val imported = android.graphics.BitmapFactory.decodeFile(cover.absolutePath)
                assertTrue(maxOf(imported.width, imported.height) <= 1600)
                imported.recycle()
            } finally { cover.delete() }
            assertNull(ImageStorage.copyIntoAppStorage(context, Uri.fromFile(File(context.cacheDir, "missing-regression-image"))))
        } finally { bitmap.recycle(); source.delete() }
    }
}
