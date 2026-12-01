package com.ezmenu.app.ui.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.ezmenu.app.domain.model.IngredientGroupView

@Composable
internal fun PreparationChecklist(
    groups: List<IngredientGroupView>,
    prepared: Set<Long>,
    enabled: Boolean = true,
    onToggle: (Long) -> Unit,
) {
    val largeText = LocalDensity.current.fontScale > 1.3f
    Paper(Modifier.fillMaxWidth()) {
        groups.forEachIndexed { index, group ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(group.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                val count = group.items.count { it.id in prepared }
                Text("已备 $count/${group.items.size}", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
            }
            group.items.forEach { item ->
                val checked = item.id in prepared
                Row(
                    Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Checkbox) { onToggle(item.id) }
                        .heightIn(min = 48.dp).padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked, onCheckedChange = null, enabled = enabled)
                    if (largeText) {
                        Column {
                            Text(item.name, style = MaterialTheme.typography.bodyMedium)
                            Text(item.amountLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        Text(item.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Text(item.amountLabel, Modifier.widthIn(max = 128.dp), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
