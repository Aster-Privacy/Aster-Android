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

import org.astermail.android.R
import org.astermail.android.api.ApiError
import org.astermail.android.api.imports.JobSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportJobControlsTest {

    @Test
    fun `a running import offers pause and cancel but not resume`() {
        for (state in listOf("queued", "running")) {
            assertEquals(ImportJobActions(can_pause = true, can_cancel = true), import_job_actions(state, 0))
        }
    }

    @Test
    fun `a paused import offers resume and cancel instead of pause`() {
        for (state in listOf("paused", "paused_quota")) {
            assertEquals(ImportJobActions(can_resume = true, can_cancel = true), import_job_actions(state, 0))
        }
    }

    @Test
    fun `finished and canceled imports offer no controls`() {
        for (state in listOf("done", "cancelled")) {
            assertEquals(ImportJobActions(), import_job_actions(state, 4))
        }
    }

    @Test
    fun `retry follows dead letters rather than the failed count`() {
        assertFalse(import_job_actions("running", 0).can_retry)
        assertTrue(import_job_actions("running", 2).can_retry)
        assertTrue(import_job_actions("failed", 1).can_retry)
        assertFalse(import_job_actions("failed", 1).can_pause)
        assertFalse(import_job_actions("cancelled", 1).can_retry)
    }

    @Test
    fun `an import that needs sign in can only be canceled`() {
        assertEquals(ImportJobActions(can_cancel = true), import_job_actions("needs_reauth", 0))
    }

    @Test
    fun `state matching ignores case`() {
        assertTrue(import_job_actions("PAUSED", 0).can_resume)
    }

    @Test
    fun `the list polls only while an import is moving`() {
        assertTrue(import_jobs_need_polling(listOf(JobSummary(state = "done"), JobSummary(state = "running"))))
        assertTrue(import_jobs_need_polling(listOf(JobSummary(state = "queued"))))
        assertFalse(import_jobs_need_polling(listOf(JobSummary(state = "paused"), JobSummary(state = "cancelled"))))
        assertFalse(import_jobs_need_polling(emptyList()))
    }

    @Test
    fun `each command reports its own error`() {
        val boom = ApiError.ServerError(500)
        assertEquals(R.string.import_pause_failed, import_command_error(ImportJobCommand.PAUSE, boom))
        assertEquals(R.string.import_resume_failed, import_command_error(ImportJobCommand.RESUME, boom))
        assertEquals(R.string.import_cancel_failed, import_command_error(ImportJobCommand.CANCEL, boom))
        assertEquals(R.string.import_retry_error, import_command_error(ImportJobCommand.RETRY, boom))
    }

    @Test
    fun `offline and stale state errors explain what happened`() {
        assertEquals(R.string.import_error_offline, import_command_error(ImportJobCommand.PAUSE, ApiError.NetworkError))
        assertEquals(
            R.string.import_job_state_changed,
            import_command_error(ImportJobCommand.PAUSE, ApiError.Conflict("job is cancelled")),
        )
        assertEquals(R.string.import_job_state_changed, import_command_error(ImportJobCommand.RESUME, ApiError.NotFoundError))
    }
}
