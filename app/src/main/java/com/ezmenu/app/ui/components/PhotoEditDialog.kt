package com.ezmenu.app.ui.components

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.withSave
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val cropSaver = listSaver<PhotoCrop, Any>(
    save = { listOf(it.turns, it.ratio, it.zoom, it.panX, it.panY) },
    restore = { PhotoCrop(it[0] as Int, it[1] as Float, it[2] as Float, it[3] as Float, it[4] as Float) },
)
private val ratios = listOf("原图" to 0f, "1:1" to 1f, "4:3" to 4f / 3, "8:5" to 8f / 5, "3:4" to 3f / 4)

@Composable
fun PhotoEditDialog(ref: String, onDismiss: () -> Unit, onApply: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val edit = rememberSaveable(ref, stateSaver = cropSaver) { mutableStateOf(PhotoCrop()) }
    var source by remember(ref) { mutableStateOf<Bitmap?>(null) }
    var error by remember(ref) { mutableStateOf<String?>(null) }
    var saving by remember(ref) { mutableStateOf(false) }
    LaunchedEffect(ref) {
        try {
            source = loadPhotoForEdit(context, ref)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "无法读取照片，请重新选择"
        }
    }
    fun applyEdit() {
        val bitmap = source ?: return
        if (saving) return
        val crop = edit.value
        val frame = crop.window(bitmap.width, bitmap.height)
        if (crop.turns == 0 && frame.width == bitmap.width && frame.height == bitmap.height) {
            onDismiss()
            return
        }
        saving = true
        error = null
        scope.launch {
            val result = try {
                savePhotoEdit(context, bitmap, crop)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "照片保存失败，请重试"
                saving = false
                return@launch
            }
            onApply(result)
        }
    }

    Dialog(onDismissRequest = { if (!saving) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("photo-edit")) {
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onDismiss, enabled = !saving) { Text("取消") }
                    Text("编辑照片", Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
                    Button(::applyEdit, enabled = source != null && !saving) {
                        if (saving) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Text("应用")
                    }
                }
                error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
                val bitmap = source
                if (bitmap == null) {
                    if (error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                } else BoxWithConstraints(Modifier.fillMaxSize()) {
                    if (maxWidth > maxHeight) {
                        val controlsWidth = minOf(360.dp, maxWidth * .48f)
                        Row {
                            CropPreview(bitmap, edit, !saving, Modifier.weight(1f).fillMaxHeight())
                            CropControls(bitmap, edit, !saving, Modifier.width(controlsWidth))
                        }
                    } else {
                        val controlsHeight = maxHeight * .5f
                        Column {
                            CropPreview(bitmap, edit, !saving, Modifier.fillMaxWidth().weight(1f))
                            CropControls(bitmap, edit, !saving, Modifier.fillMaxWidth().heightIn(max = controlsHeight))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CropControls(bitmap: Bitmap, edit: MutableState<PhotoCrop>, enabled: Boolean, modifier: Modifier) {
    var crop by edit
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ratios.forEach { (label, ratio) ->
                FilterChip(selected = crop.ratio == ratio, enabled = enabled, label = { Text(label) },
                    onClick = { crop = crop.copy(ratio = ratio) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${(crop.zoom * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge)
            Slider(value = crop.zoom, valueRange = 1f..PhotoCrop.MAX_ZOOM, enabled = enabled,
                modifier = Modifier.weight(1f).semantics { contentDescription = "缩放照片" },
                onValueChange = { crop = crop.transform(bitmap.width, bitmap.height, it) })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            OutlinedButton({ crop = crop.rotate() }, enabled = enabled) { Text("旋转") }
            TextButton({ crop = PhotoCrop() }, enabled = enabled && crop != PhotoCrop()) { Text("重置") }
        }
    }
}

@Composable
private fun CropPreview(bitmap: Bitmap, edit: MutableState<PhotoCrop>, enabled: Boolean, modifier: Modifier) {
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    val frame = edit.value.window(bitmap.width, bitmap.height)
    Box(modifier.background(Color.Black).padding(12.dp), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier.aspectRatio(frame.width.toFloat() / frame.height)
                .clipToBounds().testTag("photo-edit-preview")
                .semantics { contentDescription = "裁剪预览，可拖动或双指缩放" }
                .pointerInput(bitmap, enabled) {
                    if (enabled) detectTransformGestures { anchor, pan, zoom, _ ->
                        val crop = edit.value
                        edit.value = crop.transform(bitmap.width, bitmap.height, crop.zoom * zoom,
                            pan.x / size.width, pan.y / size.height, anchor.x / size.width, anchor.y / size.height)
                    }
                },
        ) {
            drawRect(Color.White)
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.withSave {
                    scale(size.width / frame.width, size.height / frame.height)
                    drawPhotoCrop(bitmap, edit.value, paint)
                }
            }
            val grid = Color.White.copy(alpha = .38f)
            for (third in 1..2) {
                val x = size.width * third / 3f
                val y = size.height * third / 3f
                drawLine(grid, Offset(x, 0f), Offset(x, size.height), .75.dp.toPx())
                drawLine(grid, Offset(0f, y), Offset(size.width, y), .75.dp.toPx())
            }
        }
    }
}
