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

import org.astermail.android.api.mail.ReactionSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReceivedReactionsTest {
    private fun summary(source: String, email: String?, is_own: Boolean = false) = ReactionSummary(
        reaction_mail_item_id = "r1",
        source = source,
        emoji = "\uD83D\uDC4D",
        reactor_email = email,
        is_own = is_own,
        is_unseen = true,
    )

    @Test
    fun `an internal summary leaves its details to the opened message`() {
        val received = received_reaction(summary("internal", "friend@astermail.org"))
        assertNull(received.emoji)
        assertNull(received.reactor_email)
        assertEquals("r1", received.reaction_mail_item_id)
        assertEquals(true, received.is_unseen)
    }

    @Test
    fun `an outside summary with a member address keeps only its emoji`() {
        val received = received_reaction(summary("external", "friend@astermail.org"))
        assertEquals("\uD83D\uDC4D", received.emoji)
        assertNull(received.reactor_email)
    }

    @Test
    fun `an outside summary keeps its emoji and name`() {
        val reaction = summary("external", "guest@example.com")
        assertEquals(reaction, received_reaction(reaction))
    }

    @Test
    fun `the users own summary is unchanged`() {
        val reaction = summary("internal", "me@astermail.org", is_own = true)
        assertEquals(reaction, received_reaction(reaction))
    }

    @Test
    fun `missing summaries stay missing`() {
        assertNull(received_reactions(null))
        assertEquals(emptyList<ReactionSummary>(), received_reactions(emptyList()))
    }

    @Test
    fun `an opened reaction is named after its confirmed sender`() {
        assertEquals("friend@astermail.org", opened_reaction_sender(true, "friend@astermail.org", "received", "me@astermail.org"))
    }

    @Test
    fun `an opened reaction without a confirmed sender has no name`() {
        assertEquals("", opened_reaction_sender(false, "friend@astermail.org", "received", "me@astermail.org"))
        assertEquals("", opened_reaction_sender(false, "friend@astermail.org", null, null))
    }

    @Test
    fun `a sent reaction is named after the user`() {
        assertEquals("me@astermail.org", opened_reaction_sender(false, "other@astermail.org", "sent", "me@astermail.org"))
    }
}
