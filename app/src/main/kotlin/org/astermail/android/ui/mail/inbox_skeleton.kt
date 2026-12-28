//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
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
//

package org.astermail.android.ui.mail

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.acrylic_backdrop
import org.astermail.android.design.aster_reduce_motion
import org.astermail.android.design.components.shimmer
import org.astermail.android.design.components.shimmer_appearance
import org.astermail.android.design.components.shimmer_line
import org.astermail.android.design.components.shimmer_state
import org.astermail.android.design.components.skeleton_reveal
import org.astermail.android.ui.common.page_surface

const val inbox_skeleton_tag = "inbox_skeleton"
const val inbox_skeleton_row_tag = "inbox_skeleton_row"

internal const val skeleton_defer_ms = 150L
internal const val skeleton_min_visible_ms = 140L
internal const val skeleton_fade_out_ms = 90
internal const val skeleton_handoff_ms = 90

internal fun skeleton_visible_after(has_data: Boolean, pending: Boolean, pending_for_ms: Long): Boolean =
    !has_data && pending && pending_for_ms >= skeleton_defer_ms

enum class SkeletonPhase { blank, skeleton, content }

data class SkeletonStep(val target: SkeletonPhase, val after_ms: Long)

data class SkeletonGeometry(
    val list_density: String? = null,
    val show_avatar: Boolean = true,
    val show_preview: Boolean = true,
)

fun skeleton_geometry_of(
    prefs: org.astermail.android.api.preferences.UserPreferences?,
): SkeletonGeometry? = prefs?.let {
    SkeletonGeometry(
        list_density = it.mail_list_density,
        show_avatar = it.show_profile_pictures != false,
        show_preview = it.show_email_preview != false,
    )
}

private const val skeleton_geometry_prefs = "aster_inbox_skeleton_geometry"
private const val skeleton_geometry_density_key = "list_density"
private const val skeleton_geometry_avatar_key = "show_avatar"
private const val skeleton_geometry_preview_key = "show_preview"

private fun skeleton_geometry_store(context: android.content.Context): android.content.SharedPreferences? =
    runCatching {
        context.getSharedPreferences(skeleton_geometry_prefs, android.content.Context.MODE_PRIVATE)
    }.getOrNull()

internal fun read_skeleton_geometry(context: android.content.Context): SkeletonGeometry {
    val store = skeleton_geometry_store(context) ?: return SkeletonGeometry()
    return runCatching {
        SkeletonGeometry(
            list_density = store.getString(skeleton_geometry_density_key, null),
            show_avatar = store.getBoolean(skeleton_geometry_avatar_key, true),
            show_preview = store.getBoolean(skeleton_geometry_preview_key, true),
        )
    }.getOrDefault(SkeletonGeometry())
}

internal fun write_skeleton_geometry(context: android.content.Context, value: SkeletonGeometry) {
    val store = skeleton_geometry_store(context) ?: return
    runCatching {
        store.edit()
            .putString(skeleton_geometry_density_key, value.list_density)
            .putBoolean(skeleton_geometry_avatar_key, value.show_avatar)
            .putBoolean(skeleton_geometry_preview_key, value.show_preview)
            .apply()
    }
}

internal fun next_skeleton_geometry(
    shown: SkeletonGeometry,
    live: SkeletonGeometry?,
    phase: SkeletonPhase,
): SkeletonGeometry = when {
    live == null -> shown
    phase == SkeletonPhase.skeleton -> shown
    else -> live
}

@Composable
fun remember_skeleton_geometry(phase: SkeletonPhase, live: SkeletonGeometry?): SkeletonGeometry {
    val context = androidx.compose.ui.platform.LocalContext.current
    val shown = remember(context) { mutableStateOf(read_skeleton_geometry(context)) }
    LaunchedEffect(live, phase) {
        if (live != null && live != shown.value) write_skeleton_geometry(context, live)
        shown.value = next_skeleton_geometry(shown.value, live, phase)
    }
    return shown.value
}

private const val skeleton_row_height_key = "row_height_px"

private const val skeleton_first_row_height_key = "first_row_height_px"

internal const val skeleton_row_sample_count = 4


internal fun modal_row_height(samples: Collection<Int>): Int {
    val usable = samples.filter { it > 0 }
    if (usable.isEmpty()) return 0
    return usable.groupingBy { it }.eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
        .first().key
}

