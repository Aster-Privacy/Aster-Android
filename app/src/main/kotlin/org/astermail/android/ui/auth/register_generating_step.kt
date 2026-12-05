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

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.TablerIcons
import compose.icons.tablericons.Check
import kotlinx.coroutines.delay
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.aster_spinner
import org.astermail.android.ui.settings.detail.settings_group
import org.astermail.android.ui.settings.detail.settings_row_gap

private val setup_stage_labels = listOf(
    R.string.setup_stage_keys,
    R.string.setup_stage_lock,
    R.string.setup_stage_inbox,
)

private const val setup_stage_step_ms = 1400L

@Composable
fun RegisterGeneratingStep(
    extended_wait: Boolean = false,
    initial_stage: Int = 0,
) {
    var active_stage by remember { mutableIntStateOf(initial_stage) }
    LaunchedEffect(Unit) {
        while (active_stage < setup_stage_labels.lastIndex) {
            delay(setup_stage_step_ms)
            active_stage += 1
        }
    }
    onboarding_column {
        onboarding_title(
            title = stringResource(R.string.setting_up_account),
            subtitle = stringResource(R.string.onboarding_generating_subtitle),
        )
        settings_group(
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            setup_stage_labels.forEachIndexed { index, label ->
                if (index > 0) settings_row_gap()
                setup_stage_row(
                    label = stringResource(label),
                    state = when {
                        index < active_stage -> setup_stage_state.done
                        index == active_stage -> setup_stage_state.active
                        else -> setup_stage_state.pending
                    },
                )
            }
        }
        Spacer(Modifier.height(AsterSpacing.lg))
        Text(
            text = stringResource(
                if (extended_wait) R.string.registration_extended_wait else R.string.onboarding_keys_note,
            ),
            color = AsterMaterial.colors.text_tertiary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private enum class setup_stage_state { done, active, pending }

@Composable
private fun setup_stage_row(label: String, state: setup_stage_state) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        Box(modifier = Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            AnimatedContent(
                targetState = state,
                transitionSpec = {
                    (scaleIn(spring(dampingRatio = 0.55f, stiffness = 500f), initialScale = 0.4f) + fadeIn(tween(160)))
                        .togetherWith(fadeOut(tween(120)))
                },
                label = "setup_stage_indicator",
            ) { shown ->
                when (shown) {
                    setup_stage_state.done -> Box(
                        modifier = Modifier
                            .size(22.dp)
                            .background(colors.accent_blue, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = TablerIcons.Check,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    setup_stage_state.active -> aster_spinner(
                        color = colors.accent_blue,
                        stroke_width = 2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                    setup_stage_state.pending -> Box(
                        modifier = Modifier
                            .size(20.dp)
                            .border(1.5.dp, colors.border_secondary, CircleShape),
                    )
                }
            }
        }
        Spacer(Modifier.width(AsterSpacing.md))
        val label_color by animateColorAsState(
            targetValue = when (state) {
                setup_stage_state.pending -> colors.text_muted
                setup_stage_state.active -> colors.text_primary
                setup_stage_state.done -> colors.text_secondary
            },
            animationSpec = tween(220),
            label = "setup_stage_label",
        )
        Text(
            text = label,
            color = label_color,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = if (state == setup_stage_state.active) FontWeight.Medium else FontWeight.Normal,
        )
    }
}
