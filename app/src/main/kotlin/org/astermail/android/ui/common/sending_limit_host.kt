// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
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

package org.astermail.android.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import org.astermail.android.R
import org.astermail.android.account.SendingLimitMonitor
import org.astermail.android.api.SendingLimitBus
import org.astermail.android.billing.open_billing_in_app
import org.astermail.android.design.components.AsterDialog
import org.astermail.android.design.components.AsterDialogOutlineButton
import org.astermail.android.design.components.AsterDialogPrimaryButton

@HiltViewModel
class SendingLimitViewModel @Inject constructor(private val monitor: SendingLimitMonitor) : ViewModel() {
    fun start() = monitor.start()
}

internal object sending_limit_dialog_state {
    var is_open by mutableStateOf(false)
}

@Composable
fun sending_limit_host(view_model: SendingLimitViewModel = hiltViewModel()) {
    val context = LocalContext.current
    LaunchedEffect(view_model) { view_model.start() }
    sending_limit_surface(on_upgrade = { open_billing_in_app(context) })
}

@Composable
internal fun sending_limit_surface(on_upgrade: () -> Unit) {
    val lifecycle_state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (!lifecycle_state.isAtLeast(Lifecycle.State.RESUMED)) return

    val limit by SendingLimitBus.state.collectAsStateWithLifecycle()
    val message = stringResource(R.string.sending_limited_title)
    val upgrade_label = stringResource(R.string.upgrade)
    val details_label = stringResource(R.string.alias_panel_details_title)

    LaunchedEffect(Unit) { SendingLimitBus.request_refresh() }
    LaunchedEffect(message, upgrade_label, details_label) {
        SendingLimitBus.notices.collect {
            app_toast.show(
                TopToastState(
                    message = message,
                    undo_label = if (SendingLimitBus.state.value.can_verify_by_upgrade) upgrade_label else details_label,
                    on_undo = { sending_limit_dialog_state.is_open = true },
                    duration_ms = toast_action_duration_ms,
                ),
            )
        }
    }

    if (sending_limit_dialog_state.is_open) {
        sending_limit_dialog(
            can_verify_by_upgrade = limit.can_verify_by_upgrade,
            on_dismiss = { sending_limit_dialog_state.is_open = false },
            on_upgrade = {
                sending_limit_dialog_state.is_open = false
                on_upgrade()
            },
        )
    }
}

@Composable
internal fun sending_limit_dialog(
    can_verify_by_upgrade: Boolean,
    on_dismiss: () -> Unit,
    on_upgrade: () -> Unit,
) {
    AsterDialog(
        on_dismiss = on_dismiss,
        title = stringResource(R.string.sending_limited_title),
        message = if (can_verify_by_upgrade) {
            stringResource(R.string.sending_limited_body_upgrade)
        } else {
            stringResource(R.string.sending_limited_body)
        },
        footer = {
            if (can_verify_by_upgrade) {
                AsterDialogOutlineButton(label = stringResource(R.string.upgrade_not_now), onClick = on_dismiss)
                AsterDialogPrimaryButton(
                    label = stringResource(R.string.sending_limited_upgrade_action),
                    onClick = on_upgrade,
                )
            } else {
                AsterDialogPrimaryButton(label = stringResource(R.string.close), onClick = on_dismiss)
            }
        },
    )
}
