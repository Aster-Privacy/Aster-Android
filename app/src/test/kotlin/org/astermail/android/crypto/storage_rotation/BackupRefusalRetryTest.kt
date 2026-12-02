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

package org.astermail.android.crypto.storage_rotation

import kotlinx.coroutines.runBlocking
import org.astermail.android.api.ApiError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupRefusalRetryTest {
    private fun refusal(code: String) = ApiError.Conflict("refused", code, mapOf("backup_generation" to "9"))

    @Test
    fun `a rotation keeps its step-up token through one backup refusal`() = runBlocking {
        val sent_tokens = mutableListOf<String>()
        val rebased = mutableListOf<String?>()
        val step_up_token = "token-1"

        val outcome = retry_once_after_backup_refusal(
            write = {
                sent_tokens += step_up_token
                if (sent_tokens.size == 1) throw refusal(RECOVERY_BACKUP_OUTDATED_CODE)
                "written"
            },
        ) { refused -> rebased += refused.details["backup_generation"] }

        assertEquals("written", outcome)
        assertEquals(listOf("token-1", "token-1"), sent_tokens)
        assertEquals(listOf<String?>("9"), rebased)
    }

    @Test
    fun `a step refusal is rebased and retried once`() = runBlocking {
        var writes = 0
        val outcome = retry_once_after_backup_refusal(
            write = {
                writes += 1
                if (writes == 1) throw refusal(RECOVERY_BACKUP_GENERATION_TOO_FAR_CODE)
                writes
            },
        ) {}

        assertEquals(2, outcome)
    }

    @Test
    fun `a second refusal is not retried again`() = runBlocking {
        var writes = 0
        val second = refusal(RECOVERY_BACKUP_OUTDATED_CODE)
        try {
            retry_once_after_backup_refusal(
                write = {
                    writes += 1
                    if (writes == 1) throw refusal(RECOVERY_BACKUP_OUTDATED_CODE)
                    throw second
                },
            ) {}
            fail("the second refusal reaches the caller")
        } catch (caught: ApiError.Conflict) {
            assertSame(second, caught)
        }
        assertEquals(2, writes)
    }

    @Test
    fun `other conflicts and a fresh step-up request are not retried`() = runBlocking {
        for (failure in listOf(ApiError.Conflict("vault changed", "VAULT_CHANGED"), ApiError.StepUpRequired())) {
            var writes = 0
            var rebased = false
            try {
                retry_once_after_backup_refusal(
                    write = {
                        writes += 1
                        throw failure
                    },
                ) { rebased = true }
                fail("the failure reaches the caller")
            } catch (caught: ApiError) {
                assertSame(failure, caught)
            }
            assertEquals(1, writes)
            assertTrue(!rebased)
        }
    }
}
