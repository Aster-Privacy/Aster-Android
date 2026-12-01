//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//

package org.astermail.android.mail

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LegacyIdentityKeyEnvelopeTest {

    private val nonce = ByteArray(12) { (it + 7).toByte() }
    private val plaintext = """{"subject":"Imported"}""".toByteArray(Charsets.UTF_8)

    private lateinit var session_key_store: SessionKeyStore
    private lateinit var repo: MailRepository

    @Before
    fun setup() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>())
        }
        session_key_store = mockk(relaxed = true)
        every { session_key_store.get_identity_key() } returns "current_identity_key"
        every { session_key_store.get_previous_keys() } returns emptyList()
        every { session_key_store.get_legacy_identity_keys() } returns emptyList()
        every { session_key_store.get_data_kek() } returns null

        repo = MailRepository(
            mail_api = mockk(relaxed = true),
            send_api = mockk(relaxed = true),
            snooze_api = mockk(relaxed = true),
            labels_api = mockk(relaxed = true),
            keys_api = mockk(relaxed = true),
            session_key_store = session_key_store,
            scheduled_api = mockk(relaxed = true),
            ratchet_decryptor = mockk(relaxed = true),
            ratchet_encryptor = mockk(relaxed = true),
            ratchet_plaintext_cache = mockk(relaxed = true),
            system_folder_bootstrap = mockk(relaxed = true),
            pending_send_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            message_body_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            thread_snapshot_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            context = mockk(relaxed = true),
            auth_repository = mockk(relaxed = true),
        )
    }

    @After
    fun teardown() {
        unmockkAll()
    }

    private fun seal_under(material: String): String {
        val key = java.security.MessageDigest.getInstance("SHA-256")
            .digest((material + "astermail-envelope-v1").toByteArray(Charsets.UTF_8))
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            javax.crypto.Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key, "AES"),
            javax.crypto.spec.GCMParameterSpec(128, nonce),
        )
        return java.util.Base64.getEncoder().encodeToString(cipher.doFinal(plaintext))
    }

    @Test
    fun opens_mail_sealed_under_a_legacy_identity_key() {
        every { session_key_store.get_legacy_identity_keys() } returns listOf("older_identity_key")

        val opened = repo.decrypt_envelope_identity_key(seal_under("older_identity_key"), nonce)

        assertEquals(String(plaintext, Charsets.UTF_8), String(opened, Charsets.UTF_8))
    }

    @Test
    fun fails_when_no_stored_key_matches() {
        every { session_key_store.get_legacy_identity_keys() } returns listOf("unrelated_key")

        val outcome = runCatching {
            repo.decrypt_envelope_identity_key(seal_under("older_identity_key"), nonce)
        }

        assertTrue(outcome.exceptionOrNull() is IllegalStateException)
    }
}
