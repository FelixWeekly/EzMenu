package com.ezmenu.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ezmenu.app.util.CoverReferences
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.ezmenu.app.ui.icons.MsIcon
import com.ezmenu.app.ui.icons.MsGlyph


@Composable
fun EzPhoto(
    ref: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    placeholderLabel: String? = null,
    previewable: Boolean = false,
) {
    val drawableId = PhotoCatalog.resolve(ref)
    val context = LocalContext.current
    val model = when {
        drawableId != null -> drawableId
        ref?.startsWith("content://") == true -> ref
        isLoadableUri(ref) -> CoverReferences.resolve(context.filesDir, ref)
        else -> null
    }
    val viewing = if (previewable && model != null) rememberSaveable(ref) { mutableStateOf(false) } else null
    val photoModifier = if (viewing != null) {
        modifier.clickable(role = Role.Button, onClickLabel = "查看大图") { viewing.value = true }
    } else modifier

    when {
        isLoadableUri(ref) -> {
            Box(modifier = photoModifier) {
                PhotoPlaceholder(Modifier.fillMaxSize())
                if (model != null) AsyncImage(
                    model = model, contentDescription = contentDescription,
                    modifier = Modifier.fillMaxSize(), contentScale = contentScale,
                )
            }
        }

        drawableId != null -> {
            AsyncImage(
                model = drawableId,
                contentDescription = contentDescription,
                modifier = photoModifier,
                contentScale = contentScale,
            )
        }

        else -> PhotoPlaceholder(modifier = modifier)
    }
    if (model != null && viewing?.value == true) {
        PhotoViewer(model, contentDescription) { viewing.value = false }
    }
}

@Composable
private fun PhotoViewer(model: Any, description: String?, onClose: () -> Unit) {
    var loading by remember(model) { mutableStateOf(true) }
    var failed by remember(model) { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).testTag("photo-viewer")) {
            IconButton(onClose, Modifier.align(Alignment.End).padding(8.dp)) {
                MsIcon(MsGlyph.Close, tint = Color.White, contentDescription = "关闭大图")
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                AsyncImage(
                    model = model, contentDescription = description,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                    onSuccess = { loading = false },
                    onError = { loading = false; failed = true },
                )
                if (loading) CircularProgressIndicator(color = Color.White)
                if (failed) Text("无法加载图片", color = Color.White)
            }
        }
    }
}


private fun isLoadableUri(ref: String?): Boolean =
    ref != null && (
        ref.startsWith("cover:") ||
            ref.startsWith("content://") ||
            ref.startsWith("file://") ||
            ref.startsWith("/")
        )


@Composable
private fun PhotoPlaceholder(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.background(
            Brush.linearGradient(
                listOf(
                    androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainer,
                    androidx.compose.material3.MaterialTheme.colorScheme.primaryContainer,
                    androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
            ),
        ),
        contentAlignment = Alignment.Center,
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            MsIcon(MsGlyph.Skillet,size=42.dp,tint=androidx.compose.material3.MaterialTheme.colorScheme.primary.copy(alpha=.28f))
        }
    }
}
