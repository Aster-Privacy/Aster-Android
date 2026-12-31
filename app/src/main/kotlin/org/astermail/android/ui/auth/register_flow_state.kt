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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import org.astermail.android.auth.NEW_SIGNUP_DOMAIN

enum class RegisterStep {
    email,
    password,
    generating,
    source,
    bring_mail,
    recovery_key,
    recovery_email,
    setup_mail,
    plan,
    install_limit,
}

class RegisterFlowState(
    val step: MutableState<RegisterStep>,
    val username: MutableState<String>,
    val display_name: MutableState<String>,
    val email_domain: MutableState<String>,
    val email_domain_chosen: MutableState<Boolean>,
    val password: MutableState<String>,
    val confirm_password: MutableState<String>,
    val remember_me: MutableState<Boolean>,
    val recovery_email: MutableState<String>,
    val saved_recovery_email: MutableState<String>,
    val recovery_email_required: MutableState<Boolean>,
    val captcha_token: MutableState<String?>,
    val address_slots: List<register_address_slot>,
)

class register_address_slot(
    value: String = "",
    domain: String? = null,
    added: Boolean = false,
) {
    var value by mutableStateOf(value)
    var domain by mutableStateOf(domain)
    var error by mutableStateOf<String?>(null)
    var added by mutableStateOf(added)
}

private const val register_address_slot_count = 3

private val register_address_slots_saver = listSaver<List<register_address_slot>, Any?>(
    save = { slots -> slots.flatMap { listOf(it.value, it.domain, it.added) } },
    restore = { saved ->
        saved.chunked(3).map { (value, domain, added) ->
            register_address_slot(value as String, domain as String?, added as Boolean)
        }
    },
)

@Composable
fun remember_register_flow_state(first_step: RegisterStep = RegisterStep.email): RegisterFlowState {
    val step = rememberSaveable { mutableStateOf(first_step) }
    val username = rememberSaveable { mutableStateOf("") }
    val display_name = rememberSaveable { mutableStateOf("") }
    val email_domain = rememberSaveable { mutableStateOf(NEW_SIGNUP_DOMAIN) }
    val email_domain_chosen = rememberSaveable { mutableStateOf(false) }
    val password = remember { mutableStateOf("") }
    val confirm_password = remember { mutableStateOf("") }
    val remember_me = rememberSaveable { mutableStateOf(true) }
    val recovery_email = rememberSaveable { mutableStateOf("") }
    val saved_recovery_email = rememberSaveable { mutableStateOf("") }
    val recovery_email_required = rememberSaveable { mutableStateOf(false) }
    val captcha_token = remember { mutableStateOf<String?>(null) }
    val address_slots = rememberSaveable(saver = register_address_slots_saver) {
        List(register_address_slot_count) { register_address_slot() }
    }
    return RegisterFlowState(
        step,
        username,
        display_name,
        email_domain,
        email_domain_chosen,
        password,
        confirm_password,
        remember_me,
        recovery_email,
        saved_recovery_email,
        recovery_email_required,
        captcha_token,
        address_slots,
    )
}

fun previous_register_step(step: RegisterStep): RegisterStep? = when (step) {
    RegisterStep.password -> RegisterStep.email
    RegisterStep.bring_mail -> RegisterStep.source
    RegisterStep.install_limit -> RegisterStep.password
    RegisterStep.email,
    RegisterStep.generating,
    RegisterStep.source,
    RegisterStep.recovery_key,
    RegisterStep.recovery_email,
    RegisterStep.setup_mail,
    RegisterStep.plan,
    -> null
}

fun step_progress(step: RegisterStep): Float {
    val order = RegisterStep.values().filter { it != RegisterStep.install_limit }
    val idx = order.indexOf(step).coerceAtLeast(0)
    return (idx + 1).toFloat() / order.size.toFloat()
}
