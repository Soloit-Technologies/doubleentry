package com.soloit.doubleentry.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp

/**
 * An action in an [OverflowTopAppBar]. Actions with a lower [priority] move into the overflow menu
 * first when there is no room for them in the bar.
 */
class BarAction(val label: String, val icon: ImageVector, val priority: Int = 0, val onClick: () -> Unit)

/**
 * A top app bar whose [actions] (in display order) never squeeze [title] onto a second line. Those
 * that don't fit next to it, as at large font sizes, move into a "More options" menu, lowest
 * [BarAction.priority] first.
 */
@Composable
fun OverflowTopAppBar(title: String, navigationIcon: @Composable () -> Unit, actions: List<BarAction>) {
    val titleStyle = MaterialTheme.typography.titleLarge
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints {
        val titleWidth = with(density) { measurer.measure(title, titleStyle).size.width.toDp() }
        // The bar's 4dp edge padding on both sides, the 48dp navigation button, the title's 4dp
        // inset and at least 8dp between the title and the actions.
        val room = maxWidth - 4.dp * 2 - 48.dp - 4.dp - 8.dp - titleWidth
        val fitting = (room / 48.dp).toInt().coerceAtLeast(0)
        val shown = if (actions.size <= fitting) {
            actions
        } else {
            // One slot goes to the menu button; keep at least one action in the bar.
            val keep = actions.sortedByDescending { it.priority }.take((fitting - 1).coerceAtLeast(1)).toSet()
            actions.filter { it in keep }
        }
        val overflow = actions - shown.toSet()
        TopAppBar(
            title = { Text(title) },
            navigationIcon = navigationIcon,
            actions = {
                shown.forEach { action -> IconButton(onClick = action.onClick) { Icon(action.icon, action.label) } }
                if (overflow.isNotEmpty()) OverflowMenu(overflow)
            },
        )
    }
}

@Composable
private fun OverflowMenu(actions: List<BarAction>) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreVert, "More options") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            actions.forEach { action ->
                DropdownMenuItem(
                    text = { Text(action.label) },
                    leadingIcon = { Icon(action.icon, null) },
                    onClick = { open = false; action.onClick() },
                )
            }
        }
    }
}
