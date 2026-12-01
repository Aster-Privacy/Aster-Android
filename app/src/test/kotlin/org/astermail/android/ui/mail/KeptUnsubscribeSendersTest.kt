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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeptUnsubscribeSendersTest {
    @Test
    fun stores_one_lowercase_address_per_sender() {
        val kept = add_kept_sender(emptyList(), " Info@MCABayArea.org ")
        assertEquals(listOf("info@mcabayarea.org"), kept)
        assertEquals(kept, add_kept_sender(kept, "INFO@mcabayarea.org"))
    }

    @Test
    fun ignores_empty_addresses() {
        assertEquals(listOf("a@b.org"), add_kept_sender(listOf("a@b.org"), "  "))
        assertFalse(is_sender_kept(listOf("a@b.org"), ""))
    }

    @Test
    fun matches_per_sender_without_regard_to_case() {
        val kept = listOf("info@mcabayarea.org")
        assertTrue(is_sender_kept(kept, "Info@McaBayArea.org"))
        assertFalse(is_sender_kept(kept, "other@mcabayarea.org"))
        assertFalse(is_sender_kept(null, "info@mcabayarea.org"))
    }

    @Test
    fun repairs_a_stored_list_with_duplicates() {
        assertEquals(listOf("a@b.org"), add_kept_sender(listOf("A@b.org", "", "a@b.org"), "a@b.org"))
    }
}