internal fun skeleton_row_shows_preview(
    show_preview: Boolean,
    row_height: Dp,
    metrics: InboxRowMetrics = inbox_row_metrics(null),
): Boolean = show_preview &&
    (row_height <= 0.dp || row_height >= skeleton_three_line_threshold(metrics))

internal fun skeleton_three_line_threshold(metrics: InboxRowMetrics): Dp =
    metrics.min_height + (metrics.three_line_min_height - metrics.min_height) / 2

internal fun read_skeleton_row_height(context: android.content.Context): Int {
    val store = skeleton_geometry_store(context) ?: return 0
    return runCatching { store.getInt(skeleton_row_height_key, 0) }.getOrDefault(0)
}

internal fun read_skeleton_first_row_height(context: android.content.Context): Int {
    val store = skeleton_geometry_store(context) ?: return 0
    return runCatching { store.getInt(skeleton_first_row_height_key, 0) }.getOrDefault(0)
}

internal fun write_skeleton_row_height(context: android.content.Context, px: Int) {
    val store = skeleton_geometry_store(context) ?: return
    runCatching { store.edit().putInt(skeleton_row_height_key, px).apply() }
}

internal fun write_skeleton_first_row_height(context: android.content.Context, px: Int) {
    val store = skeleton_geometry_store(context) ?: return
    runCatching { store.edit().putInt(skeleton_first_row_height_key, px).apply() }
}

private const val legacy_skeleton_rows_prefix = "rows_"

internal fun purge_legacy_skeleton_rows(context: android.content.Context) {
    val store = skeleton_geometry_store(context) ?: return
    runCatching {
        val stale = store.all.keys.filter { it.startsWith(legacy_skeleton_rows_prefix) }
        if (stale.isEmpty()) return
        val editor = store.edit()
        stale.forEach { editor.remove(it) }
        editor.apply()
    }
}

@Composable
fun remember_row_height_recorder(): (Int, Int, Dp) -> Unit {
    val context = androidx.compose.ui.platform.LocalContext.current
    val density = LocalDensity.current
    val samples = remember(context) { mutableMapOf<Int, Int>() }
    val written = remember(context) {
        intArrayOf(read_skeleton_row_height(context), read_skeleton_first_row_height(context))
    }
    return remember(context, density) {
        { index: Int, measured_height: Int, stack_height: Dp ->
            val height = measured_height - with(density) { stack_height.roundToPx() }
            if (index in 0 until skeleton_row_sample_count && height > 0 && samples[index] != height) {
                samples[index] = height
                if (index == 0 && height != written[1]) {
                    written[1] = height
                    write_skeleton_first_row_height(context, height)
                }
                if (samples.size >= skeleton_row_sample_count) {
                    val modal = modal_row_height(samples.filterKeys { it > 0 }.values)
                    if (modal > 0 && modal != written[0]) {
                        written[0] = modal
                        write_skeleton_row_height(context, modal)
                    }
                }
            }
        }
    }
}

@Composable
fun remember_row_geometry(live: SkeletonGeometry?): SkeletonGeometry {
    val context = androidx.compose.ui.platform.LocalContext.current
    val shown = remember(context) { mutableStateOf(read_skeleton_geometry(context)) }
    LaunchedEffect(live) {
        if (live == null) return@LaunchedEffect
        if (live != shown.value) write_skeleton_geometry(context, live)
        shown.value = live
    }
    return shown.value
}

internal fun initial_skeleton_phase(wanted: Boolean, behind_splash: Boolean = false): SkeletonPhase = when {
    !wanted -> SkeletonPhase.content
    behind_splash -> SkeletonPhase.skeleton
    else -> SkeletonPhase.blank
}

internal fun visible_skeleton_phase(stored: SkeletonPhase, wanted: Boolean): SkeletonPhase =
    if (stored == SkeletonPhase.blank && !wanted) SkeletonPhase.content else stored

internal fun plan_skeleton_step(
    current: SkeletonPhase,
    wanted: Boolean,
    skeleton_shown_for_ms: Long,
): SkeletonStep = when {
    wanted && current == SkeletonPhase.skeleton -> SkeletonStep(SkeletonPhase.skeleton, 0L)
    wanted -> SkeletonStep(SkeletonPhase.skeleton, skeleton_defer_ms)
    current == SkeletonPhase.skeleton ->
        SkeletonStep(SkeletonPhase.content, (skeleton_min_visible_ms - skeleton_shown_for_ms).coerceAtLeast(0L))
    else -> SkeletonStep(SkeletonPhase.content, 0L)
}

