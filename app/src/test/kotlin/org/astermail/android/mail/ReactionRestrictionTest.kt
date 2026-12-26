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

package org.astermail.android.mail

import io.mockk.every
import io.mockk.mockk
import org.astermail.android.api.mail.ThreadMessageItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ReactionRestrictionTest {

    private val me = "me@astermail.org"

    @Before
    fun reset_before() = HostedRecipientDirectory.clear()

    @After
    fun reset_after() = HostedRecipientDirectory.clear()

    private fun restriction(
        item_type: String = "received",
        sender_email: String = "sender@example.com",
        to_addresses: List<String> = listOf(me),
        cc_addresses: List<String> = emptyList(),
        raw_headers: List<Pair<String, String>> = emptyList(),
        reactions: List<DecryptedReaction> = emptyList(),
        user_email: String = me,
        is_spam: Boolean = false,
        is_trashed: Boolean = false,
        reactions_enabled: Boolean = true,
        is_own_address: (String) -> Boolean = { false },
        sender_resolved: Boolean = true,
        require_encryption: Boolean = false,
    ): ReactionRestriction? = reaction_restriction(
        item_type = item_type,
        sender_email = sender_email,
        to_addresses = to_addresses,
        cc_addresses = cc_addresses,
        raw_headers = raw_headers,
        reactions = reactions,
        user_email = user_email,
        is_spam = is_spam,
        is_trashed = is_trashed,
        reactions_enabled = reactions_enabled,
        is_own_address = is_own_address,
        sender_resolved = sender_resolved,
        require_encryption = require_encryption,
    )

    @Test
    fun require_encryption_blocks_reactions_to_outside_senders() {
        HostedRecipientDirectory.record("friend@outside.example", internal = false)
        HostedRecipientDirectory.record("friend@custom-domain.example", internal = false)
        assertEquals(
            ReactionRestriction.require_encryption,
            restriction(sender_email = "friend@outside.example", require_encryption = true),
        )
        assertEquals(
            ReactionRestriction.require_encryption,
            restriction(sender_email = "Friend@Custom-Domain.example", require_encryption = true),
        )
    }

    @Test
    fun require_encryption_allows_reactions_to_aster_senders() {
        assertNull(restriction(sender_email = "friend@astermail.org", require_encryption = true))
        assertNull(restriction(sender_email = "friend@aster.cx", require_encryption = true))
    }

    @Test
    fun outside_senders_can_get_reactions_when_require_encryption_is_off() {
        assertNull(restriction(sender_email = "friend@outside.example", require_encryption = false))
    }

    @Test
    fun require_encryption_checks_the_recipient_of_a_reaction_to_your_own_message() {
        HostedRecipientDirectory.record("friend@outside.example", internal = false)
        assertEquals(
            ReactionRestriction.require_encryption,
            restriction(
                sender_email = "m.e@astermail.org",
                to_addresses = listOf("friend@outside.example", me),
                require_encryption = true,
            ),
        )
        assertNull(
            restriction(
                sender_email = "alias@aster.cx",
                to_addresses = listOf("friend@astermail.org", me),
                is_own_address = { it == "alias@aster.cx" },
                require_encryption = true,
            ),
        )
    }

    @Test
    fun reaction_recipient_is_the_sender_unless_the_sender_is_you() {
        assertEquals("friend@outside.example", reaction_recipient("friend@outside.example", listOf(me), me))
        assertEquals("friend@astermail.org", reaction_recipient(me, listOf("friend@astermail.org"), me))
        assertEquals(
            "friend@astermail.org",
            reaction_recipient("alias@aster.cx", listOf(" ", "friend@astermail.org"), me) { it == "alias@aster.cx" },
        )
        assertNull(reaction_recipient(me, emptyList(), me))
    }

    @Test
    fun reaction_recipient_hands_over_the_address_untrimmed() {
        assertEquals("friend@astermail.org\u001c", reaction_recipient("friend@astermail.org\u001c", listOf(me), me))
        assertEquals(" friend@astermail.org\t", reaction_recipient(" friend@astermail.org\t", listOf(me), me))
        assertNull(reaction_recipient(" \t", listOf(me), me))
    }

    @Test
    fun blocks_a_sender_that_trims_differently_across_lookups() {
        for (sender in listOf("friend@astermail.org\u001c", "friend@astermail.org\u0085", "\u001ffriend@astermail.org")) {
            assertEquals(ReactionRestriction.no_recipient, restriction(sender_email = sender))
            assertEquals(ReactionRestriction.no_recipient, restriction(sender_email = sender, require_encryption = true))
        }
        assertNull(restriction(sender_email = " friend@astermail.org\t", require_encryption = true))
    }

    @Test
    fun allows_a_normal_received_message() {
        assertNull(restriction())
    }

    @Test
    fun blocks_when_reactions_are_turned_off() {
        assertEquals(ReactionRestriction.disabled, restriction(reactions_enabled = false))
    }

    @Test
    fun blocks_own_sent_messages() {
        assertEquals(ReactionRestriction.own_message, restriction(item_type = "sent"))
    }

    @Test
    fun blocks_drafts_and_scheduled_messages() {
        assertEquals(ReactionRestriction.draft, restriction(item_type = "draft"))
        assertEquals(ReactionRestriction.draft, restriction(item_type = "scheduled"))
    }

    @Test
    fun blocks_spam_and_trash() {
        assertEquals(ReactionRestriction.spam_or_trash, restriction(is_spam = true))
        assertEquals(ReactionRestriction.spam_or_trash, restriction(is_trashed = true))
    }

    @Test
    fun blocks_a_message_with_a_different_reply_to_address() {
        assertEquals(
            ReactionRestriction.reply_to,
            restriction(raw_headers = listOf("Reply-To" to "List <list@example.com>")),
        )
    }

    @Test
    fun allows_a_reply_to_that_matches_the_sender() {
        assertNull(restriction(raw_headers = listOf("Reply-To" to "Sender <sender@example.com>")))
    }

    @Test
    fun blocks_messages_with_more_than_twenty_recipients() {
        val recipients = listOf(me) + (0 until 20).map { "person$it@example.com" }
        assertEquals(
            ReactionRestriction.too_many_recipients,
            restriction(to_addresses = recipients),
        )
    }

    @Test
    fun blocks_messages_the_user_was_only_bcc_d_on() {
        assertEquals(
            ReactionRestriction.bcc,
            restriction(to_addresses = listOf("someone@example.com")),
        )
    }

    @Test
    fun blocks_a_message_with_no_visible_recipients_and_no_known_delivery_address() {
        assertEquals(
            ReactionRestriction.bcc,
            restriction(to_addresses = emptyList(), sender_resolved = false),
        )
    }

    @Test
    fun allows_a_message_with_no_visible_recipients_once_its_delivery_address_is_known() {
        assertNull(restriction(to_addresses = emptyList(), sender_resolved = true))
    }

    @Test
    fun blocks_an_addressed_message_when_the_reacting_address_is_unknown() {
        assertEquals(
            ReactionRestriction.bcc,
            restriction(
                to_addresses = listOf("alias@astermail.org"),
                is_own_address = { it == "alias@astermail.org" },
                sender_resolved = false,
            ),
        )
    }

    @Test
    fun the_reacting_address_is_unknown_unless_the_caller_says_otherwise() {
        assertEquals(
            ReactionRestriction.bcc,
            reaction_restriction(
                item_type = "received",
                sender_email = "sender@example.com",
                to_addresses = listOf(me),
                cc_addresses = emptyList(),
                raw_headers = emptyList(),
                reactions = emptyList(),
                user_email = me,
                is_spam = false,
                is_trashed = false,
                reactions_enabled = true,
            ),
        )
    }

    @Test
    fun allows_cc_d_recipients_case_insensitively() {
        assertNull(
            restriction(
                to_addresses = listOf("someone@example.com"),
                cc_addresses = listOf(me.uppercase()),
            ),
        )
    }

    @Test
    fun allows_a_message_addressed_to_one_of_the_user_aliases() {
        assertNull(
            restriction(
                to_addresses = listOf("alias@astermail.org"),
                is_own_address = { it == "alias@astermail.org" },
            ),
        )
    }

    @Test
    fun blocks_once_the_message_has_twenty_distinct_reactions() {
        val reactions = (0 until 20).map { index ->
            DecryptedReaction(
                reaction_mail_item_id = "reaction_$index",
                emoji = String(Character.toChars(0x1F600 + index)),
                reactor_email = "person$index@example.com",
            )
        }
        assertEquals(ReactionRestriction.too_many_emojis, restriction(reactions = reactions))
    }

    @Test
    fun allows_repeats_of_the_same_emoji() {
        val reactions = (0 until 25).map { index ->
            DecryptedReaction(
                reaction_mail_item_id = "reaction_$index",
                emoji = "👍",
                reactor_email = "person$index@example.com",
            )
        }
        assertNull(restriction(reactions = reactions))
    }

    private fun reaction(index: Int, is_own: Boolean) = DecryptedReaction(
        reaction_mail_item_id = "reaction_$index",
        emoji = String(Character.toChars(0x1F600 + index)),
        reactor_email = if (is_own) me else "person$index@example.com",
        is_own = is_own,
    )

    @Test
    fun allows_a_first_own_reaction() {
        assertNull(restriction(reactions = emptyList()))
    }

    @Test
    fun allows_a_second_own_reaction() {
        assertNull(restriction(reactions = listOf(reaction(0, is_own = true))))
    }

    @Test
    fun blocks_a_third_own_reaction() {
        val reactions = listOf(reaction(0, is_own = true), reaction(1, is_own = true))
        assertEquals(ReactionRestriction.reaction_limit, restriction(reactions = reactions))
    }

    @Test
    fun reactions_from_other_people_do_not_count_toward_the_own_limit() {
        val reactions = (0 until 5).map { reaction(it, is_own = false) } + reaction(5, is_own = true)
        assertNull(restriction(reactions = reactions))
    }

    @Test
    fun copies_of_one_own_reaction_count_once_toward_the_own_limit() {
        val copy = reaction(0, is_own = true)
        val reactions = listOf(copy, copy.copy(reaction_mail_item_id = "reaction_0_inbox"))
        assertNull(restriction(sender_email = me, reactions = reactions))
    }

    @Test
    fun own_limit_is_two() {
        assertEquals(2, MAX_OWN_REACTIONS)
    }

    @Test
    fun recognizes_the_server_reaction_limit_error() {
        assert(
            is_reaction_limit_error(
                org.astermail.android.api.ApiError.Conflict("limit", REACTION_LIMIT_REACHED_CODE),
            ),
        )
        assert(!is_reaction_limit_error(org.astermail.android.api.ApiError.Conflict("conflict", "OTHER")))
        assert(!is_reaction_limit_error(org.astermail.android.api.ApiError.RateLimited(code = "RATE_LIMIT_EXCEEDED")))
        assert(!is_reaction_limit_error(null))
    }

    @Test
    fun blocks_when_there_is_no_sender_to_reply_to() {
        assertEquals(ReactionRestriction.no_recipient, restriction(sender_email = "  "))
    }

    @Test
    fun every_restriction_maps_to_a_string_resource() {
        ReactionRestriction.values().forEach { value ->
            assert(reaction_restriction_string(value) != 0)
        }
    }

    @Test
    fun own_spellings_follow_the_server_routing_rules() {
        assertTrue(same_own_address("a.lias@astermail.org", "alias@astermail.org"))
        assertTrue(same_own_address("A.Lias@aster.cx", "alias@aster.cx"))
        assertTrue(same_own_address("alias+news@astermail.org", "alias@astermail.org"))
        assertTrue(same_own_address("a.lias+news@astermail.org", "alias@astermail.org"))
        assertTrue(same_own_address("a.b@corp.example", "ab@corp.example"))
        assertTrue(same_own_address("a.b+tag@corp.example", "ab@corp.example"))
        assertTrue(same_own_address("Ab@corp.example", "ab@corp.example"))
        assertFalse(same_own_address("a.b@astermail.org", "ab@corp.example"))
        assertFalse(same_own_address("ab@corp.example", "ab@corp.example.net"))
        assertFalse(same_own_address("alias@aster.cx", "alias@astermail.org"))
        assertFalse(same_own_address("other@corp.example", "ab@corp.example"))
        assertFalse(same_own_address(null, "ab@corp.example"))
    }

    @Test
    fun allows_a_custom_domain_dotted_variant_of_the_sending_alias() {
        assertNull(
            restriction(
                to_addresses = listOf("a.b@corp.example"),
                is_own_address = reaction_own_address_check(emptySet(), "ab@corp.example"),
            ),
        )
    }

    @Test
    fun allows_a_plus_tagged_aster_spelling_of_the_sending_alias() {
        assertNull(
            restriction(
                to_addresses = listOf("alias+news@astermail.org"),
                is_own_address = reaction_own_address_check(emptySet(), "alias@astermail.org"),
            ),
        )
    }

    @Test
    fun blocks_the_same_mailbox_on_another_domain_as_bcc() {
        assertEquals(
            ReactionRestriction.bcc,
            restriction(
                to_addresses = listOf("ab@corp.example.net"),
                is_own_address = reaction_own_address_check(emptySet(), "ab@corp.example"),
            ),
        )
    }

    @Test
    fun allows_an_aster_domain_dotted_variant_of_the_sending_alias() {
        assertNull(
            restriction(
                to_addresses = listOf("a.lias@astermail.org"),
                is_own_address = reaction_own_address_check(emptySet(), "alias@astermail.org"),
            ),
        )
    }

    @Test
    fun own_address_check_accepts_listed_addresses_and_the_sending_alias() {
        val check = reaction_own_address_check(setOf("listed@corp.example"), "ab@corp.example")
        assertTrue(check("listed@corp.example"))
        assertTrue(check("ab@corp.example"))
        assertTrue(check("a.b@corp.example"))
        assertFalse(check("ab@other.example"))
        assertFalse(check("other@corp.example"))
        assertFalse(reaction_own_address_check(emptySet(), null)("ab@corp.example"))
        assertFalse(reaction_own_address_check(emptySet(), " ")("ab@corp.example"))
    }

    @Test
    fun a_sender_routing_to_the_user_is_treated_as_the_user() {
        assertEquals("friend@example.com", reaction_recipient("a.b@corp.example", listOf("friend@example.com"), "ab@corp.example"))
        assertEquals("a.b@corp.example.net", reaction_recipient("a.b@corp.example.net", listOf("friend@example.com"), "ab@corp.example"))
        assertEquals("friend@example.com", reaction_recipient("a.lias@astermail.org", listOf("friend@example.com"), "alias@astermail.org"))
    }

    @Test
    fun require_encryption_allows_reactions_to_aster_users_on_custom_domains() {
        assertNull(restriction(sender_email = "friend@custom-domain.example", require_encryption = true))
        HostedRecipientDirectory.record("friend@custom-domain.example", internal = true)
        assertNull(restriction(sender_email = "friend@custom-domain.example", require_encryption = true))
    }

    private fun thread_message(
        is_external: Boolean?,
        e2e_verified: Boolean = false,
        pgp_encrypted: Boolean = false,
    ): ThreadMessageDecrypted {
        val raw = mockk<ThreadMessageItem>(relaxed = true)
        every { raw.is_external } returns is_external
        return ThreadMessageDecrypted(
            id = "msg_1",
            sender_name = "Friend",
            sender_email = "friend@outside.example",
            to_label = "me",
            timestamp = "2026-12-01T10:00:00Z",
            body_text = "text",
            body_html = null,
            is_encrypted = true,
            is_read = true,
            raw_item = raw,
            subject = "Plans",
            pgp_encrypted = pgp_encrypted,
            e2e_verified = e2e_verified,
        )
    }

    @Test
    fun only_a_message_that_arrived_readable_counts_as_readable() {
        assertFalse(arrived_encrypted(thread_message(is_external = true)))
        assertTrue(arrived_encrypted(thread_message(is_external = true, pgp_encrypted = true)))
        assertTrue(arrived_encrypted(thread_message(is_external = true, e2e_verified = true)))
        assertTrue(arrived_encrypted(thread_message(is_external = false)))
        assertTrue(arrived_encrypted(thread_message(is_external = null)))
        assertTrue(arrived_encrypted(thread_message(is_external = true).copy(is_sealed_to_missing_keys = true)))
        assertTrue(arrived_encrypted(thread_message(is_external = true).copy(sealed_sent_at = "2026-12-01T10:00:00Z")))
    }
}
