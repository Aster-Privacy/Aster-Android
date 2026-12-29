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
import org.junit.Test

class ScopeConversationTotalTest {

    @Test
    fun `starred uses the listed conversation total`() {
        assertEquals(565, scope_conversation_total("starred", "starred", 565, 900))
    }

    @Test
    fun `routing folders use the listed conversation total`() {
        assertEquals(12, scope_conversation_total("routing:abc", "routing:abc", 12, 900))
    }

    @Test
    fun `inbox prefers the listed total`() {
        assertEquals(565, scope_conversation_total("inbox", "inbox", 565, 600))
    }

    @Test
    fun `inbox falls back to the inbox count`() {
        assertEquals(600, scope_conversation_total("inbox", "inbox", 0, 600))
    }

    @Test
    fun `other folders have no total without a listed one`() {
        for (folder in listOf("starred", "sent", "archive", "spam", "trash")) {
            assertEquals(0, scope_conversation_total(folder, folder, 0, 600))
        }
    }

    @Test
    fun `ignores the total of a different listed folder`() {
        assertEquals(0, scope_conversation_total("starred", "inbox", 565, 600))
    }
}
