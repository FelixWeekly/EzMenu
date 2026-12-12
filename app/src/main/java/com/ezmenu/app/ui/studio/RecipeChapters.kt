package com.ezmenu.app.ui.studio

import android.Manifest
import android.content.Intent
import androidx.core.net.toUri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import com.ezmenu.app.ui.icons.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ezmenu.app.data.local.entity.CookingSession
import com.ezmenu.app.data.repository.*
import com.ezmenu.app.domain.*
import com.ezmenu.app.domain.model.RecipeSnapshot
import com.ezmenu.app.ui.components.EzPhoto
import androidx.compose.ui.res.painterResource
import com.ezmenu.app.R
import com.ezmenu.app.data.repository.RecipeCategories
import com.ezmenu.app.util.CookingAlarms
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

@Composable fun SnapshotContent(snapshot: RecipeSnapshot) {
    val repo=LocalStudio.current.recipeRepository
    val detail=remember(snapshot){repo.detailFromGraph(snapshot.graph,snapshot.servings)}
    Column(verticalArrangement=Arrangement.spacedBy(16.dp)) {
        Paper(Modifier.fillMaxWidth()){
            detail.groups.forEach{g->
                Text(g.name,style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
                g.items.forEach{i->Row(Modifier.fillMaxWidth().padding(vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(14.dp)){
                    Text(i.name,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium);Text(i.amountLabel,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }}
            }
        }
        detail.steps.forEachIndexed{index,step->Paper(Modifier.fillMaxWidth()){
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Text((index+1).toString().padStart(2,'0'),style=MaterialTheme.typography.headlineMedium,color=MaterialTheme.colorScheme.primary)
                Text(step.title,style=MaterialTheme.typography.titleMedium)
            }
            if (step.body.isNotBlank()) Text(step.body,style=MaterialTheme.typography.bodyMedium)
            if(step.imageRef!=null)EzPhoto(step.imageRef,step.title,Modifier.fillMaxWidth().aspectRatio(1.6f).clip(RoundedCornerShape(12.dp)),previewable=true)
            step.noteText?.takeIf{it.isNotBlank()}?.let{Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
            step.timerSeconds?.let{Text("计时 · "+stepDurationLabel(it),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.primary)}
        }}
    }
}

@Composable fun RecipeChapter(id: Long,onBack: ()->Unit,onEdit: (Long?)->Unit,onCook: (Long,Int)->Unit,onEntry: (Long)->Unit,onShare: (Long,Int,String?)->Unit, onOpenCopy: (Long)->Unit) {
    val wide=LocalWindowInfo.current.containerSize.width / LocalDensity.current.density >= 840f
    val s=LocalStudio.current;val scope=rememberCoroutineScope { kotlinx.coroutines.Dispatchers.Main.immediate }
    val graph by remember(id) { s.database.recipeDao().observeById(id).map { Result.success(it) } }.collectAsStateWithLifecycle(null)
    var n by rememberSaveable(id){mutableIntStateOf(0)};var checked by rememberSaveable(id){mutableStateOf(listOf<Long>())}
    var message by remember{mutableStateOf<String?>(null)};var deleting by remember{mutableStateOf(false)}
    LaunchedEffect(id){if(n==0)n=s.settingsRepository.defaultServings.first()}
    val g = graph?.getOrNull()
    if (g == null) {
        Column {
            StudioTopBar("食谱详情",onBack)
            if (graph == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else Box(Modifier.padding(StudioMargin)) { EmptyChapter("这道食谱已不存在", action = "返回列表", onAction = onBack) }
        }
        return
    }
    val r=g.recipe;val built=r.origin=="BUILTIN"
    val personalCopy by remember(r.sourceKey, built) {
        if (built) s.database.recipeDao().publishedCopy("copy:" + r.sourceKey) else kotlinx.coroutines.flow.flowOf(null)
    }.collectAsStateWithLifecycle(null)
    val historyId = personalCopy ?: id
    val latest by remember(historyId) { s.journalRepository.latest(historyId) }.collectAsStateWithLifecycle(null)
    val current by remember { s.cookingSessions.active() }.collectAsStateWithLifecycle(null)
    val currentSnapshot = remember(current?.snapshot) { current?.let { RecipeSnapshot.decode(it.snapshot) } }
    val sameRecipe = current?.recipeId == id || (built && currentSnapshot?.graph?.recipe?.sourceKey == "copy:" + r.sourceKey)
    val resumed = current.takeIf { sameRecipe }
    val displayed = if (sameRecipe) currentSnapshot?.graph ?: g else g
    val servings = resumed?.servings ?: n.coerceAtLeast(1)
    val detail = remember(displayed, servings) { s.recipeRepository.detailFromGraph(displayed, servings) }
    val copyHasSteps by remember(personalCopy) {
        personalCopy?.let { copyId -> s.database.recipeDao().observeById(copyId).map { it?.steps?.isNotEmpty() == true } }
            ?: kotlinx.coroutines.flow.flowOf(false)
    }.collectAsStateWithLifecycle(false)
    val canStart = if (resumed != null || personalCopy == null) detail.steps.isNotEmpty() else copyHasSteps
    val prepared = remember(resumed?.checkedJson, checked) { resumed?.preparedIds() ?: checked.toSet() }
    var conflict by remember { mutableStateOf<CookingSession?>(null) }
    var opening by remember { mutableStateOf(false) }
    val feedback = LocalStudioFeedback.current
    var writing by remember { mutableStateOf(false) }
    fun updateRecipe(action: suspend () -> Unit) {
        if (writing) return
        writing = true
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { feedback("食谱操作失败，请重试") }
            finally { writing = false; deleting = false }
        }
    }
    fun editPersonal() = updateRecipe { onEdit(s.database.recipeDao().collectBuiltin(id)) }
    fun cooking(step: Int = 0, timer: Boolean = false) {
        if (opening) return
        opening = true
        scope.launch {
            try {
                val session = s.cookingSessions.start(id, servings, step, checked.toSet(), timer)
                onCook(session.recipeId, session.servings)
            } catch (e: ExistingCookingSession) {
                conflict = e.session
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "暂时无法开始"
            } finally {
                opening = false
            }
        }
    }
    val intro: @Composable ()->Unit = {
        Column(Modifier.padding(horizontal=StudioMargin,vertical=20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
            EditorialHeading(r.title,subtitle=r.story.ifBlank{r.subtitle})
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.35f))
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)){Text("耗时",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant);Text(r.cookTimeMinutes.toString()+" 分钟",style=MaterialTheme.typography.titleMedium)}
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)){Text("难度",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant);Text(r.difficulty.ifBlank{"—"},style=MaterialTheme.typography.titleMedium)}
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(5.dp)){Text("分类",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant);Text(r.category.takeIf{RecipeCategories.isCategoryName(it)}?:RecipeCategories.UNCATEGORIZED_LABEL,style=MaterialTheme.typography.titleMedium)}
            }
            Button({cooking()},Modifier.fillMaxWidth().heightIn(min=52.dp),shape=RoundedCornerShape(14.dp),enabled=!opening && n > 0 && canStart){
                MsIcon(MsGlyph.PlayCircle);Spacer(Modifier.width(8.dp));Text(if(!canStart)"暂无烹饪步骤" else if (sameRecipe) "继续烹饪" else "开始烹饪")
            }
            if (personalCopy != null) OutlinedButton({ personalCopy?.let(onOpenCopy) }, Modifier.fillMaxWidth()) { Text("查看我的版本") }
            else if(built)OutlinedButton({editPersonal()},Modifier.fillMaxWidth().heightIn(min=48.dp),shape=RoundedCornerShape(14.dp)){MsIcon(MsGlyph.Add);Spacer(Modifier.width(8.dp));Text("收录食谱")}
            latest?.let{log->Surface(shape=RoundedCornerShape(14.dp),color=MaterialTheme.colorScheme.surfaceContainerLow){
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text("上次下厨",Modifier.weight(1f),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary);Text(dateLabel(log.cookedAt),style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                    if(log.note.isNotBlank())Text(log.note,style=MaterialTheme.typography.bodyMedium)
                    if(log.nextTime.isNotBlank())Text("下次调整 · "+log.nextTime,style=MaterialTheme.typography.bodyMedium)
                    TextButton({onEntry(log.id)},contentPadding=PaddingValues(0.dp)){Text("查看手记");Spacer(Modifier.width(6.dp));MsIcon(MsGlyph.ArrowForward,size=16.dp)}
                }
            }}
            message?.let{Text(it,color=MaterialTheme.colorScheme.error)}
        }
    }
    Column {
        StudioTopBar(if(built)"内置食谱" else "食谱详情",onBack,actions={
            if(!built)FavoriteAction(r.isFavorite){updateRecipe { s.recipeRepository.setFavorite(id, !r.isFavorite) }}
            IconButton(::editPersonal, enabled = !writing) {
                // Align the vector's visible center with the Material Symbols beside it.
                Icon(painterResource(R.drawable.ic_edit_outline), "编辑", Modifier.size(20.dp).offset(y = 2.dp),
                    tint = MaterialTheme.colorScheme.onSurface)
            }
            StudioAction(MsGlyph.Share,"分享",{onShare(id, servings, resumed?.id)}, enabled = resumed != null || n > 0)
        })
        LazyColumn(Modifier.testTag("recipe-content"),contentPadding=PaddingValues(bottom=24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
            item { if(wide) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                Box(Modifier.weight(1f).padding(start=StudioMargin,top=20.dp)){EzPhoto(r.coverImageRef,r.title,Modifier.fillMaxWidth().aspectRatio(1.05f).coverTransition(id).clip(RoundedCornerShape(18.dp)),placeholderLabel=r.title,previewable=true)}
                Box(Modifier.weight(1f)){intro()}
            } else Column { EzPhoto(r.coverImageRef,r.title,Modifier.fillMaxWidth().aspectRatio(1.6f).coverTransition(id),placeholderLabel=r.title,previewable=true);intro() } }
            item{Column(Modifier.padding(horizontal=StudioMargin),verticalArrangement=Arrangement.spacedBy(12.dp)){
                val portions: @Composable () -> Unit = {
                    if (resumed == null) ServingsControl(servings, { n = it })
                    else Text("$servings 人份", style = MaterialTheme.typography.labelLarge)
                }
                if (LocalDensity.current.fontScale > 1.3f) {
                    SectionTitle("食材准备")
                    portions()
                } else SectionTitle("食材准备", action = portions)
                PreparationChecklist(detail.groups, prepared, resumed == null || resumed.status == "ACTIVE") { ingredient ->
                    if (resumed == null) checked = if (ingredient in checked) checked - ingredient else checked + ingredient
                    else scope.launch { s.cookingSessions.toggleIngredient(resumed.id, ingredient) }
                }
                if (detail.steps.isNotEmpty()) SectionTitle("烹饪步骤")
                detail.steps.forEachIndexed{index,step->Paper(Modifier.fillMaxWidth()){
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        Text((index+1).toString().padStart(2,'0'),style=MaterialTheme.typography.headlineMedium,color=MaterialTheme.colorScheme.primary)
                        Text(step.title,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                    }
                    if (step.body.isNotBlank()) Text(step.body,style=MaterialTheme.typography.bodyMedium)
                    if(step.imageRef!=null)EzPhoto(step.imageRef,step.title,Modifier.fillMaxWidth().aspectRatio(1.6f).clip(RoundedCornerShape(12.dp)),previewable=true)
                    step.noteText?.takeIf{it.isNotBlank()}?.let{Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                    if (step.timerSeconds != null && sameRecipe) Text("计时 · " + stepDurationLabel(step.timerSeconds), style = MaterialTheme.typography.labelMedium)
                    if(step.timerSeconds!=null && !sameRecipe)FilledTonalButton({cooking(index,true)},enabled=!opening && n > 0 && canStart,shape=RoundedCornerShape(10.dp)){MsIcon(MsGlyph.Timer,size=18.dp);Spacer(Modifier.width(6.dp));Text("计时 · "+stepDurationLabel(step.timerSeconds))}
                }}
                if(!built)TextButton({deleting=true}){Text("移入回收站",color=MaterialTheme.colorScheme.error)}
            }}
        }
    }
    conflict?.let { existing ->
        val name = remember(existing.snapshot) { RecipeSnapshot.decode(existing.snapshot).graph.recipe.title }
        AlertDialog(onDismissRequest = { conflict = null }, title = { Text("已有正在做的菜") },
            text = { Text("《$name》还在烹饪中。") },
            confirmButton = { TextButton({ conflict = null; onCook(existing.recipeId, existing.servings) }) { Text("继续那道菜") } },
            dismissButton = { TextButton({ conflict = null }) { Text("留在当前食谱") } })
    }
    if(deleting)AlertDialog(onDismissRequest={deleting=false},title={Text("移入回收站？")},text={Text("食谱可以恢复，已有料理手记会保留。")},confirmButton={TextButton({updateRecipe { s.database.recipeDao().trash(id, System.currentTimeMillis()); onBack() }}){Text("移入回收站")}},dismissButton={TextButton({deleting=false}){Text("取消")}})
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun CookingChapter(recipeId: Long,servings: Int,onBack: ()->Unit,onComplete: (Long)->Unit, existingSessionId: String? = null) {
    val s=LocalStudio.current;val scope=rememberCoroutineScope { kotlinx.coroutines.Dispatchers.Main.immediate };val context=LocalContext.current;val view=LocalView.current
    var session by remember{mutableStateOf<CookingSession?>(null)};var error by remember{mutableStateOf<String?>(null)}
    var completing by remember{mutableStateOf(false)};var abandoning by rememberSaveable { mutableStateOf(false) }
    val keep by s.settingsRepository.keepScreenOn.collectAsStateWithLifecycle(true)
    DisposableEffect(keep){val old=view.keepScreenOn;view.keepScreenOn=keep;onDispose{view.keepScreenOn=old}}
    LaunchedEffect(recipeId, existingSessionId){try{session=if (existingSessionId == null) s.cookingSessions.start(recipeId,servings) else requireNotNull(s.cookingSessions.dao.active()?.takeIf { it.id == existingSessionId }) { "这次烹饪已经结束" }}catch(e:ExistingCookingSession){session=e.session;error="已恢复之前正在做的菜"}catch(e:Exception){error=e.message}}
    val a=session
    val observed by remember(a?.id){a?.let{s.cookingSessions.observe(it.id)}?:kotlinx.coroutines.flow.flowOf(null)}.collectAsStateWithLifecycle(null)
    val active=observed?:a
    val timerRows = key(a?.id) { a?.let { remember { s.cookingSessions.timers(it.id) }.collectAsStateWithLifecycle(null).value } }
    val timers = timerRows.orEmpty()
    LaunchedEffect(timers) {
        val running = timers.filter { it.state == "RUNNING" }
        if (running.isNotEmpty()) {
            delay(running.minOf { s.cookingSessions.remaining(it) })
            s.cookingSessions.finishDueTimers()
        }
    }
    val alarms = remember(context) { CookingAlarms(context) }
    var remindersEnabled by remember { mutableStateOf(alarms.enabled()) }
    var requestedNotifications by rememberSaveable { mutableStateOf(false) }
    fun refreshReminders() {
        val allowed = alarms.enabled()
        if (allowed && !remindersEnabled) scope.launch {
            s.cookingSessions.dao.runningTimers().forEach(alarms::schedule)
        }
        remindersEnabled = allowed
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { refreshReminders() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refreshReminders() }
    Column {
        StudioTopBar("烹饪",onBack)
        if (active == null) {
            if (error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else Box(Modifier.padding(StudioMargin)) { EmptyChapter(error!!, action = "返回食谱", onAction = onBack) }
            return@Column
        }
        val snapshot=remember(active.snapshot){RecipeSnapshot.decode(active.snapshot)}
        val steps = snapshot.graph.orderedSteps
        val index = active.stepIndex.coerceIn(0, steps.lastIndex)
        val timer = timers.firstOrNull { it.stepIndex == index }
        val enabled = active.status == "ACTIVE" && !completing
        var confirmFinish by rememberSaveable(active.id) { mutableStateOf(false) }
        fun finish() {
            if (completing) return
            confirmFinish = false
            completing = true
            scope.launch {
                try { onComplete(s.cookingSessions.complete(active.id)) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = "记录保存失败，请重试"; completing = false }
            }
        }
        val listState = rememberLazyListState()
        var previousStep by rememberSaveable(active.id) { mutableIntStateOf(index) }
        LaunchedEffect(index) {
            if (previousStep != index) listState.scrollToItem(0)
            previousStep = index
        }
        var showPreparation by rememberSaveable(active.id) { mutableStateOf(false) }
        val detail = remember(snapshot) { s.recipeRepository.detailFromGraph(snapshot.graph, snapshot.servings) }
        val prepared = remember(active.checkedJson) { active.preparedIds() }
        LazyColumn(Modifier.weight(1f).testTag("cooking-content"),state=listState,contentPadding=PaddingValues(StudioMargin),verticalArrangement=Arrangement.spacedBy(16.dp)){
            item{Text(snapshot.graph.recipe.title,style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)}
            item{LinearProgressIndicator(progress={(index+1).toFloat()/steps.size},modifier=Modifier.fillMaxWidth())}
            item{AnimatedContent(index,transitionSpec={
                val direction=if(targetState>initialState)1 else -1
                (fadeIn(tween(220))+slideInHorizontally(tween(260,easing=EditorialEasing)){it/12*direction}) togetherWith (fadeOut(tween(100))+slideOutHorizontally(tween(180)){ -it/16*direction })
            },label="cooking-step"){visibleIndex->
                val visibleStep=steps[visibleIndex]
                Column(verticalArrangement=Arrangement.spacedBy(18.dp)){
                    val stepTitle = visibleStep.title.ifBlank { "第 ${visibleIndex + 1} 步" }
                    EditorialHeading(stepTitle,subtitle="第 "+(visibleIndex+1)+" / "+steps.size+" 步")
                    if (visibleStep.body.isNotBlank() || !visibleStep.noteText.isNullOrBlank() || visibleStep.imageRef != null) {
                        Paper(Modifier.fillMaxWidth()) {
                            if (visibleStep.body.isNotBlank()) Text(visibleStep.body, style = MaterialTheme.typography.bodyLarge)
                            visibleStep.noteText?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            if (visibleStep.imageRef != null) EzPhoto(visibleStep.imageRef, stepTitle,
                                Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(12.dp)), previewable = true)
                        }
                    }
                }
            }}
            if(active.status=="INTERRUPTED")item{EmptyChapter("上次烹饪被设备重启中断","计时已暂停。确认食物状态后，再恢复计时。","恢复烹饪",{scope.launch{s.cookingSessions.confirmResume(active.id)}})}
            if(timer!=null)item{Paper(Modifier.fillMaxWidth()){
                val seconds = remainingSeconds(timer, s.cookingSessions)
                if (timer.state == "DONE") Text("计时已到", style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.align(Alignment.CenterHorizontally))
                Text((seconds/60).toString().padStart(2,'0')+":"+(seconds%60).toString().padStart(2,'0'),modifier=Modifier.align(Alignment.CenterHorizontally),style=com.ezmenu.app.ui.theme.EzText.timerDisplay,color=MaterialTheme.colorScheme.primary)
                FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Button({scope.launch{s.cookingSessions.changeTimer(active.id,index,"toggle")}},enabled=enabled){Text(when {
                        timer.state == "RUNNING" -> "暂停"
                        timer.state == "DONE" -> "重新计时"
                        timer.remainingMillis < timer.durationSeconds * 1000L -> "继续"
                        else -> "开始"
                    })}
                    OutlinedButton({scope.launch{s.cookingSessions.changeTimer(active.id,index,"add")}},enabled=enabled){Text("＋30秒")}
                    TextButton({scope.launch{s.cookingSessions.changeTimer(active.id,index,"reset")}},enabled=enabled){Text("重置")}
                }
            }}
            items(timers.filter { it.stepIndex in steps.indices && it.stepIndex != index && (it.state == "RUNNING" || it.state == "DONE") },
                key = { "other-timer-${it.stepIndex}" }) { other ->
                Surface({ scope.launch { s.cookingSessions.step(active.id, other.stepIndex) } }, enabled = enabled,
                    shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MsIcon(MsGlyph.Schedule, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f)) {
                            val title = steps[other.stepIndex].title.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                            Text("第 ${other.stepIndex + 1} 步$title", style = MaterialTheme.typography.titleSmall)
                            val remaining = remainingSeconds(other, s.cookingSessions)
                            Text(if (other.state == "DONE") "计时已到" else "剩余 " + stepDurationLabel(remaining.toInt()),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                        }
                        MsIcon(MsGlyph.ArrowForward, contentDescription = "查看第 ${other.stepIndex + 1} 步")
                    }
                }
            }
            if (detail.groups.any { it.items.isNotEmpty() }) item {
                OutlinedButton({ showPreparation = !showPreparation }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(if (showPreparation) "收起备料清单" else "查看备料清单")
                }
                AnimatedVisibility(showPreparation) {
                    Box(Modifier.padding(top = 8.dp)) {
                        PreparationChecklist(detail.groups, prepared, enabled) { scope.launch { s.cookingSessions.toggleIngredient(active.id, it) } }
                    }
                }
            }
            if(!remindersEnabled)item{Paper{
                Text("后台提醒未开启",style=MaterialTheme.typography.titleMedium)
                Text("仅在应用内提示计时结束。",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton({
                    val needsNotifications = Build.VERSION.SDK_INT >= 33 &&
                        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                    when {
                        needsNotifications && !requestedNotifications -> {
                            requestedNotifications = true
                            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        !context.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled() ->
                            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                        Build.VERSION.SDK_INT >= 31 -> context.startActivity(Intent(
                            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, ("package:" + context.packageName).toUri()))
                    }
                }) { Text("开启后台提醒") }
            }}
            error?.let{item{Text(it,color=MaterialTheme.colorScheme.error)}}
            item { TextButton({ abandoning = true }, enabled = !completing) {
                Text("放弃本次烹饪", color = MaterialTheme.colorScheme.error)
            } }
        }
        if (abandoning) AlertDialog(
            onDismissRequest = { abandoning = false }, title = { Text("放弃本次烹饪？") },
            text = { Text("本次进度会结束，所有步骤计时将停止。暂时离开可直接返回。") },
            confirmButton = { TextButton({
                abandoning = false
                completing = true
                scope.launch {
                    try { s.cookingSessions.abandon(active.id); onBack() }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { completing = false; error = "操作失败，请重试" }
                }
            }) { Text("确认放弃", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ abandoning = false }) { Text("继续烹饪") } },
        )
        Row(Modifier.fillMaxWidth().padding(StudioMargin),horizontalArrangement=Arrangement.spacedBy(12.dp)){
            OutlinedButton({scope.launch{s.cookingSessions.step(active.id,index-1)}},Modifier.weight(1f),enabled=index>0&&enabled){Text("上一步")}
            Button({
                if (index != steps.lastIndex) scope.launch { s.cookingSessions.step(active.id, index + 1) }
                else scope.launch {
                    try {
                        val running = s.cookingSessions.dao.timers(active.id).any { it.state == "RUNNING" && s.cookingSessions.remaining(it) > 0 }
                        if (running) confirmFinish = true else finish()
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = "暂时无法读取计时，请重试" }
                }
            }, Modifier.weight(1f), enabled = enabled) { Text(if (index == steps.lastIndex) "完成烹饪" else "下一步") }
        }
        if (confirmFinish) AlertDialog(onDismissRequest = { confirmFinish = false },
            title = { Text("现在完成烹饪？") },
            text = {
                val running = timers.count { it.state == "RUNNING" }
                Text(if (running > 0) "还有 ${running} 个计时在运行。完成后将停止计时并生成手记。" else "计时已结束，可以生成本次手记。")
            },
            confirmButton = { TextButton(::finish) { Text("完成并记手记") } },
            dismissButton = { TextButton({ confirmFinish = false }) { Text("留在烹饪") } })
    }
}

@Composable
private fun remainingSeconds(timer: com.ezmenu.app.data.local.entity.CookingTimer, sessions: CookingSessionRepository): Long {
    val seconds by produceState((sessions.remaining(timer) + 999) / 1000, timer) {
        while (true) {
            val millis = sessions.remaining(timer)
            value = (millis + 999) / 1000
            if (timer.state != "RUNNING" || millis == 0L) break
            delay((millis - 1) % 1000 + 1)
        }
    }
    return seconds
}
