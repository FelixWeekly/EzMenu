package com.ezmenu.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ezmenu.app.ui.components.PhotoActions
import com.ezmenu.app.ui.components.rememberPhotoImporter
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhotoImportRegressionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun cancellationUnavailableCameraAndEmptyOutputPreserveOldPhotoAndReleaseCache() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val launched = mutableListOf<Uri>()
        val errors = mutableListOf<String>()
        val registry = object : ActivityResultRegistry(), ActivityResultRegistryOwner {
            override val activityResultRegistry get() = this

            override fun <I, O> onLaunch(
                requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
            ) {
                val intent = contract.createIntent(context, input)
                assertEquals(android.provider.MediaStore.ACTION_IMAGE_CAPTURE, intent.action)
                assertTrue(intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0)
                val uri = requireNotNull(intent.clipData?.getItemAt(0)?.uri)
                assertEquals("content", uri.scheme)
                launched.add(uri)
                when (launched.size) {
                    1 -> dispatchResult(requestCode, Activity.RESULT_CANCELED, null)
                    2 -> throw ActivityNotFoundException()
                    else -> dispatchResult(requestCode, Activity.RESULT_OK, null)
                }
            }
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registry) {
                MaterialTheme {
                    val importer = rememberPhotoImporter(onError = { errors.add(it) }) { _, _ ->
                        fail("Unsuccessful capture replaced a photo")
                    }
                    PhotoActions(importer, !importer.busy, "封面", ref = "drawable:recipe_beef_stew")
                }
            }
        }
        repeat(3) { index ->
            compose.onNodeWithText("重拍").assertIsEnabled().performClick()
            compose.waitUntil(10_000) {
                val uri = launched.getOrNull(index) ?: return@waitUntil false
                !File(context.cacheDir, "captures/${uri.lastPathSegment}").exists()
            }
            compose.onNodeWithText("相册").assertIsEnabled()
            assertEquals(index, errors.size)
        }
        assertEquals(3, launched.distinct().size)
    }
}
