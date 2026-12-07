package io.github.eagle10021.stickerlauncher

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The app's own quick actions at the top of its long-press menu, followed by a divider when there are any. */
@Composable
fun AppShortcuts(app: AppEntry, apps: Apps, dismiss: () -> Unit) {
    val shortcuts = remember(app.id) { apps.shortcuts(app).map { it to apps.shortcutIcon(it) } }
    if (shortcuts.isEmpty()) return
    shortcuts.forEach { (shortcut, icon) ->
        val label = (shortcut.shortLabel ?: shortcut.longLabel ?: "").toString()
        DropdownMenuItem(
            { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            { dismiss(); apps.open(shortcut) },
            leadingIcon = icon?.let { { Image(it, null, Modifier.size(24.dp)) } },
        )
    }
    HorizontalDivider()
}
