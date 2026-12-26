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
import kotlinx.serialization.json.Json
import org.astermail.android.api.ApiError
import org.astermail.android.api.family.FamilyAccountChanged
import org.astermail.android.api.family.FamilyApi
import org.astermail.android.api.family.FamilyConsentAnswered
import org.astermail.android.api.family.FamilyConsentRequest
import org.astermail.android.api.family.FamilyInvitation
import org.astermail.android.api.family.FamilyInvitePreview
import org.astermail.android.api.family.FamilyJoined
import org.astermail.android.api.family.FamilySecurityPolicy
import org.astermail.android.api.family.FamilyPlanPolicy
import org.astermail.android.api.family.FamilyMemberPlanPolicy
import org.astermail.android.api.family.FamilyMemberRetention
import org.astermail.android.api.family.FamilyRetentionRule
import org.astermail.android.api.family.ListFamilyInvitationsResponse
import org.astermail.android.api.family.ListReservationsResponse
import org.astermail.android.api.family.ListSharedMailboxesResponse
import org.astermail.android.api.family.RegenerateClaimLinkResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilyAnswersControllerTest {

    private class fake_api : FamilyApi {
        var policy: () -> FamilyMemberRetention = { FamilyMemberRetention() }
        var requests: () -> List<FamilyConsentRequest> = { emptyList() }
        var is_owner: () -> Boolean = { false }
        var rule_answer: (Boolean) -> FamilyMemberRetention = { error("unused") }
        var request_answer: () -> Unit = {}
        var gate: CompletableDeferred<Unit>? = null
        var plan: () -> FamilyMemberPlanPolicy = { throw ApiError.NotFoundError }
        var plan_answer: (Boolean) -> FamilyMemberPlanPolicy = { error("unused") }
        val plan_answers = mutableListOf<Pair<String, Boolean>>()
        val rule_answers = mutableListOf<Pair<Long, Boolean>>()
        val request_answers = mutableListOf<Triple<String, Boolean, String?>>()

        override suspend fun list_reservations(): ListReservationsResponse = error("unused")
        override suspend fun release_reservation(id: String) = error("unused")
        override suspend fun regenerate_claim_link(id: String): RegenerateClaimLinkResponse = error("unused")
        override suspend fun list_invitations(): ListFamilyInvitationsResponse = error("unused")
        override suspend fun invitation_status(link_token: String): FamilyInvitation = error("unused")
        override suspend fun preview_invitation(link_token: String): FamilyInvitePreview = error("unused")
        override suspend fun join_with_link(
            link_token: String,
            confirmed: Boolean?,
            accepted_rule_version: Long?,
            ending_plans_key: String?,
            accepted_policy_hash: String?,
            still_current: () -> Boolean,
        ): FamilyJoined = error("unused")
        override suspend fun accept_invitation(
            id: String,
            confirmed: Boolean,
            accepted_rule_version: Long?,
            ending_plans_key: String?,
            accepted_policy_hash: String?,
            still_current: () -> Boolean,
        ): FamilyJoined = error("unused")
        override suspend fun decline_invitation(id: String, still_current: () -> Boolean) = error("unused")

        override suspend fun list_shared_mailboxes() = ListSharedMailboxesResponse(viewer_is_owner = is_owner())

        override suspend fun member_retention(): FamilyMemberRetention = policy()

        override suspend fun list_consent_requests(): List<FamilyConsentRequest> = requests()

        override suspend fun member_plan_policy(): FamilyMemberPlanPolicy = plan()

        override suspend fun answer_plan_policy(
            payload_hash: String,
            accepted: Boolean,
            still_current: () -> Boolean,
        ): FamilyMemberPlanPolicy {
            if (!still_current()) throw FamilyAccountChanged()
            plan_answers += payload_hash to accepted
            return plan_answer(accepted)
        }

        override suspend fun answer_retention(
            version: Long,
            accepted: Boolean,
            still_current: () -> Boolean,
        ): FamilyMemberRetention {
            gate?.await()
            if (!still_current()) throw FamilyAccountChanged()
            rule_answers += version to accepted
            return rule_answer(accepted)
        }

        override suspend fun answer_consent_request(
            id: String,
            accepted: Boolean,
            payload_hash: String?,
            still_current: () -> Boolean,
        ): FamilyConsentAnswered {
            gate?.await()
            if (!still_current()) throw FamilyAccountChanged()
            request_answers += Triple(id, accepted, payload_hash)
            request_answer()
            return FamilyConsentAnswered("pending")
        }
    }

    private class harness(scope: TestScope) {
        val api = fake_api()
        var account: String? = "one"
        val controller = FamilyAnswersController(
            api = { api },
            current_account = { account },
            scope = scope,
        ).also { it.set_account(account) }
        val state get() = controller.state.value
        val notice get() = state.message?.notice
    }

    private fun check(block: suspend TestScope.(harness) -> Unit) =
        runTest(StandardTestDispatcher()) { block(harness(this)) }

    private fun TestScope.load(h: harness) {
        h.controller.refresh()
        advanceUntilIdle()
    }

    private fun TestScope.answer(h: harness, accepted: Boolean) {
        h.controller.answer_request(h.state.shown_requests.single(), accepted)
        advanceUntilIdle()
    }

    private fun member_plan(hash: String, state: String? = null) = FamilyMemberPlanPolicy(
        current = FamilyPlanPolicy(security = FamilySecurityPolicy(require_2fa = true)),
        payload_hash = hash,
        state = state,
        needs_answer = state == null,
        applied = FamilyPlanPolicy(),
    )

    @Test
    fun an_unchanged_plan_hash_asks_nothing() = check { h ->
        val current = member_plan("first").current
        for (plan in listOf(member_plan("first", state = "accepted"), member_plan("first").copy(applied = current))) {
            h.api.plan = { plan }
            load(h)
            assertTrue(h.state.pending_keys.isEmpty())
            assertFalse(h.state.has_notice)
        }
    }

    @Test
    fun a_child_account_is_not_asked_to_accept() = check { h ->
        h.api.policy = {
            FamilyMemberRetention(
                plan_rule = FamilyRetentionRule(version = 1, trash_days = 30),
                state = "legacy",
                needs_answer = false,
            )
        }
        h.api.plan = { member_plan("first") }
        load(h)
        assertNull(h.state.shown_plan)
        assertTrue(h.state.pending_keys.isEmpty())
        assertFalse(h.state.has_notice)
    }

    @Test
    fun missing_plan_data_asks_nothing() = check { h ->
        h.api.plan = { member_plan("first").copy(applied = null) }
        load(h)
        assertNull(h.state.shown_plan)
        assertFalse(h.state.has_notice)
    }

    @Test
    fun a_network_error_asks_nothing() = check { h ->
        h.api.policy = { throw ApiError.NetworkError }
        h.api.requests = { throw ApiError.NetworkError }
        h.api.plan = { throw ApiError.NetworkError }
        load(h)
        assertFalse(h.state.has_notice)
        assertTrue(h.api.plan_answers.isEmpty())
    }

    @Test
    fun a_failed_load_is_retried_without_asking() = check { h ->
        var attempts = 0
        h.api.plan = {
            attempts += 1
            if (attempts == 1) throw ApiError.NetworkError
            member_plan("first")
        }
        load(h)
        assertEquals(2, attempts)
        assertFalse(h.state.load_failed)
    }

    @Test
    fun a_failed_owner_check_asks_about_no_request() = check { h ->
        h.api.requests = { listOf(request()) }
        h.api.is_owner = { throw ApiError.NetworkError }
        load(h)
        assertTrue(h.state.shown_requests.isEmpty())
        assertFalse(h.state.has_notice)
    }

    @Test
    fun several_changes_share_one_notice_that_stays_dismissed() = check { h ->
        h.api.policy = { policy() }
        h.api.requests = { listOf(request()) }
        h.api.plan = { member_plan("first") }
        load(h)
        assertEquals(3, h.state.pending_keys.size)
        assertTrue(h.state.has_notice)
        h.controller.dismiss_notice()
        load(h)
        assertFalse(h.state.has_notice)
        assertEquals(3, h.state.pending_keys.size)
        assertTrue(h.api.rule_answers.isEmpty())
        assertTrue(h.api.plan_answers.isEmpty())
        h.api.plan = { member_plan("second") }
        load(h)
        assertTrue(h.state.has_notice)
    }

    @Test
    fun plan_settings_are_accepted_with_the_hash_that_was_shown() = check { h ->
        h.api.plan = { member_plan("first") }
        h.api.plan_answer = { member_plan("first", state = "accepted") }
        load(h)
        h.controller.answer_plan(h.state.shown_plan!!, true)
        advanceUntilIdle()
        assertEquals(listOf("first" to true), h.api.plan_answers)
        assertEquals("accepted", h.state.shown_plan?.state)
    }

    @Test
    fun changed_plan_settings_are_shown_and_asked_again() = check { h ->
        h.api.plan = { member_plan("first") }
        load(h)
        h.api.plan = { member_plan("second") }
        h.api.plan_answer = { throw ApiError.Conflict("changed", "FAMILY_POLICY_CHANGED") }
        h.controller.answer_plan(h.state.shown_plan!!, true)
        advanceUntilIdle()
        assertEquals("second", h.state.shown_plan?.payload_hash)
        assertEquals(family_answer_notice.plan_changed, h.notice)
        assertEquals(listOf("first" to true), h.api.plan_answers)
    }

    @Test
    fun a_server_without_plan_settings_is_not_an_error() = check { h ->
        load(h)
        assertNull(h.state.shown_plan)
        assertFalse(h.state.load_failed)
    }

    @Test
    fun an_older_server_shows_nothing() = check { h ->
        h.api.policy = { FamilyMemberRetention(trash_retention_days = 30, enforce_on_members = true) }
        load(h)
        assertNull(h.state.shown_rule)
        assertTrue(h.state.shown_requests.isEmpty())
        assertFalse(h.state.load_failed)
    }

    @Test
    fun a_server_without_these_pages_is_not_an_error() = check { h ->
        h.api.policy = { throw ApiError.NotFoundError }
        h.api.requests = { throw ApiError.NotFoundError }
        load(h)
        assertNull(h.state.shown_rule)
        assertFalse(h.state.load_failed)
    }

    @Test
    fun an_unknown_rule_state_shows_no_question() = check { h ->
        h.api.policy = { policy(state = "something_new", needs_answer = false) }
        load(h)
        assertNull(h.state.shown_rule)
        assertNull(h.state.open_rule)
    }

    @Test
    fun a_waiting_rule_is_accepted_with_its_version() = check { h ->
        h.api.policy = { policy() }
        h.api.rule_answer = { policy(state = "accepted", needs_answer = false) }
        load(h)
        assertEquals(first_rule, h.state.open_rule)
        h.controller.accept_rule(first_rule)
        h.controller.accept_rule(first_rule)
        advanceUntilIdle()
        assertEquals(listOf(3L to true), h.api.rule_answers)
        assertNull(h.state.open_rule)
        assertEquals(first_rule, h.state.shown_rule)
    }

    @Test
    fun declining_a_rule_asks_before_sending() = check { h ->
        h.api.policy = { policy(state = "legacy") }
        h.api.rule_answer = { policy(state = "declined", needs_answer = false) }
        load(h)
        h.controller.decline_rule(first_rule)
        advanceUntilIdle()
        assertEquals(first_rule, h.state.declining_rule)
        assertTrue(h.api.rule_answers.isEmpty())
        h.controller.confirm_decline_rule()
        advanceUntilIdle()
        assertEquals(listOf(3L to false), h.api.rule_answers)
        assertNull(h.state.declining_rule)
        assertEquals("declined", h.state.policy?.state)
    }

    @Test
    fun cancelling_a_decline_keeps_the_question_open() = check { h ->
        h.api.policy = { policy() }
        load(h)
        h.controller.decline_rule(first_rule)
        h.controller.cancel_decline_rule()
        advanceUntilIdle()
        assertEquals(first_rule, h.state.open_rule)
        assertTrue(h.api.rule_answers.isEmpty())
    }

    @Test
    fun a_changed_rule_is_shown_and_asked_again() = check { h ->
        h.api.policy = { policy() }
        load(h)
        h.api.policy = { policy(rule = second_rule) }
        h.api.rule_answer = { throw ApiError.Conflict("changed", "FAMILY_RULE_CHANGED") }
        h.controller.accept_rule(first_rule)
        advanceUntilIdle()
        assertEquals(second_rule, h.state.open_rule)
        assertEquals(family_answer_notice.rule_changed, h.notice)
        assertEquals(listOf(3L to true), h.api.rule_answers)
    }

    @Test
    fun a_changed_rule_that_cannot_be_reloaded_offers_no_old_answer() = check { h ->
        h.api.policy = { policy() }
        load(h)
        h.api.policy = { throw ApiError.NetworkError }
        h.api.rule_answer = { throw ApiError.Conflict("changed", "FAMILY_RULE_CHANGED") }
        h.controller.accept_rule(first_rule)
        advanceUntilIdle()
        assertNull(h.state.open_rule)
        assertTrue(h.state.load_failed)
        h.api.policy = { policy(rule = second_rule) }
        load(h)
        assertEquals(second_rule, h.state.open_rule)
        assertFalse(h.state.load_failed)
    }

    @Test
    fun a_rule_answer_from_someone_who_left_closes_the_question() = check { h ->
        h.api.policy = { policy() }
        load(h)
        h.api.rule_answer = { throw ApiError.NotFoundError }
        h.controller.accept_rule(first_rule)
        advanceUntilIdle()
        assertNull(h.state.shown_rule)
        assertEquals(family_answer_notice.not_member, h.notice)
    }

    @Test
    fun a_network_error_keeps_the_rule_question_open() = check { h ->
        h.api.policy = { policy() }
        load(h)
        h.api.rule_answer = { throw ApiError.NetworkError }
        h.controller.accept_rule(first_rule)
        advanceUntilIdle()
        assertEquals(first_rule, h.state.open_rule)
        assertEquals(family_answer_notice.offline, h.notice)
        assertNull(h.state.busy_target)
    }

    @Test
    fun a_waiting_request_is_answered_with_its_hash() {
        for (accepted in listOf(true, false)) check { h ->
            h.api.requests = { listOf(request()) }
            load(h)
            assertTrue(h.state.shown_requests.single().is_open())
            h.api.requests = { listOf(request().copy(responded = true, accepted = accepted)) }
            answer(h, accepted)
            assertEquals(listOf(Triple("r1", accepted, "hash" as String?)), h.api.request_answers)
            assertEquals(accepted, h.state.shown_requests.single().accepted)
            assertFalse(h.state.shown_requests.single().is_open())
        }
    }

    @Test
    fun a_request_that_leaves_the_list_still_confirms_the_answer() = check { h ->
        h.api.requests = { listOf(request()) }
        load(h)
        h.api.requests = { emptyList() }
        answer(h, true)
        assertEquals(family_answer_notice.consent_accepted, h.notice)
    }

    @Test
    fun a_withdrawn_request_is_shown_and_cannot_be_answered() = check { h ->
        h.api.requests = { listOf(request().copy(status = "cancelled")) }
        load(h)
        assertTrue(h.state.shown_requests.single().is_withdrawn())
        answer(h, true)
        assertTrue(h.api.request_answers.isEmpty())
    }

    @Test
    fun a_withdrawn_request_can_be_dismissed_and_stays_away() = check { h ->
        h.api.requests = { listOf(request().copy(status = "cancelled")) }
        load(h)
        h.controller.dismiss_request(h.state.shown_requests.single())
        assertTrue(h.state.shown_requests.isEmpty())
        load(h)
        assertTrue(h.state.shown_requests.isEmpty())
        assertTrue(h.api.request_answers.isEmpty())
    }

    @Test
    fun an_open_request_cannot_be_dismissed() = check { h ->
        h.api.requests = { listOf(request()) }
        load(h)
        h.controller.dismiss_request(h.state.shown_requests.single())
        assertEquals(1, h.state.shown_requests.size)
    }

    @Test
    fun an_earlier_rule_waits_only_until_its_start() = check { h ->
        val starts = mapOf("2099-01-01T00:00:00Z" to true, "2020-01-01T00:00:00Z" to false, null to false)
        for ((start, is_waiting) in starts) {
            h.api.policy = { policy(state = "accepted", rule = second_rule, limit_starts_at = start) }
            load(h)
            assertEquals(second_rule, h.state.open_rule)
            assertEquals(is_waiting, h.state.is_earlier_rule_waiting)
        }
        h.api.policy = { waiting() }
        load(h)
        assertFalse(h.state.is_earlier_rule_waiting)
    }

    @Test
    fun a_request_with_an_unknown_status_is_left_out() = check { h ->
        h.api.requests = { listOf(request().copy(status = "something_new")) }
        load(h)
        assertTrue(h.state.shown_requests.isEmpty())
    }

    @Test
    fun a_request_changed_on_the_server_is_shown_again() = check { h ->
        h.api.requests = { listOf(request()) }
        load(h)
        h.api.requests = { listOf(request().copy(payload_hash = "newer")) }
        h.api.request_answer = { throw ApiError.Conflict("changed", "FAMILY_CONSENT_CHANGED") }
        answer(h, true)
        assertEquals("newer", h.state.shown_requests.single().payload_hash)
        assertTrue(h.state.shown_requests.single().is_open())
        assertEquals(family_answer_notice.consent_changed, h.notice)
        assertEquals(1, h.api.request_answers.size)
    }

    @Test
    fun a_request_the_owner_replaced_is_removed_and_not_sent_again() = check { h ->
        h.api.requests = { listOf(request()) }
        load(h)
        h.api.request_answer = { throw ApiError.Conflict("cancelled", "FAMILY_CONSENT_CANCELLED") }
        answer(h, true)
        load(h)
        assertTrue(h.state.shown_requests.isEmpty())
        assertEquals(family_answer_notice.consent_cancelled, h.notice)
        assertEquals(1, h.api.request_answers.size)
    }

    @Test
    fun a_request_that_is_over_reloads_the_list() = check { h ->
        h.api.requests = { listOf(request()) }
        load(h)
        h.api.requests = { emptyList() }
        h.api.request_answer = { throw ApiError.NotFoundError }
        answer(h, false)
        assertTrue(h.state.shown_requests.isEmpty())
        assertEquals(family_answer_notice.consent_settled, h.notice)
    }

    @Test
    fun a_network_error_keeps_the_request_open() = check { h ->
        h.api.requests = { listOf(request()) }
        load(h)
        h.api.request_answer = { throw ApiError.NetworkError }
        answer(h, true)
        assertTrue(h.state.shown_requests.single().is_open())
        assertEquals(family_answer_notice.offline, h.notice)
        assertNull(h.state.busy_target)
    }

    @Test
    fun a_change_the_app_cannot_read_can_only_be_declined() = check { h ->
        h.api.requests = { listOf(request().copy(change = Json.parseToJsonElement("[1]"))) }
        load(h)
        answer(h, true)
        assertTrue(h.api.request_answers.isEmpty())
        answer(h, false)
        assertEquals(1, h.api.request_answers.size)
    }

    @Test
    fun the_owner_does_not_see_their_own_requests() = check { h ->
        h.api.requests = { listOf(request()) }
        h.api.is_owner = { true }
        load(h)
        assertTrue(h.state.shown_requests.isEmpty())
    }

    @Test
    fun a_failed_reload_keeps_the_questions_and_says_so() = check { h ->
        h.api.policy = { policy() }
        h.api.requests = { listOf(request()) }
        load(h)
        h.api.policy = { throw ApiError.NetworkError }
        h.api.requests = { throw ApiError.NetworkError }
        load(h)
        assertEquals(first_rule, h.state.open_rule)
        assertEquals(1, h.state.shown_requests.size)
        assertTrue(h.state.load_failed)
    }

    @Test
    fun an_answer_is_never_sent_by_an_account_that_was_switched_in() = check { h ->
        h.api.policy = { policy() }
        load(h)
        h.api.gate = CompletableDeferred()
        h.controller.accept_rule(first_rule)
        advanceUntilIdle()
        h.account = "two"
        h.controller.set_account("two")
        h.api.gate?.complete(Unit)
        advanceUntilIdle()
        assertTrue(h.api.rule_answers.isEmpty())
        assertNull(h.state.policy)
        assertNull(h.state.busy_target)
    }

    @Test
    fun an_accepted_rule_can_be_canceled_before_it_starts() = check { h ->
        h.api.policy = { waiting() }
        h.api.rule_answer = { policy(state = "declined", needs_answer = false) }
        load(h)
        assertEquals(first_rule, h.state.waiting_rule)
        assertNull(h.state.open_rule)
        h.controller.cancel_rule(first_rule)
        advanceUntilIdle()
        assertEquals(listOf(3L to false), h.api.rule_answers)
        assertNull(h.state.waiting_rule)
    }

    @Test
    fun a_rule_that_already_started_has_no_wait_to_cancel() = check { h ->
        for (start in listOf("2020-01-01T00:00:00Z", null, "soon")) {
            h.api.policy = { policy(state = "accepted", needs_answer = false, limit_starts_at = start) }
            load(h)
            assertNull(h.state.waiting_rule)
            h.controller.cancel_rule(first_rule)
            advanceUntilIdle()
        }
        assertTrue(h.api.rule_answers.isEmpty())
    }

    @Test
    fun a_failed_cancel_keeps_the_waiting_rule() = check { h ->
        h.api.policy = { waiting() }
        h.api.rule_answer = { throw ApiError.NetworkError }
        load(h)
        h.controller.cancel_rule(first_rule)
        advanceUntilIdle()
        assertEquals(first_rule, h.state.waiting_rule)
        assertNull(h.state.busy_target)
    }

    @Test
    fun a_request_without_its_change_can_only_be_declined() = check { h ->
        val hidden = request().copy(change = null)
        h.api.requests = { listOf(hidden) }
        load(h)
        h.controller.answer_request(hidden, accepted = true)
        advanceUntilIdle()
        assertTrue(h.api.request_answers.isEmpty())
        h.controller.answer_request(hidden, accepted = false)
        advanceUntilIdle()
        assertEquals(listOf(false), h.api.request_answers.map { it.second })
    }

    private companion object {
        val first_rule = FamilyRetentionRule(version = 3, trash_days = 30, spam_days = null)
        val second_rule = FamilyRetentionRule(version = 4, trash_days = 7, spam_days = null)

        fun policy(
            state: String? = null,
            needs_answer: Boolean = true,
            rule: FamilyRetentionRule? = first_rule,
            limit_starts_at: String? = null,
        ) = FamilyMemberRetention(
            enforce_on_members = true,
            plan_rule = rule,
            state = state,
            needs_answer = needs_answer,
            limit_starts_at = limit_starts_at,
        )

        fun waiting() =
            policy(state = "accepted", needs_answer = false, limit_starts_at = "2099-01-01T00:00:00Z")

        fun request() = FamilyConsentRequest(
            id = "r1",
            kind = "retention_policy",
            payload_hash = "hash",
            change = Json.parseToJsonElement(
                """{"old":{"trash_retention_days":90,"enforce_on_members":true},
                    "new":{"trash_retention_days":30,"enforce_on_members":true}}""",
            ),
        )
    }
}
