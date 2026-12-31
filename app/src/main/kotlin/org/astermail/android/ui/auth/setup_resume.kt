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

import android.content.Context

private const val setup_resume_prefs = "aster_setup_resume"
private const val account_key = "account"
private const val step_key = "step"
private const val source_key = "source"
private const val saved_at_key = "saved_at"
private const val recovery_required_key = "recovery_required"
private const val setup_resume_max_age_ms = 7L * 24L * 60L * 60L * 1000L

private val resumable_steps = setOf(
    RegisterStep.source,
    RegisterStep.bring_mail,
    RegisterStep.recovery_key,
    RegisterStep.recovery_email,
    RegisterStep.setup_mail,
    RegisterStep.plan,
)

data class setup_resume(
    val step: RegisterStep,
    val source: String?,
    val recovery_email_required: Boolean = false,
)

fun resumable_setup(
    account_id: String?,
    saved_account_id: String?,
    step_name: String?,
    source: String?,
    age_ms: Long,
    recovery_email_required: Boolean = false,
): setup_resume? {
    if (account_id == null || account_id != saved_account_id) return null
    if (age_ms !in 0..setup_resume_max_age_ms) return null
    val step = resumable_steps.firstOrNull { it.name == step_name } ?: return null
    return setup_resume(step, source, recovery_email_required)
}

fun load_setup_resume(context: Context, account_id: String?): setup_resume? {
    val prefs = context.getSharedPreferences(setup_resume_prefs, Context.MODE_PRIVATE)
    return resumable_setup(
        account_id = account_id,
        saved_account_id = prefs.getString(account_key, null),
        step_name = prefs.getString(step_key, null),
        source = prefs.getString(source_key, null),
        age_ms = System.currentTimeMillis() - prefs.getLong(saved_at_key, 0L),
        recovery_email_required = prefs.getBoolean(recovery_required_key, false),
    )
}

fun save_setup_resume(
    context: Context,
    account_id: String?,
    step: RegisterStep,
    source: String,
    recovery_email_required: Boolean = false,
) {
    if (account_id == null || step !in resumable_steps) return
    context.getSharedPreferences(setup_resume_prefs, Context.MODE_PRIVATE)
        .edit()
        .putString(account_key, account_id)
        .putString(step_key, step.name)
        .putString(source_key, source)
        .putBoolean(recovery_required_key, recovery_email_required)
        .putLong(saved_at_key, System.currentTimeMillis())
        .apply()
}

fun clear_setup_resume(context: Context) {
    context.getSharedPreferences(setup_resume_prefs, Context.MODE_PRIVATE).edit().clear().apply()
}
