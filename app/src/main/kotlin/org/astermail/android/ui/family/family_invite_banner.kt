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

package org.astermail.android.ui.family

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.astermail.android.R
import org.astermail.android.api.family.FamilyInvitation
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterCard
import org.astermail.android.design.components.AsterCompactButton
import org.astermail.android.design.control_surface_color

@Composable
fun family_invite_banner(
    invitation: FamilyInvitation,
    is_busy: Boolean,
    on_accept: () -> Unit,
    on_decline: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = AsterMaterial.colors
    AsterCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.xs),
    ) {
        Column(Modifier.padding(start = 16.dp, bottom = 14.dp)) {
            invite_heading(invitation)
            Column(Modifier.padding(end = 16.dp)) {
                invite_plan_line(invitation.plan_name, invitation.allocated_storage_bytes)?.let { line ->
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = line,
                        color = colors.text_secondary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
                Spacer(Modifier.height(12.dp))
                invite_buttons(is_busy = is_busy, can_accept = true, on_accept = on_accept, on_decline = on_decline)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun invite_buttons(
    is_busy: Boolean,
    can_accept: Boolean,
    on_accept: () -> Unit,
    on_decline: () -> Unit,
) {
    val colors = AsterMaterial.colors
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
    ) {
        if (can_accept) {
            AsterCompactButton(
                label = stringResource(R.string.accept),
                onClick = on_accept,
                enabled = !is_busy,
                is_loading = is_busy,
            )
        }
        AsterCompactButton(
            label = stringResource(R.string.family_invite_decline),
            onClick = on_decline,
            enabled = !is_busy,
            fill = control_surface_color(colors),
            content_color = colors.text_primary,
        )
    }
}
