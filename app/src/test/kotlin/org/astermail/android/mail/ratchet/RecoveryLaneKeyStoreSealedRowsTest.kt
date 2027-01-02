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
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.astermail.android.api.ratchet.EnvelopeCapabilityResponse
import org.astermail.android.api.ratchet.OwnLaneKeyRow
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.ReportEnvelopeCapabilityRequest
import org.astermail.android.crypto.ratchet.AddressIdentity
import org.astermail.android.crypto.ratchet.AddressKeySource
import org.astermail.android.crypto.ratchet.OwnLaneIdentity
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.crypto.ratchet.RecoveryLaneKey
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class RecoveryLaneKeyStoreSealedRowsTest {
    private class SealCase(val json: JSONObject) {
        val jwk: String = json.getString("identity_jwk")
        val public: String = json.getString("identity_public")
        val id: Long = json.getLong("lane_key_id")
        val form: String? = if (json.isNull("address_form")) null else json.getString("address_form")
        val row = OwnLaneKeyRow(json.getString("record"), json.getString("sealed_private"))
        val seed: String = vault().getString("ratchet_pq_identity_seed")

        fun vault(): JSONObject = JSONObject(json.getJSONObject("vault").toString())
    }

    private val cases: List<SealCase> = JSONObject(
        checkNotNull(javaClass.classLoader?.getResourceAsStream("lane_storage_seal_vectors.json"))
            .bufferedReader()
            .use { it.readText() },
    ).getJSONArray("cases").let { array -> (0 until array.length()).map { SealCase(array.getJSONObject(it)) } }
    private val other_seed = java.util.Base64.getEncoder().encodeToString(ByteArray(64) { 9 })
    private val api = mockk<RatchetApi>()
    private val session = mockk<SessionKeyStore>(relaxed = true)
    private var now = 1_798_000_000_000L

    private fun serve(vararg rows: OwnLaneKeyRow): RecoveryLaneKeyStore {
        coEvery { api.fetch_own_lane_keys(any()) } returns rows.toList()
        coEvery { api.put_lane_key(any()) } returns true
        return RecoveryLaneKeyStore(api, session).also {
            it.use_clock { now }
            it.use_server_vault { null }
            for (case in cases) it.note_address_rows_tried(it.begin_address_round(), case.public)
        }
    }

    private fun hold(vault: JSONObject) {
        fun text(name: String): String? = vault.optString(name, "").takeIf { it.isNotEmpty() }
        every { session.get_ratchet_identity_jwk() } returns text("ratchet_identity_key")
        every { session.get_ratchet_identity_public_b64() } returns text("ratchet_identity_public")
        every { session.get_ratchet_signed_prekey_jwk() } returns text("ratchet_signed_prekey")
        every { session.get_ratchet_signed_prekey_public_b64() } returns text("ratchet_signed_prekey_public")
        every { session.get_ratchet_pq_identity_secret() } returns
            (text("ratchet_pq_identity_key") ?: text("ratchet_pq_identity_seed")?.let { expand_pq_identity_secret(it) })
        every { session.get_ratchet_previous_keys_json() } returns
            vault.optJSONArray("ratchet_previous_keys")?.toString()
    }

    private fun with_other_pair(case: SealCase, vararg previous: JSONObject): JSONObject = case.vault()
        .put("ratchet_pq_identity_seed", other_seed)
        .put("ratchet_previous_keys", JSONArray(previous.toList()))

    private fun history_entry(case: SealCase): JSONObject = case.vault().also { it.remove("ratchet_previous_keys") }

    private fun expanded_entry(case: SealCase): JSONObject = history_entry(case).also {
        it.remove("ratchet_pq_identity_seed")
        it.put("ratchet_pq_identity_key", expand_pq_identity_secret(case.seed))
    }

    private fun vaults_holding_the_secret(case: SealCase): Map<String, JSONObject> = mapOf(
        "current pair" to case.vault(),
        "replaced pair" to with_other_pair(case, history_entry(case)),
        "replaced expanded pair" to with_other_pair(case, expanded_entry(case)),
        "seed-only entry" to with_other_pair(case, JSONObject().put("ratchet_pq_identity_seed", case.seed)),
        "unreadable values" to with_other_pair(
            case,
            JSONObject().put("ratchet_pq_identity_key", "%").put("ratchet_pq_identity_seed", "%"),
            JSONObject().put("ratchet_pq_identity_key", "AAAA").put("ratchet_pq_identity_seed", case.seed),
        ).put("ratchet_pq_identity_key", "%"),
    )

    private suspend fun RecoveryLaneKeyStore.open(case: SealCase, jwk: String = case.jwk, form: String? = case.form) =
        own_lane_key_secret(jwk, case.public, case.id, form)

    @Before
    fun clear_cache() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            val text = firstArg<String>()
            if (secondArg<Int>() and android.util.Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlDecoder().decode(text.trimEnd('='))
            } else {
                java.util.Base64.getDecoder().decode(text)
            }
        }
        every { android.util.Base64.encodeToString(any<ByteArray>(), any()) } answers {
            val bytes = firstArg<ByteArray>()
            if (secondArg<Int>() and android.util.Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            } else {
                java.util.Base64.getEncoder().encodeToString(bytes)
            }
        }
        RecoveryLaneKeyStore.clear()
    }

    @After
    fun release_mocks() {
        RecoveryLaneKeyStore.clear()
        unmockkStatic(android.util.Base64::class)
    }

    @Test
    fun `the reported version opens every shared row`() = runTest {
        assertEquals(setOf(true, false), cases.map { it.form == null }.toSet())
        for (case in cases) {
            val sealed = RatchetCrypto.b64_decode(case.row.sealed_private)
            assertEquals(EnvelopeCapabilityReporter.RECOVERY_LANE_VERSION, sealed[0].toInt())
            for ((name, vault) in vaults_holding_the_secret(case)) {
                RecoveryLaneKeyStore.clear()
                hold(vault)
                val secret = serve(case.row).open(case)
                assertNotNull(name, secret)
                assertEquals(
                    case.json.getString("lane_ec_private"),
                    RatchetCrypto.b64_encode(checkNotNull(secret).ec_private),
                )
            }
        }
    }

    @Test
    fun `the reloaded vault opens a row the held keys cannot`() = runTest {
        for (case in cases) {
            for ((name, vault) in vaults_holding_the_secret(case)) {
                RecoveryLaneKeyStore.clear()
                hold(with_other_pair(case))
                val store = serve(case.row)
                store.use_server_vault { vault }
                assertNotNull(name, store.open(case))
            }
        }
    }

    @Test
    fun `a derived address key set carries its form`() {
        for (case in cases) {
            val form = case.form ?: continue
            val vault = case.vault()
            val source = AddressKeySource(
                identity_jwk = vault.getString("ratchet_identity_key"),
                identity_public = vault.getString("ratchet_identity_public"),
                signed_prekey_jwk = vault.getString("ratchet_signed_prekey"),
                signed_prekey_public = vault.getString("ratchet_signed_prekey_public"),
                pq_identity_seed = case.seed,
            )
            val derived = checkNotNull(AddressIdentity.derive_key_set(source, form))
            assertEquals(case.public, derived.identity_public)
            assertEquals(form, derived.address_form)
        }
    }

    @Test
    fun `a failed row is tried again when any input changes`() = runTest {
        for (case in cases) {
            hold(case.vault())
            assertNull(serve(case.row).open(case, jwk = "{}"))
            assertNotNull(serve(case.row).open(case))

            RecoveryLaneKeyStore.clear()
            hold(with_other_pair(case))
            assertNull(serve(case.row).open(case))
            hold(case.vault())
            assertNotNull(serve(case.row).open(case))

            if (case.form != null) {
                RecoveryLaneKeyStore.clear()
                assertNull(serve(case.row).open(case, form = null))
                assertNotNull(serve(case.row).open(case))
            }
        }
    }

    @Test
    fun `the attempt id covers the record and every secret`() {
        val case = cases.first()
        val own = OwnLaneIdentity(case.jwk, case.public, case.form)
        val secrets = LaneStorageSecrets.of_vault(case.vault())
        val id = secrets.attempt_id(own, "record", "sealed")
        assertEquals(id, LaneStorageSecrets.of_vault(case.vault()).attempt_id(own, "record", "sealed"))
        val others = listOf(
            secrets.attempt_id(own, "changed", "sealed"),
            secrets.attempt_id(own, "record", "changed"),
            secrets.attempt_id(own.copy(identity_jwk = "changed"), "record", "sealed"),
            secrets.attempt_id(own.copy(address_form = "a@example.org"), "record", "sealed"),
            LaneStorageSecrets.of_vault(with_other_pair(case)).attempt_id(own, "record", "sealed"),
            LaneStorageSecrets.of_vault(
                case.vault().put("ratchet_previous_keys", JSONArray().put(history_entry(case))),
            ).attempt_id(own, "record", "sealed"),
        )
        assertEquals(others.size, (others - id).toSet().size)
    }

    @Test
    fun `asks for the vault again thirty seconds after a failed reload`() = runTest {
        val case = cases.first()
        hold(with_other_pair(case))
        val store = serve(case.row)
        var reloads = 0
        store.use_server_vault { if (++reloads == 1) error("offline") else case.vault() }
        assertNull(store.open(case))
        now += 29_000L
        assertNull(store.open(case))
        assertEquals(1, reloads)
        now += 2_000L
        assertNotNull(store.open(case))
    }

    @Test
    fun `secrets from a reloaded vault are released after a minute`() = runTest {
        val case = cases.first()
        val field = RecoveryLaneKeyStore::class.java.getDeclaredField("reloaded").also { it.isAccessible = true }
        val scheduled = mutableListOf<Pair<Long, () -> Unit>>()
        hold(with_other_pair(case))
        val store = serve(case.row)
        store.use_timer { wait_ms, action -> scheduled.add(wait_ms to action) }
        store.use_server_vault { case.vault() }

        assertNotNull(store.open(case))
        assertNotNull(field.get(null))
        assertEquals(listOf(60_000L), scheduled.map { it.first })

        scheduled.single().second()
        assertNull(field.get(null))
    }

    private fun identity_sealed_row(case: SealCase): OwnLaneKeyRow {
        val built = RecoveryLaneKey.generate(case.jwk, case.public, now / 1000)
        return OwnLaneKeyRow(built.record, RecoveryLaneKey.seal_private(case.jwk, built.record, built.secret))
    }

    private suspend fun reported_version(case: SealCase, vararg rows: OwnLaneKeyRow): Int? {
        RecoveryLaneKeyStore.clear()
        val store = serve(*rows)
        val request = slot<ReportEnvelopeCapabilityRequest>()
        coEvery { api.report_envelope_capability(capture(request)) } returns null
        val service = RatchetBootstrapService(
            session,
            api,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            lane_key_store = { store },
        ).also { it.lane_report_scope = TestScope() }
        withContext(PublishOwner("user-a") { "user-a" }) {
            call_private_suspend(service, "report_capability", "user-a", case.public, "", true, false)
        }
        return request.captured.recovery_lane_version
    }

    @Test
    fun `an unreadable sealed row is not reported as supported`() = runTest {
        val case = cases.first { it.form == null }
        hold(case.vault())
        assertEquals(3, reported_version(case, case.row, identity_sealed_row(case)))
        hold(with_other_pair(case))
        assertEquals(2, reported_version(case, case.row, identity_sealed_row(case)))
    }

    @Test
    fun `an unreadable address row lowers the reported version until it opens`() = runTest {
        val account = cases.first { it.form == null }
        val address = cases.first { it.form != null }
        val row = identity_sealed_row(account)
        val readable = address.vault()
        hold(readable)
        assertEquals(3, serve(row).readable_version(account.jwk, account.public))

        RecoveryLaneKeyStore.clear()
        hold(with_other_pair(address))
        assertNull(serve(address.row).open(address))
        assertEquals(2, serve(row).readable_version(account.jwk, account.public))

        hold(readable)
        assertNotNull(serve(address.row).open(address))
        now += 61_000L
        assertEquals(3, serve(row).readable_version(account.jwk, account.public))
    }

    private fun saved_reports(): android.content.Context {
        val values = HashMap<String, String?>()
        val editor = mockk<android.content.SharedPreferences.Editor>(relaxed = true)
        every { editor.putString(any(), any()) } answers {
            values[firstArg()] = secondArg()
            editor
        }
        val prefs = mockk<android.content.SharedPreferences>(relaxed = true)
        every { prefs.edit() } returns editor
        every { prefs.getString(any(), any()) } answers { values[firstArg()] ?: secondArg() }
        return mockk<android.content.Context>(relaxed = true).also {
            every { it.getSharedPreferences(any(), any()) } returns prefs
        }
    }

    private fun TestScope.reporting_service(store: RecoveryLaneKeyStore, sent: MutableList<Int?>): RatchetBootstrapService {
        every { session.get_user_id() } returns "user-a"
        coEvery { api.report_envelope_capability(any()) } answers {
            sent.add(firstArg<ReportEnvelopeCapabilityRequest>().recovery_lane_version)
            EnvelopeCapabilityResponse(success = true)
        }
        val tokens = mockk<org.astermail.android.storage.TokenStore>(relaxed = true)
        every { tokens.refresh_token } returns null
        every { tokens.access_token } returns null
        return RatchetBootstrapService(
            session,
            api,
            mockk(relaxed = true),
            mockk(relaxed = true),
            saved_reports(),
            mockk(relaxed = true),
            mockk(relaxed = true),
            tokens,
            lane_key_store = { store },
        ).also { it.lane_report_scope = backgroundScope }
    }

    @Test
    fun `a changed version is reported once in each direction`() = runTest {
        val account = cases.first { it.form == null }
        val address = cases.first { it.form != null }
        val pq_public = checkNotNull(verified_pq_public(expand_pq_identity_secret(account.seed)))
        every { session.get_ratchet_pq_identity_public() } returns pq_public
        hold(account.vault())
        val store = serve(identity_sealed_row(account))
        val sent = mutableListOf<Int?>()
        val service = reporting_service(store, sent)
        withContext(PublishOwner("user-a") { "user-a" }) {
            call_private_suspend(service, "report_capability", "user-a", account.public, pq_public, false, false)
        }
        assertEquals(listOf(3), sent)

        hold(with_other_pair(account))
        coEvery { api.fetch_own_lane_keys(address.public) } returns listOf(address.row)
        repeat(3) { assertNull(store.open(address)) }
        advanceTimeBy(900_000L)
        runCurrent()
        assertEquals(listOf(3, 2), sent)

        hold(account.vault())
        repeat(3) { assertNotNull(store.open(address)) }
        advanceTimeBy(900_000L)
        runCurrent()
        assertEquals(listOf(3, 2, 3), sent)
    }

    private fun recheck(service: RatchetBootstrapService, at_ms: Long) {
        RatchetBootstrapService::class.java
            .getDeclaredMethod("recheck_lane_version", String::class.java, Long::class.javaPrimitiveType)
            .also { it.isAccessible = true }
            .invoke(service, "user-a", at_ms)
    }

    @Test
    fun `a row that became readable raises the version without being opened`() = runTest {
        val account = cases.first { it.form == null }
        val address = cases.first { it.form != null }
        val pq_public = checkNotNull(verified_pq_public(expand_pq_identity_secret(account.seed)))
        every { session.get_ratchet_pq_identity_public() } returns pq_public
        hold(with_other_pair(account))
        val store = serve(identity_sealed_row(account))
        coEvery { api.fetch_own_lane_keys(address.public) } returns listOf(address.row)
        assertNull(store.open(address))
        val sent = mutableListOf<Int?>()
        val service = reporting_service(store, sent)
        withContext(PublishOwner("user-a") { "user-a" }) {
            call_private_suspend(service, "report_capability", "user-a", account.public, pq_public, false, false)
        }
        assertEquals(listOf(2), sent)

        hold(account.vault())
        recheck(service, now)
        advanceTimeBy(900_000L)
        runCurrent()
        assertEquals(listOf(2, 3), sent)
        coVerify(exactly = 1) { api.fetch_own_lane_keys(address.public) }
    }

    @Test
    fun `a report that failed three times is sent again at the next check`() = runTest {
        val account = cases.first { it.form == null }
        val pq_public = checkNotNull(verified_pq_public(expand_pq_identity_secret(account.seed)))
        every { session.get_ratchet_pq_identity_public() } returns pq_public
        hold(account.vault())
        val store = serve(identity_sealed_row(account))
        val sent = mutableListOf<Int?>()
        val service = reporting_service(store, sent)
        var is_offline = true
        coEvery { api.report_envelope_capability(any()) } answers {
            sent.add(firstArg<ReportEnvelopeCapabilityRequest>().recovery_lane_version)
            if (is_offline) null else EnvelopeCapabilityResponse(success = true)
        }
        withContext(PublishOwner("user-a") { "user-a" }) {
            call_private_suspend(service, "report_capability", "user-a", account.public, pq_public, false, false)
        }
        recheck(service, now)
        advanceTimeBy(900_000L)
        runCurrent()
        assertEquals(listOf(3, 3, 3, 3), sent)

        is_offline = false
        recheck(service, now + 599_999L)
        advanceTimeBy(900_000L)
        runCurrent()
        assertEquals(4, sent.size)
        recheck(service, now + 600_000L)
        advanceTimeBy(900_000L)
        runCurrent()
        assertEquals(listOf(3, 3, 3, 3, 3), sent)
        recheck(service, now + 1_200_000L)
        advanceTimeBy(900_000L)
        runCurrent()
        assertEquals(5, sent.size)
    }

    @Test
    fun `the version stays at two until the address rows were tried`() = runTest {
        val account = cases.first { it.form == null }
        hold(account.vault())
        val store = serve(identity_sealed_row(account))
        assertEquals(3, store.readable_version(account.jwk, account.public))
        val earlier = store.begin_address_round()
        RecoveryLaneKeyStore.clear()
        assertEquals(2, store.readable_version(account.jwk, account.public))
        assertFalse(store.is_version_known(account.public))
        store.note_address_rows_tried(earlier, account.public)
        assertEquals(2, store.readable_version(account.jwk, account.public))
        store.note_address_rows_tried(store.begin_address_round(), account.public)
        assertEquals(3, store.readable_version(account.jwk, account.public))
    }

    @Test
    fun `an unknown version is not reported as a change`() = runTest {
        val sent = mutableListOf<Int?>()
        coEvery { api.report_envelope_capability(any()) } answers {
            sent.add(firstArg<ReportEnvelopeCapabilityRequest>().recovery_lane_version)
            EnvelopeCapabilityResponse(success = true)
        }
        val reporter = EnvelopeCapabilityReporter(
            SharedPrefsEnvelopeCapabilityStore(saved_reports()),
            api,
            now_ms = { now },
        )
        suspend fun report(version: Int, is_known: Boolean) = reporter.report_if_due(
            "user-a",
            null,
            recovery_lane_version = version,
            is_lane_version_known = is_known,
        )
        report(3, true)
        report(2, false)
        now += EnvelopeCapabilityReporter.REPORT_INTERVAL_MS
        report(2, false)
        assertEquals(listOf(3), sent)
        now += EnvelopeCapabilityReporter.UNKNOWN_VERSION_WAIT_MS
        report(2, false)
        assertEquals(listOf(3, 2), sent)
    }

    @Test
    fun `a removed address or an older identity does not lower the version`() = runTest {
        val account = cases.first { it.form == null }
        val address = cases.first { it.form != null }
        hold(with_other_pair(address))
        val store = serve(address.row)
        assertNull(store.open(address))
        coEvery { api.fetch_own_lane_keys(account.public) } returns listOf(identity_sealed_row(account))
        assertEquals(2, store.readable_version(account.jwk, account.public))

        store.set_deleted_address_forms(setOf(checkNotNull(address.form)))
        assertEquals(3, store.readable_version(account.jwk, account.public))
        store.set_deleted_address_forms(emptySet())
        assertEquals(2, store.readable_version(account.jwk, account.public))

        val replaced = RatchetCrypto.generate_p256_keypair()
        val x = RatchetCrypto.b64url_encode(replaced.public_raw.copyOfRange(1, 33))
        val y = RatchetCrypto.b64url_encode(replaced.public_raw.copyOfRange(33, 65))
        val d = RatchetCrypto.b64url_encode(RatchetCrypto.private_to_raw_d(replaced.private_key))
        every { session.get_ratchet_identity_jwk() } returns
            JSONObject().put("kty", "EC").put("crv", "P-256").put("x", x).put("y", y).put("d", d).toString()
        every { session.get_ratchet_identity_public_b64() } returns RatchetCrypto.b64_encode(replaced.public_raw)
        assertEquals(3, store.readable_version(account.jwk, account.public))
    }

    @Test
    fun `work that ends after a sign-out leaves nothing behind`() = runTest {
        fun held(name: String): Any? =
            RecoveryLaneKeyStore::class.java.getDeclaredField(name).also { it.isAccessible = true }.get(null)
        for (vault in listOf(cases.first().vault(), null)) {
            val case = cases.first()
            RecoveryLaneKeyStore.clear()
            hold(with_other_pair(case))
            val answer = CompletableDeferred<JSONObject?>()
            val store = serve(case.row)
            store.use_timer { _, _ -> }
            store.use_server_vault { answer.await() }
            val pending = async { store.open(case) }
            runCurrent()
            RecoveryLaneKeyStore.clear()
            answer.complete(vault)
            pending.await()
            assertNull(held("reloaded"))
            for (name in listOf("unreadable", "missed_rows", "own_secrets", "own_rows")) {
                assertEquals(name, 0, (held(name) as Map<*, *>).size)
            }
            assertEquals(0, (held("unopened") as Collection<*>).size)
        }
    }

    @Test
    fun `unreadable rows of several identities share one vault request`() = runTest {
        hold(with_other_pair(cases.first()))
        val store = serve()
        for (case in cases) coEvery { api.fetch_own_lane_keys(case.public) } returns listOf(case.row)
        store.use_timer { _, _ -> }
        var reloads = 0
        store.use_server_vault {
            reloads += 1
            with_other_pair(cases.first())
        }
        repeat(3) { for (case in cases) assertNull(store.open(case)) }
        assertEquals(1, reloads)
        repeat(4) {
            now += 61_000L
            for (case in cases) assertNull(store.open(case))
        }
        assertEquals(1, reloads)
        now += 600_000L
        for (case in cases) assertNull(store.open(case))
        assertEquals(2, reloads)
    }

    @Test
    fun `sealed rows are reported only with a valid ML-KEM secret`() = runTest {
        val case = cases.first { it.form == null }
        val row = identity_sealed_row(case)
        hold(case.vault())
        assertEquals(3, reported_version(case, row))
        val damaged = RatchetCrypto.b64_decode(checkNotNull(expand_pq_identity_secret(case.seed)))
        damaged[7] = (damaged[7].toInt() xor 1).toByte()
        hold(case.vault().put("ratchet_pq_identity_key", RatchetCrypto.b64_encode(damaged)))
        assertEquals(2, reported_version(case, row))
        hold(case.vault().also { it.remove("ratchet_pq_identity_seed") })
        assertEquals(2, reported_version(case, row))
    }

    @Test
    fun `a sealed own row counts as current and publishes nothing`() = runTest {
        for (case in cases) {
            RecoveryLaneKeyStore.clear()
            hold(case.vault())
            assertFalse(serve(case.row).ensure_lane_key_current(case.jwk, case.public, case.form))
        }
        coVerify(exactly = 0) { api.put_lane_key(any()) }
    }
}
