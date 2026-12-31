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
package org.astermail.android.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.aster_spinner
import org.astermail.android.mail.ThreadMessageDecrypted
import org.astermail.android.mail.ThreadUiState
import org.astermail.android.ui.mail.attachments_awaiting_ids
import org.astermail.android.ui.mail.expected_attachment_count

internal enum class forward_files_state { listing, failed, ready }

internal fun forward_files_state_for(source: ThreadMessageDecrypted?, thread: ThreadUiState): forward_files_state {
    if (source == null) return if (thread.is_loading) forward_files_state.listing else forward_files_state.ready
    if (!thread.attachments[source.id].isNullOrEmpty()) return forward_files_state.ready
    if (thread.attachments_failed) {
        return if (expected_attachment_count(source) > 0) forward_files_state.failed else forward_files_state.ready
    }
    val awaiting = attachments_awaiting_ids(
        messages = listOf(source),
        loaded = thread.attachments,
        loading = thread.attachments_loading,
        settled = thread.attachments_settled,
        thread_loading = thread.is_loading,
        failed = false,
    )
    return if (source.id in awaiting) forward_files_state.listing else forward_files_state.ready
}

internal suspend fun <T> carry_forward_files(
    files: List<T>,
    still_wanted: () -> Boolean,
    carry: suspend (T) -> Boolean,
): T? {
    var failed: T? = null
    for (file in files) {
        if (!still_wanted()) break
        if (!carry(file)) failed = file
    }
    return failed
}

@Composable
internal fun forward_files_loading_row() {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.md),
        horizontalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        aster_spinner(modifier = Modifier.size(16.dp), color = colors.text_muted, stroke_width = 2.dp)
        Text(text = stringResource(R.string.loading), color = colors.text_secondary, fontSize = 13.sp)
    }
}
