package dev.pgaxis.musicaxs.templates

import android.annotation.SuppressLint
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import dev.pgaxis.musicaxs.CurrentSong
import dev.pgaxis.musicaxs.PlayerBarDefaults
import dev.pgaxis.musicaxs.R
import dev.pgaxis.musicaxs.models.MorphingAlbumArt
import dev.pgaxis.musicaxs.models.QueueItemSource
import dev.pgaxis.musicaxs.services.MusicService
import dev.pgaxis.musicaxs.settings.FavouritesSave
import dev.pgaxis.musicaxs.side_pages.QueueScreen
import dev.pgaxis.musicaxs.side_pages.SongControlScreen
import dev.pgaxis.musicaxs.side_pages.toTimestamp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

enum class PlayerState { Collapsed, Expanded }
enum class QueuePanelState { Hidden, Visible }

@Suppress("DEPRECATION")
private fun newPlayerState(initial: PlayerState, density: Density) =
    AnchoredDraggableState(
        initialValue = initial,
        positionalThreshold = { it * 0.4f },
        velocityThreshold = { with(density) { 125.dp.toPx() } },
        snapAnimationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy),
        decayAnimationSpec = exponentialDecay()
    )

@Suppress("DEPRECATION")
private fun newQueueState(initial: QueuePanelState, density: Density) =
    AnchoredDraggableState(
        initialValue = initial,
        positionalThreshold = { it * 0.4f },
        velocityThreshold = { with(density) { 125.dp.toPx() } },
        snapAnimationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy),
        decayAnimationSpec = exponentialDecay()
    )

