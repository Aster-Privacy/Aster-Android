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

package org.astermail.android.mail.ratchet

import android.util.Base64
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkStatic
import org.astermail.android.crypto.ratchet.AddressIdentity
import org.astermail.android.crypto.ratchet.AddressKeySource
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.crypto.ratchet.RecoveryLane
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RecoveryLaneCandidateKeysTest {

    private val alias = "alias@aster.cx"
    private val session_key_store: SessionKeyStore = mockk(relaxed = true)

    @Before
    fun setup() {
        stub_android_base64()
        AddressIdentity.clear_cache()
    }

    @After
    fun teardown() {
        AddressIdentity.clear_cache()
        unmockkStatic(Base64::class)
    }

    private fun private_jwk(kp: RatchetCrypto.EcKeyPair): String {
        val d = RatchetCrypto.b64url_encode(RatchetCrypto.private_to_raw_d(kp.private_key))
        val x = RatchetCrypto.b64url_encode(kp.public_raw.copyOfRange(1, 33))
        val y = RatchetCrypto.b64url_encode(kp.public_raw.copyOfRange(33, 65))
        return "{\"kty\":\"EC\",\"crv\":\"P-256\",\"x\":\"$x\",\"y\":\"$y\",\"d\":\"$d\"}"
    }

    private fun candidate_publics(address: String): List<String> = candidates(address).map { candidate ->
        val field = candidate.javaClass.getDeclaredField("pq_identity_public")
        field.isAccessible = true
        field.get(candidate) as String
    }

    private fun candidate_identities(address: String): List<String> = candidates(address).map { candidate ->
        val field = candidate.javaClass.getDeclaredField("own_keys")
        field.isAccessible = true
        (field.get(candidate) as RecoveryLane.OwnKeys).identity_public
    }

    private fun candidates(address: String): List<Any> {
        val decryptor = RatchetDecryptor(
            mockk(relaxed = true),
            session_key_store,
            mockk(relaxed = true),
            mockk(relaxed = true),
            ConversationLocks(),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            AddressIdentityDirectory(session_key_store, mockk(relaxed = true), mockk(relaxed = true)),
            mockk(relaxed = true),
            mockk(relaxed = true),
        )
        val method = decryptor.javaClass.declaredMethods.single { it.name == "recovery_lane_candidates" }
        method.isAccessible = true
        return (method.invoke(decryptor, address) as List<*>).map { checkNotNull(it) }
    }

    @Test
    fun `every kept set without a public key stays a candidate for an alias`() {
        val identity = RatchetCrypto.generate_p256_keypair()
        val signed_prekey = RatchetCrypto.generate_p256_keypair()
        val identity_jwk = private_jwk(identity)
        val identity_public = RatchetCrypto.b64_encode(identity.public_raw)
        val signed_prekey_jwk = private_jwk(signed_prekey)
        val signed_prekey_public = RatchetCrypto.b64_encode(signed_prekey.public_raw)
        val seeds = listOf(1, 2).map { value -> RatchetCrypto.b64_encode(ByteArray(64) { value.toByte() }) }

        val expected = seeds.map { seed ->
            AddressIdentity.clear_cache()
            val source = AddressKeySource(
                identity_jwk = identity_jwk,
                identity_public = identity_public,
                signed_prekey_jwk = signed_prekey_jwk,
                signed_prekey_public = signed_prekey_public,
                pq_identity_seed = seed,
            )
            AddressIdentity.receiver_key_sets(null, listOf(source), alias).map { it.pq_identity_public.orEmpty() }
        }
        AddressIdentity.clear_cache()

        val kept = JSONArray()
        seeds.forEach { seed ->
            kept.put(
                JSONObject()
                    .put("ratchet_identity_key", identity_jwk)
                    .put("ratchet_identity_public", identity_public)
                    .put("ratchet_signed_prekey", signed_prekey_jwk)
                    .put("ratchet_signed_prekey_public", signed_prekey_public)
                    .put("ratchet_pq_identity_seed", seed),
            )
        }
        every { session_key_store.get_ratchet_identity_jwk() } returns null
        every { session_key_store.get_ratchet_previous_keys_json() } returns kept.toString()

        val publics = candidate_publics(alias)

        assertTrue(expected.all { it.isNotEmpty() && it.all(String::isNotEmpty) })
        assertTrue("first kept set", publics.containsAll(expected[0]))
        assertTrue("second kept set", publics.containsAll(expected[1]))
    }

    @Test
    fun `a kept set with an unreadable ML-KEM value stays a candidate for an alias`() {
        val identity_jwk = private_jwk(RatchetCrypto.generate_p256_keypair())
        val signed_prekey = RatchetCrypto.generate_p256_keypair()
        val entry = JSONObject()
            .put("ratchet_identity_key", identity_jwk)
            .put("ratchet_identity_public", "account-public")
            .put("ratchet_signed_prekey", private_jwk(signed_prekey))
            .put("ratchet_signed_prekey_public", RatchetCrypto.b64_encode(signed_prekey.public_raw))
            .put("ratchet_pq_identity_key", "%")
        every { session_key_store.get_ratchet_identity_jwk() } returns null
        every { session_key_store.get_ratchet_previous_keys_json() } returns JSONArray().put(entry).toString()
        val derived = checkNotNull(AddressIdentity.derive_sender_identity(identity_jwk, alias)).identity_public

        assertTrue(derived in candidate_identities(alias))
    }
}