@Composable
fun remember_skeleton_phase(wanted: Boolean): State<SkeletonPhase> {
    val behind_splash = remember { !org.astermail.android.ui.common.first_frame_gate.is_ready }
    val phase = remember { mutableStateOf(initial_skeleton_phase(wanted, behind_splash)) }
    val shown_at = remember {
        longArrayOf(
            when {
                phase.value != SkeletonPhase.skeleton -> 0L
                behind_splash -> android.os.SystemClock.uptimeMillis() - skeleton_min_visible_ms
                else -> android.os.SystemClock.uptimeMillis()
            },
        )
    }
    LaunchedEffect(wanted) {
        val shown_for = if (phase.value == SkeletonPhase.skeleton) {
            android.os.SystemClock.uptimeMillis() - shown_at[0]
        } else {
            0L
        }
        val step = plan_skeleton_step(phase.value, wanted, shown_for)
        if (step.after_ms > 0L) delay(step.after_ms)
        if (phase.value == step.target) return@LaunchedEffect
        if (step.target == SkeletonPhase.skeleton) shown_at[0] = android.os.SystemClock.uptimeMillis()
        phase.value = step.target
    }
    val wanted_now = rememberUpdatedState(wanted)
    return remember { derivedStateOf { visible_skeleton_phase(phase.value, wanted_now.value) } }
}

@Composable
fun Modifier.skeleton_handoff(phase: SkeletonPhase): Modifier {
    val reduce_motion = aster_reduce_motion()
    val alpha = remember { Animatable(if (phase == SkeletonPhase.skeleton) 0f else 1f) }
    LaunchedEffect(phase, reduce_motion) {
        when (phase) {
            SkeletonPhase.skeleton -> alpha.snapTo(0f)
            SkeletonPhase.blank -> Unit
            SkeletonPhase.content -> if (alpha.value < 1f) {
                alpha.animateTo(1f, tween(if (reduce_motion) org.astermail.android.design.AsterMotionSpec.reduced_fade_out_ms else skeleton_handoff_ms, easing = org.astermail.android.design.AsterEasing.standard_decelerate))
            }
        }
    }
    return this.graphicsLayer { this.alpha = alpha.value }
}

internal data class SkeletonRowGroupPosition(val is_first: Boolean, val is_last: Boolean)

internal fun skeleton_row_group_position(
    index: Int,
    row_count: Int,
    list_ends_on_screen: Boolean = false,
): SkeletonRowGroupPosition = SkeletonRowGroupPosition(
    is_first = index == 0,
    is_last = list_ends_on_screen && index == row_count - 1,
)

@Composable
fun inbox_skeleton(
    modifier: Modifier = Modifier,
    list_density: String? = null,
    row_count: Int = 10,
    show_avatar: Boolean = true,
    show_preview: Boolean = true,
    row_height: Dp = 0.dp,
    first_row_height: Dp = 0.dp,
) {
    val colors = AsterMaterial.colors
    val state = shimmer_state()
    Column(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer()
            .page_surface(colors)
            .testTag(inbox_skeleton_tag)
            .skeleton_reveal(),
    ) {
        repeat(row_count) { index ->
            val position = skeleton_row_group_position(index, row_count)
            inbox_skeleton_row(
                state = state,
                list_density = list_density,
                is_first = position.is_first,
                is_last = position.is_last,
                show_avatar = show_avatar,
                show_preview = show_preview,
                row_height = if (index == 0 && first_row_height > 0.dp) first_row_height else row_height,
            )
        }
    }
}

