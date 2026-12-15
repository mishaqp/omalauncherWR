package dev.omalauncher.ui.home

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.keyStepped
import dev.omalauncher.widgets.runtime.Media
import dev.omalauncher.widgets.runtime.MusicAction
import dev.omalauncher.widgets.runtime.MusicPlayback
import dev.omalauncher.widgets.runtime.WindowMusic
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

@Composable
internal fun HyprMusic(
    runtime: Runtime,
    state: LauncherState,
    id: String,
    active: Boolean,
    focused: Boolean,
    modifier: Modifier,
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        if (!active) return@Box
        val media = runtime.widgets.media
        val scope = rememberCoroutineScope()
        var player by remember(media, id) { mutableStateOf<WindowMusic?>(null) }
        LifecycleResumeEffect(media, id) {
            val watcher = scope.launch {
                media.windowMusic().catch { emit(WindowMusic.Idle) }.collect { player = it }
            }
            onPauseOrDispose {
                watcher.cancel()
                player = null
            }
        }
        when (val current = player) {
            null -> Unit
            WindowMusic.Denied -> MusicNotice(media, denied = true)
            WindowMusic.Idle -> MusicNotice(media, denied = false)
            is WindowMusic.Track -> key(current.token, current.identity) {
                MusicPlayer(current) { action, position ->
                    scope.launch { media.windowCommand(current, action, position) }
                }
            }
        }
    }
}

