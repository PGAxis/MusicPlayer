package dev.pgaxis.musicaxs.side_pages

import android.app.Activity
import android.content.res.Configuration
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import dev.pgaxis.musicaxs.R
import dev.pgaxis.musicaxs.funcs.sortedAlphabetically
import dev.pgaxis.musicaxs.models.defaultAlbumId
import dev.pgaxis.musicaxs.templates.SideScreenHeader
import dev.pgaxis.musicaxs.templates.albumSubtitle

private val MIME_TO_EXTENSION = mapOf(
    "audio/mpeg" to "MP3",       // mp3
    "audio/wav" to "WAV",        // wav
    "audio/x-wav" to "WAV",      // wav (alternate)
    "audio/flac" to "FLAC",      // flac
    "audio/x-flac" to "FLAC",    // flac (alternate)
    "audio/ogg" to "OGG",        // ogg vorbis
    "audio/mp4" to "M4A",        // m4a / aac
    "audio/m4a" to "M4A",        // m4a (alternate)
)

@Composable
fun SongDetailScreen(
    songUri: Uri,
    onScan: () -> Unit,
    onBack: () -> Unit
) {
    val vm: SongDetailViewModel = viewModel()

    LaunchedEffect(songUri) {
        vm.load(songUri)
    }

    val writeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            vm.save(onScan)
        }
    }

    if (vm.isLoading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    val albumArt = @Composable {
        AsyncImage(
            model = songUri,
            contentDescription = null,
            error = painterResource(R.drawable.default_cover),
            placeholder = painterResource(R.drawable.default_cover),
            modifier = Modifier
                .size(200.dp)
                .clip(RoundedCornerShape(10.dp)),
            contentScale = ContentScale.Crop
        )
    }

    val info = @Composable {
        InfoEditableRow(
            content = vm.title,
            onUpdateTitle = vm::updateTitle,
            enabled = vm.isEditable && !vm.isSaving,
            label = stringResource(R.string.song_det_title)
        )

        InfoEditableRow(
            content = vm.artist,
            onUpdateTitle = vm::updateArtist,
            enabled = vm.isEditable && !vm.isSaving,
            label = stringResource(R.string.song_det_artist)
        )

        AlbumEditor(vm)

        InfoEditableRow(
            content = vm.track,
            onUpdateTitle = vm::updateTrack,
            enabled = vm.isEditable && !vm.isSaving,
            number = true,
            label = stringResource(R.string.song_det_track)
        )

        InfoRow(
            content = vm.duration,
            label = stringResource(R.string.song_det_duration)
        )

        InfoRow(
            content = "${MIME_TO_EXTENSION.getOrDefault(vm.mimeType, "Unknown")} (${vm.mimeType})",
            label = stringResource(R.string.song_det_file)
        )

        InfoRow(
            content = vm.fileSize,
            label = stringResource(R.string.song_det_size)
        )

        vm.filePath?.let {
            InfoRow(
                content = it,
                label = stringResource(R.string.song_det_path)
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .windowInsetsPadding(WindowInsets.systemBars),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            SideScreenHeader(
                onBack = onBack
            ) {
                Spacer(Modifier.width(4.dp))

                Text(
                    text = stringResource(R.string.song_det_detail),
                    fontSize = 25.sp,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (isLandscape) {
                Row(Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        albumArt()
                    }
                    Spacer(modifier = Modifier.width(15.dp))
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .imePadding()
                            .padding(vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        info()
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .imePadding()
                        .padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    albumArt()
                    Spacer(modifier = Modifier.height(15.dp))
                    info()
                }
            }

            Spacer(Modifier.height(5.dp))

            if (vm.saveFailed) {
                Text(
                    text = stringResource(R.string.song_det_save_failed),
                    color = MaterialTheme.colorScheme.error
                )
            }

            Button(
                onClick = {
                    val request = vm.createWriteRequest()

                    if (request != null) {
                        writeLauncher.launch(
                            IntentSenderRequest.Builder(request.intentSender).build()
                        )
                    } else {
                        vm.save(onScan)
                    }
                },
                enabled = vm.isModified && !vm.isSaving,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (vm.isSaving) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp))
                } else {
                    Text(stringResource(if (vm.isModified) R.string.song_det_save else R.string.song_det_saved))
                }
            }
        }
    }
}