@SuppressLint("FrequentlyChangingValue")
@OptIn(UnstableApi::class)
@Composable
fun ExpandablePlayer(
    currentSong: CurrentSong,
    bgColor: Color,
    txtColor: Color,
    onBgColorChange: (Color) -> Unit,
    onTxtColorChange: (Color) -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onSeeDetail: (uri: String) -> Unit,
    vm: ExpandablePlayerViewModel = viewModel()
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val isPlaying by MusicService.isPlayingState.collectAsStateWithLifecycle()
    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val orbitGuest by vm.orbitGuest.collectAsStateWithLifecycle()
    val positionMs by vm.positionMs.collectAsStateWithLifecycle()
    val durationMs by vm.durationMs.collectAsStateWithLifecycle()
    val favourites = remember { FavouritesSave.getInstance(context) }

    val barHeightPx = with(density) { PlayerBarDefaults.Height.toPx() }
    val vMarginPx = with(density) { PlayerBarDefaults.VerticalMargin.toPx() }
    var controlsHeightPx by remember { mutableIntStateOf(0) }

    @Suppress("DEPRECATION")
    val playerState = rememberSaveable(
        saver = Saver(
            save = { it.currentValue.name },
            restore = { name -> newPlayerState(PlayerState.valueOf(name), density) }
        )
    ) { newPlayerState(PlayerState.Collapsed, density) }

    @Suppress("DEPRECATION")
    val queuePanelState = rememberSaveable(
        saver = Saver(
            save = { it.currentValue.name },
            restore = { name -> newQueueState(QueuePanelState.valueOf(name), density) }
        )
    ) { newQueueState(QueuePanelState.Hidden, density) }

    BackHandler(enabled = queuePanelState.currentValue == QueuePanelState.Visible) {
        scope.launch { queuePanelState.animateTo(QueuePanelState.Hidden) }
    }

    BackHandler(enabled = playerState.currentValue == PlayerState.Expanded
            && queuePanelState.currentValue == QueuePanelState.Hidden) {
        scope.launch { playerState.animateTo(PlayerState.Collapsed) }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val fullHeightPx = with(density) { maxHeight.toPx() }
        val fullWidthPx = with(density) { maxWidth.toPx() }
        val collapsedOffset = fullHeightPx - barHeightPx - vMarginPx * 2

        SideEffect {
            playerState.updateAnchors(DraggableAnchors {
                PlayerState.Collapsed at collapsedOffset
                PlayerState.Expanded at 0f
            }, playerState.currentValue)
            queuePanelState.updateAnchors(DraggableAnchors {
                QueuePanelState.Hidden at if (isLandscape) -fullWidthPx / 2f else -fullWidthPx
                QueuePanelState.Visible at 0f
            }, queuePanelState.currentValue)
        }

        val rawPlayerOffset = if (playerState.offset.isNaN()) collapsedOffset else playerState.offset
        val progress = (1f - rawPlayerOffset / collapsedOffset).coerceIn(0f, 1f)

        var queueMounted by remember { mutableStateOf(false) }
        LaunchedEffect(progress >= 1f) {
            if (progress >= 1f) {
                delay(500.milliseconds)
                queueMounted = true
            } else {
                queueMounted = false
            }
        }

        val rawQueueOffset = if (queuePanelState.offset.isNaN()) -fullWidthPx else queuePanelState.offset

        val hPad = with(density) { lerp(10.dp.toPx(), 0f, progress).toDp() }
        val vPad = with(density) { lerp(vMarginPx, 0f, progress).toDp() }
        val corner = with(density) { lerp(barHeightPx / 2f, 0f, progress).toDp() }

        val expandedBg = MaterialTheme.colorScheme.background
        val animatedBg = Color(
            red = lerp(bgColor.red, expandedBg.red, progress),
            green = lerp(bgColor.green, expandedBg.green, progress),
            blue = lerp(bgColor.blue, expandedBg.blue, progress),
            alpha = 1f
        )

        val imageCollapsedSizePx = with(density) { 44.dp.toPx() }
        val imageExpandedSizePx = with(density) {
            if (isLandscape) minOf(
                (maxHeight * 0.55f).toPx(),
                (maxWidth / 2 - 80.dp).toPx()
            ) else (maxWidth - 100.dp).toPx()
        }
        val imageSizePx = lerp(imageCollapsedSizePx, imageExpandedSizePx, progress)

        val collapsedXPx = with(density) { 10.dp.toPx() }
        val collapsedYPx = (barHeightPx - imageCollapsedSizePx) / 2f
        val expandedXPx = if (isLandscape)
            (fullWidthPx / 2f - imageExpandedSizePx) / 2f
        else
            (fullWidthPx - imageExpandedSizePx) / 2f
        val expandedYPx = with(density) {
            if (isLandscape) (maxHeight.toPx() - imageExpandedSizePx) / 3f
            else 71.dp.toPx()
        }

        val imageX = with(density) { lerp(collapsedXPx, expandedXPx, progress).toDp() }
        val imageY = with(density) { lerp(collapsedYPx, expandedYPx, progress).toDp() }
        val imageCorner = with(density) { lerp(imageCollapsedSizePx / 2f, 50.dp.toPx(), progress).toDp() }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(0, rawPlayerOffset.roundToInt()) }
                .height(with(density) { (fullHeightPx - rawPlayerOffset).toDp() })
                .anchoredDraggable(
                    playerState,
                    Orientation.Vertical,
                    enabled = queuePanelState.currentValue == QueuePanelState.Hidden
                )
                .clickable(
                    enabled = playerState.currentValue == PlayerState.Collapsed,
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() }
                ) { scope.launch { playerState.animateTo(PlayerState.Expanded) } }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = hPad, vertical = vPad)
                    .clip(RoundedCornerShape(corner))
                    .background(animatedBg)
            ) {
                // --Collapsed bar
                if (progress < 0.9f) {
                    val barAlpha = (1f - progress * 2f).coerceIn(0f, 1f)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(PlayerBarDefaults.Height)
                            .alpha(barAlpha)
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Spacer(modifier = Modifier.size(44.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = currentSong.title,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                maxLines = 1,
                                modifier = Modifier.basicMarquee(),
                                color = txtColor
                            )
                            Text(
                                text = currentSong.artist,
                                fontSize = 14.sp,
                                maxLines = 1,
                                color = txtColor
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = onPrevious, modifier = Modifier.size(35.dp)) {
                                Icon(
                                    painter = painterResource(R.drawable.prev),
                                    contentDescription = "Previous",
                                    modifier = Modifier.padding(8.dp),
                                    tint = txtColor
                                )
                            }
                            IconButton(onClick = onPlayPause, modifier = Modifier.size(35.dp)) {
                                Icon(
                                    painter = painterResource(if (isPlaying) R.drawable.pause else R.drawable.play),
                                    contentDescription = "Play/Pause",
                                    modifier = Modifier.padding(8.dp),
                                    tint = txtColor
                                )
                            }
                            IconButton(onClick = onNext, modifier = Modifier.size(35.dp)) {
                                Icon(
                                    painter = painterResource(R.drawable.next),
                                    contentDescription = "Next",
                                    modifier = Modifier.padding(8.dp),
                                    tint = txtColor
                                )
                            }
                        }
                    }
                }

                //-- Expanded screen
                val expandedAlpha = ((progress - 0.3f) / 0.7f).coerceIn(0f, 1f)
                if (progress > 0.01f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(expandedAlpha)
                    ) {
                        SongControlScreen(
                            currentSong = currentSong,
                            artSizeDp = with(density) { imageExpandedSizePx.toDp() },
                            onSeeDetail = onSeeDetail,
                            onCollapse = { scope.launch { playerState.animateTo(PlayerState.Collapsed) } }
                        )
                    }
                }

                // -- Morphing image
                MorphingAlbumArt(
                    songUri = currentSong.songUri,
                    sizeDp = with(density) { imageSizePx.toDp() },
                    offsetX = imageX,
                    offsetY = imageY,
                    cornerDp = imageCorner,
                    fetchSizePx = imageExpandedSizePx.roundToInt(),
                    onBgColorChange = onBgColorChange,
                    onTxtColorChange = onTxtColorChange
                )

                // -- Queue panel
                if (queueMounted) {
                    val queueWidthDp = if (isLandscape) with(density) { (fullWidthPx / 2f).toDp() }
                    else with(density) { fullWidthPx.toDp() }
                    val gradientHeightDp = 24.dp
                    val gradientHeightPx = with(density) { gradientHeightDp.toPx() }
                    val queueBottomPaddingPx = if (isLandscape) 0f
                    else controlsHeightPx + gradientHeightPx

                    Box(
                        modifier = Modifier
                            .width(queueWidthDp)
                            .then(
                                if (isLandscape) Modifier.fillMaxHeight()
                                else Modifier.padding(bottom = with(density) { queueBottomPaddingPx.toDp() })
                            )
                            .offset { IntOffset(rawQueueOffset.roundToInt(), 0) }
                            .anchoredDraggable(queuePanelState, Orientation.Horizontal)
                            .background(MaterialTheme.colorScheme.background)
                    ) {
                        QueueScreen(
                            onBack = { scope.launch { queuePanelState.animateTo(QueuePanelState.Hidden) } },
                            onSeeDetail = onSeeDetail
                        )

                        // -- Gradient strip (portrait only)
                        if (!isLandscape) {
                            val bgColor = MaterialTheme.colorScheme.background
                            val transparent = Color(
                                red = bgColor.red,
                                green = bgColor.green,
                                blue = bgColor.blue,
                                alpha = 0f
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(gradientHeightDp)
                                    .align(Alignment.BottomCenter)
                                    .background(
                                        brush = Brush.verticalGradient(
                                            colors = listOf(transparent, bgColor)
                                        )
                                    )
                            )
                        }
                    }
                }

                if (progress > 0.01f) {
                    // -- Controls overlay (pinned to bottom, always on top)
                    Column(
                        modifier = Modifier
                            .then(
                                if (isLandscape) Modifier
                                    .align(Alignment.BottomEnd)
                                    .fillMaxHeight()
                                    .padding(top = 50.dp) //header spacing
                                    .width(with(density) { (fullWidthPx / 2f).toDp() })
                                else Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                            )
                            .onSizeChanged { controlsHeightPx = it.height }
                            .background(animatedBg.copy(alpha = expandedAlpha))
                            .alpha(expandedAlpha)
                            .padding(15.dp)
                    ) {
                        // -- Secondary controls
                        Row(modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { scope.launch { queuePanelState.animateTo(
                                    when (queuePanelState.currentValue) {
                                        QueuePanelState.Hidden -> QueuePanelState.Visible
                                        QueuePanelState.Visible -> QueuePanelState.Hidden
                                    }
                                ) } },
                                shape = RoundedCornerShape(0.dp)
                            ) {
                                Icon(painterResource(R.drawable.queue), "Queue",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(25.dp))
                            }

                            Spacer(Modifier.weight(1f))

                            val isFav = if (currentSong.source == QueueItemSource.LOCAL) favourites.isFavourite(currentSong.songUri!!.toUri()) else null
                            IconButton(
                                onClick = { vm.onLike() },
                                shape = RoundedCornerShape(0.dp),
                                enabled = isFav != null
                            ) {
                                Icon(
                                    painterResource(if (isFav == true) R.drawable.heart_filled else R.drawable.heart_outline),
                                    "Like", tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(25.dp)
                                )
                            }

                            Spacer(Modifier.weight(1f))

                            val isShuffled by remember { derivedStateOf { MusicService.isShuffled } }
                            IconButton(onClick = { MusicService.toggleShuffle(context) },
                                shape = RoundedCornerShape(0.dp)) {
                                Icon(
                                    painter = painterResource(R.drawable.shuffle),
                                    contentDescription = "Shuffle",
                                    tint = if (isShuffled) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                                    modifier = Modifier.size(25.dp)
                                )
                            }

                            Spacer(Modifier.weight(1f))

                            IconButton(onClick = { vm.changePlayType() },
                                shape = RoundedCornerShape(0.dp)) {
                                Icon(
                                    painterResource(when (uiState) {
                                        PlayType.Repeat -> R.drawable.repeat
                                        PlayType.RepeatOnce -> R.drawable.repeat_once
                                        PlayType.Continue -> R.drawable.continue_play
                                    }),
                                    "RepeatType", tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(25.dp)
                                )
                            }
                        }

                        Spacer(modifier = if (isLandscape) Modifier.weight(1f) else Modifier.height(15.dp))

                        // -- Progress bar
                        Row(modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (durationMs > 0 || positionMs > 0) positionMs.toTimestamp() else "-:--",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.primary
                            )
                            val seekSliderState = remember { SliderState() }
                            seekSliderState.value =
                                if (durationMs > 0) positionMs / durationMs.toFloat() else 0f
                            Slider(
                                state = seekSliderState,
                                enabled = !orbitGuest,
                                onValueChange = { vm.onScrub((it * durationMs).toLong()) },
                                onValueChangeFinished = { vm.onScrubStop() },
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 8.dp),
                                thumb = {
                                    Box(Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary))
                                },
                                track = { sliderState ->
                                    SliderDefaults.Track(
                                        sliderState = sliderState,
                                        modifier = Modifier.height(4.dp),
                                        thumbTrackGapSize = 0.dp,
                                        colors = SliderDefaults.colors(
                                            activeTrackColor = MaterialTheme.colorScheme.primary,
                                            inactiveTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
                                        )
                                    )
                                }
                            )
                            Text(
                                text = if (durationMs > 0) durationMs.toTimestamp() else "-:--",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.primary
                            )
                        }

                        Spacer(modifier = if (isLandscape) Modifier.weight(1f) else Modifier.height(15.dp))

                        // -- Playback controls
                        Row(modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { onPrevious(); vm.setTime() }) {
                                Icon(painterResource(R.drawable.prev), "Previous",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(28.dp))
                            }
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { vm.seekBack10() }, enabled = !orbitGuest) {
                                Icon(painterResource(R.drawable.rewind), "-10s",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(28.dp))
                            }
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = onPlayPause, modifier = Modifier.size(56.dp)) {
                                Icon(
                                    painterResource(if (isPlaying) R.drawable.pause else R.drawable.play),
                                    if (isPlaying) "Pause" else "Play",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(36.dp)
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { vm.seekForward10() }, enabled = !orbitGuest) {
                                Icon(painterResource(R.drawable.forward), "+10s",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(28.dp))
                            }
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { onNext(); vm.setTime() }) {
                                Icon(painterResource(R.drawable.next), "Next",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(28.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
