package com.ezmenu.app.ui.screens.editor

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ezmenu.app.EzMenuApplication
import com.ezmenu.app.data.local.dao.TagTriple
import com.ezmenu.app.data.local.entity.IngredientEntity
import com.ezmenu.app.data.local.entity.IngredientGroupEntity
import com.ezmenu.app.data.local.entity.RecipeEntity
import com.ezmenu.app.data.local.entity.StepEntity
import com.ezmenu.app.data.local.entity.TagKind
import com.ezmenu.app.data.repository.RecipeRepository
import com.ezmenu.app.data.repository.SettingsRepository
import com.ezmenu.app.data.local.relation.RecipeWithDetails
import com.ezmenu.app.domain.SavedRecipeResult
import com.ezmenu.app.domain.ServingsRules
import com.ezmenu.app.navigation.Routes
import com.ezmenu.app.data.repository.RecipeCategories
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.ezmenu.app.data.local.entity.EditorDraftEntity
import java.text.Normalizer

/**
 * 编辑器里的食材行。
 *
 * [uid] 是**稳定标识**，不是列表下标 —— 增删行时若用下标做 key，
 * Compose 会复用错误的输入框状态，出现「删了第三行结果第二行的文字变了」这类问题。
 */
data class EditableIngredient(
    val uid: Long,
    val name: String = "",
    val amountText: String = "",
    val unit: String = "克",
    val isRawAmount: Boolean = false,
    val groupId: Long = 0,
    val original: IngredientEntity? = null,
) {
    // A partially filled row is still the user's work, even before it has a name.
    val needsName: Boolean
        get() = name.isBlank() && (amountText.isNotBlank() || (unit.isNotBlank() && unit != "克"))
}

data class EditableStep(
    val uid: Long,
    val title: String = "",
    val body: String = "",
    val timerSeconds: Int? = null,
    val noteText: String = "",
    val imageRef: String? = null,
    val original: StepEntity? = null,
)

data class EditorUiState(
    val recipeId: Long? = null,
    val title: String = "",
    val story: String = "",
    val coverRef: String? = null,
    val cookMinutes: Int = 30,
    val servings: Int = 2,
    val ingredients: List<EditableIngredient> = emptyList(),
    val steps: List<EditableStep> = emptyList(),
    val batchSheetVisible: Boolean = false,
    val batchText: String = "",
    val toast: String? = null,
    val savedAndExit: Boolean = false,
    val savedResult: SavedRecipeResult? = null,
    val isSaving: Boolean = false,
    val loadError: String? = null,
    val isPublished: Boolean = false,
    val loading: Boolean = true,
    val groups: List<IngredientGroupEntity> = listOf(IngredientGroupEntity(id=-1,recipeId=0,name="备料清单")),
    val category: String = RecipeCategories.UNCATEGORIZED,
    val tagText: String = "",
    val autosavedAt: Long = 0,
) {
    val tags: List<String> get() = tagText.split('，', ',', '、').map(String::trim).filter(String::isNotEmpty).distinct()
    val canDecrementServings: Boolean
        get() = ServingsRules.canDecrement(servings, ServingsRules.EDITOR_RANGE)
    val canIncrementServings: Boolean
        get() = ServingsRules.canIncrement(servings, ServingsRules.EDITOR_RANGE)

    /**
     * 计数文案统一成「N 味食材」「N 个步骤」。
     *
     * 设计稿这里有两套格式互相打架：静态 DOM 写的是「5 味食材」，而增删一行后
     * JS 会把它改成「(共 N 味)」。同一处文案两种写法，取前者。
     */
    val ingredientCountLabel: String get() = "${ingredients.size} 味食材"
    val stepCountLabel: String get() = "${steps.size} 个步骤"
}

/**
 * 编辑 / 新建菜谱。
 *
 * 设计稿这一屏的断链最多，实现时逐条补全：
 *   1. 「智能导入」是**空实现** —— 只弹个 toast，既不解析也不加行。这里真的解析。
 *   2. 静态行**没有**单位切换与复制按钮，而 JS 新建出来的行有 —— 两套模板不一致。
 *      这里统一成一套行组件。
 *   3. 计数器文案两套格式（见 [EditorUiState.ingredientCountLabel]）。
 *   4. 时间 pill 点击后形状会变（类名里写的是 `rounded` 而不是 `rounded-full`）—— 这里不会。
 *   5. 份量上下限、标题校验等按设计稿的语义补齐。
 */
