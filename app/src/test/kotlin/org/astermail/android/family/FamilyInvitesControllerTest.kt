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

package org.astermail.android.family

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.ApiError
import org.astermail.android.api.family.FAMILY_POLICY_CHANGED_CODE
import org.astermail.android.api.family.FamilyAccountChanged
import org.astermail.android.api.family.FamilyApi
import org.astermail.android.api.family.FamilyInvitation
import org.astermail.android.api.family.FamilyInvitePreview
import org.astermail.android.api.family.FamilyJoined
import org.astermail.android.api.family.FamilyPlanPolicy
import org.astermail.android.api.family.FamilyReplacedPlan
import org.astermail.android.api.family.FamilyRetentionRule
import org.astermail.android.api.family.FamilySecurityPolicy
import org.astermail.android.api.family.ListFamilyInvitationsResponse
import org.astermail.android.api.family.ListReservationsResponse
import org.astermail.android.api.family.RegenerateClaimLinkResponse
import org.astermail.android.storage.PendingFamilyInvite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilyInvitesControllerTest {

    private class fake_store(var saved: String? = null) : PendingFamilyInvite {
        override suspend fun read(): String? = saved
        override suspend fun write(link_token: String): Boolean {
            saved = link_token
            return true
        }
        override suspend fun clear(link_token: String) {
            if (saved == link_token) saved = null
        }
    }

    private class fake_api : FamilyApi {
        var invitations = listOf<FamilyInvitation>()
        var list_failure: Throwable? = null
        var status: () -> FamilyInvitation = { invitation() }
        var preview: () -> FamilyInvitePreview = { FamilyInvitePreview(plan_name = "Family", inviter_name = "Sam") }
        var answer: () -> FamilyJoined = { FamilyJoined("group", "family", 0) }
        var decline_answer: () -> Unit = {}
        var gate: CompletableDeferred<Unit>? = null
        var status_gate: CompletableDeferred<Unit>? = null
        var lists = 0
        val joins = mutableListOf<Boolean?>()
        val accepts = mutableListOf<Pair<String, Boolean>>()
        val declines = mutableListOf<String>()
        val join_versions = mutableListOf<Long?>()
        val accept_versions = mutableListOf<Long?>()
        val join_keys = mutableListOf<String?>()
        val accept_keys = mutableListOf<String?>()
        val join_policies = mutableListOf<String?>()
        val accept_policies = mutableListOf<String?>()

        override suspend fun list_reservations(): ListReservationsResponse = error("unused")
        override suspend fun release_reservation(id: String) = error("unused")
        override suspend fun regenerate_claim_link(id: String): RegenerateClaimLinkResponse = error("unused")

        override suspend fun list_invitations(): ListFamilyInvitationsResponse {
            lists += 1
            list_failure?.let { throw it }
            return ListFamilyInvitationsResponse(invitations)
        }

        override suspend fun invitation_status(link_token: String): FamilyInvitation {
            status_gate?.await()
            return status()
        }

        override suspend fun preview_invitation(link_token: String): FamilyInvitePreview = preview()

        override suspend fun join_with_link(
            link_token: String,
            confirmed: Boolean?,
            accepted_rule_version: Long?,
            ending_plans_key: String?,
            accepted_policy_hash: String?,
            still_current: () -> Boolean,
        ): FamilyJoined {
            gate?.await()
            if (!still_current()) throw FamilyAccountChanged()
            joins += confirmed
            join_versions += accepted_rule_version
            join_keys += ending_plans_key
            join_policies += accepted_policy_hash
            return answer()
        }

        override suspend fun accept_invitation(
            id: String,
            confirmed: Boolean,
            accepted_rule_version: Long?,
            ending_plans_key: String?,
            accepted_policy_hash: String?,
            still_current: () -> Boolean,
        ): FamilyJoined {
            gate?.await()
            if (!still_current()) throw FamilyAccountChanged()
            accepts += id to confirmed
            accept_versions += accepted_rule_version
            accept_keys += ending_plans_key
            accept_policies += accepted_policy_hash
            return answer()
        }

        override suspend fun decline_invitation(id: String, still_current: () -> Boolean) {
            gate?.await()
            if (!still_current()) throw FamilyAccountChanged()
            declines += id
            decline_answer()
        }
    }

    private class harness(scope: TestScope, val store: fake_store = fake_store(), account: String? = "one") {
        val api = fake_api()
        var account: String? = account
        var clock = 100_000L
        val controller = FamilyInvitesController(
            api = { api },
            store = store,
            current_account = { this.account },
            scope = scope,
            now_ms = { clock },
        ).also { it.set_account(account) }
        val prompt get() = controller.state.value.prompt

        fun open() {
            controller.open_link(link())
            controller.resume()
        }

        fun switch(id: String?) {
            account = id
            controller.set_account(id)
        }
    }

    private fun check(
        store: fake_store = fake_store(),
        account: String? = "one",
        block: suspend TestScope.(harness) -> Unit,
    ) = runTest(StandardTestDispatcher()) { block(harness(this, store, account)) }

    @Test
    fun a_link_never_joins_until_the_person_taps_join() = check { h ->
        h.open()
        h.controller.resume()
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.confirm)
        assertTrue(h.api.joins.isEmpty())
        h.controller.confirm()
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(listOf(false), h.api.joins)
        assertTrue(h.prompt is family_invite_prompt.joined)
        assertEquals(1, h.controller.state.value.joined_serial)
        assertNull(h.store.saved)
    }

    @Test
    fun a_link_that_needs_confirmation_asks_once_before_joining() = check { h ->
        h.api.status = { invitation(needs_confirmation = true, replaces = FamilyReplacedPlan("Star", "card")) }
        h.open()
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.confirm)
        assertTrue(h.api.joins.isEmpty())
        h.controller.confirm()
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(listOf(true), h.api.joins)
        assertTrue(h.prompt is family_invite_prompt.joined)
    }

    @Test
    fun cancelling_the_question_drops_the_link_without_joining() = check { h ->
        h.api.status = { invitation(needs_confirmation = true) }
        h.open()
        advanceUntilIdle()
        h.controller.dismiss()
        advanceUntilIdle()
        assertNull(h.prompt)
        assertNull(h.store.saved)
        assertTrue(h.api.joins.isEmpty())
    }

    @Test
    fun states_that_cannot_join_are_explained_and_never_sent() {
        val states = listOf(
            family_invite_states.other_family,
            family_invite_states.full,
            family_invite_states.unavailable,
            family_invite_states.other_account,
            family_invite_states.already_member,
            family_invite_states.not_eligible,
            family_invite_states.gone,
            "something_new",
        )
        for (state in states) check { h ->
            h.api.status = { invitation(state = state) }
            h.open()
            advanceUntilIdle()
            val prompt = h.prompt as family_invite_prompt.blocked
            assertEquals(state, prompt.invitation.state)
            assertTrue(state, h.api.joins.isEmpty())
            h.controller.dismiss()
            advanceUntilIdle()
            assertNull(state, h.store.saved)
        }
    }

    @Test
    fun a_signed_out_link_survives_sign_in_and_a_restart() {
        val store = fake_store()
        check(store, account = null) { h ->
            h.open()
            advanceUntilIdle()
            assertTrue(h.prompt is family_invite_prompt.sign_in_needed)
            h.controller.close_keeping_link()
            advanceUntilIdle()
            assertEquals(link().value, store.saved)
            assertTrue(h.api.joins.isEmpty())
        }
        check(store) { h ->
            h.controller.resume()
            advanceUntilIdle()
            tap_join(h)
            assertEquals(listOf(false), h.api.joins)
            assertNull(store.saved)
        }
    }

    @Test
    fun signing_in_during_the_same_run_continues_the_link() = check(account = null) { h ->
        h.open()
        advanceUntilIdle()
        h.controller.close_keeping_link()
        h.switch("one")
        h.controller.resume()
        advanceUntilIdle()
        tap_join(h)
        assertEquals(listOf(false), h.api.joins)
    }

    @Test
    fun a_signed_out_link_that_is_gone_is_dropped() = check(account = null) { h ->
        h.api.preview = { throw ApiError.NotFoundError }
        h.open()
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.blocked)
        assertNull(h.store.saved)
    }

    @Test
    fun an_offline_preview_still_offers_sign_in_and_keeps_the_link() = check(account = null) { h ->
        h.api.preview = { throw ApiError.NetworkError }
        h.open()
        advanceUntilIdle()
        assertEquals(family_invite_prompt.sign_in_needed(null), h.prompt)
        assertEquals(link().value, h.store.saved)
    }

    @Test
    fun offline_and_server_errors_keep_the_link_and_retry() {
        val failures = mapOf(
            ApiError.NetworkError to family_invite_failure.offline,
            ApiError.ServerError(503) to family_invite_failure.server,
        )
        for ((failure, shown) in failures) check { h ->
            h.api.status = { throw failure }
            h.open()
            advanceUntilIdle()
            assertEquals(shown, (h.prompt as family_invite_prompt.retry).failure)
            assertEquals(link().value, h.store.saved)
            h.api.status = { invitation() }
            h.controller.retry()
            advanceUntilIdle()
            tap_join(h)
            assertEquals(listOf(false), h.api.joins)
            assertNull(h.store.saved)
        }
    }

    @Test
    fun a_lost_answer_followed_by_already_member_counts_as_joined() = check { h ->
        h.api.answer = { throw ApiError.NetworkError }
        h.open()
        advanceUntilIdle()
        tap_join(h)
        assertTrue(h.prompt is family_invite_prompt.retry)
        h.api.status = { invitation(state = family_invite_states.already_member) }
        h.controller.retry()
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.joined)
        assertEquals(1, h.controller.state.value.joined_serial)
    }

    @Test
    fun an_approved_question_is_not_asked_again_after_a_network_error() = check { h ->
        h.api.status = { invitation(needs_confirmation = true, replaces = FamilyReplacedPlan("Star", "card")) }
        h.api.answer = { throw ApiError.NetworkError }
        h.open()
        advanceUntilIdle()
        h.controller.confirm()
        advanceUntilIdle()
        h.api.answer = { FamilyJoined("group", "family", 0) }
        h.controller.retry()
        advanceUntilIdle()
        assertEquals(listOf(true, true), h.api.joins)
        assertTrue(h.prompt is family_invite_prompt.joined)
    }

    @Test
    fun a_changed_plan_is_asked_about_again_after_a_network_error() = check { h ->
        h.api.status = { invitation(needs_confirmation = true, replaces = FamilyReplacedPlan("Star", "card")) }
        h.api.answer = { throw ApiError.NetworkError }
        h.open()
        advanceUntilIdle()
        h.controller.confirm()
        advanceUntilIdle()
        h.api.status = { invitation(needs_confirmation = true, replaces = FamilyReplacedPlan("Nova", "prepaid")) }
        h.controller.retry()
        advanceUntilIdle()
        assertEquals(listOf(true), h.api.joins)
        assertTrue(h.prompt is family_invite_prompt.confirm)
    }

    @Test
    fun a_plan_that_appears_during_the_join_makes_the_app_ask_again() = check { h ->
        val plan = FamilyReplacedPlan("Star", "card")
        val answer = h.api.answer
        h.api.answer = { throw ApiError.Conflict("ask", "FAMILY_CONFIRMATION_REQUIRED") }
        h.api.status = {
            val has_plan = h.api.joins.isNotEmpty()
            invitation(needs_confirmation = has_plan, replaces = plan.takeIf { has_plan })
        }
        h.open()
        advanceUntilIdle()
        tap_join(h)
        assertEquals(listOf(false), h.api.joins)
        assertEquals(plan, (h.prompt as family_invite_prompt.confirm).invitation.replaces_plan)
        h.api.answer = answer
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(listOf(false, true), h.api.joins)
        assertTrue(h.prompt is family_invite_prompt.joined)
    }

    @Test
    fun a_link_question_without_a_plan_leaves_the_confirmation_out() {
        val base = invitation(needs_confirmation = true)
        for (shown in listOf(base.copy(shares_main_address = true), base.copy(open_link = true))) check { h ->
            h.api.status = { shown }
            h.open()
            advanceUntilIdle()
            tap_join(h)
            assertEquals(listOf<Boolean?>(null), h.api.joins)
            assertTrue(h.prompt is family_invite_prompt.joined)
        }
    }

    @Test
    fun a_plan_that_appears_after_an_address_question_is_asked_about_before_joining() = check { h ->
        val plan = FamilyReplacedPlan("Star", "card")
        val joined = h.api.answer
        h.api.answer = { throw ApiError.Conflict("ask", "FAMILY_CONFIRMATION_REQUIRED") }
        h.api.status = {
            invitation(needs_confirmation = true, replaces = plan.takeIf { h.api.joins.isNotEmpty() })
                .copy(shares_main_address = true)
        }
        h.open()
        advanceUntilIdle()
        tap_join(h)
        assertEquals(listOf<Boolean?>(null), h.api.joins)
        assertEquals(plan, (h.prompt as family_invite_prompt.confirm).invitation.replaces_plan)
        h.api.answer = joined
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(listOf(null, true), h.api.joins)
        assertTrue(h.prompt is family_invite_prompt.joined)
    }

    @Test
    fun an_address_question_is_checked_again_before_accepting() = check { h ->
        h.api.invitations = listOf(invitation(needs_confirmation = true).copy(shares_main_address = true))
        h.controller.refresh()
        advanceUntilIdle()
        h.controller.accept("invite")
        val lists = h.api.lists
        h.controller.confirm()
        advanceUntilIdle()
        assertTrue(h.api.lists > lists)
        assertEquals(listOf("invite" to true), h.api.accepts)
        assertTrue(h.prompt is family_invite_prompt.joined)
    }

    @Test
    fun a_plan_that_appears_before_accepting_is_asked_about_and_nothing_is_sent() = check { h ->
        val plan = FamilyReplacedPlan("Star", "card")
        val shown = invitation(needs_confirmation = true).copy(shares_main_address = true)
        h.api.invitations = listOf(shown)
        h.controller.refresh()
        advanceUntilIdle()
        h.controller.accept("invite")
        h.api.invitations = listOf(shown.copy(replaces_plan = plan))
        h.controller.confirm()
        advanceUntilIdle()
        assertTrue(h.api.accepts.isEmpty())
        assertEquals(plan, (h.prompt as family_invite_prompt.confirm).invitation.replaces_plan)
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(listOf("invite" to true), h.api.accepts)
    }

    @Test
    fun an_accept_that_cannot_be_checked_first_sends_nothing() = check { h ->
        h.api.invitations = listOf(invitation(needs_confirmation = true).copy(open_link = true))
        h.controller.refresh()
        advanceUntilIdle()
        h.controller.accept("invite")
        h.api.list_failure = ApiError.NetworkError
        h.controller.confirm()
        advanceUntilIdle()
        assertTrue(h.api.accepts.isEmpty())
        assertTrue(h.prompt is family_invite_prompt.retry)
    }

    @Test
    fun a_join_sends_the_plans_key_that_was_shown_and_asks_again_when_it_changed() = check { h ->
        val shown = invitation(needs_confirmation = true, replaces = FamilyReplacedPlan("Star", "card"))
        val joined = h.api.answer
        h.api.answer = { throw ApiError.Conflict("ask", "FAMILY_CONFIRMATION_REQUIRED") }
        h.api.status = { shown.copy(ending_plans_key = if (h.api.joins.isEmpty()) "first" else "second") }
        h.open()
        advanceUntilIdle()
        tap_join(h)
        assertEquals(listOf<String?>("first"), h.api.join_keys)
        assertEquals("second", (h.prompt as family_invite_prompt.confirm).invitation.ending_plans_key)
        h.api.answer = joined
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(listOf<String?>("first", "second"), h.api.join_keys)
        assertTrue(h.prompt is family_invite_prompt.joined)
    }

    @Test
    fun a_join_that_ends_no_plan_is_confirmed_only_after_the_tap() = check { h ->
        h.api.status = { invitation(needs_confirmation = true).copy(ending_plans_key = "none") }
        h.open()
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.confirm)
        assertTrue(h.api.joins.isEmpty())
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(listOf<Boolean?>(true), h.api.joins)
        assertEquals(listOf<String?>("none"), h.api.join_keys)
        assertTrue(h.prompt is family_invite_prompt.joined)
    }

    @Test
    fun a_plan_that_would_end_after_none_was_shown_is_asked_about_again() = check { h ->
        val plan = FamilyReplacedPlan("Star", "card")
        val joined = h.api.answer
        h.api.answer = { throw ApiError.Conflict("ask", "FAMILY_CONFIRMATION_REQUIRED") }
        h.api.status = {
            if (h.api.joins.isEmpty()) {
                invitation(needs_confirmation = true).copy(ending_plans_key = "none")
            } else {
                invitation(needs_confirmation = true, replaces = plan).copy(ending_plans_key = "star")
            }
        }
        h.open()
        advanceUntilIdle()
        tap_join(h)
        assertEquals(listOf<Boolean?>(true), h.api.joins)
        assertEquals(plan, (h.prompt as family_invite_prompt.confirm).invitation.replaces_plan)
        h.api.answer = joined
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(listOf<Boolean?>(true, true), h.api.joins)
        assertEquals(listOf<String?>("none", "star"), h.api.join_keys)
        assertTrue(h.prompt is family_invite_prompt.joined)
    }

    @Test
    fun a_refused_join_without_a_visible_change_offers_no_join() = check { h ->
        h.api.answer = { throw ApiError.Conflict("ask", "FAMILY_CONFIRMATION_REQUIRED") }
        h.api.status = { invitation(needs_confirmation = true).copy(ending_plans_key = "none") }
        h.open()
        advanceUntilIdle()
        tap_join(h)
        assertEquals(family_invite_failure.server, (h.prompt as family_invite_prompt.retry).failure)
        assertEquals(1, h.api.joins.size)
        h.controller.retry()
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.confirm)
        assertEquals(1, h.api.joins.size)
    }

    @Test
    fun a_refused_accept_without_a_visible_change_offers_no_join() = check { h ->
        h.api.answer = { throw ApiError.Conflict("ask", "FAMILY_CONFIRMATION_REQUIRED") }
        h.api.invitations = listOf(invitation(needs_confirmation = true).copy(ending_plans_key = "none"))
        h.controller.refresh()
        advanceUntilIdle()
        h.controller.accept("invite")
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(family_invite_failure.server, (h.prompt as family_invite_prompt.retry).failure)
        assertEquals(listOf("invite" to true), h.api.accepts)
        h.controller.retry()
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.confirm)
        assertEquals(1, h.api.accepts.size)
    }

    @Test
    fun a_join_retry_asks_again_when_only_the_plans_key_changed() = check { h ->
        val shown = invitation(needs_confirmation = true, replaces = FamilyReplacedPlan("Star", "card"))
        h.api.answer = { throw ApiError.NetworkError }
        h.api.status = { shown.copy(ending_plans_key = "first") }
        h.open()
        advanceUntilIdle()
        tap_join(h)
        h.api.status = { shown.copy(ending_plans_key = "second") }
        h.controller.retry()
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.confirm)
        assertEquals(listOf<String?>("first"), h.api.join_keys)
    }

    @Test
    fun an_accept_sends_the_plans_key_that_was_shown_and_asks_again_when_it_changed() = check { h ->
        val shown = invitation(needs_confirmation = true, replaces = FamilyReplacedPlan("Star", "card"))
            .copy(ending_plans_key = "first")
        val joined = h.api.answer
        h.api.answer = { throw ApiError.Conflict("ask", "FAMILY_CONFIRMATION_REQUIRED") }
        h.api.invitations = listOf(shown)
        h.controller.refresh()
        advanceUntilIdle()
        h.controller.accept("invite")
        h.api.invitations = listOf(shown.copy(ending_plans_key = "second"))
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(listOf<String?>("first"), h.api.accept_keys)
        assertEquals("second", (h.prompt as family_invite_prompt.confirm).invitation.ending_plans_key)
        h.api.answer = joined
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(listOf<String?>("first", "second"), h.api.accept_keys)
        assertTrue(h.prompt is family_invite_prompt.joined)
    }

    @Test
    fun a_plans_key_that_changed_before_accepting_is_asked_about_and_nothing_is_sent() = check { h ->
        val shown = invitation(needs_confirmation = true)
            .copy(shares_main_address = true, ending_plans_key = "first")
        h.api.invitations = listOf(shown)
        h.controller.refresh()
        advanceUntilIdle()
        h.controller.accept("invite")
        h.api.invitations = listOf(shown.copy(ending_plans_key = "second"))
        h.controller.confirm()
        advanceUntilIdle()
        assertTrue(h.api.accepts.isEmpty())
        assertEquals("second", (h.prompt as family_invite_prompt.confirm).invitation.ending_plans_key)
    }

    @Test
    fun an_older_server_without_a_plans_key_still_joins_and_accepts() {
        val shown = invitation(needs_confirmation = true, replaces = FamilyReplacedPlan("Star", "card"))
        check { h ->
            h.api.status = { shown }
            h.open()
            advanceUntilIdle()
            tap_join(h)
            assertEquals(listOf<String?>(null), h.api.join_keys)
            assertTrue(h.prompt is family_invite_prompt.joined)
        }
        check { h ->
            h.api.invitations = listOf(shown)
            h.controller.refresh()
            advanceUntilIdle()
            h.controller.accept("invite")
            h.controller.confirm()
            advanceUntilIdle()
            assertEquals(listOf<String?>(null), h.api.accept_keys)
            assertTrue(h.prompt is family_invite_prompt.joined)
        }
    }

    @Test
    fun a_retry_asks_again_when_a_plan_would_now_end() = check { h ->
        h.api.answer = { throw ApiError.NetworkError }
        h.open()
        advanceUntilIdle()
        tap_join(h)
        assertTrue(h.prompt is family_invite_prompt.retry)
        h.api.status = { invitation(needs_confirmation = true, replaces = FamilyReplacedPlan("Star", "card")) }
        h.controller.retry()
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.confirm)
        assertEquals(listOf(false), h.api.joins)
    }

    @Test
    fun a_link_never_joins_with_an_account_that_was_switched_in() = check { h ->
        h.api.gate = CompletableDeferred()
        h.open()
        advanceUntilIdle()
        tap_join(h)
        h.account = "two"
        h.api.gate?.complete(Unit)
        advanceUntilIdle()
        assertTrue(h.api.joins.isEmpty())
        assertEquals(0, h.controller.state.value.joined_serial)
    }

    @Test
    fun a_switch_while_the_link_is_read_does_not_join() = check { h ->
        h.api.status_gate = CompletableDeferred()
        h.open()
        advanceUntilIdle()
        h.switch("two")
        h.api.status_gate?.complete(Unit)
        advanceUntilIdle()
        assertTrue(h.api.joins.isEmpty())
        assertNull(h.prompt)
    }

    private suspend fun TestScope.offline_link(h: harness) {
        h.api.status = { throw ApiError.NetworkError }
        h.open()
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.retry)
        h.api.status = { invitation() }
    }

    private fun TestScope.assert_link_forgotten(h: harness) {
        h.controller.resume()
        advanceUntilIdle()
        assertNull(h.prompt)
        assertTrue(h.api.joins.isEmpty())
        assertNull(h.store.saved)
    }

    @Test
    fun signing_out_forgets_the_link_for_the_next_account() = check { h ->
        offline_link(h)
        h.controller.forget_link()
        assertNull(h.store.saved)
        h.switch(null)
        h.controller.resume()
        advanceUntilIdle()
        assertNull(h.prompt)
        h.switch("two")
        assert_link_forgotten(h)
    }

    @Test
    fun signing_out_forgets_a_link_saved_by_an_earlier_run() = check(fake_store(link().value)) { h ->
        h.controller.forget_link()
        h.switch("two")
        assert_link_forgotten(h)
    }

    @Test
    fun signing_out_right_after_opening_a_link_leaves_nothing_saved() = check { h ->
        h.controller.open_link(link())
        h.controller.forget_link()
        advanceUntilIdle()
        assertNull(h.store.saved)
        h.switch("two")
        assert_link_forgotten(h)
    }

    @Test
    fun signing_out_after_choosing_another_account_still_forgets_the_link() = check { h ->
        offline_link(h)
        h.controller.close_keeping_link()
        h.controller.forget_link()
        h.switch("two")
        assert_link_forgotten(h)
    }

    @Test
    fun choosing_another_account_from_the_invitation_keeps_the_link() = check { h ->
        h.api.status = { invitation(state = family_invite_states.other_account) }
        h.open()
        advanceUntilIdle()
        h.controller.close_keeping_link()
        h.api.status = { invitation() }
        h.switch("two")
        h.controller.resume()
        advanceUntilIdle()
        tap_join(h)
        assertEquals(listOf(false), h.api.joins)
        assertNull(h.store.saved)
    }

    @Test
    fun an_ordinary_switch_forgets_the_link() = check { h ->
        offline_link(h)
        h.switch("two")
        assert_link_forgotten(h)
    }

    @Test
    fun the_choice_to_switch_covers_one_switch_only() = check { h ->
        offline_link(h)
        h.controller.close_keeping_link()
        h.api.status = { throw ApiError.NetworkError }
        h.switch("two")
        h.controller.resume()
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.retry)
        h.switch("three")
        assert_link_forgotten(h)
    }

    @Test
    fun a_link_opened_after_signing_out_survives_sign_in() = check { h ->
        h.controller.forget_link()
        h.switch(null)
        h.open()
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.sign_in_needed)
        assertEquals(link().value, h.store.saved)
        h.controller.close_keeping_link()
        h.switch("two")
        h.controller.resume()
        advanceUntilIdle()
        tap_join(h)
        assertEquals(listOf(false), h.api.joins)
    }

    @Test
    fun an_expired_session_keeps_the_link_for_the_same_account_only() {
        for ((next, joins) in mapOf("one" to listOf(false), "two" to emptyList())) check { h ->
            offline_link(h)
            h.controller.end_session("one")
            h.switch(null)
            advanceUntilIdle()
            assertNull(next, h.store.saved)
            h.switch(next)
            h.controller.resume()
            advanceUntilIdle()
            if (next == "one") tap_join(h)
            assertEquals(next, joins, h.api.joins)
            assertNull(next, h.store.saved)
            if (next == "two") assertNull(h.prompt)
        }
    }

    @Test
    fun a_session_that_expires_at_launch_ties_the_saved_link_to_its_account() {
        for ((next, joins) in mapOf("one" to listOf(false), "two" to emptyList())) {
            check(fake_store(link().value), account = null) { h ->
                h.controller.end_session("one")
                advanceUntilIdle()
                assertNull(next, h.store.saved)
                h.switch(next)
                h.controller.resume()
                advanceUntilIdle()
                if (next == "one") tap_join(h)
                assertEquals(next, joins, h.api.joins)
            }
        }
    }

    @Test
    fun switching_accounts_clears_the_list_and_ignores_the_old_buttons() = check { h ->
        h.api.invitations = listOf(invitation())
        h.controller.refresh()
        advanceUntilIdle()
        assertEquals("invite", h.controller.state.value.ready_for("one")?.id)
        assertNull(h.controller.state.value.ready_for("two"))
        h.account = "two"
        h.controller.accept("invite")
        advanceUntilIdle()
        assertTrue(h.api.accepts.isEmpty())
        h.controller.set_account("two")
        assertTrue(h.controller.state.value.invitations.isEmpty())
    }

    @Test
    fun a_confirmation_shown_to_one_account_is_not_sent_by_another() = check { h ->
        h.api.invitations = listOf(invitation(needs_confirmation = true))
        h.controller.refresh()
        advanceUntilIdle()
        h.controller.accept("invite")
        h.account = "two"
        h.controller.confirm()
        advanceUntilIdle()
        assertTrue(h.api.accepts.isEmpty())
    }

    @Test
    fun a_double_tap_accepts_once_and_the_notice_stays_away() = check { h ->
        h.api.invitations = listOf(invitation())
        h.controller.refresh()
        advanceUntilIdle()
        h.controller.accept("invite")
        h.controller.accept("invite")
        advanceUntilIdle()
        assertEquals(listOf("invite" to false), h.api.accepts)
        assertTrue(h.prompt is family_invite_prompt.joined)
        h.controller.refresh(force = true)
        advanceUntilIdle()
        assertNull(h.controller.state.value.ready_for("one"))
    }

    @Test
    fun accepting_reports_what_changed_on_the_server() {
        val codes = mapOf(
            "FAMILY_FULL" to family_invite_states.full,
            "FAMILY_OTHER_FAMILY" to family_invite_states.other_family,
            "FAMILY_UNAVAILABLE" to family_invite_states.unavailable,
        )
        for ((code, state) in codes) check { h ->
            h.api.invitations = listOf(invitation())
            h.controller.refresh()
            advanceUntilIdle()
            h.api.answer = { throw ApiError.Conflict("changed", code) }
            h.api.invitations = listOf(invitation(state = state))
            h.controller.accept("invite")
            advanceUntilIdle()
            assertEquals(state, (h.prompt as family_invite_prompt.blocked).invitation.state)
            assertEquals(1, h.controller.state.value.invitations.size)
        }
    }

    @Test
    fun a_revoked_invitation_disappears_after_accept() = check { h ->
        h.api.invitations = listOf(invitation())
        h.controller.refresh()
        advanceUntilIdle()
        h.api.answer = { throw ApiError.Conflict("gone", "FAMILY_INVITE_GONE") }
        h.api.invitations = emptyList()
        h.controller.accept("invite")
        advanceUntilIdle()
        assertEquals(family_invite_states.gone, (h.prompt as family_invite_prompt.blocked).invitation.state)
        assertTrue(h.controller.state.value.invitations.isEmpty())
    }

    @Test
    fun accepting_twice_across_devices_is_a_success() = check { h ->
        h.api.invitations = listOf(invitation())
        h.controller.refresh()
        advanceUntilIdle()
        h.api.answer = { throw ApiError.Conflict("member", "FAMILY_ALREADY_MEMBER") }
        h.controller.accept("invite")
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.joined)
    }

    @Test
    fun declining_asks_first_then_removes_the_invitation() = check { h ->
        h.api.invitations = listOf(invitation())
        h.controller.refresh()
        advanceUntilIdle()
        h.controller.decline("invite")
        assertTrue(h.prompt is family_invite_prompt.confirm_decline)
        assertTrue(h.api.declines.isEmpty())
        h.controller.confirm()
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(listOf("invite"), h.api.declines)
        assertNull(h.prompt)
        h.controller.refresh(force = true)
        advanceUntilIdle()
        assertTrue(h.controller.state.value.invitations.isEmpty())
    }

    @Test
    fun a_failed_decline_keeps_the_invitation() = check { h ->
        h.api.invitations = listOf(invitation())
        h.controller.refresh()
        advanceUntilIdle()
        h.api.decline_answer = { throw ApiError.ServerError(500) }
        h.controller.decline("invite")
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(family_invite_step.decline, (h.prompt as family_invite_prompt.retry).step)
        assertEquals(1, h.controller.state.value.invitations.size)
    }

    @Test
    fun a_failed_reload_keeps_the_list_and_says_so() = check { h ->
        h.api.invitations = listOf(invitation())
        h.controller.refresh()
        advanceUntilIdle()
        h.api.list_failure = ApiError.NetworkError
        h.controller.refresh(force = true)
        advanceUntilIdle()
        assertTrue(h.controller.state.value.load_failed)
        assertEquals(1, h.controller.state.value.invitations.size)
    }

    @Test
    fun reloads_are_spaced_unless_an_event_asks_for_one() = check { h ->
        h.controller.refresh()
        advanceUntilIdle()
        h.controller.refresh()
        advanceUntilIdle()
        assertEquals(1, h.api.lists)
        h.controller.refresh(force = true)
        advanceUntilIdle()
        assertEquals(2, h.api.lists)
        h.clock += FamilyInvitesController.min_list_gap_ms
        h.controller.refresh()
        advanceUntilIdle()
        assertEquals(3, h.api.lists)
    }

    @Test
    fun an_open_question_follows_a_live_change() = check { h ->
        h.api.invitations = listOf(invitation(needs_confirmation = true))
        h.controller.refresh()
        advanceUntilIdle()
        h.controller.accept("invite")
        h.api.invitations = listOf(invitation(state = family_invite_states.full))
        h.controller.refresh(force = true)
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.blocked)
        h.controller.confirm()
        advanceUntilIdle()
        assertTrue(h.api.accepts.isEmpty())
    }

    @Test
    fun a_link_question_stays_when_the_short_list_does_not_hold_it() = check { h ->
        h.api.status = { invitation(needs_confirmation = true) }
        h.open()
        advanceUntilIdle()
        h.controller.refresh(force = true)
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.confirm)
    }

    @Test
    fun a_link_waits_until_the_session_belongs_to_the_account() = check { h ->
        h.account = null
        assertFalse(h.controller.is_session_ready())
        h.open()
        advanceUntilIdle()
        assertTrue(h.api.joins.isEmpty())
        h.account = "one"
        assertTrue(h.controller.is_session_ready())
        h.controller.resume()
        advanceUntilIdle()
        tap_join(h)
        assertEquals(listOf(false), h.api.joins)
    }

    private fun TestScope.tap_join(h: harness) {
        assertTrue(h.prompt is family_invite_prompt.confirm)
        assertTrue(h.api.joins.isEmpty())
        h.controller.confirm()
        advanceUntilIdle()
    }

    private fun shown_rule(h: harness): FamilyRetentionRule? =
        (h.prompt as family_invite_prompt.confirm).invitation.retention_rule

    private suspend fun TestScope.listed_with(h: harness, rule: FamilyRetentionRule?) {
        h.api.invitations = listOf(invitation(rule = rule))
        h.controller.refresh(force = true)
        advanceUntilIdle()
    }

    @Test
    fun a_link_without_a_rule_joins_without_a_rule_version() = check { h ->
        h.open()
        advanceUntilIdle()
        tap_join(h)
        assertEquals(listOf<Long?>(null), h.api.join_versions)
    }

    @Test
    fun a_link_with_a_rule_shows_it_before_joining_and_sends_its_version() = check { h ->
        h.api.status = { invitation(rule = first_rule) }
        h.open()
        advanceUntilIdle()
        assertEquals(first_rule, shown_rule(h))
        assertTrue(h.api.joins.isEmpty())
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(listOf<Long?>(3L), h.api.join_versions)
        assertTrue(h.prompt is family_invite_prompt.joined)
    }

    @Test
    fun a_rule_that_changed_during_a_link_join_is_shown_again() = check { h ->
        h.api.status = { invitation(rule = first_rule) }
        h.open()
        advanceUntilIdle()
        h.api.answer = { throw ApiError.Conflict("changed", "FAMILY_RULE_CHANGED") }
        h.api.status = { invitation(rule = second_rule) }
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(second_rule, shown_rule(h))
        assertEquals(listOf<Long?>(3L), h.api.join_versions)
        h.api.answer = { FamilyJoined("group", "family", 0) }
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(listOf<Long?>(3L, 4L), h.api.join_versions)
        assertTrue(h.prompt is family_invite_prompt.joined)
    }

    @Test
    fun a_link_join_retried_after_a_rule_change_asks_first() = check { h ->
        h.api.status = { invitation(rule = first_rule) }
        h.api.answer = { throw ApiError.NetworkError }
        h.open()
        advanceUntilIdle()
        h.controller.confirm()
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.retry)
        h.api.status = { invitation(rule = second_rule) }
        h.controller.retry()
        advanceUntilIdle()
        assertEquals(second_rule, shown_rule(h))
        assertEquals(listOf<Long?>(3L), h.api.join_versions)
    }

    @Test
    fun accepting_an_invitation_with_a_rule_shows_it_and_sends_its_version() = check { h ->
        listed_with(h, first_rule)
        h.controller.accept("invite")
        advanceUntilIdle()
        assertEquals(first_rule, shown_rule(h))
        assertTrue(h.api.accepts.isEmpty())
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(listOf<Long?>(3L), h.api.accept_versions)
    }

    @Test
    fun a_rule_that_changed_during_accept_is_shown_again() = check { h ->
        listed_with(h, first_rule)
        h.controller.accept("invite")
        h.api.answer = { throw ApiError.Conflict("changed", "FAMILY_RULE_CHANGED") }
        h.api.invitations = listOf(invitation(rule = second_rule))
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(second_rule, shown_rule(h))
        assertEquals(listOf<Long?>(3L), h.api.accept_versions)
    }

    @Test
    fun a_rule_change_that_cannot_be_reloaded_is_never_accepted_on_retry() = check { h ->
        listed_with(h, first_rule)
        h.controller.accept("invite")
        h.api.answer = { throw ApiError.Conflict("changed", "FAMILY_RULE_CHANGED") }
        h.api.list_failure = ApiError.NetworkError
        h.controller.confirm()
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.retry)
        h.api.list_failure = null
        h.api.invitations = listOf(invitation(rule = second_rule))
        h.controller.retry()
        advanceUntilIdle()
        assertEquals(second_rule, shown_rule(h))
        assertEquals(1, h.api.accepts.size)
    }

    @Test
    fun an_approved_rule_is_sent_again_after_a_network_error() = check { h ->
        listed_with(h, first_rule)
        h.controller.accept("invite")
        h.api.answer = { throw ApiError.NetworkError }
        h.controller.confirm()
        advanceUntilIdle()
        h.api.answer = { FamilyJoined("group", "family", 0) }
        h.controller.retry()
        advanceUntilIdle()
        assertEquals(listOf<Long?>(3L, 3L), h.api.accept_versions)
    }

    @Test
    fun a_link_with_plan_settings_shows_them_before_joining_and_sends_their_hash() = check { h ->
        h.api.status = { invitation(policy = first_policy) }
        h.open()
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.confirm)
        assertTrue(h.api.joins.isEmpty())
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(listOf<String?>("first"), h.api.join_policies)
    }

    @Test
    fun a_listed_invitation_with_plan_settings_is_reviewed_before_accepting() = check { h ->
        val listed = invitation(policy = first_policy)
        h.api.invitations = listOf(listed)
        h.api.status = { listed }
        h.controller.refresh(force = true)
        advanceUntilIdle()
        h.controller.accept("invite")
        advanceUntilIdle()
        assertTrue(h.prompt is family_invite_prompt.confirm)
        assertTrue(h.api.accepts.isEmpty())
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(listOf<String?>("first"), h.api.accept_policies)
    }

    @Test
    fun changed_plan_settings_are_shown_again_and_not_resent() = check { h ->
        h.api.status = { invitation(policy = first_policy) }
        h.open()
        advanceUntilIdle()
        h.api.status = { invitation(policy = second_policy) }
        h.api.answer = { throw ApiError.Conflict("changed", FAMILY_POLICY_CHANGED_CODE) }
        h.controller.confirm()
        advanceUntilIdle()
        assertEquals(second_policy, (h.prompt as family_invite_prompt.confirm).invitation.plan_policy)
        assertEquals(listOf<String?>("first"), h.api.join_policies)
    }

    companion object {
        val first_policy = FamilyPlanPolicy(security = FamilySecurityPolicy(require_2fa = true), payload_hash = "first")
        val second_policy = FamilyPlanPolicy(security = FamilySecurityPolicy(require_2fa = true), payload_hash = "second")

        val first_rule = FamilyRetentionRule(version = 3, trash_days = 30, spam_days = null)
        val second_rule = FamilyRetentionRule(version = 4, trash_days = 7, spam_days = null)

        fun link() = family_invite_link("invite-link-for-tests")

        fun invitation(
            state: String = family_invite_states.ready,
            needs_confirmation: Boolean = false,
            replaces: FamilyReplacedPlan? = null,
            rule: FamilyRetentionRule? = null,
            policy: FamilyPlanPolicy? = null,
        ) = FamilyInvitation(
            state = state,
            id = "invite",
            owner_name = "Sam",
            plan_name = "Family",
            allocated_storage_bytes = 0,
            account_address = "me@example.org",
            needs_confirmation = needs_confirmation,
            replaces_plan = replaces,
            retention_rule = rule,
            plan_policy = policy,
        )
    }
}
