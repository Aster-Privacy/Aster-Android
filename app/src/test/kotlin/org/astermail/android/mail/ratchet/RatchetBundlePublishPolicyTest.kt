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
import org.junit.Assert.assertTrue
import org.junit.Test

class RatchetBundlePublishPolicyTest {

    private val identity = "aWRlbnRpdHk="
    private val spk = "c3Br"
    private val pq = "cHE="

    @Test
    fun an_unreadable_or_missing_binding_is_not_current() {
        assertFalse(published_binding_covers_keys(null, identity, spk, pq))
        assertFalse(published_binding_covers_keys("", identity, spk, pq))
        assertFalse(published_binding_covers_keys("not base64 !!", identity, spk, pq))
        val hash_binding = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
        assertFalse(published_binding_covers_keys(hash_binding, identity, spk, pq))
    }

    @Test
    fun a_binding_line_must_match_the_whole_canonical_text() {
        val canonical = PrekeyBindingSigner.canonical_binding_v2(identity, spk, pq)
        val wrap = { body: String ->
            java.util.Base64.getEncoder().encodeToString(
                "-----BEGIN PGP SIGNED MESSAGE-----\r\nHash: SHA256\r\n\r\n$body\r\n-----BEGIN PGP SIGNATURE-----\r\n".toByteArray(),
            )
        }
        assertTrue(published_binding_covers_keys(wrap(canonical), identity, spk, pq))
        assertFalse(published_binding_covers_keys(wrap(canonical + "x"), identity, spk, pq))
        assertFalse(published_binding_covers_keys(wrap(PrekeyBindingSigner.canonical_binding(identity, spk)), identity, spk, pq))
    }

    @Test
    fun a_raw_armored_binding_is_read_too() {
        val raw = "-----BEGIN PGP SIGNED MESSAGE-----\nHash: SHA256\n\n" +
            PrekeyBindingSigner.canonical_binding_v2(identity, spk, pq) + "\n-----BEGIN PGP SIGNATURE-----\n"
        assertTrue(published_binding_covers_keys(raw, identity, spk, pq))
    }

    private fun signed_view(text: String): PublishedRatchetBundleView =
        PublishedRatchetBundleView(
            identity,
            spk,
            pq,
            java.util.Base64.getEncoder().encodeToString(
                "-----BEGIN PGP SIGNED MESSAGE-----\nHash: SHA256\n\n$text\n-----BEGIN PGP SIGNATURE-----\n"
                    .toByteArray(Charsets.UTF_8),
            ),
        )

    @Test
    fun a_matching_bundle_with_a_current_binding_is_left_alone() {
        val current = signed_view(PrekeyBindingSigner.canonical_binding_v2(identity, spk, pq))
        assertFalse(published_bundle_needs_resign(current, identity, spk, pq, resign_already_attempted = false))
        assertFalse(published_bundle_needs_resign(current, identity, spk, pq, resign_already_attempted = true))
    }

    @Test
    fun a_matching_bundle_with_an_old_binding_is_resigned_once() {
        val older = signed_view(PrekeyBindingSigner.canonical_binding(identity, spk))
        assertTrue(published_bundle_needs_resign(older, identity, spk, pq, resign_already_attempted = false))
        assertFalse(published_bundle_needs_resign(older, identity, spk, pq, resign_already_attempted = true))
        val unsigned = PublishedRatchetBundleView(identity, spk, pq, null)
        assertTrue(published_bundle_needs_resign(unsigned, identity, spk, pq, resign_already_attempted = false))
        assertFalse(published_bundle_needs_resign(unsigned, identity, spk, pq, resign_already_attempted = true))
    }