class RecipeEditorViewModel(
    private val repository: RecipeRepository,
    private val savedStateHandle: SavedStateHandle,
    private val settings: SettingsRepository,
) : ViewModel() {

    private val editingId: Long? = savedStateHandle.get<Long>(Routes.ARG_RECIPE_ID)
    private val initialCategory = savedStateHandle.get<String>(Routes.ARG_CATEGORY)

    private val _uiState = MutableStateFlow(EditorUiState())
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    // New screens receive distinct keys. Keep "new" for pre-existing drafts and saved navigation state.
    private val draftKey = editingId?.let { "recipe:$it" }
        ?: savedStateHandle.get<String>(Routes.ARG_DRAFT_KEY) ?: "new"
    private val draftLock = Mutex()
    private var originalPayload = ""
    private var savedPayload: String? = null
    private var suppressAutosave = false
    private var saveCompleted = false
    private var uidCounter = 0L
    private var original: RecipeWithDetails? = null
    private fun nextUid(): Long = ++uidCounter

    init {
        viewModelScope.launch {
            try {
                if (editingId == null) {
                    val preferred = settings.defaultServings.first()
                    // 新建时提供食材空行，烹饪步骤按需添加。
                    _uiState.update {
                        it.copy(
                            ingredients = List(3) { EditableIngredient(uid = nextUid()) },
                            category = initialCategory ?: it.category,
                            servings = ServingsRules.clampEditor(preferred),
                        )
                    }
                } else {
                    loadExisting(editingId)
                }
                if (_uiState.value.loadError != null) return@launch
                originalPayload = EditorDraftCodec.encode(_uiState.value)
                repository.journalDao?.draft(draftKey)?.let { draft ->
                    require(draft.recipeId == editingId)
                    val restored = EditorDraftCodec.decode(draft.payload, _uiState.value)
                    uidCounter = maxOf(
                        uidCounter,
                        restored.ingredients.maxOfOrNull { it.uid } ?: 0L,
                        restored.steps.maxOfOrNull { it.uid } ?: 0L,
                        restored.groups.maxOfOrNull { kotlin.math.abs(it.id) } ?: 0L,
                    )
                    savedPayload = EditorDraftCodec.encode(restored)
                    _uiState.value = restored.copy(autosavedAt = draft.updatedAt)
                }
                val batch = savedStateHandle.get<String>(ACTIVE_BATCH)
                _uiState.update {
                    it.copy(loading = false, batchSheetVisible = batch != null, batchText = batch.orEmpty())
                }
                uiState.map { it.copy(toast = null, autosavedAt = 0, batchSheetVisible = false, batchText = "") }
                    .distinctUntilChanged()
                    .collect { flushDraft() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(loading = false, loadError = "菜谱加载失败", toast = "菜谱加载失败，请返回后重试") }
            }
        }
    }

    private suspend fun loadExisting(id: Long) {
        val graph = repository.getForEditing(id)
        if (graph == null) {
            _uiState.update { it.copy(loading = false, loadError = "菜谱不存在", toast = "菜谱不存在") }
            return
        }
        original = graph
        val recipe = graph.recipe
        _uiState.update {
            it.copy(
                recipeId = id,
                groups = graph.orderedGroups.map { it.first }.ifEmpty { listOf(IngredientGroupEntity(id=-1,recipeId=0,name="备料清单")) },
                category = recipe.category,
                tagText = graph.orderedTags.joinToString("，") { it.name },
                title = recipe.title,
                story = recipe.story.ifBlank { recipe.subtitle },
                coverRef = recipe.coverImageRef,
                cookMinutes = recipe.cookTimeMinutes,
                servings = recipe.baseServings,
                isPublished = !recipe.isDraft,
                ingredients = graph.orderedGroups
                    .flatMap { (_, items) -> items }
                    .map { item ->
                        EditableIngredient(
                            uid = nextUid(),
                            name = item.name,
                            amountText = item.baseAmount?.let { java.math.BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() }
                                ?: item.rawDisplay.orEmpty(),
                            unit = item.unitLabel,
                            isRawAmount = item.baseAmount == null,
                            groupId = item.groupId,
                            original = item,
                        )
                    },
                steps = graph.orderedSteps.map { step ->
                    EditableStep(
                        uid = nextUid(),
                        title = step.title,
                        body = step.body,
                        timerSeconds = step.timerSeconds,
                        noteText = step.noteText.orEmpty(),
                        imageRef = step.imageRef,
                        original = step,
                    )
                },
            )
        }
    }

    suspend fun flushDraft(): Boolean = draftLock.withLock {
        val dao = repository.journalDao ?: return@withLock true
        val state = _uiState.value
        if (suppressAutosave || saveCompleted || state.loading || state.loadError != null) return@withLock true
        try {
            val payload = withContext(Dispatchers.Default) { EditorDraftCodec.encode(state) }
            if (payload == originalPayload) {
                if (savedPayload != null) {
                    dao.deleteDraft(draftKey)
                    savedPayload = null
                    _uiState.update { it.copy(autosavedAt = 0) }
                }
            } else if (payload != savedPayload) {
                val now = System.currentTimeMillis()
                dao.saveDraft(EditorDraftEntity(draftKey, state.recipeId, payload, state.title, now))
                savedPayload = payload
                _uiState.update { it.copy(autosavedAt = now) }
            }
            _uiState.update { if (it.toast == AUTOSAVE_ERROR) it.copy(toast = null) else it }
            true
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { _uiState.update { it.copy(toast = AUTOSAVE_ERROR) }; false }
    }

    suspend fun discardDraft(): Boolean = draftLock.withLock {
        try {
            repository.journalDao?.deleteDraft(draftKey)
            suppressAutosave = true
            true
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { _uiState.update { it.copy(toast = "草稿移除失败，请重试") }; false }
    }
    // Keep pending autosaves, the clean baseline and the active form on the same category.
    suspend fun manageCategory(categories: RecipeCategories, old: String, replacement: String?) = draftLock.withLock {
        val target = replacement ?: RecipeCategories.UNCATEGORIZED
        val baseline = RecipeCategories.updatePayload(originalPayload, old, target)
        val saved = savedPayload?.let { RecipeCategories.updatePayload(it, old, target) }
        withContext(kotlinx.coroutines.NonCancellable) {
            if (replacement == null) categories.delete(old) else categories.rename(old, replacement)
            originalPayload = baseline
            savedPayload = saved
            if (savedStateHandle.get<String>(Routes.ARG_CATEGORY) == old) savedStateHandle[Routes.ARG_CATEGORY] = target
            _uiState.update { if (it.category == old) it.copy(category = target) else it }
        }
    }

    fun onCategoryChange(value: String)=_uiState.update{it.copy(category=value)}
    fun onTagsChange(value: String) = _uiState.update { it.copy(tagText = value) }
    fun onAddGroup(name: String)=_uiState.update{it.copy(groups=it.groups+IngredientGroupEntity(id=-nextUid()-100,recipeId=0,name=name.ifBlank{"食材分组"},sortOrder=it.groups.size))}
    fun onGroupName(id: Long,name: String)=_uiState.update{it.copy(groups=it.groups.map{g->if(g.id==id)g.copy(name=name)else g})}
    fun onRemoveGroup(id: Long) = _uiState.update { state ->
        if (state.groups.size <= 1 || state.groups.none { it.id == id }) return@update state
        val groups = state.groups.filterNot { it.id == id }.mapIndexed { index, g -> g.copy(sortOrder = index) }
        state.copy(groups = groups, ingredients = state.ingredients.map {
            if (it.groupId == id || it.groupId == 0L) it.copy(groupId = groups.first().id) else it
        })
    }

    fun onAddIngredientToGroup(id: Long)=_uiState.update{it.copy(ingredients=it.ingredients+EditableIngredient(nextUid(),groupId=id))}
    fun onSetStepTimer(uid: Long,seconds: Int?)=onStepChange(uid){it.copy(timerSeconds=seconds?.coerceIn(1,86400))}
    // ------------------------------------------------------------ 基础字段

    fun onTitleChange(value: String) = _uiState.update {
        it.copy(title = value, toast = it.toast.takeUnless { error -> error == MISSING_TITLE && value.isNotBlank() })
    }

    fun onStoryChange(value: String) = _uiState.update { it.copy(story = value) }

    fun onCookMinutesChange(minutes: Int) = _uiState.update { it.copy(cookMinutes = minutes) }

    fun onServingsDelta(delta: Int) = _uiState.update {
        it.copy(servings = ServingsRules.clampEditor(it.servings + delta))
    }

    fun onCoverChange(ref: String?) = _uiState.update { it.copy(coverRef = ref) }

    suspend fun applyPickedPhoto(stepId: Long?, ref: String) {
        // Activity results can arrive before the saved draft (and its stable step IDs) is loaded.
        uiState.first { !it.loading }
        val updated = _uiState.updateAndGet { state ->
            when {
                state.loadError != null -> state.copy(toast = "食谱无法读取，配图未更改")
                state.isSaving || suppressAutosave || saveCompleted -> state.copy(toast = "本次编辑已结束，照片未添加")
                ref.isBlank() -> state.copy(toast = "照片导入失败，请重试")
                stepId == null -> state.copy(coverRef = ref, toast = null)
                state.steps.none { it.uid == stepId } -> state.copy(toast = "该步骤已不存在，配图未更改")
                else -> state.copy(
                    steps = state.steps.map { if (it.uid == stepId) it.copy(imageRef = ref) else it },
                    toast = null,
                )
            }
        }
        if (updated.toast == null) flushDraft()
    }

    // ------------------------------------------------------------ 食材行

    fun onAddIngredient() = _uiState.update {
        it.copy(ingredients = it.ingredients + EditableIngredient(uid = nextUid()))
    }

    fun onRemoveIngredient(uid: Long) = _uiState.update { state ->
        state.withIngredients(state.ingredients.filterNot { it.uid == uid })
    }

    fun onIngredientChange(uid: Long, transform: (EditableIngredient) -> EditableIngredient) =
        _uiState.update { state ->
            state.withIngredients(state.ingredients.map { if (it.uid == uid) transform(it) else it })
        }

    private fun EditorUiState.withIngredients(rows: List<EditableIngredient>) = copy(
        ingredients = rows,
        toast = toast.takeUnless { it == MISSING_NAME && rows.none(EditableIngredient::needsName) },
    )

    fun onIngredientUnitChange(uid: Long, unit: String) =
        onIngredientChange(uid) { it.copy(unit = unit) }

    /** 在两组常见单位之间轮换，对应设计稿静态行里那个不可编辑的单位文案。 */
    fun onIngredientCycleUnit(uid: Long) = onIngredientChange(uid) { row ->
        val cycle = listOf("克", "片", "个", "ml", "枝", "适量")
        val next = cycle[(cycle.indexOf(row.unit).takeIf { it >= 0 }?.plus(1) ?: 0) % cycle.size]
        row.copy(unit = next, isRawAmount = next == "适量")
    }

    // ------------------------------------------------------------ 步骤

    fun onAddStep() = _uiState.update {
        it.copy(steps = it.steps + EditableStep(uid = nextUid()))
    }

    fun onRemoveStep(uid: Long) = _uiState.update { state ->
        state.copy(steps = state.steps.filterNot { it.uid == uid })
    }

    fun onStepChange(uid: Long, transform: (EditableStep) -> EditableStep) =
        _uiState.update { state ->
            state.copy(steps = state.steps.map { if (it.uid == uid) transform(it) else it })
        }

    fun onMoveStep(uid: Long, delta: Int) = _uiState.update { state ->
        val list = state.steps.toMutableList()
        val index = list.indexOfFirst { it.uid == uid }
        val target = index + delta
        if (index < 0 || target !in list.indices) return@update state
        list[index] = list[target].also { list[target] = list[index] }
        state.copy(steps = list)
    }

    fun onCloneStep(uid: Long) = _uiState.update { state ->
        val index = state.steps.indexOfFirst { it.uid == uid }
        if (index < 0) return@update state
        val source = state.steps[index]
        val copy = source.copy(uid = nextUid(), original = source.original?.copy(id = 0))
        state.copy(steps = state.steps.toMutableList().apply { add(index + 1, copy) })
    }

    /** 在两组常见计时时长之间轮换：null → 3 分 → 5 分 → 10 分 → null。 */
    fun onCycleStepTimer(uid: Long) = onStepChange(uid) { step ->
        val cycle = listOf(null, 180, 300, 600)
        val current = step.timerSeconds
        val next = cycle[(cycle.indexOf(current).takeIf { it >= 0 }?.plus(1) ?: 0) % cycle.size]
        step.copy(timerSeconds = next)
    }

    // ------------------------------------------------------------ 批量导入

    // Restore an open dialog across process death, without making cancelled input a recipe draft.
    fun onOpenBatchSheet() {
        savedStateHandle[ACTIVE_BATCH] = _uiState.value.batchText
        _uiState.update { it.copy(batchSheetVisible = true) }
    }

    fun onCloseBatchSheet() {
        savedStateHandle.remove<String>(ACTIVE_BATCH)
        _uiState.update { it.copy(batchSheetVisible = false) }
    }

    fun onBatchTextChange(value: String) {
        if (_uiState.value.batchSheetVisible) savedStateHandle[ACTIVE_BATCH] = value
        _uiState.update { it.copy(batchText = value) }
    }

    fun onApplyParsed(rows: List<EditableIngredient>) {
        if (rows.isEmpty()) return
        val parsed = rows.map { it.copy(uid = nextUid()) }
        savedStateHandle.remove<String>(ACTIVE_BATCH)
        _uiState.update { state ->
            val kept = state.ingredients.filterNot {
                it.groupId == 0L && it.original == null && it.name.isBlank() && !it.needsName
            }
            state.copy(ingredients = kept + parsed, batchSheetVisible = false, batchText = "")
        }
    }

    fun onFillSample() = onBatchTextChange(
        listOf("厚切吐司 2片", "鲜牛奶 80ml", "有机鸡蛋 1颗", "黄油 15克", "肉桂粉 适量").joinToString("\n")
    )

    fun onApplyBatch() {
        val lines = _uiState.value.batchText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) {
            _uiState.update { it.copy(toast = "请先输入或粘贴文本") }
            return
        }

        onApplyParsed(lines.mapIndexed { index, line -> parseIngredientLine(line, index.toLong()) })
        _uiState.update { it.copy(toast = "已识别 ${lines.size} 项食材") }
    }

    // ------------------------------------------------------------ 保存

    fun onSaveDraft() = save(asDraft = !_uiState.value.isPublished)

    fun onPublish() = save(asDraft = false)

    private fun save(asDraft: Boolean) {
        val state = _uiState.value
        if (state.loading || state.loadError != null || state.isSaving || saveCompleted) return
        if (!asDraft && state.title.isBlank()) {
            _uiState.update { it.copy(toast = MISSING_TITLE) }
            return
        }
        if (state.ingredients.any(EditableIngredient::needsName)) {
            _uiState.update { it.copy(toast = MISSING_NAME) }
            return
        }
        _uiState.update { it.copy(isSaving = true, toast = null) }
        viewModelScope.launch {
            try {
                val result = draftLock.withLock {
                    suppressAutosave = true
                    persist(state, asDraft)
                }
                saveCompleted = true
                _uiState.update {
                    it.copy(recipeId = result.recipeId, isSaving = false,
                        savedResult = result, savedAndExit = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                suppressAutosave=false
                _uiState.update { it.copy(isSaving = false, toast = "保存失败，请重试") }
            }
        }
    }

    fun onToastShown() = _uiState.update { it.copy(toast = null) }

    fun onExitHandled() = _uiState.update { it.copy(savedAndExit = false, savedResult = null) }

    private suspend fun persist(state: EditorUiState, asDraft: Boolean): SavedRecipeResult {
        val old = original?.recipe
        val groups = state.groups.ifEmpty { listOf(IngredientGroupEntity(recipeId=0,name="备料清单")) }
        val ingredients = groups.mapIndexed { index, group ->
            state.ingredients.filter { row ->
                row.name.isNotBlank() && (row.groupId == group.id || (row.groupId == 0L && index == 0))
            }.map { row ->
                val amount = if (row.isRawAmount) null else row.amountText.trim().toDoubleOrNull()
                    ?.takeIf { it.isFinite() && it >= 0 }
                (row.original ?: IngredientEntity(groupId = 0, recipeId = 0, name = row.name)).copy(
                    name = row.name,
                    baseAmount = amount,
                    unitLabel = row.unit,
                    gramsPerUnit = row.original?.gramsPerUnit?.takeIf { row.unit == row.original.unitLabel && amount != null },
                    rawDisplay = if (amount == null) row.amountText.ifBlank { "适量" } else null,
                )
            }
        }
        val steps = state.steps.mapNotNull { step ->
            val originalStep = step.original
            val hasContent = step.title.isNotBlank() || step.body.isNotBlank() || step.noteText.isNotBlank() ||
                !step.imageRef.isNullOrBlank() || step.timerSeconds != null ||
                !originalStep?.chipLabel.isNullOrBlank() || listOf(originalStep?.bulletsJson, originalStep?.materialChipsJson)
                    .any { !it.isNullOrBlank() && it != "[]" }
            if (!hasContent) return@mapNotNull null
            (step.original ?: StepEntity(recipeId = 0, title = "", body = "")).copy(
                title = step.title, body = step.body, imageRef = step.imageRef,
                timerSeconds = step.timerSeconds,
                timerLabel = step.original?.timerLabel?.takeIf { step.timerSeconds == step.original.timerSeconds },
                noteText = step.noteText.takeIf { it.isNotBlank() },
            )
        }
        val storyChanged = old == null || state.story != old.story.ifBlank { old.subtitle }
        val recipe = (old ?: RecipeEntity(title = state.title)).copy(
            id = state.recipeId ?: 0,
            title = state.title.ifBlank { "未命名菜谱" },
            subtitle = if (storyChanged) state.story else old?.subtitle.orEmpty(),
            story = if (storyChanged) state.story else old?.story.orEmpty(),
            coverImageRef = state.coverRef, cookTimeMinutes = state.cookMinutes,
            baseServings = state.servings, isDraft = asDraft, category = state.category,
        )
        return repository.saveEdited(recipe, groups, ingredients, steps,
            state.tags.map { name -> TagTriple(name,original?.orderedTags?.firstOrNull{it.name==name}?.let{TagKind.valueOf(it.kind)}?:TagKind.SCENE) },
            editMetadata = true, editorDraftKey = draftKey)
    }

    companion object {
        private const val ACTIVE_BATCH = "activeIngredientBatch"
        private const val MISSING_TITLE = "请先填写菜谱名称"
        private const val MISSING_NAME = "有食材只填了用量或单位，请补充名称或删除该行"
        private const val AUTOSAVE_ERROR = "草稿暂存失败，请重试"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                    as EzMenuApplication
                RecipeEditorViewModel(app.services.recipeRepository, createSavedStateHandle(), app.services.settingsRepository)
            }
        }

        private val UNIT_WORDS = listOf(
            "g", "kg", "ml", "L", "克", "千克", "公斤", "斤", "两", "毫升", "升",
            "片", "个", "块", "颗", "只", "根", "枝", "把", "盒", "瓶", "张", "瓣", "条",
            "勺", "小勺", "大勺", "茶匙", "汤匙", "杯", "碗", "包", "袋", "棵", "朵", "枚",
        ).sortedByDescending { it.length }
        private val RAW_WORDS = listOf("适量", "少许", "若干")

        private fun Char.isSeparator() = isWhitespace() || this == ':' || this == '：'

        /** 从行尾拆分数量与单位，保留含空格或数字的食材名和无法确认的原文。 */
        fun parseIngredientLine(line: String, uid: Long): EditableIngredient {
            val text = line.trim()
            fun raw(name: String, amount: String) =
                EditableIngredient(uid, name, amount, unit = "", isRawAmount = true)
            val description = RAW_WORDS.firstOrNull { text.endsWith(it) }
            if (description != null) {
                val name = text.dropLast(description.length).trimEnd { it.isSeparator() }
                if (name.isNotEmpty()) return raw(name, description)
            }

            val unit = UNIT_WORDS.firstOrNull { text.endsWith(it, ignoreCase = true) }
            val rest = text.dropLast(unit?.length ?: 0).trimEnd()
            val number = if (rest.endsWith("半")) "半" else rest.takeLastWhile { it.isDigit() || it in ".．" }
            val prefix = rest.dropLast(number.length)
            val name = prefix.trimEnd { it.isSeparator() }
            // 无单位时要求显式分隔，避免把「维生素B12」误读成 12 克。
            if (number.isNotEmpty() && name.isNotEmpty() && (unit != null || prefix.last().isSeparator()) &&
                name.last() !in "/／-–~～至") {
                val amount = if (number == "半") "0.5" else Normalizer.normalize(number, Normalizer.Form.NFKC)
                if (amount.toDoubleOrNull()?.isFinite() == true)
                    return EditableIngredient(uid, name, amount, unit ?: "克")
            }
            return raw(text, "适量")
        }
    }
}
