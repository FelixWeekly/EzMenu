package com.ezmenu.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.ezmenu.app.data.local.entity.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.*
import org.junit.Assert.assertEquals
import java.io.File

class PantryUiRegressionTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun pasteExpandChangeGroupAndReturnFromDetail() {
        val app = ApplicationProvider.getApplicationContext<EzMenuApplication>()
        val settings = app.services.settingsRepository
        val dao = app.services.database.recipeDao()
        val args = InstrumentationRegistry.getArguments()
        val before = runBlocking { settings.exportSettings() }
        val ids = mutableListOf<Long>()
        fun awaitVisibleNode(matcher: SemanticsMatcher) {
            compose.waitUntil(15000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        }
        fun capture(suffix: String) {
            val name = args.getString("pantryShot") ?: return
            compose.mainClock.advanceTimeBy(450)
            compose.waitForIdle()
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            File(app.cacheDir, "pantry-$name-$suffix.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        try {
            runBlocking {
                withTimeout(20000) { app.services.ready.first { it } }
                settings.setLeftovers(emptyList())
                settings.setIncludeStaples(false)
                args.getString("theme")?.let { settings.setTheme(it) }
                suspend fun seed(title: String, names: List<String>): Long = dao.saveFullGraph(
                    RecipeEntity(title = title, cookTimeMinutes = 12, coverImageRef = "drawable:recipe_mushroom_soup"),
                    listOf(IngredientGroupEntity(recipeId = 0, name = "主料")),
                    listOf(names.map { IngredientEntity(groupId = 0, recipeId = 0, name = it) }),
                    emptyList(), emptyList())
                ids += seed("白玉菇炒冬笋", listOf("白玉菇", "冬笋", "海盐", "清水"))
                ids += seed("葱香菌菇汤", listOf("白玉菇", "冬笋", "海盐与黑胡椒", "葱花", "姜丝"))
                ids += seed("清炒白玉菇", listOf("白玉菇", "食用油"))
            }
            compose.onNodeWithTag("nav-discover").performClick()
            val grid = compose.onNodeWithTag("inspiration-grid")
            fun scrollToResult(matcher: SemanticsMatcher) {
                // The grid is mounted before Room has emitted the newly selected group or restored page.
                compose.waitUntil(15000) {
                    try {
                        grid.performScrollToNode(matcher)
                        true
                    } catch (failure: AssertionError) {
                        if (!failure.message.orEmpty().startsWith("No node found that matches")) throw failure
                        false
                    }
                }
            }
            val field = compose.onNodeWithTag("pantry-input")
            grid.performScrollToNode(hasTestTag("pantry-input"))
            field.performClick().performTextInput("白玉菇，冬笋\n白玉菇")
            capture("input")
            field.performImeAction()
            awaitVisibleNode(hasText("白玉菇") and hasClickAction())
            val switch = compose.onNode(hasText("家中有盐、油、水") and isToggleable())
            switch.performScrollTo().performClick()
            compose.waitUntil(10000) { runBlocking { settings.pantrySelection.first().includeStaples } }
            assertEquals(listOf("白玉菇", "冬笋"), runBlocking { settings.pantrySelection.first().names })

            val first = hasTestTag("recommendation-" + ids[0])
            scrollToResult(first)
            compose.onNode(first).onChildren().filterToOne(hasText("食材种类已齐")).assertExists()
            capture("ready")

            grid.performScrollToNode(hasText("换一组"))
            compose.onNodeWithText("换一组").performClick()
            val last = hasTestTag("recommendation-" + ids[1])
            scrollToResult(last)
            compose.onNodeWithText("还缺 3 样").assertExists()
            compose.onNodeWithText("复制缺少的食材").performScrollTo().performClick()
            compose.runOnIdle {
                val clipboard = app.getSystemService(android.content.ClipboardManager::class.java)
                assertEquals("黑胡椒\n葱花\n姜丝", clipboard.primaryClip!!.getItemAt(0).text.toString())
            }
            compose.onNodeWithText("查看全部食材").performScrollTo().performClick()
            awaitVisibleNode(hasText("还缺 · 黑胡椒、葱花、姜丝"))
            compose.onNodeWithText("还缺 · 黑胡椒、葱花、姜丝").performScrollTo()
            capture("expanded")
            compose.onNodeWithText("葱香菌菇汤").performScrollTo().performClick()
            awaitVisibleNode(hasTestTag("recipe-content"))
            compose.onNodeWithContentDescription("返回").performClick()
            awaitVisibleNode(hasTestTag("inspiration-grid"))
            scrollToResult(last)
            compose.onNodeWithText("还缺 3 样").assertExists()
            grid.performScrollToNode(hasText("换一组"))
            compose.onNodeWithText("换一组").performClick()
            scrollToResult(first)
            grid.performScrollToNode(hasText("修改食材"))
            compose.onNodeWithText("修改食材").performClick()
            compose.onNodeWithContentDescription("修改食材，冬笋").performClick()
            val name = compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog()))
            name.performTextReplacement("白玉菇")
            compose.onNodeWithText("保存").assertIsNotEnabled()
            name.performTextReplacement("春笋")
            compose.onNodeWithText("保存").performClick()
            awaitVisibleNode(hasContentDescription("移除食材，春笋"))
            assertEquals(listOf("白玉菇", "春笋"), runBlocking { settings.pantrySelection.first().names })
            grid.performScrollToNode(hasContentDescription("移除食材，白玉菇"))
            compose.onNodeWithContentDescription("移除食材，白玉菇").performClick()
            compose.onNodeWithContentDescription("移除食材，春笋").performClick()
            compose.waitUntil(10000) { runBlocking { settings.pantrySelection.first().names.isEmpty() } }
            field.performScrollTo().performTextInput("测试中不存在的食材")
            compose.onNodeWithContentDescription("添加食材").performClick()
            scrollToResult(hasText("没有与这些食材匹配的食谱，可以添加或移除上方的食材。"))
        } finally {
            runBlocking {
                ids.forEach { dao.deleteRecipe(it) }
                settings.importSettings(before)
            }
        }
    }
}
