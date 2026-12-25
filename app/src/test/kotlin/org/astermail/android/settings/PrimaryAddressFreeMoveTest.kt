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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.astermail.android.api.ApiError
import org.astermail.android.api.account.NewDomainMove
import org.astermail.android.api.account.PrimaryAddressApi
import org.astermail.android.api.account.PrimaryAddressAvailabilityResponse
import org.astermail.android.api.account.PrimaryAddressEligibilityResponse
import org.astermail.android.auth.AuthRepository
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PrimaryAddressFreeMoveTest {

    private val dispatcher = StandardTestDispatcher()
    private val json = Json { ignoreUnknownKeys = true }
    private val api = mockk<PrimaryAddressApi>(relaxed = true)
    private val key_store = mockk<SessionKeyStore>(relaxed = true)

    private val own_name = NewDomainMove("aster.me", "Robin.Lee@aster.me", true)
    private val any_name = NewDomainMove("aster.me", "robin.lee@aster.me", false)

    private fun response(
        eligible: Boolean,
        move: NewDomainMove?,
        current_address: String = "robin.lee@astermail.org",
        retained: List<String> = emptyList(),
    ) = PrimaryAddressEligibilityResponse(
        eligible = eligible,
        reason = if (eligible) null else primary_address_reason_plan,
        current_address = current_address,
        retained_addresses = retained,
        new_domain_move = move,
    )

    private fun view_model() = PrimaryAddressViewModel(
        mockk<Context>(relaxed = true),
        api,
        mockk<AuthRepository>(relaxed = true),
        key_store,
        pending_primary_address_store(memory_pending_primary_address_storage()),
    )

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        primary_address_eligibility_cache.memo.clear()
        every { key_store.get_user_id() } returns "first"
        coEvery { api.check_availability(any()) } returns
            PrimaryAddressAvailabilityResponse(available = true)
    }

    @After
    fun teardown() {
        primary_address_eligibility_cache.memo.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun domain_notice_requires_current_existing_account() = runTest(dispatcher) {
        val vm = view_model()
        val status = response(false, own_name)
        coEvery { api.get_eligibility() } returns status
        check(vm.domain_notice("first") == null)
        coEvery { api.get_eligibility() } returns status.copy(predates_new_domain = true)
        check(vm.domain_notice("first") != null)
        check(vm.domain_notice("second") == null)
        coEvery { api.get_eligibility() } coAnswers {
            every { key_store.get_user_id() } returns "second"
            status.copy(predates_new_domain = true)
        }
        check(vm.domain_notice("first") == null)
        coEvery { api.get_eligibility() } throws java.io.IOException()
        check(vm.domain_notice("second") == null)
    }

    @Test
    fun `decodes a response with the move`() {
        val decoded = json.decodeFromString<PrimaryAddressEligibilityResponse>(
            """{"eligible":false,"reason":"plan","current_address":"robin@astermail.org",
            "retained_addresses":["old@aster.cx"],"new_domain_move":{"domain":"aster.me",
            "suggested_address":"robin@aster.me","own_name_available":true}}""",
        )

        assertEquals(NewDomainMove("aster.me", "robin@aster.me", true), decoded.new_domain_move)
        assertEquals(listOf("old@aster.cx"), decoded.retained_addresses)
    }

    @Test
    fun `decodes a response without the move`() {
        val decoded = json.decodeFromString<PrimaryAddressEligibilityResponse>(
            """{"eligible":true,"current_address":"robin@astermail.org","renames_allowed":1}""",
        )

        assertNull(decoded.new_domain_move)
        assertNull(decoded.offered_domains)
        assertTrue(decoded.retained_addresses.isEmpty())
    }

    @Test
    fun `the server list sets the choices and their order`() = runTest(dispatcher) {
        val listed = json.decodeFromString<PrimaryAddressEligibilityResponse>(
            """{"eligible":true,"current_address":"robin@aster.cx",
            "offered_domains":["aster.me","astermail.org"]}""",
        )
        coEvery { api.get_eligibility() } returns listed
        val vm = view_model()
        vm.load_eligibility()
        advanceUntilIdle()
        vm.go_to_pick()
        vm.set_domain("aster.cx")

        assertEquals(listOf("aster.me", "astermail.org"), vm.state.value.offered_domains)
        assertEquals("astermail.org", vm.state.value.domain)
        assertFalse(vm.state.value.offers_alias("someone@aster.cx"))
        vm.reset()
        assertEquals(listOf("aster.me", "astermail.org"), vm.state.value.offered_domains)
    }

    @Test
    fun `the first listed domain is chosen when the default is not listed`() = runTest(dispatcher) {
        coEvery { api.get_eligibility() } returns
            response(true, null).copy(offered_domains = listOf("aster.me"))
        val vm = view_model()
        vm.load_eligibility()
        advanceUntilIdle()
        vm.go_to_pick()

        assertEquals("aster.me", vm.state.value.domain)
    }

    @Test
    fun `the free move still limits the choices when the server sends a list`() = runTest(dispatcher) {
        coEvery { api.get_eligibility() } returns
            response(false, own_name).copy(offered_domains = listOf("astermail.org", "aster.me"))
        val vm = view_model()
        vm.load_eligibility()
        advanceUntilIdle()
        vm.go_to_pick()
        advanceUntilIdle()

        assertEquals(listOf("aster.me"), vm.state.value.offered_domains)
        assertEquals("robin.lee@aster.me", vm.state.value.new_address)
        assertTrue(vm.state.value.can_continue_from_pick)
    }

    @Test
    fun `coverage ignores case and dots when the own name is available`() {
        val current = "robin.lee@astermail.org"

        assertTrue(is_covered_by_free_move(own_name, current, "RobinLee", "aster.me"))
        assertFalse(is_covered_by_free_move(own_name, current, "someone", "aster.me"))
        assertFalse(is_covered_by_free_move(own_name, current, "robinlee", "aster.cx"))
        assertFalse(is_covered_by_free_move(null, current, "robinlee", "aster.me"))
    }

    @Test
    fun `any name is covered when the own name is taken`() {
        val current = "robin.lee@astermail.org"

        assertTrue(is_covered_by_free_move(any_name, current, "someone", "aster.me"))
        assertFalse(is_covered_by_free_move(any_name, current, "someone", "astermail.org"))
    }

    @Test
    fun `free move only opens with a fixed name on the new domain`() = runTest(dispatcher) {
        coEvery { api.get_eligibility() } returns response(false, own_name)
        val vm = view_model()
        vm.load_eligibility()
        advanceUntilIdle()
        vm.go_to_pick()
        advanceUntilIdle()

        vm.set_local_part("someone")
        vm.set_domain("aster.cx")
        vm.use_alias("someone@aster.me")
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(PrimaryAddressStep.PICK, state.step)
        assertEquals("robin.lee@aster.me", state.new_address)
        assertEquals(listOf("aster.me"), state.offered_domains)
        assertTrue(state.is_name_fixed)
        assertTrue(state.is_free_move)
        assertTrue(state.can_continue_from_pick)
        assertTrue(state.offers_alias("robinlee@aster.me"))
        assertFalse(state.offers_alias("someone@aster.me"))
    }

    @Test
    fun `picking an alias enables continue while its check is still running`() = runTest(dispatcher) {
        coEvery { api.get_eligibility() } returns response(false, any_name)
        coEvery { api.check_availability(any()) } coAnswers { kotlinx.coroutines.awaitCancellation() }
        val vm = view_model()
        vm.load_eligibility()
        advanceUntilIdle()
        vm.go_to_pick()
        advanceUntilIdle()

        vm.use_alias("someone@aster.me")
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals("someone@aster.me", state.new_address)
        assertTrue(state.checking)
        assertTrue(state.can_continue_from_pick)
    }

    @Test
    fun `free move only lets another name be typed when the own name is taken`() = runTest(dispatcher) {
        coEvery { api.get_eligibility() } returns response(false, any_name)
        val vm = view_model()
        vm.load_eligibility()
        advanceUntilIdle()
        vm.go_to_pick()
        vm.set_local_part("someone")
        vm.set_domain("astermail.org")
        advanceUntilIdle()

        assertEquals("someone@aster.me", vm.state.value.new_address)
        assertTrue(vm.state.value.can_continue_from_pick)
    }

    @Test
    fun `eligible account with a move keeps the existing domains`() = runTest(dispatcher) {
        coEvery { api.get_eligibility() } returns response(true, own_name)
        val vm = view_model()
        vm.load_eligibility()
        advanceUntilIdle()
        vm.go_to_pick()
        assertEquals("robin.lee@aster.me", vm.state.value.new_address)
        assertTrue(vm.state.value.is_free_move)

        vm.set_domain("aster.cx")
        vm.set_local_part("someone")
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(listOf("aster.me", "astermail.org", "aster.cx"), state.offered_domains)
        assertEquals("someone@aster.cx", state.new_address)
        assertFalse(state.is_free_move)
        assertTrue(state.can_continue_from_pick)
    }

    @Test
    fun `without the field a plan locked account cannot open the flow`() = runTest(dispatcher) {
        coEvery { api.get_eligibility() } returns response(false, null)
        val vm = view_model()
        vm.load_eligibility()
        advanceUntilIdle()
        vm.go_to_pick()

        assertFalse(vm.state.value.can_open)
        assertEquals(PrimaryAddressStep.INTRO, vm.state.value.step)
    }

    @Test
    fun `without the field an eligible account sees the same choices as before`() = runTest(dispatcher) {
        coEvery { api.get_eligibility() } returns response(true, null)
        val vm = view_model()
        vm.load_eligibility()
        advanceUntilIdle()
        vm.go_to_pick()
        vm.set_domain("aster.me")
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(PrimaryAddressStep.PICK, state.step)
        assertEquals("", state.local_part)
        assertEquals("astermail.org", state.domain)
        assertEquals(primary_address_domains, state.offered_domains)
        coVerify(exactly = 0) { api.check_availability(any()) }
    }

    @Test
    fun `an account that already holds an address on the new domain is offered it`() {
        val expected = listOf("astermail.org", "aster.cx", "aster.me")

        assertEquals(
            expected,
            PrimaryAddressUiState(eligible = true, current_address = "robin@aster.me").offered_domains,
        )
        assertEquals(
            expected,
            PrimaryAddressUiState(
                eligible = true,
                current_address = "robin@aster.cx",
                retained_addresses = listOf("robin@aster.me"),
            ).offered_domains,
        )
    }

    @Test
    fun `reset keeps the move`() = runTest(dispatcher) {
        coEvery { api.get_eligibility() } returns response(false, own_name, retained = listOf("old@aster.cx"))
        val vm = view_model()
        vm.load_eligibility()
        advanceUntilIdle()
        vm.go_to_pick()
        vm.reset()

        assertEquals(PrimaryAddressStep.INTRO, vm.state.value.step)
        assertEquals(own_name, vm.state.value.new_domain_move)
        assertEquals(listOf("old@aster.cx"), vm.state.value.retained_addresses)
        assertTrue(vm.state.value.can_open)
    }

    @Test
    fun `a failed refresh withdraws the move`() = runTest(dispatcher) {
        coEvery { api.get_eligibility() } returns response(false, own_name)
        val vm = view_model()
        vm.load_eligibility()
        advanceUntilIdle()
        coEvery { api.get_eligibility() } throws ApiError.ServerError(500)
        vm.load_eligibility()
        advanceUntilIdle()

        assertTrue(vm.state.value.eligibility_failed)
        assertFalse(vm.state.value.can_open)
    }

    @Test
    fun `a response for one account never reaches another`() = runTest(dispatcher) {
        val pending = CompletableDeferred<PrimaryAddressEligibilityResponse>()
        coEvery { api.get_eligibility() } coAnswers { pending.await() }
        val vm = view_model()
        vm.load_eligibility()
        dispatcher.scheduler.runCurrent()

        every { key_store.get_user_id() } returns "second"
        pending.complete(response(false, own_name))
        advanceUntilIdle()

        assertNull(vm.state.value.new_domain_move)
        assertNull(primary_address_eligibility_cache.memo.read("first"))
        assertNull(primary_address_eligibility_cache.memo.read("second"))

        coEvery { api.get_eligibility() } returns
            response(false, null, current_address = "other@astermail.org")
        vm.load_eligibility()
        advanceUntilIdle()

        assertEquals("other@astermail.org", vm.state.value.current_address)
        assertFalse(vm.state.value.can_open)
    }
}
