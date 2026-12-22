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

import org.astermail.android.mail.invite.invite_test_data.boss
import org.astermail.android.mail.invite.invite_test_data.self
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class invite_auto_add_test {
    private val context = invite_identity_context(self, "Me", emptyList(), invite_own_addresses(listOf(self)), false)

    private fun state(
        message: itip_message = invite_test_data.message(),
        sender: String = boss,
        provenance: invite_provenance = invite_provenance(true, null),
        event: invite_stored_event? = null,
        stored_answer: invite_answer? = null,
        is_own_copy: Boolean = false,
        calendar_ok: Boolean = true,
        sender_proven: Boolean = true,
    ) = invite_card_state(
        load = invite_load_state.ready,
        sender_email = sender,
        message = message,
        event = event,
        provenance = provenance,
        stored_answer = stored_answer,
        is_own_copy = is_own_copy,
        calendar_ok = calendar_ok,
        sender_proven = sender_proven,
    )

    @Test
    fun adds_a_trusted_invitation_when_set_to_add_on_open() {
        assertTrue(invite_should_auto_add("always", state(), context))
    }

    @Test
    fun leaves_an_invitation_for_the_user_until_its_sender_is_confirmed() {
        assertFalse(invite_should_auto_add("always", state(sender_proven = false), context))
    }

    @Test
    fun waits_for_a_response_by_default() {
        assertFalse(invite_should_auto_add("when_responding", state(), context))
    }

    @Test
    fun leaves_untrusted_and_mismatched_invitations_alone() {
        assertFalse(invite_should_auto_add("always", state(provenance = untrusted_provenance), context))
        assertFalse(invite_should_auto_add("always", state(sender = "other@example.net"), context))
    }

    @Test
    fun skips_saved_answered_own_and_cancelled_invitations() {
        assertFalse(invite_should_auto_add("always", state(event = invite_test_data.stored()), context))
        assertFalse(
            invite_should_auto_add("always", state(stored_answer = invite_answer(attendee_response.needs_action, 0, 1L)), context),
        )
        assertFalse(invite_should_auto_add("always", state(is_own_copy = true), context))
        assertFalse(invite_should_auto_add("always", state(calendar_ok = false), context))
        assertFalse(invite_should_auto_add("always", state(message = invite_test_data.message(method = itip_method.cancel)), context))
        assertFalse(invite_should_auto_add("always", state(message = invite_test_data.message(organizer = self), sender = self), context))
    }
}
