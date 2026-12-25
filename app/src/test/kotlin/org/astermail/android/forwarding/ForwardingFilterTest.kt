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

package org.astermail.android.forwarding

import io.mockk.mockk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.astermail.android.api.ApiClient
import org.astermail.android.api.autoforward.ForwardingRule
import org.astermail.android.api.autoforward.UpdateForwardingRuleRequest
import org.astermail.android.api.mail_rules.Condition
import org.astermail.android.api.mail_rules.MatchMode
import org.astermail.android.api.mail_rules.TextOp
import org.astermail.android.ui.settings.mail_rules.rule_save_blocker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForwardingFilterTest {
    private fun json(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    private fun rule(filter: String? = null, forward_all: Boolean? = null, readable: Boolean = true) = ForwardingRule(
        id = "r1",
        name = "Work",
        forward_to = listOf("a@example.com"),
        filter = filter?.let(::json),
        forward_all = forward_all,
        conditions_readable = readable,
    )

    private val subject_condition = """{"field":"subject","op":"does_not_contain","value":"sale"}"""
    private val subject_filter = """{"match_mode":"any","conditions":[$subject_condition]}"""

    @Test
    fun `a filter keeps its match mode and operators`() {
        val scope = forwarding_scope_of(rule(subject_filter, forward_all = false))

        assertEquals(
            ForwardingScope.Filter(MatchMode.ANY, listOf(Condition.Subject(TextOp.DOES_NOT_CONTAIN, "sale"))),
            scope,
        )
    }

    @Test
    fun `a filter survives a round trip`() {
        val scope = parse_forwarding_filter(json(subject_filter)) as ForwardingScope.Filter

        assertEquals(json(subject_filter), forwarding_filter_payload(scope.match_mode, scope.conditions))
    }

    private fun is_same(sent: String, returned: String) = is_same_forwarding_filter(json(sent), json(returned))

    private fun filter_of(vararg conditions: String, match_mode: String = "all") =
        """{"match_mode":"$match_mode","conditions":[${conditions.joinToString(",")}]}"""

    private val from_billing = """{"field":"from","op":"contains","value":"Billing"}"""
    private val large_file = """{"field":"attachment_size","op":"greater_than","value":9007199254740993}"""

    @Test
    fun `a filter stored in another form is the same`() {
        val stored_from = """{"op":"contains","field":"from","value":"Billing","case_sensitive":null}"""

        assertTrue(is_same(filter_of(from_billing), """{"conditions":[$stored_from],"match_mode":"all"}"""))
        assertTrue(is_same(filter_of(from_billing, large_file), filter_of(large_file, stored_from)))
        assertTrue(
            is_same(
                filter_of("""{"field":"or","conditions":[$from_billing,$large_file]}"""),
                filter_of("""{"conditions":[$large_file,$stored_from],"field":"or"}"""),
            ),
        )
        listOf("5.0" to "5", "1.0E10" to "10000000000.0", "0.30000000000000004" to "0.3").forEach { (sent, stored) ->
            assertTrue(
                sent,
                is_same(
                    filter_of("""{"field":"spam_score","op":"greater_than","value":$sent}"""),
                    filter_of("""{"field":"spam_score","op":"greater_than","value":$stored}"""),
                ),
            )
        }
    }

    @Test
    fun `any real change makes a filter different`() {
        val sent = filter_of(from_billing, large_file)
        val changed = listOf(
            filter_of(from_billing, large_file, match_mode = "any"),
            filter_of(from_billing),
            filter_of(from_billing, from_billing),
            filter_of(from_billing, large_file, large_file),
            filter_of(from_billing.replace("Billing", "billing"), large_file),
            filter_of(from_billing.replace("Billing", "Billing "), large_file),
            filter_of(from_billing.replace("contains", "is"), large_file),
            filter_of(from_billing.replace("from", "to"), large_file),
            filter_of(from_billing.replace("}", ""","case_sensitive":true}"""), large_file),
            filter_of(from_billing.replace("}", ""","fuzzy":true}"""), large_file),
            filter_of(from_billing, large_file.replace("993", "992")),
            filter_of(from_billing, large_file.replace("9007199254740993", "\"9007199254740993\"")),
        )

        changed.forEach {
            assertFalse(it, is_same(sent, it))
            assertFalse(it, is_same(it, sent))
        }
    }

    @Test
    fun `anything this version does not know is newer`() {
        val newer = listOf(
            """{"match_mode":"most","conditions":[{"field":"subject","op":"is","value":"a"}]}""",
            """{"match_mode":"all","conditions":[]}""",
            """{"match_mode":"all","conditions":[{"field":"subject","op":"sounds_like","value":"a"}]}""",
            """{"match_mode":"all","conditions":[{"field":"mood","op":"is","value":"a"}]}""",
            """{"match_mode":"all","conditions":[{"field":"subject","op":"is","value":"a","fuzzy":true}]}""",
            """{"match_mode":"all","limit":2,"conditions":[{"field":"subject","op":"is","value":"a"}]}""",
        )

        newer.forEach { assertEquals(it, ForwardingScope.Newer, parse_forwarding_filter(json(it))) }
    }

    @Test
    fun `only an explicit answer means all mail`() {
        assertEquals(ForwardingScope.All, forwarding_scope_of(rule(forward_all = true)))
        assertEquals(ForwardingScope.Unreadable, forwarding_scope_of(rule(forward_all = false)))
        assertEquals(ForwardingScope.Unreadable, forwarding_scope_of(rule(readable = false)))
        assertEquals(ForwardingScope.Unreadable, forwarding_scope_of(rule(forward_all = true, readable = false)))
        assertEquals(ForwardingScope.Unreadable, forwarding_scope_of(rule()))
    }

    @Test
    fun `older server conditions map to the shared ones`() {
        val legacy = listOf(json("""{"field":"subject","operator":"equals","value":"Hi"}"""))

        assertEquals(
            ForwardingScope.Filter(MatchMode.ALL, listOf(Condition.Subject(TextOp.IS, "Hi"))),
            forwarding_scope_of(rule().copy(conditions = legacy)),
        )
        assertEquals(ForwardingScope.All, forwarding_scope_of(rule().copy(conditions = emptyList())))
    }

    @Test
    fun `an unreadable rule never saves as all mail`() {
        val source = rule(readable = false)
        val access = forwarding_scope_access_of(source)
        val draft = forwarding_draft_of(source)

        assertEquals(forwarding_scope_access.filter_only, access)
        assertFalse(draft.forward_all)
        assertNull(forwarding_filter_blocker_of(draft, access, draft))
        assertNull(forwarding_change_of(draft.copy(forward_all = true), access, draft).forward_all)
    }

    @Test
    fun `newer and grouped rules leave the filter out`() {
        val newer = rule("""{"match_mode":"all","conditions":[{"field":"mood","op":"is","value":"a"}]}""")
        val grouped = rule(
            """{"match_mode":"all","conditions":[{"field":"not","condition":""" +
                """{"field":"subject","op":"is","value":"a"}}]}""",
        )

        assertEquals(forwarding_scope_access.newer, forwarding_scope_access_of(newer))
        assertEquals(forwarding_scope_access.grouped, forwarding_scope_access_of(grouped))
        listOf(newer, grouped).forEach {
            val access = forwarding_scope_access_of(it)
            val change = forwarding_change_of(forwarding_draft_of(it), access, forwarding_draft_of(it))
            assertNull(change.filter)
            assertNull(change.forward_all)
            assertNull(forwarding_filter_blocker_of(forwarding_draft_of(it), access, forwarding_draft_of(it)))
        }
    }

    @Test
    fun `an edited rule sends either the filter or all mail`() {
        val source = rule(subject_filter, forward_all = false)
        val access = forwarding_scope_access_of(source)
        val initial = forwarding_draft_of(source)
        val filtered = forwarding_change_of(initial.copy(match_mode = MatchMode.ALL), access, initial)
        val all = forwarding_change_of(initial.copy(forward_all = true), access, initial)

        assertEquals(json(subject_filter.replace("any", "all")), filtered.filter)
        assertNull(filtered.forward_all)
        assertNull(all.filter)
        assertEquals(true, all.forward_all)
    }

    @Test
    fun `a blank name becomes the addresses`() {
        val draft = forwarding_draft(name = " ", addresses = listOf("a@example.com", "", "b@example.com"))

        assertEquals("a@example.com, b@example.com", forwarding_change_of(draft, forwarding_scope_access.editable, null).name)
    }

    private fun sent_body(source: ForwardingRule, edit: (forwarding_draft) -> forwarding_draft): JsonObject {
        val access = forwarding_scope_access_of(source)
        val initial = forwarding_draft_of(source)
        val draft = edit(initial)
        assertNull(forwarding_filter_blocker_of(draft, access, initial))
        val change = forwarding_change_of(draft, access, initial)
        val request = source.update_request(
            change.name,
            change.addresses,
            change.keep_copy,
            change.filter,
            change.forward_all,
        )
        val client_json = ApiClient("http://localhost", mockk(relaxed = true)).json
        return client_json.encodeToJsonElement(UpdateForwardingRuleRequest.serializer(), request).jsonObject
    }

    private fun assert_renamed_without_scope(source: ForwardingRule) {
        val body = sent_body(source) { it.copy(name = "Renamed") }

        assertEquals(setOf("id", "name", "forward_to", "keep_copy", "removed_destinations"), body.keys)
        assertEquals(JsonPrimitive("Renamed"), body["name"])
    }

    @Test
    fun `conditions that were not edited are left out of the request`() {
        assert_renamed_without_scope(rule(subject_filter, forward_all = false))
        assert_renamed_without_scope(rule(forward_all = true))
    }

    @Test
    fun `an unreadable rule can be renamed without its conditions`() {
        assert_renamed_without_scope(rule(readable = false))
        assert_renamed_without_scope(rule(forward_all = false))
    }

    @Test
    fun `new conditions for an unreadable rule are sent`() {
        val body = sent_body(rule(readable = false)) {
            it.copy(match_mode = MatchMode.ANY, conditions = listOf(Condition.Subject(TextOp.DOES_NOT_CONTAIN, "sale")))
        }

        assertEquals(json(subject_filter), body["filter"])
        assertFalse("forward_all" in body)
    }

    @Test
    fun `edited conditions are sent in full`() {
        val body = sent_body(rule(subject_filter, forward_all = false)) {
            it.copy(conditions = it.conditions + Condition.Subject(TextOp.IS, "Hi"))
        }

        assertEquals(
            json(filter_of(subject_condition, """{"field":"subject","op":"is","value":"Hi"}""", match_mode = "any")),
            body["filter"],
        )
        assertFalse("forward_all" in body)
    }

    @Test
    fun `all mail is sent once it is chosen`() {
        val body = sent_body(rule(subject_filter, forward_all = false)) { it.copy(forward_all = true) }

        assertEquals(JsonPrimitive(true), body["forward_all"])
        assertFalse("filter" in body)
    }

    @Test
    fun `removing every condition still blocks a save`() {
        val source = rule(subject_filter, forward_all = false)
        val initial = forwarding_draft_of(source)

        assertEquals(
            rule_save_blocker.add_condition,
            forwarding_filter_blocker_of(
                initial.copy(conditions = emptyList()),
                forwarding_scope_access_of(source),
                initial,
            ),
        )
    }

    @Test
    fun `a new rule always sends its scope`() {
        val access = forwarding_scope_access_of(null)
        val all = forwarding_draft_of(null)
        val filtered = forwarding_draft_of(rule(subject_filter, forward_all = false))

        assertEquals(true, forwarding_change_of(all, access, null).forward_all)
        assertNull(forwarding_change_of(all, access, null).filter)
        assertEquals(json(subject_filter), forwarding_change_of(filtered, access, null).filter)
        assertEquals(
            rule_save_blocker.add_condition,
            forwarding_filter_blocker_of(all.copy(forward_all = false), access, null),
        )
    }

    @Test
    fun `addresses are checked before a save`() {
        assertEquals(forwarding_address_blocker.missing, forwarding_address_blocker_of(forwarding_draft()))
        listOf("a", "a@b", "a@@example.com", "a b@example.com", "a@.com", "a@example.com,b@example.com").forEach {
            assertEquals(
                it,
                forwarding_address_blocker.invalid,
                forwarding_address_blocker_of(forwarding_draft(addresses = listOf("ok@example.com", it))),
            )
        }
        assertNull(forwarding_address_blocker_of(forwarding_draft(addresses = listOf("ok@example.com"))))
    }

    @Test
    fun `a draft survives being stored`() {
        val draft = forwarding_draft_of(rule(subject_filter, forward_all = false))

        assertEquals(draft, decode_forwarding_draft(encode_forwarding_draft(draft)))
        assertNull(decode_forwarding_draft("not json"))
        assertTrue(decode_forwarding_draft(null) == null)
    }
}
