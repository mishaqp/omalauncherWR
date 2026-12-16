package dev.omalauncher.ui.home

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.widgets.HyprMotion
import dev.omalauncher.widgets.HyprStyle
import dev.omalauncher.widgets.MotionCurve
import dev.omalauncher.widgets.MotionEffect
import dev.omalauncher.widgets.MotionProfile
import kotlinx.coroutines.delay

private val MotionProfile.title get() = when (this) {
    MotionProfile.Off -> R.string.hypr_motion_off
    MotionProfile.Fast -> R.string.hypr_motion_fast
    MotionProfile.Smooth -> R.string.hypr_motion_smooth
    MotionProfile.Spring -> R.string.hypr_motion_spring
    MotionProfile.Custom -> R.string.hypr_motion_custom
}

private val MotionCurve.title get() = when (this) {
    MotionCurve.Standard -> R.string.hypr_motion_standard
    MotionCurve.Snappy -> R.string.hypr_motion_snappy
    MotionCurve.Soft -> R.string.hypr_motion_soft
    MotionCurve.Spring -> R.string.hypr_motion_spring
}

private val MotionEffect.title get() = when (this) {
    MotionEffect.Open -> R.string.hypr_motion_open
    MotionEffect.Close -> R.string.hypr_motion_close
    MotionEffect.Layout -> R.string.hypr_motion_layout
    MotionEffect.Zoom -> R.string.hypr_motion_zoom
    MotionEffect.Resize -> R.string.hypr_motion_resize
    MotionEffect.Focus -> R.string.hypr_motion_focus
    MotionEffect.Drag -> R.string.hypr_motion_drag
    MotionEffect.Workspace -> R.string.hypr_motion_workspace
}

@Composable
internal fun MotionControls(motion: HyprMotion, accent: Color, change: (HyprMotion, MotionEffect?) -> Unit) {
    MotionOptions(R.string.hypr_motion_profile) {
        for (profile in MotionProfile.entries) {
            MotionChoice(profile.title, motion.profile == profile, accent, "hypr_profile_$profile") {
                change(motion.select(profile), null)
            }
        }
    }
    if (motion.profile == MotionProfile.Off) return
    StyleSlider(R.string.hypr_motion_duration, motion.duration, HyprMotion.durations, accent, Modifier.testTag("hypr_duration")) {
        change(motion.copy(profile = MotionProfile.Custom, duration = it), null)
    }
    StyleSlider(R.string.hypr_motion_intensity, motion.intensity, HyprMotion.intensities, accent, Modifier.testTag("hypr_intensity")) {
        change(motion.copy(profile = MotionProfile.Custom, intensity = it), null)
    }
    MotionOptions(R.string.hypr_motion_curve) {
        for (curve in MotionCurve.entries) {
            MotionChoice(curve.title, motion.curve == curve, accent, "hypr_curve_$curve") {
                change(motion.copy(profile = MotionProfile.Custom, curve = curve), null)
            }
        }
    }
    MotionTitle(R.string.hypr_motion_effects)
    for (effect in MotionEffect.entries) {
        val checked = effect in motion.effects
        Row(
            Modifier.fillMaxWidth().heightIn(min = 46.dp).testTag("hypr_effect_$effect")
                .toggleable(checked, role = Role.Switch) {
                    change(motion.copy(effects = if (it) motion.effects + effect else motion.effects - effect), effect)
                }.padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(stringResource(effect.title), Modifier.weight(1f).padding(end = 10.dp), style = hyprLabel)
            Box(
                Modifier.size(40.dp, 23.dp).background(if (checked) accent else Color(0xff454c5a), CircleShape).padding(4.dp),
                contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Spacer(Modifier.size(15.dp).background(if (checked) Color(0xff141820) else hyprLabel.color, CircleShape))
            }
        }
    }
}

@Composable
private fun MotionTitle(@StringRes title: Int) {
    BasicText(stringResource(title), style = hyprLabel.copy(fontWeight = FontWeight.SemiBold))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MotionOptions(@StringRes title: Int, choices: @Composable () -> Unit) {
    MotionTitle(title)
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 10.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) { choices() }
}

@Composable
private fun MotionChoice(@StringRes name: Int, selected: Boolean, accent: Color, tag: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier.testTag(tag).selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 4.dp).heightIn(min = 36.dp).clip(shape)
            .background(if (selected) accent.copy(alpha = .14f) else Color(0xff1d222c))
            .border(1.dp, if (selected) accent else Color(0xff39404e), shape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(stringResource(name), style = hyprLabel.copy(fontSize = 13.sp, color = if (selected) accent else hyprLabel.color))
    }
}

