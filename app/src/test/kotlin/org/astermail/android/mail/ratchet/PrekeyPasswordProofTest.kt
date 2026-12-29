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

import org.astermail.android.api.ratchet.UploadEcPrekeysRequest
import org.astermail.android.settings.account_proof_prompts
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.ApiError
import org.astermail.android.api.ratchet.DeleteEcPrekeyRequest
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.ResealEcPrekeySecretRequest
import org.astermail.android.api.ratchet.UploadPrekeyBundleRequest
import org.astermail.android.api.security.ReauthProofRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.astermail.android.storage.SessionKeyStore

class PrekeyPasswordProofTest {

    private val api = mockk<RatchetApi>()
    private val guarded = OwnerBoundRatchetApi(api, password_hash = { "hash" })
    private val refusal = ApiError.ForbiddenError("confirm", "STEP_UP_REQUIRED")

    @Test
    fun `a refused bundle upload is retried with the password hash`() = runTest {
        val request = UploadPrekeyBundleRequest(
            kem_identity_key = "identity",
            signed_prekey = "prekey",
            signed_prekey_signature = "signature",
        )
        coEvery { api.upload_prekey_bundle(request) } throws refusal
        coEvery { api.upload_prekey_bundle(request.copy(password_hash = "hash")) } returns true

        assertTrue(guarded.upload_prekey_bundle(request))
    }

    @Test
    fun `a rejected silent proof falls back to the prompt and sends the code`() = runTest {
        var prompted: (suspend (ReauthProofRequest) -> Unit)? = null
        val asking = OwnerBoundRatchetApi(api, password_hash = { "hash" }) { _, _, call -> prompted = call }
        val request = ResealEcPrekeySecretRequest("secret", "nonce")
        val proved = request.copy(password_hash = "hash", totp_code = "123456")
        coEvery { api.put_ec_prekey_secret(1, request) } throws refusal
        coEvery { api.put_ec_prekey_secret(1, request.copy(password_hash = "hash")) } throws
            ApiError.ForbiddenError("code", "TOTP_REQUIRED")
        coEvery { api.put_ec_prekey_secret(1, proved) } returns true

        runCatching { asking.put_ec_prekey_secret(1, request) }
        prompted!!.invoke(ReauthProofRequest("hash", "123456"))

        coVerify(exactly = 1) { api.put_ec_prekey_secret(1, proved) }
    }

    @Test
    fun `a prompt left open for another account sends nothing`() = runTest {
        var signed_in = "account_1"
        val source = mockk<PublishOwnerSource>()
        every { source.vault_owner() } returns "account_1"
        every { source.state_mark() } returns "mark"
        every { source.current() } answers { signed_in }
        var prompted: (suspend (ReauthProofRequest) -> Unit)? = null
        val asking = OwnerBoundRatchetApi(api, source) { _, _, call -> prompted = call }
        val request = ResealEcPrekeySecretRequest("secret", "nonce")
        coEvery { api.put_ec_prekey_secret(1, request) } throws refusal

        runCatching { asking.put_ec_prekey_secret(1, request) }
        signed_in = "account_2"
        prompted!!.invoke(ReauthProofRequest("hash"))

        coVerify(exactly = 1) { api.put_ec_prekey_secret(1, any()) }
    }

    private fun waiting_source(mark: () -> String = { "mark" }): PublishOwnerSource {
        val source = mockk<PublishOwnerSource>()
        every { source.vault_owner() } returns "account_1"
        every { source.current() } returns "account_1"
        every { source.state_mark() } answers { mark() }
        account_proof_prompts.clear()
        return source
    }

    private fun waiting() = account_proof_prompts.pending.value

    @Test
    fun `a later secret reseal that goes through drops the waiting older one`() = runTest {
        val asking = OwnerBoundRatchetApi(api, waiting_source())
        val older = ResealEcPrekeySecretRequest("older", "nonce")
        val newer = ResealEcPrekeySecretRequest("newer", "nonce")
        coEvery { api.put_ec_prekey_secret(1, older) } throws refusal
        coEvery { api.put_ec_prekey_secret(1, newer) } returns true

        runCatching { asking.put_ec_prekey_secret(1, older) }
        assertEquals(1, waiting().size)
        asking.put_ec_prekey_secret(1, newer)
        account_proof_prompts.serve("account_1", ReauthProofRequest("hash"))

        coVerify(exactly = 2) { api.put_ec_prekey_secret(1, any()) }
        assertTrue(waiting().isEmpty())
    }

