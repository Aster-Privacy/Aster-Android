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

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.ApiError
import org.astermail.android.api.encryption.CompactPgpKeyEntry
import org.astermail.android.api.encryption.CompactPgpKeyList
import org.astermail.android.api.encryption.EncryptionApi
import org.astermail.android.api.encryption.PutCompactPgpKeyResponse
import org.astermail.android.crypto.PgpKeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CompactPublicKeyUploadTest {

    private val passphrase = "correct horse battery staple"
    private val key = PgpKeyGenerator.generate("Alice", "alice@astermail.org", passphrase.toCharArray())
    private val api = mockk<EncryptionApi>()

    private fun listed(has_copy: Boolean) = CompactPgpKeyList(
        listOf(CompactPgpKeyEntry(key.fingerprint.uppercase(), key.armored_public_key, has_copy)),
    )

    private fun upload(owner: Boolean = true) = runBlocking {
        upload_compact_public_keys(api, listOf(key.armored_private_key), passphrase.toCharArray()) { owner }
    }

    @Test
    fun missing_copy_is_uploaded() {
        coEvery { api.list_compact_public_keys() } returns listed(has_copy = false)
        coEvery { api.put_compact_public_key(any()) } returns PutCompactPgpKeyResponse(stored = true)

        assertTrue(upload())

        coVerify(exactly = 1) {
            api.put_compact_public_key(
                match { it.fingerprint == key.fingerprint.uppercase() && !it.public_key.contains("alice") },
            )
        }
    }

    @Test
    fun existing_copy_is_left_alone() {
        coEvery { api.list_compact_public_keys() } returns listed(has_copy = true)

        assertTrue(upload())

        coVerify(exactly = 0) { api.put_compact_public_key(any()) }
    }

    @Test
    fun server_without_the_route_changes_nothing() {
        coEvery { api.list_compact_public_keys() } throws ApiError.NotFoundError

        assertFalse(upload())

        coVerify(exactly = 0) { api.put_compact_public_key(any()) }
    }

    @Test
    fun nothing_is_uploaded_after_an_account_change() {
        coEvery { api.list_compact_public_keys() } returns listed(has_copy = false)

        assertFalse(upload(owner = false))

        coVerify(exactly = 0) { api.put_compact_public_key(any()) }
    }

    @Test
    fun a_failed_upload_is_retried_a_bounded_number_of_times() = runTest {
        var calls = 0
        val schedule = CompactKeyUploadSchedule(this) {
            calls += 1
            false
        }

        schedule.schedule()
        schedule.schedule()
        advanceTimeBy(COMPACT_KEY_START_DELAY_MS)
        runCurrent()
        assertEquals(1, calls)

        testScheduler.advanceUntilIdle()
        assertEquals(1 + COMPACT_KEY_RETRY_DELAYS_MS.size, calls)
    }
}