@Composable
internal fun MotionPreview(style: HyprStyle, sample: MotionEffect?, replay: Int, short: Boolean, onPlay: () -> Unit) {
    val reduced = reducedMotion()
    val motion = style.motion
    val enabled = MotionEffect.entries.any(motion::enabled) && !reduced
    val effect = sample ?: MotionEffect.Layout.takeIf(motion::enabled)
        ?: MotionEffect.entries.firstOrNull(motion::enabled) ?: MotionEffect.Layout
    val progress = remember { Animatable(0f) }
    LaunchedEffect(motion, replay, reduced) {
        if (!enabled || !motion.enabled(effect)) {
            progress.snapTo(0f)
            return@LaunchedEffect
        }
        if (progress.value < .95f) {
            val outgoing = if (effect == MotionEffect.Open) MotionEffect.Close else effect
            progress.animateTo(1f, motion.spec(outgoing, .001f))
            delay(140)
        }
        val returning = if (effect == MotionEffect.Close) MotionEffect.Open else effect
        progress.animateTo(0f, motion.spec(returning, .001f))
    }
    val ink = remember(style) { windowInk(style) }
    val symbols = remember {
        listOf(WindowIcon.Terminal, WindowIcon.Files, WindowIcon.Music).map { PathParser().parsePathString(it.path).toPath(Path()) }
    }
    val gradient = remember(ink.accent) {
        Brush.linearGradient(listOf(Color(0xff394668), Color(0xff191b27), lerp(Color(0xff191b27), ink.accent, .28f)))
    }
    val play = stringResource(R.string.hypr_motion_replay)
    Box(
        Modifier.fillMaxWidth().padding(bottom = 10.dp).height(if (short) 76.dp else 114.dp)
            .clip(RoundedCornerShape(10.dp)).background(gradient).testTag("hypr_motion_preview")
            .semantics { contentDescription = play }.clickable(enabled = enabled, role = Role.Button, onClick = onPlay),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Canvas(Modifier.fillMaxSize().padding(start = 9.dp, top = 8.dp, bottom = 8.dp, end = if (enabled) 48.dp else 9.dp)) {
            val p = progress.value.coerceIn(-.12f, 1.12f)
            val s = motion.amount(effect)
            val gap = (style.gap * .45f).dp.toPx().coerceAtMost(size.minDimension * .18f)
            val w = size.width
            val h = size.height
            val surface = ink.surface.copy(alpha = style.opacity / 100f)
            val border = (style.border * .7f).dp.toPx()
            val rim = Stroke(width = border)
            val stroke = Stroke(width = 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val radius = CornerRadius((style.radius * .5f).dp.toPx())
            val opacity = p.coerceIn(0f, 1f)
            val focus = if (effect == MotionEffect.Focus || (sample == null && motion.enabled(MotionEffect.Focus))) opacity else 0f
            fun tile(icon: Int, x: Float, y: Float, width: Float, height: Float, active: Float, alpha: Float = 1f) {
                if (width <= 0f || height <= 0f || alpha <= 0f) return
                val at = Offset(x, y)
                val rect = Size(width, height)
                drawRoundRect(surface, at, rect, radius, alpha = alpha)
                if (border > 0) drawRoundRect(lerp(ink.line, ink.accent, active), at, rect, radius, alpha = alpha, style = rim)
                val side = minOf(22.dp.toPx(), rect.minDimension * .56f)
                withTransform({
                    translate(x + (width - side) / 2f, y + (height - side) / 2f)
                    scale(side / 24f, side / 24f, pivot = Offset.Zero)
                }) { drawPath(symbols[icon], lerp(ink.muted, ink.accent, active), alpha, stroke) }
            }
            val resize = effect == MotionEffect.Layout || effect == MotionEffect.Resize
            val zoom = if (effect == MotionEffect.Zoom) opacity else 0f
            val slide = if (effect == MotionEffect.Workspace) -w * p * (.10f + .18f * s) else 0f
            val fade = if (effect == MotionEffect.Workspace) 1f - opacity * .40f * s else 1f
            val left = (w - gap) * (if (resize) .55f - .28f * s * p else .55f)
            val right = w - gap - left
            val swap = if (effect == MotionEffect.Drag) (h + gap) * p / 2f else 0f
            val hide = if (effect == MotionEffect.Open || effect == MotionEffect.Close) opacity else 0f
            val top = (h - gap) * (if (resize) .50f + .20f * s * p else .50f)
            val x = left + gap + slide
            tile(1, x, swap, right, top + hide * (h - top), 0f, fade)
            tile(2, x, top + gap - swap + hide * 8.dp.toPx() * s, right, h - top - gap, focus, fade * (1f - hide))
            tile(0, slide, 0f, left + (w - left) * zoom, h, 1f - focus, fade)
        }
        if (enabled) WindowGlyph(WindowIcon.Reset, ink.accent, Modifier.padding(end = 14.dp).size(20.dp))
    }
    if (reduced) {
        BasicText(stringResource(R.string.hypr_motion_reduced), Modifier.padding(bottom = 10.dp), style = hyprLabel)
    }
}
