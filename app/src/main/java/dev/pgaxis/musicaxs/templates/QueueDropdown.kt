package dev.pgaxis.musicaxs.templates

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pgaxis.musicaxs.R
import dev.pgaxis.musicaxs.models.QueueItemSource

@Composable
fun QueueDropdown(
    source: QueueItemSource,
    lastOptionText: String,
    onSeeDetails: () -> Unit,
    onAddTo: () -> Unit,
    onLastOption: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Box {
        IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(36.dp)) {
            Icon(
                painter = painterResource(R.drawable.settings),
                contentDescription = "Item options",
                tint = MaterialTheme.colorScheme.primary
            )
        }
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            modifier = Modifier.background(MaterialTheme.colorScheme.secondaryContainer)
        ) {
            if (source == QueueItemSource.LOCAL) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.see_details), color = MaterialTheme.colorScheme.onSecondaryContainer) },
                    onClick = {
                        menuExpanded = false
                        onSeeDetails()
                    }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.add_to), color = MaterialTheme.colorScheme.onSecondaryContainer) },
                    onClick = { menuExpanded = false; onAddTo() }
                )
            }
            DropdownMenuItem(
                text = { Text(lastOptionText, color = MaterialTheme.colorScheme.onSecondaryContainer) },
                onClick = { menuExpanded = false; onLastOption() }
            )
        }
    }
}