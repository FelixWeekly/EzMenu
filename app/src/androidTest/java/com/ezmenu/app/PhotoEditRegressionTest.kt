package com.ezmenu.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ezmenu.app.ui.components.PhotoEditDialog
import com.ezmenu.app.util.CoverReferences
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhotoEditRegressionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun cancelOrApplyLeavesTheOriginalPhotoIntact() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val directory = File(context.filesDir, "covers").apply { mkdirs() }
        val file = File.createTempFile("test-edit-", ".png", directory)
        val open = mutableStateOf(true)
        val result = mutableStateOf<String?>(null)
        try {
            val source = createBitmap(160, 80)
            Canvas(source).apply {
                drawColor(Color.RED)
                drawRect(80f, 0f, 160f, 80f, Paint().apply { color = Color.BLUE })
            }
            file.outputStream().use { assertTrue(source.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            source.recycle()
            val original = file.readBytes()
            compose.setContent {
                MaterialTheme {
                    if (open.value) PhotoEditDialog("cover:${file.name}", { open.value = false }) {
                        result.value = it
                        open.value = false
                    }
                }
            }
            fun rotate() {
                compose.waitUntil(10_000) { compose.onAllNodesWithTag("photo-edit-preview").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("旋转").performClick()
            }
            rotate()
            compose.onNodeWithText("取消").performClick()
            compose.onNodeWithTag("photo-edit").assertDoesNotExist()
            assertNull(result.value)
            compose.runOnIdle { open.value = true }
            rotate()
            compose.onNodeWithText("1:1").performClick()
            compose.onNodeWithText("应用").performClick()
            compose.waitUntil(10_000) { result.value != null }

            val output = requireNotNull(CoverReferences.resolve(context.filesDir, result.value))
            assertNotEquals(file, output)
            assertArrayEquals(original, file.readBytes())
            val edited = requireNotNull(BitmapFactory.decodeFile(output.path))
            assertEquals(80, edited.width)
            assertEquals(80, edited.height)
            assertTrue(Color.red(edited.getPixel(40, 10)) > 245)
            assertTrue(Color.blue(edited.getPixel(40, 70)) > 245)
            edited.recycle()
        } finally {
            file.delete()
            CoverReferences.resolve(context.filesDir, result.value)?.delete()
        }
    }
}
