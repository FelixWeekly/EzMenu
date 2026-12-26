package com.ezmenu.app

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ezmenu.app.data.local.EzMenuDatabase
import com.ezmenu.app.data.local.entity.RecipeEntity
import com.ezmenu.app.data.local.entity.StepEntity
import com.ezmenu.app.data.repository.RecipeRepository
import com.ezmenu.app.navigation.Routes
import com.ezmenu.app.ui.screens.editor.RecipeEditorViewModel
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EditorWorkflowRegressionTest {
    private val app = ApplicationProvider.getApplicationContext<EzMenuApplication>()
    private val db = Room.inMemoryDatabaseBuilder(app, EzMenuDatabase::class.java).build()
    private val models = mutableListOf<RecipeEditorViewModel>()

    private fun editor(
        id: Long? = null,
        handle: SavedStateHandle = SavedStateHandle(if (id != null) mapOf(Routes.ARG_RECIPE_ID to id) else emptyMap()),
    ) = RecipeEditorViewModel(
        RecipeRepository(db.recipeDao(), db.journalDao()),
        handle,
        app.services.settingsRepository,
    ).also { models += it }

    @After fun tearDown() {
        models.forEach { it.viewModelScope.cancel() }
        db.close()
    }

    @Test fun batchImportKeepsPartialRowsUntilNamesAreComplete() = runBlocking<Unit> {
        withTimeout(10_000) {
            val handle = SavedStateHandle()
            val started = editor(handle = handle)
            started.uiState.first { !it.loading }
            started.onOpenBatchSheet()
            started.onBatchTextChange("番茄2个")
            started.viewModelScope.cancel()
            val vm = editor(handle = handle)
            val initial = vm.uiState.first { !it.loading }
            assertTrue(initial.batchSheetVisible)
            assertEquals("番茄2个", initial.batchText)
            vm.onCloseBatchSheet()
            assertTrue(handle.keys().isEmpty())
            assertTrue(vm.flushDraft())
            assertNull(db.journalDao().draft("new"))

            val first = initial.ingredients[0].uid
            val second = initial.ingredients[1].uid
            vm.onIngredientChange(first) { it.copy(amountText = "60") }
            vm.onIngredientUnitChange(second, "杯")
            vm.onTitleChange("番茄汤")
            vm.onApplyParsed(listOf(RecipeEditorViewModel.parseIngredientLine("番茄2个", 0)))
            val merged = vm.uiState.value.ingredients
            assertEquals(3, merged.map { it.uid }.distinct().size)
            assertEquals(listOf(first, second), merged.take(2).map { it.uid })
            assertEquals("60", merged.first().amountText)
            assertEquals("杯", merged[1].unit)
            vm.onSaveDraft()
            assertFalse(vm.uiState.value.isSaving)
            assertTrue(vm.uiState.value.toast.orEmpty().contains("名称"))
            vm.onIngredientChange(first) { it.copy(name = "面粉") }
            vm.onIngredientChange(second) { it.copy(name = "水") }
            assertNull(vm.uiState.value.toast)
            vm.onPublish()
            val id = vm.uiState.first { it.savedAndExit }.savedResult!!.recipeId
            val items = db.recipeDao().getById(id)!!.orderedGroups.single().second
            assertEquals(listOf("面粉", "水", "番茄"), items.map { it.name })
            assertEquals("杯", items[1].unitLabel)
            assertEquals(2.0, items.last().baseAmount!!, 0.0)
        }
    }

    @Test fun photoResultAfterRecreationUpdatesOnlyTheReorderedClone() = runBlocking<Unit> {
        withTimeout(10_000) {
            val id = db.recipeDao().saveFullGraph(
                RecipeEntity(title = "番茄汤", coverImageRef = "cover:cover.jpg"),
                emptyList(), emptyList(),
                listOf(StepEntity(recipeId = 0, body = "切片", imageRef = "cover:source.jpg",
                    timerSeconds = 40, timerLabel = "切片计时", chipLabel = "备料")),
                emptyList(),
            )
            val vm = editor(id)
            val source = vm.uiState.first { !it.loading }.steps.single()
            vm.onCloneStep(source.uid)
            val clone = vm.uiState.value.steps.last()
            assertNotEquals(source.uid, clone.uid)
            vm.onStepChange(clone.uid) { it.copy(body = "切丁") }
            vm.onMoveStep(clone.uid, -1)
            assertTrue(vm.flushDraft())
            vm.viewModelScope.cancel()

            val resumed = editor(id)
            resumed.applyPickedPhoto(clone.uid, "cover:new.jpg")
            assertEquals("cover:cover.jpg", resumed.uiState.value.coverRef)
            assertEquals(listOf("cover:new.jpg", "cover:source.jpg"), resumed.uiState.value.steps.map { it.imageRef })
            resumed.viewModelScope.cancel()

            val reopened = editor(id)
            val restored = reopened.uiState.first { !it.loading }
            assertTrue(restored.autosavedAt > 0)
            assertEquals(clone.uid, restored.steps.first().uid)
            assertEquals("cover:new.jpg", restored.steps.first().imageRef)
            reopened.onPublish()
            reopened.uiState.first { it.savedAndExit }
            val steps = db.recipeDao().getById(id)!!.orderedSteps
            assertEquals(listOf("切丁", "切片"), steps.map { it.body })
            assertEquals(listOf("cover:new.jpg", "cover:source.jpg"), steps.map { it.imageRef })
            assertEquals("备料", steps.first().chipLabel)
            assertEquals("切片计时", steps.first().timerLabel)
        }
    }
}
