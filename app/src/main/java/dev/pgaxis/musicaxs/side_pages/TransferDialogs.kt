package dev.pgaxis.musicaxs.side_pages

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.pgaxis.musicaxs.R

@Composable
internal fun rememberTransferDialogs(vm: SettingsViewModel, onScan: () -> Unit): () -> Unit {
    var choose by rememberSaveable { mutableStateOf(false) }
    var export by rememberSaveable { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(true) }
    var favourites by rememberSaveable { mutableStateOf(true) }
    var plays by rememberSaveable { mutableStateOf(true) }
    val create = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri -> if (uri != null) vm.export(uri, settings, favourites, plays) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importSettings(uri, onScan)
    }

    if (vm.transferring) {
        AlertDialog(onDismissRequest = {}, confirmButton = {}, text = {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        })
    } else if (choose || export) {
        val close = { choose = false; export = false }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(if (export) R.string.pls_scr_export else R.string.transfer_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (export) {
                        TransferOption(R.string.set_scr_title, settings) { settings = it }
                        TransferOption(R.string.tab_favourites, favourites) { favourites = it }
                        TransferOption(R.string.transfer_plays, plays) { plays = it }
                        Text(stringResource(R.string.transfer_hint))
                    } else {
                        Text(stringResource(R.string.transfer_description))
                        TextButton(onClick = { choose = false; export = true }) {
                            Text(stringResource(R.string.pls_scr_export))
                        }
                        TextButton(onClick = { close(); open.launch(arrayOf("*/*")) }) {
                            Text(stringResource(R.string.pls_scr_import))
                        }
                    }
                }
            },
            confirmButton = {
                if (export) TextButton(
                    enabled = settings || favourites || plays,
                    onClick = { close(); create.launch("Musicaxs.axs") }
                ) { Text(stringResource(R.string.pls_scr_export)) }
            },
            dismissButton = {
                TextButton(onClick = close) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
    return { choose = true }
}

@Composable
private fun TransferOption(label: Int, checked: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = change)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked, onCheckedChange = null)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(label))
    }
}
