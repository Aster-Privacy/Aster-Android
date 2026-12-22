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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.auth.AuthApi
import org.astermail.android.ui.common.app_lock_cover_visible
import org.astermail.android.ui.common.first_frame_ready_before_inbox
import org.astermail.android.ui.common.launch_start
import org.astermail.android.ui.common.launch_start_for
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthGateLaunchTest {

    private val dispatcher = StandardTestDispatcher()
    private val release = CountDownLatch(1)
    private val auth_api = mockk<AuthApi>(relaxed = true)
    private val repository = mockk<AuthRepository>(relaxed = true) {
        every { is_signed_in } returns MutableStateFlow(true)
    }

    @Before
    fun set_up() {
        Dispatchers.setMain(dispatcher)
        coEvery { repository.ensure_csrf_ready() } returns true
    }

    @After
    fun tear_down() {
        release.countDown()
        Dispatchers.resetMain()
    }

    private fun hold_recovery() {
        every { repository.identity_keys_present() } returns false
        every { repository.try_recover_identity_key() } answers {
            release.await(60, TimeUnit.SECONDS)
            true
        }
    }

    private fun hold_network() {
        coEvery { repository.refresh_session_if_expiring() } coAnswers { awaitCancellation() }
        coEvery { repository.ensure_csrf_ready() } coAnswers { awaitCancellation() }
        coEvery { auth_api.me() } coAnswers { awaitCancellation() }
    }

    private fun gate() = AuthGateViewModel(repository, auth_api, mockk(relaxed = true))

    @Test
    fun splash_dismisses_while_key_recovery_never_returns() = runTest(dispatcher) {
        hold_recovery()
        val gate = gate()
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(gate.is_ready.value)
    }

    @Test
    fun splash_dismisses_after_the_grace_period_during_a_ten_second_recovery() = runTest(dispatcher) {
        hold_recovery()
        val gate = gate()
        advanceTimeBy(299)
        runCurrent()
        assertFalse(gate.is_ready.value)
        advanceTimeBy(2)
        runCurrent()
        assertTrue(gate.is_ready.value)
        advanceTimeBy(9_699)
        runCurrent()
        assertTrue(gate.is_ready.value)
    }

    @Test
    fun splash_dismisses_while_recovery_and_network_never_return() = runTest(dispatcher) {
        hold_recovery()
        hold_network()
        val gate = gate()
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(gate.is_ready.value)
    }

    @Test
    fun held_keys_skip_the_splash_while_the_network_never_returns() = runTest(dispatcher) {
        every { repository.identity_keys_present() } returns true
        hold_network()
        assertTrue(gate().is_ready.value)
    }

    @Test
    fun app_lock_covers_a_signed_in_launch_that_is_ready_before_recovery() = runTest(dispatcher) {
        hold_recovery()
        val gate = gate()
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(gate.is_ready.value)
        val signed_in = gate.is_signed_in.value
        val start = launch_start_for(signed_in, pending_guard_sign_in = false, onboarding_seen = false)
        assertEquals(launch_start.inbox, start)
        assertTrue(app_lock_cover_visible(is_locked = true, reveal_started = false, storage_ready = true, signed_in = signed_in))
        assertTrue(first_frame_ready_before_inbox(start, is_locked = true))
        assertFalse(first_frame_ready_before_inbox(start, is_locked = false))
    }
}
