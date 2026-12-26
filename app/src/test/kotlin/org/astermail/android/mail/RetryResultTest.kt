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

package org.astermail.android.mail

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryResultTest {
    @Test
    fun `retries until the request succeeds`() = runTest {
        var calls = 0

        val result = retry_result(listOf(1_000L, 4_000L)) {
            calls++
            if (calls < 3) Result.failure(RuntimeException("offline")) else Result.success(calls)
        }

        assertEquals(3, result.getOrNull())
    }

    @Test
    fun `gives up after the last delay`() = runTest {
        var calls = 0

        val result = retry_result<Unit>(listOf(1_000L, 4_000L)) {
            calls++
            Result.failure(RuntimeException("offline"))
        }

        assertTrue(result.isFailure)
        assertEquals(3, calls)
    }
}
