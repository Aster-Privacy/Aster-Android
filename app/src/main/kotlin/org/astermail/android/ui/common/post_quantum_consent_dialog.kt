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

package org.astermail.android.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import org.astermail.android.R
import org.astermail.android.design.components.AsterDialog
import org.astermail.android.design.components.AsterDialogOutlineButton
import org.astermail.android.design.components.AsterDialogPrimaryButton

internal data class post_quantum_consent_groups(
    val downgraded: List<String>,
    val unverified: List<String>,
    val unavailable: List<String>,
)

internal fun group_post_quantum_consent(
    missing: List<String>,
    downgraded: List<String>,
    unverified: List<String>,
): post_quantum_consent_groups {
    fun key(address: String) = address.trim().lowercase()
    val named = downgraded.map(::key).toMutableSet()
    val unverified_only = unverified.filter { key(it) !in named }
    named += unverified_only.map(::key)
    return post_quantum_consent_groups(
        downgraded = downgraded,
        unverified = unverified_only,
        unavailable = missing.filter { key(it) !in named },
    )
}

@Composable
fun post_quantum_consent_dialog(
    missing: List<String>,
    downgraded: List<String>,
    unverified: List<String> = emptyList(),
    on_cancel: () -> Unit,
    on_send_anyway: () -> Unit,
) {
    val is_downgrade = downgraded.isNotEmpty()
    val is_unverified = !is_downgrade && unverified.isNotEmpty()
    val groups = group_post_quantum_consent(missing, downgraded, unverified)
    val message = listOf(
        R.string.post_quantum_downgrade_message to groups.downgraded,
        R.string.post_quantum_unverified_message to groups.unverified,
        R.string.post_quantum_unavailable_message to groups.unavailable,
    ).filter { it.second.isNotEmpty() }
        .map { (text, addresses) -> stringResource(text, addresses.joinToString(", ")) }
        .joinToString("\n\n")
    AsterDialog(
        on_dismiss = on_cancel,
        title = stringResource(
            when {
                is_downgrade -> R.string.post_quantum_downgrade_title
                is_unverified -> R.string.post_quantum_unverified_title
                else -> R.string.post_quantum_unavailable_title
            },
        ),
        message = message,
        footer = {
            AsterDialogOutlineButton(
                label = stringResource(R.string.cancel),
                onClick = on_cancel,
                modifier = Modifier.testTag("post_quantum_cancel"),
            )
            AsterDialogPrimaryButton(
                label = stringResource(R.string.post_quantum_send_anyway),
                onClick = on_send_anyway,
                modifier = Modifier.testTag("post_quantum_send_anyway"),
            )
        },
    )
}
