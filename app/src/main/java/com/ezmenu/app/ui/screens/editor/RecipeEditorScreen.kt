package com.ezmenu.app.ui.screens.editor

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import com.ezmenu.app.ui.icons.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.ezmenu.app.domain.ServingsRules
import com.ezmenu.app.domain.stepDurationLabel
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ezmenu.app.domain.SavedRecipeResult
import com.ezmenu.app.data.repository.RecipeCategories
import com.ezmenu.app.ui.components.EzPhoto
import com.ezmenu.app.ui.studio.*
import com.ezmenu.app.ui.components.PhotoActions
import com.ezmenu.app.ui.components.rememberPhotoImporter
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

@Composable fun RecipeEditorScreen(
    onBack: ()->Unit,onSaved: (SavedRecipeResult)->Unit,onOpenDrafts: ()->Unit,
    onCategoryChanged: (String, String?) -> Unit,
    modifier: Modifier=Modifier,viewModel: RecipeEditorViewModel=viewModel(factory=RecipeEditorViewModel.Factory),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val feedback=LocalStudioFeedback.current
    val scope = rememberCoroutineScope { kotlinx.coroutines.Dispatchers.Main.immediate }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()
    val importer = rememberPhotoImporter(
        beforeLaunch = viewModel::flushDraft, onError = feedback, onImported = viewModel::applyPickedPhoto,
    )
    var discard by rememberSaveable { mutableStateOf(false) }
    var timerStep by rememberSaveable { mutableStateOf<Long?>(null) }
    var timerText by rememberSaveable { mutableStateOf("") }
    var removeIngredient by rememberSaveable { mutableStateOf<Long?>(null) }
    var removeStep by rememberSaveable { mutableStateOf<Long?>(null) }
    var removeGroup by rememberSaveable { mutableStateOf<Long?>(null) }
    var chooseCategory by rememberSaveable { mutableStateOf(false) }
    val large=LocalDensity.current.fontScale>1.3f
    var leaving by remember { mutableStateOf(false) }
    val enabled = !state.loading && !state.isSaving && state.loadError == null && !importer.busy && !leaving
    fun leave(destination: () -> Unit) {
        if (leaving || importer.busy || state.isSaving) return
        leaving = true
        scope.launch {
            try { if (viewModel.flushDraft()) destination() }
            finally { leaving = false }
        }
    }
    val back: ()->Unit={ leave(onBack) }
    BackHandler(onBack=back)
    LaunchedEffect(state.toast) {
        state.toast?.let {
            feedback(it)
            viewModel.onToastShown()
        }
    }
    val lifecycle=androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state.savedResult){state.savedResult?.let{result ->
        lifecycle.currentStateFlow.first { it.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) { viewModel.onExitHandled();feedback(if(result.isDraft)"草稿已暂存"else"食谱已保存");onSaved(result) }
    }}
    Column(modifier.fillMaxSize().imePadding()){
        StudioTopBar(if (state.isPublished) "修改食谱" else "新建食谱", back, actions = {
            StudioAction(MsGlyph.Cooking, "跳到烹饪步骤", {
                keyboard?.hide()
                focus.clearFocus()
                // The final two rows are the add-step and discard buttons.
                val header = listState.layoutInfo.totalItemsCount - state.steps.size - 3
                scope.launch { listState.animateScrollToItem(header.coerceAtLeast(0)) }
            }, enabled)
            TextButton({ leave(onOpenDrafts) }, enabled = enabled) { Text("草稿箱") }
        })
        if (importer.busy || state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.weight(1f).testTag("editor-list"), state = listState,
            contentPadding = PaddingValues(StudioMargin), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            state.loadError?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
            item(key = "recipe-info") { Paper(Modifier.fillMaxWidth()) {
                val cover = state.coverRef
                if (cover == null) {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = enabled, onClickLabel = "拍摄封面") { importer.capture(null) },
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        EzPhoto(null, null, Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)))
                        Text("食谱封面", style = MaterialTheme.typography.titleMedium)
                    }
                } else {
                    EzPhoto(cover, "食谱封面", Modifier.fillMaxWidth().heightIn(max = 260.dp)
                        .aspectRatio(1.6f).clip(RoundedCornerShape(12.dp)), previewable = true)
                }
                PhotoActions(importer, enabled, "封面", ref = cover, onChange = viewModel::onCoverChange)
                EditorField(state.title, viewModel::onTitleChange, Modifier.fillMaxWidth().testTag("recipe-title"),
                    label = { Text("食谱名称") }, singleLine = true, enabled = enabled)
                EditorField(state.story, viewModel::onStoryChange, Modifier.fillMaxWidth(),
                    label = { Text("简介") }, minLines = 2, enabled = enabled)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .3f))
                if (large) {
                    CategoryField(state.category, Modifier.fillMaxWidth(), enabled) { chooseCategory = true }
                    EditorField(state.tagText, viewModel::onTagsChange, Modifier.fillMaxWidth(), label = { Text("标签") }, enabled = enabled)
                } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CategoryField(state.category, Modifier.weight(1f), enabled) { chooseCategory = true }
                    EditorField(state.tagText, viewModel::onTagsChange, Modifier.weight(1f), label = { Text("标签") }, enabled = enabled)
                }
                val servings: @Composable () -> Unit = {
                    ServingsControl(state.servings, { viewModel.onServingsDelta(it - state.servings) },
                        range = ServingsRules.EDITOR_RANGE, enabled = enabled)
                }
                if (large) {
                    MinutesField(state.cookMinutes, viewModel::onCookMinutesChange, enabled, Modifier.fillMaxWidth())
                    servings()
                } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    MinutesField(state.cookMinutes, viewModel::onCookMinutesChange, enabled, Modifier.weight(1f))
                    servings()
                }
            } }
            item { SectionTitle("食材与用量", action = {
                TextButton(viewModel::onOpenBatchSheet, enabled = enabled) { Text("批量录入") }
            }) }
            state.groups.forEachIndexed{index,group->
                item(key="group"+group.id) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        EditorField(group.name, { viewModel.onGroupName(group.id, it) }, Modifier.weight(1f),
                            label = { Text("食材分组") }, enabled = enabled)
                        if (state.groups.size > 1) StudioAction(MsGlyph.Delete, "删除分组，" + group.name,
                            { removeGroup = group.id }, enabled = enabled)
                    }
                }
                val rows=state.ingredients.filter{it.groupId==group.id||(it.groupId==0L&&index==0)}
                items(rows, key = { "ingredient" + it.uid }) { row ->
                    Paper {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            EditorField(row.name, { value -> viewModel.onIngredientChange(row.uid) { it.copy(name = value) } },
                                Modifier.weight(1f), label = { Text("食材名称") }, enabled = enabled,
                                singleLine = true, isError = row.needsName)
                            StudioAction(MsGlyph.Delete, "删除食材", {
                                if (row.name.isBlank() && !row.needsName) viewModel.onRemoveIngredient(row.uid)
                                else removeIngredient = row.uid
                            }, enabled)
                        }
                        IngredientAmount(row, enabled, { value ->
                            viewModel.onIngredientChange(row.uid) {
                                it.copy(amountText = value, isRawAmount = value.toDoubleOrNull() == null)
                            }
                        }, { value -> viewModel.onIngredientUnitChange(row.uid, value) })
                    }
                }
                item(key = "add" + group.id) {
                    OutlinedButton({ viewModel.onAddIngredientToGroup(group.id) }, enabled = enabled) { Text("＋ 添加食材") }
                }
            }
            item { TextButton({ viewModel.onAddGroup("新的分组") }, enabled = enabled) { Text("＋ 新建食材分组") } }
            item(key = "steps-heading") { SectionTitle("烹饪步骤（选填）") }
            itemsIndexed(state.steps, key = { _, step -> "step" + step.uid }) { index, step ->
                Paper {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("第 ${index + 1} 步", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                        TextButton({
                            timerStep = step.uid
                            timerText = step.timerSeconds?.toString().orEmpty()
                        }, enabled = enabled) {
                            MsIcon(MsGlyph.Timer, size = 18.dp)
                            Spacer(Modifier.width(5.dp))
                            Text(step.timerSeconds?.let(::stepDurationLabel) ?: "添加计时")
                        }
                    }
                    EditorField(step.title, { v -> viewModel.onStepChange(step.uid) { it.copy(title = v) } },
                        Modifier.fillMaxWidth(), label = { Text("步骤标题") }, enabled = enabled)
                    EditorField(step.body, { v -> viewModel.onStepChange(step.uid) { it.copy(body = v) } },
                        Modifier.fillMaxWidth().testTag("step-body"), label = { Text("具体做法") }, minLines = 3, enabled = enabled)
                    EditorField(step.noteText, { v -> viewModel.onStepChange(step.uid) { it.copy(noteText = v) } },
                        Modifier.fillMaxWidth(), label = { Text("步骤备注") }, enabled = enabled)
                    if (step.imageRef != null) EzPhoto(step.imageRef, "步骤配图",
                        Modifier.fillMaxWidth().aspectRatio(1.6f).clip(RoundedCornerShape(12.dp)), previewable = true)
                    PhotoActions(importer, enabled, "第${index + 1}步配图", step.uid, step.imageRef) { ref ->
                        viewModel.onStepChange(step.uid) { it.copy(imageRef = ref) }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .4f))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        StudioAction(MsGlyph.ArrowUpward, "上移", { viewModel.onMoveStep(step.uid, -1) }, enabled && index > 0)
                        StudioAction(MsGlyph.ArrowDownward, "下移", { viewModel.onMoveStep(step.uid, 1) }, enabled && index < state.steps.lastIndex)
                        StudioAction(MsGlyph.ContentCopy, "复制", { viewModel.onCloneStep(step.uid) }, enabled)
                        StudioAction(MsGlyph.Delete, "删除", {
                            if (step == EditableStep(step.uid)) viewModel.onRemoveStep(step.uid)
                            else removeStep = step.uid
                        }, enabled)
                    }
                }
            }
            item(key = "add-step") { OutlinedButton(viewModel::onAddStep, Modifier.fillMaxWidth(), enabled = enabled) { Text("＋ 添加步骤") } }
            item { TextButton({ discard = true }, enabled = enabled) { Text("放弃编辑", color = MaterialTheme.colorScheme.error) } }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal=StudioMargin,vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)){
            if(!state.isPublished)OutlinedButton(viewModel::onSaveDraft,Modifier.weight(1f),enabled=enabled){Text("暂存草稿")}
            Button(viewModel::onPublish,Modifier.weight(1f),enabled=enabled){AnimatedContent(state.isSaving,label="save-state"){saving->Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){if(saving)CircularProgressIndicator(Modifier.size(16.dp),strokeWidth=2.dp,color=MaterialTheme.colorScheme.onPrimary);Text(if(saving)"正在保存…" else if(state.isPublished)"保存修改" else "收录食谱")}}}
        }
    }
    if (removeIngredient != null || removeStep != null) {
        val ingredient = removeIngredient
        val step = removeStep
        fun dismiss() { removeIngredient = null; removeStep = null }
        AlertDialog(onDismissRequest = ::dismiss,
            title = { Text(if (ingredient != null) "删除这项食材？" else "删除这个步骤及配图？") },
            confirmButton = { TextButton({
                ingredient?.let(viewModel::onRemoveIngredient)
                step?.let(viewModel::onRemoveStep)
                dismiss()
            }, enabled = enabled) { Text("删除", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(::dismiss) { Text("取消") } })
    }
    removeGroup?.let { id ->
        val destination = state.groups.firstOrNull { it.id != id }?.name.orEmpty().ifBlank { "首个分组" }
        AlertDialog(onDismissRequest = { removeGroup = null }, title = { Text("删除食材分组？") },
            text = { Text("组内食材将移到「$destination」，用量和单位都会保留。") },
            confirmButton = { TextButton({ viewModel.onRemoveGroup(id); removeGroup = null }) { Text("删除分组") } },
            dismissButton = { TextButton({ removeGroup = null }) { Text("取消") } })
    }
    val categories = LocalStudio.current.recipeCategories
    if (chooseCategory && !state.loading) RecipeCategoryDialog(current = state.category, onManage = { old, replacement ->
        viewModel.manageCategory(categories, old, replacement)
        onCategoryChanged(old, replacement)
    }, onSelect = { name ->
        viewModel.onCategoryChange(name)
        chooseCategory = false
    }, onDismiss = { chooseCategory = false })
    if(discard)AlertDialog(onDismissRequest={discard=false},title={Text("放弃这次编辑？")},text={Text("未保存的编辑草稿将被移除。")},confirmButton={TextButton({
        if (!leaving) { leaving = true; scope.launch {
            try { discard = false; if (viewModel.discardDraft()) onBack() }
            finally { leaving = false }
        } }
    }){Text("放弃编辑")}},dismissButton={TextButton({discard=false}){Text("继续编写")}})
    timerStep?.let { id ->
        val valid = timerText.isBlank() || (timerText.toIntOrNull() ?: 0) in 1..86400
        AlertDialog(onDismissRequest = { timerStep = null }, title = { Text("本步计时") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    EditorField(timerText, { if (it.all(Char::isDigit)) timerText = it },
                        label = { Text("秒数") }, singleLine = true, isError = !valid, keyboardType = KeyboardType.Number)
                    Text("1–86400 秒，留空移除计时", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(60, 180, 300, 600).forEach { seconds ->
                            FilterChip(timerText == seconds.toString(), { timerText = seconds.toString() },
                                label = { Text(stepDurationLabel(seconds)) })
                        }
                    }
                }
            },
            confirmButton = { TextButton({
                viewModel.onSetStepTimer(id, timerText.toIntOrNull())
                timerStep = null
            }, enabled = valid && enabled) { Text("确定") } },
            dismissButton = { TextButton({ timerStep = null }) { Text("取消") } })
    }
    if (state.batchSheetVisible) BatchDialog(state.batchText, viewModel)
}

