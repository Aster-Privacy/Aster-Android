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

import kotlinx.serialization.json.Json
import org.astermail.android.api.family.FamilyConsentRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilyConsentChangeTest {

    private fun read(kind: String, change: String?): consent_change = read_consent_change(
        FamilyConsentRequest(id = "r1", kind = kind, change = change?.let { Json.parseToJsonElement(it) }),
    )

    @Test
    fun a_request_without_a_change_has_no_details() {
        assertEquals(consent_change.no_details, read("retention_policy", null))
        assertEquals(consent_change.no_details, read("retention_policy", "null"))
    }

    @Test
    fun a_deletion_change_lists_every_limit_and_what_it_replaces() {
        val change = read(
            "retention_policy",
            """{"old":{"trash_retention_days":90,"enforce_on_members":true},
                "new":{"trash_retention_days":30,"spam_retention_days":0,"sent_retention_days":null,
                "all_mail_retention_days":null,"enforce_on_members":true}}""",
        )
        assertEquals(
            consent_change.lines(
                listOf(
                    consent_line(consent_field.trash, consent_value.days(30), consent_value.days(90)),
                    consent_line(consent_field.spam, consent_value.never, consent_value.no_limit),
                    consent_line(consent_field.sent, consent_value.no_limit),
                    consent_line(consent_field.all_mail, consent_value.no_limit),
                    consent_line(consent_field.applies_to_members, consent_value.flag(true)),
                ),
            ),
            change,
        )
    }

    @Test
    fun a_security_change_lists_only_what_changes() {
        val same = """"require_2fa_grace_days":7,"allow_imap_smtp":true,"max_sessions_per_member":null,
            "block_external_forwarding":false"""
        val change = read(
            "security_policy",
            """{"old":{"require_2fa":false,"session_timeout_hours":null,$same},
                "new":{"require_2fa":true,"session_timeout_hours":24,$same}}""",
        )
        assertEquals(
            consent_change.lines(
                listOf(
                    consent_line(consent_field.two_factor, consent_value.flag(true), consent_value.flag(false)),
                    consent_line(consent_field.session_timeout, consent_value.hours(24), consent_value.no_limit),
                ),
            ),
            change,
        )
    }

    @Test
    fun a_new_filter_lists_its_fields() {
        val change = read(
            "filter_create",
            """{"old":null,"new":{"name":"Ads","description":null,"filter_type":"block","field":"from",
                "operator":"contains","value":"ads","action":"trash","applies_to":"all","is_enabled":true}}""",
        ) as consent_change.lines
        assertTrue(change.is_new)
        assertEquals(8, change.items.size)
        assertEquals(consent_line(consent_field.filter_name, consent_value.text("Ads")), change.items.first())
    }

    @Test
    fun changes_the_app_does_not_know_are_unreadable() {
        val changes = listOf(
            "something_new" to """{"old":null,"new":{"a":1}}""",
            "retention_policy" to """[1]""",
            "retention_policy" to """{"old":null}""",
            "retention_policy" to """{"old":null,"new":{"enforce_on_members":"yes"}}""",
            "retention_policy" to """{"old":null,"new":{"enforce_on_members":true,"drafts_retention_days":5}}""",
        )
        for ((kind, change) in changes) assertEquals(change, consent_change.unreadable, read(kind, change))
    }
}
