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

package org.astermail.android.ui.settings.detail

import org.astermail.android.ui.common.vertical_scroll_with_fade
import androidx.compose.ui.text.style.TextOverflow
import compose.icons.TablerIcons
import compose.icons.tablericons.*

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import org.astermail.android.design.AsterSemanticColors
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Arrangement
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.astermail.android.settings.SaveStatus
import org.astermail.android.settings.shared_settings_view_model
import org.astermail.android.R
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.AsterDuration
import org.astermail.android.design.AsterEasing
import org.astermail.android.design.AsterIconSwap
import org.astermail.android.design.AsterMotionSpec
import org.astermail.android.design.aster_animate_color
import org.astermail.android.design.aster_collapse_out
import org.astermail.android.design.aster_crossfade
import org.astermail.android.design.aster_fade_in
import org.astermail.android.design.aster_reduce_motion
import org.astermail.android.design.aster_threshold_easing
import org.astermail.android.design.aster_haptic
import org.astermail.android.design.aster_perform_haptic
import org.astermail.android.design.components.AsterAlert
import org.astermail.android.design.components.AsterAlertDialog
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterCard
import org.astermail.android.design.components.AsterTopBar
import org.astermail.android.design.mirror_in_rtl
import org.astermail.android.ui.common.page_punch
import org.astermail.android.ui.common.page_surface
import org.astermail.android.design.acrylic
import org.astermail.android.ui.settings.local_settings_anchor_host
import org.astermail.android.ui.settings.remember_settings_anchor_host
import org.astermail.android.ui.settings.settings_search_anchor
import org.astermail.android.ui.settings.settings_search_content
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign

internal val settings_row_min_height = 56.dp

private val settings_motion_out_easing = aster_threshold_easing(AsterEasing.emphasized, 0f, AsterMotionSpec.fade_through_threshold)
private val settings_motion_in_easing = aster_threshold_easing(AsterEasing.emphasized, AsterMotionSpec.fade_through_threshold, 1f)

internal fun settings_sub_screen_axis_x(forward: Boolean, slide_px: Int, reduce_motion: Boolean): ContentTransform {
    if (reduce_motion) return aster_crossfade(true)
    val dir = if (forward) 1 else -1
    val duration = AsterDuration.medium_3
    return ContentTransform(
        targetContentEnter = slideInHorizontally(
            animationSpec = tween(duration, easing = AsterEasing.emphasized),
            initialOffsetX = { dir * slide_px },
        ) + fadeIn(tween(duration, easing = settings_motion_in_easing)),
        initialContentExit = slideOutHorizontally(
            animationSpec = tween(duration, easing = AsterEasing.emphasized),
            targetOffsetX = { -dir * slide_px },
        ) + fadeOut(tween(duration, easing = settings_motion_out_easing)),
        sizeTransform = SizeTransform(clip = false) { _, _ -> tween(duration, easing = AsterEasing.emphasized) },
    )
}

internal fun settings_expand_in(reduce_motion: Boolean): EnterTransition {
    if (reduce_motion) return aster_fade_in(true)
    return expandVertically(
        animationSpec = tween(org.astermail.android.design.AsterMotionSpec.expand_ms, easing = AsterEasing.emphasized_decelerate),
    ) + fadeIn(tween(180, easing = AsterEasing.standard_decelerate))
}

@Composable
internal fun SettingsExpand(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val reduce = aster_reduce_motion()
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = settings_expand_in(reduce),
        exit = aster_collapse_out(reduce),
    ) { content() }
}

@Composable
internal fun ColumnScope.SettingsExpand(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val reduce = aster_reduce_motion()
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = settings_expand_in(reduce),
        exit = aster_collapse_out(reduce),
    ) { content() }
}
internal val settings_group_inset = 0.dp
internal val settings_row_gap_height = AsterSpacing.row_gap

