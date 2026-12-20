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

package org.astermail.android.auth

import org.astermail.android.api.ApiError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryOlderBackupTest {
    private val older = ApiError.Conflict("older backup", "RECOVERY_VAULT_DOWNGRADE")

    @Test
    fun `an older backup stays on the password step with its own message`() {
        val start = RecoveryUiState(step = RecoveryStep.password, is_loading = true, processing_status = "x")
        val next = recovery_older_backup_state(start, older, "older message")

        assertEquals(RecoveryStep.password, next?.step)
        assertEquals("older message", next?.error)
        assertFalse(next!!.is_loading)
        assertEquals("", next.processing_status)
    }

    @Test
    fun `only the older backup conflict matches`() {
        assertTrue(is_recovery_backup_older(older))
        assertFalse(is_recovery_backup_older(ApiError.Conflict("used", null)))
        assertFalse(is_recovery_backup_older(ApiError.Conflict("changed", "VAULT_CHANGED")))
        assertNull(recovery_older_backup_state(RecoveryUiState(), ApiError.Conflict("used", null), "m"))
        assertNull(recovery_older_backup_state(RecoveryUiState(), RuntimeException("x"), "m"))
    }

    private val newer = ApiError.Conflict("newer backup", "RECOVERY_BACKUP_GENERATION_TOO_FAR")

    @Test
    fun `a newer backup stays on the password step with its own message`() {
        val start = RecoveryUiState(step = RecoveryStep.password, is_loading = true, processing_status = "x")
        val next = recovery_newer_backup_state(start, newer, "newer message")

        assertEquals(RecoveryStep.password, next?.step)
        assertEquals("newer message", next?.error)
        assertFalse(next!!.is_loading)
        assertTrue(is_recovery_backup_newer(newer))
        assertFalse(is_recovery_backup_older(newer))
        assertFalse(is_recovery_backup_newer(older))
        assertNull(recovery_newer_backup_state(RecoveryUiState(), ApiError.Conflict("used", null), "m"))
    }

    @Test
    fun `only specific backup refusals replace the generic error`() {
        assertEquals("other", recovery_backup_refusal_message(RecoveryBackupOtherAccountException(), "other", "unusable", "fallback"))
        assertEquals("unusable", recovery_backup_refusal_message(RecoveryBackupStaleException(), "other", "unusable", "fallback"))
        assertEquals("fallback", recovery_backup_refusal_message(IllegalStateException(), "other", "unusable", "fallback"))
    }
}
