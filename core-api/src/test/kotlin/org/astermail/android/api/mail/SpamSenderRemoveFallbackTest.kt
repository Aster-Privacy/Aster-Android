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

package org.astermail.android.api.mail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpamSenderRemoveFallbackTest {

    @Test
    fun older_servers_without_the_body_route_use_the_query_route() {
        assertTrue(spam_sender_remove_needs_fallback(404))
        assertTrue(spam_sender_remove_needs_fallback(405))
    }

    @Test
    fun other_results_are_kept() {
        assertFalse(spam_sender_remove_needs_fallback(200))
        assertFalse(spam_sender_remove_needs_fallback(401))
        assertFalse(spam_sender_remove_needs_fallback(500))
    }
}
