package dev.pgaxis.musicaxs.side_pages

import android.content.res.Configuration
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.pgaxis.musicaxs.R
import dev.pgaxis.musicaxs.models.AlwaysCrossfade
import dev.pgaxis.musicaxs.models.Order
import dev.pgaxis.musicaxs.models.Song
import dev.pgaxis.musicaxs.services.MusicService
import dev.pgaxis.musicaxs.services.PlaylistToQueue
import dev.pgaxis.musicaxs.settings.FavouritedPlaylistsSave
import dev.pgaxis.musicaxs.settings.PlayCountTracker
import dev.pgaxis.musicaxs.templates.AddToSheet
import dev.pgaxis.musicaxs.templates.ListDivider
import dev.pgaxis.musicaxs.templates.SideScreenHeader
import dev.pgaxis.musicaxs.templates.SongRow
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

data class KeyedSong(val key: Long, val song: Song)

private val ART_FULL_SIZE = 150.dp
private val ART_TITLE_SPACING = 16.dp
private val HEADER_VERTICAL_PADDING = 8.dp

@OptIn(UnstableApi::class)
@Composable
fun PlaylistDetailScreen(
    playlistId: Long,
    onBack: () -> Unit,
    onSeeDetail: (uri: String) -> Unit,
    vm: PlaylistsDetailViewModel = viewModel()
) {
    val context = LocalContext.current
    var selectedSong by remember { mutableStateOf<Song?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current

    val uiState by vm.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(playlistId) {
        vm.initPlaylist(playlistId)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    vm.initPlaylist(playlistId)
                }

                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    when (val state = uiState) {
        is DetailUiState.Loading -> {
            Box(Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }

        is DetailUiState.Ready -> {
            var songs by remember {
                mutableStateOf(state.songs.mapIndexed { i, s -> KeyedSong(i.toLong(), s) })
            }
            LaunchedEffect(state.songs.size, state.order) {
                songs = state.songs.mapIndexed { i, s -> KeyedSong(i.toLong(), s) }
            }
            val listState = rememberLazyListState()
            val reorderState = rememberReorderableLazyListState(listState) { from, to ->
                songs = songs.toMutableList().apply { add(to.index, removeAt(from.index)) }
                PlaylistToQueue(context).reorderIfCurrent(playlistId, songs.map { it.song })
            }

            val density = LocalDensity.current
            // Range (in px) the art (and with it, the whole header) collapses over.
            val headerCollapseRangePx = with(density) { ART_FULL_SIZE.toPx() }
            var imageOffsetPx by rememberSaveable { mutableFloatStateOf(0f) }

            val nestedScrollConnection = remember(headerCollapseRangePx) {
                object : NestedScrollConnection {
                    private var listScrolledThisGesture = false

                    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                        if (available.y >= 0f) return Offset.Zero
                        val newOffset = (imageOffsetPx + available.y).coerceIn(-headerCollapseRangePx, 0f)
                        val consumed = newOffset - imageOffsetPx
                        imageOffsetPx = newOffset
                        return Offset(0f, consumed)
                    }

                    override fun onPostScroll(
                        consumed: Offset,
                        available: Offset,
                        source: NestedScrollSource
                    ): Offset {
                        if (available.y <= 0f && consumed.y <= 0f) return Offset.Zero

                        if (consumed.y > 0f) listScrolledThisGesture = true

                        if (source != NestedScrollSource.UserInput || listScrolledThisGesture) {
                            return Offset.Zero
                        }

                        val newOffset = (imageOffsetPx + available.y).coerceIn(-headerCollapseRangePx, 0f)
                        val used = newOffset - imageOffsetPx
                        imageOffsetPx = newOffset
                        return Offset(0f, used)
                    }

                    override suspend fun onPreFling(available: Velocity): Velocity {
                        listScrolledThisGesture = false
                        return Velocity.Zero
                    }
                }
            }

            // 0f = fully expanded header, 1f = fully collapsed header.
            val scrollFraction by remember {
                derivedStateOf { (-imageOffsetPx / headerCollapseRangePx).coerceIn(0f, 1f) }
            }

            val favPlaylists = remember { FavouritedPlaylistsSave.getInstance(context) }
            var isFavourited by remember { mutableStateOf(favPlaylists.isFavourited(playlistId)) }

            val tracker = remember { PlayCountTracker.getInstance(context) }

            val configuration = LocalConfiguration.current
            val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .windowInsetsPadding(WindowInsets.systemBars),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                SideScreenHeader(
                    onBack = onBack
                ) {
                    Spacer(Modifier.weight(1f))

                    when (playlistId) {
                        0L, 1L, 2L, 3L, 4L -> { }
                        else -> {
                            IconButton(onClick = {
                                favPlaylists.toggle(playlistId)
                                isFavourited = !isFavourited
                            }, shape = RoundedCornerShape(0.dp)) {
                                Icon(
                                    painterResource(if (isFavourited) R.drawable.heart_filled else R.drawable.heart_outline),
                                    "Favourite playlist",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }
                    IconButton(onClick = {
                        if (state.songs.isNotEmpty()) MusicService.playShuffled(context, state.songs, playlistId)
                    }, shape = RoundedCornerShape(0.dp)) {
                        Icon(painterResource(R.drawable.shuffle), "Play shuffled",
                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                    }
                    IconButton(onClick = {
                        if (state.songs.isNotEmpty()) MusicService.playNormal(context, state.songs, playlistId)
                    }, shape = RoundedCornerShape(0.dp)) {
                        Icon(painterResource(R.drawable.play), "Play all",
                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                    }
                }

                if (state.songs.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.pls_det_no_found))
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .nestedScroll(nestedScrollConnection)
                    ) {
                        val isOfficialPlaylist = remember { playlistId in longArrayOf(1L, 2L, 3L, 4L) }

                        PlaylistHeader(
                            song = state.songs.first(),
                            name = state.name,
                            trackCount = state.songs.size,
                            isLandscape = isLandscape,
                            scrollFraction = scrollFraction
                        )

                        Surface(
                            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            Column(
                                Modifier.fillMaxSize()
                            ) {
                                if (!isOfficialPlaylist) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp)
                                    ) {
                                        var menuExpanded by remember { mutableStateOf(false) }

                                        Row(
                                            modifier = Modifier
                                                .clickable { menuExpanded = true },
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Start,
                                        ) {
                                            Icon(
                                                painter = painterResource(R.drawable.order),
                                                contentDescription = "Order options",
                                                modifier = Modifier.size(25.dp),
                                                tint = MaterialTheme.colorScheme.primary
                                            )

                                            Spacer(modifier = Modifier.width(5.dp))

                                            Text(
                                                text = stringResource(
                                                    when (state.order) {
                                                        Order.CUSTOM -> R.string.pls_det_custom_ord
                                                        Order.ALPHABETICAL -> R.string.pls_det_alph
                                                        Order.ALPHABETICAL_R -> R.string.pls_det_alph_r
                                                        Order.DATE_ADD -> R.string.pls_det_date
                                                        Order.DATE_ADD_R -> R.string.pls_det_date_r
                                                    }
                                                ),
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = menuExpanded,
                                            onDismissRequest = { menuExpanded = false },
                                            modifier = Modifier.background(MaterialTheme.colorScheme.secondary)
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.pls_det_custom_ord), color = MaterialTheme.colorScheme.onSecondaryContainer) },
                                                onClick = {
                                                    menuExpanded = false
                                                    vm.setOrder(playlistId, Order.CUSTOM)
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.pls_det_alph), color = MaterialTheme.colorScheme.onSecondaryContainer) },
                                                onClick = {
                                                    menuExpanded = false
                                                    vm.setOrder(playlistId, Order.ALPHABETICAL)
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.pls_det_alph_r), color = MaterialTheme.colorScheme.onSecondaryContainer) },
                                                onClick = {
                                                    menuExpanded = false
                                                    vm.setOrder(playlistId, Order.ALPHABETICAL_R)
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.pls_det_date), color = MaterialTheme.colorScheme.onSecondaryContainer) },
                                                onClick = {
                                                    menuExpanded = false
                                                    vm.setOrder(playlistId, Order.DATE_ADD)
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.pls_det_date_r), color = MaterialTheme.colorScheme.onSecondaryContainer) },
                                                onClick = {
                                                    menuExpanded = false
                                                    vm.setOrder(playlistId, Order.DATE_ADD_R)
                                                }
                                            )
                                        }
                                    }
                                }
                                LazyColumn(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    state = listState
                                ) {
                                    itemsIndexed(songs, key = { _, keyed -> keyed.key }) { index, keyed ->
                                        ReorderableItem(reorderState, key = keyed.key) { _ ->
                                            Column {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    SongRow(
                                                        song = keyed.song,
                                                        onSeeDetails = onSeeDetail,
                                                        onAddTo = { selectedSong = keyed.song },
                                                        showRemoveFrom = !isOfficialPlaylist && playlistId != 0L,
                                                        showDragHandle = state.order == Order.CUSTOM && !isOfficialPlaylist,
                                                        extraText = if (playlistId == 3L) "${tracker.getCount(keyed.song.uri)}×" else null,
                                                        onRemoveFrom = {
                                                            vm.removeSong(playlistId, index)
                                                            PlaylistToQueue(context).removeIfCurrent(playlistId, keyed.song, index)
                                                        },
                                                        onPlayList = if (vm.settings.playFull) {
                                                            {
                                                                MusicService.playNormal(context = context, songs = state.songs, playlistId = playlistId, index = index)
                                                            }
                                                        } else null,
                                                        dragHandleModifier = Modifier.draggableHandle(
                                                            onDragStopped = {
                                                                vm.moveSong(playlistId, songs.map { it.song })
                                                                MusicService.flushPendingMove()
                                                            }
                                                        )
                                                    )
                                                }

                                                if (index < songs.lastIndex) {
                                                    ListDivider()
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            selectedSong?.let { song ->
                AddToSheet(song = song, onDismiss = { selectedSong = null })
            }
        }
    }
}

@Composable
private fun PlaylistHeader(
    song: Song,
    name: String,
    trackCount: Int,
    isLandscape: Boolean,
    scrollFraction: Float
) {
    val artSize = ART_FULL_SIZE * (1f - scrollFraction)
    val spacing = ART_TITLE_SPACING * (1f - scrollFraction)

    if (isLandscape) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = HEADER_VERTICAL_PADDING),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AlbumArt(song = song, size = artSize)
            if (artSize > 0.dp) Spacer(Modifier.width(spacing))
            PlaylistTitle(name = name, trackCount = trackCount)
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = HEADER_VERTICAL_PADDING),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AlbumArt(song = song, size = artSize)
            if (artSize > 0.dp) Spacer(Modifier.height(spacing))
            PlaylistTitle(name = name, trackCount = trackCount)
        }
    }
}