internal fun absolute_date_time_label(iso: String?): String {
    if (iso.isNullOrBlank()) return ""
    val instant = try {
        java.time.OffsetDateTime.parse(iso).toInstant()
    } catch (_: Throwable) {
        try {
            java.time.Instant.parse(iso)
        } catch (_: Throwable) {
            null
        }
    } ?: return ""
    return java.time.format.DateTimeFormatter
        .ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM, java.time.format.FormatStyle.SHORT)
        .withZone(org.astermail.android.ui.mail.AsterTimePreferences.account_zone_id())
        .format(instant)
}

internal fun absolute_date_label(iso: String?): String {
    if (iso.isNullOrBlank()) return ""
    val instant = try {
        java.time.OffsetDateTime.parse(iso).toInstant()
    } catch (_: Throwable) {
        try {
            java.time.Instant.parse(iso)
        } catch (_: Throwable) {
            null
        }
    } ?: return iso.take(10)
    return java.time.format.DateTimeFormatter
        .ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)
        .withZone(org.astermail.android.ui.mail.AsterTimePreferences.account_zone_id())
        .format(instant)
}

@Composable
internal fun relative_time_label(iso: String?): String {
    val unknown = stringResource(R.string.unknown)
    if (iso.isNullOrBlank()) return unknown
    val instant = try {
        java.time.OffsetDateTime.parse(iso).toInstant()
    } catch (_: Throwable) {
        try {
            java.time.Instant.parse(iso)
        } catch (_: Throwable) {
            null
        }
    } ?: return iso.take(10)
    val minutes = java.time.Duration.between(instant, java.time.Instant.now()).toMinutes()
    val absolute = java.time.format.DateTimeFormatter
        .ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)
        .withZone(org.astermail.android.ui.mail.AsterTimePreferences.account_zone_id())
        .format(instant)
    return when {
        minutes < 0 -> absolute
        minutes < 1 -> stringResource(R.string.active_now)
        minutes < 60 -> stringResource(R.string.minutes_ago, minutes.toInt())
        minutes < 60 * 24 -> stringResource(R.string.hours_ago, (minutes / 60).toInt())
        minutes < 60 * 24 * 7 -> stringResource(R.string.days_ago, (minutes / (60 * 24)).toInt())
        else -> absolute
    }
}

internal class detail_title_collapse {
    var title by mutableStateOf("")
    var bar_bottom by mutableFloatStateOf(Float.NaN)
    var title_top by mutableFloatStateOf(Float.NaN)
    var title_height by mutableFloatStateOf(0f)

    fun fraction(): Float {
        if (bar_bottom.isNaN() || title_top.isNaN() || title_height <= 0f) return 0f
        return ((bar_bottom - title_top) / title_height).coerceIn(0f, 1f)
    }
}

internal val local_detail_title_collapse = staticCompositionLocalOf<detail_title_collapse?> { null }

@Composable
internal fun Modifier.detail_collapsing_title(title: String): Modifier {
    val host = local_detail_title_collapse.current ?: return this
    SideEffect { host.title = title }
    DisposableEffect(host) {
        onDispose {
            host.title = ""
            host.title_top = Float.NaN
            host.title_height = 0f
        }
    }
    return this.onGloballyPositioned { coords ->
        host.title_top = coords.positionInRoot().y
        host.title_height = coords.size.height.toFloat()
    }
}

@Composable
internal fun detail_scaffold(
    title: String,
    on_back: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    scroll_state: ScrollState? = null,
    scrollable: Boolean = true,
    on_refresh: (suspend () -> Unit)? = null,
    refresh_enabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = AsterMaterial.colors
    val effective_scroll = scroll_state ?: rememberScrollState()
    val collapse = remember { detail_title_collapse() }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .page_surface(colors)
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { coords ->
                    collapse.bar_bottom = coords.positionInRoot().y + coords.size.height
                },
        ) {
            AsterTopBar(
                title = title,
                on_back = on_back,
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        trailing?.invoke()
                        org.astermail.android.ui.settings.settings_search_action()
                    }
                },
            )
            if (title.isEmpty() && collapse.title.isNotEmpty()) {
                Text(
                    text = collapse.title,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text_primary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .padding(horizontal = AsterSpacing.xxxl + AsterSpacing.xxxl)
                        .graphicsLayer {
                            val shown = collapse.fraction()
                            alpha = shown
                            translationY = (1f - shown) * AsterSpacing.sm.toPx()
                        }
                        .clearAndSetSemantics {},
                )
            }
        }

        org.astermail.android.ui.settings.settings_pull_refresh_box(
            on_refresh = on_refresh,
            enabled = refresh_enabled,
            modifier = Modifier.fillMaxSize(),
        ) {
            if (scrollable) {
                val anchor_host = remember_settings_anchor_host(effective_scroll)
                CompositionLocalProvider(
                    local_settings_anchor_host provides anchor_host,
                    local_detail_title_collapse provides collapse,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .vertical_scroll_with_fade(effective_scroll)
                            .settings_search_content(anchor_host)
                            .padding(AsterSpacing.lg),
                        content = content,
                    )
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    content = content,
                )
            }
        }
    }
}

