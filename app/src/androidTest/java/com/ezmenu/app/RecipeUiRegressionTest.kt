package com.ezmenu.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ezmenu.app.data.local.entity.*
import com.ezmenu.app.data.repository.RecipeRepository
import com.ezmenu.app.data.repository.SettingsRepository
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecipeUiRegressionTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private lateinit var app: EzMenuApplication
    private lateinit var repo: RecipeRepository
    private lateinit var settings: SettingsRepository
    private var preferred = 2
    private val prefix = "回归UI" + System.nanoTime()

    @Before fun setUp(): Unit = runBlocking {
        app = ApplicationProvider.getApplicationContext()
        withTimeout(20000) { app.services.ready.first { it } }
        repo = app.services.recipeRepository
        settings = app.services.settingsRepository
        preferred = settings.defaultServings.first()
        settings.setDefaultServings(4)
        compose.waitUntil(15_000) {
            compose.onAllNodesWithTag("library-grid").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @After fun cleanUp(): Unit = runBlocking {
        (repo.observeLibrary().first() + repo.observeDrafts().first())
            .filter { it.title.startsWith(prefix) }.forEach { row ->
                val sql=app.services.database.openHelper.writableDatabase
                sql.execSQL("DELETE FROM cook_logs WHERE recipeId=?",arrayOf(row.id))
                sql.execSQL("DELETE FROM cooking_timers WHERE sessionId IN (SELECT id FROM cooking_sessions WHERE recipeId=?)",arrayOf(row.id))
                sql.execSQL("DELETE FROM cooking_sessions WHERE recipeId=?",arrayOf(row.id))
                app.services.database.journalDao().deleteRecipeDraft(row.id)
                repo.delete(row.id)
            }
        val journal = app.services.database.journalDao()
        journal.drafts().first().filter { it.title.startsWith(prefix) }.forEach { journal.deleteDraft(it.key) }
        settings.setDefaultServings(preferred)
    }

    private fun awaitText(text: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun awaitRecipeContent(): SemanticsNodeInteraction {
        try {
            compose.waitUntil(15_000) { compose.onAllNodesWithTag("recipe-content").fetchSemanticsNodes().isNotEmpty() }
        } catch (timeout: ComposeTimeoutException) {
            throw AssertionError(compose.onRoot().printToString(), timeout)
        }
        return compose.onNodeWithTag("recipe-content")
    }

    private fun screenshot(name: String) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        File(app.cacheDir, "regression-$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun seed(empty: Boolean = false, origin: String = "USER", durations: List<Int> = emptyList()): Long = runBlocking {
        app.services.database.recipeDao().saveFullGraph(
            RecipeEntity(title = prefix + if(origin=="BUILTIN")"内置" else "", baseServings = 4, origin=origin),
            listOf(IngredientGroupEntity(recipeId = 0, name = "备料清单")),
            listOf(listOf(IngredientEntity(groupId = 0, recipeId = 0, name = "回归食材${prefix}鸡蛋", baseAmount = 600.0, unitLabel = "g"))),
            if (empty) emptyList() else if (durations.isNotEmpty()) durations.map { seconds ->
                StepEntity(recipeId = 0, title = "慢炖", body = "检查火候", timerSeconds = seconds)
            } else listOf(StepEntity(recipeId = 0, title = "炒熟", body = "均匀翻炒")), emptyList(),
        )
    }

    @Test fun bothCategoryEntrypointsShareNewCategoriesAndDraftKeepsSelection() {
        val before = runBlocking { settings.exportSettings() }
        val homeCategory = "$prefix 首页分类"
        val editorCategory = "$prefix 编辑分类"
        fun newCategory(name: String, action: String = "创建") {
            awaitText("分类名称")
            compose.onNodeWithTag("category-name").performTextReplacement(name)
            Espresso.closeSoftKeyboard()
            awaitText(action)
            compose.onNodeWithText(action).performClick()
        }
        try {
            awaitText("所有分类")
            compose.onNodeWithText("新增分类").assertDoesNotExist()
            compose.onNodeWithText("所有分类").performClick()
            compose.onNodeWithText("新增分类").performClick()
            newCategory("  $homeCategory  ")
            awaitText("这个分类还没有食谱")
            compose.onNodeWithText("所有分类").performClick()
            compose.onNodeWithText("全部食谱").performClick()
            compose.onNodeWithText("所有分类").performClick()
            compose.onNode(hasText(homeCategory) and hasAnyAncestor(isDialog())).performClick()
            awaitText("这个分类还没有食谱")
            compose.onNodeWithText("新建食谱").performClick()
            val categoryField = compose.onNodeWithTag("recipe-category")
            compose.onNodeWithTag("editor-list").performScrollToNode(hasTestTag("recipe-category"))
            categoryField.assertTextContains(homeCategory).performClick()
            awaitText("选择分类")
            compose.onNodeWithText("新增分类").performClick()
            newCategory(editorCategory)
            awaitText(editorCategory)
            categoryField.assertTextContains(editorCategory)

            val editorList = compose.onNodeWithTag("editor-list")
            editorList.performScrollToNode(hasTestTag("recipe-title"))
            compose.onNodeWithTag("recipe-title").performTextReplacement(prefix)
            Espresso.closeSoftKeyboard()
            compose.onNodeWithText("暂存草稿").performClick()
            awaitText("草稿箱")
            compose.onNodeWithText(prefix).performClick()
            awaitText("新建食谱")
            awaitText(editorCategory)
            editorList.performScrollToNode(hasTestTag("recipe-category"))
            categoryField.assertTextContains(editorCategory)
            compose.onNodeWithText("收录食谱").performClick()
            awaitText("食谱详情")
            awaitText("暂无烹饪步骤")
            assertEquals(editorCategory, runBlocking { repo.observeLibrary().first().single { it.title == prefix }.category })
        } finally {
            runBlocking {
                val categories = app.services.recipeCategories
                for (name in listOf(homeCategory, editorCategory)) {
                    if (name in categories.names.first()) categories.delete(name)
                }
                settings.importSettings(before)
            }
        }
    }

    @Test fun similarCategoriesAllowIndependentCreationReuseAndConfirmedReplacement() {
        val categories = app.services.recipeCategories
        val dao = app.services.database.recipeDao()
        val id = seed()
        val old = "早餐" + prefix.takeLast(6)
        val fresh = old + "粥"
        val renamed = old.replace("早餐", "早饭")
        fun enterName(name: String) {
            compose.onNodeWithText("新增分类").performClick()
            compose.onNodeWithTag("category-name").performTextReplacement(name)
            Espresso.closeSoftKeyboard()
        }
        try {
            runBlocking {
                categories.add(old)
                dao.updateRecipe(dao.getById(id)!!.recipe.copy(category = old))
            }
            awaitText(prefix)
            compose.onNodeWithText("所有分类").performClick()
            enterName(fresh)
            awaitText("相似分类 · 不选则新建")
            compose.onNodeWithContentDescription("替换分类，$old").performClick()
            compose.onNodeWithText("返回").performClick()
            compose.onNodeWithTag("category-name").assertTextContains(fresh)
            compose.onNodeWithText("创建").performClick()
            awaitText("这个分类还没有食谱")
            assertTrue(runBlocking { categories.names.first() }.containsAll(listOf(old, fresh)))

            compose.onNodeWithText("所有分类").performClick()
            enterName(" $old ")
            awaitText("已有同名分类")
            compose.onNodeWithText("创建").assertDoesNotExist()
            compose.onNodeWithTag("category-name").performTextReplacement(renamed)
            Espresso.closeSoftKeyboard()
            compose.onNodeWithContentDescription("沿用分类，$old").performClick()
            awaitText(prefix)
            compose.onNode(hasText(old) and isSelected()).assertExists()
            assertFalse(renamed in runBlocking { categories.names.first() })

            compose.onNodeWithText(prefix).performClick()
            awaitRecipeContent()
            compose.onNodeWithContentDescription("编辑").performClick()
            compose.onNodeWithTag("editor-list").performScrollToNode(hasTestTag("recipe-category"))
            compose.onNodeWithTag("recipe-category").performClick()
            enterName(renamed)
            awaitText("相似分类 · 不选则新建")
            compose.onNodeWithContentDescription("替换分类，$old").performClick()
            compose.onNodeWithText("将「$old」改为「$renamed」。").assertExists()
            assertEquals(old, runBlocking { dao.getById(id)!!.recipe.category })
            compose.onNodeWithText("确认替换").performClick()
            awaitText(renamed)
            compose.onNodeWithTag("recipe-category").assertTextContains(renamed)
            assertEquals(renamed, runBlocking { dao.getById(id)!!.recipe.category })
            val names = runBlocking { categories.names.first() }
            assertFalse(old in names)
            assertTrue(fresh in names)
        } finally {
            runBlocking {
                for (name in listOf(old, fresh, renamed)) {
                    if (name in categories.names.first()) categories.delete(name)
                }
            }
        }
    }

    @Test fun manageCategoryFromBothScreensKeepsFilterAndEditorInSync() {
        val categories = app.services.recipeCategories
        val old = "旧" + System.nanoTime()
        val renamed = "新" + System.nanoTime()
        val other = "另" + System.nanoTime()
        val id = seed()
        val dao = app.services.database.recipeDao()
        fun action(label: String) {
            val matcher = hasContentDescription(label)
            compose.onNodeWithTag("category-list").performScrollToNode(matcher)
            compose.onNode(matcher).performClick()
        }
        try {
            runBlocking {
                categories.add(old)
                categories.add(other)
                dao.updateRecipe(dao.getById(id)!!.recipe.copy(category = old))
            }
            awaitText(prefix)
            compose.onNodeWithText("所有分类").performClick()
            compose.onNodeWithTag("category-list").performScrollToNode(hasText(old))
            compose.onNode(hasText(old) and hasAnyAncestor(isDialog())).performClick()
            awaitText(prefix)
            compose.onNodeWithText("所有分类").performClick()
            action("重命名分类，$old")
            compose.onNodeWithTag("category-name").performTextReplacement(other)
            compose.onNodeWithText("保存").assertIsNotEnabled()
            compose.onNodeWithTag("category-name").performTextReplacement(" $renamed ")
            Espresso.closeSoftKeyboard()
            compose.onNodeWithText("保存").performClick()
            awaitText("关闭")
            action("删除分类，$renamed")
            compose.onNodeWithText("取消").performClick()
            compose.onNodeWithText("关闭").performClick()
            awaitText(renamed)
            compose.onNode(hasText(renamed) and isSelected()).assertExists()
            assertEquals(renamed, runBlocking { dao.getById(id)!!.recipe.category })
            compose.onNodeWithTag("library-grid").performScrollToNode(hasText(prefix))
            compose.onNodeWithText(prefix).performClick()
            awaitRecipeContent()
            compose.onNodeWithContentDescription("编辑").performClick()
            val list = compose.onNodeWithTag("editor-list")
            list.performScrollToNode(hasTestTag("recipe-category"))
            compose.onNodeWithTag("recipe-category").assertTextContains(renamed).performClick()
            action("删除分类，$renamed")
            compose.onNodeWithText("删除分类").performClick()
            awaitText("选择分类")
            compose.onNodeWithText("取消").performClick()
            compose.onNodeWithTag("recipe-category").assertTextContains("未分类")
            compose.onNodeWithText("保存修改").performClick()
            awaitRecipeContent()
            Espresso.pressBack()
            awaitText("所有分类")
            compose.onNodeWithText("所有分类").assertIsSelected()
            assertEquals("全部", runBlocking { dao.getById(id)!!.recipe.category })
            assertFalse(renamed in runBlocking { categories.names.first() })
        } finally {
            runBlocking {
                for (name in listOf(old, renamed, other)) {
                    if (name in categories.names.first()) categories.delete(name)
                }
            }
        }
    }

    @Test fun separateNewRecipesCanBeFilteredResumedAndDeletedIndependently() {
        val first = prefix + "甲"
        val second = prefix + "乙"
        val journal = app.services.database.journalDao()
        val grid = compose.onNodeWithTag("library-grid")
        for (title in listOf(first, second)) {
            grid.performScrollToNode(hasContentDescription("新建食谱"))
            compose.onNodeWithContentDescription("新建食谱").performClick()
            val editor = compose.onNodeWithTag("editor-list")
            editor.performScrollToNode(hasTestTag("recipe-title"))
            compose.onNodeWithTag("recipe-title").assertTextContains("").performTextReplacement(title)
            Espresso.closeSoftKeyboard()
            Espresso.pressBack()
            awaitText("继续编写 · $title")
        }
        assertEquals(2, runBlocking { journal.drafts().first().count { it.title.startsWith(prefix) } })
        compose.onNodeWithText("草稿").performClick()
        awaitText(first)
        compose.onNodeWithText("所有分类").performClick()
        compose.onNodeWithText("未分类").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement(first)
        Espresso.closeSoftKeyboard()
        val firstRow = hasText(first) and !hasSetTextAction()
        compose.waitUntil(10_000) { compose.onAllNodes(firstRow).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(second).assertDoesNotExist()
        grid.performScrollToNode(firstRow)
        compose.onNode(firstRow).performClick()
        compose.onNodeWithTag("editor-list").performScrollToNode(hasTestTag("recipe-title"))
        compose.onNodeWithTag("recipe-title").assertTextContains(first)
        compose.onNodeWithText("草稿箱").performClick()
        awaitText(second)
        compose.onNodeWithContentDescription("删除草稿，$first").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithContentDescription("删除草稿，$first").performClick()
        compose.onNodeWithText("删除草稿").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(first).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText(second).performClick()
        compose.onNodeWithTag("editor-list").performScrollToNode(hasTestTag("recipe-title"))
        compose.onNodeWithTag("recipe-title").assertTextContains(second)
        compose.onNodeWithText("收录食谱").performClick()
        awaitRecipeContent()
        assertTrue(runBlocking { journal.drafts().first().none { it.title.startsWith(prefix) } })
        assertEquals(second, runBlocking { repo.search(prefix).first().single().title })
    }

    @Test fun journalDeleteRequiresConfirmationAndKeepsTheSourceRecipe() {
        val id = seed()
        val sessions = app.services.cookingSessions
        val entry = runBlocking { sessions.complete(sessions.start(id, 2).id) }
        compose.onNodeWithTag("nav-journal").performClick()
        awaitText(prefix)
        compose.onNodeWithTag("journal-card-$entry").performClick()
        awaitText("料理手记")
        compose.onNodeWithContentDescription("删除手记").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithContentDescription("删除手记").performClick()
        compose.onNodeWithText("确认删除").performClick()
        try {
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("journal-list").fetchSemanticsNodes().isNotEmpty() }
        } catch (timeout: ComposeTimeoutException) {
            throw AssertionError(compose.onRoot().printToString(), timeout)
        }
        assertNull(runBlocking { app.services.database.journalDao().entry(entry) })
        assertEquals(0, runBlocking { repo.getForEditing(id)!!.recipe.cookCount })
    }

    @Test fun recipeCoverOpensFullScreenAndCanBeClosedByButtonOrBack() {
        val dao = app.services.database.recipeDao()
        val id = seed(empty = true)
        runBlocking {
            val row = requireNotNull(dao.getById(id)).recipe
            dao.updateRecipe(row.copy(coverImageRef = "drawable:recipe_beef_stew"))
        }
        awaitText(prefix)
        compose.onNodeWithTag("library-grid").performScrollToNode(hasText(prefix))
        compose.onNodeWithText(prefix).performClick()
        awaitRecipeContent()
        val cover = compose.onNode(hasContentDescription(prefix) and hasClickAction())
        cover.performClick()
        compose.onNodeWithTag("photo-viewer").assertExists()
        compose.onNodeWithContentDescription("关闭大图").performClick()
        compose.onNodeWithTag("photo-viewer").assertDoesNotExist()
        cover.performClick()
        Espresso.pressBack()
        compose.onNodeWithTag("photo-viewer").assertDoesNotExist()
        compose.onNodeWithContentDescription("编辑").assertExists()
    }

    @Test fun draftReopensPublishesEditsAndCompletesCookingWithCorrectNavigation() {
        try {

        compose.onNodeWithContentDescription("新建食谱").performClick()
        awaitText("新建食谱")
        compose.onNodeWithTag("editor-list").performScrollToNode(hasTestTag("recipe-title"))
        compose.onNodeWithTag("recipe-title").performTextReplacement(prefix)
        Espresso.closeSoftKeyboard()
        compose.onNodeWithText("暂存草稿").performClick()
        awaitText("草稿箱")
        awaitText(prefix)
        screenshot("drafts")
        compose.onNodeWithText(prefix).performClick()
        awaitText("新建食谱")
        awaitText(prefix)
        compose.onNodeWithTag("recipe-title").assertTextContains(prefix)
        compose.onNodeWithTag("editor-list").performScrollToNode(hasText("＋ 添加步骤"))
        compose.onNodeWithText("＋ 添加步骤").performClick()
        compose.onNodeWithTag("editor-list").performScrollToNode(hasTestTag("step-body"))
        compose.onNodeWithTag("step-body").performTextReplacement("小火翻炒至熟")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithText("收录食谱").performClick()
        awaitText("食谱详情")
        awaitText(prefix)
        screenshot("detail")
        compose.onNodeWithContentDescription("编辑").performClick()
        awaitText("修改食谱")
        compose.onNodeWithTag("editor-list").performScrollToNode(hasTestTag("recipe-title"))
        compose.onNodeWithTag("recipe-title").performTextReplacement(prefix + "已改")
        Espresso.closeSoftKeyboard()
        screenshot("editor")
        compose.onNodeWithText("保存修改").performClick()
        awaitText("食谱详情")
        awaitText(prefix + "已改")
        compose.onNodeWithText("开始烹饪").performScrollTo().performClick()
        awaitText("完成烹饪")
        compose.onNodeWithText("完成烹饪").performClick()
        awaitText("料理手记")
        runBlocking {
            val saved = repo.search(prefix).first().single()
            assertEquals(1, saved.cookCount)
            val cursor = app.services.database.openHelper.readableDatabase.query(
                "SELECT servings FROM cook_logs WHERE recipeId = ?", arrayOf(saved.id))
            cursor.use { assertTrue(it.moveToFirst()); assertEquals(4, it.getInt(0)) }
        }
        Espresso.pressBack()
        awaitText("食谱详情")
        Espresso.pressBack()
        awaitText("草稿箱")
        compose.onNodeWithText(prefix + "已改").assertDoesNotExist()
        } catch (e: Throwable) {
            File(app.cacheDir,"ui-failure.txt").writeText(e.stackTraceToString())
            runCatching { File(app.cacheDir,"ui-semantics.txt").writeText(compose.onRoot(useUnmergedTree=true).printToString());screenshot("failure") }
            throw e
        }
    }

    @Test fun libraryFindsTomatoEggsByInitialsAndFullPinyin() {
        val title = prefix + "番茄炒蛋"
        val other = prefix + "青椒炒蛋"
        runBlocking {
            val dao = app.services.database.recipeDao()
            dao.insertRecipe(RecipeEntity(title = title))
            dao.insertRecipe(RecipeEntity(title = other))
        }
        val search = compose.onNodeWithTag("library-search")
        for (query in listOf("fqcd", "fanqiechaodan", "fanqie chaodan")) {
            // Start with an empty result so an old card cannot satisfy the next assertion.
            search.performTextReplacement(prefix + "无结果123")
            Espresso.closeSoftKeyboard()
            awaitText("没有符合条件的食谱")
            search.performTextReplacement(query)
            Espresso.closeSoftKeyboard()
            awaitText(title)
            compose.onNodeWithText(other).assertDoesNotExist()
        }
        compose.onNodeWithText(title).performClick()
        awaitRecipeContent()
        awaitText(title)
    }

    @Test fun carriesLibraryQueryToInspirationAndSearchesDraftDrawer() {
        seed(origin = "BUILTIN")
        val keyword = "回归食材$prefix 鸡蛋"
        compose.onNodeWithTag("library-search").performTextReplacement(keyword)
        Espresso.closeSoftKeyboard()
        awaitText("没有符合条件的食谱")
        compose.onNodeWithTag("library-grid").performScrollToNode(hasText("在灵感中搜索"))
        compose.onNodeWithText("在灵感中搜索").performClick()
        awaitText(prefix + "内置")
        compose.onNodeWithTag("inspiration-search").assertTextContains(keyword)
        compose.onNodeWithTag("nav-library").performClick()
        awaitText("没有符合条件的食谱")
        compose.onNodeWithTag("library-grid").performScrollToIndex(0)
        compose.onNodeWithContentDescription("新建食谱").performClick()
        awaitText("新建食谱")
        compose.onNodeWithTag("recipe-title").performTextReplacement(prefix + "番茄浓汤")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithText("暂存草稿").performClick()
        awaitText("草稿箱")
        val search = compose.onNodeWithTag("draft-search")
        search.performTextReplacement("没有这个分类12345")
        awaitText("没有找到相关草稿")
        search.performTextReplacement("番茄农汤")
        Espresso.closeSoftKeyboard()
        awaitText(prefix + "番茄浓汤")
        compose.onNodeWithText(prefix + "番茄浓汤").performClick()
        awaitText("新建食谱")
        compose.onNodeWithTag("recipe-title").assertTextContains(prefix + "番茄浓汤")
    }

    @Test fun searchesIngredientFromBothTabsAndRecomputesLeftoverSuggestions() {
        seed();seed(origin="BUILTIN")
        val keyword="回归食材"+prefix
        awaitText("搜索菜名、食材或标签")
        compose.onNodeWithText("搜索菜名、食材或标签").performTextInput(keyword)
        Espresso.closeSoftKeyboard();awaitText(prefix)
        compose.onNodeWithTag("nav-discover").performClick()
        awaitText("搜索灵感食谱")
        compose.onNodeWithText("搜索灵感食谱").performTextInput(keyword)
        Espresso.closeSoftKeyboard();awaitText(prefix+"内置")
        compose.onNodeWithTag("pantry-input").assertDoesNotExist()
        compose.onNodeWithContentDescription("清除搜索").performClick()
        awaitText("添加食材，如番茄、鸡蛋")
        compose.onNodeWithText("添加食材，如番茄、鸡蛋").performTextInput("鸡蛋")
        Espresso.closeSoftKeyboard();compose.onNodeWithContentDescription("添加食材").performClick()
        awaitText("鸡蛋");compose.onNodeWithText("鸡蛋").performClick()
        compose.waitUntil(15000){compose.onAllNodesWithText("鸡蛋").fetchSemanticsNodes().isEmpty()};screenshot("discovery")
    }

    @Test fun preparationIsAWholeRowAndAbandonRequiresConfirmation() {
        seed()
        awaitText(prefix)
        compose.onNodeWithText(prefix).performClick()
        val ingredient = hasText("回归食材${prefix}鸡蛋") and isToggleable()
        val detail = awaitRecipeContent()
        detail.performScrollToNode(ingredient)
        compose.onNode(ingredient).assertIsOff().performClick().assertIsOn()
        detail.performScrollToNode(hasText("开始烹饪"))
        compose.onNodeWithText("开始烹饪").performClick()
        val cooking = compose.onNodeWithTag("cooking-content")
        awaitText("完成烹饪")
        cooking.performScrollToNode(hasText("查看备料清单"))
        compose.onNodeWithText("查看备料清单").performClick()
        cooking.performScrollToNode(ingredient)
        compose.onNode(ingredient).assertIsOn()
        Espresso.pressBack()
        awaitText("继续烹饪")
        detail.performScrollToNode(hasText("继续烹饪"))
        compose.onNodeWithText("继续烹饪").performClick()
        awaitText("完成烹饪")
        cooking.performScrollToNode(hasText("放弃本次烹饪"))
        compose.onNodeWithText("放弃本次烹饪").performClick()
        compose.onNodeWithText("继续烹饪").performClick()
        compose.onNodeWithText("放弃本次烹饪").performClick()
        compose.onNodeWithText("确认放弃").performClick()
        awaitText("食谱详情")
        assertNull(runBlocking { app.services.cookingSessions.recoverCurrent() })
    }

    @Test fun timerShortcutKeepsSecondsAndHistoryUsesTheSameLabels() {
        seed(durations = listOf(45, 75, 120))
        compose.onNodeWithTag("library-grid").performScrollToNode(hasText(prefix))
        compose.onNodeWithText(prefix).performClick()
        val detail = awaitRecipeContent()
        val labels = listOf("计时 · 45 秒", "计时 · 1 分 15 秒", "计时 · 2 分钟")
        labels.forEach { label -> detail.performScrollToNode(hasText(label)); compose.onNodeWithText(label).assertExists() }
        compose.onNodeWithText(labels[1]).performScrollTo().performClick()
        awaitText("第 2 / 3 步")
        val cooking = compose.onNodeWithTag("cooking-content")
        cooking.performScrollToNode(hasText("暂停"))
        compose.onNodeWithText("暂停").performClick()
        awaitText("继续")
        compose.onNodeWithText("继续").performClick()
        awaitText("暂停")
        compose.onNodeWithText("下一步").performClick()
        awaitText("完成烹饪")
        compose.onNodeWithText("完成烹饪").performClick()
        awaitText("现在完成烹饪？")
        compose.onNodeWithText("留在烹饪").performClick()
        cooking.performScrollToNode(hasContentDescription("查看第 2 步"))
        compose.onNodeWithContentDescription("查看第 2 步").performClick()
        awaitText("第 2 / 3 步")
        compose.onNodeWithText("下一步").performClick()
        compose.onNodeWithText("完成烹饪").performClick()
        compose.onNodeWithText("完成并记手记").performClick()
        awaitText("料理手记")
        val entry = compose.onNodeWithTag("journal-entry")
        labels.forEach { label -> entry.performScrollToNode(hasText(label)); compose.onNodeWithText(label).assertExists() }
    }

    @Test fun a_emptyLibraryAndFilteredListsOfferRelevantActions() {
        val grid = compose.onNodeWithTag("library-grid")
        awaitText("写第一道食谱")
        compose.onNodeWithTag("library-search").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("从灵感收录").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithTag("inspiration-grid").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("nav-library").performClick()
        awaitText("写第一道食谱")
        compose.onNodeWithText("写第一道食谱").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithTag("editor-list").fetchSemanticsNodes().isNotEmpty() }
        Espresso.pressBack()
        awaitText("写第一道食谱")
        seed()
        awaitText(prefix)
        grid.performScrollToNode(hasText("收藏", substring = false))
        compose.onNodeWithText("收藏").performClick()
        awaitText("尚无收藏")
        compose.onNodeWithText("查看全部食谱").performClick()
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement(prefix + "无匹配")
        Espresso.closeSoftKeyboard()
        awaitText("没有符合条件的食谱")
        compose.onNodeWithText("清除筛选").performClick()
        awaitText(prefix)
    }

    @Test fun tagsKeepSeparatorsAcrossKeystrokesAndDraftRestore() {
        compose.onNodeWithContentDescription("新建食谱").performClick()
        val editor = compose.onNodeWithTag("editor-list")
        editor.performScrollToNode(hasTestTag("recipe-title"))
        compose.onNodeWithTag("recipe-title").performTextReplacement(prefix)
        val field = hasText("标签") and hasSetTextAction()
        editor.performScrollToNode(field)
        compose.onNode(field).performClick().performTextInput("快手")
        compose.onNode(field).performTextInput("，")
        compose.onNode(field).assertTextContains("快手，")
        compose.onNode(field).performTextInput("晚餐")
        compose.onNode(field).assertTextContains("快手，晚餐")
        compose.onNode(field).performTextReplacement("周末，快手，快手，")
        Espresso.closeSoftKeyboard()
        Espresso.pressBack()
        val resume = "继续编写 · " + prefix
        awaitText(resume)
        compose.onNodeWithTag("library-grid").performScrollToNode(hasText(resume))
        compose.onNodeWithText(resume).performClick()
        editor.performScrollToNode(field)
        compose.onNode(field).assertTextContains("周末，快手，快手，")
        compose.onNode(field).performTextReplacement("晚餐")
        Espresso.closeSoftKeyboard()
        compose.onNodeWithText("暂存草稿").performClick()
        awaitText("草稿箱")
        val graph = runBlocking { repo.observeDrafts().first().first { it.title == prefix } }
        assertEquals(listOf("晚餐"), runBlocking { repo.getForEditing(graph.id)!!.orderedTags.map { it.name } })
    }

    @Test fun selectedServingsReachShareAndSurviveRecreation() {
        val id = seed()
        runBlocking {
            val dao = app.services.database.recipeDao()
            dao.updateRecipe(dao.getById(id)!!.recipe.copy(baseServings = 2))
            settings.setDefaultServings(2)
        }
        awaitText(prefix)
        compose.onNodeWithText(prefix).performClick()
        val detail = awaitRecipeContent()
        detail.performScrollToNode(hasContentDescription("增加份量"))
        repeat(2) { compose.onNodeWithContentDescription("增加份量").performClick() }
        awaitText("4 人份")
        runBlocking { settings.setDefaultServings(3) }
        compose.activityRule.scenario.recreate()
        awaitRecipeContent().performScrollToNode(hasText("4 人份"))
        compose.onNodeWithContentDescription("分享").performClick()
        compose.waitUntil(15000) { compose.onAllNodesWithContentDescription("分享卡片预览，4 人份").fetchSemanticsNodes().isNotEmpty() }

        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        fun save(label: String, ext: String): File {
            val file = File(app.cacheDir, "exports/ui-share." + ext)
            file.delete()
            val uri = androidx.core.content.FileProvider.getUriForFile(app, "com.ezmenu.app.files", file)
            val filter = android.content.IntentFilter(android.content.Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(android.content.Intent.CATEGORY_OPENABLE)
                addDataType("*/*")
            }
            val result = android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_OK, android.content.Intent().setData(uri))
            val monitor = instrumentation.addMonitor(filter, result, true)
            try {
                compose.onNodeWithTag("share-list").performScrollToNode(hasText(label))
                compose.onNodeWithText(label).performClick()
                compose.waitUntil(20000) { file.length() > 0 && compose.onAllNodesWithText("文件已保存").fetchSemanticsNodes().isNotEmpty() }
            } finally { instrumentation.removeMonitor(monitor) }
            return file
        }
        val card = android.graphics.BitmapFactory.decodeFile(save("保存卡片图片", "png").path)
        assertEquals(1080, card.width)
        card.recycle()
        val pdf = save("导出完整 PDF", "pdf")
        android.os.ParcelFileDescriptor.open(pdf, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use {
            android.graphics.pdf.PdfRenderer(it).use { renderer -> assertTrue(renderer.pageCount > 0) }
        }
        java.util.zip.ZipFile(save("导出 Markdown 与图片包", "zip")).use { archive ->
            val markdown = archive.getInputStream(archive.getEntry("recipe.md")).bufferedReader().use { it.readText() }
            assertTrue(markdown.contains("4 人份"))
            assertTrue(markdown.contains("1200g"))
        }
    }

    @Test fun builtinHistoryFollowsItsOwnCopy() {
        val key = "source-" + prefix
        val dao = app.services.database.recipeDao()
        val source = runBlocking {
            val id = seed(origin = "BUILTIN")
            dao.updateRecipe(dao.getById(id)!!.recipe.copy(sourceKey = key))
            val session = app.services.cookingSessions.start(id, 2)
            val entry = app.services.cookingSessions.complete(session.id)
            app.services.journalRepository.saveReflection(entry, "这次合适", "下次少放盐", emptyList())
            val copy = dao.getById(session.recipeId)!!.recipe
            dao.updateRecipe(copy.copy(title = prefix + "个人副本"))
            id
        }
        try {
            compose.onNodeWithTag("nav-discover").performClick()
            awaitText("搜索灵感食谱")
            val search = compose.onNodeWithText("搜索灵感食谱")
            search.performTextReplacement(prefix)
            Espresso.closeSoftKeyboard()
            awaitText(prefix + "内置")
            compose.onNodeWithText(prefix + "内置").performClick()
            val detail = awaitRecipeContent()
            detail.performScrollToNode(hasText("下次调整 · 下次少放盐"))
            detail.performScrollToNode(hasText("查看我的版本"))
            compose.onNodeWithText("查看我的版本").performClick()
            awaitText(prefix + "个人副本")
            Espresso.pressBack()
            val copyId = runBlocking { dao.publishedCopy("copy:" + key).first()!! }
            runBlocking { dao.trash(copyId, 1) }
            compose.waitUntil(10000) { compose.onAllNodesWithText("查看我的版本").fetchSemanticsNodes().isEmpty() }
            runBlocking { dao.permanentlyDelete(copyId) }
            assertNull(runBlocking { dao.publishedCopy("copy:" + key).first() })
        } finally {
            runBlocking {
                app.services.database.openHelper.writableDatabase.execSQL("DELETE FROM cook_logs WHERE recipeTitle=?", arrayOf(prefix + "内置"))
                dao.deleteRecipe(source)
            }
        }
    }

    @Test fun twoTimerNotificationsOpenTheirOwnStepsAndExpiredTapOpensTheJournal() {
        val id = seed(durations = listOf(2, 3))
        val repo = app.services.cookingSessions
        val session = runBlocking { repo.start(id, 2) }
        val alarms = com.ezmenu.app.util.CookingAlarms(app)
        val manager = app.getSystemService(android.app.NotificationManager::class.java)
        try {
            if (!alarms.enabled()) {
                // Permission fallback still resolves the same destinations without issuing a system alert.
                runBlocking {
                    assertTrue(repo.openReminder(session.id, 1))
                    assertEquals(1, repo.dao.session(session.id)!!.stepIndex)
                    repo.abandon(session.id)
                    assertFalse(repo.openReminder(session.id, 0))
                }
                return
            }
            runBlocking {
                repo.changeTimer(session.id, 0, "toggle")
                repo.changeTimer(session.id, 1, "toggle")
            }
            fun notification(step: Int) = manager.activeNotifications.firstOrNull { it.id == (session.id + step).hashCode() }?.notification
            compose.waitUntil(25000) { notification(0) != null && notification(1) != null }
            val first = notification(0)!!
            val second = notification(1)!!
            assertTrue(first.extras.getCharSequence(android.app.Notification.EXTRA_TITLE).toString().contains(prefix))
            assertNotEquals(first.contentIntent, second.contentIntent)
            second.contentIntent.send()
            awaitText("第 2 / 2 步")
            first.contentIntent.send()
            awaitText("第 1 / 2 步")
            runBlocking { repo.complete(session.id) }
            second.contentIntent.send()
            awaitText("料理手记")
            assertNull(runBlocking { repo.dao.active() })
        } finally {
            runBlocking { if (repo.dao.active()?.id == session.id) repo.abandon(session.id) }
            (0..1).forEach { manager.cancel((session.id + it).hashCode()) }
        }
    }

    @Test fun legacyRecipeWithoutStepsHasDisabledCookingAction() {
        seed(empty = true)
        awaitText("搜索菜名、食材或标签")
        compose.onNodeWithText("搜索菜名、食材或标签").performTextReplacement(prefix)
        Espresso.closeSoftKeyboard()
        val result = hasText(prefix) and !hasSetTextAction()
        compose.waitUntil(15_000) { compose.onAllNodes(result).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(result).performClick()
        awaitRecipeContent().performScrollToNode(hasText("暂无烹饪步骤"))
        compose.onNodeWithText("暂无烹饪步骤").assertIsNotEnabled()
    }

    @Test fun resumeShowsTheStepAndAnExpiredEarlierTimerCanBeReopened() {
        val id = seed(durations = listOf(2, 60))
        runBlocking {
            val sessions = app.services.cookingSessions
            val session = sessions.start(id, 3, startTimer = true)
            sessions.step(session.id, 1)
        }
        awaitText("第 2 / 2 步 · 慢炖")
        compose.onNodeWithText("继续下厨").performClick()
        awaitText("第 2 / 2 步")
        val cooking = compose.onNodeWithTag("cooking-content")
        cooking.performScrollToNode(hasContentDescription("查看第 1 步"))
        awaitText("计时已到")
        compose.onNodeWithContentDescription("查看第 1 步").performClick()
        awaitText("第 1 / 2 步")
        cooking.performScrollToNode(hasText("重新计时"))
        compose.onNodeWithText("重新计时").assertIsEnabled()
    }

    @Test fun journalKeepsEditsOnBackAndSharesTheLatestReflection() {
        val recipeId = seed()
        val dao = app.services.database.journalDao()
        val id = runBlocking {
            val graph = requireNotNull(app.services.database.recipeDao().getById(recipeId))
            dao.insertEntry(CookLogEntity(recipeId = recipeId, cookedAt = System.currentTimeMillis(),
                recipeTitle = prefix, snapshot = com.ezmenu.app.domain.model.RecipeSnapshot(graph, 2).encode(),
                nextTime = "调整火候" + prefix))
        }
        compose.onNodeWithTag("nav-journal").performClick()
        awaitText("搜索菜名、心得或下次调整")
        val search = compose.onNodeWithTag("journal-search")
        search.performTextInput("调整火候" + prefix)
        search.performImeAction()
        val card = hasTestTag("journal-card-$id")
        val list = compose.onNodeWithTag("journal-list")
        // The search is asynchronous. Wait for the matching result before asking
        // the lazy list to scroll, including when the keyboard is animating away.
        compose.waitUntil(15_000) { compose.onAllNodes(card).fetchSemanticsNodes().isNotEmpty() }
        list.performScrollToNode(card)
        compose.onNode(card).performClick()
        val entry = compose.onNodeWithTag("journal-entry")
        fun changeNote(note: String) {
            compose.waitUntil(15000) { compose.onAllNodesWithTag("journal-entry").fetchSemanticsNodes().isNotEmpty() }
            entry.performScrollToNode(hasTestTag("journal-note"))
            compose.onNodeWithTag("journal-note").performTextReplacement(note)
            Espresso.closeSoftKeyboard()
        }
        changeNote("调小火")
        Espresso.pressBack()
        awaitText("保存手记的修改？")
        compose.onNodeWithText("继续编辑").performClick()
        compose.onNodeWithTag("journal-note").assertTextContains("调小火")
        compose.activityRule.scenario.recreate()
        awaitText("料理手记")
        compose.waitUntil(15000) { compose.onAllNodesWithTag("journal-entry").fetchSemanticsNodes().isNotEmpty() }
        entry.performScrollToNode(hasTestTag("journal-note"))
        compose.onNodeWithTag("journal-note").assertTextContains("调小火")
        changeNote("锅盖留缝")
        compose.onNodeWithContentDescription("分享").performClick()
        awaitText("导出与分享")
        assertEquals("锅盖留缝", runBlocking { dao.entry(id)!!.note })
        Espresso.pressBack()
        changeNote("只留一指宽")
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("保存并返回").performClick()
        awaitText("只留一指宽")
        list.performScrollToNode(card)
        compose.onNode(card).performClick()
        changeNote("放弃这次修改")
        Espresso.pressBack()
        compose.onNodeWithText("放弃修改").performClick()
        awaitText("只留一指宽")
        compose.onNode(card).performClick()
        compose.waitUntil(15000) { compose.onAllNodesWithTag("journal-entry").fetchSemanticsNodes().isNotEmpty() }
        entry.performScrollToNode(hasText("查看当前食谱"))
        compose.onNodeWithText("查看当前食谱").performScrollTo().assertIsDisplayed().performClick()
        awaitRecipeContent()
        assertEquals("只留一指宽", runBlocking { dao.entry(id)!!.note })
    }
}
