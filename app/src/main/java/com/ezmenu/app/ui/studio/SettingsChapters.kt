package com.ezmenu.app.ui.studio

import android.content.Intent
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.sp
import com.ezmenu.app.ui.icons.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.content.FileProvider
import coil3.compose.AsyncImage
import com.ezmenu.app.data.repository.ArchiveRepository
import com.ezmenu.app.data.repository.browsePages
import com.ezmenu.app.BuildConfig
import com.ezmenu.app.domain.model.RecipeSnapshot
import com.ezmenu.app.util.RecipeExport
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flowOn
import java.io.File

@Composable fun ProfileChapter(onSettings: ()->Unit,onArchive: ()->Unit,onTrash: ()->Unit,onDrafts: ()->Unit,onAbout: ()->Unit) {
    val s=LocalStudio.current
    val nickname by s.settingsRepository.nickname.collectAsStateWithLifecycle("我的厨房")
    val count by remember{s.database.journalDao().personalCount()}.collectAsStateWithLifecycle(0)
    val legacy by remember{s.database.journalDao().legacyCount()}.collectAsStateWithLifecycle(0)
    val recipes by remember{s.recipeRepository.observePublishedCount()}.collectAsStateWithLifecycle(0)
    LazyColumn(Modifier.testTag("profile-list"),contentPadding=PaddingValues(StudioMargin),verticalArrangement=Arrangement.spacedBy(24.dp)){
        item{ChapterHeading("我的"){StudioAction(MsGlyph.Tune,"设置",onSettings)}}
        item{Row(Modifier.fillMaxWidth().padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)){
            Surface(shape=RoundedCornerShape(20.dp),color=MaterialTheme.colorScheme.primaryContainer){Box(Modifier.size(68.dp),contentAlignment=Alignment.Center){MsIcon(MsGlyph.Kitchen,size=32.dp,tint=MaterialTheme.colorScheme.primary)}}
            Text(nickname,style=MaterialTheme.typography.headlineMedium)
        }}
        item{Surface(shape=RoundedCornerShape(18.dp),color=MaterialTheme.colorScheme.surfaceContainerLowest){
            Row(Modifier.fillMaxWidth().padding(vertical=22.dp)){
                ProfileStat(recipes,"食谱",Modifier.weight(1f))
                VerticalDivider(Modifier.height(48.dp),color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.35f))
                ProfileStat(count,"下厨",Modifier.weight(1f))
                if(legacy>0){VerticalDivider(Modifier.height(48.dp),color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.35f));ProfileStat(legacy,"旧版记录",Modifier.weight(1f))}
            }
        }}
        item { SectionTitle("厨房档案") }
        item{Surface(shape=RoundedCornerShape(18.dp),color=MaterialTheme.colorScheme.surfaceContainerLowest){Column{
            ProfileRow(MsGlyph.Drafts,"草稿箱",onDrafts)
            HorizontalDivider(Modifier.padding(start=64.dp),color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.25f))
            ProfileRow(MsGlyph.Delete,"回收站",onTrash)
            HorizontalDivider(Modifier.padding(start=64.dp),color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.25f))
            ProfileRow(MsGlyph.DownloadForOffline,"备份与恢复",onArchive)
        }}}
        item { SectionTitle("偏好与应用") }
        item{Surface(shape=RoundedCornerShape(18.dp),color=MaterialTheme.colorScheme.surfaceContainerLowest){Column{
            ProfileRow(MsGlyph.LightMode,"厨房与外观设置",onSettings)
            HorizontalDivider(Modifier.padding(start=64.dp),color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.25f))
            ProfileRow(MsGlyph.Info,"关于旬食",onAbout)
        }}}

    }
}
@Composable private fun ProfileStat(value: Int,label: String,modifier: Modifier=Modifier){
    Column(modifier,horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(6.dp)){
        Text(value.toString(),style=MaterialTheme.typography.displaySmall.copy(fontSize=28.sp),color=MaterialTheme.colorScheme.primary)
        Text(label,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable private fun ProfileRow(icon: MsGlyph,title: String,onClick: ()->Unit){
    Surface(onClick,color=MaterialTheme.colorScheme.surfaceContainerLowest){Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)){
        Surface(shape=RoundedCornerShape(10.dp),color=MaterialTheme.colorScheme.surfaceContainerLow){Box(Modifier.size(36.dp),contentAlignment=Alignment.Center){MsIcon(icon,tint=MaterialTheme.colorScheme.primary)}}
        Text(title,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
        MsIcon(MsGlyph.ChevronRight,tint=MaterialTheme.colorScheme.onSurfaceVariant)
    }}
}
@Composable fun SettingsChapter(onBack: ()->Unit) {
    val feedback=LocalStudioFeedback.current
    val s=LocalStudio.current;val scope=rememberCoroutineScope { kotlinx.coroutines.Dispatchers.Main.immediate }
    val mode by s.settingsRepository.theme.collectAsStateWithLifecycle("system")
    val savedName by s.settingsRepository.nickname.collectAsStateWithLifecycle("我的厨房")
    val n by s.settingsRepository.defaultServings.collectAsStateWithLifecycle(2)
    val keep by s.settingsRepository.keepScreenOn.collectAsStateWithLifecycle(true)
    var name by rememberSaveable{mutableStateOf("")};LaunchedEffect(savedName){name=savedName}
    Column{StudioTopBar("厨房与外观",onBack);LazyColumn(contentPadding=PaddingValues(StudioMargin),verticalArrangement=Arrangement.spacedBy(20.dp)){
        item{Paper(Modifier.fillMaxWidth()){
            Text("厨房昵称",style=MaterialTheme.typography.headlineSmall)
            OutlinedTextField(name,{name=it},Modifier.fillMaxWidth(),label={Text("厨房昵称")},singleLine=true)
            Button({scope.launch{s.settingsRepository.setNickname(name);feedback("昵称已保存")}}){Text("保存昵称")}
        }}
        item{Paper(Modifier.fillMaxWidth()){
            Text("外观",style=MaterialTheme.typography.headlineSmall)
            Column(Modifier.selectableGroup()) {
                listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色").forEach { (key, label) ->
                    Row(Modifier.fillMaxWidth().selectable(mode == key, role = Role.RadioButton) {
                        scope.launch { s.settingsRepository.setTheme(key) }
                    }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        RadioButton(mode == key, onClick = null)
                        Text(label)
                    }
                }
            }
        }}
        item{Paper(Modifier.fillMaxWidth()){
            Text("默认份量",style=MaterialTheme.typography.headlineSmall)
            ServingsControl(n, { scope.launch { s.settingsRepository.setDefaultServings(it) } })
        }}
        item { Paper(Modifier.fillMaxWidth()) { Row(Modifier.fillMaxWidth().toggleable(keep, role = Role.Switch) {
            scope.launch { s.settingsRepository.setKeepScreenOn(it) }
        }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("下厨时屏幕常亮", Modifier.weight(1f))
            Switch(keep, onCheckedChange = null)
        } } }
    }}
}

@Composable fun ArchiveChapter(onBack: ()->Unit) {
    val s=LocalStudio.current;val context=LocalContext.current;val scope=rememberCoroutineScope { kotlinx.coroutines.Dispatchers.Main.immediate }
    var operation by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("") }
    var statusArea by remember { mutableStateOf("") }
    val busy = operation != null
    var importFile by remember { mutableStateOf<File?>(null) }
    var inspection by remember { mutableStateOf<ArchiveRepository.Inspection?>(null) }
    val archive = File(context.cacheDir, "exports/ezmenu-backup.ezmenu")
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) operation = null else scope.launch {
            operation = "export"
            statusArea = "export"
            try {
                copyExport(context, archive, uri)
                status = "备份已导出"
            } catch (e: Exception) { status = "导出失败，请重试" }
            finally { operation = null }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) operation = null else scope.launch {
            operation = "inspect"
            statusArea = "restore"
            try {
                val file = File(context.cacheDir, "incoming.ezmenu")
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                        file.outputStream().use { input.copyTo(it) }
                    }
                }
                inspection = s.archiveRepository.inspect(file)
                importFile = file
            } catch (e: Exception) { status = e.message ?: "备份无法读取" }
            finally { operation = null }
        }
    }
    Column{StudioTopBar("备份与恢复",onBack);LazyColumn(contentPadding=PaddingValues(StudioMargin),verticalArrangement=Arrangement.spacedBy(20.dp)){
        item{Paper(Modifier.fillMaxWidth()){
            Text("导出完整备份",style=MaterialTheme.typography.headlineSmall)
            Text("包含食谱、手记、草稿、照片与设置。")
            Button({
                if (!busy) scope.launch {
                    operation = "export"
                    status = ""
                    statusArea = "export"
                    try {
                        s.archiveRepository.export(archive)
                        save.launch("旬食备份.ezmenu")
                    } catch (e: Exception) { operation = null; status = e.message ?: "备份失败，请重试" }
                }
            }, enabled = !busy) { Text(if (operation == "export") "正在导出…" else "创建备份") }
            TextButton({
                scope.launch {
                    operation = "clean"
                    statusArea = "export"
                    try { status = "已清理 " + s.archiveRepository.cleanUnusedPhotos() + " 张未使用的照片" }
                    catch (e: Exception) { status = "照片清理失败，请重试" }
                    finally { operation = null }
                }
            }, enabled = !busy) { Text("清理闲置超过七天的未使用照片") }
            if (statusArea == "export" && status.isNotEmpty()) Text(status)
        }}
        item{Paper(Modifier.fillMaxWidth()){
            Text("从备份恢复",style=MaterialTheme.typography.headlineSmall)
            Text("恢复前会检查文件，并保留本机副本。")
            OutlinedButton({ status = ""; operation = "pick"; pick.launch("*/*") }, enabled = !busy) {
                Text(if (operation == "inspect") "正在检查备份…" else "选择备份文件")
            }
            if (s.archiveRepository.hasPreviousBackup) {
                Text("副本包含上次恢复前的食谱、照片、手记、草稿和偏好。下次恢复时会替换；重新导入副本不会继续当时的计时。")
                OutlinedButton({
                    scope.launch {
                        operation = "export"
                        statusArea = "export"
                        try {
                            s.archiveRepository.exportPrevious(archive)
                            save.launch("旬食恢复前副本.ezmenu")
                        } catch (e: Exception) { operation = null; status = e.message ?: "副本导出失败" }
                    }
                }, enabled = !busy) { Text("导出恢复前副本") }
            }
            if (statusArea == "restore" && status.isNotEmpty()) Text(status)
        }}
    }}
    inspection?.let { info ->
        AlertDialog(onDismissRequest = { if (!busy) inspection = null }, title = { Text("恢复这份档案？") },
            text = { Text("${info.recipes} 道食谱、${info.entries} 条手记、${info.photos} 张照片。恢复会替换本机档案，并结束正在进行的烹饪。") },
            confirmButton = { TextButton({
                if (!busy) scope.launch {
                    operation = "restore"
                    try { s.archiveRepository.restore(requireNotNull(importFile)); status = "档案已恢复" }
                    catch (e: Exception) { status = "恢复失败，请检查文件后重试" }
                    finally { operation = null; inspection = null }
                }
            }, enabled = !busy) { Text(if (busy) "正在恢复…" else "确认恢复", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ inspection = null }, enabled = !busy) { Text("取消") } })
    }
}

