package com.ezmenu.app.ui.studio

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import com.ezmenu.app.ui.icons.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ezmenu.app.data.repository.JournalRepository
import com.ezmenu.app.data.local.dao.JournalListItem
import com.ezmenu.app.ui.components.EzPhoto
import com.ezmenu.app.util.ImageStorage
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map

@Composable fun JournalChapter(onOpen: (Long) -> Unit, onDiscover: () -> Unit) {
    val repository = LocalStudio.current.journalRepository
    val wide = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() >= 600.dp }
    var query by rememberSaveable { mutableStateOf("") }
    var recipeId by rememberSaveable { mutableStateOf<Long?>(null) }
    var dishTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var choosingDish by rememberSaveable { mutableStateOf(false) }
    var limit by rememberSaveable { mutableIntStateOf(60) }
    val rows = key(query.trim(), recipeId, dishTitle) {
        remember(limit) { repository.search(query, recipeId, dishTitle.takeIf { recipeId == null }, limit + 1) }
            .collectAsStateWithLifecycle(null).value
    }
    fun clearFilters() { query = ""; dishTitle = null; recipeId = null; limit = 60 }
    LazyColumn(Modifier.testTag("journal-list"), contentPadding = PaddingValues(StudioMargin),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item(key = "journal-heading") { ChapterHeading("手记") }
        item(key = "journal-filters") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SearchBox(query, { query = it; limit = 60 }, "搜索菜名、心得或下次调整", Modifier.testTag("journal-search"))
                TextButton({ choosingDish = true }) {
                    Text(dishTitle?.ifBlank { "旧版料理记录" } ?: "所有食谱")
                    Spacer(Modifier.width(6.dp))
                    MsIcon(MsGlyph.ArrowDownward, size = 16.dp)
                }
            }
        }
        if (rows == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else if (rows.isEmpty()) item {
            if (query.isNotBlank() || dishTitle != null)
                EmptyChapter("没有找到手记", action = "清除筛选", onAction = ::clearFilters)
            else EmptyChapter("暂无手记", "完成一次烹饪后，可以在这里记下心得。", "去灵感找道菜", onDiscover)
        }
        rows.orEmpty().take(limit).groupBy { dateLabel(it.cookedAt, "yyyy年M月") }.forEach { (month, entries) ->
            item(key = month) { SectionTitle(month) }
            items(entries, key = { it.id }) { log ->
                JournalCard(log, wide) { onOpen(log.id) }
            }
        }
        if (rows.orEmpty().size > limit) item { TextButton({ limit += 60 }) { Text("更早的日子") } }
    }
    if (choosingDish) JournalDishPicker(repository, recipeId, dishTitle, { choosingDish = false }) { id, title ->
        recipeId = id; dishTitle = title; limit = 60; choosingDish = false
    }
}

