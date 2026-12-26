package com.ezmenu.app.ui.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ezmenu.app.R
import com.ezmenu.app.data.repository.RecipeCategories
import com.ezmenu.app.domain.CategoryMatcher
import com.ezmenu.app.domain.SearchQuery
import com.ezmenu.app.ui.icons.MsGlyph
import com.ezmenu.app.ui.icons.MsIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecipeCategoryDialog(
    current: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    onManage: suspend (String, String?) -> Unit,
    library: Boolean = false,
    onCreate: (String) -> Unit = onSelect,
) {
    val repository = LocalStudio.current.recipeCategories
    val categories by repository.names.collectAsStateWithLifecycle(null)
    val scope = rememberCoroutineScope()
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var replacing by rememberSaveable { mutableStateOf<String?>(null) }
    var input by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val name = input.trim()
    val existing = remember(categories, name) { categories.orEmpty().firstOrNull { it.trim() == name } }
    val creating = editing == ""
    val invalid = name.isNotEmpty() && !RecipeCategories.isAvailableName(name)
    val duplicate = !creating && existing != null && existing != editing
    val canSave = categories != null && !saving && name.isNotEmpty() && !invalid && !duplicate && name != editing?.trim()
    val staleReplacement = replacing != null && categories != null && (replacing !in categories.orEmpty() || existing != null)
    val matcher = remember(creating, categories) {
        if (creating) CategoryMatcher(categories.orEmpty().filter(RecipeCategories::isAvailableName)) else null
    }
    val suggestions = remember(matcher, name) {
        if (invalid) emptyList() else matcher?.suggestions(name).orEmpty()
    }
    fun reset() {
        editing = null
        deleting = null
        replacing = null
        input = ""
        failed = false
    }
    fun dismiss() {
        if (saving) return
        when {
            replacing != null -> { replacing = null; failed = false }
            editing != null || deleting != null -> reset()
            else -> onDismiss()
        }
    }
    fun save() {
        if (saving) return
        val old = deleting ?: replacing ?: editing ?: return
        val replacement = if (deleting != null) null else name
        saving = true
        failed = false
        scope.launch {
            try {
                if (old.isEmpty()) {
                    if (existing != null) onSelect(existing) else onCreate(repository.add(name))
                } else {
                    onManage(old, replacement)
                    if (creating) onSelect(name) else {
                        query = ""
                        reset()
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { saving = false }
        }
    }
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text(when {
            deleting != null -> "删除分类？"
            replacing != null -> "替换分类？"
            creating -> "新增分类"
            editing != null -> "重命名分类"
            library -> "所有分类"
            else -> "选择分类"
        }) },
        text = {
            if (deleting != null) Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("删除「$deleting」后，关联的食谱和草稿将转为未分类，回收站中的食谱也会更新。食谱和手记都会保留。")
                if (failed) Text("分类删除失败，请重试", color = MaterialTheme.colorScheme.error)
            } else if (replacing != null) Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("将「$replacing」改为「$name」。")
                Text("关联的食谱、草稿和回收站中的食谱会同步更新。手记保留原分类。")
                if (staleReplacement) Text("分类已变更，请返回重新选择", color = MaterialTheme.colorScheme.error)
                else if (failed) Text("分类替换失败，请重试", color = MaterialTheme.colorScheme.error)
            } else if (editing != null) Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = input, onValueChange = { input = it; failed = false },
                    modifier = Modifier.fillMaxWidth().testTag("category-name"),
                    enabled = !saving, singleLine = true, isError = invalid || duplicate || failed,
                    label = { Text("分类名称") },
                    supportingText = when {
                        failed -> {{ Text("分类保存失败，请重试") }}
                        invalid -> {{ Text("这个名称已保留，请换一个") }}
                        duplicate || (creating && existing != null) -> {{ Text("已有同名分类") }}
                        !creating -> {{ Text("同步更新关联的食谱、草稿和回收站中的食谱") }}
                        else -> null
                    },
                )
                if (suggestions.isNotEmpty()) {
                    Text("相似分类 · 不选则新建", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    suggestions.forEach { category ->
                        CategorySuggestion(category, enabled = !saving, onReuse = { onSelect(category) },
                            onReplace = { replacing = category; failed = false })
                    }
                } else if (creating && existing == null) {
                    Text("常用分类", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        RecipeCategories.presets.forEach { preset ->
                            FilterChip(name == preset, { input = preset; failed = false },
                                label = { Text(preset) }, enabled = !saving)
                        }
                    }
                }
            } else Column {
                val noCategory = if (library) "" else RecipeCategories.UNCATEGORIZED
                val currentName = if (library && current == RecipeCategories.UNCATEGORIZED) current
                    else current.takeIf(RecipeCategories::isCategoryName) ?: noCategory
                val choices = remember(categories) { categories.orEmpty().sorted() }
                if (choices.size > 6 || query.isNotEmpty()) {
                    SearchBox(query, { query = it }, "搜索分类")
                }
                val search = remember(query) { SearchQuery(query) }
                val showUncategorized = library && search.match(RecipeCategories.UNCATEGORIZED_LABEL) != null
                val filtered = remember(choices, search) {
                    choices.filter { search.match(it) != null }
                }
                LazyColumn(Modifier.heightIn(max = 300.dp).testTag("category-list")) {
                    if (query.isBlank()) item {
                        val label = if (library) "全部食谱" else RecipeCategories.UNCATEGORIZED_LABEL
                        CategoryChoice(label, currentName == noCategory, Modifier.fillMaxWidth()) { onSelect(noCategory) }
                    }
                    if (showUncategorized) item {
                        CategoryChoice(RecipeCategories.UNCATEGORIZED_LABEL,
                            currentName == RecipeCategories.UNCATEGORIZED, Modifier.fillMaxWidth()) {
                            onSelect(RecipeCategories.UNCATEGORIZED)
                        }
                    }
                    if (filtered.isEmpty() && query.isNotBlank() && !showUncategorized) item { Text("没有符合条件的分类", Modifier.padding(12.dp)) }
                    items(filtered, key = { it }) { category ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            CategoryChoice(category, category == currentName, Modifier.weight(1f)) { onSelect(category) }
                            IconButton({ editing = category; input = category }) {
                                Icon(painterResource(R.drawable.ic_edit_outline), "重命名分类，$category",
                                    Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton({ deleting = category }) {
                                MsIcon(MsGlyph.Delete, contentDescription = "删除分类，$category",
                                    tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            when {
                deleting != null -> TextButton(::save, enabled = !saving) {
                    Text("删除分类", color = MaterialTheme.colorScheme.error)
                }
                replacing != null -> TextButton(::save, enabled = canSave && !staleReplacement) {
                    Text("确认替换")
                }
                creating -> Button(::save, enabled = canSave) {
                    Text(if (existing == null) "创建" else "沿用")
                }
                editing != null -> TextButton(::save, enabled = canSave) { Text("保存") }
                else -> TextButton(onClick = { editing = "" }) {
                    MsIcon(MsGlyph.Add, size = 18.dp)
                    Spacer(Modifier.width(4.dp))
                    Text("新增分类")
                }
            }
        },
        dismissButton = { TextButton(onClick = ::dismiss, enabled = !saving) {
            Text(when {
                replacing != null -> "返回"
                library && editing == null && deleting == null -> "关闭"
                else -> "取消"
            })
        } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategorySuggestion(category: String, enabled: Boolean, onReuse: () -> Unit, onReplace: () -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically) {
        Text(category, Modifier.padding(end = 8.dp), style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface)
        Row {
            TextButton(onReuse, Modifier.semantics { contentDescription = "沿用分类，$category" }, enabled) {
                Text("沿用")
            }
            TextButton(onReplace, Modifier.semantics { contentDescription = "替换分类，$category" }, enabled) {
                Text("替换")
            }
        }
    }
}

@Composable
private fun CategoryChoice(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