@Composable
private fun AlbumEditor(vm: SongDetailViewModel) {
    val albums by vm.libraryAlbums.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }
    val enabled = vm.canAssignAlbum && !vm.isSaving
    val query = if (vm.isEditable) vm.album.trim() else vm.album
    val currentAlbum = albums.firstOrNull { it.id == vm.albumTargetId }
    val defaultId = remember(vm.album) { defaultAlbumId(vm.album) }
    val matches = remember(albums, query, vm.isEditable) {
        val exact = albums.filter { it.name == query }
        if (!vm.isEditable) exact
        else exact + albums.asSequence()
            .filter { it.name != query && it.name.contains(query, ignoreCase = true) }
            .toList()
            .sortedAlphabetically { it.name }
            .sortedBy { !it.name.startsWith(query, ignoreCase = true) }
            .take(12)
    }
    val canCreate = query.isNotBlank()
    val canUseDefault = canCreate && vm.albumTargetId != defaultId && matches.none { it.id == defaultId }
    val menuOpen = enabled && expanded && (canCreate || matches.isNotEmpty())

    ExposedDropdownMenuBox(
        expanded = menuOpen,
        onExpandedChange = { expanded = it },
        modifier = Modifier.fillMaxWidth()
    ) {
        OutlinedTextField(
            value = vm.album,
            onValueChange = {
                vm.updateAlbum(it)
                expanded = true
            },
            label = { Text(stringResource(R.string.song_det_album)) },
            enabled = enabled,
            readOnly = !vm.isEditable,
            singleLine = true,
            supportingText = when {
                vm.creatingAlbum -> ({ Text(stringResource(R.string.song_det_new_album)) })
                currentAlbum?.edition != null -> ({ Text(albumSubtitle(currentAlbum)) })
                else -> null
            },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = menuOpen) },
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedBorderColor = MaterialTheme.colorScheme.tertiary
            ),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth().menuAnchor(
                type = if (vm.isEditable) ExposedDropdownMenuAnchorType.PrimaryEditable
                    else ExposedDropdownMenuAnchorType.PrimaryNotEditable,
                enabled = enabled
            )
        )
        ExposedDropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 320.dp)
        ) {
            if (canCreate) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.song_det_create_album, query)) },
                    onClick = {
                        vm.createAlbum()
                        expanded = false
                    }
                )
            }
            if (canUseDefault) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.song_det_default_album)) },
                    onClick = {
                        vm.useDefaultAlbum()
                        expanded = false
                    }
                )
            }
            for (existing in matches) {
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(existing.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(albumSubtitle(existing), style = MaterialTheme.typography.bodySmall)
                        }
                    },
                    onClick = {
                        vm.selectAlbum(existing)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
fun InfoEditableRow(
    label: String,
    content: String,
    enabled: Boolean,
    number: Boolean = false,
    onUpdateTitle: (String) -> Unit
) {
    OutlinedTextField(
        value = content,
        onValueChange = onUpdateTitle,
        enabled = enabled,
        label = { Text(label) },
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedBorderColor = MaterialTheme.colorScheme.tertiary
        ),
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp)
    )
}

@Composable
fun InfoRow(
    label: String,
    content: String
) {
    OutlinedTextField(
        value = content,
        onValueChange = { },
        label = { Text(label) },
        readOnly = true,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Color.White,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            focusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            cursorColor = Color.Transparent
        ),
        modifier = Modifier.fillMaxWidth()
    )
}