@Composable
internal fun embeddable_detail_scaffold(
    embedded: Boolean,
    title: String,
    on_back: () -> Unit,
    scrollable: Boolean = true,
    on_refresh: (suspend () -> Unit)? = null,
    refresh_enabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!embedded) {
        detail_scaffold(
            title = title,
            on_back = on_back,
            scrollable = scrollable,
            on_refresh = on_refresh,
            refresh_enabled = refresh_enabled,
            content = content,
        )
        return
    }
    org.astermail.android.ui.settings.settings_pull_refresh_box(
        on_refresh = on_refresh,
        enabled = refresh_enabled,
        modifier = Modifier.fillMaxSize(),
    ) {
        if (scrollable) {
            val scroll_state = rememberScrollState()
            val anchor_host = remember_settings_anchor_host(scroll_state)
            CompositionLocalProvider(local_settings_anchor_host provides anchor_host) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .vertical_scroll_with_fade(scroll_state)
                        .settings_search_content(anchor_host)
                        .padding(AsterSpacing.lg),
                    content = content,
                )
            }
        } else {
            Column(modifier = Modifier.fillMaxSize(), content = content)
        }
    }
}

@Composable
internal fun pinned_segmented_header(
    value: String,
    options: List<switcher_option>,
    on_change: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = AsterSpacing.lg)
            .padding(top = AsterSpacing.sm, bottom = AsterSpacing.xs),
    ) {
        aster_segmented(
            value = value,
            options = options,
            on_change = on_change,
            modifier = modifier,
        )
    }
}

@Composable
internal fun preferences_load_placeholder() {
    val vm = shared_settings_view_model()
    val state by vm.state.collectAsStateWithLifecycle()
    val colors = AsterMaterial.colors

    if (state.is_loading || state.error == null) {
        settings_page_skeleton()

        return
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(AsterSpacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = state.error ?: stringResource(R.string.something_went_wrong),
            color = colors.text_secondary,
            fontSize = 14.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(AsterSpacing.md))
        org.astermail.android.design.components.AsterSecondaryButton(
            label = stringResource(R.string.retry),
            onClick = { vm.load_preferences(force = true) },
        )
    }
}

@Composable
internal fun preferences_save_error_banner() {
    val vm = shared_settings_view_model()
    val state by vm.state.collectAsStateWithLifecycle()
    val colors = AsterMaterial.colors
    SettingsExpand(visible = state.save_status == SaveStatus.ERROR) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm)
            .acrylic(colors, RoundedCornerShape(12.dp), colors.bg_secondary)
            .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.settings_save_failed_banner),
            color = colors.text_secondary,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(R.string.retry),
            color = colors.accent_blue,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .padding(start = AsterSpacing.md)
                .clickable { vm.retry_preferences_save() },
        )
    }
    }
}

@Composable
internal fun section_label(text: String) {
    val colors = AsterMaterial.colors
    Text(
        text = text,
        color = colors.text_tertiary,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.settings_search_anchor(text).padding(
            start = AsterSpacing.xs,
            end = AsterSpacing.xs,
            top = AsterSpacing.xl,
            bottom = AsterSpacing.sm,
        ),
    )
}

