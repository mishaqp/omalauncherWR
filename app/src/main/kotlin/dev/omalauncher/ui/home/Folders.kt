package dev.omalauncher.ui.home

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.omalauncher.R
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem

@Composable
fun FolderTile(
    folder: Folder,
    icons: List<ImageBitmap?>,
    labels: List<String>,
    focused: Boolean,
    modifier: Modifier,
    onTap: () -> Unit,
    dot: Boolean = false,
) {
    val spoken = folder.name?.let { stringResource(R.string.home_folder_named, it) } ?: stringResource(R.string.home_folder)
    BoxWithConstraints(
        modifier
            .tileFrame(focused)
            .clearAndSetSemantics { contentDescription = spoken }
            .pointerInput(folder.key) { detectTapGestures(onTap = { onTap() }) }
            .iconPadding(),
    ) {
        val (badge, showLabel) = homeIconLayout(full = true)
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        ) {
            val mini = badge * 0.47f
            Column(Modifier.notificationDot(dot), verticalArrangement = Arrangement.spacedBy(badge * 0.06f)) {
                for (row in 0 until 2) {
                    Row(horizontalArrangement = Arrangement.spacedBy(badge * 0.06f)) {
                        for (col in 0 until 2) {
                            val i = row * 2 + col
                            Box(Modifier.size(mini), contentAlignment = Alignment.Center) {
                                labels.getOrNull(i)?.let { label ->
                                    Box(Modifier.iconBacking(mini, Style.HOME_ICONS), contentAlignment = Alignment.Center) {
                                        AppGlyph(label, icons.getOrNull(i), mini)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (showLabel) TileLabel(folder.name.orEmpty())
        }
    }
}

@Composable
private fun AppGlyph(
    label: String,
    icon: ImageBitmap?,
    size: Dp,
) {
    if (icon != null) {
        Image(icon, label, Modifier.size(size), colorFilter = if (LauncherStyle.monochromeIcons) ColorFilter.tint(Palette.accent) else null)
    } else {
        BasicText(initials(label), style = Mono.copy(color = Palette.accent, fontSize = (size.value * 0.45f).sp))
    }
}

internal class FolderView(
    val folder: Folder,
    val geometry: FolderGeometry,
    val pager: PagerState,
    val progress: State<Float>,
    val closing: Boolean,
)

@Composable
internal fun rememberFolderView(
    folderKey: String?,
    skipMotion: Boolean,
    find: (String) -> Folder?,
    geometry: (Folder) -> FolderGeometry,
): FolderView? {
    val progress = remember { Animatable(0f) }
    var retained by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(folderKey, skipMotion) {
        if (folderKey != null) {
            if (retained != folderKey) progress.snapTo(0f)
            retained = folderKey
            if (skipMotion) progress.snapTo(1f) else progress.animateTo(1f, spring(dampingRatio = 0.81f, stiffness = 520f))
        } else if (retained != null) {
            if (skipMotion) progress.snapTo(0f) else progress.animateTo(0f, tween(160))
            retained = null
        }
    }
    val folder = (folderKey ?: retained)?.let(find) ?: return null
    val slots = geometry(folder)
    val pager = key(folder.key) { rememberPagerState { slots.pageCount } }
    return FolderView(folder, slots, pager, progress.asState(), folderKey == null)
}

internal fun Modifier.folderBackdrop(view: FolderView?, reducedMotion: Boolean): Modifier {
    if (view == null || reducedMotion || Build.VERSION.SDK_INT < 31 || !LauncherStyle.style[Style.TILE_FROST]) return this
    return graphicsLayer {
        val radius = 8.dp.toPx() * view.progress.value.coerceIn(0f, 1f)
        renderEffect = if (radius > 0.5f) BlurEffect(radius, radius, TileMode.Clamp) else null
    }
}

@Composable
internal fun FolderDots(pager: PagerState, modifier: Modifier) {
    val active = Palette.accent
    val idle = Palette.muted.copy(alpha = 0.55f)
    Canvas(modifier) {
        val count = pager.pageCount
        if (count < 2) return@Canvas
        val visible = minOf(count, 7)
        val start = (pager.currentPage - visible / 2).coerceIn(0, count - visible)
        val step = minOf(14.dp.toPx(), size.width / visible)
        for (i in 0 until visible) {
            val current = i + start == pager.currentPage
            val more = (i == 0 && start > 0) || (i == visible - 1 && start + visible < count)
            val radius = if (current) 3.5.dp else if (more) 1.5.dp else 2.5.dp
            drawCircle(if (current) active else idle, radius.toPx(), Offset(center.x + (i - (visible - 1) / 2f) * step, center.y))
        }
    }
}

@Composable
internal fun FolderPanel(
    view: FolderView,
    origin: IntRect?,
    render: @Composable (HomeItem, Modifier, Boolean) -> Unit,
    carried: String? = null,
    selected: String? = null,
    actions: @Composable (HomeItem) -> Unit = {},
    onBar: (IntRect?) -> Unit = {},
    naming: Boolean = false,
    onName: (String) -> Unit = {},
    onNamed: () -> Unit = {},
) {
    val density = LocalDensity.current
    val folder = view.folder
    val geometry = view.geometry
    val p = geometry.panel
    val anchor = origin?.center ?: p.center
    val from = ((origin?.width ?: 0).toFloat() / p.width).coerceIn(0.15f, 0.5f)
    val sel = folder.apps.indexOfFirst { it.key == selected }
    LaunchedEffect(selected, geometry.capacity) {
        if (sel >= 0) view.pager.scrollToPage(sel / geometry.capacity)
    }
    Box(Modifier.fillMaxSize().zIndex(4f).holdsKeys()) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = view.progress.value.coerceIn(0f, 1f) }.background(Palette.overlay.copy(alpha = 0.6f)))
        Box(
            Modifier
                .offset { IntOffset(p.left, p.top) }
                .size(with(density) { p.width.toDp() }, with(density) { p.height.toDp() })
                .graphicsLayer {
                    val reveal = view.progress.value
                    scaleX = from + (1f - from) * reveal
                    scaleY = scaleX
                    translationX = (anchor.x - p.center.x) * (1f - reveal)
                    translationY = (anchor.y - p.center.y) * (1f - reveal)
                    alpha = (reveal * 1.8f).coerceIn(0f, 1f)
                }
                .frame(2.dp, Palette.accent, Palette.background, radius = 20.dp),
        ) {
            val hd = geometry.header
            Box(
                Modifier
                    .size(with(density) { hd.width.toDp() }, with(density) { hd.height.toDp() })
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                val style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Item, textAlign = TextAlign.Center)
                if (naming) {
                    var text by remember(folder.key) { mutableStateOf(folder.name.orEmpty().let { TextFieldValue(it, TextRange(it.length)) }) }
                    val focus = remember { FocusRequester() }
                    var focused by remember { mutableStateOf(false) }
                    val focusManager = LocalFocusManager.current
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    DisposableEffect(Unit) { onDispose(onNamed) }
                    BasicTextField(
                        value = text,
                        onValueChange = {
                            if (it.text != text.text) onName(it.text)
                            text = it
                        },
                        singleLine = true,
                        textStyle = style,
                        cursorBrush = SolidColor(Palette.accent),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .focusRequester(focus)
                                .onFocusChanged {
                                    if (focused && !it.isFocused) onNamed()
                                    focused = it.isFocused
                                },
                    )
                } else {
                    BasicText(
                        folder.name ?: stringResource(R.string.home_folder_tap_to_name),
                        style = if (folder.name == null) style.copy(color = Palette.muted) else style,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val body = geometry.body
            HorizontalPager(
                state = view.pager,
                modifier = Modifier
                    .offset { IntOffset(body.left - p.left, body.top - p.top) }
                    .size(with(density) { body.width.toDp() }, with(density) { body.height.toDp() }),
                userScrollEnabled = !view.closing && carried == null && sel < 0 && !naming,
            ) { page ->
                Box(Modifier.fillMaxSize()) {
                    for (i in geometry.indices(page)) {
                        val app = folder.apps[i]
                        if (app.key == carried) continue
                        val r = geometry.app(i)
                        key(app.key) {
                            val at = animateIntOffsetAsState(IntOffset(r.left - body.left, r.top - body.top))
                            render(
                                app,
                                Modifier.offset { at.value }.size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() }),
                                app.key == selected,
                            )
                        }
                    }
                }
            }
            if (geometry.pageCount > 1) {
                FolderDots(view.pager, Modifier.fillMaxWidth().offset { IntOffset(0, body.bottom - p.top) }.height(22.dp))
            }
        }
        if (sel >= 0 && !view.closing) key(selected, geometry.panel) {
            DisposableEffect(Unit) { onDispose { onBar(null) } }
            Box(
                Modifier
                    .zIndex(1f)
                    .layout { measurable, constraints ->
                        val space = geometry.actionSpace
                        val bar = measurable.measure(constraints.copy(
                            minWidth = 0, maxWidth = minOf(space.width, constraints.maxWidth),
                            minHeight = 0, maxHeight = minOf(space.height, constraints.maxHeight),
                        ))
                        val size = IntSize(bar.width, bar.height)
                        val offset = geometry.actionsAt(sel, size)
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            onBar(IntRect(offset, size))
                            bar.place(offset)
                        }
                    },
            ) { actions(folder.apps[sel]) }
        }
    }
}
