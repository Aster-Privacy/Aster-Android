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

package org.astermail.android.auth

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.ApiError
import org.astermail.android.api.keys.AccountKeyCapabilityFlags
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.recovery.CodesStatusResponse
import org.astermail.android.api.recovery.CompleteRecoveryRequest
import org.astermail.android.api.recovery.CompleteRecoveryResponse
import org.astermail.android.api.recovery.ConsumeInactiveKeySetRequest
import org.astermail.android.api.recovery.ConsumeInactiveKeySetResponse
import org.astermail.android.api.recovery.DeleteDeviceSecretsRequest
import org.astermail.android.api.recovery.DeviceSecretEntry
import org.astermail.android.api.recovery.DeviceSecretsResponse
import org.astermail.android.api.recovery.FetchDeviceSecretsRequest
import org.astermail.android.api.recovery.FetchInactiveKeySetRequest
import org.astermail.android.api.recovery.FetchInactiveKeySetResponse
import org.astermail.android.api.recovery.InactiveKeySetInfo
import org.astermail.android.api.recovery.InitiateEmailRecoveryRequest
import org.astermail.android.api.recovery.InitiateEmailRecoveryResponse
import org.astermail.android.api.recovery.InitiateRecoveryRequest
import org.astermail.android.api.recovery.InitiateRecoveryResponse
import org.astermail.android.api.recovery.ListInactiveKeySetsResponse
import org.astermail.android.api.recovery.PutDeviceSecretRequest
import org.astermail.android.api.recovery.PutDeviceSecretResponse
import org.astermail.android.api.recovery.RecoveryApi
import org.astermail.android.api.recovery.RecoveryMethodsResponse
import org.astermail.android.api.recovery.SaveRecoveryBackupRequest
import org.astermail.android.api.recovery.SaveRecoveryBackupResponse
import org.astermail.android.api.recovery.VerifyCodesStepUpRequest
import org.astermail.android.api.recovery.VerifyCodesStepUpResponse
import org.astermail.android.crypto.AES_GCM_NONCE_BYTES
import org.astermail.android.crypto.AesGcm
import org.astermail.android.crypto.hkdf_sha256
import org.astermail.android.crypto.PgpDecryptor
import org.astermail.android.crypto.PgpEncryptor
import org.astermail.android.crypto.PgpKeyGenerator
import org.astermail.android.crypto.PgpKeyPairResult
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test

private class SoftwareDeviceRecoveryKey(private val key: ByteArray) : DeviceRecoveryKey {
    private val random = SecureRandom()

    override fun seal(plaintext: ByteArray, aad: ByteArray): DeviceSealedBytes {
        val iv = ByteArray(12).also { random.nextBytes(it) }
        return DeviceSealedBytes(iv, AesGcm.encrypt(key, iv, plaintext, aad))
    }

    override fun open(iv: ByteArray, ciphertext: ByteArray, aad: ByteArray): ByteArray =
        AesGcm.decrypt(key, iv, ciphertext, aad)
}

private class FakeKeyProvider(var key: DeviceRecoveryKey?) : DeviceRecoveryKeyProvider {
    var unavailable = false
    var generated = 0

    override fun load(create: Boolean): DeviceRecoveryKeyLoad {
        if (unavailable) return DeviceRecoveryKeyLoad.Unavailable
        val existing = key
        if (existing != null) return DeviceRecoveryKeyLoad.Ready(existing, created = false)
        if (!create) return DeviceRecoveryKeyLoad.Missing
        generated += 1
        val fresh = SoftwareDeviceRecoveryKey(ByteArray(32) { (40 + generated).toByte() })
        key = fresh
        return DeviceRecoveryKeyLoad.Ready(fresh, created = true)
    }
}

private class InMemoryStateStore : DeviceRecoveryStateStore {
    val attempts = mutableMapOf<String, Map<String, DeviceRecoveryAttempt>>()
    val not_before = mutableMapOf<String, Long>()
    val forget_wait = mutableMapOf<String, Long>()
    val legacy_retired = mutableSetOf<String>()
    val unbound_retired = mutableSetOf<String>()
    val refused = mutableMapOf<String, Map<String, Long>>()
    val pending = mutableMapOf<String, Set<String>>()
    var pending_write_fails = false

    override fun pending_forgets(user_id: String): Set<String> =
        decode_device_recovery_pending_forgets(pending[user_id]?.let { encode_device_recovery_pending_forgets(it) })

    override fun put_pending_forgets(user_id: String, snapshot_ids: Set<String>): Boolean {
        if (pending_write_fails) return false
        if (snapshot_ids.isEmpty()) pending.remove(user_id) else pending[user_id] = snapshot_ids.toSet()
        return true
    }

    override fun refused_forgets(user_id: String): Map<String, Long> =
        decode_device_recovery_refused_forgets(refused[user_id]?.let { encode_device_recovery_refused_forgets(it) })

    override fun put_refused_forgets(user_id: String, refused: Map<String, Long>) {
        if (refused.isEmpty()) this.refused.remove(user_id) else this.refused[user_id] = refused.toMap()
    }

    override fun attempts(user_id: String): Map<String, DeviceRecoveryAttempt> =
        decode_device_recovery_attempts(attempts[user_id]?.let { encode_device_recovery_attempts(it) })

    override fun put_attempts(user_id: String, attempts: Map<String, DeviceRecoveryAttempt>) {
        if (attempts.isEmpty()) this.attempts.remove(user_id) else this.attempts[user_id] = attempts.toMap()
    }

    override fun refresh_not_before(user_id: String): Long = not_before[user_id] ?: 0L

    override fun put_refresh_not_before(user_id: String, at_ms: Long) {
        if (at_ms <= 0L) not_before.remove(user_id) else not_before[user_id] = at_ms
    }

    override fun forget_not_before(user_id: String): Long = forget_wait[user_id] ?: 0L

    override fun put_forget_not_before(user_id: String, at_ms: Long) {
        if (at_ms <= 0L) forget_wait.remove(user_id) else forget_wait[user_id] = at_ms
    }

    override fun legacy_snapshots_retired(user_id: String): Boolean = user_id in legacy_retired

    override fun retire_legacy_snapshots(user_id: String) {
        legacy_retired.add(user_id)
    }

    override fun unbound_snapshots_retired(user_id: String): Boolean = user_id in unbound_retired

    override fun retire_unbound_snapshots(user_id: String) {
        unbound_retired.add(user_id)
    }

    override fun forget_user(user_id: String) {
        attempts.remove(user_id)
        not_before.remove(user_id)
        forget_wait.remove(user_id)
        legacy_retired.remove(user_id)
        unbound_retired.remove(user_id)
        refused.remove(user_id)
        pending.remove(user_id)
    }
}

private class InMemorySnapshotStore : DeviceSnapshotStore {
    val records = mutableListOf<DeviceSnapshotRecord>()
    var save_fails = false
    var list_oldest_first = false

    override fun list(user_id: String): List<DeviceSnapshotRecord> =
        records.filter { it.user_id == user_id }.sortedByDescending { it.created_at }
            .let { if (list_oldest_first) it.reversed() else it }

    override fun list_all(): List<DeviceSnapshotRecord> = records.sortedByDescending { it.created_at }

    override fun save(record: DeviceSnapshotRecord): Boolean {
        if (save_fails) return false
        records.removeAll { it.user_id == record.user_id && it.snapshot_id == record.snapshot_id }
        records.add(record)
        return true
    }

    override fun delete(user_id: String, snapshot_ids: List<String>) {
        records.removeAll { it.user_id == user_id && it.snapshot_id in snapshot_ids }
    }
}

private class FakeVaultCodec : DeviceRecoveryVaultCodec {
    override fun decrypt_vault(
        encrypted_vault: String,
        vault_nonce: String,
        passphrase: ByteArray,
    ): ByteArray? = runCatching { Base64.getDecoder().decode(encrypted_vault) }.getOrNull()

    override fun password_storage_keys(passphrase: ByteArray, kdf_version: Int): List<String> =
        listOf(Base64.getEncoder().encodeToString(ByteArray(32) { 9 }))
}

private class CommitCall(
    val user_id: String,
    val passphrase: ByteArray,
    val vault_obj: JSONObject,
    val identity_keys: RecoveredIdentityKeys,
    val recovered_keks: List<String>,
    val recovered_ratchet: List<JSONObject>,
    val base_encrypted_vault: String,
)

private class FakeRecoveryApi : RecoveryApi {
    val calls = mutableListOf<String>()
    val puts = mutableListOf<PutDeviceSecretRequest>()
    val deletes = mutableListOf<List<String>>()
    val consumed = mutableListOf<String>()
    val fetched_secret_ids = mutableListOf<List<String>>()
    val secrets = mutableMapOf<String, String>()
    var inactive_sets: List<InactiveKeySetInfo> = emptyList()
    var inactive_vaults = mutableMapOf<String, String>()
    var put_succeeds = true
    var delete_succeeds = true
    var put_rate_limited = false
    var delete_error: ((List<String>) -> Throwable?)? = null
    var list_fails = false

    override suspend fun put_device_recovery_secret(request: PutDeviceSecretRequest): PutDeviceSecretResponse {
        calls.add("put")
        if (put_rate_limited) throw ApiError.RateLimited()
        if (!put_succeeds) throw IllegalStateException("refused")
        puts.add(request)
        secrets[request.snapshot_id] = request.secret
        return PutDeviceSecretResponse(true)
    }

    override suspend fun fetch_device_recovery_secrets(
        request: FetchDeviceSecretsRequest,
    ): DeviceSecretsResponse {
        calls.add("fetch")
        fetched_secret_ids.add(request.snapshot_ids)
        return DeviceSecretsResponse(
            request.snapshot_ids.mapNotNull { id ->
                secrets[id]?.let { DeviceSecretEntry(id, it) }
            },
        )
    }

    override suspend fun delete_device_recovery_secrets(
        request: DeleteDeviceSecretsRequest,
    ): PutDeviceSecretResponse {
        calls.add("delete")
        deletes.add(request.snapshot_ids)
        delete_error?.invoke(request.snapshot_ids)?.let { throw it }
        if (!delete_succeeds) return PutDeviceSecretResponse(false)
        for (id in request.snapshot_ids) secrets.remove(id)
        return PutDeviceSecretResponse(true)
    }

    override suspend fun list_inactive_key_sets(): ListInactiveKeySetsResponse {
        calls.add("list_inactive")
        if (list_fails) throw IllegalStateException("offline")
        return ListInactiveKeySetsResponse(inactive_sets)
    }

    override suspend fun fetch_inactive_key_set(
        request: FetchInactiveKeySetRequest,
    ): FetchInactiveKeySetResponse {
        calls.add("fetch_inactive")
        val vault = inactive_vaults[request.inactive_vault_id] ?: throw IllegalStateException("missing")
        return FetchInactiveKeySetResponse(vault, "bm9uY2U=")
    }