@Composable
internal fun settings_row_gap(modifier: Modifier = Modifier) {
    val colors = AsterMaterial.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(settings_row_gap_height)
            .page_punch(colors),
    )
}

@Composable
internal fun settings_group(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (title != null) section_label(title)
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = settings_group_inset),
                content = content,
            )
        }
    }
}

@Composable
internal fun settings_toggle_row(
    title: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    info_title: String? = null,
    info_description: String? = null,
    test_tag: String? = null,
    icon: ImageVector? = null,
    on_change: (Boolean) -> Unit,
) {
    val colors = AsterMaterial.colors
    val view = androidx.compose.ui.platform.LocalView.current
    Row(
        modifier = modifier
            .settings_search_anchor(title, subtitle)
            .fillMaxWidth()
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                indication = androidx.compose.material3.ripple(),
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                onValueChange = { value ->
                    view.aster_perform_haptic(
                        if (value) aster_haptic.toggle_on else aster_haptic.toggle_off,
                    )
                    on_change(value)
                },
            )
            .then(if (test_tag != null) Modifier.testTag(test_tag) else Modifier)
            .heightIn(min = settings_row_min_height)
            .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) colors.text_secondary else colors.text_tertiary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(AsterSpacing.md))
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    color = if (enabled) colors.text_primary else colors.text_tertiary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (info_title != null && info_description != null) {
                    Spacer(Modifier.width(AsterSpacing.xs))
                    info_dialog_button(title = info_title, description = info_description)
                }
            }
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    color = colors.text_tertiary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Spacer(Modifier.width(AsterSpacing.md))
        org.astermail.android.design.components.AsterSwitch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
    }
}

