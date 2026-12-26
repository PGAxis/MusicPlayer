package dev.pgaxis.musicaxs.side_pages

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pgaxis.musicaxs.orbit.locksQueueSetting
import dev.pgaxis.musicaxs.R
import dev.pgaxis.musicaxs.models.TabType
import dev.pgaxis.musicaxs.models.labelRes
import dev.pgaxis.musicaxs.services.Theme
import dev.pgaxis.musicaxs.templates.ListDivider
import dev.pgaxis.musicaxs.templates.SideScreenHeader

@Composable
private fun themeOptions() = mapOf(
    Theme.CYAN to stringResource(R.string.set_vm_cyan),
    Theme.EMBER to stringResource(R.string.set_vm_ember),
    Theme.AETHER to stringResource(R.string.set_vm_aether),
    Theme.PHOSPHOR to stringResource(R.string.set_vm_phosphor),
    Theme.BORDO to stringResource(R.string.set_vm_bordo),
    Theme.VOID to stringResource(R.string.set_vm_void),
    Theme.CHALK to stringResource(R.string.set_vm_chalk),
    Theme.SUNSHINE to stringResource(R.string.set_vm_sunshine),
    Theme.GRAYSCALE to stringResource(R.string.set_vm_grayscale)
)

enum class SettingsEntryType {
    TEXT,
    NUMBER
}

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onScan: () -> Unit,
    onTabOrder: () -> Unit,
    onArtistSeparators: () -> Unit,
    onAppInfo: () -> Unit,
    onFilter: () -> Unit,
    onViewFilter: () -> Unit,
    vm: SettingsViewModel = viewModel()
) {
    val context = LocalContext.current
    val openTransfer = rememberTransferDialogs(vm, onScan)
    val ytcnvReady = remember { vm.isYTCnvInstalled(context) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
    ) {
        SideScreenHeader(
            onBack = onBack
        ) {
            Spacer(Modifier.width(4.dp))

            Text(
                text = stringResource(R.string.set_scr_title),
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SettingsGroup(title = stringResource(R.string.set_scr_library), initiallyExpanded = false) {
                SettingsToggleRow(
                    title = stringResource(R.string.set_scr_hide_wa_audio),
                    description = stringResource(R.string.set_scr_hide_wa_audio_desc),
                    checked = vm.settings.hideWhatsAppAudio
                ) { value ->
                    vm.onHideWhatsAppChanged(value)
                    onScan()
                }

                ListDivider(hasArt = false)

                SettingsEntryRow(
                    title = stringResource(R.string.set_scr_smart_limit),
                    description = stringResource(R.string.set_scr_smart_limit_desc),
                    value = { vm.settings.smartLimitInput },
                    onValueChange = vm::onSmartLimitChanged,
                    onCleared = vm::onSmartLimitCleared,
                    type = SettingsEntryType.NUMBER
                )

                ListDivider(hasArt = false)

                SettingsEntryRow(
                    title = stringResource(R.string.set_scr_art_limit),
                    description = stringResource(R.string.set_scr_art_limit_desc),
                    value = { vm.settings.maxArtItemsInput },
                    onValueChange = vm::onMaxArtChanged,
                    onCleared = vm::onMaxArtCleared,
                    type = SettingsEntryType.NUMBER
                )

                ListDivider(hasArt = false)

                SettingsActionRow(
                    title = stringResource(R.string.set_scr_tab_order),
                    onClick = onTabOrder
                ) {
                    var text = ""
                    vm.settings.tabs.filter { it.visible }.forEach {
                        val tabType = TabType.valueOf(it.tab)
                        text += "${stringResource(tabType.labelRes())}, "
                    }
                    text = text.removeSuffix(", ")
                    Text(
                        text = text,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        softWrap = true
                    )
                }

                ListDivider(hasArt = false)

                SettingsToggleRow(
                    title = stringResource(R.string.set_scr_play_full),
                    description = stringResource(R.string.set_scr_play_full_desc),
                    checked = vm.settings.playFull
                ) {
                    vm.onPlayFullChanged(it)
                }

                ListDivider(hasArt = false)

                SettingsActionButtonRow(
                    title = stringResource(R.string.set_scr_filter),
                    onRowClick = onFilter,
                    onButtonClick = onViewFilter
                ) {
                    DescriptionText(
                        description = stringResource(R.string.set_scr_filter_desc)
                    )
                }
            }

            SettingsGroup(title = stringResource(R.string.set_scr_customization), initiallyExpanded = false) {
                SettingsDropdownRow(
                    title = stringResource(R.string.set_scr_theme),
                    options = themeOptions(),
                    selected = vm.settings.theme
                ) { vm.onThemeChanged(it as Theme) }

                ListDivider(hasArt = false)

                var realBars by remember(vm.settings.realBars) { mutableStateOf(vm.settings.realBars) }

                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) {
                        realBars = true
                        vm.onRealBarsChanged(true)
                    }
                }

                SettingsToggleRow(
                    title = stringResource(R.string.set_scr_real_bars),
                    description = stringResource(R.string.set_scr_real_bars_desc),
                    checked = realBars
                ) { turningOn ->
                    if (turningOn) {
                        val granted = ContextCompat.checkSelfPermission(
                            context, Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED

                        if (granted) {
                            realBars = true
                            vm.onRealBarsChanged(true)
                        } else {
                            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    } else {
                        realBars = false
                        vm.onRealBarsChanged(false)
                    }
                }

                ListDivider(hasArt = false)

                SettingsActionRow(
                    title = stringResource(R.string.set_scr_artist_separators),
                    onClick = onArtistSeparators
                ) {
                    Text(
                        text = stringResource(R.string.set_scr_artist_separators_desc),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        softWrap = true
                    )
                }
            }

            SettingsGroup(title = stringResource(R.string.tab_orbit), initiallyExpanded = false) {
                SettingsEntryRow(
                    title = stringResource(R.string.set_scr_orbit_name),
                    description = stringResource(R.string.set_scr_orbit_name_desc),
                    value = { vm.orbitDeviceName },
                    onValueChange = vm::onOrbitDeviceNameChanged,
                    type = SettingsEntryType.TEXT
                )
                ListDivider(hasArt = false)
                val sharedQueue by vm.orbitHostSharedQueue.collectAsStateWithLifecycle()
                val connectionState by vm.orbitConnectionState.collectAsStateWithLifecycle()
                SettingsToggleRow(
                    title = stringResource(R.string.set_scr_orbit_queue_mode),
                    description = stringResource(
                        if (sharedQueue) R.string.orbit_shared_queue else R.string.orbit_standalone_queues
                    ),
                    checked = sharedQueue,
                    enabled = !connectionState.locksQueueSetting,
                    onCheckedChange = vm::onOrbitSharedQueueChanged
                )
            }


            SettingsGroup(title = stringResource(R.string.set_scr_app_settings), initiallyExpanded = false) {
                SettingsDropdownRow(
                    title = stringResource(R.string.language),
                    options = vm.langOptions,
                    selected = LocalConfiguration.current.locales[0].language
                ) { vm.onLanguageChange(it as String) }

                if (ytcnvReady) {
                    ListDivider(hasArt = false)

                    SettingsToggleRow(
                        title = stringResource(R.string.set_scr_ytconv_add_songs),
                        description = stringResource(R.string.set_scr_ytconv_add_songs_desc),
                        checked = vm.settings.allowYTCnv
                    ) {
                        vm.onAllowYTCnvChanged(it)
                    }
                }

                ListDivider(hasArt = false)

                SettingsActionRow(
                    title = stringResource(R.string.transfer_title),
                    onClick = openTransfer
                ) { }

                ListDivider(hasArt = false)

                SettingsActionRow(
                    title = stringResource(R.string.set_scr_app_info),
                    onClick = onAppInfo
                ) { }
            }
        }
    }
}

@Composable
fun SettingsGroup(
    title: String,
    initiallyExpanded: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    painterResource(if (expanded) R.drawable.expand_less else R.drawable.expand_more),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column(
                    modifier = Modifier.padding(4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    content()
                }
            }
        }
    }
}

