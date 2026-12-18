// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the GNU Affero General Public License as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// GNU Affero General Public License for more details.
//
// You should have received a copy of the GNU Affero General Public License
// along with this program. If not, see <https://www.gnu.org/licenses/>.

package org.astermail.android.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.acrylic
import org.astermail.android.design.aster_haptic
import org.astermail.android.design.aster_reduce_motion
import org.astermail.android.design.remember_haptic
import org.astermail.android.ui.theme.local_accessibility


val aster_pull_refresh_threshold = 56.dp

internal const val PULL_REFRESH_DRAG_RATIO = 0.6f

internal const val PULL_REFRESH_REARM_FRACTION = 0.8f

private const val PULL_REFRESH_MIN_VISIBLE_MS = 600L

private const val PULL_REFRESH_START_WAIT_MS = 800L


private val indicator_disc_size = 36.dp

private val indicator_ring_size = 18.dp

private val indicator_stroke = 2.5.dp

private val indicator_rest_drop = 8.dp

private val indicator_overpull_travel = 16.dp

private const val ARC_PULL_MAX_DEG = 270f

private const val ARC_SPIN_DEG = 100f

private const val SPIN_TURN_MS = 850f

private const val SPIN_SETTLE_MS = 260f

private const val EXIT_MS = 160

private const val TRACK_ALPHA = 0.16f

private fun ease(value: Float): Float = FastOutSlowInEasing.transform(value.coerceIn(0f, 1f))

internal fun pull_arc_sweep(progress: Float): Float = ARC_PULL_MAX_DEG * ease(progress)

internal fun pull_arc_start(progress: Float, over: Float): Float =
    -90f + 120f * ease(progress) + 180f * (over / (1f + over))

internal fun spin_arc_sweep(handoff_sweep: Float, elapsed_ms: Long): Float =
    handoff_sweep + (ARC_SPIN_DEG - handoff_sweep) * ease(elapsed_ms / SPIN_SETTLE_MS)

internal fun spin_arc_start(handoff_start: Float, elapsed_ms: Long): Float =
    handoff_start + elapsed_ms * 360f / SPIN_TURN_MS

@Stable
class aster_pull_refresh_state internal constructor(
    private val threshold_px: () -> Float,
    private val can_pull: () -> Boolean,
    private val on_refresh: () -> Unit,
    private val on_threshold: () -> Unit,
) : NestedScrollConnection {
    var distance by mutableFloatStateOf(0f)
        private set
    var holding by mutableStateOf(false)
        private set
    var threshold_crossings by mutableIntStateOf(0)
        private set
    private var threshold_armed = true

    val distance_fraction: Float
        get() = threshold_px().let { if (it > 0f) distance / it else 0f }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y >= 0f || distance <= 0f) return Offset.Zero
        return Offset(0f, drag(available.y))
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y <= 0f || holding || !can_pull()) return Offset.Zero
        return Offset(0f, drag(available.y))
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        threshold_armed = true
        if (distance <= 0f) return Velocity.Zero
        val armed = distance >= threshold_px() && !holding && can_pull()
        distance = 0f
        if (armed) {
            holding = true
            on_refresh()
        }
        return if (available.y > 0f) available else Velocity.Zero
    }

    fun release() {
        holding = false
    }

    private fun drag(dy: Float): Float {
        val limit = threshold_px()
        val before = distance
        val next = (before + dy * PULL_REFRESH_DRAG_RATIO).coerceIn(0f, limit * 2f)
        distance = next
        if (limit > 0f) {
            if (threshold_armed && before < limit && next >= limit) {
                threshold_armed = false
                threshold_crossings += 1
                on_threshold()
            } else if (!threshold_armed && next < limit * PULL_REFRESH_REARM_FRACTION) {
                threshold_armed = true
            }
        }
        return (next - before) / PULL_REFRESH_DRAG_RATIO
    }
}

@Composable
fun remember_aster_pull_refresh_state(
    refreshing: Boolean,
    enabled: Boolean,
    on_refresh: () -> Unit,
    threshold: Dp = aster_pull_refresh_threshold,
): aster_pull_refresh_state {
    val threshold_px = with(LocalDensity.current) { threshold.toPx() }
    val threshold_now = rememberUpdatedState(threshold_px)
    val enabled_now = rememberUpdatedState(enabled)
    val refreshing_now = rememberUpdatedState(refreshing)
    val refresh_now = rememberUpdatedState(on_refresh)
    val haptic_now = rememberUpdatedState(local_accessibility.current.haptic_enabled)
    val tactile_now = rememberUpdatedState(remember_haptic())
    val state = remember {
        aster_pull_refresh_state(
            threshold_px = { threshold_now.value },
            can_pull = { enabled_now.value && !refreshing_now.value },
            on_refresh = { refresh_now.value() },
            on_threshold = { if (haptic_now.value) tactile_now.value(aster_haptic.gesture_threshold) },
        )
    }
    LaunchedEffect(state.holding) {
        if (!state.holding) return@LaunchedEffect
        withTimeoutOrNull(PULL_REFRESH_START_WAIT_MS) {
            snapshotFlow { refreshing_now.value }.first { it }
        }
        snapshotFlow { refreshing_now.value }.first { !it }
        state.release()
    }
    return state
}

