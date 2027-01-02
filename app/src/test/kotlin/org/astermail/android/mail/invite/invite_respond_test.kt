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

import kotlinx.coroutines.test.runTest
import org.astermail.android.mail.invite.invite_test_data.boss
import org.astermail.android.mail.invite.invite_test_data.self
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class invite_respond_test {
    private val own = invite_own_addresses(listOf(self))

    private fun identity(blocked: Boolean = false) = invite_reply_identity(self, self, "Me", null, blocked)

    private fun request(
        next: String?,
        event: invite_stored_event? = null,
        previous: String? = null,
        blocked: Boolean = false,
        calendar_ok: Boolean = true,
    ) = invite_respond_request(
        next = next,
        message = invite_test_data.message(),
        event = event,
        series = null,
        previous = previous,
        identity = identity(blocked),
        self_email = self,
        own = own,
        trusted_sender = boss,
        calendar_ok = calendar_ok,
    )

    @Test
    fun a_held_reply_shows_only_the_comparison() {
        val failed = invite_toast_kind.reply_send_failed
        assertNull(shown_invite_toast(failed, reply_limited = false, asks_to_compare = true))
        assertNull(shown_invite_toast(failed, reply_limited = true, asks_to_compare = false))
        assertEquals(failed, shown_invite_toast(failed, reply_limited = false, asks_to_compare = false))
        val saved = invite_toast_kind.calendar_failed
        assertEquals(saved, shown_invite_toast(saved, reply_limited = false, asks_to_compare = true))
    }

    @Test
    fun accepted_reply_saves_sends_and_remembers() = runTest {
        val backend = fake_invite_backend()
        val sent = ArrayList<invite_reply_request>()
        val remembered = ArrayList<String>()
        val outcome = run_invite_respond(request(attendee_response.accepted), invite_store(backend, own), {
            sent.add(it)
            true
        }, { remembered.add(it) })
        assertEquals(invite_toast_kind.reply_sent, outcome.toast)
        assertFalse(outcome.roll_back)
        assertEquals(listOf(attendee_response.accepted), remembered)
        assertEquals(1, sent.size)
        assertEquals(boss, sent[0].organizer.email)
        assertEquals(self, sent[0].attendee.email)
        val ics = build_itip_reply(
            sent[0].event,
            sent[0].organizer,
            sent[0].attendee,
            sent[0].response,
            sent[0].sequence,
            "2026-12-08T09:30:05.123Z",
        ) ?: ""
        assertTrue(ics.contains("METHOD:REPLY"))
        assertTrue(ics.contains("PARTSTAT=ACCEPTED:mailto:$self"))
        val saved = backend.stored.values.single()
        assertEquals(attendee_response.accepted, saved.blob.attendees.first { same_address(it.email, self) }.response)
    }

    @Test
    fun failed_send_removes_a_newly_created_event() = runTest {
        val backend = fake_invite_backend()
        val remembered = ArrayList<String>()
        val outcome = run_invite_respond(request(attendee_response.accepted), invite_store(backend, own), { false }, { remembered.add(it) })
        assertEquals(invite_toast_kind.reply_send_failed, outcome.toast)
        assertTrue(outcome.roll_back)
        assertTrue(backend.stored.isEmpty())
        assertEquals(1, backend.deleted.size)
        assertTrue(remembered.isEmpty())
    }

    @Test
    fun throwing_send_restores_the_previous_answer_on_an_existing_event() = runTest {
        val existing = invite_test_data.stored(self_response = attendee_response.tentative)
        val backend = fake_invite_backend(listOf(existing))
        val outcome = run_invite_respond(
            request(attendee_response.declined, event = existing, previous = attendee_response.tentative),
            invite_store(backend, own),
            { throw IllegalStateException("offline") },
            { },
        )
        assertTrue(outcome.roll_back)
        assertEquals(invite_toast_kind.reply_send_failed, outcome.toast)
        val after = backend.stored.getValue("evt-1").blob.attendees.first { same_address(it.email, self) }
        assertEquals(attendee_response.tentative, after.response)
    }

    @Test
    fun refused_send_keeps_the_reason() = runTest {
        val refusal = IllegalStateException("refused")

        val created = run_invite_respond(
            request(attendee_response.accepted),
            invite_store(fake_invite_backend(), own),
            { throw refusal },
            { },
        )
        val without_calendar = run_invite_respond(
            request(attendee_response.accepted, calendar_ok = false),
            null,
            { throw refusal },
            { },
        )

        assertEquals(refusal, created.failure)
        assertEquals(refusal, without_calendar.failure)
    }

    @Test
    fun reply_failure_text_names_the_reason() {
        val context = io.mockk.mockk<android.content.Context>(relaxed = true)
        io.mockk.every {
            context.getString(org.astermail.android.R.string.post_quantum_unavailable_message, boss)
        } returns "$boss has no keys"

        assertEquals(
            "Encryption is required",
            invite_reply_failure_text(
                context,
                org.astermail.android.mail.EncryptionRequiredException("Encryption is required"),
                "Not sent.",
            ),
        )
        assertEquals(
            "Not sent. $boss has no keys",
            invite_reply_failure_text(
                context,
                org.astermail.android.mail.ratchet.PostQuantumUnavailableException(listOf(boss)),
                "Not sent.",
            ),
        )
        assertEquals("Not sent.", invite_reply_failure_text(context, IllegalStateException("internal"), "Not sent."))
    }

    @Test
    fun blocked_identity_never_sends() = runTest {
        val backend = fake_invite_backend()
        var calls = 0
        val outcome = run_invite_respond(request(attendee_response.accepted, blocked = true), invite_store(backend, own), {
            calls++
            true
        }, { })
        assertEquals(0, calls)
        assertEquals(invite_toast_kind.reply_address_unavailable, outcome.toast)
        assertTrue(backend.stored.isEmpty())
    }

    @Test
    fun calendar_save_failure_still_sends_and_notes_it() = runTest {
        val backend = fake_invite_backend().apply { fail_create = true }
        var calls = 0
        val outcome = run_invite_respond(request(attendee_response.accepted), invite_store(backend, own), {
            calls++
            true
        }, { })
        assertEquals(1, calls)
        assertEquals(invite_toast_kind.calendar_failed, outcome.toast)
        assertTrue(outcome.calendar_note)
    }

    @Test
    fun add_without_answer_saves_only() = runTest {
        val backend = fake_invite_backend()
        var calls = 0
        val outcome = run_invite_respond(request(null), invite_store(backend, own), {
            calls++
            true
        }, { })
        assertEquals(0, calls)
        assertEquals(invite_toast_kind.added, outcome.toast)
        assertEquals(1, backend.stored.size)
    }

    @Test
    fun organizer_applies_a_current_guest_reply() = runTest {
        val existing = invite_test_data.stored(organizer = self, guest = "guest@example.net")
        val backend = fake_invite_backend(listOf(existing))
        val store = invite_store(backend, own)
        val reply = parse_itip_message(
            invite_test_data.request_ics(organizer = self, method = itip_method.reply, attendee = "guest@example.net")
                .replace("PARTSTAT=NEEDS-ACTION", "PARTSTAT=ACCEPTED"),
        ) ?: error("parse")
        val updated = store.apply_reply(reply, existing, "guest@example.net", self, "2026-12-08T09:00:00.000Z")
        val guest = updated?.blob?.attendees?.first { it.email == "guest@example.net" }
        assertEquals(attendee_response.accepted, guest?.response)
        assertEquals("2026-12-08T09:00:00.000Z", guest?.responded_at)
        val ignored = store.apply_reply(reply, existing, "mallory@evil.test", self, "2026-12-08T09:00:00.000Z")
        assertEquals(existing, ignored)
    }

    @Test
    fun cancel_from_the_organizer_marks_the_event_cancelled() = runTest {
        val existing = invite_test_data.stored()
        val backend = fake_invite_backend(listOf(existing))
        val store = invite_store(backend, own)
        val cancel = invite_test_data.message(method = itip_method.cancel)
        assertEquals(event_status.cancelled, store.apply_cancel(cancel, existing, boss)?.blob?.status)
        assertNull(store.apply_cancel(cancel, existing, "mallory@evil.test"))
    }
}
