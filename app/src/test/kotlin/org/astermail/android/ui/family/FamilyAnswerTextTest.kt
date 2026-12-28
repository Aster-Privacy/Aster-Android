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
package org.astermail.android.ui.family

import kotlinx.serialization.json.Json
import org.astermail.android.R
import org.astermail.android.api.family.FamilyConsentRequest
import org.astermail.android.api.family.FamilyInvitation
import org.astermail.android.api.family.FamilyMemberRetention
import org.astermail.android.api.family.FamilyReplacedPlan
import org.astermail.android.api.family.FamilyRetentionRule
import org.astermail.android.family.consent_change
import org.astermail.android.family.consent_field
import org.astermail.android.family.family_answers_state
import org.astermail.android.family.read_consent_change
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilyAnswerTextTest {
    private fun effects(kind: String, change: String): List<change_effect> = change_effects(
        kind,
        read_consent_change(FamilyConsentRequest(id = "r1", kind = kind, change = Json.parseToJsonElement(change))),
    )

    private fun reasons(invitation: FamilyInvitation): List<Int> = confirm_reason_texts(invitation).map { it.text }

    @Test
    fun another_address_or_an_open_link_names_no_plan() {
        val base = FamilyInvitation(state = "ready", needs_confirmation = true, account_address = "one@example.com")
        assertEquals(
            listOf(R.string.family_invite_shares_address),
            reasons(base.copy(shares_main_address = true)),
        )
        assertEquals(listOf(R.string.family_invite_open_link), reasons(base.copy(open_link = true)))
        assertTrue(reasons(base).isEmpty())
    }

    @Test
    fun a_replaced_plan_is_named_first() {
        val plan = FamilyReplacedPlan("Star", "card")
        val shown = confirm_reason_texts(FamilyInvitation(state = "ready", replaces_plan = plan, open_link = true))
        assertEquals(listOf("Star", null), shown.map { it.argument })
    }

    private fun retention(old: String?, new: String): List<change_effect> =
        effects("retention_policy", """{"old":${old?.let { "{$it}" }},"new":{$new}}""")

    private fun trash(days: Int?, enforced: Boolean = true) =
        """"trash_retention_days":$days,"enforce_on_members":$enforced"""

    private val deletes = listOf(change_effect(R.string.family_request_deletes))
    private val binds = listOf(change_effect(R.string.family_request_binds))

    @Test
    fun a_shorter_limit_warns_about_deletion() {
        assertEquals(deletes, retention(trash(90), trash(30)))
        assertEquals(deletes, retention(trash(null), trash(30)))
        assertEquals(deletes, retention(trash(0), trash(30)))
        assertTrue(retention(trash(90), trash(null)).isEmpty())
    }

    @Test
    fun a_new_or_newly_applied_limit_warns_about_deletion() {
        assertEquals(deletes, retention(null, trash(30)))
        assertEquals(deletes, retention(trash(30, enforced = false), trash(30)))
    }

    @Test
    fun a_longer_or_unchanged_limit_only_says_that_it_applies() {
        assertEquals(binds, retention(trash(30), trash(90)))
        assertEquals(binds, retention(trash(30), trash(30)))
    }

    @Test
    fun limits_that_do_not_apply_to_members_have_no_effect() {
        assertTrue(retention(trash(90), trash(30, enforced = false)).isEmpty())
        assertTrue(retention(null, trash(30, enforced = false)).isEmpty())
    }

    @Test
    fun a_limit_that_deletes_nothing_is_marked() {
        assertEquals(
            listOf(change_effect(R.string.family_request_not_enforced, consent_field.sent)),
            retention(
                """"sent_retention_days":90,"enforce_on_members":true""",
                """"sent_retention_days":30,"enforce_on_members":true""",
            ),
        )
    }

    private fun security(mail_apps: Boolean, block: Boolean) =
        """"require_2fa":false,"require_2fa_grace_days":7,
            "allow_imap_smtp":$mail_apps,"block_external_forwarding":$block"""

    @Test
    fun only_restrictions_are_marked_as_not_enforced() {
        val open = security(mail_apps = true, block = false)
        val closed = security(mail_apps = false, block = true)
        assertEquals(
            listOf(consent_field.mail_apps, consent_field.block_forwarding)
                .map { change_effect(R.string.family_request_not_enforced, it) },
            effects("security_policy", """{"old":{$open},"new":{$closed}}"""),
        )
        assertTrue(effects("security_policy", """{"old":{$closed},"new":{$open}}""").isEmpty())
    }

    private fun answers(state: String?, starts: String? = null) = family_answers_state(
        account_id = "one",
        policy = FamilyMemberRetention(
            enforce_on_members = true,
            plan_rule = FamilyRetentionRule(version = 4, trash_days = 7, spam_days = null),
            state = state,
            needs_answer = true,
            limit_starts_at = starts,
        ),
    )

    @Test
    fun the_rule_question_and_the_decline_text_follow_the_state() {
        val waiting = answers("accepted", "2099-01-01T00:00:00Z")
        assertEquals(R.string.family_rule_ask, rule_status_text(waiting))
        assertEquals(listOf(R.string.family_rule_decline_waiting), decline_rule_texts(waiting))
        val started = answers("accepted", "2020-01-01T00:00:00Z")
        assertEquals(R.string.family_rule_ask_again, rule_status_text(started))
        assertEquals(listOf(R.string.family_rule_decline_keeps), decline_rule_texts(started))
        assertEquals(
            listOf(R.string.family_rule_decline_message, R.string.family_rule_decline_sooner),
            decline_rule_texts(answers("legacy")),
        )
        assertEquals(listOf(R.string.family_rule_decline_message), decline_rule_texts(answers(null)))
    }

    @Test
    fun a_change_that_cannot_be_shown_has_no_effects() {
        assertTrue(change_effects("retention_policy", consent_change.no_details).isEmpty())
        assertTrue(change_effects("filter_create", consent_change.unreadable).isEmpty())
    }
}
