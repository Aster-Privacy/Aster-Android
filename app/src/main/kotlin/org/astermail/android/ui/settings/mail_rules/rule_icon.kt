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

package org.astermail.android.ui.settings.mail_rules

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import compose.icons.TablerIcons
import compose.icons.tablericons.Bolt
import org.astermail.android.api.mail_rules.Action
import org.astermail.android.design.parse_hex_color_safe
import org.astermail.android.ui.common.default_custom_color
import org.astermail.android.ui.common.normalize_hex_color
import org.astermail.android.ui.mail.contrast_ratio

private const val min_icon_contrast = 3.0
private const val tint_steps = 20

internal val rule_icon_size = 18.dp

internal fun rule_icon(actions: List<Action>): ImageVector =
    actions.firstOrNull()?.let(::action_of)?.let(::action_icon) ?: TablerIcons.Bolt

internal fun rule_icon_tint(stored_color: String?, surface: Color, neutral: Color): Color {
    val hex = normalize_hex_color(stored_color) ?: return neutral
    if (hex == default_custom_color) return neutral
    val chosen = parse_hex_color_safe(hex) ?: return neutral
    val backdrop = surface.copy(alpha = 1f)
    val target = if (contrast_ratio(Color.White, backdrop) > contrast_ratio(Color.Black, backdrop)) {
        Color.White
    } else {
        Color.Black
    }
    return (0..tint_steps)
        .map { step -> lerp(chosen, target, step / tint_steps.toFloat()) }
        .firstOrNull { contrast_ratio(it, backdrop) >= min_icon_contrast }
        ?: target
}
