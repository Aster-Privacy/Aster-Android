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

package org.astermail.android.settings

import android.content.Context
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.account.PrimaryAddressApi
import org.astermail.android.api.account.PrimaryAddressAvailabilityResponse
import org.astermail.android.api.account.PrimaryAddressConfirmResponse
import org.astermail.android.api.account.PrimaryAddressEligibilityResponse
import org.astermail.android.api.account.PrimaryAddressStartResponse
import org.astermail.android.auth.AuthRepository
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

internal class memory_pending_primary_address_storage : pending_primary_address_storage {
    val values = ConcurrentHashMap<String, String>()

    override fun get(key: String): String? = values[key]

    override fun set(key: String, value: String) {
        values[key] = value
    }

    override fun remove(key: String) {
        values.remove(key)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PrimaryAddressPendingChangeTest {

    private val dispatcher = StandardTestDispatcher()
    private val api = mockk<PrimaryAddressApi>(relaxed = true)
    private val auth = mockk<AuthRepository>(relaxed = true)
    private val key_store = mockk<SessionKeyStore>(relaxed = true)
    private val storage = memory_pending_primary_address_storage()
    private var now_ms = 1_800_000_000_000L
    private val store = pending_primary_address_store(storage) { now_ms }

    private val account = "first"
    private val current = "robin@astermail.org"
    private val future_expiry = "2030-01-01T00:00:00Z"

    private fun view_model() = PrimaryAddressViewModel(
        mockk<Context>(relaxed = true),
        api,
        auth,
        key_store,
        store,
    )

    private fun saved_change(expires_at_ms: Long = now_ms + 600_000L) = pending_primary_address_change(
        current_address = current,
        local_part = "sam",
        domain = "astermail.org",
        expires_at_ms = expires_at_ms,
    )

    private fun TestScope.settle(until: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000L
        while (!until() && System.currentTimeMillis() < deadline) {
            advanceUntilIdle()
            Thread.sleep(20)
        }
        advanceUntilIdle()
    }

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        primary_address_eligibility_cache.memo.clear()
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>())
        }
        mockkStatic(android.util.Log::class)
        every { android.util.Log.i(any(), any()) } returns 0
        every { android.util.Log.w(any(), any<String>()) } returns 0
        every { android.util.Log.w(any(), any<String>(), any()) } returns 0
        every { android.util.Log.w(any(), any<Throwable>()) } returns 0
        every { android.util.Log.e(any(), any()) } returns 0
        every { android.util.Log.e(any(), any(), any()) } returns 0
        every { android.util.Log.d(any(), any()) } returns 0
        every { key_store.get_user_id() } returns account
        every { key_store.get_data_kek() } answers { ByteArray(32) { (it + 1).toByte() } }
        every { key_store.keys_settled() } returns true
        coEvery { api.check_availability(any()) } returns
            PrimaryAddressAvailabilityResponse(available = true)
        coEvery { auth.derive_password_hash_b64(any()) } returns "hash"
        coEvery { auth.refresh_profile() } returns Result.success(Unit)
        coEvery { auth.add_address_to_identity_key(any(), any(), any()) } returns true
    }

    @After
    fun teardown() {
        primary_address_eligibility_cache.memo.clear()
        unmockkStatic(android.util.Log::class)
        unmockkStatic(android.util.Base64::class)
        Dispatchers.resetMain()
    }

    @Test
    fun saves_the_pending_change_when_the_code_is_sent() = runTest(dispatcher) {
        coEvery { api.get_eligibility() } returns PrimaryAddressEligibilityResponse(
            eligible = true,
            current_address = current,
        )
        coEvery { api.start(any()) } returns PrimaryAddressStartResponse(expires_at = future_expiry)
        val vm = view_model()
        vm.load_eligibility()
        advanceUntilIdle()
        vm.set_local_part("sam")
        vm.set_password("secret")
        vm.start_change()
        settle { vm.state.value.step == PrimaryAddressStep.CODE }

        val saved = store.read(account)
        assertNotNull(saved)
        assertEquals(current, saved!!.current_address)
        assertEquals("sam", saved.local_part)
        assertEquals(vm.state.value.domain, saved.domain)
        assertEquals(java.time.Instant.parse(future_expiry).toEpochMilli(), saved.expires_at_ms)
        assertEquals(saved.new_address, vm.state.value.pending_address)
        assertTrue(vm.state.value.has_pending_change)
    }

    @Test
    fun a_new_view_model_resumes_at_the_code_step() = runTest(dispatcher) {
        store.write(account, saved_change())

        val state = view_model().state.value

        assertEquals(PrimaryAddressStep.CODE, state.step)
        assertEquals(current, state.current_address)
        assertEquals("sam", state.local_part)
        assertEquals("astermail.org", state.domain)
        assertEquals("sam@astermail.org", state.pending_address)
        assertTrue(state.can_resend_code)
    }

    @Test
    fun closing_the_dialog_at_the_code_step_keeps_the_pending_change() = runTest(dispatcher) {
        store.write(account, saved_change())
        val vm = view_model()

        vm.reset()

        assertEquals(PrimaryAddressStep.CODE, vm.state.value.step)
        assertNotNull(store.read(account))
        vm.cancel_pending()
        assertEquals(PrimaryAddressStep.INTRO, vm.state.value.step)
        assertNull(store.read(account))
    }

    @Test
    fun resending_after_a_resume_reaches_the_server() = runTest(dispatcher) {
        store.write(account, saved_change())
        coEvery { api.resend() } returns PrimaryAddressStartResponse(expires_at = future_expiry)
        val vm = view_model()

        vm.resend_code()
        advanceUntilIdle()

        coVerify(exactly = 1) { api.resend() }
        assertEquals(
            java.time.Instant.parse(future_expiry).toEpochMilli(),
            store.read(account)?.expires_at_ms,
        )
    }

    @Test
    fun a_confirmed_change_clears_the_pending_change() = runTest(dispatcher) {
        store.write(account, saved_change())
        coEvery { api.confirm(any()) } returns PrimaryAddressConfirmResponse(
            new_address = "sam@astermail.org",
            retained_address = current,
        )
        coEvery { api.get_eligibility() } returns PrimaryAddressEligibilityResponse(
            eligible = false,
            current_address = "sam@astermail.org",
        )
        val vm = view_model()
        vm.set_code("123456")

        vm.confirm_change("Robin") {}
        settle { !vm.state.value.busy && vm.state.value.step != PrimaryAddressStep.CODE }

        assertNull(store.read(account))
        assertTrue(storage.values.isEmpty())
        assertFalse(vm.state.value.has_pending_change)
    }

    @Test
    fun an_expired_pending_change_is_ignored_and_cleared() = runTest(dispatcher) {
        store.write(account, saved_change(expires_at_ms = now_ms - 1L))

        val state = view_model().state.value

        assertEquals(PrimaryAddressStep.INTRO, state.step)
        assertFalse(state.has_pending_change)
        assertEquals("", state.local_part)
        assertTrue(storage.values.isEmpty())
    }

    @Test
    fun a_pending_change_for_another_address_is_dropped() = runTest(dispatcher) {
        store.write(account, saved_change())
        coEvery { api.get_eligibility() } returns PrimaryAddressEligibilityResponse(
            eligible = true,
            current_address = "other@astermail.org",
        )
        val vm = view_model()

        vm.load_eligibility()
        advanceUntilIdle()

        assertEquals(PrimaryAddressStep.INTRO, vm.state.value.step)
        assertFalse(vm.state.value.has_pending_change)
        assertTrue(storage.values.isEmpty())
    }
}