@Composable fun TrashChapter(onBack: ()->Unit,onOpen: (Long)->Unit) {
    val s = LocalStudio.current
    val scope = rememberCoroutineScope()
    val feedback = LocalStudioFeedback.current
    var removing by rememberSaveable { mutableStateOf<Long?>(null) }
    var busy by remember { mutableStateOf(false) }
    var limit by rememberSaveable { mutableIntStateOf(40) }
    val rows by remember { s.database.browsePages(snapshotFlow { limit }.flowOn(Dispatchers.Main.immediate), scope = 3, mode = "trash") }.collectAsStateWithLifecycle(null)
    fun change(id: Long, permanent: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                if (permanent) s.recipeRepository.delete(id) else s.database.recipeDao().trash(id, null)
                feedback(if (permanent) "已永久删除" else "已恢复")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { feedback("操作失败，请重试") }
            finally { removing = null; busy = false }
        }
    }
    Column {
        StudioTopBar("回收站", onBack)
        LazyColumn(contentPadding = PaddingValues(StudioMargin), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            if (rows == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else if (rows.orEmpty().isEmpty()) item { EmptyChapter("回收站为空") }
            items(rows.orEmpty().take(limit), key = { it.recipe.id }) { row ->
                val recipe = row.recipe
                Paper {
                    Text(recipe.title, style = MaterialTheme.typography.headlineSmall)
                    Row {
                        TextButton({ change(recipe.id, false) }, enabled = !busy) {
                            Text(if (recipe.isDraft) "恢复草稿" else "恢复食谱")
                        }
                        TextButton({ removing = recipe.id }, enabled = !busy) {
                            Text("永久删除", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
            if (rows.orEmpty().size > limit) item { TextButton({ limit += 40 }) { Text("加载更多") } }
        }
    }
    removing?.let { id ->
        AlertDialog(onDismissRequest = { if (!busy) removing = null },
            title = { Text(if (rows.orEmpty().any { it.recipe.id == id && it.recipe.isDraft }) "永久删除草稿？" else "永久删除食谱？") },
            text = { Text("这个操作无法撤销。已经保存的料理手记和当时配方仍会保留。") },
            confirmButton = { TextButton({ change(id, true) }, enabled = !busy) { Text("永久删除") } },
            dismissButton = { TextButton({ removing = null }, enabled = !busy) { Text("取消") } })
    }
}
@Composable fun AboutChapter(onBack: ()->Unit) {
    Column{StudioTopBar("关于旬食",onBack);LazyColumn(contentPadding=PaddingValues(StudioMargin),verticalArrangement=Arrangement.spacedBy(20.dp)){
        item{EditorialHeading("旬食 · EzMenu", subtitle = BuildConfig.VERSION_NAME)}
        item{Paper{Text("关于你的档案",style=MaterialTheme.typography.headlineSmall);Text("食谱、手记和照片保存在应用本地。手动备份会将档案写到你选择的位置。Android 系统备份或换机迁移也可包含数据库、照片和设置，具体取决于设备和系统备份设置。旬食无需账号或联网。系统强制停止应用期间无法提供到时提醒。")}}
        item{Paper{Text("素材与开源组件",style=MaterialTheme.typography.headlineSmall);Text("内置食谱封面为 AI 生成示意图。中文标题字体：Noto Serif SC（SIL OFL）；拉丁字体：Newsreader、Manrope（SIL OFL）；图标：Material Symbols（Apache 2.0）。使用 AndroidX Compose、Room、DataStore 与 Coil。完整来源与许可见随项目提供的说明。")}}
    }}
}

@Composable fun ShareChapter(kind: String,id: Long,servings: Int,sessionId: String?,onBack: ()->Unit) {
    val s=LocalStudio.current;val context=LocalContext.current;val scope=rememberCoroutineScope { kotlinx.coroutines.Dispatchers.Main.immediate }
    var snapshot by remember{mutableStateOf<RecipeSnapshot?>(null)};var log by remember{mutableStateOf<com.ezmenu.app.data.local.entity.CookLogEntity?>(null)}
    var preview by remember { mutableStateOf<File?>(null) }
    var pendingPath by rememberSaveable { mutableStateOf<String?>(null) }
    var action by rememberSaveable { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageAction by remember { mutableStateOf<String?>(null) }
    val busy = progress || action != null
    val exporter=remember{RecipeExport(context)}
    LaunchedEffect(kind, id, servings, sessionId) {
        progress = true
        try {
            snapshot = when {
                kind == "journal" -> {
                    log = s.database.journalDao().entry(id)
                    log?.snapshot?.let(RecipeSnapshot::decode)
                }
                sessionId != null -> s.database.journalDao().session(sessionId)?.snapshot?.let(RecipeSnapshot::decode)
                else -> s.recipeRepository.getForEditing(id)?.let { RecipeSnapshot(it, servings.takeIf { n -> n > 0 } ?: it.recipe.baseServings) }
            }
            snapshot?.let { preview = exporter.image(it, log) } ?: run { message = "没有可导出的完整配方。" }
        } catch (e: Exception) {
            message = "预览生成失败，请返回重试"
        } finally {
            progress = false
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) { action = null; pendingPath = null } else scope.launch {
            try { copyExport(context, File(requireNotNull(pendingPath)), uri); message = "文件已保存" }
            catch (e: Exception) { message = "保存失败，请重试" }
            finally { messageAction = action; action = null; pendingPath = null }
        }
    }
    fun export(label: String, filename: String, generate: suspend () -> File) {
        if (busy) return
        action = label
        message = null
        scope.launch {
            try {
                pendingPath = generate().absolutePath
                save.launch(filename)
            } catch (e: Exception) {
                message = "导出失败，请重试"
                messageAction = label
                action = null
            }
        }
    }
    // A configuration change can interrupt generation before the document picker opens.
    LaunchedEffect(Unit) { if (action != null && pendingPath == null) action = null }
    Column{StudioTopBar("导出与分享",onBack);LazyColumn(Modifier.testTag("share-list"),contentPadding=PaddingValues(StudioMargin),verticalArrangement=Arrangement.spacedBy(18.dp)){
        preview?.let{f->item{AsyncImage(f,"分享卡片预览，"+snapshot?.servings+" 人份",Modifier.fillMaxWidth().aspectRatio(.8f))}}
        if(progress)item{LinearProgressIndicator(Modifier.fillMaxWidth())}
        if(messageAction == null) message?.let{item{Text(it)}}
        item{Button({preview?.let{file->val uri=FileProvider.getUriForFile(context,"com.ezmenu.app.files",file);context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"分享食谱"))}},enabled=preview!=null&&!busy,modifier=Modifier.fillMaxWidth()){Text("分享图片")}}
        listOf("保存卡片图片", "导出完整 PDF", "导出 Markdown 与图片包").forEach { label ->
            item(key = label) { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton({
                    when (label) {
                        "保存卡片图片" -> export(label, "旬食卡片.png") { requireNotNull(preview) }
                        "导出完整 PDF" -> export(label, "旬食食谱.pdf") { exporter.pdf(requireNotNull(snapshot), log) }
                        else -> export(label, "旬食食谱-Markdown.zip") { exporter.markdown(requireNotNull(snapshot), log) }
                    }
                }, enabled = !busy && snapshot != null && (label != "保存卡片图片" || preview != null),
                    modifier = Modifier.fillMaxWidth()) { Text(if (action == label) "正在导出…" else label) }
                if (messageAction == label) message?.let { Text(it) }
            } }
        }
    }}
}


private suspend fun copyExport(context: android.content.Context, file: File, uri: android.net.Uri) =
    withContext(Dispatchers.IO) {
        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { output ->
            file.inputStream().use { input -> input.copyTo(output) }
        }
    }