@Composable
private fun MinutesField(minutes: Int, onChange: (Int) -> Unit, enabled: Boolean, modifier: Modifier) {
    var blank by rememberSaveable { mutableStateOf(false) }
    EditorField(if (blank && minutes == 0) "" else minutes.toString(), { input ->
        if (input.isEmpty() || (input.all(Char::isDigit) && input.toIntOrNull() in 0..1440)) {
            blank = input.isEmpty()
            onChange(input.toIntOrNull() ?: 0)
        }
    }, modifier, label = { Text("耗时（分钟）") }, singleLine = true, enabled = enabled, keyboardType = KeyboardType.Number)
}

@Composable
private fun IngredientAmount(row: EditableIngredient, enabled: Boolean, onAmount: (String) -> Unit, onUnit: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        EditorField(row.amountText, onAmount, Modifier.weight(1f), label = { Text("用量") }, enabled = enabled, singleLine = true)
        EditorField(row.unit, onUnit, Modifier.weight(1f), label = { Text("单位") }, enabled = enabled, singleLine = true)
    }
}

private val previewSaver = listSaver<List<EditableIngredient>, String>(
    save = { rows -> rows.flatMap { listOf(it.name, it.amountText, it.unit, it.isRawAmount.toString()) } },
    restore = { values -> values.chunked(4).mapIndexed { index, fields ->
        EditableIngredient(index.toLong(), fields[0], fields[1], fields[2], fields[3].toBoolean())
    } },
)

