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

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.astermail.android.auth.AuthRepository
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlaceholderIdentityEnvelopeTest {

    private val envelope_json = """{"subject":"Stored","body_text":"kept on the server"}"""
    private val versions = listOf("astermail-envelope-v1", "astermail-import-v1", "astermail-draft-v2")

    private lateinit var store: SessionKeyStore
    private lateinit var repo: MailRepository

    @Before
    fun setup() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getMimeDecoder().decode(firstArg<String>())
        }
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg<ByteArray>())
        }
        store = SessionKeyStore(null)
        store.put_user_id("user-a")
        repo = MailRepository(
            mail_api = mockk(relaxed = true),
            send_api = mockk(relaxed = true),
            snooze_api = mockk(relaxed = true),
            labels_api = mockk(relaxed = true),
            keys_api = mockk(relaxed = true),
            session_key_store = store,
            scheduled_api = mockk(relaxed = true),
            ratchet_decryptor = mockk(relaxed = true),
            ratchet_encryptor = mockk(relaxed = true),
            ratchet_plaintext_cache = mockk(relaxed = true),
            system_folder_bootstrap = mockk(relaxed = true),
            pending_send_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            message_body_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            thread_snapshot_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            context = mockk(relaxed = true),
            auth_repository = dagger.Lazy { mockk<AuthRepository>(relaxed = true) },
        )
    }

    @After
    fun teardown() {
        unmockkAll()
    }

    private fun random_bytes(size: Int): ByteArray = ByteArray(size).also { SecureRandom().nextBytes(it) }

    private fun b64(bytes: ByteArray): String = java.util.Base64.getEncoder().encodeToString(bytes)

    private fun derived(material: String, version: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest((material + version).toByteArray(Charsets.UTF_8))

    private fun seal(key: ByteArray, nonce: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        return b64(cipher.doFinal(envelope_json.toByteArray(Charsets.UTF_8)))
    }

    private fun retire_constants() {
        assertTrue(store.retire_legacy_storage_keys(listOf("legacy-hash")))
        assertTrue(store.retire_public_constants())
        assertTrue(store.public_constants_retired())
    }

    private fun opens(key: ByteArray): Boolean {
        val nonce = random_bytes(12)
        val sealed = seal(key, nonce)
        val opened = runCatching { repo.decrypt_envelope_identity_key(sealed, nonce, allow_legacy = true) }.getOrNull()
        opened?.fill(0)
        return opened != null
    }

    @Test
    fun a_placeholder_identity_envelope_stays_closed_once_constants_are_retired() {
        retire_constants()
        for (material in listOf("undefined", "null", "Undefined", " null ")) {
            store.put_identity_key(material)
            for (version in versions) {
                assertFalse("'$material' $version must not open after retirement", opens(derived(material, version)))
            }
        }
    }

    @Test
    fun a_placeholder_previous_key_stays_closed_once_constants_are_retired() {
        store.put_identity_key(b64(random_bytes(32)))
        store.put_previous_keys(listOf("undefined", "Null"))
        retire_constants()
        for (material in listOf("undefined", "Null")) {
            for (version in versions) {
                assertFalse("previous '$material' $version must not open after retirement", opens(derived(material, version)))
            }
        }
    }

    @Test
    fun a_public_data_kek_stays_closed_once_constants_are_retired() {
        store.put_identity_key(b64(random_bytes(32)))
        store.put_data_kek(derived("undefined", "astermail-envelope-v1"))
        retire_constants()

        assertFalse(opens(derived("undefined", "astermail-envelope-v1")))
    }

    @Test
    fun a_placeholder_identity_open_before_retirement_is_noted_and_unverified() {
        store.put_identity_key("undefined")
        val nonce = random_bytes(12)
        val sealed = seal(derived("undefined", "astermail-draft-v2"), nonce)

        val opened = repo.decrypt_envelope_identity_key(sealed, nonce, allow_legacy = true)

        assertTrue("a constant open must hold off retirement", store.public_constant_use_pending())
        val body = Json.parseToJsonElement(String(opened, Charsets.UTF_8)).jsonObject
        assertEquals(JsonPrimitive(true), body["legacy_unverified"])
        store.retire_legacy_storage_keys(listOf("legacy-hash"))
        assertFalse(store.retire_public_constants())
    }

    @Test
    fun a_public_data_kek_open_before_retirement_is_noted() {
        store.put_identity_key(b64(random_bytes(32)))
        store.put_data_kek(derived("undefined", "astermail-envelope-v1"))

        assertTrue(opens(derived("undefined", "astermail-envelope-v1")))
        assertTrue(store.public_constant_use_pending())
    }

    @Test
    fun a_secret_identity_open_is_not_noted() {
        val identity = b64(random_bytes(32))
        store.put_identity_key(identity)
        retire_constants()

        assertTrue(opens(derived(identity, "astermail-envelope-v1")))
        assertFalse(store.public_constant_use_pending())
    }
}
