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

package org.astermail.android.ui.settings.detail

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import org.astermail.android.R
import org.astermail.android.design.components.AsterCard

internal const val SENT_COPIES_TOGGLE_TAG = "save_sent_copies_toggle"

@Composable
internal fun sent_mail_section(
    saves_sent_copies: Boolean,
    available: Boolean,
    on_change: (Boolean) -> Unit,
) {
    section_label(stringResource(R.string.sent_mail_section))
    AsterCard(modifier = Modifier.fillMaxWidth()) {
        settings_toggle_row(
            title = stringResource(R.string.save_sent_copies),
            subtitle = stringResource(R.string.save_sent_copies_subtitle),
            checked = saves_sent_copies,
            enabled = available,
            test_tag = SENT_COPIES_TOGGLE_TAG,
            on_change = on_change,
        )
    }
}
