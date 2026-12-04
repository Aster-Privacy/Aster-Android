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

package org.astermail.android.ui.auth

import compose.icons.TablerIcons
import compose.icons.tablericons.Lock
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.acrylic
import org.astermail.android.design.island_surface_color

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing

@Composable
fun RegisterGeneratingStep(extended_wait: Boolean = false) {
    val colors = AsterMaterial.colors
    onboarding_column {
        onboarding_title(
            title = stringResource(R.string.setting_up_account),
            subtitle = stringResource(R.string.onboarding_generating_subtitle),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .acrylic(colors, AsterShapes.island, island_surface_color(colors))
                .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            org.astermail.android.design.components.aster_spinner(
                color = colors.accent_blue,
                stroke_width = 2.dp,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(AsterSpacing.md))
            Text(
                text = stringResource(
                    if (extended_wait) R.string.registration_extended_wait else R.string.creating_encryption_keys,
                ),
                color = colors.text_primary,
                fontSize = 15.sp,
            )
        }
        Spacer(Modifier.height(AsterSpacing.md))
        onboarding_note(
            icon = TablerIcons.Lock,
            text = stringResource(R.string.onboarding_keys_note),
        )
    }
}
