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

package org.astermail.android.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.astermail.android.design.AsterIconSwap
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.SquircleShape

@Composable
fun RowScope.bottom_bar_action(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = AsterMaterial.colors.text_primary,
    test_tag: String? = null,
    on_click: () -> Unit,
) {
    val colors = AsterMaterial.colors
    val resolved_tint = if (enabled) tint else colors.text_muted
    Box(
        modifier = modifier
            .weight(1f)
            .heightIn(min = 48.dp)
            .clip(SquircleShape(18.dp))
            .clickable(enabled = enabled, onClick = on_click)
            .then(if (test_tag != null) Modifier.testTag(test_tag) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        AsterIconSwap(target_state = icon, label = "bottom_bar_action_icon") { shown_icon ->
            Icon(
                imageVector = shown_icon,
                contentDescription = label,
                tint = resolved_tint,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}