@Composable
fun inbox_skeleton_layer(
    phase: SkeletonPhase,
    modifier: Modifier = Modifier,
    live_geometry: SkeletonGeometry? = null,
) {
    val reduce_motion = aster_reduce_motion()
    val geometry = remember_skeleton_geometry(phase, live_geometry)
    val context = androidx.compose.ui.platform.LocalContext.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val row_height = remember(context, density) {
        val px = read_skeleton_row_height(context)
        if (px > 0) with(density) { px.toDp() } else 0.dp
    }
    val first_row_height = remember(context, density) {
        val px = read_skeleton_first_row_height(context)
        if (px > 0) with(density) { px.toDp() } else 0.dp
    }
    AnimatedVisibility(
        visible = phase == SkeletonPhase.skeleton,
        modifier = modifier,
        enter = EnterTransition.None,
        exit = fadeOut(tween(if (reduce_motion) org.astermail.android.design.AsterMotionSpec.reduced_fade_out_ms else skeleton_fade_out_ms, easing = org.astermail.android.design.AsterEasing.emphasized_accelerate)),
    ) {
        val loading_label = stringResource(R.string.loading)
        inbox_skeleton(
            list_density = geometry.list_density,
            show_avatar = geometry.show_avatar,
            show_preview = geometry.show_preview,
            row_height = row_height,
            first_row_height = first_row_height,
            modifier = Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = loading_label
            },
        )
    }
}

@Composable
private fun skeleton_text_line(
    style: TextStyle,
    state: shimmer_appearance,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer(cacheSize = 4)
    val density = LocalDensity.current
    val line_height = remember(style, density, measurer) {
        with(density) { measurer.measure(" ", style, maxLines = 1).size.height.toDp() }
    }
    Box(modifier = modifier.height(line_height).shimmer_line(state))
}

@Composable
fun inbox_skeleton_row(
    state: shimmer_appearance = shimmer_state(),
    list_density: String? = null,
    is_first: Boolean = false,
    is_last: Boolean = true,
    show_avatar: Boolean = true,
    show_preview: Boolean = true,
    row_height: Dp = 0.dp,
) {
    val colors = AsterMaterial.colors
    val compact_rows = org.astermail.android.ui.theme.local_accessibility.current.compact_mode
    val metrics = remember(list_density, compact_rows) { inbox_row_metrics(list_density, compact_rows) }
    val content_height = if (row_height > 0.dp && !is_last) row_height - inbox_group_split else row_height
    val draw_preview = skeleton_row_shows_preview(show_preview, content_height, metrics)
    val shape = remember(is_first, is_last) { inbox_group_shape(is_first, is_last) }
    val card_color = remember(colors) { inbox_row_surface_color(colors) }
    val sender_style = inbox_sender_text_style()
    val time_style = inbox_time_text_style()
    val subject_style = inbox_subject_text_style()
    val preview_style = inbox_preview_text_style()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(inbox_skeleton_row_tag)
            .padding(
                start = inbox_card_horizontal_margin,
                end = inbox_card_horizontal_margin,
                bottom = if (is_last) 0.dp else inbox_group_split,
            )
            .clip(shape)
            .acrylic_backdrop(colors)
            .drawBehind { drawRect(card_color) },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clearAndSetSemantics { }
                .then(
                    if (content_height > 0.dp) {
                        Modifier.height(content_height)
                    } else {
                        Modifier.defaultMinSize(minHeight = metrics.min_height_for(draw_preview))
                    },
                )
                .padding(
                    start = inbox_card_content_padding,
                    end = inbox_card_content_padding,
                    top = metrics.vertical_padding,
                    bottom = metrics.vertical_padding,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (show_avatar) {
                Box(
                    modifier = Modifier
                        .size(metrics.avatar_size)
                        .shimmer(state, CircleShape),
                )
                Spacer(Modifier.width(AsterSpacing.md))
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.weight(1f)) {
                        skeleton_text_line(sender_style, state, Modifier.fillMaxWidth(0.42f))
                    }
                    skeleton_text_line(
                        time_style,
                        state,
                        Modifier
                            .padding(start = AsterSpacing.sm)
                            .width(36.dp),
                    )
                }
                Spacer(Modifier.height(metrics.line_gap))
                if (draw_preview) {
                    skeleton_text_line(subject_style, state, Modifier.fillMaxWidth(0.68f))
                    Spacer(Modifier.height(metrics.line_gap))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.weight(1f)) {
                        skeleton_text_line(
                            if (draw_preview) preview_style else subject_style,
                            state,
                            Modifier.fillMaxWidth(if (draw_preview) 0.9f else 0.68f),
                        )
                    }
                    Spacer(Modifier.width(AsterSpacing.sm))
                    Box(modifier = Modifier.inbox_line_neutral_height().size(inbox_star_slot_size))
                }
            }
        }
    }
}