@Composable
private fun MusicNotice(media: Media, denied: Boolean) {
    val ink = LocalWindowInk.current
    var unavailable by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.widthIn(max = 300.dp).fillMaxSize()) {
        val tight = maxWidth < 125.dp * LocalDensity.current.fontScale
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(if (tight) 4.dp else 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        ) {
            BasicText(
                stringResource(if (denied) R.string.music_access else R.string.music_empty),
                Modifier.testTag(if (denied) "music_permission" else "music_empty"),
                style = TextStyle(
                    color = ink.muted, fontFamily = FontFamily.SansSerif,
                    fontSize = if (tight) 12.sp else 14.sp, lineHeight = if (tight) 16.sp else 19.sp,
                    textAlign = TextAlign.Center, hyphens = Hyphens.Auto,
                ),
            )
            if (denied) {
                Box(
                    Modifier.testTag("music_access").clickable(role = Role.Button) {
                        unavailable = runCatching { media.openAccessSettings() }.isFailure
                    }.heightIn(min = 48.dp).padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        stringResource(if (unavailable) R.string.music_no_settings else R.string.activity_settings),
                        style = TextStyle(
                            color = ink.accent, fontFamily = FontFamily.SansSerif,
                            fontSize = if (tight) 13.sp else 15.sp, textAlign = TextAlign.Center,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun MusicPlayer(track: WindowMusic.Track, send: (MusicAction, Long) -> Unit) {
    val ink = LocalWindowInk.current
    BoxWithConstraints(Modifier.widthIn(max = 448.dp).fillMaxSize()) {
        val compact = maxHeight < 306.dp
        val gap = if (compact) 5.dp else ((maxHeight + 40.dp) * 0.035f).coerceIn(8.dp, 20.dp)
        val artSize = minOf(
            maxWidth * (if (compact) 0.60f else 0.68f),
            (maxHeight + 40.dp) * (if (compact) 0.27f else 0.32f),
            210.dp,
            maxHeight - 120.dp - gap * 3 - with(LocalDensity.current) { 45.sp.toDp() },
        )
        val cover = track.cover?.takeUnless { it.isRecycled || artSize < 48.dp || maxHeight < 246.dp }
        val titleSize = (maxWidth.value * 0.09f).coerceIn(15f, 19f)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically),
        ) {
            if (cover != null) {
                Image(
                    remember(cover) { cover.asImageBitmap() }, contentDescription = null,
                    modifier = Modifier.size(artSize).clip(RoundedCornerShape(6.dp)),
                )
            }
            Column(Modifier.fillMaxWidth(0.85f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                BasicText(
                    track.title, Modifier.testTag("music_title"), maxLines = if (cover == null) 3 else 2, overflow = TextOverflow.Ellipsis,
                    style = TextStyle(
                        color = ink.text, fontFamily = FontFamily.SansSerif, fontSize = titleSize.sp,
                        lineHeight = (titleSize * 1.32f).sp, letterSpacing = (-0.3).sp,
                    ),
                )
                if (track.artist != null) {
                    BasicText(
                        track.artist, maxLines = if (cover == null) 2 else 1, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = ink.muted, fontFamily = FontFamily.SansSerif, fontSize = 13.sp, lineHeight = 17.sp),
                    )
                }
            }
            val playback = track.playback
            if (playback != null) {
                LeftToRight {
                    if (playback.position >= 0) {
                        key(playback.duration) {
                            MusicProgress(playback) { send(MusicAction.Seek, it) }
                        }
                    }
                    val controls = MusicButton.entries.filter { playback.supports(it.action) }
                    if (controls.isNotEmpty()) {
                        Row(Modifier.widthIn(max = (controls.size * 50).dp).fillMaxWidth()) {
                            controls.forEach { button ->
                                val label = stringResource(button.description)
                                Box(
                                    Modifier.weight(1f).height(48.dp).testTag(button.tag)
                                        .semantics { contentDescription = label }
                                        .clickable(role = Role.Button) { send(button.action, 0) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val shape = remember(button) { PathParser().parsePathString(button.path).toPath() }
                                    Canvas(Modifier.size(if (button.primary) 24.dp else 17.dp)) {
                                        scale(size.width / 24f, pivot = Offset.Zero) {
                                            drawPath(shape, if (button.primary) ink.accent else ink.text)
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
}

private enum class MusicButton(
    val action: MusicAction,
    val description: Int,
    val tag: String,
    val path: String,
    val primary: Boolean = false,
) {
    Previous(MusicAction.Previous, R.string.music_previous, "music_previous", "M5 4H8V11L20 4V20L8 13V20H5Z"),
    Play(MusicAction.Play, R.string.music_play, "music_play", "M7 3L21 12L7 21Z", true),
    Pause(MusicAction.Pause, R.string.music_pause, "music_pause", "M5 4H10V20H5ZM14 4H19V20H14Z", true),
    Next(MusicAction.Next, R.string.music_next, "music_next", "M19 4H16V11L4 4V20L16 13V20H19Z"),
}

@Composable
private fun MusicProgress(playback: MusicPlayback, seek: (Long) -> Unit) {
    val ink = LocalWindowInk.current
    val change by rememberUpdatedState(seek)
    val duration = playback.duration
    val adjustable = playback.supports(MusicAction.Seek)
    var dragged by remember(adjustable) { mutableStateOf<Long?>(null) }
    var now by remember(playback) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(playback) {
        while (playback.playing && playback.speed != 0f) {
            delay(500)
            now = SystemClock.elapsedRealtime()
        }
    }
    val elapsed = dragged ?: playback.positionAt(now) ?: return
    val controls = if (adjustable) {
        fun position(x: Float, width: Int) = ((x / width.coerceAtLeast(1)).coerceIn(0f, 1f).toDouble() * duration).toLong()
        Modifier.keyStepped(vertical = false) { by, fine ->
            change((elapsed + by * if (fine) 1000 else 5000).coerceIn(0L, duration))
            true
        }.pointerInput(duration) {
            detectTapGestures { change(position(it.x, size.width)) }
        }.pointerInput(duration) {
            detectHorizontalDragGestures(
                onDragCancel = { dragged = null },
                onDragEnd = {
                    dragged?.let(change)
                    dragged = null
                },
            ) { point, _ ->
                point.consume()
                dragged = position(point.position.x, size.width)
            }
        }
    } else Modifier
    val label = stringResource(R.string.music_seek)
    Column(
        Modifier.fillMaxWidth(0.85f).heightIn(min = 48.dp).testTag("music_seek").semantics(mergeDescendants = true) {
            contentDescription = label
            if (duration > 0) progressBarRangeInfo = ProgressBarRangeInfo(elapsed.toFloat(), 0f..duration.toFloat())
            if (adjustable) {
                setProgress {
                    if (!it.isFinite()) return@setProgress false
                    change(it.toLong().coerceIn(0L, duration))
                    true
                }
            }
        }.then(controls),
        verticalArrangement = Arrangement.Center,
    ) {
        if (duration > 0) {
            Canvas(Modifier.fillMaxWidth().height(18.dp)) {
                val thumb = Offset(size.width * (elapsed.toFloat() / duration), center.y)
                drawLine(ink.text.copy(alpha = 0.20f), Offset(0f, center.y), Offset(size.width, center.y), 2.dp.toPx())
                drawLine(ink.accent, Offset(0f, center.y), thumb, 2.dp.toPx())
                if (adjustable) drawCircle(ink.accent, 3.5.dp.toPx(), thumb)
            }
        }
        val style = TextStyle(color = ink.muted, fontFamily = FontFamily.Monospace)
        val timeSize = remember { TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 11.sp) }
        Row(Modifier.fillMaxWidth()) {
            BasicText(musicTime(elapsed), Modifier.weight(1f), style = style, maxLines = 1, autoSize = timeSize)
            if (duration > 0) {
                BasicText(
                    musicTime(duration), Modifier.weight(1f), style = style.copy(textAlign = TextAlign.End),
                    maxLines = 1, autoSize = timeSize,
                )
            }
        }
    }
}

internal fun musicTime(position: Long): String {
    val seconds = position.coerceAtLeast(0L) / 1000
    fun two(value: Long) = value.toString().padStart(2, '0')
    val prefix = if (seconds >= 3600) "${seconds / 3600}:${two(seconds / 60 % 60)}" else (seconds / 60).toString()
    return "$prefix:${two(seconds % 60)}"
}
