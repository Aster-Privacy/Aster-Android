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
import compose.icons.tablericons.ArrowLeft

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.acrylic
import org.astermail.android.design.components.AsterIconButton
import org.astermail.android.design.island_surface_color

internal enum class onboarding_phase { account, security, plan }

internal fun onboarding_phase_of(step: RegisterStep): onboarding_phase = when (step) {
    RegisterStep.email, RegisterStep.password -> onboarding_phase.account
    RegisterStep.generating, RegisterStep.recovery_key -> onboarding_phase.security
    RegisterStep.plan, RegisterStep.install_limit -> onboarding_phase.plan
}

@Composable
internal fun onboarding_header(
    phase: onboarding_phase,
    show_back: Boolean,
    on_back: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AsterSpacing.xxl),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (show_back) {
                AsterIconButton(
                    icon = TablerIcons.ArrowLeft,
                    auto_mirror = true,
                    content_description = stringResource(R.string.back),
                    onClick = on_back,
                    tint = colors.text_primary,
                    icon_size = 24,
                )
                Spacer(Modifier.width(AsterSpacing.sm))
            }
            Image(
                painter = org.astermail.android.ui.common.cached_raster_painter(R.drawable.aster_wordmark),
                contentDescription = null,
                modifier = Modifier.height(28.dp),
            )
        }
        Spacer(Modifier.height(AsterSpacing.sm))
        onboarding_phase_progress(current = phase)
    }
}

@Composable
private fun onboarding_phase_progress(current: onboarding_phase) {
    val colors = AsterMaterial.colors
    val phases = listOf(
        onboarding_phase.account to stringResource(R.string.onboarding_phase_account),
        onboarding_phase.security to stringResource(R.string.onboarding_phase_security),
        onboarding_phase.plan to stringResource(R.string.onboarding_phase_plan),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
    ) {
        phases.forEach { (phase, label) ->
            val reached = phase.ordinal <= current.ordinal
            val is_current = phase == current
            Column(modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(
                            if (reached) colors.accent_blue else colors.border_secondary,
                            CircleShape,
                        ),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = label,
                    color = if (is_current) colors.text_primary else colors.text_muted,
                    fontSize = 12.sp,
                    fontWeight = if (is_current) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun onboarding_title(
    title: String,
    subtitle: String? = null,
) {
    val colors = AsterMaterial.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            color = colors.text_primary,
            fontSize = 24.sp,
            lineHeight = 30.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.3).sp,
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(AsterSpacing.sm))
            Text(
                text = subtitle,
                color = colors.text_secondary,
                fontSize = 15.sp,
                lineHeight = 21.sp,
            )
        }
        Spacer(Modifier.height(AsterSpacing.xl))
    }
}

@Composable
internal fun onboarding_column(
    content: @Composable ColumnScope.() -> Unit,
) {
    auth_centered_column(
        vertical_padding = AsterSpacing.lg,
        horizontal_alignment = Alignment.Start,
        vertical_arrangement = Arrangement.Top,
        content = content,
    )
}

@Composable
internal fun onboarding_note(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .acrylic(colors, AsterShapes.island, island_surface_color(colors))
            .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.md),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.text_secondary,
            modifier = Modifier.padding(top = 2.dp).size(16.dp),
        )
        Spacer(Modifier.width(AsterSpacing.md))
        Text(
            text = text,
            color = colors.text_secondary,
            fontSize = 13.5.sp,
            lineHeight = 19.sp,
        )
    }
}

@Composable
internal fun onboarding_text_link(
    label: String,
    on_click: () -> Unit,
    enabled: Boolean = true,
) {
    val colors = AsterMaterial.colors
    Text(
        text = label,
        color = colors.text_secondary,
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = on_click)
            .padding(vertical = AsterSpacing.md),
    )
}
