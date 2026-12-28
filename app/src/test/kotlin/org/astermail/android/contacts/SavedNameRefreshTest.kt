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

package org.astermail.android.contacts

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SavedNameRefreshTest {

    @Test
    fun a_burst_of_contact_changes_refreshes_the_names_once() = runTest {
        val local = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        val remote = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        var cached = 0
        var fetched = 0
        val job = launch { keep_saved_names_current(local, remote, { cached++ }, { fetched++ }) }
        advanceUntilIdle()

        repeat(3) { local.tryEmit(Unit) }
        advanceUntilIdle()
        assertEquals(1 to 0, cached to fetched)

        remote.tryEmit(Unit)
        advanceUntilIdle()
        assertEquals(1 to 1, cached to fetched)
        job.cancel()
    }
}
