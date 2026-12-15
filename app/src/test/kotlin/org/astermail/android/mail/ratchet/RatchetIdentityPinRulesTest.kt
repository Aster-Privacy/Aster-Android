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
package org.astermail.android.mail.ratchet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RatchetIdentityPinRulesTest {

    @Test
    fun first_sighting_pins_when_nothing_is_stored() {
        assertEquals(IdentityPinDecision.PIN_FIRST, RatchetIdentityPinRules.decide(null, "fp-a"))
        assertEquals(IdentityPinDecision.PIN_FIRST, RatchetIdentityPinRules.decide("", "fp-a"))
        assertEquals(IdentityPinDecision.PIN_FIRST, RatchetIdentityPinRules.decide("   ", "fp-a"))
    }

    @Test
    fun matching_fingerprint_keeps_the_pin() {
        assertEquals(IdentityPinDecision.KEEP, RatchetIdentityPinRules.decide("fp-a", "fp-a"))
        assertEquals(IdentityPinDecision.KEEP, RatchetIdentityPinRules.decide("fp-a", "fp-a"))
    }

    @Test
    fun unconfirmed_drift_never_overwrites_the_pin() {
        assertEquals(IdentityPinDecision.FLAG_DRIFT, RatchetIdentityPinRules.decide("fp-a", "fp-b"))
    }

    @Test
    fun no_decision_overwrites_an_existing_pin() {
        assertFalse(IdentityPinDecision.values().any { it.name == "REPLACE" })
        assertEquals(IdentityPinDecision.FLAG_DRIFT, RatchetIdentityPinRules.decide("fp-a", "fp-b"))
    }

    @Test
    fun chained_decrypt_never_records_the_envelope_identity() {
        assertFalse(RatchetIdentityPinRules.records_identity(IdentitySighting.CHAINED, bootstrap_already_accepted = false))
        assertFalse(RatchetIdentityPinRules.records_identity(IdentitySighting.CHAINED, bootstrap_already_accepted = true))
    }

    @Test
    fun bootstrap_records_the_identity_only_the_first_time() {
        assertTrue(RatchetIdentityPinRules.records_identity(IdentitySighting.BOOTSTRAP, bootstrap_already_accepted = false))
        assertFalse(RatchetIdentityPinRules.records_identity(IdentitySighting.BOOTSTRAP, bootstrap_already_accepted = true))
    }

    @Test
    fun recovery_lane_never_records_the_identity() {
        assertFalse(RatchetIdentityPinRules.records_identity(IdentitySighting.RECOVERY_LANE, bootstrap_already_accepted = false))
        assertFalse(RatchetIdentityPinRules.records_identity(IdentitySighting.RECOVERY_LANE, bootstrap_already_accepted = true))
    }

    @Test
    fun unconsumed_pq_prekey_is_accepted() {
        assertTrue(RatchetIdentityPinRules.pq_prekey_accepts(null, "eph-1"))
        assertTrue(RatchetIdentityPinRules.pq_prekey_accepts("", "eph-1"))
    }

    @Test
    fun pq_prekey_accepts_only_the_ephemeral_key_that_consumed_it() {
        assertTrue(RatchetIdentityPinRules.pq_prekey_accepts("eph-1", "eph-1"))
        assertFalse(RatchetIdentityPinRules.pq_prekey_accepts("eph-1", "eph-2"))
    }

    @Test
    fun scoped_key_falls_back_to_legacy_key_without_an_account() {
        assertEquals("pin_conv", RatchetIdentityPinRules.scoped_key(null, "pin_conv"))
        assertEquals("pin_conv", RatchetIdentityPinRules.scoped_key("", "pin_conv"))
        assertEquals("pin_conv", RatchetIdentityPinRules.scoped_key("  ", "pin_conv"))
    }

    @Test
    fun scoped_key_isolates_accounts() {
        val a = RatchetIdentityPinRules.scoped_key("user-a", "pin_conv")
        val b = RatchetIdentityPinRules.scoped_key("user-b", "pin_conv")
        assertEquals("acct/user-a/pin_conv", a)
        assertTrue(a != b)
        assertTrue(RatchetIdentityPinRules.belongs_to_account(a, "user-a"))
        assertFalse(RatchetIdentityPinRules.belongs_to_account(a, "user-b"))
        assertFalse(RatchetIdentityPinRules.belongs_to_account("pin_conv", "user-a"))
        assertFalse(RatchetIdentityPinRules.belongs_to_account(a, ""))
    }

    @Test
    fun account_prefix_does_not_match_a_longer_account_id() {
        val key = RatchetIdentityPinRules.scoped_key("user-ab", "pin_conv")
        assertFalse(RatchetIdentityPinRules.belongs_to_account(key, "user-a"))
    }

    @Test
    fun `owner key is pinned on the first verified bundle`() {
        assertEquals(
            OwnerKeyDecision.PIN_FIRST,
            RatchetIdentityPinRules.decide_owner_key(null, "AA", PrekeyBindingResult.VERIFIED),
        )
        assertEquals(
            OwnerKeyDecision.ACCEPT,
            RatchetIdentityPinRules.decide_owner_key(null, "AA", PrekeyBindingResult.UNSIGNED_LEGACY),
        )
        assertEquals(
            OwnerKeyDecision.ACCEPT,
            RatchetIdentityPinRules.decide_owner_key(null, null, PrekeyBindingResult.UNVERIFIABLE),
        )
    }

    @Test
    fun `pinned owner key only accepts a verified bundle from the same key`() {
        assertEquals(
            OwnerKeyDecision.ACCEPT,
            RatchetIdentityPinRules.decide_owner_key("AA", "aa", PrekeyBindingResult.VERIFIED),
        )
        assertEquals(
            OwnerKeyDecision.UNTRUSTED,
            RatchetIdentityPinRules.decide_owner_key("AA", "BB", PrekeyBindingResult.VERIFIED),
        )
        assertEquals(
            OwnerKeyDecision.UNTRUSTED,
            RatchetIdentityPinRules.decide_owner_key("AA", "AA", PrekeyBindingResult.UNSIGNED_LEGACY),
        )
        assertEquals(
            OwnerKeyDecision.UNTRUSTED,
            RatchetIdentityPinRules.decide_owner_key("AA", "AA", PrekeyBindingResult.UNVERIFIABLE),
        )
        assertEquals(
            OwnerKeyDecision.UNAVAILABLE,
            RatchetIdentityPinRules.decide_owner_key("AA", null, PrekeyBindingResult.UNVERIFIABLE),
        )
    }

    @Test
    fun `tampered bundle is untrusted with or without a pin`() {
        assertEquals(
            OwnerKeyDecision.UNTRUSTED,
            RatchetIdentityPinRules.decide_owner_key(null, "AA", PrekeyBindingResult.INVALID),
        )
        assertEquals(
            OwnerKeyDecision.UNTRUSTED,
            RatchetIdentityPinRules.decide_owner_key("AA", "AA", PrekeyBindingResult.INVALID),
        )
    }

    @Test
    fun `a sender key in the stored history is known`() {
        assertEquals(
            SenderIdentityContinuity.KNOWN,
            RatchetIdentityPinRules.continuity(listOf("fp-a", "fp-b"), null, "fp-b"),
        )
    }

    @Test
    fun `a sender key matching the pin is known`() {
        assertEquals(
            SenderIdentityContinuity.KNOWN,
            RatchetIdentityPinRules.continuity(emptyList(), "fp-a", "fp-a"),
        )
    }

    @Test
    fun `a sender key outside the history and pin is changed`() {
        assertEquals(
            SenderIdentityContinuity.CHANGED,
            RatchetIdentityPinRules.continuity(listOf("fp-a"), null, "fp-c"),
        )
        assertEquals(
            SenderIdentityContinuity.CHANGED,
            RatchetIdentityPinRules.continuity(emptyList(), "fp-a", "fp-c"),
        )
    }

    @Test
    fun `a new conversation from a remembered address with another key is changed`() {
        assertEquals(
            SenderIdentityContinuity.CHANGED,
            RatchetIdentityPinRules.stored_continuity(listOf("fp-a"), null, true, "fp-c"),
        )
        assertEquals(
            SenderIdentityContinuity.KNOWN,
            RatchetIdentityPinRules.stored_continuity(listOf("fp-a"), null, true, "fp-a"),
        )
    }

    @Test
    fun `a sender with no history and no pin is new`() {
        assertEquals(SenderIdentityContinuity.NEW, RatchetIdentityPinRules.continuity(emptyList(), null, "fp-a"))
        assertEquals(SenderIdentityContinuity.NEW, RatchetIdentityPinRules.continuity(emptyList(), "", "fp-a"))
        assertEquals(SenderIdentityContinuity.NEW, RatchetIdentityPinRules.continuity(listOf("fp-a"), "fp-a", null))
    }

    @Test
    fun `remembered fingerprints are deduplicated and bounded`() {
        assertEquals(
            listOf("fp-b", "fp-a"),
            RatchetIdentityPinRules.remember_fingerprint(listOf("fp-a", "fp-b"), "fp-a", 16),
        )
        assertEquals(
            listOf("fp-b", "fp-c"),
            RatchetIdentityPinRules.remember_fingerprint(listOf("fp-a", "fp-b"), "fp-c", 2),
        )
    }

    @Test
    fun outgoing_outcome_consults_the_contact_history_without_a_conversation_pin() {
        assertEquals(
            IdentityPinOutcome.CHANGED,
            RatchetIdentityPinRules.outgoing_outcome(listOf("fp-a"), null, "fp-b"),
        )
        assertEquals(
            IdentityPinOutcome.FIRST_CONTACT,
            RatchetIdentityPinRules.outgoing_outcome(listOf("fp-a"), null, "fp-a"),
        )
        assertEquals(
            IdentityPinOutcome.FIRST_CONTACT,
            RatchetIdentityPinRules.outgoing_outcome(emptyList(), null, "fp-a"),
        )
        assertEquals(
            IdentityPinOutcome.CHANGED,
            RatchetIdentityPinRules.outgoing_outcome(null, null, "fp-a"),
        )
        assertEquals(
            IdentityPinOutcome.UNCHANGED,
            RatchetIdentityPinRules.outgoing_outcome(listOf("fp-x"), "fp-a", "fp-a"),
        )
        assertEquals(
            IdentityPinOutcome.CHANGED,
            RatchetIdentityPinRules.outgoing_outcome(listOf("fp-a"), "fp-b", "fp-a"),
        )
    }

    @Test
    fun older_bundle_with_new_keys_is_rolled_back() {
        val hour = RatchetIdentityPinRules.signed_at_skew_ms
        val now = 100L * hour
        val stored = 50L * hour
        assertTrue(RatchetIdentityPinRules.is_rolled_back_bundle("d1", stored, "d2", stored - 2 * hour, now))
        assertFalse(RatchetIdentityPinRules.is_rolled_back_bundle("d1", stored, "d2", stored - hour / 2, now))
        assertFalse(RatchetIdentityPinRules.is_rolled_back_bundle("d1", stored, "d2", stored + hour, now))
        assertFalse(RatchetIdentityPinRules.is_rolled_back_bundle("d1", stored, "d1", stored - 2 * hour, now))
    }

    @Test
    fun first_bundle_is_never_rolled_back() {
        assertFalse(RatchetIdentityPinRules.is_rolled_back_bundle(null, null, "d2", 0L, 1_000L))
        assertFalse(RatchetIdentityPinRules.is_rolled_back_bundle("", 10L, "d2", 0L, 1_000L))
        assertFalse(RatchetIdentityPinRules.is_rolled_back_bundle("d1", null, "d2", 0L, 1_000L))
    }

    @Test
    fun future_stored_time_is_capped_at_now() {
        val hour = RatchetIdentityPinRules.signed_at_skew_ms
        val now = 10L * hour
        assertFalse(RatchetIdentityPinRules.is_rolled_back_bundle("d1", 1000L * hour, "d2", now - hour / 2, now))
        assertTrue(RatchetIdentityPinRules.is_rolled_back_bundle("d1", 1000L * hour, "d2", now - 2 * hour, now))
    }

    @Test
    fun one_time_prekey_serves_only_its_first_handshake() {
        assertTrue(RatchetIdentityPinRules.ec_prekey_accepts(null, "eph-a"))
        assertTrue(RatchetIdentityPinRules.ec_prekey_accepts("", "eph-a"))
        assertTrue(RatchetIdentityPinRules.ec_prekey_accepts("eph-a", "eph-a"))
        assertFalse(RatchetIdentityPinRules.ec_prekey_accepts("eph-a", "eph-b"))
    }

    @Test
    fun retired_keys_exclude_the_pin_and_keep_the_newest() {
        val many = (1..80).map { "fp-$it" }
        val retired = RatchetIdentityPinRules.retire_fingerprints(many, "fp-80", listOf("fp-81", null))
        assertEquals(64, RatchetIdentityPinRules.max_retired_identities)
        assertEquals(64, retired.size)
        assertFalse("fp-80" in retired)
        assertEquals("fp-17", retired.first())
        assertEquals("fp-81", retired.last())
        assertEquals(
            listOf("fp-a"),
            RatchetIdentityPinRules.retire_fingerprints(emptyList(), "fp-b", listOf("fp-a", "fp-b")),
        )
    }

    @Test
    fun confirmed_pins_count_as_history() {
        assertTrue(RatchetIdentityPinRules.has_identity_history(false, true, emptyList()))
        assertTrue(RatchetIdentityPinRules.has_identity_history(true, false, emptyList()))
        assertTrue(RatchetIdentityPinRules.has_identity_history(false, false, listOf("fp-a")))
        assertFalse(RatchetIdentityPinRules.has_identity_history(false, false, emptyList()))
    }

    @Test
    fun retired_candidate_has_no_endorsement_basis() {
        assertNull(
            RatchetIdentityPinRules.entry_endorsement_basis("fp-b", listOf("fp-a", "fp-b"), listOf("fp-a"), true, "fp-a"),
        )
        assertNull(RatchetIdentityPinRules.entry_endorsement_basis(null, emptyList(), emptyList(), false, "fp-a"))
        assertNull(RatchetIdentityPinRules.entry_endorsement_basis("fp-a", emptyList(), emptyList(), false, null))
    }

    @Test
    fun pinned_key_is_the_only_endorser() {
        val basis = RatchetIdentityPinRules.entry_endorsement_basis(
            "fp-b",
            listOf("fp-a", "fp-b"),
            listOf("fp-a"),
            true,
            "fp-c",
        )
        assertEquals(listOf("fp-b"), basis?.endorsers)
        assertEquals(emptyList<String>(), basis?.account_fingerprints)
    }

    @Test
    fun served_account_key_never_vouches_for_a_pinned_conversation() {
        val fresh = RatchetIdentityPinRules.entry_endorsement_basis("fp-a", emptyList(), emptyList(), false, "fp-c")
        assertEquals(listOf("fp-a"), fresh?.endorsers)
        assertEquals(emptyList<String>(), fresh?.account_fingerprints)
        val unpinned = RatchetIdentityPinRules.entry_endorsement_basis(
            null,
            listOf("fp-a", "fp-b"),
            listOf("fp-a"),
            false,
            "fp-c",
        )
        assertEquals(listOf("fp-b"), unpinned?.endorsers)
        assertEquals(emptyList<String>(), unpinned?.account_fingerprints)
    }
}