@Composable
private fun BatchDialog(text: String, viewModel: RecipeEditorViewModel) {
    var preview by rememberSaveable(stateSaver = previewSaver) { mutableStateOf(emptyList()) }
    fun change(index: Int, update: (EditableIngredient) -> EditableIngredient) {
        preview = preview.toMutableList().apply { set(index, update(get(index))) }
    }
    val parsing = preview.isEmpty()
    fun back() {
        if (parsing) viewModel.onCloseBatchSheet() else preview = emptyList()
    }
    AlertDialog(onDismissRequest = ::back,
        title = { Text(if (parsing) "批量录入" else "确认 ${preview.size} 项食材") },
        text = {
            if (parsing) EditorField(text, viewModel::onBatchTextChange, label = { Text("每行一种，如鸡蛋 2个") }, minLines = 5)
            else LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                itemsIndexed(preview) { index, row ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        EditorField(row.name, { v -> change(index) { it.copy(name = v) } },
                            Modifier.fillMaxWidth(), label = { Text("食材") }, singleLine = true, isError = row.name.isBlank())
                        IngredientAmount(row, true, { v ->
                            change(index) { it.copy(amountText = v, isRawAmount = v.toDoubleOrNull() == null) }
                        }, { v -> change(index) { it.copy(unit = v) } })
                    }
                }
            }
        },
        confirmButton = { TextButton({
            if (parsing) preview = text.lines().map(String::trim).filter(String::isNotBlank)
                .mapIndexed { i, line -> RecipeEditorViewModel.parseIngredientLine(line, i.toLong()) }
            else viewModel.onApplyParsed(preview)
        }, enabled = text.isNotBlank() && preview.none { it.name.isBlank() }) {
            Text(if (parsing) "预览解析" else "确认录入")
        } },
        dismissButton = { TextButton(::back) { Text(if (parsing) "取消" else "修改原文") } })
}

@Composable
private fun CategoryField(category: String, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    val label = category.takeIf { RecipeCategories.isCategoryName(it) } ?: RecipeCategories.UNCATEGORIZED_LABEL
    Surface(onClick, modifier.testTag("recipe-category"), enabled = enabled, shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("分类", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(label, style = MaterialTheme.typography.bodyMedium)
            }
            MsIcon(MsGlyph.ChevronRight, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun EditorField(
    value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier,
    label: @Composable () -> Unit, minLines: Int = 1, singleLine: Boolean = false, enabled: Boolean = true,
    isError: Boolean = false, keyboardType: KeyboardType = KeyboardType.Text,
) {
    TextField(value,onValueChange,modifier,label=label,isError=isError,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),minLines=minLines,singleLine=singleLine,enabled=enabled,shape=RoundedCornerShape(10.dp),textStyle=MaterialTheme.typography.bodyMedium,
        colors=TextFieldDefaults.colors(focusedContainerColor=MaterialTheme.colorScheme.surfaceContainerLow,unfocusedContainerColor=MaterialTheme.colorScheme.surfaceContainerLow,
            disabledContainerColor=MaterialTheme.colorScheme.surfaceContainerLow,focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent,disabledIndicatorColor=Color.Transparent))
}