@Composable
internal fun choice_group_title(text: String, subtitle: String? = null) {
    val colors = AsterMaterial.colors
    Column(
        modifier = Modifier.settings_search_anchor(text, subtitle).padding(
            start = AsterSpacing.lg,
            end = AsterSpacing.lg,
            top = AsterSpacing.md,
            bottom = AsterSpacing.xs,
        ),
    ) {
        Text(
            text = text,
            color = colors.text_tertiary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                color = colors.text_tertiary,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

private fun choice_row_fill(colors: AsterSemanticColors, selected: Boolean): Color = when {
    !selected -> Color.Transparent
    !colors.is_glass -> colors.bg_selected
    else -> colors.bg_selected.copy(alpha = 0.34f)
}

@Composable
internal fun choice_option_row(
    label: String,
    selected: Boolean,
    subtitle: String? = null,
    enabled: Boolean = true,
    multi_select: Boolean = false,
    label_font_family: FontFamily? = null,
    test_tag: String? = null,
    leading: (@Composable () -> Unit)? = null,
    shape: androidx.compose.ui.graphics.Shape = androidx.compose.ui.graphics.RectangleShape,
    bordered: Boolean = false,
    on_click: () -> Unit,
) {
    val colors = AsterMaterial.colors
    val interaction = if (multi_select) {
        Modifier.toggleable(value = selected, enabled = enabled, role = Role.Checkbox, onValueChange = { on_click() })
    } else {
        Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = on_click)
    }
    Row(
        modifier = Modifier
            .settings_search_anchor(label, subtitle)
            .fillMaxWidth()
            .clip(shape)
            .then(
                if (bordered) {
                    Modifier.border(
                        1.dp,
                        aster_animate_color(if (selected) colors.accent_blue else colors.border_secondary, "choice_row_border").value,
                        shape,
                    )
                } else {
                    Modifier
                },
            )
            .then(interaction)
            .background(aster_animate_color(choice_row_fill(colors, selected), "choice_row_fill").value)
            .then(if (test_tag != null) Modifier.testTag(test_tag) else Modifier)
            .heightIn(min = 54.dp)
            .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        choice_indicator(selected = selected, enabled = enabled, multi_select = multi_select)
        Spacer(Modifier.width(AsterSpacing.md))
        if (leading != null) {
            leading()
            Spacer(Modifier.width(AsterSpacing.md))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = if (enabled) colors.text_primary else colors.text_tertiary,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                fontFamily = label_font_family,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    color = colors.text_tertiary,
                    fontSize = 13.sp,
                    fontFamily = label_font_family,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun choice_indicator(selected: Boolean, enabled: Boolean, multi_select: Boolean) {
    val colors = AsterMaterial.colors
    val accent = if (enabled) colors.accent_blue else colors.accent_blue.copy(alpha = 0.4f)
    val ring = if (enabled) colors.text_tertiary else colors.text_tertiary.copy(alpha = 0.4f)
    val shape = if (multi_select) RoundedCornerShape(6.dp) else CircleShape
    val fill by aster_animate_color(if (selected && multi_select) accent else Color.Transparent, "choice_indicator_fill")
    val border_color by aster_animate_color(if (selected) accent else ring, "choice_indicator_ring")
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(shape)
            .background(fill)
            .border(2.dp, border_color, shape),
        contentAlignment = Alignment.Center,
    ) {
        AsterIconSwap(target_state = selected, label = "choice_indicator_mark") { shown ->
            if (shown && multi_select) {
                Icon(
                    imageVector = TablerIcons.Check,
                    contentDescription = null,
                    tint = colors.on_accent,
                    modifier = Modifier.size(14.dp),
                )
            } else if (shown) {
                Box(modifier = Modifier.size(11.dp).background(accent, CircleShape))
            } else {
                Box(modifier = Modifier.size(11.dp))
            }
        }
    }
}

@Composable
internal fun section_header_action(
    title: String,
    action_label: String,
    enabled: Boolean,
    on_click: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .settings_search_anchor(title)
            .fillMaxWidth()
            .padding(top = AsterSpacing.md, bottom = AsterSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = colors.text_tertiary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(AsterSpacing.sm))
        Text(
            text = action_label,
            color = if (enabled) colors.danger else colors.text_muted,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(AsterShapes.control)
                .then(if (enabled) Modifier.clickable(onClick = on_click) else Modifier)
                .padding(horizontal = AsterSpacing.sm, vertical = 3.dp),
        )
    }
}

internal val info_dialog_button_size = 24.dp

@Composable
internal fun info_dialog_button(title: String, description: String, content_description: String? = null) {
    val colors = AsterMaterial.colors
    var show by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .size(info_dialog_button_size)
            .clip(CircleShape)
            .clickable { show = true },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = TablerIcons.InfoCircle,
            contentDescription = content_description ?: stringResource(R.string.info),
            tint = colors.text_tertiary,
            modifier = Modifier.size(16.dp),
        )
    }
    if (show) {
        AsterAlertDialog(
            on_dismiss = { show = false },
            title = title,
            message = description,
            confirm_label = stringResource(R.string.got_it),
            on_confirm = { show = false },
        )
    }
}

@Composable
internal fun detail_row(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    on_click: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    info_title: String? = null,
    info_description: String? = null,
    info_content_description: String? = null,
    icon_tint: androidx.compose.ui.graphics.Color? = null,
    value: String? = null,
    leading: (@Composable () -> Unit)? = null,
    muted: Boolean = false,
    recommendation: String? = null,
    subtitle_min_lines: Int = 1,
    title_max_lines: Int = 2,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .settings_search_anchor(title, subtitle)
            .fillMaxWidth()
            .then(if (on_click != null) Modifier.clickable(onClick = on_click) else Modifier)
            .heightIn(min = settings_row_min_height)
            .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(AsterSpacing.md))
        } else if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = icon_tint ?: colors.text_secondary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(AsterSpacing.md))
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    color = if (muted) colors.text_tertiary else colors.text_primary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = title_max_lines,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (info_title != null && info_description != null) {
                    Spacer(Modifier.width(2.dp))
                    info_dialog_button(
                        title = info_title,
                        description = info_description,
                        content_description = info_content_description,
                    )
                }
            }
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    color = colors.text_tertiary,
                    fontSize = 13.sp,
                    minLines = subtitle_min_lines.coerceIn(1, 2),
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            if (recommendation != null) {
                recommendation_note(
                    text = recommendation,
                    modifier = Modifier.padding(top = AsterSpacing.xs),
                )
            }
        }
        if (value != null) {
            Spacer(Modifier.width(AsterSpacing.md))
            Text(
                text = value,
                color = colors.text_tertiary,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 148.dp),
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(AsterSpacing.sm))
            trailing()
        } else if (on_click != null) {
            Icon(
                imageVector = TablerIcons.ChevronRight,
                contentDescription = null,
                tint = colors.text_tertiary,
                modifier = Modifier.size(20.dp).mirror_in_rtl(),
            )
        }
    }
}

