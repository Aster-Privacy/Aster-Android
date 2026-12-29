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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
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
        val job = launch { keep_saved_names_current(local, remote, emptyFlow(), { cached++; true }, { fetched++; true }, { true }) }
        advanceUntilIdle()

        repeat(3) { local.tryEmit(Unit) }
        advanceUntilIdle()
        assertEquals(1 to 0, cached to fetched)

        remote.tryEmit(Unit)
        advanceUntilIdle()
        assertEquals(1 to 1, cached to fetched)
        job.cancel()
    }

    @Test
    fun a_failed_refresh_does_not_stop_later_ones() = runTest {
        val local = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        val remote = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        var attempts = 0
        val job = launch {
            keep_saved_names_current(
                local,
                remote,
                emptyFlow(),
                { attempts++; error("storage unavailable") },
                { true },
                { true },
            )
        }
        advanceUntilIdle()

        repeat(2) {
            local.tryEmit(Unit)
            advanceUntilIdle()
        }

        assertEquals(2, attempts)
        job.cancel()
    }

    @Test
    fun a_change_during_a_server_refresh_starts_it_again() = runTest {
        val local = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        val remote = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        val steps = mutableListOf<String>()
        val job = launch {
            keep_saved_names_current(
                local,
                remote,
                emptyFlow(),
                { steps.add("cache") },
                {
                    delay(1_000)
                    steps.add("server")
                },
                { true },
            )
        }
        advanceUntilIdle()

        remote.tryEmit(Unit)
        advanceTimeBy(500)
        local.tryEmit(Unit)
        advanceUntilIdle()

        assertEquals(listOf("cache", "server"), steps)
        job.cancel()
    }

    @Test
    fun a_server_refresh_that_fails_runs_again_once_the_keys_are_ready() = runTest {
        val remote = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        val keys = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        var unlocked = false
        var attempts = 0
        val job = launch {
            keep_saved_names_current(emptyFlow(), remote, keys, { true }, { attempts++; unlocked }, { true })
        }
        advanceUntilIdle()

        remote.tryEmit(Unit)
        advanceUntilIdle()
        assertEquals(1, attempts)

        unlocked = true
        repeat(2) {
            keys.tryEmit(Unit)
            advanceUntilIdle()
        }

        assertEquals(2, attempts)
        job.cancel()
    }

    @Test
    fun names_load_when_the_keys_become_ready() = runTest {
        val keys = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        var warmed = 0
        val job = launch {
            keep_saved_names_current(emptyFlow(), emptyFlow(), keys, { true }, { true }, { warmed++; true })
        }
        advanceUntilIdle()

        keys.tryEmit(Unit)
        advanceUntilIdle()

        assertEquals(1, warmed)
        job.cancel()
    }
}