    override suspend fun consume_inactive_key_set(
        request: ConsumeInactiveKeySetRequest,
    ): ConsumeInactiveKeySetResponse {
        calls.add("consume")
        consumed.add(request.inactive_vault_id)
        return ConsumeInactiveKeySetResponse(true)
    }

    override suspend fun initiate(request: InitiateRecoveryRequest): InitiateRecoveryResponse =
        throw UnsupportedOperationException()

    override suspend fun initiate_email(
        request: InitiateEmailRecoveryRequest,
    ): InitiateEmailRecoveryResponse = throw UnsupportedOperationException()

    override suspend fun complete(request: CompleteRecoveryRequest): CompleteRecoveryResponse =
        throw UnsupportedOperationException()

    override suspend fun backup(request: SaveRecoveryBackupRequest): SaveRecoveryBackupResponse =
        throw UnsupportedOperationException()

    override suspend fun unlock_inactive_key_sets_with_code(
        request: org.astermail.android.api.recovery.UnlockInactiveWithCodeRequest,
    ): org.astermail.android.api.recovery.UnlockInactiveWithCodeResponse =
        throw UnsupportedOperationException()

    override suspend fun methods(): RecoveryMethodsResponse = throw UnsupportedOperationException()

    override suspend fun codes_status(): CodesStatusResponse = throw UnsupportedOperationException()

    override suspend fun verify_step_up(
        request: VerifyCodesStepUpRequest,
    ): VerifyCodesStepUpResponse = throw UnsupportedOperationException()
}

class DeviceRecoveryTest {

    private val user_id = "user-1"
    private val old_password = "old password one"
    private val current_password = "current password two"

    private lateinit var recovery_api: FakeRecoveryApi
    private lateinit var keys_api: KeysApi
    private lateinit var session_key_store: SessionKeyStore
    private lateinit var snapshot_store: InMemorySnapshotStore
    private lateinit var key_provider: FakeKeyProvider
    private lateinit var state_store: InMemoryStateStore
    private lateinit var device_recovery: DeviceRecovery

    private val commits = mutableListOf<CommitCall>()
    private var commit_result = true
    private var commit_roundtrip_failed = false
    private var commit_dropped = 0
    private var commit_dropped_ratchet = 0
    private var session_user: String? = user_id
    private var capabilities = AccountKeyCapabilityFlags(
        format_writes = true,
        data_conversion = true,
        device_recovery = true,
    )
    private var vault_json = ""
    private var passphrase = current_password
    private var clock = 1_800_000_000_000L
    private var snapshot_counter = 0
    private var device_id: String? = "device-1"
    private var binding_id: String? = "binding-1"

    companion object {
        private val current_key: PgpKeyPairResult by lazy {
            PgpKeyGenerator.generate("Owner", "owner@astermail.org", "current password two".toCharArray())
        }
        private val archived_key: PgpKeyPairResult by lazy {
            PgpKeyGenerator.generate("Owner", "owner@astermail.org", "old password one".toCharArray())
        }
    }

    private fun vault(identity: String, previous: List<String> = emptyList()): String =
        JSONObject()
            .put("identity_key", identity)
            .put("previous_keys", JSONArray(previous))
            .put("data_kek", "ZGF0YS1rZWs=")
            .toString()

    private fun encoded_vault(): String =
        Base64.getEncoder().encodeToString(vault_json.toByteArray(Charsets.UTF_8))

    private var committed_unswept: List<String> = emptyList()

    @Before
    fun setup() {
        recovery_api = FakeRecoveryApi()
        snapshot_store = InMemorySnapshotStore()
        key_provider = FakeKeyProvider(SoftwareDeviceRecoveryKey(ByteArray(32) { 5 }))
        state_store = InMemoryStateStore()
        vault_json = vault(current_key.armored_private_key)

        keys_api = mockk(relaxed = true)
        coEvery { keys_api.get_account_key_capabilities() } answers { capabilities }

        session_key_store = mockk(relaxed = true)
        every { session_key_store.get_user_id() } answers { session_user }
        every { session_key_store.get_encrypted_vault() } answers { encoded_vault() to "bm9uY2U=" }
        every { session_key_store.get_passphrase() } answers { passphrase.toByteArray(Charsets.UTF_8) }

        device_recovery = DeviceRecovery(
            recovery_api = recovery_api,
            keys_api = keys_api,
            session_key_store = session_key_store,
            snapshot_store = snapshot_store,
            key_provider = key_provider,
            vault_codec = FakeVaultCodec(),
            state_store = state_store,
            commit = DeviceRecoveryCommit { id, pass, vault_obj, identity_keys, keks, ratchet, base_vault, unswept ->
                committed_unswept = unswept
                commits.add(CommitCall(id, pass.copyOf(), vault_obj, identity_keys, keks, ratchet, base_vault))
                RecoveredKeyCommitResult(
                    written = commit_result && !commit_roundtrip_failed,
                    roundtrip_failed = commit_roundtrip_failed,
                    dropped_keks = commit_dropped,
                    dropped_ratchet_keys = commit_dropped_ratchet,
                )
            },
            now_ms = { clock },
            new_snapshot_id = { "snapshot-${++snapshot_counter}" },
            device_id = { device_id },
            binding_id = { binding_id },
        )
    }

    private fun payload(): DeviceSnapshotPayload =
        DeviceSnapshotPayload(
            identity_key = "identity",
            previous_keys = listOf("previous"),
            legacy_identity_keys = listOf("legacy"),
            unlocked_keys = listOf("identity" to "unlocked identity"),
            storage_keys = listOf("a2Vr"),
            ratchet_keys = listOf(JSONObject().put("ratchet_identity_public", "pub")),
            unswept_keks = listOf("dW5zd2VwdA=="),
        )

    private val legacy_open = setOf(DEVICE_SNAPSHOT_FORMAT_V1, DEVICE_SNAPSHOT_FORMAT_V2)

    private fun bound(binding: String? = "binding-1", device: String? = "device-1") =
        DeviceSnapshotBinding(binding, device)

    private fun record(
        sealed: DeviceSealedBytes,
        source_hash: String = "hash-1",
        binding: String = "binding-1",
        snapshot_id: String = "snapshot-1",
        owner: String = user_id,
    ) =
        DeviceSnapshotRecord(
            snapshot_id = snapshot_id,
            user_id = owner,
            source_hash = source_hash,
            created_at = clock,
            iv = sealed.iv,
            sealed = sealed.ciphertext,
            format = DEVICE_SNAPSHOT_FORMAT_V3,
            inner_format = DEVICE_SNAPSHOT_FORMAT_V3,
            binding_id = binding,
        )

    private fun legacy_seal(
        secret: ByteArray,
        key: DeviceRecoveryKey,
        snapshot_id: String,
        source_hash: String,
    ): DeviceSealedBytes {
        val aad = device_snapshot_aad(user_id, snapshot_id, source_hash)
        val inner_key = hkdf_sha256(
            secret,
            snapshot_id.toByteArray(Charsets.UTF_8),
            DEVICE_RECOVERY_INFO.toByteArray(Charsets.UTF_8),
            32,
        )
        val nonce = ByteArray(AES_GCM_NONCE_BYTES) { 7 }
        val inner = AesGcm.encrypt(inner_key, nonce, encode_device_snapshot_payload(payload()), aad)
        return key.seal(nonce + inner, aad)
    }

    private fun legacy_record(snapshot_id: String, source_hash: String, sealed: DeviceSealedBytes) =
        DeviceSnapshotRecord(
            snapshot_id = snapshot_id,
            user_id = user_id,
            source_hash = source_hash,
            created_at = clock,
            iv = sealed.iv,
            sealed = sealed.ciphertext,
        )

    private fun v2_record(
        secret: ByteArray,
        key: DeviceRecoveryKey,
        snapshot_id: String,
        source_hash: String,
        device: String = "device-1",
    ): DeviceSnapshotRecord {
        val aad = device_snapshot_aad_v2(user_id, device, snapshot_id, source_hash, DEVICE_SNAPSHOT_FORMAT_V2)
        val inner_key = hkdf_sha256(
            secret,
            snapshot_id.toByteArray(Charsets.UTF_8),
            DEVICE_RECOVERY_INFO_V2.toByteArray(Charsets.UTF_8),
            32,
        )
        val nonce = ByteArray(AES_GCM_NONCE_BYTES) { 9 }
        val inner = AesGcm.encrypt(inner_key, nonce, encode_device_snapshot_payload(payload()), aad)
        val sealed = key.seal(nonce + inner, aad)
        return DeviceSnapshotRecord(
            snapshot_id = snapshot_id,
            user_id = user_id,
            source_hash = source_hash,
            created_at = clock,
            iv = sealed.iv,
            sealed = sealed.ciphertext,
            format = DEVICE_SNAPSHOT_FORMAT_V2,
            device_id = device,
            inner_format = DEVICE_SNAPSHOT_FORMAT_V2,
        )
    }

    @Test
    fun a_sealed_snapshot_opens_with_its_secret_and_device_key() {
        val key = SoftwareDeviceRecoveryKey(ByteArray(32) { 5 })
        val secret = random_device_secret()
        val meta = DeviceSnapshotMeta(user_id, "binding-1", "snapshot-1", "hash-1")
        val sealed = seal_device_snapshot(payload(), secret, key, meta)

        val opened = open_device_snapshot(record(sealed), secret, key, bound(), emptySet())

        assertNotNull(opened)
        assertEquals("identity", opened!!.identity_key)
        assertEquals(listOf("previous"), opened.previous_keys)
        assertEquals(listOf("legacy"), opened.legacy_identity_keys)
        assertEquals(listOf("identity" to "unlocked identity"), opened.unlocked_keys)
        assertEquals(listOf("a2Vr"), opened.storage_keys)
        assertEquals(listOf("dW5zd2VwdA=="), opened.unswept_keks)
        assertEquals("pub", opened.ratchet_keys.single().getString("ratchet_identity_public"))
    }

    @Test
    fun a_snapshot_never_opens_with_the_wrong_secret_or_device_key_or_metadata() {
        val key = SoftwareDeviceRecoveryKey(ByteArray(32) { 5 })
        val other_key = SoftwareDeviceRecoveryKey(ByteArray(32) { 6 })
        val secret = random_device_secret()
        val other_secret = random_device_secret()
        val sealed = seal_device_snapshot(
            payload(),
            secret,
            key,
            DeviceSnapshotMeta(user_id, "binding-1", "snapshot-1", "hash-1"),
        )

        assertNull(open_device_snapshot(record(sealed), other_secret, key, bound(), legacy_open))
        assertNull(open_device_snapshot(record(sealed), secret, other_key, bound(), legacy_open))
        assertNull(open_device_snapshot(record(sealed, source_hash = "hash-2"), secret, key, bound(), legacy_open))
        assertNull(open_device_snapshot(record(sealed), secret, key, bound(binding = "binding-2"), legacy_open))
        assertNull(
            open_device_snapshot(record(sealed, binding = "binding-2"), secret, key, bound(binding = "binding-2"), legacy_open),
        )
        assertNull(open_device_snapshot(record(sealed), secret, key, bound(binding = null), legacy_open))
        assertNull(open_device_snapshot(record(sealed, snapshot_id = "snapshot-2"), secret, key, bound(), legacy_open))
        assertNull(open_device_snapshot(record(sealed, owner = "user-2"), secret, key, bound(), legacy_open))
    }

