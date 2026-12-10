package com.ezmenu.app.ui.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ezmenu.app.data.repository.RecipeCategories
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
    library: Boolean = false,
    onCreate: (String) -> Unit = onSelect,
) {
    val repository = LocalStudio.current.recipeCategories
    val categories by repository.names.collectAsStateWithLifecycle(null)
    val scope = rememberCoroutineScope()
    var creating by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val name = input.trim()
    val existing = categories.orEmpty().firstOrNull { it.trim() == name }
    fun dismiss() {
        if (saving) return
        if (creating) {
            creating = false
            input = ""
            failed = false
        } else onDismiss()
    }
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text(if (creating) "新增分类" else if (library) "所有分类" else "选择分类") },
        text = {
            if (creating) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val invalid = name.isNotEmpty() && !RecipeCategories.isCategoryName(name)
                OutlinedTextField(
                    value = input, onValueChange = { input = it; failed = false },
                    modifier = Modifier.fillMaxWidth().testTag("category-name"),
                    enabled = !saving, singleLine = true, isError = invalid || failed,
                    label = { Text("分类名称") },
                    supportingText = when {
                        failed -> {{ Text("分类保存失败，请重试") }}
                        invalid -> {{ Text("这个名称已保留，请换一个") }}
                        existing != null -> {{ Text("已有同名分类") }}
                        else -> null
                    },
                )
                Text("常用分类", style = MaterialTheme.typography.labelLarge)
                Column(Modifier.heightIn(max = 156.dp)) {
                    LazyColumn {
                        items(RecipeCategories.presets.chunked(2)) { pair ->
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                pair.forEach { preset ->
                                    FilterChip(name == preset, { input = preset; failed = false },
                                        label = { Text(preset) }, enabled = !saving)
                                }
                            }
                        }
                    }
                }
            } else Column {
                val noCategory = if (library) "" else RecipeCategories.UNCATEGORIZED
                val currentName = current.takeIf(RecipeCategories::isCategoryName) ?: noCategory
                val choices = (categories.orEmpty() + listOfNotNull(currentName.takeIf(RecipeCategories::isCategoryName)))
                    .distinct().sorted()
                LazyColumn(Modifier.heightIn(max = 264.dp)) {
                    item {
                        val label = if (library) "全部食谱" else RecipeCategories.UNCATEGORIZED_LABEL
                        CategoryChoice(label, currentName == noCategory) {
                            onSelect(noCategory)
                        }
                    }
                    items(choices, key = { it }) { category ->
                        CategoryChoice(category, category == currentName) { onSelect(category) }
                    }
                }
            }
        },
        confirmButton = {
            if (creating) TextButton(
                onClick = {
                    if (!saving) {
                        saving = true
                        failed = false
                        scope.launch {
                            try {
                                val saved = repository.add(name)
                                if (existing == null) onCreate(saved) else onSelect(saved)
                            }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { failed = true }
                            finally { saving = false }
                        }
                    }
                },
                enabled = categories != null && !saving && RecipeCategories.isCategoryName(name),
            ) { Text(if (existing == null) "创建" else "使用已有分类") }
            else TextButton(onClick = { creating = true }) {
                MsIcon(MsGlyph.Add, size = 18.dp)
                Spacer(Modifier.width(4.dp))
                Text("新增分类")
            }
        },
        dismissButton = { TextButton(onClick = ::dismiss, enabled = !saving) { Text(if (library && !creating) "关闭" else "取消") } },
    )
}

@Composable
private fun CategoryChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
