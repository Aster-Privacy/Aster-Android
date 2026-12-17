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

package org.astermail.android.compose

import org.astermail.android.api.auth.UserInfo
import org.astermail.android.api.settings.AliasInfo
import org.astermail.android.settings.SettingsUiState
import org.astermail.android.ui.compose.build_compose_initial_state
import org.astermail.android.ui.compose.identity_snapshot_from
import org.astermail.android.ui.compose.seeded_display_sender
import org.astermail.android.ui.compose.compose_identity_snapshot
import org.astermail.android.ui.compose.compose_screen_args
import org.astermail.android.ui.compose.compose_thread_snapshot
import org.astermail.android.ui.compose.from_tier_display
import org.astermail.android.ui.compose.from_tier_fallback
import org.astermail.android.ui.compose.from_tier_pinned
import org.astermail.android.ui.compose.from_tier_thread
import org.astermail.android.ui.compose.next_from_alias
import org.astermail.android.ui.compose.pinned_sender_email
import org.astermail.android.ui.compose.resolve_from_alias_tiered
import org.astermail.android.ui.compose.resolved_from_alias
import org.astermail.android.ui.compose.sending_block_key
import org.astermail.android.ui.compose.usable_display_sender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposeDisplaySenderTest {

    private val primary = "me@aster.cx"
    private val pinned = "work@astermail.org"
    private val display = "info@example.com"
    private val received = "support@astermail.org"
    private val ghost = "x7f2@realiased.me"
    private val options = listOf(primary, pinned, display, received, ghost)

    private fun resolve(
        received_on: String? = null,
        default_sender_set: Boolean = false,
        default_sender: String = primary,
        display_email: String? = display,
        ghosts: List<String> = emptyList(),
        disabled: Set<String> = emptySet(),
    ) = resolve_from_alias_tiered(
        received_on_alias = received_on,
        thread_ghost_match = null,
        primary_sender_email = pinned_sender_email(default_sender_set, default_sender),
        alias_options = options,
        display_sender_email = usable_display_sender(display_email, options, ghosts, disabled),
    )

    @Test
    fun display_address_used_when_no_default_sender_is_set() {
        val resolved = resolve()
        assertEquals(display, resolved.address)
        assertEquals(from_tier_display, resolved.tier)
    }

    @Test
    fun default_sender_wins_over_display_address() {
        val resolved = resolve(default_sender_set = true, default_sender = pinned)
        assertEquals(pinned, resolved.address)
        assertEquals(from_tier_pinned, resolved.tier)
    }

    @Test
    fun default_pinned_to_account_address_wins_over_display_address() {
        val resolved = resolve(default_sender_set = true, default_sender = primary)
        assertEquals(primary, resolved.address)
        assertEquals(from_tier_pinned, resolved.tier)
    }

    @Test
    fun thread_address_wins_over_display_address() {
        val resolved = resolve(received_on = received)
        assertEquals(received, resolved.address)
        assertEquals(from_tier_thread, resolved.tier)
    }

    @Test
    fun disabled_display_address_is_skipped() {
        val without = options - display
        val resolved = resolve_from_alias_tiered(
            received_on_alias = null,
            thread_ghost_match = null,
            primary_sender_email = pinned_sender_email(false, primary),
            alias_options = without,
            display_sender_email = usable_display_sender(display, without, emptyList(), emptySet()),
        )
        assertEquals(primary, resolved.address)
        assertEquals(from_tier_fallback, resolved.tier)
    }

    @Test
    fun ghost_display_address_is_skipped() {
        assertNull(usable_display_sender(ghost, options, listOf(ghost.uppercase()), emptySet()))
        val resolved = resolve(display_email = ghost, ghosts = listOf(ghost))
        assertEquals(primary, resolved.address)
        assertEquals(from_tier_fallback, resolved.tier)
    }

    @Test
    fun sending_blocked_display_address_is_skipped() {
        val resolved = resolve(disabled = setOf(sending_block_key(display)))
        assertEquals(primary, resolved.address)
        assertEquals(from_tier_fallback, resolved.tier)
    }

    @Test
    fun display_address_match_is_case_insensitive() {
        assertEquals(display, usable_display_sender("INFO@example.com", options, emptyList(), emptySet()))
    }

    @Test
    fun no_default_sender_means_no_pinned_tier() {
        assertEquals("", pinned_sender_email(false, primary))
        assertEquals(pinned, pinned_sender_email(true, pinned))
    }

    @Test
    fun late_display_address_replaces_fallback() {
        val next = next_from_alias(
            current = primary,
            current_tier = from_tier_fallback,
            resolved = resolved_from_alias(display, from_tier_display),
            alias_options = options,
            manually_selected = false,
        )
        assertEquals(resolved_from_alias(display, from_tier_display), next)
    }

    @Test
    fun display_address_never_replaces_a_default_sender() {
        val next = next_from_alias(
            current = pinned,
            current_tier = from_tier_pinned,
            resolved = resolved_from_alias(display, from_tier_display),
            alias_options = options,
            manually_selected = false,
        )
        assertNull(next)
    }

    @Test
    fun draft_from_wins_over_display_address() {
        val next = next_from_alias(
            current = pinned,
            current_tier = from_tier_fallback,
            resolved = resolved_from_alias(display, from_tier_display),
            alias_options = options,
            manually_selected = true,
        )
        assertNull(next)
    }

    private fun identity(default_sender_set: Boolean, default_sender: String) = compose_identity_snapshot(
        user_email = primary,
        display_name = "Me",
        alias_options = options,
        primary_sender_email = default_sender,
        ghost_addresses = listOf(ghost),
        default_sender_set = default_sender_set,
        display_sender_email = display,
    )

    @Test
    fun new_message_starts_from_display_address_without_default_sender() {
        val state = build_compose_initial_state(
            args = compose_screen_args(mode = "new"),
            identity = identity(default_sender_set = false, default_sender = primary),
            thread = compose_thread_snapshot(),
        )
        assertEquals(display, state.from_address)
    }

    @Test
    fun new_message_starts_from_default_sender_over_display_address() {
        val state = build_compose_initial_state(
            args = compose_screen_args(mode = "new"),
            identity = identity(default_sender_set = true, default_sender = pinned),
            thread = compose_thread_snapshot(),
        )
        assertEquals(pinned, state.from_address)
    }

    @Test
    fun seeded_ghost_display_address_is_ignored() {
        val state = build_compose_initial_state(
            args = compose_screen_args(mode = "new"),
            identity = identity(default_sender_set = false, default_sender = primary).copy(display_sender_email = ghost),
            thread = compose_thread_snapshot(),
        )
        assertEquals(primary, state.from_address)
    }
    @Test
    fun seeded_send_blocked_display_address_is_ignored() {
        val state = build_compose_initial_state(
            args = compose_screen_args(mode = "new"),
            identity = identity(default_sender_set = false, default_sender = primary)
                .copy(sending_disabled_keys = setOf(sending_block_key(display))),
            thread = compose_thread_snapshot(),
        )
        assertEquals(primary, state.from_address)
    }

    private val blocked_alias = AliasInfo(id = "alias-9", encrypted_local_part = "news", domain = "aster.cx")

    private fun blocked_state() = SettingsUiState(
        user = UserInfo(user_id = "u1", username = "me", email = primary),
        aliases = listOf(blocked_alias),
        sending_blocked_alias_ids = setOf("alias-9"),
    )

    @Test
    fun unsettled_display_sender_skips_an_address_blocked_live() {
        val seed = compose_identity_snapshot(
            user_email = primary,
            alias_options = options + blocked_alias.address,
            display_sender_email = blocked_alias.address,
        )
        assertNull(seeded_display_sender(seed, blocked_state(), primary, options + blocked_alias.address))
        assertEquals(
            blocked_alias.address,
            seeded_display_sender(seed, SettingsUiState(), primary, options + blocked_alias.address),
        )
    }

    @Test
    fun unsettled_display_sender_skips_an_address_blocked_in_the_seed() {
        val seed = compose_identity_snapshot(
            user_email = primary,
            alias_options = options,
            display_sender_email = display,
            sending_disabled_keys = setOf(sending_block_key(display)),
        )
        assertNull(seeded_display_sender(seed, SettingsUiState(), primary, options))
    }

    @Test
    fun identity_seed_carries_blocked_sender_keys() {
        val snapshot = identity_snapshot_from(blocked_state())
        assertTrue(sending_block_key(blocked_alias.address) in snapshot.sending_disabled_keys)
    }
}