    @Test
    fun new_snapshots_are_bound_to_the_install_and_not_the_device_id() {
        val key = SoftwareDeviceRecoveryKey(ByteArray(32) { 5 })
        val secret = random_device_secret()
        val sealed = seal_device_snapshot(payload(), secret, key, DeviceSnapshotMeta(user_id, "binding-1", "snapshot-1", "hash-1"))
        val as_v2 = DeviceSnapshotRecord(
            snapshot_id = "snapshot-1",
            user_id = user_id,
            source_hash = "hash-1",
            created_at = clock,
            iv = sealed.iv,
            sealed = sealed.ciphertext,
            format = DEVICE_SNAPSHOT_FORMAT_V2,
            device_id = "binding-1",
            inner_format = DEVICE_SNAPSHOT_FORMAT_V2,
        )

        assertNull(open_device_snapshot(as_v2, secret, key, bound(device = "binding-1"), legacy_open))
        assertNull(open_device_snapshot(record(sealed), secret, key, bound(binding = "device-1"), legacy_open))
        assertNotNull(open_device_snapshot(record(sealed), secret, key, bound(device = null), emptySet()))
    }

    @Test
    fun the_bound_aad_keeps_field_boundaries() {
        val a = device_snapshot_aad_v3("user|1", "binding", "snap", "hash", DEVICE_SNAPSHOT_FORMAT_V3, "")
        val b = device_snapshot_aad_v3("user", "1|binding", "snap", "hash", DEVICE_SNAPSHOT_FORMAT_V3, "")
        val c = device_snapshot_aad_v3("user", "binding", "snap", "hash", DEVICE_SNAPSHOT_FORMAT_V3, "")
        val d = device_snapshot_aad_v3("user", "binding", "snap", "hash3", DEVICE_SNAPSHOT_FORMAT_V3, "")

        assertFalse(a.contentEquals(b))
        assertFalse(c.contentEquals(d))
        assertEquals(DEVICE_RECOVERY_INFO_V3.length, java.nio.ByteBuffer.wrap(c, 0, 4).int)
    }

    @Test
    fun the_server_secret_alone_never_opens_a_snapshot() {
        val key = SoftwareDeviceRecoveryKey(ByteArray(32) { 5 })
        val secret = random_device_secret()
        val sealed = seal_device_snapshot(payload(), secret, key, DeviceSnapshotMeta(user_id, "binding-1", "snapshot-1", "hash-1"))
        val outer_aad = device_snapshot_aad_v3(user_id, "binding-1", "snapshot-1", "hash-1", DEVICE_SNAPSHOT_FORMAT_V3, "")
        val inner_key = hkdf_sha256(
            secret,
            "snapshot-1".toByteArray(Charsets.UTF_8),
            DEVICE_RECOVERY_INFO_V3.toByteArray(Charsets.UTF_8),
            32,
        )

        assertNull(runCatching { AesGcm.decrypt(inner_key, sealed.iv, sealed.ciphertext, outer_aad) }.getOrNull())
        assertNull(
            open_device_snapshot(record(sealed), secret, SoftwareDeviceRecoveryKey(ByteArray(32) { 1 }), bound(), legacy_open),
        )
    }

    @Test
    fun a_v1_snapshot_with_a_newer_label_never_opens() {
        val key = SoftwareDeviceRecoveryKey(ByteArray(32) { 5 })
        val secret = random_device_secret()
        val sealed = legacy_seal(secret, key, "snapshot-1", "hash-1")
        val as_v2 = DeviceSnapshotRecord(
            snapshot_id = "snapshot-1",
            user_id = user_id,
            source_hash = "hash-1",
            created_at = clock,
            iv = sealed.iv,
            sealed = sealed.ciphertext,
            format = DEVICE_SNAPSHOT_FORMAT_V2,
            device_id = "device-1",
            inner_format = DEVICE_SNAPSHOT_FORMAT_V1,
        )
        val as_v3 = DeviceSnapshotRecord(
            snapshot_id = "snapshot-1",
            user_id = user_id,
            source_hash = "hash-1",
            created_at = clock,
            iv = sealed.iv,
            sealed = sealed.ciphertext,
            format = DEVICE_SNAPSHOT_FORMAT_V3,
            inner_format = DEVICE_SNAPSHOT_FORMAT_V1,
            binding_id = "binding-1",
        )

        assertNull(open_device_snapshot(as_v2, secret, key, bound(), legacy_open))
        assertNull(open_device_snapshot(as_v3, secret, key, bound(), emptySet()))
    }

    @Test
    fun a_v1_snapshot_opens_until_it_is_rewritten_and_then_opens_bound() {
        val key = SoftwareDeviceRecoveryKey(ByteArray(32) { 5 })
        val secret = random_device_secret()
        val legacy = legacy_record("snapshot-1", "hash-1", legacy_seal(secret, key, "snapshot-1", "hash-1"))

        assertNotNull(open_device_snapshot(legacy, secret, key, bound(), legacy_open))
        assertNull(open_device_snapshot(legacy, secret, key, bound(), setOf(DEVICE_SNAPSHOT_FORMAT_V2)))

        val rewrapped = rewrap_legacy_device_snapshot(legacy, key, "binding-1", null)!!

        assertEquals(DEVICE_SNAPSHOT_FORMAT_V3, rewrapped.format)
        assertEquals("binding-1", rewrapped.binding_id)
        assertEquals(DEVICE_SNAPSHOT_FORMAT_V1, rewrapped.inner_format)
        val opened = open_device_snapshot(rewrapped, secret, key, bound(device = null), emptySet())
        assertEquals("identity", opened!!.identity_key)
        assertNull(open_device_snapshot(rewrapped, secret, key, bound(binding = "binding-2"), emptySet()))
        assertNull(rewrap_legacy_device_snapshot(legacy, SoftwareDeviceRecoveryKey(ByteArray(32) { 6 }), "binding-1", null))
        assertNull(rewrap_legacy_device_snapshot(rewrapped, key, "binding-1", "device-1"))
    }

    @Test
    fun a_v2_snapshot_opens_until_it_is_rewritten_under_the_install_binding() {
        val key = SoftwareDeviceRecoveryKey(ByteArray(32) { 5 })
        val secret = random_device_secret()
        val v2 = v2_record(secret, key, "snapshot-1", "hash-1")

        assertNotNull(open_device_snapshot(v2, secret, key, bound(), legacy_open))
        assertNull(open_device_snapshot(v2, secret, key, bound(), emptySet()))
        assertNull(open_device_snapshot(v2, secret, key, bound(device = "device-2"), legacy_open))
        assertNull(rewrap_legacy_device_snapshot(v2, key, "binding-1", "device-2"))
        assertNull(rewrap_legacy_device_snapshot(v2, key, "binding-1", null))

        val rewrapped = rewrap_legacy_device_snapshot(v2, key, "binding-1", "device-1")!!

        assertEquals(DEVICE_SNAPSHOT_FORMAT_V3, rewrapped.format)
        assertEquals(DEVICE_SNAPSHOT_FORMAT_V2, rewrapped.inner_format)
        assertEquals("binding-1", rewrapped.binding_id)
        val opened = open_device_snapshot(rewrapped, secret, key, bound(device = null), emptySet())
        assertEquals("identity", opened!!.identity_key)
        assertNull(open_device_snapshot(rewrapped, secret, key, bound(binding = "binding-2"), legacy_open))
    }

    @Test
    fun a_bound_record_survives_the_store_codec() {
        val original = DeviceSnapshotRecord(
            snapshot_id = "snapshot-1",
            user_id = user_id,
            source_hash = "hash-1",
            created_at = clock,
            iv = ByteArray(12) { 1 },
            sealed = ByteArray(40) { 2 },
            format = DEVICE_SNAPSHOT_FORMAT_V3,
            device_id = "device-1",
            inner_format = DEVICE_SNAPSHOT_FORMAT_V2,
            binding_id = "binding-1",
        )

        val decoded = decode_device_snapshot_record(encode_device_snapshot_record(original))!!

        assertEquals(DEVICE_SNAPSHOT_FORMAT_V3, decoded.format)
        assertEquals(DEVICE_SNAPSHOT_FORMAT_V2, decoded.inner_format)
        assertEquals("binding-1", decoded.binding_id)
        assertEquals("device-1", decoded.device_id)
        assertTrue(original.sealed.contentEquals(decoded.sealed))
        val unbound = JSONObject(encode_device_snapshot_record(original)).put("binding_id", "").toString()
        assertNull(decode_device_snapshot_record(unbound))
    }