@Composable
fun aster_pull_refresh_indicator(
    state: aster_pull_refresh_state,
    refreshing: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = AsterMaterial.colors
    val density = LocalDensity.current
    val reduce_motion = aster_reduce_motion()
    val travel_px = with(density) { (indicator_disc_size + indicator_rest_drop).toPx() }
    val overpull_px = with(density) { indicator_overpull_travel.toPx() }

    val raw = (refreshing || state.holding) && enabled
    var visible by remember { mutableStateOf(false) }
    val shown_at = remember { longArrayOf(0L) }
    LaunchedEffect(raw) {
        if (raw) {
            if (!visible) shown_at[0] = android.os.SystemClock.uptimeMillis()
            visible = true
        } else if (visible) {
            val shown_for = android.os.SystemClock.uptimeMillis() - shown_at[0]
            delay((PULL_REFRESH_MIN_VISIBLE_MS - shown_for).coerceAtLeast(0L))
            visible = false
        }
    }

    val travel = remember { Animatable(0f) }
    val exit = remember { Animatable(1f) }
    var spinning by remember { mutableStateOf(false) }
    val spin_ms = remember { mutableLongStateOf(0L) }
    val handoff = remember { floatArrayOf(-90f, 0f) }

    LaunchedEffect(state, reduce_motion) {
        snapshotFlow { state.distance_fraction.coerceIn(0f, 2f) to (visible || state.holding) }
            .collectLatest { (fraction, active) ->
                when {
                    fraction > 0f -> {
                        if (!active) spinning = false
                        exit.snapTo(1f)
                        travel.snapTo(fraction)
                    }
                    active -> {
                        exit.snapTo(1f)
                        spinning = true
                        if (reduce_motion) {
                            travel.snapTo(1f)
                        } else {
                            travel.animateTo(1f, spring(dampingRatio = 0.9f, stiffness = 420f))
                        }
                    }
                    spinning -> {
                        if (!reduce_motion) exit.animateTo(0f, tween(durationMillis = EXIT_MS))
                        travel.snapTo(0f)
                        spinning = false
                        exit.snapTo(1f)
                    }
                    travel.value > 0f -> {
                        if (reduce_motion) {
                            travel.snapTo(0f)
                        } else {
                            travel.animateTo(0f, spring(dampingRatio = 1f, stiffness = 520f))
                        }
                    }
                }
            }
    }

    LaunchedEffect(spinning, reduce_motion) {
        spin_ms.longValue = 0L
        if (!spinning || reduce_motion) return@LaunchedEffect
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { now -> spin_ms.longValue = (now - start) / 1_000_000L }
        }
    }

    val accent = colors.accent_blue.copy(alpha = 1f)
    val spinning_now = rememberUpdatedState(spinning)
    val reduce_now = rememberUpdatedState(reduce_motion)

    val on_screen by remember { derivedStateOf { travel.value > 0.001f } }
    if (!on_screen && !spinning) return

    Box(
        modifier = modifier
            .size(indicator_disc_size)
            .graphicsLayer {
                val t = travel.value
                val reveal = t.coerceIn(0f, 1f)
                val over = (t - 1f).coerceAtLeast(0f)
                val out = exit.value
                translationY = -travel_px * (1f - ease(reveal)) + overpull_px * (over / (1f + over))
                alpha = ease(reveal * 1.6f) * out
                val scale = (0.85f + 0.15f * ease(reveal)) * (0.8f + 0.2f * out)
                scaleX = scale
                scaleY = scale
            }
            .acrylic(colors, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(indicator_ring_size)) {
            val stroke_px = indicator_stroke.toPx()
            val radius = (size.minDimension - stroke_px) / 2f
            val arc_origin = Offset(center.x - radius, center.y - radius)
            val arc_size = Size(radius * 2f, radius * 2f)
            val t = travel.value
            val progress = t.coerceIn(0f, 1f)
            val over = (t - 1f).coerceAtLeast(0f)
            val start: Float
            val sweep: Float
            if (spinning_now.value) {
                if (reduce_now.value) {
                    start = -90f
                    sweep = ARC_PULL_MAX_DEG
                } else {
                    val elapsed = spin_ms.longValue
                    start = spin_arc_start(handoff[0], elapsed)
                    sweep = spin_arc_sweep(handoff[1], elapsed)
                }
            } else {
                start = pull_arc_start(progress, over)
                sweep = pull_arc_sweep(progress)
                handoff[0] = start
                handoff[1] = sweep
            }
            val style = Stroke(width = stroke_px, cap = StrokeCap.Round)
            drawArc(
                color = accent.copy(alpha = TRACK_ALPHA),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = arc_origin,
                size = arc_size,
                style = style,
            )
            if (sweep > 0.5f) {
                drawArc(
                    color = accent.copy(alpha = if (spinning_now.value || progress >= 1f) 1f else 0.45f + 0.4f * progress),
                    startAngle = start,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = arc_origin,
                    size = arc_size,
                    style = style,
                )
            }
        }
    }
}