@Composable
fun DescriptionText(
    description: String?
) {
    if (description != null) {
        Text(
            description,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
fun SettingsToggleRow(
    title: String,
    description: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title,
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f)
            )
            Switch(
                modifier = Modifier.height(10.dp).scale(0.7f),
                checked = checked,
                enabled = enabled,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.background,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            )
        }
        DescriptionText(description)
    }
}

@Composable
fun SettingsDropdownRow(
    title: String,
    description: String? = null,
    options: Map<out Any, String>,
    selected: Any,
    onSelectChange: (Any) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current

    val minDropdownWidth = remember(options) {
        val maxPx = options.values.maxOfOrNull { text ->
            textMeasurer.measure(text, TextStyle(fontSize = 16.sp)).size.width
        } ?: 0
        with(density) { maxPx.toDp() + 32.dp }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title,
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f)
            )

            ExposedDropdownMenuBox(
                expanded = expanded,
                onExpandedChange = { expanded = !expanded }
            ) {
                Row(
                    modifier = Modifier
                        .menuAnchor(
                            ExposedDropdownMenuAnchorType.PrimaryNotEditable,
                            enabled = true
                        )
                        .wrapContentWidth()
                        .border(
                            width = 2.dp,
                            color = if (expanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(4.dp)
                        )
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = options.entries.find { it.key == selected }?.value ?: selected.toString(),
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )

                    Spacer(modifier = Modifier.width(4.dp))

                    Icon(
                        painter = painterResource(if (expanded) R.drawable.expand_less else R.drawable.expand_more),
                        contentDescription = null,
                        tint = if (expanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.height(15.dp)
                    )
                }
                ExposedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    modifier = Modifier
                        .widthIn(min = minDropdownWidth)
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    options.forEach { [backendValue, displayLabel] ->
                        DropdownMenuItem(
                            text = { Text(displayLabel, color = MaterialTheme.colorScheme.onSecondaryContainer) },
                            onClick = {
                                onSelectChange(backendValue)
                                expanded = false
                            }
                        )
                    }
                }
            }
        }
        DescriptionText(description)
    }
}