@Composable
internal fun recommendation_note(text: String, modifier: Modifier = Modifier) {
    val colors = AsterMaterial.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("recommendation_note"),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = TablerIcons.AlertTriangle,
            contentDescription = stringResource(R.string.action_recommended),
            tint = colors.warning,
            modifier = Modifier.padding(top = 1.dp).size(14.dp),
        )
        Spacer(Modifier.width(AsterSpacing.xs))
        Text(
            text = text,
            color = colors.warning,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
    }
}

@Composable
internal fun verified_badge(
    text: String = stringResource(R.string.verified),
    icon: ImageVector? = TablerIcons.Check,
) {
    tone_badge(
        text = text,
        tone = AsterMaterial.colors.success,
        icon = icon,
        modifier = Modifier.testTag("verified_badge"),
    )
}

@Composable
internal fun tone_badge(
    text: String,
    tone: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    icon_size: Dp = 11.dp,
) {
    val colors = AsterMaterial.colors
    val background = org.astermail.android.ui.mail.chip_background(tone, colors.bg_primary, colors.is_dark)
    val content = org.astermail.android.ui.mail.chip_content(tone, background, colors.is_dark)
    Row(
        modifier = modifier
            .background(background, AsterShapes.item)
            .padding(horizontal = AsterSpacing.sm, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(icon_size),
            )
            Spacer(Modifier.width(3.dp))
        }
        Text(
            text = text,
            color = content,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun v_gap(height: androidx.compose.ui.unit.Dp = AsterSpacing.md) {
    Spacer(Modifier.height(height))
}

internal const val settings_spinner_delay_ms = 400L

@Composable
internal fun settings_pending_spinner(padding: Dp = AsterSpacing.xxl) {
    var spinner_visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(settings_spinner_delay_ms)
        spinner_visible = true
    }
    Box(
        modifier = Modifier.fillMaxWidth().padding(padding),
        contentAlignment = Alignment.Center,
    ) {
        if (spinner_visible) {
            settings_load_spinner()
        } else {
            Spacer(Modifier.size(24.dp))
        }
    }
}

@Composable
internal fun settings_loading_row(title: String, icon: ImageVector? = null) {
    val colors = AsterMaterial.colors
    detail_row(
        title = title,
        subtitle = stringResource(R.string.loading),
        icon = icon,
        muted = true,
        trailing = {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                color = colors.text_tertiary,
                strokeWidth = 2.dp,
            )
        },
    )
}

@Composable
internal fun load_failed_card(message: String?, on_retry: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        AsterAlert(
            message = message ?: stringResource(R.string.something_went_wrong),
            title = stringResource(R.string.failed_to_load),
        )
        v_gap(AsterSpacing.md)
        AsterButton(label = stringResource(R.string.retry), onClick = on_retry)
    }
}

@Composable
internal fun error_banner(message: String) {
    AsterAlert(message = message)
}

@Composable
internal fun discard_changes_dialog(on_keep: () -> Unit, on_discard: () -> Unit) {
    org.astermail.android.design.components.AsterDialog(
        on_dismiss = on_keep,
        title = stringResource(R.string.contact_discard_changes_title),
    ) {
        org.astermail.android.design.components.AsterDialogOutlineButton(
            label = stringResource(R.string.contact_keep_editing),
            onClick = on_keep,
            modifier = Modifier.weight(1f),
        )
        org.astermail.android.design.components.AsterDialogDestructiveButton(
            label = stringResource(R.string.discard),
            onClick = on_discard,
            modifier = Modifier.weight(1f),
        )
    }
}
