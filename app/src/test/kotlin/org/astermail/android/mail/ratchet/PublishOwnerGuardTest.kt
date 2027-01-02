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

import android.util.Base64
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.astermail.android.api.ratchet.AddressBundleUpload
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.ReportEnvelopeCapabilityRequest
import org.astermail.android.api.ratchet.ResealEcPrekeySecretRequest
import org.astermail.android.api.ratchet.StorePqSecretRequest
import org.astermail.android.api.ratchet.UploadAddressBundleRequest
import org.astermail.android.api.ratchet.UploadEcPrekeysRequest
import org.astermail.android.api.ratchet.UploadLaneKeyRequest
import org.astermail.android.api.ratchet.UploadPrekeyBundleRequest
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PublishOwnerGuardTest {

    @Before
    fun set_up() {
        mockkStatic(Base64::class)
        every { Base64.encodeToString(any(), any()) } answers {
            val bytes = firstArg<ByteArray>()
            if (secondArg<Int>() and Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            } else {
                java.util.Base64.getEncoder().encodeToString(bytes)
            }
        }
        every { Base64.decode(any<String>(), any()) } answers {
            val text = firstArg<String>()
            if (secondArg<Int>() and Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlDecoder().decode(text.trimEnd('='))
            } else {
                java.util.Base64.getDecoder().decode(text)
            }
        }
        RecoveryLaneKeyStore.clear()
    }

    @After
    fun tear_down() {
        RecoveryLaneKeyStore.clear()
        unmockkStatic(Base64::class)
    }

    private fun jwt(subject: String): String {
        val payload = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("{\"sub\":\"$subject\"}".toByteArray(Charsets.UTF_8))
        return "header.$payload.signature"
    }

    private fun bundle_request(signature: String) = UploadPrekeyBundleRequest(
        kem_identity_key = "identity",
        signed_prekey = "signed",
        signed_prekey_signature = signature,
        one_time_prekeys = emptyList(),
        expected_version = null,
        pq_kem_public_key = "pq",
    )

    private fun relaxed_api(): RatchetApi = mockk<RatchetApi>(relaxed = true).also {
        coEvery { it.upload_prekey_bundle(any()) } returns true
    }

    private class Outcome(val result: RatchetBootstrapOutcome?, val error: Throwable?)

    private suspend fun publish_capturing(api: RatchetApi, sign: suspend () -> String?): Outcome = try {
        Outcome(publish_signed_bundle(OwnerBoundRatchetApi(api), sign, ::bundle_request), null)
    } catch (error: PublishOwnerChangedException) {
        Outcome(null, error)
    }

    @Test
    fun `an account switch during the awaited call stops the bundle upload`() = runTest {
        val api = relaxed_api()
        var current = "user-a"
        val signing_started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val job = async {
            withContext(PublishOwner("user-a") { current }) {
                publish_capturing(api) {
                    signing_started.complete(Unit)
                    release.await()
                    "signature"
                }
            }
        }
        signing_started.await()
        current = "user-b"
        release.complete(Unit)
        val outcome = job.await()

        assertTrue(outcome.error is PublishOwnerChangedException)
        coVerify(exactly = 0) { api.upload_prekey_bundle(any()) }
    }

    @Test
    fun `a token switched before the vault owner still stops the upload`() = runTest {
        val api = relaxed_api()
        var token_owner = "user-a"
        val owner = PublishOwner("user-a") { current_publish_owner("user-a", token_owner) }
        val outcome = withContext(owner) {
            publish_capturing(api) {
                token_owner = "user-b"
                "signature"
            }
        }

        assertTrue(outcome.error is PublishOwnerChangedException)
        coVerify(exactly = 0) { api.upload_prekey_bundle(any()) }
    }

    @Test
    fun `the same account publishes the bundle`() = runTest {
        val api = relaxed_api()
        val outcome = withContext(PublishOwner("User-A") { current_publish_owner("user-a", "user-a") }) {
            publish_capturing(api) { "signature" }
        }

        assertNull(outcome.error)
        assertNull(outcome.result)
        coVerify(exactly = 1) { api.upload_prekey_bundle(any()) }
    }

    @Test
    fun `the publish owner follows both the vault and the session token`() {
        assertEquals("user-a", current_publish_owner("user-a", "USER-A"))
        assertEquals("user-a", current_publish_owner("user-a", null))
        assertNull(current_publish_owner("user-a", "user-b"))
        assertNull(current_publish_owner(null, "user-a"))
        assertNull(current_publish_owner("", "user-a"))
    }

    @Test
    fun `the owner source reads the session token owner`() {
        val session_key_store = mockk<SessionKeyStore>()
        val token_store = mockk<TokenStore>()
        every { session_key_store.get_user_id() } returns "user-a"
        every { token_store.refresh_token } returns jwt("user-b")
        every { token_store.access_token } returns jwt("user-b")
        val source = PublishOwnerSource(session_key_store, token_store)

        assertEquals("user-a", source.vault_owner())
        assertNull(source.current())
    }

    @Test
    fun `a job started for one account cannot publish after the vault moves to another`() = runTest {
        val api = relaxed_api()
        val session_key_store = mockk<SessionKeyStore>()
        var vault_owner = "user-a"
        every { session_key_store.get_user_id() } answers { vault_owner }
        val source = PublishOwnerSource(session_key_store, null)
        val guarded = OwnerBoundRatchetApi(api)

        val dropped = try {
            with_publish_owner(source) {
                vault_owner = "user-b"
                guarded.upload_prekey_bundle(bundle_request("signature"))
            }
            false
        } catch (_: PublishOwnerChangedException) {
            true
        }

        assertTrue(dropped)
        coVerify(exactly = 0) { api.upload_prekey_bundle(any()) }
    }

    private fun publish_call(name: String, block: suspend (RatchetApi) -> Unit) = name to block

    private fun verify_no_publish(api: RatchetApi) {
        coVerify(exactly = 0) { api.upload_prekey_bundle(any()) }
        coVerify(exactly = 0) { api.upload_address_bundle(any()) }
        coVerify(exactly = 0) { api.put_lane_key(any()) }
        coVerify(exactly = 0) { api.upload_ec_prekeys(any()) }
        coVerify(exactly = 0) { api.put_ec_prekey_secret(any(), any()) }
        coVerify(exactly = 0) { api.store_pq_secret(any()) }
        coVerify(exactly = 0) { api.report_envelope_capability(any()) }
    }

    private val publish_calls = listOf(
        publish_call("bundle") { it.upload_prekey_bundle(bundle_request("signature")) },
        publish_call("address") { it.upload_address_bundle(mockk<UploadAddressBundleRequest>(relaxed = true)) },
        publish_call("lane") { it.put_lane_key(mockk<UploadLaneKeyRequest>(relaxed = true)) },
        publish_call("ec prekeys") { it.upload_ec_prekeys(mockk<UploadEcPrekeysRequest>(relaxed = true)) },
        publish_call("ec secret") { it.put_ec_prekey_secret(1, mockk<ResealEcPrekeySecretRequest>(relaxed = true)) },
        publish_call("pq secret") { it.store_pq_secret(mockk<StorePqSecretRequest>(relaxed = true)) },
        publish_call("capability") { it.report_envelope_capability(mockk<ReportEnvelopeCapabilityRequest>(relaxed = true)) },
    )

    @Test
    fun `every key publish is dropped once the account changed`() = runTest {
        for ((name, call) in publish_calls) {
            val api = mockk<RatchetApi>(relaxed = true)
            coEvery { api.upload_address_bundle(any()) } returns AddressBundleUpload.Failed
            val guarded = OwnerBoundRatchetApi(api)
            val dropped = try {
                withContext(PublishOwner("user-a") { "user-b" }) { call(guarded) }
                false
            } catch (_: PublishOwnerChangedException) {
                true
            }
            assertTrue("$name was not dropped", dropped)
            verify_no_publish(api)
        }
    }

    @Test
    fun `every key publish goes through for the account that started it`() = runTest {
        for ((name, call) in publish_calls) {
            val api = mockk<RatchetApi>(relaxed = true)
            coEvery { api.upload_address_bundle(any()) } returns AddressBundleUpload.Failed
            val guarded = OwnerBoundRatchetApi(api)
            val dropped = try {
                withContext(PublishOwner("user-a") { "user-a" }) { call(guarded) }
                false
            } catch (_: PublishOwnerChangedException) {
                true
            }
            assertFalse("$name was dropped", dropped)
        }
    }

    @Test
    fun `a lane key rotation is not stored after the account changed`() = runTest {
        val pair = RatchetCrypto.generate_p256_keypair()
        val jwk = RatchetCrypto.p256_private_to_jwk(pair.private_key)
        val public = RatchetCrypto.b64_encode(pair.public_raw)
        val api = mockk<RatchetApi>()
        coEvery { api.fetch_own_lane_keys(any()) } returns emptyList()
        coEvery { api.put_lane_key(any()) } returns true
        val store = RecoveryLaneKeyStore(api)

        val dropped = try {
            withContext(PublishOwner("user-a") { "user-b" }) { store.ensure_lane_key_current(jwk, public) }
            false
        } catch (_: PublishOwnerChangedException) {
            true
        }

        assertTrue(dropped)
        coVerify(exactly = 0) { api.put_lane_key(any()) }
    }

    private fun owner_source(vault: String, token: String): PublishOwnerSource {
        val session_key_store = mockk<SessionKeyStore>()
        val token_store = mockk<TokenStore>()
        every { session_key_store.get_user_id() } returns vault
        every { token_store.refresh_token } returns jwt(token)
        every { token_store.access_token } returns jwt(token)
        return PublishOwnerSource(session_key_store, token_store)
    }

    @Test
    fun `a publish outside an owner job is dropped when the session belongs to another account`() = runTest {
        for ((name, call) in publish_calls) {
            val api = mockk<RatchetApi>(relaxed = true)
            coEvery { api.upload_address_bundle(any()) } returns AddressBundleUpload.Failed
            val guarded = OwnerBoundRatchetApi(api, owner_source("user-a", "user-b"))
            val dropped = try {
                call(guarded)
                false
            } catch (_: PublishOwnerChangedException) {
                true
            }
            assertTrue("$name was not dropped", dropped)
            verify_no_publish(api)
        }
    }

    @Test
    fun `a publish outside an owner job goes through when the session matches the vault`() = runTest {
        for ((name, call) in publish_calls) {
            val api = mockk<RatchetApi>(relaxed = true)
            coEvery { api.upload_address_bundle(any()) } returns AddressBundleUpload.Failed
            val guarded = OwnerBoundRatchetApi(api, owner_source("user-a", "USER-A"))
            val dropped = try {
                call(guarded)
                false
            } catch (_: PublishOwnerChangedException) {
                true
            }
            assertFalse("$name was dropped", dropped)
        }
    }

    @Test
    fun `the decrypt path does not store a pq secret for another signed in account`() = runTest {
        val api = mockk<RatchetApi>(relaxed = true)
        val session_key_store = mockk<SessionKeyStore>(relaxed = true)
        val token_store = mockk<TokenStore>()
        every { session_key_store.get_user_id() } returns "user-a"
        every { token_store.refresh_token } returns jwt("user-b")
        every { token_store.access_token } returns jwt("user-b")
        val decryptor = RatchetDecryptor(
            state_store = mockk(relaxed = true),
            session_key_store = session_key_store,
            ratchet_api = api,
            syncer = mockk(relaxed = true),
            conversation_locks = ConversationLocks(),
            auth_repository = dagger.Lazy { mockk(relaxed = true) },
            identity_pins = mockk(relaxed = true),
            plaintext_cache = mockk(relaxed = true),
            escrow = mockk(relaxed = true),
            address_directory = mockk(relaxed = true),
            keys_api = mockk(relaxed = true),
            lane_replay_vault = mockk(relaxed = true),
            lane_key_store = RecoveryLaneKeyStore(api),
            token_store = token_store,
        )

        val dropped = try {
            decryptor.reseal_api.store_pq_secret(StorePqSecretRequest(9, "sealed", "nonce"))
            false
        } catch (_: PublishOwnerChangedException) {
            true
        }

        assertTrue(dropped)
        coVerify(exactly = 0) { api.store_pq_secret(any()) }
    }

    @Test
    fun `a lane key rotation outside an owner job is not stored for another signed in account`() = runTest {
        val pair = RatchetCrypto.generate_p256_keypair()
        val jwk = RatchetCrypto.p256_private_to_jwk(pair.private_key)
        val public = RatchetCrypto.b64_encode(pair.public_raw)
        val api = mockk<RatchetApi>()
        coEvery { api.fetch_own_lane_keys(any()) } returns emptyList()
        coEvery { api.put_lane_key(any()) } returns true
        val session_key_store = mockk<SessionKeyStore>()
        val token_store = mockk<TokenStore>()
        every { session_key_store.get_user_id() } returns "user-a"
        every { session_key_store.get_ratchet_identity_jwk() } returns jwk
        every { session_key_store.get_ratchet_identity_public_b64() } returns public
        every { token_store.refresh_token } returns jwt("user-b")
        every { token_store.access_token } returns jwt("user-b")
        val store = RecoveryLaneKeyStore(api, session_key_store, token_store)

        val dropped = try {
            store.ensure_lane_key_current(jwk, public)
            false
        } catch (_: PublishOwnerChangedException) {
            true
        }

        assertTrue(dropped)
        coVerify(exactly = 0) { api.put_lane_key(any()) }
    }
}
