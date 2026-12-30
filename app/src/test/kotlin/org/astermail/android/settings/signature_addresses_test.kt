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

package org.astermail.android.settings

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.astermail.android.api.ghost.GhostAlias
import org.astermail.android.api.settings.AliasInfo
import org.astermail.android.api.settings.CustomDomain
import org.astermail.android.api.settings.CustomDomainAddressInfo
import org.astermail.android.api.signatures.ListSignaturesResponse
import org.astermail.android.api.signatures.UpdateSignatureRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class signature_addresses_test {
    private val api_json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
        coerceInputValues = true
    }

    private fun signature(
        id: String,
        addresses: List<String> = emptyList(),
        default: Boolean = false,
    ) = DecryptedSignature(id, id, "content", default, false, null, null, addresses)

    private fun address(id: String, email: String, enabled: Boolean = true) =
        SignatureAddress(id, email, enabled)

    @Test
    fun a_cached_single_alias_signature_keeps_its_address() {
        val cached = Json.decodeFromString(
            DecryptedSignature.serializer(),
            """{"id":"s","name":"n","content":"c","is_default":false,"is_html":false,"alias_id":"a1","placement":null}""",
        )
        assertEquals(listOf("a1"), cached.address_ids)
    }

    @Test
    fun an_old_server_response_has_no_address_lists() {
        val list = api_json.decodeFromString(
            ListSignaturesResponse.serializer(),
            """{"signatures":[{"id":"s","encrypted_name":"a","name_nonce":"b","encrypted_content":"c","content_nonce":"d","alias_id":"a1"}],"total":1}""",
        )
        assertFalse(list.supports_address_lists)
        assertNull(list.signatures.single().address_ids)
    }

    @Test
    fun legacy_mode_sends_only_the_single_alias_when_it_changes() {
        val original = signature("s", listOf("a1"))
        val result = signature_assignment(original, listOf(original), listOf("a2"), null, multi = false, duplicate = false)
        assertNull(result.address_ids)
        assertEquals("a2", result.alias_id)
        assertTrue(result.send_alias)
        assertFalse(result.make_default)
    }

    @Test
    fun legacy_mode_makes_a_cleared_signature_the_default() {
        val original = signature("s", listOf("a1"))
        val result = signature_assignment(original, listOf(original), emptyList(), null, multi = false, duplicate = false)
        assertNull(result.alias_id)
        assertTrue(result.send_alias)
        assertTrue(result.make_default)
    }

    @Test
    fun a_content_only_edit_sends_no_assignment() {
        val original = signature("s", listOf("domain-d1", "a1"))
        val result = signature_assignment(original, listOf(original), listOf("a1", "d1"), null, multi = true, duplicate = false)
        assertNull(result.address_ids)
        assertFalse(result.send_alias)
        assertFalse(result.make_default)
        val body = api_json.encodeToString(UpdateSignatureRequest(encrypted_content = "x", address_ids = result.address_ids))
        assertEquals("""{"encrypted_content":"x"}""", body)
    }

    @Test
    fun hidden_disabled_and_unresolved_ids_survive_a_selection_change() {
        val original = signature("s", listOf("gone", "off"))
        val selected = toggle_signature_address(original.address_ids, "a1", multi = true)
        val result = signature_assignment(original, listOf(original), selected, null, multi = true, duplicate = false)
        assertEquals(listOf("gone", "off", "a1"), result.address_ids)
    }

    @Test
    fun an_assigned_address_that_is_off_is_still_listed() {
        val rows = listOf(address("off", "off@x.com", false), address("other", "other@x.com", false))
        val groups = signature_address_groups(rows, listOf("off"), include_primary = true)
        assertEquals(listOf("off@x.com"), groups.single().addresses.map { it.email })
    }

    @Test
    fun an_address_used_elsewhere_can_move_here() {
        val other = signature("o", listOf("a1"))
        val mine = signature("m")
        assertSame(other, signature_address_owner(listOf(other, mine), "m", "a1"))
        assertEquals(listOf("a1"), toggle_signature_address(emptyList(), "a1", multi = true))
    }

    @Test
    fun the_primary_address_prefers_its_own_signature_over_the_default() {
        val fallback = signature("d", default = true)
        val bound = signature("p", listOf("primary"))
        assertSame(bound, pick_signature(listOf(fallback, bound), "primary", ghost = false))
        assertSame(fallback, pick_signature(listOf(fallback, bound), "a1", ghost = false))
    }

    @Test
    fun nothing_applies_without_a_bound_or_default_signature() {
        assertNull(pick_signature(listOf(signature("unused")), "a1", ghost = false))
    }

    @Test
    fun a_default_with_addresses_still_covers_other_addresses() {
        val fallback = signature("d", listOf("a1"), default = true)
        assertSame(fallback, pick_signature(listOf(fallback), "a2", ghost = false))
        assertSame(fallback, pick_signature(listOf(fallback), null, ghost = false))
    }

    @Test
    fun a_ghost_never_gets_the_default() {
        assertNull(pick_signature(listOf(signature("d", default = true)), "g1", ghost = true))
    }

    @Test
    fun a_custom_domain_address_is_listed_and_matched_by_bare_id() {
        val rows = build_signature_addresses(
            primary_email = "me@aster.cx",
            aliases = emptyList<AliasInfo>(),
            domain_addresses = listOf(CustomDomainAddressInfo(id = "d1", domain_name = "own.com", encrypted_local_part = "hi")),
            domains = listOf(CustomDomain(id = "x", domain_name = "own.com", status = "active")),
            ghosts = emptyList<GhostAlias>(),
        )
        assertEquals(listOf("primary", "domain-d1"), rows.map { it.id })
        assertTrue(rows.last().enabled)
        val bound = signature("s", listOf("domain-d1"))
        assertSame(bound, pick_signature(listOf(bound), "d1", ghost = false))
    }

    @Test
    fun an_address_on_an_inactive_domain_is_not_offered() {
        val rows = build_signature_addresses(
            primary_email = "me@aster.cx",
            aliases = emptyList(),
            domain_addresses = listOf(CustomDomainAddressInfo(id = "d1", domain_name = "own.com", encrypted_local_part = "hi")),
            domains = listOf(CustomDomain(id = "x", domain_name = "own.com", status = "pending")),
            ghosts = emptyList(),
        )
        assertFalse(rows.last().enabled)
    }

    @Test
    fun the_sender_key_is_primary_or_the_bare_id_and_never_external() {
        assertEquals("primary", signature_sender_key("Me@aster.cx", "me@aster.cx", emptyList(), null, null, null, null))
        assertEquals("d1", signature_sender_key("hi@own.com", "me@aster.cx", emptyList(), null, null, "domain-d1", null))
        assertNull(signature_sender_key("out@else.com", "me@aster.cx", listOf("out@else.com"), null, null, null, "a1"))
        assertNull(signature_sender_key("any@own.com", "me@aster.cx", emptyList(), null, null, null, null))
    }

    @Test
    fun groups_put_the_primary_domain_and_address_first() {
        val rows = listOf(
            address("b", "b@zeta.com"),
            address("z", "zed@aster.cx"),
            address("a", "amy@aster.cx"),
            address("primary", "me@aster.cx"),
            address("c", "c@alpha.com"),
        )
        val groups = signature_address_groups(rows, emptyList(), include_primary = true)
        assertEquals(listOf("aster.cx", "alpha.com", "zeta.com"), groups.map { it.domain })
        assertEquals(listOf("me@aster.cx", "amy@aster.cx", "zed@aster.cx"), groups.first().addresses.map { it.email })
        val legacy = signature_address_groups(rows, emptyList(), include_primary = false)
        assertFalse(legacy.flatMap { it.addresses }.any { it.is_primary })
    }

    @Test
    fun select_all_checks_one_domain_and_then_unchecks_it() {
        val group = SignatureAddressGroup("x.com", listOf(address("a", "a@x.com"), address("domain-b", "b@x.com")))
        val all = toggle_signature_domain(listOf("other", "a"), group)
        assertEquals(listOf("other", "a", "domain-b"), all)
        assertEquals(listOf("other"), toggle_signature_domain(all, group))
    }

    @Test
    fun legacy_mode_keeps_one_address_at_a_time() {
        assertEquals(listOf("b"), toggle_signature_address(listOf("a"), "b", multi = false))
    }

    @Test
    fun a_duplicate_is_not_the_default_unless_none_exists() {
        val existing = listOf(signature("d", default = true))
        assertFalse(signature_assignment(null, existing, emptyList(), null, multi = true, duplicate = true).make_default)
        assertFalse(signature_assignment(null, existing, emptyList(), null, multi = false, duplicate = true).make_default)
        assertTrue(signature_assignment(null, emptyList(), emptyList(), null, multi = true, duplicate = true).make_default)
        assertTrue(signature_assignment(null, existing, emptyList(), true, multi = true, duplicate = true).make_default)
    }

    @Test
    fun set_as_default_is_limited_to_unbound_signatures_on_an_old_server() {
        val bound = signature("s", listOf("a1"))
        assertTrue(signature_can_set_default(bound, multi = true))
        assertFalse(signature_can_set_default(bound, multi = false))
        assertFalse(signature_can_set_default(signature("d", default = true), multi = true))
    }

    @Test
    fun usage_lists_only_resolved_addresses() {
        val rows = listOf(address("domain-d1", "hi@own.com"))
        assertEquals(listOf("hi@own.com"), signature_used_by(signature("s", listOf("d1", "gone")), rows))
    }
}