    @Test
    fun `a later bundle that goes through drops the waiting older one`() = runTest {
        val asking = OwnerBoundRatchetApi(api, waiting_source())
        val older = UploadPrekeyBundleRequest("older", "prekey", "signature")
        val newer = UploadPrekeyBundleRequest("newer", "prekey", "signature")
        coEvery { api.upload_prekey_bundle(older) } throws refusal
        coEvery { api.upload_prekey_bundle(newer) } returns true

        runCatching { asking.upload_prekey_bundle(older) }
        assertEquals(1, waiting().size)
        asking.upload_prekey_bundle(newer)
        account_proof_prompts.serve("account_1", ReauthProofRequest("hash"))

        coVerify(exactly = 2) { api.upload_prekey_bundle(any()) }
        assertTrue(waiting().isEmpty())
    }

    @Test
    fun `a storage key change while waiting sends nothing`() = runTest {
        var mark = "before"
        val asking = OwnerBoundRatchetApi(api, waiting_source { mark })
        val request = ResealEcPrekeySecretRequest("secret", "nonce")
        coEvery { api.put_ec_prekey_secret(1, request) } throws refusal

        runCatching { asking.put_ec_prekey_secret(1, request) }
        mark = "after"
        account_proof_prompts.serve("account_1", ReauthProofRequest("hash"))

        coVerify(exactly = 1) { api.put_ec_prekey_secret(1, any()) }
        assertTrue(waiting().isEmpty())
    }

    @Test
    fun `an unreadable key state while waiting sends nothing`() = runTest {
        val source = waiting_source()
        every { source.state_mark() } returns null
        val asking = OwnerBoundRatchetApi(api, source)
        val request = ResealEcPrekeySecretRequest("secret", "nonce")
        coEvery { api.put_ec_prekey_secret(1, request) } throws refusal

        runCatching { asking.put_ec_prekey_secret(1, request) }
        account_proof_prompts.serve("account_1", ReauthProofRequest("hash"))

        coVerify(exactly = 1) { api.put_ec_prekey_secret(1, any()) }
        assertTrue(waiting().isEmpty())
    }

    @Test
    fun `reading the key state zeroes the copies it takes`() {
        val data_kek = ByteArray(32) { 7 }
        val passphrase = ByteArray(16) { 9 }
        val store = mockk<SessionKeyStore>()
        every { store.get_data_kek() } returns data_kek
        every { store.get_passphrase() } returns passphrase
        every { store.account_session_epoch() } returns 1L
        every { store.get_ratchet_identity_public_b64() } returns "identity"
        every { store.get_account_keks() } returns emptyList()

        assertNotNull(PublishOwnerSource(store, null).state_mark())
        assertTrue(data_kek.all { it == 0.toByte() })
        assertTrue(passphrase.all { it == 0.toByte() })
    }

    @Test
    fun `uploading a key again drops the waiting delete for its id`() = runTest {
        val asking = OwnerBoundRatchetApi(api, waiting_source())
        coEvery { api.delete_ec_prekey(7) } throws refusal
        coEvery { api.upload_ec_prekeys(any()) } returns true

        runCatching { asking.delete_ec_prekey(7) }
        assertEquals(1, waiting().size)
        asking.upload_ec_prekeys(UploadEcPrekeysRequest(listOf(mockk { every { key_id } returns 7 })))

        assertTrue(waiting().isEmpty())
    }

    @Test
    fun `a refused secret reseal is retried with the password hash`() = runTest {
        val request = ResealEcPrekeySecretRequest("secret", "nonce")
        coEvery { api.put_ec_prekey_secret(1, request) } throws refusal
        coEvery { api.put_ec_prekey_secret(1, request.copy(password_hash = "hash")) } returns true

        assertTrue(guarded.put_ec_prekey_secret(1, request))
    }

    @Test
    fun `a refused prekey delete is retried with the password hash`() = runTest {
        val proof = slot<DeleteEcPrekeyRequest>()
        coEvery { api.delete_ec_prekey(1) } throws refusal
        coEvery { api.delete_ec_prekey_with_proof(1, capture(proof)) } returns true

        assertTrue(guarded.delete_ec_prekey(1))

        assertEquals("hash", proof.captured.password_hash)
        coVerify(exactly = 1) { api.delete_ec_prekey_with_proof(1, any()) }
    }
}
