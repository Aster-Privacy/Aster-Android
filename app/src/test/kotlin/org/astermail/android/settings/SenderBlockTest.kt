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

package org.astermail.android.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class SenderBlockTest {

    private fun sha256_hex(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    @Test
    fun normalizes_case_brackets_and_whitespace() {
        assertEquals(NormalizedSender("news@shop.example", false), normalize_block_sender("  <News@SHOP.Example>  "))
    }

    @Test
    fun leading_at_sign_means_a_domain() {
        assertEquals(NormalizedSender("example.com", true), normalize_block_sender("@Example.com"))
    }

    @Test
    fun bare_value_without_at_sign_is_a_domain() {
        assertEquals(NormalizedSender("example.com", true), normalize_block_sender("example.com"))
    }

    @Test
    fun trailing_dots_are_stripped_from_the_domain() {
        assertEquals(NormalizedSender("a@example.com", false), normalize_block_sender("a@example.com.."))
        assertEquals(NormalizedSender("example.com", true), normalize_block_sender("@example.com."))
    }

    @Test
    fun unicode_domains_are_converted_to_ascii() {
        assertEquals(NormalizedSender("info@xn--bcher-kva.example", false), normalize_block_sender("info@Bücher.example"))
        assertEquals(NormalizedSender("xn--bcher-kva.example", true), normalize_block_sender("@bücher.example"))
    }

    @Test
    fun plus_tags_are_kept() {
        assertEquals("me+promo@example.com", normalize_block_sender("Me+Promo@example.com")?.value)
    }

    @Test
    fun splits_at_the_last_at_sign() {
        assertEquals(NormalizedSender("\"a@b\"@example.com", false), normalize_block_sender("\"a@b\"@example.com"))
    }

    @Test
    fun rejects_invalid_values() {
        assertNull(normalize_block_sender(null))
        assertNull(normalize_block_sender(""))
        assertNull(normalize_block_sender("@"))
        assertNull(normalize_block_sender("@localhost"))
        assertNull(normalize_block_sender("@example.com@"))
        assertNull(normalize_block_sender("a@"))
        assertNull(normalize_block_sender("@a@example.com"))
        assertNull(normalize_block_sender("localhost"))
        assertNull(normalize_block_sender("a b@example.com"))
        assertNull(normalize_block_sender("a@" + "x".repeat(250) + ".com"))
        assertNull(normalize_block_sender("x".repeat(320) + "@example.com"))
    }

    @Test
    fun hash_and_token_input_use_the_normalized_value() {
        val domain = normalize_block_sender("@Example.com.")!!
        assertEquals(sha256_hex("example.com"), block_sender_hash(domain))
        assertEquals("domain:example.com", block_sender_token_input(domain))
        val address = normalize_block_sender("<A+b@Example.com>")!!
        assertEquals(sha256_hex("a+b@example.com"), block_sender_hash(address))
        assertEquals("a+b@example.com", block_sender_token_input(address))
    }

    @Test
    fun mode_wire_values() {
        assertEquals("block", BlockMode.block.wire)
        assertEquals("spam", BlockMode.spam.wire)
        assertEquals(BlockMode.block, BlockMode.default_mode)
    }

    @Test
    fun legacy_items_without_mode_parse_from_action() {
        assertEquals(BlockMode.block, BlockMode.from_item(null, "delete"))
        assertEquals(BlockMode.spam, BlockMode.from_item(null, "spam"))
        assertEquals(BlockMode.spam, BlockMode.from_item(null, null))
        assertEquals(BlockMode.block, BlockMode.from_item("block", "spam"))
        assertEquals(BlockMode.spam, BlockMode.from_item("spam", "delete"))
        assertEquals(BlockMode.block, BlockMode.from_item("unknown", "delete"))
    }

    @Test
    fun aster_system_senders_cannot_be_blocked() {
        assertTrue(is_aster_system_sender("noreply@astermail.org"))
        assertTrue(is_aster_system_sender("<Support@Aster.cx>"))
        assertTrue(is_aster_system_sender("<Support@Aster.me>"))
        assertTrue(is_aster_system_sender("mailer-daemon@astermail.org"))
        assertFalse(is_aster_system_sender("friend@astermail.org"))
        assertFalse(is_aster_system_sender("noreply@example.com"))
        assertFalse(is_aster_system_sender("astermail.org"))
    }

    @Test
    fun delete_existing_selects_an_exact_address_and_skips_trash() {
        val target = normalize_block_sender("spam@example.com")!!
        val rows = listOf(
            BlockTrashCandidate("1", "Spam@Example.com", false),
            BlockTrashCandidate("2", "spam@example.com", true),
            BlockTrashCandidate("3", "other@example.com", false),
            BlockTrashCandidate("4", "spam@sub.example.com", false),
            BlockTrashCandidate("1", "spam@example.com", false),
            BlockTrashCandidate("", "spam@example.com", false),
        )
        assertEquals(listOf("1"), select_block_trash_ids(rows, target))
    }

    @Test
    fun delete_existing_selects_a_domain_and_its_subdomains() {
        val target = normalize_block_sender("@example.com")!!
        val rows = listOf(
            BlockTrashCandidate("1", "a@example.com", false),
            BlockTrashCandidate("2", "b@mail.example.com", false),
            BlockTrashCandidate("3", "c@myexample.com", false),
            BlockTrashCandidate("4", "d@example.com", true),
            BlockTrashCandidate("5", "e@example.com.evil.net", false),
        )
        assertEquals(listOf("1", "2"), select_block_trash_ids(rows, target))
    }

    @Test
    fun self_heal_fixes_a_missing_hash() {
        val heal = blocked_sender_heal("tok", null, false, "@example.com")
        assertEquals(BlockedSenderHeal("tok", sha256_hex("example.com"), true), heal)
    }

    @Test
    fun self_heal_fixes_a_wrong_domain_flag() {
        val hash = sha256_hex("example.com")
        assertEquals(BlockedSenderHeal("tok", hash, true), blocked_sender_heal("tok", hash, false, "example.com"))
    }

    @Test
    fun self_heal_skips_a_correct_entry() {
        assertNull(blocked_sender_heal("tok", sha256_hex("a@example.com").uppercase(), false, "A@example.com"))
        assertNull(blocked_sender_heal("tok", null, false, "not valid"))
    }
}
