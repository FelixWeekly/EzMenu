package com.ezmenu.app.ui.studio

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.ezmenu.app.data.repository.MatchedRecipe
import com.ezmenu.app.data.repository.PantrySelection
import com.ezmenu.app.domain.IngredientRecommendations
import com.ezmenu.app.ui.components.EzPhoto
import com.ezmenu.app.ui.icons.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PantryControls(
    pantry: PantrySelection,
    input: String,
    onInput: (String) -> Unit,
    onAdd: (List<String>) -> Unit,
    onRemove: (String) -> Unit,
    onRename: suspend (String, String) -> Unit,
    onStaples: (Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var editing by rememberSaveable { mutableStateOf(false) }
    var original by rememberSaveable { mutableStateOf<String?>(null) }
    var replacement by rememberSaveable { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val names = remember(input) { IngredientRecommendations.parseInput(input) }
    fun submit() {
        if (names.isNotEmpty()) {
            onAdd(names)
            focus.clearFocus()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("手头的食材", action = {
            if (pantry.names.isNotEmpty()) TextButton({ editing = !editing }) {
                Text(if (editing) "完成" else "修改食材")
            }
        })
        OutlinedTextField(
            input, onInput, Modifier.fillMaxWidth().testTag("pantry-input"),
            placeholder = { Text("添加食材，如番茄、鸡蛋", style = MaterialTheme.typography.bodyMedium) },
            leadingIcon = { MsIcon(MsGlyph.Kitchen) },
            trailingIcon = {
                IconButton(::submit, enabled = names.isNotEmpty()) { MsIcon(MsGlyph.Add, contentDescription = "添加食材") }
            },
            maxLines = 3, shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
        )
        if (pantry.names.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pantry.names.forEach { name ->
                InputChip(true, {
                    if (editing) {
                        original = name
                        replacement = name
                        failed = false
                    } else onRemove(name)
                }, label = { Text(name) },
                    modifier = Modifier.semantics { contentDescription = if (editing) "修改食材，$name" else "移除食材，$name" },
                    trailingIcon = { MsIcon(if (editing) MsGlyph.ChevronRight else MsGlyph.Close, size = 14.dp) })
            }
        }
        Row(Modifier.fillMaxWidth().toggleable(pantry.includeStaples, role = Role.Switch, onValueChange = onStaples)
            .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("家中有盐、油、水", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(pantry.includeStaples, onCheckedChange = null)
        }
    }
    original?.let { old ->
        val name = replacement.trim()
        val single = IngredientRecommendations.parseInput(name) == listOf(name)
        val duplicate = single && IngredientRecommendations.distinctNames((pantry.names - old) + name).size < pantry.names.size
        AlertDialog(
            onDismissRequest = { if (!saving) original = null },
            title = { Text("修改食材") },
            text = {
                OutlinedTextField(replacement, { replacement = it; failed = false }, singleLine = true,
                    enabled = !saving, label = { Text("食材名称") }, isError = duplicate || failed || !single,
                    supportingText = { Text(when {
                        failed -> "修改失败，请重试"
                        !single -> "请输入一种食材"
                        duplicate -> "清单中已有这种食材"
                        else -> ""
                    }) })
            },
            confirmButton = { TextButton({
                if (!saving) {
                    saving = true
                    scope.launch {
                        try {
                            onRename(old, name)
                            original = null
                            editing = false
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { failed = true }
                        finally { saving = false }
                    }
                }
            }, enabled = !saving && single && !duplicate && name != old) { Text("保存") } },
            dismissButton = { TextButton({ original = null }, enabled = !saving) { Text("取消") } },
        )
    }
}

@Composable
internal fun PantryRecipeCard(recipe: MatchedRecipe, onOpen: (Long) -> Unit, modifier: Modifier = Modifier) {
    val card = recipe.card
    val match = recipe.match
    var expanded by rememberSaveable(card.id, match.available, match.missing) { mutableStateOf(false) }
    val ready = match.missing.isEmpty()
    val context = androidx.compose.ui.platform.LocalContext.current
    var copied by remember(card.id, match.missing) { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1800); copied = false } }
    val longList = match.available.size > 2 || match.missing.size > 2
    Paper(modifier.fillMaxWidth().testTag("recommendation-${card.id}")) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onOpen(card.id) },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            EzPhoto(card.coverImageRef, card.title, Modifier.size(76.dp).clip(RoundedCornerShape(10.dp)), placeholderLabel = card.title)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(card.title, style = MaterialTheme.typography.titleMedium)
                if (card.cookTimeMinutes > 0) Text("${card.cookTimeMinutes} 分钟",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(if (ready) "食材种类已齐" else "还缺 ${match.missing.size} 样", style = MaterialTheme.typography.titleSmall,
            color = if (ready) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary)
        Column(Modifier.animateContentSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            fun listLabel(names: List<String>): String =
                if (expanded || names.size <= 2) names.joinToString("、")
                else names.take(2).joinToString("、", postfix = "…")
            if (!ready) Text("还缺 · " + listLabel(match.missing), style = MaterialTheme.typography.bodyMedium)
            Text("已有 · " + listLabel(match.available), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!ready) TextButton({
            context.getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("缺少的食材", match.missing.joinToString("\n")))
            copied = true
        }, contentPadding = PaddingValues(0.dp)) { Text(if (copied) "已复制缺少的食材" else "复制缺少的食材") }
        if (longList) TextButton({ expanded = !expanded }, contentPadding = PaddingValues(horizontal = 0.dp)) {
            Text(if (expanded) "收起清单" else "查看全部食材")
        }
    }
}