    @Test
    fun the_install_binding_replaces_a_damaged_file_and_leaves_no_staging_file() {
        val dir = java.nio.file.Files.createTempDirectory("binding").toFile()
        try {
            val file = java.io.File(dir, "binding")
            file.writeText("not a binding", Charsets.UTF_8)
            java.io.File(dir, "binding.tmp").writeText("stale", Charsets.UTF_8)

            val created = FileDeviceRecoveryBinding(file).load_or_create()

            assertNotNull(created)
            assertEquals(created, file.readText(Charsets.UTF_8))
            assertFalse(java.io.File(dir, "binding.tmp").exists())
            assertEquals(created, FileDeviceRecoveryBinding(file).load_or_create())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun the_install_binding_is_created_once_and_kept() {
        val dir = java.nio.file.Files.createTempDirectory("binding").toFile()
        try {
            val file = java.io.File(dir, "binding")
            val first = FileDeviceRecoveryBinding(file).load_or_create()!!
            val second = FileDeviceRecoveryBinding(file).load_or_create()

            assertEquals(64, first.length)
            assertEquals(first, second)
            assertEquals(listOf("binding"), dir.list()!!.toList())

            file.writeText("not a binding")
            val replaced = FileDeviceRecoveryBinding(file).load_or_create()!!
            assertEquals(64, replaced.length)
            assertFalse(replaced == first)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun a_run_rewrites_v1_snapshots_and_marks_the_account() = runTest {
        val key = key_provider.key!!
        val secret = random_device_secret()
        snapshot_store.records.add(legacy_record("old-1", "hash-old", legacy_seal(secret, key, "old-1", "hash-old")))

        device_recovery.run(user_id)

        val rewritten = snapshot_store.records.single { it.snapshot_id == "old-1" }
        assertEquals(DEVICE_SNAPSHOT_FORMAT_V3, rewritten.format)
        assertEquals("binding-1", rewritten.binding_id)
        assertTrue(state_store.legacy_snapshots_retired(user_id))
        assertTrue(state_store.unbound_snapshots_retired(user_id))
        assertNotNull(open_device_snapshot(rewritten, secret, key, bound(), emptySet()))
        assertTrue(snapshot_store.records.all { it.format == DEVICE_SNAPSHOT_FORMAT_V3 })
    }

    @Test
    fun a_run_rewrites_v2_snapshots_even_after_the_v1_marker() = runTest {
        val key = key_provider.key!!
        val secret = random_device_secret()
        state_store.retire_legacy_snapshots(user_id)
        snapshot_store.records.add(v2_record(secret, key, "old-2", "hash-old"))

        device_recovery.upgrade_legacy_snapshots(user_id)

        val rewritten = snapshot_store.records.single { it.snapshot_id == "old-2" }
        assertEquals(DEVICE_SNAPSHOT_FORMAT_V3, rewritten.format)
        assertEquals(DEVICE_SNAPSHOT_FORMAT_V2, rewritten.inner_format)
        assertTrue(state_store.unbound_snapshots_retired(user_id))
        assertNotNull(open_device_snapshot(rewritten, secret, key, bound(device = null), emptySet()))
    }

    @Test
    fun a_rewrite_that_is_not_saved_keeps_the_legacy_snapshot_and_both_markers_off() = runTest {
        val key = key_provider.key!!
        val secret = random_device_secret()
        val legacy = legacy_record("old-1", "hash-old", legacy_seal(secret, key, "old-1", "hash-old"))
        snapshot_store.records.add(legacy)
        snapshot_store.save_fails = true

        device_recovery.upgrade_legacy_snapshots(user_id)
        device_recovery.upgrade_legacy_snapshots(user_id)

        assertEquals(listOf(legacy), snapshot_store.records)
        assertFalse(state_store.legacy_snapshots_retired(user_id))
        assertFalse(state_store.unbound_snapshots_retired(user_id))

        snapshot_store.save_fails = false
        device_recovery.upgrade_legacy_snapshots(user_id)

        val rewritten = snapshot_store.records.single()
        assertEquals(DEVICE_SNAPSHOT_FORMAT_V3, rewritten.format)
        assertTrue(state_store.legacy_snapshots_retired(user_id))
        assertNotNull(open_device_snapshot(rewritten, secret, key, bound(), emptySet()))
    }

    @Test
    fun a_second_upgrade_leaves_rewritten_snapshots_untouched() = runTest {
        val key = key_provider.key!!
        val secret = random_device_secret()
        snapshot_store.records.add(legacy_record("old-1", "hash-old", legacy_seal(secret, key, "old-1", "hash-old")))
        snapshot_store.records.add(v2_record(secret, key, "old-2", "hash-old-2"))
        device_recovery.upgrade_legacy_snapshots(user_id)
        val first = snapshot_store.records.toList()

        device_recovery.upgrade_legacy_snapshots(user_id)

        assertEquals(first, snapshot_store.records)
        assertEquals(setOf("old-1", "old-2"), snapshot_store.records.map { it.snapshot_id }.toSet())
        assertTrue(snapshot_store.records.all { it.format == DEVICE_SNAPSHOT_FORMAT_V3 })
    }

    @Test
    fun a_v2_snapshot_for_another_device_id_keeps_the_marker_off() = runTest {
        val key = key_provider.key!!
        snapshot_store.records.add(v2_record(random_device_secret(), key, "old-2", "hash-old", device = "device-9"))

        device_recovery.upgrade_legacy_snapshots(user_id)

        assertEquals(DEVICE_SNAPSHOT_FORMAT_V2, snapshot_store.records.single().format)
        assertFalse(state_store.unbound_snapshots_retired(user_id))
    }

    @Test
    fun a_v1_snapshot_that_cannot_be_rewritten_keeps_the_marker_off() = runTest {
        snapshot_store.records.add(
            DeviceSnapshotRecord(
                snapshot_id = "old-1",
                user_id = user_id,
                source_hash = "hash-old",
                created_at = clock,
                iv = ByteArray(12),
                sealed = ByteArray(48),
            ),
        )

        device_recovery.upgrade_legacy_snapshots(user_id)

        assertFalse(state_store.legacy_snapshots_retired(user_id))
        assertFalse(state_store.unbound_snapshots_retired(user_id))
        assertEquals(DEVICE_SNAPSHOT_FORMAT_V1, snapshot_store.records.single().format)
    }

    @Test
    fun an_expired_legacy_snapshot_no_longer_holds_the_legacy_formats_open() = runTest {
        key_provider.key = null
        snapshot_store.records.add(
            DeviceSnapshotRecord(
                snapshot_id = "old-1",
                user_id = user_id,
                source_hash = "hash-old",
                created_at = clock - DEVICE_RECOVERY_SNAPSHOT_TTL_MS - 1,
                iv = ByteArray(12),
                sealed = ByteArray(48),
            ),
        )

        device_recovery.upgrade_legacy_snapshots(user_id)

        assertTrue(state_store.legacy_snapshots_retired(user_id))
        assertTrue(state_store.unbound_snapshots_retired(user_id))
        assertEquals(0, key_provider.generated)
    }

    @Test
    fun a_legacy_snapshot_is_rewritten_once_the_device_key_returns() = runTest {
        val key = key_provider.key!!
        val secret = random_device_secret()
        snapshot_store.records.add(legacy_record("old-1", "hash-old", legacy_seal(secret, key, "old-1", "hash-old")))
        key_provider.unavailable = true

        device_recovery.upgrade_legacy_snapshots(user_id)

        assertEquals(DEVICE_SNAPSHOT_FORMAT_V1, snapshot_store.records.single().format)
        assertFalse(state_store.legacy_snapshots_retired(user_id))
        assertFalse(state_store.unbound_snapshots_retired(user_id))

        key_provider.unavailable = false
        device_recovery.upgrade_legacy_snapshots(user_id)

        val rewritten = snapshot_store.records.single { it.snapshot_id == "old-1" }
        assertEquals(DEVICE_SNAPSHOT_FORMAT_V3, rewritten.format)
        assertTrue(state_store.legacy_snapshots_retired(user_id))
        assertTrue(state_store.unbound_snapshots_retired(user_id))
        assertNotNull(open_device_snapshot(rewritten, secret, key, bound(), emptySet()))
    }

    @Test
    fun a_missing_device_key_keeps_the_legacy_snapshot_and_the_marker_off() = runTest {
        val key = key_provider.key!!
        val secret = random_device_secret()
        snapshot_store.records.add(legacy_record("old-1", "hash-old", legacy_seal(secret, key, "old-1", "hash-old")))
        recovery_api.secrets["old-1"] = Base64.getEncoder().encodeToString(secret)
        key_provider.key = null

        device_recovery.upgrade_legacy_snapshots(user_id)

        assertEquals(listOf("old-1"), snapshot_store.records.map { it.snapshot_id })
        assertFalse(state_store.legacy_snapshots_retired(user_id))
        assertTrue(recovery_api.deletes.isEmpty())

        device_recovery.run(user_id)

        assertEquals(1, key_provider.generated)
        assertTrue(snapshot_store.records.none { it.snapshot_id == "old-1" })
        assertTrue(recovery_api.deletes.any { "old-1" in it })
        assertTrue("old-1" !in recovery_api.secrets)
        assertTrue(state_store.pending_forgets(user_id).isEmpty())

        device_recovery.upgrade_legacy_snapshots(user_id)

        assertTrue(state_store.legacy_snapshots_retired(user_id))
    }

    @Test
    fun the_install_binding_is_written_even_when_a_fixed_staging_name_is_taken() {
        val dir = java.nio.file.Files.createTempDirectory("binding").toFile()
        try {
            val file = java.io.File(dir, "binding")
            java.io.File(dir, "binding.tmp").mkdirs()

            val created = FileDeviceRecoveryBinding(file).load_or_create()

            assertNotNull(created)
            assertEquals(created, file.readText(Charsets.UTF_8))
            assertTrue(dir.list()!!.none { it.startsWith("binding.") && it != "binding.tmp" })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun a_snapshot_is_saved_even_when_a_fixed_staging_name_is_taken() {
        val dir = java.nio.file.Files.createTempDirectory("snapshots").toFile()
        try {
            val context = mockk<android.content.Context>()
            every { context.applicationContext } returns context
            every { context.noBackupFilesDir } returns dir
            val store = FileDeviceSnapshotStore(context)
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(user_id.toByteArray(Charsets.UTF_8))
            val account_dir = java.io.File(java.io.File(dir, "device_recovery"), digest.joinToString("") { "%02x".format(it) })
            java.io.File(account_dir, "snapshot-1.json.tmp").mkdirs()
            val original = record(DeviceSealedBytes(ByteArray(12) { 1 }, ByteArray(40) { 2 }))

            assertTrue(store.save(original))

            val listed = store.list(user_id).single()
            assertEquals("snapshot-1", listed.snapshot_id)
            assertTrue(original.sealed.contentEquals(listed.sealed))
            assertTrue(account_dir.list()!!.none { it.endsWith(".tmp") && it != "snapshot-1.json.tmp" })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun no_install_binding_writes_no_snapshot_and_rewrites_nothing() = runTest {
        binding_id = null
        val key = key_provider.key!!
        val secret = random_device_secret()
        snapshot_store.records.add(legacy_record("old-1", "hash-old", legacy_seal(secret, key, "old-1", "hash-old")))

        assertFalse(device_recovery.refresh_snapshot(user_id))
        device_recovery.upgrade_legacy_snapshots(user_id)

        assertTrue(recovery_api.puts.isEmpty())
        assertEquals(DEVICE_SNAPSHOT_FORMAT_V1, snapshot_store.records.single().format)
        assertFalse(state_store.legacy_snapshots_retired(user_id))
    }

    @Test
    fun after_the_marker_a_v1_snapshot_is_dropped_and_never_recovers() = runTest {
        vault_json = vault(archived_key.armored_private_key)
        val archived_hash = vault_ciphertext_hash(encoded_vault())
        val key = key_provider.key!!
        val secret = random_device_secret()
        state_store.retire_legacy_snapshots(user_id)
        snapshot_store.records.add(
            legacy_record("planted-1", archived_hash, legacy_seal(secret, key, "planted-1", archived_hash)),
        )
        recovery_api.secrets["planted-1"] = Base64.getEncoder().encodeToString(secret)
        arm_reset()

        assertEquals(0, device_recovery.run(user_id))

        assertTrue(commits.isEmpty())
        assertTrue(recovery_api.consumed.isEmpty())
        assertTrue(snapshot_store.records.none { it.snapshot_id == "planted-1" })
        assertTrue(recovery_api.fetched_secret_ids.flatten().none { it == "planted-1" })
    }

    @Test
    fun after_the_unbound_marker_a_v2_snapshot_is_dropped_and_never_recovers() = runTest {
        vault_json = vault(archived_key.armored_private_key)
        val archived_hash = vault_ciphertext_hash(encoded_vault())
        val key = key_provider.key!!
        val secret = random_device_secret()
        state_store.retire_legacy_snapshots(user_id)
        state_store.retire_unbound_snapshots(user_id)
        snapshot_store.records.add(v2_record(secret, key, "planted-2", archived_hash))
        recovery_api.secrets["planted-2"] = Base64.getEncoder().encodeToString(secret)
        arm_reset()

        assertEquals(0, device_recovery.run(user_id))

        assertTrue(commits.isEmpty())
        assertTrue(recovery_api.consumed.isEmpty())
        assertTrue(snapshot_store.records.none { it.snapshot_id == "planted-2" })
        assertTrue(recovery_api.fetched_secret_ids.flatten().none { it == "planted-2" })
    }

    @Test
    fun a_retired_snapshot_leaves_the_server_before_the_device() = runTest {
        val key = key_provider.key!!
        val secret = random_device_secret()
        state_store.retire_legacy_snapshots(user_id)
        state_store.retire_unbound_snapshots(user_id)
        snapshot_store.records.add(legacy_record("old-1", "hash-old", legacy_seal(secret, key, "old-1", "hash-old")))
        snapshot_store.records.add(v2_record(secret, key, "old-2", "hash-old"))
        recovery_api.secrets["old-1"] = Base64.getEncoder().encodeToString(secret)
        recovery_api.secrets["old-2"] = Base64.getEncoder().encodeToString(secret)
        recovery_api.delete_succeeds = false

        device_recovery.upgrade_legacy_snapshots(user_id)

        assertEquals(setOf("old-1", "old-2"), recovery_api.deletes.flatten().toSet())
        assertEquals(setOf("old-1", "old-2"), snapshot_store.records.map { it.snapshot_id }.toSet())
        assertTrue("old-1" in recovery_api.secrets)

        recovery_api.delete_succeeds = true
        device_recovery.upgrade_legacy_snapshots(user_id)

        assertTrue(snapshot_store.records.isEmpty())
        assertTrue(recovery_api.secrets.isEmpty())
    }

    @Test
    fun a_v1_snapshot_still_recovers_after_it_is_rewritten() = runTest {
        vault_json = vault(archived_key.armored_private_key)
        passphrase = old_password
        val archived_hash = vault_ciphertext_hash(encoded_vault())
        assertTrue(device_recovery.refresh_snapshot(user_id))
        val fresh = snapshot_store.records.single()
        val secret = Base64.getDecoder().decode(recovery_api.secrets.getValue(fresh.snapshot_id))
        val opened = open_device_snapshot(fresh, secret, key_provider.key!!, bound(), emptySet())!!
        snapshot_store.records.clear()
        val inner_key = hkdf_sha256(
            secret,
            "old-1".toByteArray(Charsets.UTF_8),
            DEVICE_RECOVERY_INFO.toByteArray(Charsets.UTF_8),
            32,
        )
        val aad = device_snapshot_aad(user_id, "old-1", archived_hash)
        val nonce = ByteArray(AES_GCM_NONCE_BYTES) { 3 }
        val inner = AesGcm.encrypt(inner_key, nonce, encode_device_snapshot_payload(opened), aad)
        val sealed = key_provider.key!!.seal(nonce + inner, aad)
        snapshot_store.records.add(legacy_record("old-1", archived_hash, sealed))
        recovery_api.secrets.clear()
        recovery_api.secrets["old-1"] = Base64.getEncoder().encodeToString(secret)
        arm_reset()

        assertEquals(1, device_recovery.run(user_id))

        assertTrue(state_store.legacy_snapshots_retired(user_id))
        assertEquals(listOf("set-1"), recovery_api.consumed)
        assertEquals(listOf(true), commits.single().identity_keys.absorbed)
    }

    @Test
    fun new_snapshots_are_bound_to_the_install() = runTest {
        assertTrue(device_recovery.refresh_snapshot(user_id))

        val record = snapshot_store.records.single()
        assertEquals(DEVICE_SNAPSHOT_FORMAT_V3, record.format)
        assertEquals(DEVICE_SNAPSHOT_FORMAT_V3, record.inner_format)
        assertEquals("binding-1", record.binding_id)
        assertEquals("", record.device_id)
    }

    @Test
    fun a_secret_is_always_thirty_two_non_zero_bytes() {
        val secret = random_device_secret()

        assertEquals(DEVICE_RECOVERY_SECRET_BYTES, secret.size)
        assertFalse(secret.all { it == 0.toByte() })
    }

    @Test
    fun the_capability_flag_gates_every_call() = runTest {
        capabilities = AccountKeyCapabilityFlags(
            format_writes = true,
            data_conversion = true,
            device_recovery = false,
        )

        assertEquals(0, device_recovery.run(user_id))
        assertTrue(recovery_api.calls.isEmpty())
        assertTrue(snapshot_store.records.isEmpty())
    }

    @Test
    fun the_server_holds_the_secret_before_the_device_holds_the_snapshot() = runTest {
        assertTrue(device_recovery.refresh_snapshot(user_id))

        assertEquals(listOf("put"), recovery_api.calls)
        val record = snapshot_store.records.single()
        assertEquals("snapshot-1", record.snapshot_id)
        assertEquals(vault_ciphertext_hash(encoded_vault()), record.source_hash)
        assertEquals(1, recovery_api.puts.size)
        assertEquals(
            DEVICE_RECOVERY_SECRET_BYTES,
            Base64.getDecoder().decode(recovery_api.puts.single().secret).size,
        )
    }

    @Test
    fun a_refused_secret_leaves_nothing_on_the_device() = runTest {
        recovery_api.put_succeeds = false

        assertFalse(device_recovery.refresh_snapshot(user_id))
        assertTrue(snapshot_store.records.isEmpty())
    }

    @Test
    fun a_failed_local_save_deletes_the_server_secret() = runTest {
        snapshot_store.save_fails = true

        assertFalse(device_recovery.refresh_snapshot(user_id))
        assertTrue(snapshot_store.records.isEmpty())
        assertEquals(listOf("put", "delete"), recovery_api.calls)
        assertEquals(listOf(listOf("snapshot-1")), recovery_api.deletes)
        assertTrue(recovery_api.secrets.isEmpty())
    }

    @Test
    fun a_second_refresh_of_the_same_vault_does_nothing() = runTest {
        assertTrue(device_recovery.refresh_snapshot(user_id))
        assertFalse(device_recovery.refresh_snapshot(user_id))

        assertEquals(1, snapshot_store.records.size)
        assertEquals(listOf("put"), recovery_api.calls)
    }

    @Test
    fun a_missing_device_key_drops_the_snapshots_and_forgets_them_on_the_server() = runTest {
        snapshot_the_old_vault()
        arm_reset()
        key_provider.key = null

        assertEquals(0, device_recovery.run(user_id))
        assertTrue(commits.isEmpty())
        assertTrue(recovery_api.consumed.isEmpty())
        assertTrue(snapshot_store.records.none { it.snapshot_id == "snapshot-1" })
        assertTrue(recovery_api.deletes.any { "snapshot-1" in it })
        assertTrue("snapshot-1" !in recovery_api.secrets)
        assertTrue(state_store.pending_forgets(user_id).isEmpty())
        assertEquals(1, key_provider.generated)
    }

    @Test
    fun a_dropped_snapshot_the_server_keeps_is_forgotten_on_a_later_tick() = runTest {
        snapshot_the_old_vault()
        arm_reset()
        key_provider.key = null
        recovery_api.delete_succeeds = false

        device_recovery.tick(user_id)

        assertEquals(1, key_provider.generated)
        assertTrue(snapshot_store.records.none { it.snapshot_id == "snapshot-1" })
        assertEquals(setOf("snapshot-1"), state_store.pending_forgets(user_id))
        assertTrue("snapshot-1" in recovery_api.secrets)

        recovery_api.delete_succeeds = true
        device_recovery.tick(user_id)

        assertTrue("snapshot-1" !in recovery_api.secrets)
        assertTrue(state_store.pending_forgets(user_id).isEmpty())
    }

    @Test
    fun a_dropped_snapshot_whose_forget_cannot_be_queued_is_kept_until_it_can() = runTest {
        snapshot_the_old_vault()
        arm_reset()
        key_provider.key = null
        state_store.pending_write_fails = true

        device_recovery.tick(user_id)

        assertTrue(snapshot_store.records.any { it.snapshot_id == "snapshot-1" })
        assertTrue(state_store.pending_forgets(user_id).isEmpty())
        assertTrue("snapshot-1" in recovery_api.secrets)

        state_store.pending_write_fails = false
        device_recovery.tick(user_id)

        assertTrue(snapshot_store.records.none { it.snapshot_id == "snapshot-1" })
        assertTrue("snapshot-1" !in recovery_api.secrets)
        assertTrue(state_store.pending_forgets(user_id).isEmpty())
    }

    @Test
    fun an_ownerless_dropped_snapshot_is_forgotten_for_the_signed_in_user() = runTest {
        snapshot_the_old_vault()
        add_ownerless_copy()
        arm_reset()
        key_provider.key = null
        recovery_api.delete_succeeds = false

        device_recovery.tick(user_id)

        assertTrue(snapshot_store.records.none { it.snapshot_id == "orphan-1" })
        assertEquals(setOf("snapshot-1", "orphan-1"), state_store.pending_forgets(user_id))
    }

    @Test
    fun an_ownerless_dropped_snapshot_is_kept_while_nobody_is_signed_in() = runTest {
        snapshot_the_old_vault()
        add_ownerless_copy()
        arm_reset()
        key_provider.key = null
        recovery_api.delete_succeeds = false
        state_store.pending_write_fails = true

        device_recovery.tick(user_id)

        state_store.pending_write_fails = false
        session_user = null
        device_recovery.tick("")

        assertTrue(snapshot_store.records.any { it.snapshot_id == "orphan-1" })
        assertTrue(snapshot_store.records.none { it.snapshot_id == "snapshot-1" })
        assertEquals(setOf("snapshot-1"), state_store.pending_forgets(user_id))

        session_user = user_id
        device_recovery.tick(user_id)

        assertTrue(snapshot_store.records.none { it.snapshot_id == "orphan-1" })
        assertTrue("orphan-1" in state_store.pending_forgets(user_id))
    }

    private fun add_ownerless_copy() {
        val original = snapshot_store.records.single { it.snapshot_id == "snapshot-1" }
        snapshot_store.records.add(
            DeviceSnapshotRecord(
                snapshot_id = "orphan-1",
                user_id = "",
                source_hash = original.source_hash,
                created_at = original.created_at,
                iv = original.iv,
                sealed = original.sealed,
                format = original.format,
                device_id = original.device_id,
                inner_format = original.inner_format,
                binding_id = original.binding_id,
            ),
        )
    }

    @Test
    fun a_snapshot_dropped_for_a_new_device_key_is_retried_without_touching_the_new_snapshot() = runTest {
        snapshot_the_old_vault()
        vault_json = vault(current_key.armored_private_key)
        passphrase = current_password
        key_provider.key = null
        state_store.pending_write_fails = true

        assertTrue(device_recovery.refresh_snapshot(user_id))

        assertEquals(1, key_provider.generated)
        assertTrue(snapshot_store.records.any { it.snapshot_id == "snapshot-1" })
        val fresh = snapshot_store.records.map { it.snapshot_id }.filter { it != "snapshot-1" }
        assertEquals(1, fresh.size)

        state_store.pending_write_fails = false
        device_recovery.tick(user_id)

        assertTrue(snapshot_store.records.none { it.snapshot_id == "snapshot-1" })
        assertTrue("snapshot-1" !in recovery_api.secrets)
        assertTrue(snapshot_store.records.any { it.snapshot_id == fresh.single() })
    }

    @Test
    fun pending_forgets_round_trip_through_their_stored_form() {
        val ids = setOf("snapshot-2", "snapshot-1")

        assertEquals(ids, decode_device_recovery_pending_forgets(encode_device_recovery_pending_forgets(ids)))
        assertTrue(decode_device_recovery_pending_forgets("not json").isEmpty())
        assertTrue(decode_device_recovery_pending_forgets(null).isEmpty())
    }

    @Test
    fun an_unavailable_device_key_wipes_nothing() = runTest {
        snapshot_the_old_vault()
        arm_reset()
        key_provider.unavailable = true

        assertEquals(0, device_recovery.run(user_id))
        assertTrue(commits.isEmpty())
        assertTrue(recovery_api.consumed.isEmpty())
        assertEquals(listOf("snapshot-1"), snapshot_store.records.map { it.snapshot_id })
        assertTrue(recovery_api.deletes.isEmpty())
        assertEquals(0, key_provider.generated)
    }

    @Test
    fun an_existing_device_key_is_never_replaced() = runTest {
        assertTrue(device_recovery.refresh_snapshot(user_id))
        vault_json = vault(current_key.armored_private_key, listOf("next"))
        assertTrue(device_recovery.refresh_snapshot(user_id))

        assertEquals(0, key_provider.generated)
        assertEquals(2, snapshot_store.records.size)
    }

    private fun arm_reset() {
        val archived_vault = encoded_vault()
        recovery_api.inactive_sets = listOf(InactiveKeySetInfo(id = "set-1"))
        recovery_api.inactive_vaults["set-1"] = archived_vault
        vault_json = vault(current_key.armored_private_key)
        passphrase = current_password
    }

    private suspend fun snapshot_the_old_vault() {
        vault_json = vault(archived_key.armored_private_key)
        passphrase = old_password
        assertTrue(device_recovery.refresh_snapshot(user_id))
    }

    @Test
    fun a_password_reset_restores_the_archived_key_under_the_current_password() = runTest {
        snapshot_the_old_vault()
        val ciphertext = PgpEncryptor.encrypt_to_keys("archived hello", listOf(archived_key.armored_public_key))!!
        arm_reset()

        assertEquals(1, device_recovery.run(user_id))

        val commit = commits.single()
        assertEquals(user_id, commit.user_id)
        assertEquals(listOf(true), commit.identity_keys.absorbed)
        val recovered = commit.identity_keys.previous_keys.single()
        assertEquals(pgp_key_identity(archived_key.armored_private_key), pgp_key_identity(recovered))
        assertEquals("archived hello", PgpDecryptor.decrypt(ciphertext, recovered, current_password.toCharArray()))
        assertNull(PgpDecryptor.decrypt(ciphertext, recovered, old_password.toCharArray()))
        assertEquals(listOf("set-1"), recovery_api.consumed)
        assertTrue(commit.recovered_keks.contains("ZGF0YS1rZWs="))
        assertTrue(snapshot_store.records.none { it.snapshot_id == "snapshot-1" })
        assertTrue(recovery_api.deletes.any { "snapshot-1" in it })
    }

    @Test
    fun a_password_reset_restores_an_incomplete_current_key_set() = runTest {
        vault_json = JSONObject(vault(archived_key.armored_private_key)).put("ratchet_identity_key", "alone").toString()
        passphrase = old_password
        assertTrue(device_recovery.refresh_snapshot(user_id))
        arm_reset()

        assertEquals(1, device_recovery.run(user_id))

        assertEquals(listOf("alone"), commits.single().recovered_ratchet.map { it.optString("ratchet_identity_key") })
    }

    @Test
    fun an_archive_no_snapshot_matches_is_left_alone() = runTest {
        snapshot_the_old_vault()
        arm_reset()
        recovery_api.inactive_vaults["set-1"] =
            Base64.getEncoder().encodeToString(vault("other").toByteArray(Charsets.UTF_8))

        assertEquals(0, device_recovery.run(user_id))
        assertTrue(commits.isEmpty())
        assertTrue(recovery_api.consumed.isEmpty())
        assertTrue(snapshot_store.records.any { it.snapshot_id == "snapshot-1" })
    }

    @Test
    fun a_failed_commit_consumes_nothing() = runTest {
        snapshot_the_old_vault()
        arm_reset()
        commit_result = false

        assertEquals(0, device_recovery.run(user_id))
        assertEquals(1, commits.size)
        assertTrue(recovery_api.consumed.isEmpty())
        assertTrue(snapshot_store.records.any { it.snapshot_id == "snapshot-1" })
    }

    @Test
    fun a_snapshot_whose_secret_the_server_lost_recovers_nothing() = runTest {
        snapshot_the_old_vault()
        arm_reset()
        recovery_api.secrets.clear()

        assertEquals(0, device_recovery.run(user_id))
        assertTrue(commits.isEmpty())
        assertTrue(recovery_api.consumed.isEmpty())
    }

    @Test
    fun pruning_keeps_the_archived_matches_and_the_two_newest() = runTest {
        snapshot_the_old_vault()
        val archived_snapshot = snapshot_store.records.single()
        arm_reset()
        commit_result = false

        repeat(3) { index ->
            vault_json = vault(current_key.armored_private_key, listOf("filler-$index"))
            assertTrue(device_recovery.refresh_snapshot(user_id))
            clock += 1_000
        }

        assertEquals(0, device_recovery.run(user_id))

        val kept = snapshot_store.records.map { it.snapshot_id }
        assertTrue(archived_snapshot.snapshot_id in kept)
        assertEquals(3, kept.size)
        assertTrue(recovery_api.deletes.flatten().isNotEmpty())
        assertTrue(recovery_api.deletes.flatten().none { it == archived_snapshot.snapshot_id })
    }

    @Test
    fun pruning_keeps_the_two_newest_whatever_order_the_store_lists_them_in() = runTest {
        snapshot_the_old_vault()
        val archived_snapshot = snapshot_store.records.single()
        arm_reset()
        commit_result = false

        snapshot_store.list_oldest_first = true
        val made_at = mutableListOf<Long>()

        repeat(4) { index ->
            vault_json = vault(current_key.armored_private_key, listOf("filler-$index"))
            assertTrue(device_recovery.refresh_snapshot(user_id))
            made_at.add(snapshot_store.records.maxOf { it.created_at })
            clock += 1_000
        }

        assertEquals(0, device_recovery.run(user_id))

        assertEquals(4, made_at.distinct().size)
        val kept = snapshot_store.records.map { it.created_at }.toSet()
        assertEquals(made_at.takeLast(DEVICE_RECOVERY_SNAPSHOTS_KEPT).toSet() + archived_snapshot.created_at, kept)
        assertTrue(snapshot_store.records.any { it.snapshot_id == archived_snapshot.snapshot_id })
    }

    @Test
    fun expired_snapshots_leave_the_device_and_only_the_signed_in_secrets_leave_the_server() = runTest {
        assertTrue(device_recovery.refresh_snapshot(user_id))
        snapshot_store.records.add(
            DeviceSnapshotRecord(
                snapshot_id = "other-1",
                user_id = "user-2",
                source_hash = "hash-other",
                created_at = clock,
                iv = ByteArray(12),
                sealed = ByteArray(32),
            ),
        )
        clock += DEVICE_RECOVERY_SNAPSHOT_TTL_MS + 1
        vault_json = vault(current_key.armored_private_key, listOf("later"))

        device_recovery.run(user_id)

        assertTrue(snapshot_store.records.none { it.snapshot_id == "snapshot-1" })
        assertTrue(snapshot_store.records.none { it.snapshot_id == "other-1" })
        assertTrue(recovery_api.deletes.any { "snapshot-1" in it })
        assertTrue(recovery_api.deletes.none { "other-1" in it })
    }

    @Test
    fun a_regenerated_binding_keeps_the_old_snapshot_until_it_expires_and_refreshes_at_once() = runTest {
        assertTrue(device_recovery.refresh_snapshot(user_id))
        assertEquals("binding-1", snapshot_store.records.single().binding_id)
        binding_id = "binding-2"
        recovery_api.calls.clear()

        device_recovery.run(user_id)

        assertTrue(snapshot_store.records.any { it.snapshot_id == "snapshot-1" && it.binding_id == "binding-1" })
        assertTrue(recovery_api.deletes.none { "snapshot-1" in it })
        assertTrue("snapshot-1" in recovery_api.secrets)
        assertTrue(snapshot_store.records.any { it.binding_id == "binding-2" })
        assertTrue("put" in recovery_api.calls)

        clock += DEVICE_RECOVERY_SNAPSHOT_TTL_MS + 1
        device_recovery.tick(user_id)

        assertTrue(snapshot_store.records.none { it.snapshot_id == "snapshot-1" })
        assertTrue(recovery_api.deletes.any { "snapshot-1" in it })
        assertTrue("snapshot-1" !in recovery_api.secrets)
    }

    @Test
    fun a_regenerated_binding_sends_no_delete_for_the_old_snapshot() = runTest {
        assertTrue(device_recovery.refresh_snapshot(user_id))
        binding_id = "binding-2"
        recovery_api.delete_succeeds = false

        device_recovery.run(user_id)

        assertTrue(snapshot_store.records.any { it.snapshot_id == "snapshot-1" && it.binding_id == "binding-1" })
        assertTrue(snapshot_store.records.any { it.binding_id == "binding-2" })
        assertTrue(recovery_api.deletes.none { "snapshot-1" in it })
    }

    @Test
    fun a_damaged_binding_file_never_deletes_the_older_snapshots() = runTest {
        val dir = java.nio.file.Files.createTempDirectory("binding").toFile()
        try {
            val file = java.io.File(dir, "binding")
            val original = FileDeviceRecoveryBinding(file).load_or_create()!!
            binding_id = original
            assertTrue(device_recovery.refresh_snapshot(user_id))
            val older = (0 until 3).map { index ->
                DeviceSnapshotRecord(
                    snapshot_id = "older-$index",
                    user_id = user_id,
                    source_hash = "hash-older-$index",
                    created_at = clock - 10_000L - index,
                    iv = ByteArray(12),
                    sealed = ByteArray(32),
                    format = DEVICE_SNAPSHOT_FORMAT_V3,
                    inner_format = DEVICE_SNAPSHOT_FORMAT_V3,
                    binding_id = original,
                )
            }
            snapshot_store.records.addAll(older)
            for (record in older) recovery_api.secrets[record.snapshot_id] = "c2VjcmV0"
            file.writeText("damaged", Charsets.UTF_8)

            val regenerated = FileDeviceRecoveryBinding(file).load_or_create()!!
            assertFalse(regenerated == original)
            binding_id = regenerated
            clock += DEVICE_RECOVERY_SNAPSHOT_REFRESH_MS + 1
            device_recovery.run(user_id)
            clock += DEVICE_RECOVERY_REFRESH_INTERVAL_MS
            device_recovery.tick(user_id)

            val kept = snapshot_store.records.map { it.snapshot_id }.toSet()
            assertTrue("snapshot-1" in kept)
            assertTrue(older.all { it.snapshot_id in kept })
            assertTrue(recovery_api.deletes.flatten().none { it == "snapshot-1" || it.startsWith("older-") })
            assertTrue(snapshot_store.records.any { it.binding_id == regenerated })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun an_expired_snapshot_stays_on_the_device_while_the_server_delete_fails() = runTest {
        assertTrue(device_recovery.refresh_snapshot(user_id))
        clock += DEVICE_RECOVERY_SNAPSHOT_TTL_MS + 1
        recovery_api.delete_succeeds = false

        device_recovery.tick(user_id)
        device_recovery.tick(user_id)

        assertTrue(snapshot_store.records.any { it.snapshot_id == "snapshot-1" })
        assertTrue("snapshot-1" in recovery_api.secrets)
        assertTrue(recovery_api.deletes.any { "snapshot-1" in it })
    }

    @Test
    fun a_snapshot_the_server_no_longer_knows_is_forgotten() = runTest {
        val ids = listOf("stale-0", "stale-1", "stale-2")
        ids.forEachIndexed { index, id ->
            snapshot_store.records.add(
                DeviceSnapshotRecord(
                    snapshot_id = id,
                    user_id = user_id,
                    source_hash = "hash-stale-$index",
                    created_at = clock - 1_000L - index,
                    iv = ByteArray(12),
                    sealed = ByteArray(32),
                    format = DEVICE_SNAPSHOT_FORMAT_V3,
                    inner_format = DEVICE_SNAPSHOT_FORMAT_V3,
                    binding_id = "binding-1",
                ),
            )
        }
        recovery_api.delete_error = { chunk -> if ("stale-2" in chunk) ApiError.NotFoundError else null }

        device_recovery.run(user_id)

        val kept = snapshot_store.records.map { it.snapshot_id }.toSet()
        assertTrue("stale-0" in kept)
        assertTrue("stale-1" !in kept)
        assertTrue("stale-2" !in kept)
    }

    @Test
    fun an_id_the_server_refuses_is_kept_without_holding_back_its_chunk() = runTest {
        val ids = listOf("stale-0", "stale-1", "not a snapshot id", "stale-3")
        ids.forEachIndexed { index, id ->
            snapshot_store.records.add(
                DeviceSnapshotRecord(
                    snapshot_id = id,
                    user_id = user_id,
                    source_hash = "hash-stale-$index",
                    created_at = clock - 1_000L - index,
                    iv = ByteArray(12),
                    sealed = ByteArray(32),
                    format = DEVICE_SNAPSHOT_FORMAT_V3,
                    inner_format = DEVICE_SNAPSHOT_FORMAT_V3,
                    binding_id = "binding-1",
                ),
            )
            recovery_api.secrets[id] = "c2VjcmV0"
        }
        recovery_api.delete_error = { chunk ->
            if ("not a snapshot id" in chunk) ApiError.ValidationError(listOf("Invalid snapshot_ids")) else null
        }

        device_recovery.run(user_id)

        val kept = snapshot_store.records.map { it.snapshot_id }.toSet()
        assertTrue("stale-0" in kept)
        assertTrue("stale-1" !in kept)
        assertTrue("stale-3" !in kept)
        assertTrue("not a snapshot id" in kept)
        assertTrue("stale-1" !in recovery_api.secrets)
        assertTrue("stale-3" !in recovery_api.secrets)
    }

    @Test
    fun a_refused_id_waits_out_the_backoff_before_another_delete() = runTest {
        val ids = listOf("stale-0", "stale-1", "not a snapshot id", "stale-3")
        ids.forEachIndexed { index, id ->
            snapshot_store.records.add(stale_record(id, index))
            recovery_api.secrets[id] = "c2VjcmV0"
        }
        recovery_api.delete_error = { chunk ->
            if ("not a snapshot id" in chunk) ApiError.ValidationError(listOf("Invalid snapshot_ids")) else null
        }

        device_recovery.run(user_id)
        val first = recovery_api.deletes.count { "not a snapshot id" in it }
        clock += DEVICE_RECOVERY_REFRESH_INTERVAL_MS
        device_recovery.tick(user_id)

        assertTrue(first >= 1)
        assertEquals(first, recovery_api.deletes.count { "not a snapshot id" in it })
        assertTrue(snapshot_store.records.any { it.snapshot_id == "not a snapshot id" })
    }

    private fun stale_record(id: String, index: Int, created_at: Long = clock - 10_000L - index) =
        DeviceSnapshotRecord(
            snapshot_id = id,
            user_id = user_id,
            source_hash = "hash-stale-$index",
            created_at = created_at,
            iv = ByteArray(12),
            sealed = ByteArray(32),
            format = DEVICE_SNAPSHOT_FORMAT_V3,
            inner_format = DEVICE_SNAPSHOT_FORMAT_V3,
            binding_id = "binding-1",
        )

    @Test
    fun a_rate_limited_delete_backs_off_for_six_hours_across_a_restart() = runTest {
        val ids = (0 until 5).map { "stale-$it" }
        ids.forEachIndexed { index, id -> snapshot_store.records.add(stale_record(id, index)) }
        recovery_api.delete_error = { ApiError.RateLimited() }

        device_recovery.run(user_id)

        val limited_calls = recovery_api.deletes.size
        assertEquals(1, limited_calls)
        assertEquals(clock + DEVICE_RECOVERY_PUT_RATE_LIMITED_BACKOFF_MS, state_store.forget_wait[user_id])
        recovery_api.delete_error = null
        clock += DEVICE_RECOVERY_REFRESH_INTERVAL_MS
        device_recovery.tick(user_id)
        assertEquals(limited_calls, recovery_api.deletes.size)

        clock += DEVICE_RECOVERY_PUT_RATE_LIMITED_BACKOFF_MS
        device_recovery.tick(user_id)
        assertTrue(recovery_api.deletes.size > limited_calls)
        assertTrue(snapshot_store.records.none { it.snapshot_id == "stale-4" })
    }

    @Test
    fun a_refused_chunk_retries_a_bounded_number_of_ids_per_tick() = runTest {
        val ids = (0 until 18).map { "stale-$it" }
        ids.forEachIndexed { index, id -> snapshot_store.records.add(stale_record(id, index)) }
        recovery_api.delete_error = { ApiError.ValidationError(listOf("Invalid snapshot_ids")) }

        device_recovery.run(user_id)

        assertTrue(recovery_api.deletes.size <= 2 + DEVICE_RECOVERY_FORGET_SINGLE_RETRIES)
        assertTrue(ids.all { id -> snapshot_store.records.any { it.snapshot_id == id } })
    }

    @Test
    fun refused_forget_ids_never_hold_back_later_ids() = runTest {
        val refused_ids = (0 until 16).map { "refused-$it" }
        val good_ids = (0 until 4).map { "good-$it" }
        val ids = listOf("keep-0") + refused_ids + good_ids
        ids.forEachIndexed { index, id ->
            snapshot_store.records.add(stale_record(id, index))
            recovery_api.secrets[id] = "c2VjcmV0"
        }
        recovery_api.delete_error = { chunk ->
            if (chunk.any { it.startsWith("refused-") }) ApiError.ValidationError(listOf("Invalid snapshot_ids")) else null
        }

        device_recovery.run(user_id)

        assertEquals(1, snapshot_store.records.count { it.snapshot_id !in ids })
        assertTrue(snapshot_store.records.any { it.snapshot_id == "keep-0" })
        val first_refused = state_store.refused_forgets(user_id).keys
        assertTrue(first_refused.size in 1..DEVICE_RECOVERY_FORGET_SINGLE_RETRIES)
        assertTrue(good_ids.none { id -> snapshot_store.records.any { it.snapshot_id == id } })
        assertTrue(good_ids.none { it in recovery_api.secrets })
        assertTrue(refused_ids.all { id -> snapshot_store.records.any { it.snapshot_id == id } })
        assertNull(state_store.forget_wait[user_id])

        val sent_before = recovery_api.deletes.size
        device_recovery.tick(user_id)

        val sent_after = recovery_api.deletes.drop(sent_before).flatten()
        assertTrue(sent_after.isNotEmpty())
        assertTrue(sent_after.none { it in first_refused })
        assertTrue(refused_ids.all { id -> snapshot_store.records.any { it.snapshot_id == id } })
    }

    @Test
    fun an_expired_snapshot_the_server_always_refuses_leaves_the_device_after_the_grace_period() = runTest {
        snapshot_store.records.add(stale_record("not a snapshot id", 0, created_at = clock))
        recovery_api.delete_error = { chunk ->
            if ("not a snapshot id" in chunk) ApiError.ValidationError(listOf("Invalid snapshot_ids")) else null
        }
        clock += DEVICE_RECOVERY_SNAPSHOT_TTL_MS + 1

        device_recovery.tick(user_id)

        assertTrue(snapshot_store.records.any { it.snapshot_id == "not a snapshot id" })
        assertTrue("not a snapshot id" in state_store.refused_forgets(user_id))

        clock += DEVICE_RECOVERY_REFUSED_EXPIRY_GRACE_MS
        device_recovery.tick(user_id)

        assertTrue(snapshot_store.records.none { it.snapshot_id == "not a snapshot id" })
        assertTrue(state_store.refused_forgets(user_id).isEmpty())
    }

    @Test
    fun the_directory_is_synced_after_the_rename() {
        val dir = java.nio.file.Files.createTempDirectory("durable").toFile()
        try {
            val target = java.io.File(dir, "record")
            var synced: java.io.File? = null
            var renamed_first = false

            val written = write_durably(dir, target, "value".toByteArray(Charsets.UTF_8), SecureRandom()) {
                synced = it
                renamed_first = target.isFile
            }

            assertTrue(written)
            assertEquals(dir, synced)
            assertTrue(renamed_first)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun the_directory_sync_opens_a_posix_directory() {
        assumeFalse(System.getProperty("os.name").orEmpty().startsWith("Windows"))
        val dir = java.nio.file.Files.createTempDirectory("durable").toFile()
        try {
            sync_directory(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun a_failed_directory_sync_still_counts_the_write() {
        val dir = java.nio.file.Files.createTempDirectory("durable").toFile()
        try {
            val target = java.io.File(dir, "record")

            val written = write_durably(dir, target, "value".toByteArray(Charsets.UTF_8), SecureRandom()) {
                throw java.io.IOException("no directory sync")
            }

            assertTrue(written)
            assertEquals("value", target.readText(Charsets.UTF_8))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun refused_forget_ids_round_trip_through_their_stored_form() {
        val refused = mapOf("snapshot-1" to 10L, "snapshot-2" to 0L)

        assertEquals(refused, decode_device_recovery_refused_forgets(encode_device_recovery_refused_forgets(refused)))
        assertTrue(decode_device_recovery_refused_forgets("not json").isEmpty())
        assertTrue(decode_device_recovery_refused_forgets(null).isEmpty())
    }

    @Test
    fun an_expired_snapshot_kept_after_a_failed_delete_never_opens() = runTest {
        snapshot_the_old_vault()
        arm_reset()
        clock += DEVICE_RECOVERY_SNAPSHOT_TTL_MS + 1
        recovery_api.delete_succeeds = false

        assertEquals(0, device_recovery.run(user_id))

        assertTrue(snapshot_store.records.any { it.snapshot_id == "snapshot-1" })
        assertTrue(commits.isEmpty())
        assertTrue(recovery_api.consumed.isEmpty())
        assertTrue(recovery_api.fetched_secret_ids.none { "snapshot-1" in it })
    }

    @Test
    fun expiry_runs_even_when_the_feature_is_off() = runTest {
        assertTrue(device_recovery.refresh_snapshot(user_id))
        capabilities = AccountKeyCapabilityFlags(
            format_writes = true,
            data_conversion = true,
            device_recovery = false,
        )
        clock += DEVICE_RECOVERY_SNAPSHOT_TTL_MS + 1

        assertEquals(0, device_recovery.run(user_id))
        assertTrue(snapshot_store.records.isEmpty())
    }

    @Test
    fun secrets_are_fetched_in_batches_of_sixteen() = runTest {
        val archived_vault = Base64.getEncoder().encodeToString("archived".toByteArray(Charsets.UTF_8))
        val archived_hash = vault_ciphertext_hash(archived_vault)
        recovery_api.inactive_sets = listOf(InactiveKeySetInfo(id = "set-1"))
        recovery_api.inactive_vaults["set-1"] = archived_vault
        repeat(20) { index ->
            val id = "batch-$index"
            snapshot_store.records.add(
                DeviceSnapshotRecord(
                    snapshot_id = id,
                    user_id = user_id,
                    source_hash = archived_hash,
                    created_at = clock - index,
                    iv = ByteArray(12),
                    sealed = ByteArray(48),
                ),
            )
            recovery_api.secrets[id] = Base64.getEncoder().encodeToString(ByteArray(32) { 3 })
        }

        assertEquals(0, device_recovery.run(user_id))

        assertEquals(listOf(16, 4), recovery_api.fetched_secret_ids.map { it.size })
        assertEquals(20, recovery_api.fetched_secret_ids.flatten().toSet().size)
        assertEquals(20, state_store.attempts(user_id).size)
    }

    @Test
    fun a_snapshot_is_tried_once_a_day_and_at_most_three_times() = runTest {
        snapshot_the_old_vault()
        arm_reset()
        commit_roundtrip_failed = true

        device_recovery.run(user_id)
        device_recovery.run(user_id)
        assertEquals(1, commits.size)

        repeat(4) {
            clock += DEVICE_RECOVERY_ATTEMPT_SPACING_MS
            device_recovery.run(user_id)
        }

        assertEquals(DEVICE_RECOVERY_MAX_ATTEMPTS, commits.size)
        assertEquals(DEVICE_RECOVERY_MAX_ATTEMPTS, state_store.attempts(user_id)["snapshot-1"]?.count)
        assertTrue(recovery_api.consumed.isEmpty())
        assertTrue(snapshot_store.records.any { it.snapshot_id == "snapshot-1" })
    }

    @Test
    fun a_consumed_snapshot_forgets_its_attempts() = runTest {
        snapshot_the_old_vault()
        arm_reset()

        assertEquals(1, device_recovery.run(user_id))
        assertTrue(state_store.attempts(user_id).isEmpty())
    }

    @Test
    fun dropped_keks_leave_the_archived_set_unconsumed() = runTest {
        snapshot_the_old_vault()
        arm_reset()
        commit_dropped = 1

        assertEquals(0, device_recovery.run(user_id))
        assertEquals(1, commits.size)
        assertTrue(recovery_api.consumed.isEmpty())
        assertTrue(snapshot_store.records.any { it.snapshot_id == "snapshot-1" })
    }

    @Test
    fun dropped_ratchet_keys_leave_the_archived_set_unconsumed() = runTest {
        snapshot_the_old_vault()
        arm_reset()
        commit_dropped_ratchet = 2

        assertEquals(0, device_recovery.run(user_id))
        assertTrue(recovery_api.consumed.isEmpty())
        assertTrue(snapshot_store.records.any { it.snapshot_id == "snapshot-1" })
    }

    @Test
    fun the_commit_carries_the_vault_the_merge_started_from() = runTest {
        snapshot_the_old_vault()
        arm_reset()

        device_recovery.run(user_id)

        assertEquals(encoded_vault(), commits.single().base_encrypted_vault)
    }

    @Test
    fun the_periodic_refresh_prunes_with_the_last_archived_hashes() = runTest {
        device_recovery.tick(user_id)
        repeat(3) { index ->
            clock += 1_000
            vault_json = vault(current_key.armored_private_key, listOf("tick-$index"))
            device_recovery.tick(user_id)
        }

        assertEquals(4, recovery_api.calls.count { it == "list_inactive" })
        assertEquals(DEVICE_RECOVERY_SNAPSHOTS_KEPT, snapshot_store.records.size)
        assertTrue(recovery_api.deletes.flatten().containsAll(listOf("snapshot-1", "snapshot-2")))
    }

    @Test
    fun an_unchanged_vault_is_not_listed_again_on_the_periodic_tick() = runTest {
        device_recovery.tick(user_id)
        clock += 1_000
        device_recovery.tick(user_id)

        assertEquals(1, recovery_api.calls.count { it == "list_inactive" })
    }

    @Test
    fun signing_out_and_back_in_gets_a_full_run() = runTest {
        device_recovery.tick(user_id)
        session_user = null
        device_recovery.tick("")
        session_user = user_id
        device_recovery.tick(user_id)

        assertEquals(2, recovery_api.calls.count { it == "list_inactive" })
    }

    @Test
    fun a_vault_failure_that_may_pass_later_spends_no_attempt() = runTest {
        snapshot_the_old_vault()
        arm_reset()
        commit_result = false

        repeat(5) { device_recovery.run(user_id) }

        assertEquals(5, commits.size)
        assertTrue(state_store.attempts(user_id).isEmpty())

        commit_result = true
        assertEquals(1, device_recovery.run(user_id))
        assertEquals(listOf("set-1"), recovery_api.consumed)
    }

    @Test
    fun an_unchanged_vault_gets_a_fresh_snapshot_every_week() = runTest {
        assertTrue(device_recovery.refresh_snapshot(user_id))
        clock += DEVICE_RECOVERY_SNAPSHOT_REFRESH_MS - 1
        assertFalse(device_recovery.refresh_snapshot(user_id))
        clock += 2
        assertTrue(device_recovery.refresh_snapshot(user_id))

        assertEquals(listOf("snapshot-2"), snapshot_store.records.map { it.snapshot_id })
        assertTrue(recovery_api.deletes.flatten().contains("snapshot-1"))
    }

    @Test
    fun a_new_account_on_the_device_gets_a_full_run() = runTest {
        device_recovery.tick(user_id)
        session_user = "user-2"
        device_recovery.tick("user-2")

        assertEquals(2, recovery_api.calls.count { it == "list_inactive" })
    }

    @Test
    fun a_failed_secret_upload_waits_an_hour() = runTest {
        recovery_api.put_succeeds = false
        assertFalse(device_recovery.refresh_snapshot(user_id))
        assertFalse(device_recovery.refresh_snapshot(user_id))
        assertEquals(1, recovery_api.calls.count { it == "put" })

        recovery_api.put_succeeds = true
        clock += DEVICE_RECOVERY_PUT_BACKOFF_MS
        assertTrue(device_recovery.refresh_snapshot(user_id))
        assertEquals(0L, state_store.refresh_not_before(user_id))
    }

    @Test
    fun a_rate_limited_secret_upload_waits_six_hours() = runTest {
        recovery_api.put_rate_limited = true
        assertFalse(device_recovery.refresh_snapshot(user_id))

        recovery_api.put_rate_limited = false
        clock += DEVICE_RECOVERY_PUT_BACKOFF_MS
        assertFalse(device_recovery.refresh_snapshot(user_id))
        assertEquals(1, recovery_api.calls.count { it == "put" })

        clock += DEVICE_RECOVERY_PUT_RATE_LIMITED_BACKOFF_MS - DEVICE_RECOVERY_PUT_BACKOFF_MS
        assertTrue(device_recovery.refresh_snapshot(user_id))
    }

    @Test
    fun another_signed_in_account_is_never_snapshotted_or_recovered() = runTest {
        snapshot_the_old_vault()
        arm_reset()
        session_user = "user-2"

        assertEquals(0, device_recovery.run(user_id))
        assertFalse(device_recovery.refresh_snapshot(user_id))
        assertTrue(commits.isEmpty())
        assertTrue(recovery_api.consumed.isEmpty())
    }

    @Test
    fun attempts_round_trip_through_their_stored_form() {
        val encoded = encode_device_recovery_attempts(mapOf("snapshot-1" to DeviceRecoveryAttempt(2, 1234L)))
        val decoded = decode_device_recovery_attempts(encoded)

        assertEquals(2, decoded["snapshot-1"]?.count)
        assertEquals(1234L, decoded["snapshot-1"]?.last_at)
        assertTrue(decode_device_recovery_attempts("not json").isEmpty())
        assertTrue(device_recovery_attempt_allowed(null, 0L))
        assertFalse(
            device_recovery_attempt_allowed(DeviceRecoveryAttempt(1, 0L), DEVICE_RECOVERY_ATTEMPT_SPACING_MS - 1),
        )
        assertFalse(
            device_recovery_attempt_allowed(DeviceRecoveryAttempt(DEVICE_RECOVERY_MAX_ATTEMPTS, 0L), Long.MAX_VALUE),
        )
    }

    @Test
    fun a_failed_listing_prunes_nothing() = runTest {
        snapshot_the_old_vault()
        recovery_api.list_fails = true

        assertEquals(0, device_recovery.run(user_id))
        assertTrue(snapshot_store.records.isNotEmpty())
        assertTrue(recovery_api.deletes.isEmpty())
    }
}
