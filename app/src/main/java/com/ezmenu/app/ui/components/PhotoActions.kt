package com.ezmenu.app.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.ezmenu.app.ui.icons.MsGlyph
import com.ezmenu.app.ui.icons.MsIcon
import com.ezmenu.app.util.CameraCapture
import com.ezmenu.app.util.ImageStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class PhotoImporter(
    val busy: Boolean,
    val capture: (Long?) -> Unit,
    val choose: (Long?) -> Unit,
)

/** A single pair of launchers per screen, independent of which lazy items are composed. */
@Composable
internal fun rememberPhotoImporter(
    beforeLaunch: suspend () -> Boolean = { true },
    onError: (String) -> Unit,
    onImported: suspend (target: Long?, ref: String) -> Unit,
): PhotoImporter {
    val context = LocalContext.current.applicationContext
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val applyPhoto by rememberUpdatedState(onImported)
    var preparing by remember { mutableStateOf(false) }
    var pending by rememberSaveable { mutableStateOf(false) }
    var target by rememberSaveable { mutableStateOf<Long?>(null) }
    var captureUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var result by rememberSaveable { mutableStateOf<Uri?>(null) }

    fun finish() {
        val temp = captureUri
        captureUri = null
        result = null
        target = null
        pending = false
        if (temp != null) scope.launch(Dispatchers.IO) {
            runCatching { CameraCapture.discard(context, temp) }
        }
    }

    val camera = rememberLauncherForActivityResult(CameraCapture()) { success ->
        if (success && captureUri != null) result = captureUri else finish()
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) result = uri else finish()
    }
    // A restored launcher can deliver during registration. Capture the key here so
    // the initial (empty) composition cannot start a second import of that result.
    val uri = result
    if (uri != null) LaunchedEffect(uri) {
        val ref = ImageStorage.copyIntoAppStorage(context, uri)
        if (ref == null) onError("无法读取照片，请重新拍摄或选择其他图片")
        else applyPhoto(target, ref)
        finish()
    }

    fun start(id: Long?, takePhoto: Boolean) {
        if (preparing || pending) return
        preparing = true
        focus.clearFocus()
        scope.launch {
            try {
                if (!beforeLaunch()) return@launch
                target = id
                if (takePhoto) captureUri = withContext(Dispatchers.IO) { CameraCapture.prepare(context) }
                pending = true
                if (takePhoto) camera.launch(requireNotNull(captureUri))
                else gallery.launch("image/*")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                finish()
                onError(if (takePhoto) "无法打开相机，请从相册选择照片" else "无法打开相册，请稍后重试")
            } finally {
                preparing = false
            }
        }
    }
    return PhotoImporter(preparing || pending, { start(it, true) }, { start(it, false) })
}

@Composable
internal fun PhotoActions(
    importer: PhotoImporter,
    enabled: Boolean,
    label: String,
    target: Long? = null,
    ref: String? = null,
    onChange: (String?) -> Unit = {},
) {
    var editing by rememberSaveable(ref) { mutableStateOf(false) }
    var removing by rememberSaveable(ref) { mutableStateOf(false) }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val padding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
        FilledTonalButton(
            { importer.capture(target) }, Modifier.heightIn(min = 48.dp).testTag("camera-$label"),
            enabled = enabled, contentPadding = padding,
        ) {
            MsIcon(MsGlyph.PhotoCamera, size = 20.dp)
            Spacer(Modifier.width(5.dp))
            Text(if (ref == null) "拍照" else "重拍")
        }
        OutlinedButton(
            { importer.choose(target) }, Modifier.heightIn(min = 48.dp).testTag("gallery-$label"),
            enabled = enabled, contentPadding = padding,
        ) {
            MsIcon(MsGlyph.AddPhotoAlternate, size = 20.dp)
            Spacer(Modifier.width(5.dp))
            Text("相册")
        }
        if (ref != null) {
            TextButton({ editing = true }, Modifier.heightIn(min = 48.dp).testTag("edit-$label"),
                enabled = enabled, contentPadding = padding) { Text("编辑") }
            IconButton({ removing = true }, enabled = enabled) {
                MsIcon(MsGlyph.Delete, contentDescription = "移除$label", tint = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (ref != null && editing) PhotoEditDialog(ref, onDismiss = { editing = false }) {
        editing = false
        onChange(it)
    }
    if (ref != null && removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("移除$label？") },
        confirmButton = { TextButton({ removing = false; onChange(null) }) { Text("移除") } },
        dismissButton = { TextButton({ removing = false }) { Text("取消") } },
    )
}
