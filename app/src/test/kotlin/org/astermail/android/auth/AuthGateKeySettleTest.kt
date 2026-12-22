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
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.auth.AuthApi
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthGateKeySettleTest {

    private val dispatcher = StandardTestDispatcher()
    private val release = CountDownLatch(1)
    private val repository = mockk<AuthRepository>(relaxed = true) {
        every { is_signed_in } returns MutableStateFlow(true)
        every { identity_keys_present() } returns false
        every { begin_key_recovery() } returns 7L
    }

    @Before
    fun set_up() {
        Dispatchers.setMain(dispatcher)
        coEvery { repository.ensure_csrf_ready() } returns true
        every { repository.try_recover_identity_key() } answers {
            release.await(60, TimeUnit.SECONDS)
            true
        }
    }

    @After
    fun tear_down() {
        release.countDown()
        Dispatchers.resetMain()
    }

    private fun gate() = AuthGateViewModel(repository, mockk<AuthApi>(relaxed = true), mockk(relaxed = true))

    @Test
    fun keys_stay_unsettled_after_the_splash_until_the_limit() = runTest(dispatcher) {
        val gate = gate()
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(gate.is_ready.value)
        assertFalse(gate.keys_settled.value)
        advanceTimeBy(12_000)
        runCurrent()
        assertTrue(gate.keys_settled.value)
        verify(exactly = 0) { repository.finish_key_recovery(any()) }
    }

    @Test
    fun finished_recovery_closes_the_window_it_opened() = runTest(dispatcher) {
        gate()
        release.countDown()
        verify(timeout = 10_000) { repository.finish_key_recovery(7L) }
        verifyOrder {
            repository.begin_key_recovery()
            repository.try_recover_identity_key()
            repository.finish_key_recovery(7L)
        }
    }

    @Test
    fun held_keys_are_settled_at_once_without_recovery() = runTest(dispatcher) {
        every { repository.identity_keys_present() } returns true
        assertTrue(gate().keys_settled.value)
        verify(exactly = 0) { repository.begin_key_recovery() }
        verify(exactly = 0) { repository.try_recover_identity_key() }
    }
}