@Composable
fun SettingsActionRow(
    title: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        Text(
            text = title,
            fontSize = 15.sp,
            color = MaterialTheme.colorScheme.onSecondaryContainer
        )
        Spacer(modifier = Modifier.height(4.dp))
        content()
    }
}

@Composable
fun SettingsActionButtonRow(
    title: String,
    onRowClick: () -> Unit,
    onButtonClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onRowClick)
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onButtonClick,
                shape = RoundedCornerShape(0.dp)
            ) {
                Icon(
                    painterResource(R.drawable.eye), "View filtered songs",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(38.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        content()
    }
}

@Composable
fun SettingsEntryRow(
    title: String,
    description: String? = null,
    value: () -> String,
    onValueChange: (String) -> Unit,
    onCleared: (() -> Unit)? = null,
    type: SettingsEntryType = SettingsEntryType.TEXT
) {
    var focused by remember { mutableStateOf(false) }
    val fieldState = remember { TextFieldState(value()) }
    val readValue by rememberUpdatedState(value)
    val updateValue by rememberUpdatedState(onValueChange)
    LaunchedEffect(fieldState) {
        var lastStoredValue = readValue()
        snapshotFlow { readValue() to fieldState.text.toString() }.collect { [stored, edited] ->
            if (stored == lastStoredValue && edited != stored) {
                updateValue(edited)
            }
            lastStoredValue = readValue()
            if (fieldState.text.toString() != lastStoredValue) {
                fieldState.setTextAndPlaceCursorAtEnd(lastStoredValue)
            }
        }
    }

    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val fieldText = fieldState.text.toString()

    val fieldWidth = remember(fieldText, textMeasurer, density) {
        val textPx = textMeasurer.measure(
            text = fieldText.ifEmpty { "0" },
            style = TextStyle(fontSize = 16.sp)
        ).size.width
        with(density) { (textPx.toDp() + 24.dp).coerceIn(48.dp, 140.dp) }
    }

    val indicatorColor = if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title,
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f)
            )

            Spacer(modifier = Modifier.width(12.dp))

            BasicTextField(
                state = fieldState,
                inputTransformation = if (type == SettingsEntryType.NUMBER) {
                    InputTransformation {
                        if (asCharSequence().any { !it.isDigit() }) revertAllChanges()
                    }
                } else null,
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = TextStyle(
                    fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (type == SettingsEntryType.NUMBER) KeyboardType.Number else KeyboardType.Text
                ),
                modifier = Modifier
                    .width(fieldWidth)
                    .onFocusChanged { state ->
                        if (onCleared != null && focused && !state.isFocused && fieldState.text.isEmpty()) {
                            onCleared()
                            val restored = readValue()
                            if (restored.isNotEmpty()) fieldState.setTextAndPlaceCursorAtEnd(restored)
                        }
                        focused = state.isFocused
                    }
                    .padding(bottom = 4.dp)
                    .drawBehind {
                        val strokeWidth = if (focused) 2.dp.toPx() else 1.dp.toPx()
                        drawLine(
                            color = indicatorColor,
                            start = Offset(0f, size.height),
                            end = Offset(size.width, size.height),
                            strokeWidth = strokeWidth
                        )
                    }
            )
        }
        DescriptionText(description)
    }
}
