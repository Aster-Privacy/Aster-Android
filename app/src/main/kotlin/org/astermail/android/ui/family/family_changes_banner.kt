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
import androidx.compose.ui.unit.sp
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterCard
import org.astermail.android.design.components.AsterCompactButton
import org.astermail.android.design.control_surface_color

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun family_changes_banner(on_review: () -> Unit, on_dismiss: () -> Unit) {
    val colors = AsterMaterial.colors
    AsterCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.xs),
    ) {
        Column(Modifier.padding(AsterSpacing.lg)) {
            Text(
                text = stringResource(R.string.family_changes_notice_title),
                color = colors.text_primary,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(AsterSpacing.md))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
                verticalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
            ) {
                AsterCompactButton(
                    label = stringResource(R.string.family_changes_notice_review),
                    onClick = on_review,
                )
                AsterCompactButton(
                    label = stringResource(R.string.family_invite_not_now),
                    onClick = on_dismiss,
                    fill = control_surface_color(colors),
                    content_color = colors.text_primary,
                )
            }
        }
    }
}
