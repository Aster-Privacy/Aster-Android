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

import androidx.annotation.StringRes
import org.astermail.android.R
import org.astermail.android.api.ApiError
import org.astermail.android.api.imports.JobSummary

data class ImportJobActions(
    val can_pause: Boolean = false,
    val can_resume: Boolean = false,
    val can_cancel: Boolean = false,
    val can_retry: Boolean = false,
)

enum class ImportJobCommand { PAUSE, RESUME, CANCEL, RETRY }

private val active_import_states = setOf("queued", "running")
private val paused_import_states = setOf("paused", "paused_quota")

fun import_job_actions(state: String, dead_letter: Long): ImportJobActions {
    val s = state.lowercase()
    val finished = s == "done" || s == "cancelled"
    return ImportJobActions(
        can_pause = s in active_import_states,
        can_resume = s in paused_import_states,
        can_cancel = s in active_import_states || s in paused_import_states || s == "needs_reauth",
        can_retry = !finished && dead_letter > 0,
    )
}

fun import_jobs_need_polling(jobs: List<JobSummary>): Boolean =
    jobs.any { it.state.lowercase() in active_import_states }

@StringRes
fun import_command_error(command: ImportJobCommand, t: Throwable): Int = when (t) {
    is ApiError.NetworkError -> R.string.import_error_offline
    is ApiError.Conflict, is ApiError.NotFoundError -> R.string.import_job_state_changed
    else -> when (command) {
        ImportJobCommand.PAUSE -> R.string.import_pause_failed
        ImportJobCommand.RESUME -> R.string.import_resume_failed
        ImportJobCommand.CANCEL -> R.string.import_cancel_failed
        ImportJobCommand.RETRY -> R.string.import_retry_error
    }
}
