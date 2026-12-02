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

import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PostQuantumConsentTest {

    private val recipient = "friend@astermail.org"

    @Test
    fun `without send anyway every recipient without post quantum protection is refused`() {
        val refused = post_quantum_refusals(mapOf(recipient to "id_a"), false, PostQuantumConsent(mapOf(recipient to "id_a")))

        assertEquals(listOf(recipient), refused)
    }

    @Test
    fun `consent for the same identity allows the send`() {
        val refused = post_quantum_refusals(mapOf(recipient to "id_a"), true, PostQuantumConsent(mapOf(recipient to "id_a")))

        assertTrue(refused.isEmpty())
    }

    @Test
    fun `consent for a different identity is refused`() {
        val refused = post_quantum_refusals(mapOf(recipient to "id_b"), true, PostQuantumConsent(mapOf(recipient to "id_a")))

        assertEquals(listOf(recipient), refused)
    }

    @Test
    fun `a recipient with no known identity is never covered`() {
        val refused = post_quantum_refusals(mapOf(recipient to null), true, PostQuantumConsent(mapOf(recipient to "id_a")))

        assertEquals(listOf(recipient), refused)
    }

    @Test
    fun `a recipient left out of the consent is refused`() {
        val refused = post_quantum_refusals(
            mapOf(recipient to "id_a", "other@astermail.org" to "id_c"),
            true,
            PostQuantumConsent(mapOf(recipient to "id_a")),
        )

        assertEquals(listOf("other@astermail.org"), refused)
    }

    @Test
    fun `consent matches recipients regardless of case and spacing`() {
        val consent = PostQuantumConsent(mapOf(" Friend@AsterMail.org " to "id_a"))

        assertTrue(consent.covers(recipient, "id_a"))
    }

    @Test
    fun `a call with no consent in scope keeps the confirmed send behavior`() {
        assertTrue(post_quantum_refusals(mapOf(recipient to "id_a"), true, null).isEmpty())
    }

    @Test
    fun `a queued row saved before consent was recorded carries no consent`() {
        val consent = post_quantum_consent_from_row(allow_non_post_quantum = true, consent_json_value = null)!!

        assertEquals(listOf(recipient), post_quantum_refusals(mapOf(recipient to "id_a"), true, consent))
    }

    @Test
    fun `an unreadable consent value carries no consent`() {
        val consent = post_quantum_consent_from_row(allow_non_post_quantum = true, consent_json_value = "not json")!!

        assertTrue(consent.granted_identities.isEmpty())
    }

    @Test
    fun `a row without send anyway has no consent to apply`() {
        assertNull(post_quantum_consent_from_row(allow_non_post_quantum = false, consent_json_value = "{}"))
    }

    @Test
    fun `stored consent round trips through the queued row`() {
        val stored = encode_post_quantum_consent(mapOf(recipient to "id_a"))
        val consent = post_quantum_consent_from_row(allow_non_post_quantum = true, consent_json_value = stored)!!

        assertEquals(mapOf(recipient to "id_a"), consent.granted_identities)
    }

    @Test
    fun `consent placed in scope is visible to the sealer`() = runTest {
        val consent = PostQuantumConsent(mapOf(recipient to "id_a"))

        val seen = withContext(consent) { current_post_quantum_consent() }

        assertEquals(consent, seen)
        assertNull(current_post_quantum_consent())
    }
}
