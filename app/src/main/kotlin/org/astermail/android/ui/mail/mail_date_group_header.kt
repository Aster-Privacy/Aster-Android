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

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.TablerIcons
import compose.icons.tablericons.ChevronDown
import org.astermail.android.R
import org.astermail.android.api.preferences.UserPreferences
import org.astermail.android.ui.theme.local_accessibility
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.aster_reduce_motion

internal val date_group_header_height = 36.dp
internal val date_group_chevron_size = 14.dp
internal val date_group_label_optical_offset = 0.5.dp
internal const val date_group_chevron_ms = 150

internal fun date_group_chevron_start(show_avatar: Boolean, avatar_size: Dp): Dp =
    if (show_avatar) {
        inbox_card_content_padding + avatar_size / 2 - date_group_chevron_size / 2
    } else {
        inbox_card_content_padding
    }

internal fun date_group_label_start(show_avatar: Boolean, avatar_size: Dp): Dp =
    if (show_avatar) {
        inbox_card_content_padding + avatar_size + AsterSpacing.md
    } else {
        inbox_card_content_padding + date_group_chevron_size + AsterSpacing.sm
    }

internal fun date_group_chevron_rotation(collapsed: Boolean, rtl: Boolean): Float = when {
    !collapsed -> 0f
    rtl -> 90f
    else -> -90f
}

private val date_group_label_style = TextStyle(
    fontSize = 13.sp,
    lineHeight = 16.sp,
    fontWeight = FontWeight.SemiBold,
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.Both,
    ),
)

@Composable
fun mail_date_group_header(
    key: MailDateGroupKey,
    collapsed: Boolean,
    show_avatar: Boolean,
    avatar_size: Dp,
    on_toggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AsterMaterial.colors
    val reduce = aster_reduce_motion()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val rotation by animateFloatAsState(
        targetValue = date_group_chevron_rotation(collapsed, rtl),
        animationSpec = tween(durationMillis = if (reduce) 0 else date_group_chevron_ms),
        label = "date_group_chevron",
    )
    val label = stringResource(key.label_res)
    val state_label = stringResource(if (collapsed) R.string.date_group_collapsed else R.string.date_group_expanded)
    val expand_label = stringResource(R.string.expand)
    val collapse_label = stringResource(R.string.collapse)
    val interaction_source = remember { MutableInteractionSource() }
    val chevron_start = date_group_chevron_start(show_avatar, avatar_size)
    val label_start = date_group_label_start(show_avatar, avatar_size)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = inbox_card_horizontal_margin),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(date_group_header_height)
                .clip(RoundedCornerShape(inbox_group_inner_corner))
                .clickable(
                    interactionSource = interaction_source,
                    indication = ripple(),
                    role = Role.Button,
                    onClickLabel = if (collapsed) expand_label else collapse_label,
                    onClick = on_toggle,
                )
                .semantics(mergeDescendants = true) {
                    heading()
                    stateDescription = state_label
                    if (collapsed) {
                        expand(expand_label) { on_toggle(); true }
                    } else {
                        collapse(collapse_label) { on_toggle(); true }
                    }
                }
                .padding(start = chevron_start, end = inbox_card_content_padding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = TablerIcons.ChevronDown,
                contentDescription = null,
                tint = colors.text_secondary,
                modifier = Modifier
                    .size(date_group_chevron_size)
                    .graphicsLayer { rotationZ = rotation },
            )
            Spacer(Modifier.width(label_start - chevron_start - date_group_chevron_size))
            Text(
                text = label,
                style = date_group_label_style,
                color = colors.text_secondary,
                maxLines = 1,
                modifier = Modifier.offset(y = date_group_label_optical_offset),
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Stable
class InboxDateState(
    val visible: List<ThreadRow>,
    val entries: List<InboxListEntry>,
    private val collapse: MailDateGroupCollapse,
    private val scope: String,
) {
    fun toggle(group: MailDateGroup, listed: List<ThreadRow>, folder_scope_selected: Boolean): Set<String> {
        val collapsing = group.key !in collapse.collapsed(scope)
        val dropped = date_group_deselect_ids(group, listed, collapsing, folder_scope_selected)
        collapse.toggle(scope, group.key)
        return dropped
    }

    fun select_all_engaged(select_all_active: Boolean, selected_count: Int): Boolean =
        select_all_active || (visible.isNotEmpty() && selected_count >= visible.size)
}

internal fun plain_inbox_entries(rows: List<ThreadRow>): List<InboxListEntry> =
    rows.mapIndexed { index, thread ->
        InboxListEntry.Row(thread, index, is_first = index == 0, is_last = index == rows.lastIndex)
    }

@Composable
fun remember_inbox_date_state(
    listed: List<ThreadRow>,
    enabled: Boolean,
    folder: String,
    sort_mode: InboxSortMode,
    scope: String,
): InboxDateState {
    val collapse = remember { MailDateGroupCollapse() }
    val applies = inbox_date_headers_apply(enabled = enabled, folder = folder, sort_mode = sort_mode)
    val generation = AsterTimePreferences.generation
    val layout = remember(listed, applies, sort_mode, generation) {
        if (applies) {
            inbox_date_layout(
                rows = listed,
                now_ms = System.currentTimeMillis(),
                zone = AsterTimePreferences.account_zone_id(),
                first_day = calendar_day_to_day_of_week(AsterTimePreferences.first_day_of_week()),
                oldest_first = sort_mode == InboxSortMode.oldest,
            )
        } else {
            null
        }
    }
    val collapsed = collapse.collapsed(scope)
    return remember(listed, layout, collapsed, scope) {
        val view = layout?.let { inbox_date_view(listed, it, collapsed) }
        if (view != null) {
            InboxDateState(view.visible, view.entries, collapse, scope)
        } else {
            InboxDateState(listed, plain_inbox_entries(listed), collapse, scope)
        }
    }
}

@Composable
fun inbox_date_group_header(
    entry: InboxListEntry.Header,
    prefs: UserPreferences?,
    geometry: SkeletonGeometry?,
    on_toggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val show_avatar = prefs?.show_profile_pictures ?: (geometry?.show_avatar != false)
    val density = prefs?.mail_list_density ?: geometry?.list_density
    val metrics = inbox_row_metrics(density, local_accessibility.current.compact_mode)
    mail_date_group_header(
        key = entry.group.key,
        collapsed = entry.collapsed,
        show_avatar = show_avatar,
        avatar_size = metrics.avatar_size,
        on_toggle = on_toggle,
        modifier = modifier,
    )
}
