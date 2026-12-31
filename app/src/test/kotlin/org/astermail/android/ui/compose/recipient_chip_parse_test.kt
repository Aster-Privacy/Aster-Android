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

package org.astermail.android.ui.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class recipient_chip_parse_test {

    private fun hold_delete(start: String): List<String> {
        val seen = mutableListOf<String>()
        var text = start
        while (text.isNotEmpty()) {
            val result = parse_chips(text.dropLast(1), text)
            assertTrue(result.new_chips.isEmpty())
            text = result.remaining
            seen.add(text)
        }
        return seen
    }

    @Test
    fun held_delete_removes_one_character_per_step_across_every_word() {
        val sentence = "please send the quarterly report before friday thanks"
        val seen = hold_delete(sentence)
        assertEquals(sentence.length, seen.size)
        seen.forEachIndexed { index, text ->
            assertEquals(sentence.dropLast(index + 1), text)
        }
    }

    @Test
    fun held_delete_never_turns_an_address_in_the_text_into_a_chip() {
        val seen = hold_delete("sam@example.com and more words")
        assertEquals("sam@example.com ", seen[seen.size - 17])
        assertEquals("", seen.last())
    }

    @Test
    fun typing_a_space_after_plain_words_keeps_the_text_as_typed() {
        val result = parse_chips("hello world ", "hello world")
        assertTrue(result.new_chips.isEmpty())
        assertEquals("hello world ", result.remaining)
    }

    @Test
    fun pasting_a_sentence_stays_editable_text() {
        val sentence = "please call me back about the invoice "
        val result = parse_chips(sentence, "")
        assertTrue(result.new_chips.isEmpty())
        assertEquals(sentence, result.remaining)
    }

    @Test
    fun typing_a_separator_after_an_address_still_makes_a_chip() {
        val result = parse_chips("sam@example.com ", "sam@example.com")
        assertEquals(listOf("sam@example.com"), result.new_chips)
        assertEquals("", result.remaining)
    }

    @Test
    fun pasting_a_list_of_addresses_makes_chips_and_keeps_the_rest() {
        val result = parse_chips("a@example.com, b@example.com, not an address,", "")
        assertEquals(listOf("a@example.com", "b@example.com"), result.new_chips)
        assertEquals("not an address", result.remaining)
    }

    @Test
    fun committing_a_pasted_list_adds_every_address() {
        val result = commit_chips("a@example.com, b@example.com")
        assertEquals(listOf("a@example.com", "b@example.com"), result.new_chips)
        assertEquals("", result.remaining)
        assertEquals(
            listOf("a@example.com", "b@example.com"),
            commit_chips("Ana <a@example.com>, Ben <b@example.com>").new_chips,
        )
    }

    @Test
    fun committing_text_without_an_address_leaves_it_as_typed() {
        val result = commit_chips("John ")
        assertTrue(result.new_chips.isEmpty())
        assertEquals("John ", result.remaining)
    }

    @Test
    fun committing_one_named_address_drops_the_name() {
        val result = commit_chips("Doe, John <john@example.com>")
        assertEquals(listOf("john@example.com"), result.new_chips)
        assertEquals("", result.remaining)
    }

    @Test
    fun committing_a_list_keeps_the_part_that_is_not_an_address() {
        val result = commit_chips("a@example.com, typo")
        assertEquals(listOf("a@example.com"), result.new_chips)
        assertEquals("typo", result.remaining)
    }

    @Test
    fun committing_a_named_address_keeps_a_mistyped_one_beside_it() {
        listOf(
            "Ann <ann@example.com>, bob@example" to "bob@example",
            "bob@example, Ann <ann@example.com>" to "bob@example",
            "Ann <ann@example.com>, Bob <bob@example>" to "Bob <bob@example>",
        ).forEach { (typed, kept) ->
            val result = commit_chips(typed)
            assertEquals(listOf("ann@example.com"), result.new_chips)
            assertEquals(kept, result.remaining)
        }
    }

    @Test
    fun replies_start_in_the_message_and_forwards_in_the_recipients() {
        assertEquals(compose_focus_target.body, compose_initial_focus("reply", false, true))
        assertEquals(compose_focus_target.body, compose_initial_focus("reply_all", false, true))
        assertEquals(compose_focus_target.recipients, compose_initial_focus("forward", false, false))
        assertEquals(compose_focus_target.recipients, compose_initial_focus(null, true, false))
        assertEquals(compose_focus_target.none, compose_initial_focus("draft", false, true))
    }
}
