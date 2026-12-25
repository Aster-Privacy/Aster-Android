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
import io.ktor.client.plugins.auth.providers.BearerTokens
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.astermail.android.api.ApiClient
import org.astermail.android.api.TokenProvider
import org.astermail.android.api.ratchet.PutStateOutcome
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.RatchetApiImpl
import org.astermail.android.api.ratchet.RatchetStateResponse
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ConversationStateSyncTest {

    private val conversation_id = "conv-state"
    private val device_key = ByteArray(32) { it.toByte() }
    private val sync_key = ByteArray(32) { (it + 50).toByte() }
    private val state_store = mockk<RatchetStateStore>(relaxed = true)
    private val methods = ConcurrentLinkedQueue<String>()
    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        mockkStatic(Base64::class)
        every { Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg<ByteArray>())
        }
        every { Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>())
        }
        every { state_store.derive_sync_keys() } answers {
            RatchetSyncKeys(sync_key.copyOf(), device_key.copyOf(), "user-1")
        }
        every { state_store.retired_state_key_candidates() } returns emptyList()
        coEvery { state_store.sync_floor(any()) } returns 0L
        coEvery { state_store.load(any()) } returns null
        coEvery { state_store.load_archived(any()) } returns emptyList()
        server = MockWebServer()
        server.start()
    }

    @After
    fun teardown() {
        server.shutdown()
        unmockkStatic(Base64::class)
    }

    private fun sample_state(root_key: String): RatchetState = RatchetState(
        conversation_id = conversation_id,
        dh_keypair = RatchetDhKeyPair(public_key = "pub", secret_key = "sec"),
        root_key = root_key,
        send_message_number = 4,
    )

    private fun stored_state(version: Int): RatchetStateResponse {
        val nonce = RatchetCrypto.random_bytes(12)
        val plaintext = RatchetStateContainer.encode(conversation_id, sample_state("remote"), 10L)
            .toByteArray(Charsets.UTF_8)
        return RatchetStateResponse(
            id = "1",
            conversation_id = RatchetCrypto.b64_encode(conversation_id.toByteArray(Charsets.UTF_8)),
            encrypted_state = RatchetCrypto.b64_encode(
                RatchetCrypto.aes_gcm_encrypt(plaintext, device_key, nonce, null),
            ),
            state_nonce = RatchetCrypto.b64_encode(nonce),
            state_version = version,
        )
    }

    private fun ok(version: Int): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(Json.encodeToString(RatchetStateResponse.serializer(), stored_state(version)))

    private fun status(code: Int): MockResponse = MockResponse().setResponseCode(code).setBody("{}")

    private fun serve(vararg reads: MockResponse, write: () -> MockResponse = { ok(8) }) {
        val queued = ConcurrentLinkedQueue(reads.toList())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.path.orEmpty().startsWith("/api/crypto/v1/ratchet/state")) return status(204)
                methods.add(request.method.orEmpty())
                if (request.method != "GET") return write()
                val next = if (queued.size > 1) queued.poll() else queued.peek()
                return next!!.clone()
            }
        }
    }

    private fun api(): RatchetApi {
        val token_provider = object : TokenProvider {
            override suspend fun load(): BearerTokens? = BearerTokens("access", "refresh")
            override suspend fun refresh(): BearerTokens? = BearerTokens("access", "refresh")
            override suspend fun clear() {}
        }
        return RatchetApiImpl(
            ApiClient(
                base_url = server.url("/").toString().trimEnd('/'),
                token_provider = token_provider,
                allow_cleartext_for_test = true,
            ),
        )
    }

    private fun assert_local_state_untouched() {
        coVerify(exactly = 0) { state_store.save(any()) }
        coVerify(exactly = 0) { state_store.delete(any()) }
        coVerify(exactly = 0) { state_store.raise_sync_floor(any(), any()) }
    }

    private fun assert_first_read_stops_the_upload(answer: MockResponse) = runBlocking {
        serve(answer)

        assertFalse(RatchetStateSyncer(state_store, api()).sync(conversation_id, sample_state("local")))

        assertEquals(listOf("GET"), methods.toList())
        assert_local_state_untouched()
    }

    @Test
    fun `a second read that fails sends no upload and keeps the local state`() = runBlocking {
        serve(ok(7), status(503))

        assertFalse(RatchetStateSyncer(state_store, api()).sync(conversation_id, sample_state("local")))

        assertEquals(listOf("GET", "GET"), methods.toList())
        assert_local_state_untouched()
    }

    @Test
    fun `the next sync after a failed read merges and uploads`() = runBlocking {
        serve(ok(7), status(503), ok(7))
        val syncer = RatchetStateSyncer(state_store, api())

        assertFalse(syncer.sync(conversation_id, sample_state("local")))
        assertTrue(syncer.sync(conversation_id, sample_state("local")))

        assertEquals(listOf("GET", "GET", "GET", "GET", "PUT"), methods.toList())
        coVerify(exactly = 1) { state_store.save(any()) }
    }

    @Test
    fun `an unavailable first read sends no upload`() = assert_first_read_stops_the_upload(status(503))

    @Test
    fun `a throttled first read sends no upload`() = assert_first_read_stops_the_upload(status(429))

    @Test
    fun `an unreadable first read sends no upload`() = assert_first_read_stops_the_upload(
        MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody("""{"other":1}"""),
    )

    @Test
    fun `a missing state is still saved for the first time`() = runBlocking {
        serve(status(404), write = { ok(1) })

        assertTrue(RatchetStateSyncer(state_store, api()).sync(conversation_id, sample_state("local")))

        assertEquals(listOf("GET", "POST"), methods.toList())
        coVerify(exactly = 1) { state_store.raise_sync_floor(conversation_id, any()) }
    }

    @Test
    fun `a throttled read is not repeated for every message`() = runBlocking {
        serve(status(429))
        val syncer = RatchetStateSyncer(state_store, api())

        assertNull(syncer.fetch_from_server(conversation_id))
        assertNull(syncer.fetch_from_server(conversation_id))

        assertEquals(listOf("GET"), methods.toList())
    }

    @Test
    fun `an unconfirmed upload is kept while the server is unavailable`() = runBlocking {
        serve(status(503))
        val vault = mockk<RatchetSyncVault>(relaxed = true)
        coEvery { vault.unconfirmed() } returns mapOf(conversation_id to 9L)

        RatchetStateSyncer(state_store, api(), vault, SyncFormatGate.never).settle_intents()

        assertEquals(listOf("GET"), methods.toList())
        coVerify(exactly = 0) { vault.drop_intent(any(), any()) }
    }

    @Test
    fun `a sync after settling an upload still merges first`() = runBlocking {
        serve(ok(7))
        val vault = mockk<RatchetSyncVault>(relaxed = true)
        coEvery { vault.unconfirmed() } returns mapOf(conversation_id to 9L)
        coEvery { vault.read() } returns RatchetVaultFloors.empty
        val syncer = RatchetStateSyncer(state_store, api(), vault, SyncFormatGate.never)

        syncer.settle_intents()
        assertTrue(syncer.sync(conversation_id, sample_state("local")))

        assertEquals(listOf("GET", "GET", "GET", "PUT"), methods.toList())
        coVerify(exactly = 1) { state_store.save(any()) }
    }

    @Test
    fun `a canceled read does not let the next sync skip the merge`() = runBlocking {
        val ratchet_api = mockk<RatchetApi>()
        var reads = 0
        coEvery { ratchet_api.fetch_state(any()) } answers {
            reads += 1
            if (reads == 2) throw CancellationException("stopped")
            stored_state(7)
        }
        coEvery { ratchet_api.put_state(any(), any(), any(), any()) } returns PutStateOutcome.Success(stored_state(8))
        val syncer = RatchetStateSyncer(state_store, ratchet_api)

        val first = runCatching { syncer.sync(conversation_id, sample_state("local")) }
        assertTrue(first.exceptionOrNull() is CancellationException)
        assertTrue(syncer.sync(conversation_id, sample_state("local")))

        assertEquals(4, reads)
        coVerify(exactly = 1) { state_store.save(any()) }
    }
}
