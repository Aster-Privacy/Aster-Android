//
// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the GNU Affero General Public License as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
// GNU Affero General Public License for more details.
//
// You should have received a copy of the GNU Affero General Public License
// along with this program.  If not, see <https://www.gnu.org/licenses/>.
//

package org.astermail.android.mail

import org.junit.Assert.assertEquals
import org.junit.Test

class ScopeToastCountTest {
    @Test
    fun counts_selected_conversations_not_their_messages() {
        assertEquals(565, scope_toast_count(changed_messages = 604, selection_total = 565))
    }

    @Test
    fun does_not_claim_more_than_changed() {
        assertEquals(3, scope_toast_count(changed_messages = 3, selection_total = 565))
    }

    @Test
    fun keeps_the_message_count_without_a_total() {
        assertEquals(604, scope_toast_count(changed_messages = 604, selection_total = 0))
    }
}
