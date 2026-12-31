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

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.aster_reduce_motion
import org.astermail.android.design.components.aster_spinner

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
    val colors = AsterMaterial.colors
    val reduce_motion = aster_reduce_motion()
    var active_stage by remember { mutableIntStateOf(initial_stage) }
    LaunchedEffect(Unit) {
        while (active_stage < setup_stage_labels.lastIndex) {
            delay(setup_stage_step_ms)
            active_stage += 1
        }
    }
    val progress by animateFloatAsState(
        targetValue = (active_stage + 1f) / (setup_stage_labels.size + 1f),
        animationSpec = tween(if (reduce_motion) 0 else 1100),
        label = "setup_progress",
    )
    onboarding_column {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            onboarding_title(
                title = stringResource(R.string.setting_up_account),
                subtitle = stringResource(setup_stage_labels[active_stage]),
            )
        }
        aster_spinner(
            color = colors.accent_blue,
            stroke_width = 3.dp,
            modifier = Modifier.size(36.dp).align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(AsterSpacing.xl))
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
            color = colors.accent_blue,
            trackColor = colors.text_primary.copy(alpha = 0.10f),
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
        Spacer(Modifier.height(AsterSpacing.lg))
        Text(
            text = stringResource(
                if (extended_wait) R.string.registration_extended_wait else R.string.onboarding_keys_note,
            ),
            color = colors.text_tertiary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
