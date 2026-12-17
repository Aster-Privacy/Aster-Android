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

package org.astermail.android.ui.common

import org.astermail.android.api.auth.UserInfo
import org.astermail.android.api.settings.AliasInfo
import org.astermail.android.api.settings.CustomDomain
import org.astermail.android.api.settings.CustomDomainAddressInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.astermail.android.settings.SettingsUiState
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayAddressTest {

    private val user_email = "nikola@aster.cx"

    private val aliases = listOf(
        AliasInfo(id = "alias-1", encrypted_local_part = "shop", domain = "astermail.org"),
        AliasInfo(id = "alias-2", encrypted_local_part = "old", domain = "astermail.org", is_enabled = false),
        AliasInfo(id = "alias-3", encrypted_local_part = "", domain = "astermail.org", decryption_failed = true),
    )
    private val domain_addresses = listOf(
        CustomDomainAddressInfo(id = "abc", domain_id = "d1", domain_name = "example.com", encrypted_local_part = "info"),
        CustomDomainAddressInfo(id = "def", domain_id = "d1", domain_name = "example.com", encrypted_local_part = "sales", is_enabled = false),
        CustomDomainAddressInfo(id = "ghi", domain_id = "d2", domain_name = "pending.example", encrypted_local_part = "hi"),
    )
    private val domains = listOf(
        CustomDomain(id = "d1", domain_name = "example.com", status = "active"),
        CustomDomain(id = "d2", domain_name = "pending.example", status = "pending"),
    )

    private fun email_for(id: String?, entitled: Boolean = true): String =
        display_address_email(id, entitled, user_email, aliases, domain_addresses, domains)

    @Test
    fun alias_id_maps_to_alias_address() {
        assertEquals("shop@astermail.org", email_for("alias-1"))
    }

    @Test
    fun domain_prefixed_id_maps_to_domain_address() {
        assertEquals("info@example.com", email_for("domain-abc"))
    }

    @Test
    fun bare_domain_address_id_maps_to_domain_address() {
        assertEquals("info@example.com", email_for("abc"))
    }

    @Test
    fun missing_id_falls_back_to_account_address() {
        assertEquals(user_email, email_for("alias-deleted"))
        assertEquals(user_email, email_for("domain-gone"))
    }

    @Test
    fun null_or_primary_id_shows_account_address() {
        assertEquals(user_email, email_for(null))
        assertEquals(user_email, email_for("primary"))
        assertEquals(user_email, email_for("  "))
    }

    @Test
    fun not_entitled_shows_account_address() {
        assertEquals(user_email, email_for("alias-1", entitled = false))
    }

    @Test
    fun disabled_or_undecryptable_addresses_fall_back() {
        assertEquals(user_email, email_for("alias-2"))
        assertEquals(user_email, email_for("alias-3"))
        assertEquals(user_email, email_for("domain-def"))
    }

    @Test
    fun address_on_a_removed_domain_falls_back() {
        val orphan = domain_addresses + CustomDomainAddressInfo(
            id = "xyz",
            domain_id = "gone",
            domain_name = "removed.example",
            encrypted_local_part = "old",
        )
        assertEquals(user_email, display_address_email("domain-xyz", true, user_email, aliases, orphan, domains))
        assertTrue(display_address_options(aliases, orphan, domains).none { it.email == "old@removed.example" })
    }

    @Test
    fun domain_address_shows_while_domains_are_unknown() {
        assertEquals("info@example.com", display_address_email("domain-abc", true, user_email, aliases, domain_addresses))
    }

    @Test
    fun unverified_domain_address_falls_back() {
        assertEquals(user_email, email_for("domain-ghi"))
    }

    @Test
    fun ghost_and_external_ids_are_never_used() {
        assertNull(effective_display_sender_id("ghost-1", true))
        assertNull(effective_display_sender_id("external-1", true))
        assertEquals("alias-1", effective_display_sender_id(" alias-1 ", true))
    }

    @Test
    fun options_list_only_eligible_addresses() {
        val options = display_address_options(aliases, domain_addresses, domains)
        assertEquals(
            listOf(
                display_address_option("alias-1", "shop@astermail.org"),
                display_address_option("domain-abc", "info@example.com"),
            ),
            options,
        )
    }

    @Test
    fun option_matches_with_or_without_domain_prefix() {
        assertTrue(display_option_matches("domain-abc", "abc"))
        assertTrue(display_option_matches("domain-abc", "domain-abc"))
        assertTrue(display_option_matches("alias-1", "alias-1"))
        assertFalse(display_option_matches("alias-1", null))
        assertFalse(display_option_matches("alias-1", "alias-2"))
    }

    private fun shown(
        loaded: Boolean,
        id: String?,
        resolved: String,
        cached: display_address_entry? = null,
        senders_loaded: Boolean = true,
        entitled: Boolean = true,
    ): String = resolve_display_address(loaded, id, entitled, resolved, cached, user_email, senders_loaded)

    @Test
    fun loaded_display_address_is_shown() {
        assertEquals("shop@astermail.org", shown(true, "alias-1", "shop@astermail.org"))
    }

    @Test
    fun cached_display_address_is_shown_before_load() {
        val cached = display_address_entry("alias-1", true, "shop@astermail.org")
        assertEquals("shop@astermail.org", shown(false, null, user_email, cached))
    }

    @Test
    fun cached_address_bridges_while_senders_load() {
        val cached = display_address_entry("alias-1", true, "shop@astermail.org")
        assertEquals("shop@astermail.org", shown(true, "alias-1", user_email, cached, senders_loaded = false))
    }

    @Test
    fun cached_address_for_another_id_is_not_used() {
        val cached = display_address_entry("alias-9", true, "other@astermail.org")
        assertEquals(user_email, shown(true, "alias-1", user_email, cached, senders_loaded = false))
    }

    @Test
    fun server_null_after_downgrade_shows_account_address() {
        val cached = display_address_entry("alias-1", true, "shop@astermail.org")
        assertEquals(user_email, shown(true, null, user_email, cached, entitled = false))
    }

    @Test
    fun removed_alias_shows_account_address_once_senders_load() {
        assertEquals(user_email, shown(true, "alias-deleted", user_email))
    }

    @Test
    fun signs_in_line_only_when_addresses_differ() {
        assertTrue(shows_signs_in_line("shop@astermail.org", user_email))
        assertFalse(shows_signs_in_line(user_email, user_email))
        assertFalse(shows_signs_in_line("NIKOLA@aster.cx", user_email))
        assertFalse(shows_signs_in_line("", user_email))
    }

    @Test
    fun settings_for_another_account_are_hidden_during_a_switch() {
        val old_state = SettingsUiState(
            user = UserInfo(user_id = "old-user", username = "old", email = "old@aster.cx"),
            display_sender_id = "alias-1",
            display_address_entitled = true,
            display_address_loaded = true,
        )
        val owned = settings_for_current_account(old_state, current_account_id = "new-user")
        assertNull(owned.user)
        assertNull(owned.display_sender_id)
        assertFalse(owned.display_address_loaded)
    }

    @Test
    fun settings_for_the_current_account_pass_through() {
        val state = SettingsUiState(
            user = UserInfo(user_id = "u1", username = "jane", email = "jane@aster.cx"),
            display_sender_id = "alias-1",
        )
        assertSame(state, settings_for_current_account(state, current_account_id = "u1"))
        assertSame(state, settings_for_current_account(state, current_account_id = null))
        val empty = SettingsUiState()
        assertSame(empty, settings_for_current_account(empty, current_account_id = "u1"))
    }
}