@Composable private fun JournalCard(log: JournalListItem, wide: Boolean, onOpen: () -> Unit) {
    val photo = remember(log.photosJson, log.coverRef) { JournalRepository.photos(log.photosJson).firstOrNull() ?: log.coverRef }
    val heading: @Composable () -> Unit = {
        Text(log.recipeTitle.ifBlank { "旧版料理记录" }, style = MaterialTheme.typography.headlineMedium)
        Text(dateLabel(log.cookedAt) + " · " + log.servings + " 人份" + if (log.source == "LEGACY") " · 旧版记录" else "",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        if (log.note.isNotBlank()) Text(log.note, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
    val adjustment: @Composable () -> Unit = {
        if (log.nextTime.isNotBlank()) Text("下次调整 · " + log.nextTime, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
    Paper(Modifier.fillMaxWidth().testTag("journal-card-${log.id}").clickable(onClick = onOpen)) {
        if (wide) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            EzPhoto(photo, log.recipeTitle, Modifier.fillMaxWidth(.32f).aspectRatio(1.65f).clip(RoundedCornerShape(12.dp)), placeholderLabel = log.recipeTitle)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { heading(); adjustment() }
        } else {
            heading()
            EzPhoto(photo, log.recipeTitle, Modifier.fillMaxWidth().aspectRatio(1.8f).clip(RoundedCornerShape(12.dp)), placeholderLabel = log.recipeTitle)
            adjustment()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun JournalDishPicker(
    repository: JournalRepository, selectedId: Long?, selectedTitle: String?, onDismiss: () -> Unit,
    onSelect: (Long?, String?) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var limit by rememberSaveable { mutableIntStateOf(50) }
    val dishes = key(query.trim()) {
        remember(limit) { repository.dishes(query, limit + 1) }.collectAsStateWithLifecycle(null).value
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(Modifier.fillMaxWidth().imePadding(), contentPadding = PaddingValues(start = StudioMargin, end = StudioMargin, bottom = StudioMargin),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { SectionTitle("按食谱筛选") }
            item { SearchBox(query, { query = it; limit = 50 }, "搜索做过的菜") }
            item { TextButton({ onSelect(null, null) }, Modifier.semantics { selected = selectedTitle == null }) { Text("所有食谱") } }
            if (dishes == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else if (dishes.isEmpty()) item { Text(if (query.isBlank()) "暂无做过的菜" else "没有找到这道菜") }
            items(dishes.orEmpty().take(limit), key = { it.recipeId?.let { id -> "id-$id" } ?: "title-${it.title}" }) { dish ->
                val selected = selectedTitle != null && dish.recipeId == selectedId && (selectedId != null || dish.title == selectedTitle)
                Surface({ onSelect(dish.recipeId, dish.title) }, Modifier.semantics { this.selected = selected }, shape = RoundedCornerShape(12.dp),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(dish.title.ifBlank { "旧版料理记录" }, Modifier.weight(1f))
                        Text("${dish.meals} 篇", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (dishes.orEmpty().size > limit) item { TextButton({ limit += 50 }) { Text("更多食谱") } }
        }
    }
}

@Composable fun JournalEntryChapter(id: Long, onBack: () -> Unit, onShare: (Long) -> Unit, onRecipe: (Long) -> Unit) {
    val repository = LocalStudio.current.journalRepository
    // Keep the delete callback alive until navigation completes, even if Room emits null first.
    val scope = rememberCoroutineScope { kotlinx.coroutines.Dispatchers.Main.immediate }
    val result by remember(id) { repository.entry(id).map { Result.success(it) } }.collectAsStateWithLifecycle(null)
    val log = result?.getOrNull()
    if (log == null) {
        Column {
            StudioTopBar("料理手记", onBack)
            if (result == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else Box(Modifier.padding(StudioMargin)) { EmptyChapter("暂时没有这篇手记", "返回手记列表后重试。") }
        }
        return
    }
    key(log.id) {
        val feedback = LocalStudioFeedback.current
        val context = LocalContext.current
        val storedPhotos = remember(log.photosJson) { JournalRepository.photos(log.photosJson) }
        val snapshot = remember(log.snapshot) { JournalRepository.snapshot(log.snapshot) }
        var note by rememberSaveable { mutableStateOf(log.note) }
        var next by rememberSaveable { mutableStateOf(log.nextTime) }
        var photos by rememberSaveable { mutableStateOf(storedPhotos) }
        var saving by remember { mutableStateOf(false) }
        var importing by remember { mutableStateOf(false) }
        var confirmDelete by rememberSaveable { mutableStateOf(false) }
        var confirmBack by rememberSaveable { mutableStateOf(false) }
        var message by rememberSaveable { mutableStateOf<String?>(null) }
        val busy = saving || importing
        val dirty = note.trim() != log.note || next.trim() != log.nextTime || photos != storedPhotos
        val recipeId = log.recipeId
        val sourceAvailable = recipeId != null && key(recipeId) {
            remember { repository.hasPublishedRecipe(recipeId) }.collectAsStateWithLifecycle(false).value
        }

        fun save(then: (() -> Unit)? = null) {
            if (busy) return
            confirmBack = false
            if (!dirty) { then?.invoke(); return }
            saving = true
            scope.launch {
                try {
                    repository.saveReflection(id, note, next, photos)
                    note = note.trim()
                    next = next.trim()
                    message = null
                    if (then == null) feedback("手记已保存") else then()
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { message = "保存失败，输入仍然保留，请重试。" }
                finally { saving = false }
            }
        }
        fun back() { if (!busy) { if (dirty) confirmBack = true else onBack() } }
        androidx.activity.compose.BackHandler(enabled = dirty || busy) { back() }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null && photos.size < 3) {
                importing = true
                scope.launch {
                    try {
                        val ref = ImageStorage.copyIntoAppStorage(context, uri)
                        if (ref != null) { photos = photos + ref; message = null } else message = "照片导入失败，请重试"
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { message = "照片导入失败，请重试" }
                    finally { importing = false }
                }
            }
        }
        Column {
            StudioTopBar("料理手记", ::back, actions = {
                StudioAction(MsGlyph.Delete, "删除手记", { confirmDelete = true }, enabled = !busy)
                StudioAction(MsGlyph.Share, "分享", { save { onShare(id) } }, enabled = !busy && snapshot != null)
            })
            message?.let { Text(it, Modifier.padding(horizontal = StudioMargin), color = MaterialTheme.colorScheme.error) }
            LazyColumn(Modifier.testTag("journal-entry"), contentPadding = PaddingValues(StudioMargin), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                item { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    EditorialHeading(log.recipeTitle.ifBlank { "旧版料理记录" }, subtitle = dateLabel(log.cookedAt,"yyyy年M月d日 HH:mm") + " · " + log.servings + " 人份")
                    if (sourceAvailable) TextButton({ save { onRecipe(recipeId) } }, enabled = !busy, contentPadding = PaddingValues(horizontal = 0.dp)) {
                        MsIcon(MsGlyph.MenuBook, size = 18.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("查看当前食谱")
                    }
                } }
                item { SectionTitle("成品照片", action = { Text("${photos.size} / 3", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }) }
                items(photos) { ref -> Column {
                    EzPhoto(ref, "成品照片", Modifier.fillMaxWidth().aspectRatio(1.4f).clip(RoundedCornerShape(12.dp)), previewable = true)
                    TextButton({ photos = photos - ref }, enabled = !busy) { Text("移除照片") }
                } }
                if (photos.size < 3) item { OutlinedButton({ picker.launch("image/*") }, enabled = !busy) { Text(if (importing) "正在导入…" else "添加照片") } }
                item { OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth().testTag("journal-note"), enabled = !busy, label = { Text("心得") }, minLines = 3) }
                item { OutlinedTextField(next, { next = it }, Modifier.fillMaxWidth().testTag("journal-adjustment"), enabled = !busy, label = { Text("下次调整") }, minLines = 2) }
                item { Button({ save() }, enabled = dirty && !busy, modifier = Modifier.fillMaxWidth()) { Text(if (saving) "正在保存…" else "保存手记") } }
                item { SectionTitle("当时的配方") }
                if (snapshot == null) item { EmptyChapter("旧版未保存当时配方") } else item { SnapshotContent(snapshot) }
            }
        }
        if (confirmDelete) AlertDialog(
            onDismissRequest = { if (!busy) confirmDelete = false },
            title = { Text("删除这篇手记？") },
            text = { Text("本次下厨记录、心得和当时的配方将永久删除，原食谱会保留。") },
            confirmButton = { TextButton({
                if (!saving && !importing) {
                    saving = true
                    scope.launch {
                        try {
                            repository.delete(id)
                            feedback("手记已删除")
                            onBack()
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { message = "删除失败，请重试。" }
                        finally { confirmDelete = false; saving = false }
                    }
                }
            }, enabled = !busy) { Text("确认删除", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ confirmDelete = false }, enabled = !busy) { Text("取消") } },
        )
        if (confirmBack) AlertDialog(onDismissRequest = { confirmBack = false },
            title = { Text("保存手记的修改？") },
            confirmButton = { Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button({ save(onBack) }, Modifier.fillMaxWidth()) { Text("保存并返回") }
                TextButton({ confirmBack = false }, Modifier.fillMaxWidth()) { Text("继续编辑") }
                TextButton({ confirmBack = false; onBack() }, Modifier.fillMaxWidth()) { Text("放弃修改", color = MaterialTheme.colorScheme.error) }
            } })
    }
}