@Composable
private fun AlbumArt(song: Song, size: Dp) {
    val context = LocalContext.current
    val validAlbumArtUri = song.albumArtUri.takeIf {
        it != Uri.EMPTY && (it?.lastPathSegment?.toLongOrNull() ?: 0L) > 0L
    }
    var useFallbackUri by remember(song.uri) { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .size(size.coerceAtLeast(0.dp))
            .clipToBounds(),
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(if (useFallbackUri) song.uri else validAlbumArtUri)
                .size(200)
                .transitionFactory(AlwaysCrossfade)
                .build(),
            contentDescription = "Album art",
            error = painterResource(R.drawable.default_cover),
            placeholder = painterResource(R.drawable.default_cover),
            fallback = painterResource(R.drawable.default_cover),
            modifier = Modifier
                .size(ART_FULL_SIZE)
                .clip(RoundedCornerShape(15.dp)),
            contentScale = ContentScale.Crop,
            onError = { if (!useFallbackUri) useFallbackUri = true }
        )
    }
}

@Composable
private fun PlaylistTitle(name: String, trackCount: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            name,
            fontWeight = FontWeight.Bold,
            fontSize = 20.sp,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.basicMarquee()
        )
        Text(
            pluralStringResource(R.plurals.track_count, trackCount, trackCount),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}