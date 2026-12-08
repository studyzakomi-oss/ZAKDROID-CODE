package tech.zakomi.zakdroid.ui.workbench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tech.zakomi.zakdroid.R
import tech.zakomi.zakdroid.core.designsystem.WorkbenchTheme

/** One entry of a menu bar menu. A null [onClick] shows a divider. */
class MenuEntry(val label: String, val shortcut: String? = null, val enabled: Boolean = true, val onClick: (() -> Unit)?) {
    companion object {
        val Divider = MenuEntry("", onClick = null)
    }
}

/** VS Code's menu bar (File, Edit) above the workbench. */
@Composable
fun MenuBar(file: List<MenuEntry>, edit: List<MenuEntry>, build: List<MenuEntry>, modifier: Modifier = Modifier) {
    val colors = WorkbenchTheme
    Row(
        modifier.fillMaxWidth().height(30.dp).background(colors.activityBar),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Menu(stringResource(R.string.menu_file), file)
        Menu(stringResource(R.string.menu_edit), edit)
        Menu(stringResource(R.string.menu_build), build)
    }
}

@Composable
private fun Menu(title: String, entries: List<MenuEntry>) {
    val colors = WorkbenchTheme
    var open by remember { mutableStateOf(false) }
    Box {
        Box(
            Modifier
                .fillMaxHeight()
                .clickable { open = true }
                .semantics { role = Role.DropdownList }
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(title, color = colors.statusBarText, fontSize = 13.sp)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            entries.forEach { entry ->
                val action = entry.onClick
                if (action == null) {
                    HorizontalDivider()
                } else {
                    DropdownMenuItem(
                        text = { Text(entry.label) },
                        trailingIcon = entry.shortcut?.let { shortcut ->
                            {
                                // Key names read left to right also in Arabic.
                                Text(shortcut, color = colors.textSecondary, fontSize = 12.sp, style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.Ltr))
                            }
                        },
                        enabled = entry.enabled,
                        onClick = {
                            open = false
                            action()
                        },
                    )
                }
            }
        }
    }
}
