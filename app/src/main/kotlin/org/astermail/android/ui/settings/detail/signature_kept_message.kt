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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.astermail.android.R
import org.astermail.android.settings.SettingsViewModel

@Composable
internal fun address_delete_message(vm: SettingsViewModel, message: String, address_id: String): String {
    LaunchedEffect(address_id) { vm.load_signature() }
    val signatures by vm.signatures.collectAsStateWithLifecycle()
    val multi by vm.signature_multi.collectAsStateWithLifecycle()
    val has_signature = remember(address_id, signatures, multi) { vm.address_has_signature(address_id) }
    return if (has_signature) message + "\n\n" + stringResource(R.string.signature_stays_in_list) else message
}
