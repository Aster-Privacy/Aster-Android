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

package org.astermail.android.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PushAccountsTest {

    private val first = "11111111-1111-1111-1111-111111111111"
    private val second = "22222222-2222-2222-2222-222222222222"

    @Test
    fun instance_names_are_stable_and_distinct_per_account() {
        assertEquals(push_instance_for(first), push_instance_for(first))
        assertNotEquals(push_instance_for(first), push_instance_for(second))
        assertTrue(push_instance_for(first).startsWith("acct_"))
        assertFalse(push_instance_for(first).contains(first))
    }

    @Test
    fun instance_name_never_collides_with_the_legacy_instance() {
        assertNotEquals(LEGACY_PUSH_INSTANCE, push_instance_for(first))
    }

    @Test
    fun legacy_instance_routes_to_the_active_account() {
        val route = push_route_for(LEGACY_PUSH_INSTANCE, listOf(first, second), first)
        assertEquals(push_route.active, route)
    }

    @Test
    fun current_accounts_instance_routes_to_active() {
        val route = push_route_for(push_instance_for(first), listOf(first, second), first)
        assertEquals(push_route.active, route)
    }

    @Test
    fun other_accounts_instance_routes_to_that_account() {
        val route = push_route_for(push_instance_for(second), listOf(first, second), first)
        assertEquals(push_route.other(second), route)
    }

    @Test
    fun removed_accounts_instance_routes_nowhere() {
        val route = push_route_for(push_instance_for(second), listOf(first), first)
        assertEquals(push_route.unknown, route)
    }

    @Test
    fun legacy_keys_stay_unprefixed_and_account_keys_are_namespaced() {
        assertEquals("endpoint_url", push_pref_key(LEGACY_PUSH_INSTANCE, "endpoint_url"))
        val key = push_pref_key(push_instance_for(first), "endpoint_url")
        assertNotEquals("endpoint_url", key)
        assertNotEquals(key, push_pref_key(push_instance_for(second), "endpoint_url"))
    }

    @Test
    fun only_new_mail_and_wake_payloads_raise_an_alert() {
        assertTrue(push_payload_wants_alert("""{"type":"new_mail","item_id":"a"}"""))
        assertTrue(push_payload_wants_alert("""{"type":"wake"}"""))
        assertFalse(push_payload_wants_alert("""{"type":"login_alert"}"""))
        assertFalse(push_payload_wants_alert("""{"type":"wake","reason":"mutation"}"""))
        assertFalse(push_payload_wants_alert("not json"))
    }

    @Test
    fun undecrypted_payload_still_raises_an_alert() {
        assertTrue(push_payload_wants_alert(null))
    }

    @Test
    fun item_id_is_read_when_present_and_blank_otherwise() {
        assertEquals("abc", push_payload_item_id("""{"type":"new_mail","item_id":"abc"}"""))
        assertEquals("", push_payload_item_id("""{"type":"wake"}"""))
        assertEquals("", push_payload_item_id(null))
        assertEquals("", push_payload_item_id("garbage"))
    }
}
