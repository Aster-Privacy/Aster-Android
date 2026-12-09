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

package org.astermail.android.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.TablerIcons
import compose.icons.tablericons.ShieldCheck
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterSecondaryButton
import org.astermail.android.design.tonal_surface_color

@Composable
fun billing_alert(
    icon: ImageVector,
    accent: Color,
    title: String?,
    body: String,
    action_label: String?,
    on_action: (() -> Unit)?,
    is_loading: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = AsterMaterial.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(AsterShapes.island)
            .background(tonal_surface_color(colors, accent))
            .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.padding(top = 1.dp).size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                if (title != null) {
                    Text(
                        text = title,
                        color = colors.text_primary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 18.sp,
                    )
                    Spacer(Modifier.height(2.dp))
                }
                Text(
                    text = body,
                    color = if (title != null) colors.text_secondary else colors.text_primary,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                )
            }
        }
        if (action_label != null && on_action != null) {
            Spacer(Modifier.height(AsterSpacing.xs))
            AsterSecondaryButton(
                label = action_label,
                onClick = on_action,
                enabled = !is_loading,
                is_loading = is_loading,
            )
        }
    }
}

@Composable
fun renewal_approval_banner(on_approve: () -> Unit, modifier: Modifier = Modifier) {
    billing_alert(
        icon = TablerIcons.ShieldCheck,
        accent = AsterMaterial.colors.accent_blue,
        title = null,
        body = stringResource(R.string.billing_confirm_body),
        action_label = stringResource(R.string.billing_confirm_action),
        on_action = on_approve,
        modifier = modifier,
    )
}
