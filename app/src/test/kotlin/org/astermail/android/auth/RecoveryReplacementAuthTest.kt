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

import java.io.File
import org.astermail.android.api.recovery.SaveRecoveryBackupRequest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryReplacementAuthTest {
    private val app_root = listOf(
        File("src/main/kotlin/org/astermail/android"),
        File("app/src/main/kotlin/org/astermail/android"),
    ).first { it.isDirectory }

    @Test
    fun `a backup save request has no way to carry a code proof`() {
        val fields = SaveRecoveryBackupRequest::class.java.declaredFields.map { it.name }

        assertTrue(fields.contains("step_up_token"))
        assertFalse(fields.any { it.contains("code_proof") })
    }

    @Test
    fun `replacing codes always takes a step-up token`() {
        val repository = File(app_root, "auth/AuthRepository.kt").readText()
        val screen = File(app_root, "ui/settings/detail/recovery_codes_screen.kt").readText()
        val settings = File(app_root, "settings/SettingsViewModel.kt").readText()

        assertTrue(repository.contains("suspend fun rotate_recovery_codes(step_up_token: String)"))
        assertTrue(settings.contains("fun start_recovery_codes_rotation(step_up_token: String)"))
        assertFalse(screen.contains("start_recovery_codes_rotation(null)"))
        assertFalse(repository.contains("current_code_proof"))
    }

    @Test
    fun `a refused backup is retried above the refused generation without giving up`() {
        val repository = File(app_root, "auth/AuthRepository.kt").readText()
        val start = repository.indexOf("catch (outdated: ApiError.Conflict)")
        assertTrue(start >= 0)
        val body = repository.substring(start, repository.indexOf("write_backup()", start) + 14)

        assertTrue(body.contains("refused_generation = backup_binding.generation"))
        assertFalse(body.contains("<= server_generation) throw outdated"))
        assertFalse(body.contains("?: throw outdated"))
        assertTrue(Regex("server_generation,\\s+refused_generation,").containsMatchIn(repository))
    }
}
