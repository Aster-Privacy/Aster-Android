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

package org.astermail.android.ui.mail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationRevealHoldTest {

    private fun pending(
        enabled: Boolean = true,
        detection_done: Boolean = true,
        translating: Boolean = false,
        awaiting_translated_paint: Boolean = false,
        expired: Boolean = false,
    ) = translation_reveal_pending(enabled, detection_done, translating, awaiting_translated_paint, expired)

    private fun reveal(held: Set<String>, hold_expired: Boolean) = thread_reveal_ready(
        complete = true,
        expanded_ids = setOf("note"),
        hidden_ids = emptySet(),
        ready_body_ids = emptySet(),
        body_wait_expired = true,
        held_ids = held,
        hold_expired = hold_expired,
    )

    @Test
    fun a_message_stays_held_until_the_language_is_known() {
        assertTrue(pending(detection_done = false))
        assertFalse(pending())
    }

    @Test
    fun a_message_stays_held_until_the_translated_text_is_painted() {
        assertTrue(pending(translating = true))
        assertTrue(pending(awaiting_translated_paint = true))
    }

    @Test
    fun nothing_is_held_when_translation_is_off_or_takes_too_long() {
        assertFalse(pending(enabled = false, detection_done = false))
        assertFalse(pending(detection_done = false, expired = true))
    }

    @Test
    fun the_short_body_wait_does_not_reveal_a_held_message() {
        assertFalse(reveal(setOf("note"), hold_expired = false))
        assertTrue(reveal(setOf("note"), hold_expired = true))
        assertTrue(reveal(emptySet(), hold_expired = false))
    }
}
