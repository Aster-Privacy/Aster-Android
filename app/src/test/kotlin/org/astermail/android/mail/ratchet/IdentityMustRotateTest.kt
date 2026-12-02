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

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.util.Base64
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.astermail.android.api.ratchet.EcPrekeyStatusResponse
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class IdentityMustRotateTest {

    private val json = Json { ignoreUnknownKeys = true }

    private lateinit var keys: SessionKeyStore
    private lateinit var vault: JSONObject
    private lateinit var old_identity_jwk: String
    private lateinit var old_identity_public: String
    private lateinit var old_spk_jwk: String
    private lateinit var old_spk_public: String
    private var vault_writes = 0
    private var rotations = 0
    private var owner_checks = 0
    private var switch_after = Int.MAX_VALUE

    @Before
    fun set_up() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            Base64.getEncoder().encodeToString(firstArg<ByteArray>())
        }
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            Base64.getDecoder().decode(firstArg<String>())
        }
        val identity = RatchetCrypto.generate_p256_keypair()
        val spk = RatchetCrypto.generate_p256_keypair()
        old_identity_jwk = RatchetCrypto.p256_private_to_jwk(identity.private_key)
        old_identity_public = RatchetCrypto.b64_encode(identity.public_raw)
        old_spk_jwk = RatchetCrypto.p256_private_to_jwk(spk.private_key)
        old_spk_public = RatchetCrypto.b64_encode(spk.public_raw)
        keys = SessionKeyStore()
        keys.put_ratchet_keys(old_identity_jwk, old_identity_public, old_spk_jwk, old_spk_public)
        vault = JSONObject()
            .put("ratchet_identity_key", old_identity_jwk)
            .put("ratchet_identity_public", old_identity_public)
            .put("ratchet_signed_prekey", old_spk_jwk)
            .put("ratchet_signed_prekey_public", old_spk_public)
        vault_writes = 0
        rotations = 0
        owner_checks = 0
        switch_after = Int.MAX_VALUE
    }

    @After
    fun tear_down() {
        unmockkStatic(android.util.Base64::class)
    }

    private fun status(must_rotate: Boolean?) = EcPrekeyStatusResponse(
        accepted = true,
        available = 3,
        target = 3,
        max_upload = 10,
        identity_must_rotate = must_rotate,
    )

    private fun api(status: EcPrekeyStatusResponse?, on_status: () -> Unit = {}): RatchetApi =
        mockk<RatchetApi>(relaxed = true).also {
            coEvery { it.fetch_ec_prekey_status() } answers {
                on_status()
                status
            }
        }

    private fun service(api: RatchetApi, rotate: suspend () -> Boolean): EcOneTimePrekeyService {
        val store = mockk<EcOneTimePrekeyStore>(relaxed = true)
        every { store.storage_available() } returns true
        return EcOneTimePrekeyService(
            store = store,
            ratchet_api = api,
            prekey_seal = { mockk(relaxed = true) },
            now_ms = { 1_000L },
            rotate_identity = rotate,
        )
    }

    private suspend fun rotate_with_vault(): Boolean {
        rotations += 1
        return rotate_ratchet_identity(keys) { edit ->
            vault_writes += 1
            edit(vault)
        }
    }

    private suspend fun <T> as_owner(block: suspend () -> T): T =
        withContext(
            PublishOwner("user-a") {
                owner_checks += 1
                if (owner_checks > switch_after) "user-b" else "user-a"
            },
        ) { block() }

    private fun retained(entries_json: String?, identity_public: String): JSONObject? {
        val entries = org.json.JSONArray(entries_json ?: return null)
        for (index in 0 until entries.length()) {
            val entry = entries.getJSONObject(index)
            if (entry.optString("ratchet_identity_public") == identity_public) return entry
        }
        return null
    }

    @Test
    fun `the status flag is read and a missing flag means no rotation`() {
        val flagged = json.decodeFromString<EcPrekeyStatusResponse>(
            "{\"accepted\":true,\"identity_must_rotate\":true}",
        )
        val missing = json.decodeFromString<EcPrekeyStatusResponse>("{\"accepted\":true}")
        assertEquals(true, flagged.identity_must_rotate)
        assertNull(missing.identity_must_rotate)
    }

    @Test
    fun `a rotate flag rotates the identity once and old mail still decrypts`() = runTest {
        val sender = RatchetCrypto.generate_p256_keypair()
        val sender_jwk = RatchetCrypto.p256_private_to_jwk(sender.private_key)
        val old_mail = X3dh.perform_sender(
            sender_identity_jwk = sender_jwk,
            recipient_identity_raw = Base64.getDecoder().decode(old_identity_public),
            recipient_signed_prekey_raw = Base64.getDecoder().decode(old_spk_public),
        )
        val service = service(api(status(true))) { rotate_with_vault() }

        as_owner { service.replenish() }
        val rotated_identity = keys.get_ratchet_identity_jwk()
        as_owner { service.replenish() }
        as_owner { service.replenish() }

        assertEquals(1, rotations)
        assertNotEquals(old_identity_jwk, rotated_identity)
        assertEquals(rotated_identity, keys.get_ratchet_identity_jwk())
        assertEquals(rotated_identity, vault.optString("ratchet_identity_key"))
        assertNotNull(retained(vault.optJSONArray("ratchet_previous_keys")?.toString(), old_identity_public))
        val kept = kept_entry(retained(keys.get_ratchet_previous_keys_json(), old_identity_public))
        val opened = X3dh.perform_receiver(
            receiver_identity_jwk = kept.getString("ratchet_identity_key"),
            receiver_signed_prekey_jwk = kept.getString("ratchet_signed_prekey"),
            sender_identity_raw = sender.public_raw,
            sender_ephemeral_raw = old_mail.ephemeral_public_raw,
        )
        assertArrayEquals(old_mail.shared_secret, opened)
    }

    @Test
    fun `a failed rotation is not retried in a loop`() = runTest {
        val service = service(api(status(true))) {
            rotations += 1
            false
        }

        repeat(4) { as_owner { service.replenish() } }

        assertEquals(1, rotations)
    }

    @Test
    fun `a false or missing flag leaves the identity alone`() = runTest {
        for (flag in listOf(false, null)) {
            val service = service(api(status(flag))) { rotate_with_vault() }
            as_owner { service.replenish() }
        }

        assertEquals(0, rotations)
        assertEquals(0, vault_writes)
        assertEquals(old_identity_jwk, keys.get_ratchet_identity_jwk())
    }

    @Test
    fun `an account change during the rotation writes nothing`() = runTest {
        val service = service(api(status(true))) { rotate_with_vault() }
        switch_after = 2

        as_owner { service.replenish() }

        assertEquals(1, rotations)
        assertEquals(0, vault_writes)
        assertEquals(old_identity_jwk, keys.get_ratchet_identity_jwk())
        assertEquals(old_identity_jwk, vault.optString("ratchet_identity_key"))
    }

    private fun kept_entry(entry: JSONObject?): JSONObject {
        assertTrue("old identity was not kept", entry != null)
        return entry!!
    }
}
