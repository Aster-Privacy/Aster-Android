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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import org.astermail.android.family.FamilyInvitesViewModel
import org.astermail.android.storage.StoredAccount

private const val session_settle_checks = 20
private const val session_settle_ms = 250L

@Composable
internal fun family_invites_host(
    vm: FamilyInvitesViewModel,
    is_signed_in: Boolean,
    accounts: List<StoredAccount>,
    on_sign_in: () -> Unit,
    on_create_account: () -> Unit,
    on_use_account: (StoredAccount) -> Unit,
    on_use_another: () -> Unit,
    on_joined: () -> Unit,
) {
    val controller = vm.controller
    val state by vm.state.collectAsStateWithLifecycle()
    val active_account_id by vm.active_account_id.collectAsStateWithLifecycle()
    val account_id = active_account_id.takeIf { is_signed_in }
    val lifecycle_owner = LocalLifecycleOwner.current
    val latest_on_joined by rememberUpdatedState(on_joined)

    LaunchedEffect(is_signed_in, account_id, state.link_serial) {
        if (is_signed_in && account_id == null) return@LaunchedEffect
        controller.set_account(account_id)
        lifecycle_owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            repeat(session_settle_checks) {
                if (controller.is_session_ready()) {
                    controller.resume()
                    controller.refresh()
                    return@repeatOnLifecycle
                }
                delay(session_settle_ms)
            }
        }
    }

    var seen_joined by remember { mutableIntStateOf(state.joined_serial) }
    LaunchedEffect(state.joined_serial) {
        if (state.joined_serial == seen_joined) return@LaunchedEffect
        seen_joined = state.joined_serial
        latest_on_joined()
    }

    val prompt = state.prompt ?: return
    if (state.account_id != account_id) return
    family_invite_dialog(
        prompt = prompt,
        other_accounts = accounts.filterNot { it.id == account_id },
        actions = family_invite_actions(
            on_dismiss = controller::dismiss,
            on_confirm = controller::confirm,
            on_retry = controller::retry,
            on_sign_in = {
                controller.close_keeping_link()
                on_sign_in()
            },
            on_create_account = {
                controller.close_keeping_link()
                on_create_account()
            },
            on_use_account = { account ->
                controller.close_keeping_link()
                on_use_account(account)
            },
            on_use_another = {
                controller.close_keeping_link()
                on_use_another()
            },
        ),
    )
}
