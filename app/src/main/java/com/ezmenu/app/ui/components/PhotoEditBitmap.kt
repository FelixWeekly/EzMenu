package com.ezmenu.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.net.toUri
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import com.ezmenu.app.util.CoverReferences
import java.io.File
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** ImageStorage has already normalized EXIF on import. Bound decoding for older restored files too. */
internal suspend fun loadPhotoForEdit(context: Context, ref: String): Bitmap = withContext(Dispatchers.IO) {
    val drawable = PhotoCatalog.resolve(ref)
    fun open(): InputStream = when {
        drawable != null -> context.resources.openRawResource(drawable)
        ref.startsWith("content://") -> requireNotNull(context.contentResolver.openInputStream(ref.toUri()))
        else -> requireNotNull(CoverReferences.resolve(context.filesDir, ref)).inputStream()
    }
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
    open().use { BitmapFactory.decodeStream(it, null, options) }
    require(options.outWidth > 0 && options.outHeight > 0)
    options.inJustDecodeBounds = false
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 1600) {
        options.inSampleSize *= 2
    }
    requireNotNull(open().use { BitmapFactory.decodeStream(it, null, options) })
}

internal fun Canvas.drawPhotoCrop(source: Bitmap, crop: PhotoCrop, paint: Paint) = withSave {
    val frame = crop.window(source.width, source.height)
    translate(frame.imageWidth / 2f - frame.left, frame.imageHeight / 2f - frame.top)
    rotate(crop.turns * 90f)
    translate(-source.width / 2f, -source.height / 2f)
    drawBitmap(source, null, Rect(0, 0, source.width, source.height), paint)
}

/** The old reference may also belong to a published recipe, another step, or a journal snapshot. */
internal suspend fun savePhotoEdit(context: Context, source: Bitmap, crop: PhotoCrop): String {
    val directory = File(context.filesDir, "covers")
    val target = File(directory, "cover_${UUID.randomUUID()}.jpg")
    try {
        withContext(Dispatchers.IO) {
            check(directory.mkdirs() || directory.isDirectory)
            val window = crop.window(source.width, source.height)
            val output = createBitmap(window.width, window.height)
            try {
                Canvas(output).apply {
                    drawColor(Color.WHITE)
                    drawPhotoCrop(source, crop, Paint(Paint.FILTER_BITMAP_FLAG))
                }
                target.outputStream().use { check(output.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
            } finally {
                output.recycle()
            }
        }
        return "cover:${target.name}"
    } catch (e: Exception) {
        withContext(NonCancellable + Dispatchers.IO) { target.delete() }
        throw e
    }
}
