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

package org.astermail.android.mail.safety

import kotlinx.coroutines.runBlocking
import org.astermail.android.mail.ratchet.IdentityProofStatus
import org.astermail.android.mail.HostedRecipientDirectory
import org.astermail.android.ui.safety.safety_number_notice_target
import org.astermail.android.ui.safety.safety_number_row_visible
import org.astermail.android.ui.safety.safety_number_target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyNumberEngineTest {

    private val contact = "bob@astermail.org"
    private val own_fp = "11".repeat(20)
    private val bob_fp = "33".repeat(20)
    private val bob_new_fp = "44".repeat(20)

    private class FakeSource : SafetyNumberSource {
        var pin: SafetyNumberContactPin = SafetyNumberContactPin.Absent
        var record_read_fails = false
        val records = mutableMapOf<String, SafetyNumberRecord>()
        var own: String? = null
        var cached_own: String? = null
        var published: SafetyNumberPublishedKey? = null
        val fingerprints = mutableMapOf<String, String>()
        var pin_calls = 0
        var status = IdentityProofStatus.CONFIRMED

        override fun contact_pin(email: String): SafetyNumberContactPin = pin

        override suspend fun pin_contact_key_if_absent(email: String, fingerprint: String): Boolean {
            pin_calls++
            if (pin is SafetyNumberContactPin.Absent) pin = SafetyNumberContactPin.Found(fingerprint)
            return true
        }

        override fun read_record(email: String): SafetyNumberRecordRead = when {
            record_read_fails -> SafetyNumberRecordRead.Unreadable
            else -> records[email]?.let { SafetyNumberRecordRead.Found(it) } ?: SafetyNumberRecordRead.Absent
        }

        override suspend fun write_record(email: String, record: SafetyNumberRecord): Boolean {
            records[email] = record
            return true
        }

        override suspend fun delete_record(email: String): Boolean {
            records.remove(email)
            record_read_fails = false
            marked = false
            return true
        }

        var marked = false
        override fun requires_comparison(email: String): Boolean {
            if (!marked) return false
            if (record_read_fails) return true
            val record = records[email] ?: return false
            val pinned = (pin as? SafetyNumberContactPin.Found)?.fingerprint
            return pinned != record.contact_fingerprint || status != IdentityProofStatus.CONFIRMED
        }

        override suspend fun own_fingerprint(): String? = own
        override fun cached_own_fingerprint(): String? = cached_own
        override suspend fun published_key(email: String): SafetyNumberPublishedKey? = published
        override fun fingerprint_of(armored_public_key: String): String? = fingerprints[armored_public_key]
        override fun identity_status(email: String, owner_fingerprint: String): IdentityProofStatus = status
        override suspend fun confirm_identity(
            email: String,
            owner_fingerprint: String,
            user_confirmed: Boolean,
        ): IdentityProofStatus = status
        var pending_change = false
        override fun has_pending_change(email: String): Boolean = pending_change
        override fun now(): Long = 1000L
    }

    private fun ready_source(): FakeSource = FakeSource().apply {
        own = own_fp
        cached_own = own_fp
        published = SafetyNumberPublishedKey("bob_key", internal = true)
        fingerprints["bob_key"] = bob_fp
    }

    @Test
    fun starts_unverified_and_pins_only_on_verify() = runBlocking {
        val source = ready_source()
        val engine = SafetyNumberEngine(source)
        assertEquals(SafetyNumberState.UNVERIFIED, engine.read_state(contact))
        val view = engine.load(contact)
        assertNotNull(view)
        assertEquals(SafetyNumberState.UNVERIFIED, view!!.state)
        assertEquals(bob_fp, view.contact_fingerprint)
        assertEquals("bob_key", view.unpinned_key)
        assertEquals(0, source.pin_calls)
        assertTrue(engine.mark_verified(view))
        assertEquals(1, source.pin_calls)
        assertEquals(SafetyNumberContactPin.Found(bob_fp), source.pin)
        assertEquals(SafetyNumberState.VERIFIED, engine.read_state(contact))
        assertEquals(SafetyNumberState.VERIFIED, engine.load(contact)!!.state)
    }

    @Test
    fun number_uses_own_and_contact_fingerprints() = runBlocking {
        val view = SafetyNumberEngine(ready_source()).load(contact)!!
        assertEquals(
            SafetyNumber.compute(
                SafetyNumber.hex_fingerprint_bytes(own_fp)!!,
                SafetyNumber.hex_fingerprint_bytes(bob_fp)!!,
            ),
            view.groups,
        )
    }

    @Test
    fun pinned_key_wins_over_served_key() = runBlocking {
        val source = ready_source()
        source.pin = SafetyNumberContactPin.Found(bob_new_fp)
        val view = SafetyNumberEngine(source).load(contact)!!
        assertEquals(bob_new_fp, view.contact_fingerprint)
        assertNull(view.unpinned_key)
    }

    @Test
    fun stays_verified_through_sign_ins() = runBlocking {
        val source = ready_source()
        source.pin = SafetyNumberContactPin.Found(bob_fp)
        val engine = SafetyNumberEngine(source)
        assertTrue(engine.mark_verified(engine.load(contact)!!))
        source.cached_own = null
        assertEquals(SafetyNumberState.VERIFIED, engine.read_state(contact))
        source.cached_own = own_fp.lowercase()
        assertEquals(SafetyNumberState.VERIFIED, engine.read_state(contact))
        assertEquals(SafetyNumberState.VERIFIED, engine.load(contact.uppercase())!!.state)
    }

    @Test
    fun changed_only_for_verified_contact_whose_pin_changed() = runBlocking {
        val source = ready_source()
        source.pin = SafetyNumberContactPin.Found(bob_fp)
        val engine = SafetyNumberEngine(source)
        assertTrue(engine.mark_verified(engine.load(contact)!!))
        source.pin = SafetyNumberContactPin.Found(bob_new_fp)
        assertEquals(SafetyNumberState.CHANGED, engine.read_state(contact))
        assertEquals(SafetyNumberState.CHANGED, engine.load(contact)!!.state)
    }

    @Test
    fun blocked_key_change_is_not_shown_as_verified() = runBlocking {
        val source = ready_source()
        source.pin = SafetyNumberContactPin.Found(bob_fp)
        val engine = SafetyNumberEngine(source)
        val view = engine.load(contact)!!
        assertTrue(engine.mark_verified(view))
        source.pending_change = true
        assertEquals(SafetyNumberState.CHANGED, engine.read_state(contact))
        assertEquals(SafetyNumberState.CHANGED, engine.load(contact)!!.state)
        assertFalse(engine.mark_verified(view))
    }

    @Test
    fun changed_when_own_key_changed() = runBlocking {
        val source = ready_source()
        source.pin = SafetyNumberContactPin.Found(bob_fp)
        val engine = SafetyNumberEngine(source)
        assertTrue(engine.mark_verified(engine.load(contact)!!))
        source.cached_own = "22".repeat(20)
        assertEquals(SafetyNumberState.CHANGED, engine.read_state(contact))
    }

    @Test
    fun never_warns_unverified_contact() = runBlocking {
        val source = ready_source()
        source.pin = SafetyNumberContactPin.Found(bob_new_fp)
        val engine = SafetyNumberEngine(source)
        assertEquals(SafetyNumberState.UNVERIFIED, engine.read_state(contact))
        assertEquals(SafetyNumberState.UNVERIFIED, engine.load(contact)!!.state)
    }

    @Test
    fun unreadable_pin_hides_state() = runBlocking {
        val source = ready_source()
        source.records[contact] = SafetyNumberRecord(own_fp, bob_fp, 1L)
        source.pin = SafetyNumberContactPin.Unreadable
        val engine = SafetyNumberEngine(source)
        assertNull(engine.read_state(contact))
        assertNull(engine.load(contact))
    }

    @Test
    fun unreadable_record_hides_state() = runBlocking {
        val source = ready_source()
        source.record_read_fails = true
        val engine = SafetyNumberEngine(source)
        assertNull(engine.read_state(contact))
        assertNull(engine.load(contact))
    }

    @Test
    fun own_key_not_held_hides_number() = runBlocking {
        val source = ready_source()
        source.own = null
        assertNull(SafetyNumberEngine(source).load(contact))
    }

    @Test
    fun external_contact_has_no_number() = runBlocking {
        val source = ready_source()
        source.published = SafetyNumberPublishedKey("bob_key", internal = false)
        assertNull(SafetyNumberEngine(source).load(contact))
    }

    @Test
    fun errors_never_show_changed() = runBlocking {
        val base = ready_source()
        val source = object : SafetyNumberSource by base {
            override fun contact_pin(email: String): SafetyNumberContactPin = throw IllegalStateException()
            override suspend fun published_key(email: String): SafetyNumberPublishedKey? =
                throw IllegalStateException()
            override fun read_record(email: String): SafetyNumberRecordRead =
                SafetyNumberRecordRead.Found(SafetyNumberRecord("AA", "BB", 1L))
        }
        val engine = SafetyNumberEngine(source)
        assertNull(engine.read_state(contact))
        assertNull(engine.load(contact))
    }

    @Test
    fun refuses_verify_when_pin_changed_while_open() = runBlocking {
        val source = ready_source()
        source.pin = SafetyNumberContactPin.Found(bob_fp)
        val engine = SafetyNumberEngine(source)
        val view = engine.load(contact)!!
        source.pin = SafetyNumberContactPin.Found(bob_new_fp)
        assertFalse(engine.mark_verified(view))
        assertTrue(source.records.isEmpty())
    }

    @Test
    fun refuses_verify_when_another_key_was_pinned_while_open() = runBlocking {
        val source = ready_source()
        val engine = SafetyNumberEngine(source)
        val view = engine.load(contact)!!
        source.pin = SafetyNumberContactPin.Found(bob_new_fp)
        assertFalse(engine.mark_verified(view))
        assertTrue(source.records.isEmpty())
        assertEquals(SafetyNumberContactPin.Found(bob_new_fp), source.pin)
    }

    @Test
    fun refuses_verify_when_own_key_changed_while_open() = runBlocking {
        val source = ready_source()
        source.pin = SafetyNumberContactPin.Found(bob_fp)
        val engine = SafetyNumberEngine(source)
        val view = engine.load(contact)!!
        source.own = "22".repeat(20)
        assertFalse(engine.mark_verified(view))
        assertTrue(source.records.isEmpty())
    }

    @Test
    fun comparison_reports_why_it_was_not_saved() = runBlocking {
        val source = ready_source()
        source.pin = SafetyNumberContactPin.Found(bob_fp)
        val engine = SafetyNumberEngine(source)
        val view = engine.load(contact)!!

        source.status = IdentityProofStatus.UNSIGNED
        assertEquals(SafetyNumberComparison.UNCONFIRMABLE, engine.compare(view))
        source.status = IdentityProofStatus.UNPUBLISHED
        assertEquals(SafetyNumberComparison.UNCONFIRMABLE, engine.compare(view))
        source.status = IdentityProofStatus.UNKNOWN
        assertEquals(SafetyNumberComparison.FAILED, engine.compare(view))
        assertTrue(source.records.isEmpty())

        source.status = IdentityProofStatus.CONFIRMED
        assertEquals(SafetyNumberComparison.SAVED, engine.compare(view))
    }

    private class HeldCase(
        val name: String,
        val actions: List<SafetyNumberAction>,
        val hold: SafetyNumberHold,
        val change: FakeSource.() -> Unit,
    )

    private val compare_or_remove = listOf(SafetyNumberAction.COMPARE, SafetyNumberAction.REMOVE)
    private val remove_only = listOf(SafetyNumberAction.REMOVE)
    private val send_again = listOf(SafetyNumberAction.SEND_AGAIN)

    private fun held_cases() = listOf(
        HeldCase("account key changed", compare_or_remove, SafetyNumberHold.COMPARE) {
            pin = SafetyNumberContactPin.Found(bob_new_fp)
        },
        HeldCase("account key not saved", compare_or_remove, SafetyNumberHold.COMPARE) {
            pin = SafetyNumberContactPin.Absent
            fingerprints["bob_key"] = bob_new_fp
        },
        HeldCase("address key without a signature", remove_only, SafetyNumberHold.REMOVE) {
            status = IdentityProofStatus.UNSIGNED
        },
        HeldCase("no published keys", remove_only, SafetyNumberHold.REMOVE) {
            status = IdentityProofStatus.UNPUBLISHED
        },
        HeldCase("address key signed by the earlier account key", compare_or_remove, SafetyNumberHold.COMPARE) {
            status = IdentityProofStatus.UNKNOWN
        },
        HeldCase("account key lookup fails", remove_only, SafetyNumberHold.COMPARE) {
            published = null
            status = IdentityProofStatus.UNKNOWN
        },
        HeldCase("own key unavailable", remove_only, SafetyNumberHold.COMPARE) {
            own = null
            cached_own = null
            status = IdentityProofStatus.UNKNOWN
        },
        HeldCase("saved account key unreadable", remove_only, SafetyNumberHold.COMPARE) {
            pin = SafetyNumberContactPin.Unreadable
        },
        HeldCase("saved comparison unreadable", remove_only, SafetyNumberHold.COMPARE) {
            record_read_fails = true
        },
        HeldCase("compared from the contact page", send_again, SafetyNumberHold.NONE) {
            marked = false
        },
        HeldCase("key published again with a signature", send_again, SafetyNumberHold.NONE) {
            status = IdentityProofStatus.CONFIRMED
        },
        HeldCase("verification already removed", send_again, SafetyNumberHold.NONE) {
            records.clear()
        },
    )

    @Test
    fun every_held_contact_has_a_way_to_send() = runBlocking {
        for (case in held_cases()) {
            val source = ready_source()
            source.pin = SafetyNumberContactPin.Found(bob_fp)
            source.records[contact] = SafetyNumberRecord(own_fp, bob_fp, 1L)
            source.marked = true
            case.change(source)
            val engine = SafetyNumberEngine(source)
            val view = engine.load(contact)
            val actions = safety_number_actions(view, engine.is_held(contact), can_remove = false, from_send = true)

            assertEquals(case.name, case.actions, actions)
            assertEquals(case.name, case.hold, engine.check_hold(contact))
            if (SafetyNumberAction.REMOVE in actions) assertTrue(case.name, engine.clear(contact))
            assertFalse(case.name, engine.is_held(contact))
            assertEquals(
                case.name,
                send_again,
                safety_number_actions(engine.load(contact), engine.is_held(contact), can_remove = false, from_send = true),
            )
        }
    }

    @Test
    fun comparing_a_changed_account_key_ends_the_wait() = runBlocking {
        val source = ready_source()
        source.pin = SafetyNumberContactPin.Found(bob_new_fp)
        source.records[contact] = SafetyNumberRecord(own_fp, bob_fp, 1L)
        source.marked = true
        val engine = SafetyNumberEngine(source)

        assertEquals(SafetyNumberComparison.SAVED, engine.compare(engine.load(contact)!!))
        assertFalse(engine.is_held(contact))
    }

    @Test
    fun a_contact_page_without_a_wait_is_unchanged() {
        val view = SafetyNumberView(contact, emptyList(), SafetyNumberState.UNVERIFIED, own_fp, bob_fp, null)
        fun actions(next: SafetyNumberView?, can_remove: Boolean = false) =
            safety_number_actions(next, is_held = false, can_remove = can_remove, from_send = false)

        assertEquals(listOf(SafetyNumberAction.COMPARE), actions(view))
        assertEquals(remove_only, actions(view.copy(state = SafetyNumberState.VERIFIED)))
        assertEquals(listOf(SafetyNumberAction.COMPARE), actions(view.copy(state = SafetyNumberState.CHANGED)))
        assertEquals(compare_or_remove, actions(view.copy(state = SafetyNumberState.CHANGED), can_remove = true))
        assertEquals(emptyList<SafetyNumberAction>(), actions(null))
    }

    @Test
    fun unreadable_record_is_reported() {
        val source = ready_source()
        val engine = SafetyNumberEngine(source)
        assertFalse(engine.is_record_unreadable(contact))
        source.record_read_fails = true
        assertTrue(engine.is_record_unreadable(contact))
    }

    @Test
    fun clear_removes_verification_and_keeps_pin() = runBlocking {
        val source = ready_source()
        source.pin = SafetyNumberContactPin.Found(bob_fp)
        val engine = SafetyNumberEngine(source)
        assertTrue(engine.mark_verified(engine.load(contact)!!))
        assertTrue(engine.clear(contact))
        assertEquals(SafetyNumberState.UNVERIFIED, engine.read_state(contact))
        assertEquals(SafetyNumberContactPin.Found(bob_fp), source.pin)
    }

    @Test
    fun invalid_email_has_no_state() = runBlocking {
        val engine = SafetyNumberEngine(ready_source())
        assertNull(engine.read_state("not-an-email"))
        assertNull(engine.load(" "))
    }

    @Test
    fun control_padded_address_is_a_separate_contact() = runBlocking {
        assertEquals("\u001cbob@astermail.org", SafetyNumberEngine.normalize_email("\u001cBob@astermail.org"))
        assertEquals("bob@astermail.org", SafetyNumberEngine.normalize_email("\u0085Bob@astermail.org "))
        val source = ready_source()
        source.pin = SafetyNumberContactPin.Found(bob_fp)
        val engine = SafetyNumberEngine(source)
        assertTrue(engine.mark_verified(engine.load(contact)!!))
        assertEquals(SafetyNumberState.VERIFIED, engine.read_state("\u0085bob@astermail.org"))
        assertEquals(SafetyNumberState.UNVERIFIED, engine.read_state("\u001cbob@astermail.org"))
    }

    @Test
    fun safety_number_target_trims_like_lookups() {
        assertEquals("\u001cbob@astermail.org", safety_number_target(listOf("\u001cbob@astermail.org")))
        assertNull(safety_number_target(listOf("bob@astermail.org\u001c")))
        assertEquals("bob@astermail.org", safety_number_target(listOf("\u0085bob@astermail.org")))
    }

    private fun with_directory(block: () -> Unit) {
        HostedRecipientDirectory.clear()
        try {
            block()
        } finally {
            HostedRecipientDirectory.clear()
        }
    }

    @Test
    fun safety_number_target_covers_custom_domain_contacts() = with_directory {
        val hosted = "lucas@example-domain.de"
        val unknown = "someone@unseen-domain.de"
        HostedRecipientDirectory.record(hosted, internal = true)
        assertEquals(hosted, safety_number_target(listOf(hosted)))
        assertEquals(contact, safety_number_target(listOf(hosted, contact)))
        assertEquals(hosted, safety_number_target(listOf(unknown, hosted)))
        assertEquals(unknown, safety_number_target(listOf(unknown)))
    }

    @Test
    fun safety_number_target_skips_outside_contacts() = with_directory {
        HostedRecipientDirectory.record("friend@outside.example", internal = false)
        assertNull(safety_number_target(listOf("friend@outside.example")))
        assertNull(safety_number_notice_target("friend@outside.example"))
    }

    @Test
    fun safety_number_notice_covers_custom_domain_contacts() = with_directory {
        assertEquals("lucas@example-domain.de", safety_number_notice_target(" lucas@example-domain.de "))
        HostedRecipientDirectory.record("lucas@example-domain.de", internal = true)
        assertEquals("lucas@example-domain.de", safety_number_notice_target("lucas@example-domain.de"))
        assertEquals(contact, safety_number_notice_target(contact))
        assertNull(safety_number_notice_target(null))
        assertNull(safety_number_notice_target(" "))
    }

    @Test
    fun safety_number_row_shows_for_aster_contacts_and_recorded_states() = with_directory {
        assertTrue(safety_number_row_visible(contact, SafetyNumberState.UNVERIFIED))
        assertFalse(safety_number_row_visible("lucas@example-domain.de", SafetyNumberState.UNVERIFIED))
        assertTrue(safety_number_row_visible("lucas@example-domain.de", SafetyNumberState.CHANGED))
        HostedRecipientDirectory.record("lucas@example-domain.de", internal = true)
        assertTrue(safety_number_row_visible("lucas@example-domain.de", SafetyNumberState.UNVERIFIED))
    }
}