    @Test
    fun a_hash_binding_is_always_signed_again() {
        val digest = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 7 })
        val hashed = PublishedRatchetBundleView(identity, spk, pq, digest)
        assertTrue(published_bundle_needs_resign(hashed, identity, spk, pq, resign_already_attempted = false))
        assertTrue(published_bundle_needs_resign(hashed, identity, spk, pq, resign_already_attempted = true))
    }

    @Test
    fun missing_bundle_never_matches() {
        assertFalse(published_bundle_matches_local(null, identity, spk, pq))
    }

    @Test
    fun bundle_without_pq_key_needs_republish() {
        val published = PublishedRatchetBundleView(identity, spk, null)
        assertFalse(published_bundle_matches_local(published, identity, spk, pq))
        val blank = PublishedRatchetBundleView(identity, spk, "")
        assertFalse(published_bundle_matches_local(blank, identity, spk, pq))
    }

    @Test
    fun bundle_with_matching_keys_matches() {
        val published = PublishedRatchetBundleView(identity, spk, pq)
        assertTrue(published_bundle_matches_local(published, identity, spk, pq))
    }

    @Test
    fun any_differing_key_needs_republish() {
        assertFalse(published_bundle_matches_local(PublishedRatchetBundleView("b3RoZXI=", spk, pq), identity, spk, pq))
        assertFalse(published_bundle_matches_local(PublishedRatchetBundleView(identity, "b3RoZXI=", pq), identity, spk, pq))
        assertFalse(published_bundle_matches_local(PublishedRatchetBundleView(identity, spk, "b3RoZXI="), identity, spk, pq))
    }

    @Test
    fun an_unsigned_published_bundle_is_signed_again() {
        val digest = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 7 })
        val signed = java.util.Base64.getEncoder().encodeToString(
            "-----BEGIN PGP SIGNED MESSAGE-----\nHash: SHA512\n\nbinding".toByteArray(Charsets.UTF_8),
        )
        assertTrue(published_bundle_needs_signature(PublishedRatchetBundleView(identity, spk, pq, digest)))
        assertTrue(published_bundle_needs_signature(PublishedRatchetBundleView(identity, spk, pq, "")))
        assertFalse(published_bundle_needs_signature(PublishedRatchetBundleView(identity, spk, pq, signed)))
        assertFalse(published_bundle_needs_signature(PublishedRatchetBundleView(identity, spk, pq, null)))
        assertFalse(published_bundle_needs_signature(null))
    }

    @Test
    fun pq_identity_requires_both_halves() {
        assertFalse(local_pq_identity_ready(null, pq))
        assertFalse(local_pq_identity_ready("c2VjcmV0", null))
        assertFalse(local_pq_identity_ready("", pq))
        assertTrue(local_pq_identity_ready("c2VjcmV0", pq))
    }

    @Test
    fun a_refused_repair_waits_ten_minutes_for_one_account_and_one_vault() {
        val wait = RepairWait()
        assertFalse(wait.is_waiting("user-1", "nonce-1", 0))

        wait.start("user-1", "nonce-1", 1_000)
        assertTrue(wait.is_waiting("user-1", "nonce-1", 1_000 + RATCHET_REPAIR_WAIT_MS - 1))
        assertFalse(wait.is_waiting("user-1", "nonce-1", 1_000 + RATCHET_REPAIR_WAIT_MS))
        assertFalse(wait.is_waiting("user-2", "nonce-1", 2_000))
        assertFalse(wait.is_waiting("user-1", "nonce-2", 2_000))

        wait.clear()
        assertFalse(wait.is_waiting("user-1", "nonce-1", 2_000))
    }

    @Test
    fun retry_delay_backs_off_and_caps() {
        assertEquals(5_000L, ratchet_bootstrap_retry_delay_ms(0))
        assertEquals(10_000L, ratchet_bootstrap_retry_delay_ms(1))
        assertEquals(20_000L, ratchet_bootstrap_retry_delay_ms(2))
        assertEquals(RATCHET_BOOTSTRAP_MAX_DELAY_MS, ratchet_bootstrap_retry_delay_ms(7))
        assertEquals(RATCHET_BOOTSTRAP_MAX_DELAY_MS, ratchet_bootstrap_retry_delay_ms(1_000))
        assertEquals(5_000L, ratchet_bootstrap_retry_delay_ms(-3))
    }

    @Test
    fun only_published_outcomes_confirm_the_bundle() {
        assertTrue(RatchetBootstrapOutcome.Published.bundle_confirmed)
        assertTrue(RatchetBootstrapOutcome.AlreadyPublished.bundle_confirmed)
        assertFalse(RatchetBootstrapOutcome.Deferred("no pq").bundle_confirmed)
        assertFalse(RatchetBootstrapOutcome.Failed("rejected").bundle_confirmed)
        assertFalse(RatchetBootstrapOutcome.InFlight.bundle_confirmed)
    }

    private fun encoded(bytes: ByteArray) = java.util.Base64.getEncoder().encodeToString(bytes)

    @Test
    fun a_bundle_signed_by_an_earlier_key_is_signed_again() {
        val password = "a long test password".toCharArray()
        val earlier = org.astermail.android.crypto.PgpKeyGenerator.generate("alice", "alice@example.test", password)
        val current = org.astermail.android.crypto.PgpKeyGenerator.generate("alice", "alice@example.test", password)
        val identity = encoded(ByteArray(65) { 4 })
        val prekey = encoded(ByteArray(65) { 5 })
        val pq = encoded(ByteArray(1184) { 6 })
        fun bundle_signed_by(armored: String) = PublishedRatchetBundleView(
            identity_public_b64 = identity,
            signed_prekey_public_b64 = prekey,
            pq_identity_public_b64 = pq,
            signed_prekey_signature = encoded(
                PrekeyBindingSigner.sign_cleartext(
                    armored,
                    password,
                    PrekeyBindingSigner.canonical_binding_v2(identity, prekey, pq),
                ).toByteArray(Charsets.UTF_8),
            ),
        )
        val previous = listOf(earlier.armored_private_key)

        org.junit.Assert.assertTrue(
            published_binding_signed_by_retired_key(
                bundle_signed_by(earlier.armored_private_key),
                current.armored_private_key,
                previous,
            ),
        )
        org.junit.Assert.assertFalse(
            published_binding_signed_by_retired_key(
                bundle_signed_by(current.armored_private_key),
                current.armored_private_key,
                previous,
            ),
        )
        org.junit.Assert.assertFalse(
            published_binding_signed_by_retired_key(
                bundle_signed_by(earlier.armored_private_key),
                current.armored_private_key,
                emptyList(),
            ),
        )
    }
}
