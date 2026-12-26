package com.ezmenu.app.util

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File

/** Give the camera a single full-resolution destination, never an existing recipe file. */
internal class CameraCapture : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent =
        super.createIntent(context, input).apply {
            clipData = ClipData.newRawUri("photo", input)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }

    companion object {
        fun prepare(context: Context): Uri {
            val dir = File(context.cacheDir, "captures")
            check(dir.isDirectory || dir.mkdirs())
            // If Android discarded the entire task, no activity result will arrive.
            val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
            val output = File.createTempFile("capture_", ".jpg", dir)
            return FileProvider.getUriForFile(context, "${context.packageName}.files", output)
        }

        fun discard(context: Context, uri: Uri) {
            context.contentResolver.delete(uri, null, null)
        }
    }
}
