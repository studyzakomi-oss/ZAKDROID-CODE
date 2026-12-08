package tech.zakomi.zakdroid.ui.problems

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tech.zakomi.zakdroid.R
import tech.zakomi.zakdroid.core.designsystem.WorkbenchTheme
import tech.zakomi.zakdroid.runtime.ProblemSeverity
import tech.zakomi.zakdroid.ui.editor.ProblemItem
import tech.zakomi.zakdroid.ui.editor.ProblemsState

/** Errors and warnings of the latest Build. Tapping an entry opens its file at its line. */
@Composable
fun ProblemsList(state: ProblemsState, onOpen: (ProblemItem) -> Unit, modifier: Modifier = Modifier) {
    val colors = WorkbenchTheme
    if (state.items.isEmpty()) {
        Box(modifier.padding(16.dp), contentAlignment = Alignment.Center) {
            Text(
                stringResource(if (state.file == null) R.string.problems_not_built else R.string.problems_none),
                color = colors.textSecondary,
                fontSize = 13.sp,
            )
        }
        return
    }
    LazyColumn(modifier) {
        itemsIndexed(state.items) { _, item ->
            val error = item.problem.severity == ProblemSeverity.Error
            val severity = stringResource(if (error) R.string.problems_error else R.string.problems_warning)
            val location = item.fileName?.let { name ->
                buildString {
                    append(name)
                    if (item.problem.line > 0) append(':').append(item.problem.line)
                    if (item.problem.column > 0) append(':').append(item.problem.column)
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = item.relativePath != null, role = Role.Button) { onOpen(item) }
                    .semantics(mergeDescendants = true) {
                        contentDescription = listOfNotNull(severity, item.problem.message, location).joinToString(", ")
                    }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    if (error) Icons.Outlined.ErrorOutline else Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = if (error) colors.error else colors.warning,
                    modifier = Modifier.size(16.dp).padding(top = 1.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(item.problem.message, color = colors.textPrimary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                    location?.let { Text(it, color = colors.textSecondary, fontSize = 12.sp) }
                }
            }
        }
    }
}
