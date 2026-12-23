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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.astermail.android.api.autoforward.ForwardingRule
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

    private val subject_filter =
        """{"match_mode":"any","conditions":[{"field":"subject","op":"does_not_contain","value":"sale"}]}"""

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
        assertEquals(rule_save_blocker.add_condition, forwarding_filter_blocker_of(draft, access))
        assertNull(forwarding_change_of(draft.copy(forward_all = true), access).forward_all)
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
            val change = forwarding_change_of(forwarding_draft_of(it), access)
            assertNull(change.filter)
            assertNull(change.forward_all)
            assertNull(forwarding_filter_blocker_of(forwarding_draft_of(it), access))
        }
    }

    @Test
    fun `an edited rule sends either the filter or all mail`() {
        val source = rule(subject_filter, forward_all = false)
        val access = forwarding_scope_access_of(source)
        val filtered = forwarding_change_of(forwarding_draft_of(source), access)
        val all = forwarding_change_of(forwarding_draft_of(source).copy(forward_all = true), access)

        assertEquals(json(subject_filter), filtered.filter)
        assertNull(filtered.forward_all)
        assertNull(all.filter)
        assertEquals(true, all.forward_all)
    }

    @Test
    fun `a blank name becomes the addresses`() {
        val draft = forwarding_draft(name = " ", addresses = listOf("a@example.com", "", "b@example.com"))

        assertEquals("a@example.com, b@example.com", forwarding_change_of(draft, forwarding_scope_access.editable).name)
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
