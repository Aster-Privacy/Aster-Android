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


package org.astermail.android.mail.invite

import kotlinx.coroutines.test.runTest
import org.astermail.android.mail.invite.invite_test_data.boss
import org.astermail.android.mail.invite.invite_test_data.self
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class invite_trust_rules_test {
    private val own = invite_own_addresses(listOf(self, "alias@astermail.org"), listOf("mydomain.org"))

    private fun facts(
        item_type: String? = "received",
        is_external: Boolean = true,
        system_origin: String? = null,
        dmarc: String? = "pass",
    ) = invite_mail_facts(item_type, is_external, system_origin, dmarc, "2026-12-08T09:00:00.000Z")

    @Test
    fun provenance_requires_a_received_authenticated_message() {
        assertTrue(mail_item_provenance(facts(), false).trusted)
        assertEquals("2026-12-08T09:00:00.000Z", mail_item_provenance(facts(), false).received_at)
        assertFalse(mail_item_provenance(facts(dmarc = "fail"), false).trusted)
        assertFalse(mail_item_provenance(facts(dmarc = null), false).trusted)
        assertTrue(mail_item_provenance(facts(is_external = false, dmarc = null), false).trusted)
        assertFalse(mail_item_provenance(facts(), true).trusted)
        assertEquals(untrusted_provenance, mail_item_provenance(facts(item_type = "sent"), false))
        assertEquals(untrusted_provenance, mail_item_provenance(facts(system_origin = "system"), false))
        assertEquals(untrusted_provenance, mail_item_provenance(null, false))
    }

    @Test
    fun relay_senders_count_only_for_their_organizer_domain() {
        assertTrue(sends_for_organizer(boss, "Boss@Example.org"))
        assertTrue(sends_for_organizer("x@imip.me.com", "noreply@email.apple.com"))
        assertFalse(sends_for_organizer(boss, "noreply@email.apple.com"))
        assertFalse(sends_for_organizer(boss, "other@example.org"))
    }

    @Test
    fun organizer_mismatch_flags_a_third_party_sender() {
        val message = invite_test_data.message()
        assertFalse(organizer_differs_from_sender(message, boss, self, own))
        assertTrue(organizer_differs_from_sender(message, "mallory@evil.test", self, own))
        val own_message = invite_test_data.message(organizer = "alias@astermail.org")
        assertFalse(organizer_differs_from_sender(own_message, self, self, own))
    }

    @Test
    fun updates_apply_only_from_the_stored_organizer() {
        val existing = invite_test_data.stored().blob
        assertTrue(update_from_organizer(invite_test_data.message(), existing, boss))
        assertFalse(update_from_organizer(invite_test_data.message(), existing, null))
        assertFalse(update_from_organizer(invite_test_data.message(organizer = "mallory@evil.test"), existing, "mallory@evil.test"))
        assertFalse(update_from_organizer(invite_test_data.message(), existing, "mallory@evil.test"))
    }

    @Test
    fun replies_must_come_from_a_known_guest_and_be_newer() {
        val existing = invite_test_data.stored(organizer = self, guest = "guest@example.net").blob
        val reply = invite_test_data.message(organizer = self, method = itip_method.reply, attendee = "guest@example.net")
        assertEquals("guest@example.net", reply_from_sender(reply, existing, "guest@example.net")?.email)
        assertNull(reply_from_sender(reply, existing, "mallory@evil.test"))
        assertTrue(reply_is_current(reply, existing, "guest@example.net", "2026-12-08T09:00:00.000Z"))
        assertFalse(reply_is_current(reply, existing, "guest@example.net", null))
        val answered = invite_test_data.stored(
            organizer = self,
            guest = "guest@example.net",
            responded_at = "2026-12-08T10:00:00.000Z",
        ).blob
        assertFalse(reply_is_current(reply, answered, "guest@example.net", "2026-12-08T09:00:00.000Z"))
        assertTrue(reply_is_current(reply, answered, "guest@example.net", "2026-12-08T11:00:00.000Z"))
        val newer = answered.copy(sequence = 5)
        assertFalse(reply_is_current(reply, newer, "guest@example.net", "2026-12-08T11:00:00.000Z"))
    }

    @Test
    fun sender_proof_follows_the_message_kind() {
        assertTrue(invite_sender_proven(true, false, "guest@astermail.org"))
        assertTrue(invite_sender_proven(false, true, "guest@example.net"))
        assertFalse(invite_sender_proven(false, false, "guest@astermail.org"))
        assertFalse(invite_sender_proven(false, true, "guest@astermail.org"))
    }

    @Test
    fun a_reply_applies_only_for_a_proven_sender() {
        val guest = "guest@astermail.org"
        val existing = invite_test_data.stored(organizer = self, guest = guest).blob
        val reply = invite_test_data.message(organizer = self, method = itip_method.reply, attendee = guest)
        val state = invite_card_state(
            sender_email = guest,
            message = reply,
            provenance = invite_provenance(true, null),
        )
        assertNull(reply_from_sender(reply, existing, invite_proven_sender(state)))
        val proven = invite_proven_sender(state.copy(sender_proven = true))
        assertEquals(guest, reply_from_sender(reply, existing, proven)?.email)
    }

    @Test
    fun reply_identity_uses_the_invited_alias_and_blocks_unknown_addresses() {
        val options = listOf(
            invite_sender_option(self, invite_sender_type.primary),
            invite_sender_option("alias@astermail.org", invite_sender_type.alias, address_hash = "h1", display_name = "Alias"),
        )
        val primary = reply_identity(options, listOf(self), self, "Me", own, false)
        assertEquals(self, primary.reply_email)
        assertNull(primary.sender)
        val alias = reply_identity(options, listOf("alias@astermail.org"), self, "Me", own, false)
        assertEquals("alias@astermail.org", alias.reply_email)
        assertEquals("h1", alias.sender?.address_hash)
        val catch_all = reply_identity(options, listOf("any@mydomain.org"), self, "Me", own, false)
        assertTrue(catch_all.blocked)
        val catch_all_on = reply_identity(options, listOf("any@mydomain.org"), self, "Me", own, true)
        assertFalse(catch_all_on.blocked)
        assertEquals("any@mydomain.org", catch_all_on.reply_email)
        val stranger = reply_identity(options, listOf("someone@else.test"), self, "Me", own, false)
        assertTrue(stranger.blocked)
        assertNull(stranger.sender)
        val delivered = reply_identity(options, listOf("someone@else.test"), self, "Me", own, false, recipients = listOf(self))
        assertEquals(self, delivered.reply_email)
    }

    @Test
    fun an_invite_answer_never_falls_back_to_the_main_address() {
        val options = listOf(
            invite_sender_option(self, invite_sender_type.primary),
            invite_sender_option("shopk7@astermail.org", invite_sender_type.alias, address_hash = "h1"),
        )
        val dotted = reply_identity(options, listOf("shop.k7@astermail.org"), self, "Me", own, false)
        assertEquals("shopk7@astermail.org", dotted.reply_email)
        assertEquals("shop.k7@astermail.org", dotted.attendee_email)
        assertNull(dotted.display_name)
        val routed = reply_identity(
            options,
            listOf(self),
            self,
            "Me",
            own,
            false,
            routed_address = "shopk7@astermail.org",
            recipients = listOf(self),
        )
        assertEquals("shopk7@astermail.org", routed.reply_email)
        val linked = reply_identity(options, listOf("shopk7@astermail.org"), self, "Me", own, false, recipients = listOf(self))
        assertTrue(linked.blocked)
        val chosen = reply_identity(options, listOf("shopk7@astermail.org"), self, "Me", own, false, recipients = listOf(self), chosen = self)
        assertEquals(self, chosen.reply_email)
        assertFalse(chosen.blocked)
        val disabled = reply_identity(
            listOf(options[0], options[1].copy(is_enabled = false)),
            listOf(self),
            self,
            "Me",
            own,
            false,
            routed_address = "shopk7@astermail.org",
        )
        assertTrue(disabled.blocked)
    }

    @Test
    fun uid_takeover_is_blocked() = runTest {
        val backend = fake_invite_backend(listOf(invite_test_data.stored()))
        val store = invite_store(backend, own)
        val forged = invite_test_data.message(organizer = "mallory@evil.test")
        assertTrue(store.uid_held_by_other_organizer(forged, "mallory@evil.test"))
        assertNull(store.save_request_response(forged, self, attendee_response.accepted, null, "mallory@evil.test"))
        assertEquals(boss, backend.stored.getValue("evt-1").blob.organizer_email)
    }

    @Test
    fun untrusted_invite_naming_us_as_organizer_is_saved_without_one() = runTest {
        val backend = fake_invite_backend()
        val store = invite_store(backend, own)
        val message = invite_test_data.message(organizer = self, attendee = "guest@example.net")
        val saved = store.save_request_response(message, self, null, null, "mallory@evil.test")
        val blob = saved?.event?.blob
        assertTrue(blob?.attendees.orEmpty().none { it.is_organizer && same_address(it.email, self) })
    }

    @Test
    fun foreign_update_is_flagged_in_the_view() {
        val view = derive_invite_view(
            invite_view_input(
                message = invite_test_data.message(organizer = "mallory@evil.test"),
                event = invite_test_data.stored(),
                series = null,
                provenance = invite_provenance(true, "2026-12-08T09:00:00.000Z"),
                is_own_copy = false,
                stored_answer = null,
                optimistic = null,
                sender_email = "mallory@evil.test",
                self_email = self,
                own = own,
            ),
        )
        assertTrue(view.foreign_update)
        assertFalse(view.show_unverified)
    }

    @Test
    fun view_marks_untrusted_and_mismatched_invites() {
        fun view(sender: String, trusted: Boolean) = derive_invite_view(
            invite_view_input(
                message = invite_test_data.message(),
                event = null,
                series = null,
                provenance = invite_provenance(trusted, null),
                is_own_copy = false,
                stored_answer = invite_answer(attendee_response.tentative, 0, 1L),
                optimistic = null,
                sender_email = sender,
                self_email = self,
                own = own,
            ),
        )
        val clean = view(boss, true)
        assertFalse(clean.show_unverified)
        assertFalse(clean.confirm_before_reply)
        assertEquals(attendee_response.tentative, clean.own_response)
        assertTrue(view(boss, false).show_unverified)
        val relayed = view("mallory@evil.test", true)
        assertTrue(relayed.show_organizer_mismatch)
        assertTrue(relayed.confirm_before_reply)
    }

    @Test
    fun `an unmatched invite is not answered while the address list is incomplete`() {
        val options = listOf(invite_sender_option(email = "me@astermail.org", type = invite_sender_type.primary))
        val identity = reply_identity(
            options,
            listOf("shown@alias.example"),
            "me@astermail.org",
            null,
            invite_own_addresses(),
            false,
            identities_incomplete = true,
        )

        assertTrue(identity.blocked)
    }
}
