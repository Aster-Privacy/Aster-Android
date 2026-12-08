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

package org.astermail.android.ui.compose

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.aster_fade_in
import org.astermail.android.design.aster_fade_out

internal enum class draft_save_status { idle, saving, saved, failed }

internal const val DRAFT_SAVED_STATUS_VISIBLE_MS = 2000L

@StringRes
internal fun draft_save_status_label(status: draft_save_status): Int? = when (status) {
    draft_save_status.idle -> null
    draft_save_status.saving -> R.string.saving
    draft_save_status.saved -> R.string.saved
    draft_save_status.failed -> R.string.save_failed
}

internal fun draft_save_status_is_error(status: draft_save_status): Boolean =
    status == draft_save_status.failed

internal fun draft_save_status_clears_after_ms(status: draft_save_status): Long? =
    if (status == draft_save_status.saved) DRAFT_SAVED_STATUS_VISIBLE_MS else null

@StringRes
internal fun draft_indicator_label(status: draft_save_status, has_saved_draft: Boolean): Int? =
    draft_save_status_label(status) ?: if (has_saved_draft) R.string.sender_draft else null

@Composable
internal fun ColumnScope.draft_status_indicator(
    status: draft_save_status,
    has_saved_draft: Boolean,
    reduce_motion: Boolean,
    start_padding: Boolean,
) {
    val colors = AsterMaterial.colors
    val label = draft_indicator_label(status, has_saved_draft)
    AnimatedVisibility(
        visible = label != null,
        enter = aster_fade_in(reduce_motion),
        exit = aster_fade_out(reduce_motion),
    ) {
        Text(
            text = label?.let { stringResource(it) }.orEmpty(),
            style = MaterialTheme.typography.labelSmall,
            color = if (draft_save_status_is_error(status)) colors.danger else colors.text_muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = if (start_padding) 6.dp else 0.dp),
        )
    }
}
