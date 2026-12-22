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
package org.astermail.android.mail.invite

import java.security.MessageDigest
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.astermail.android.api.keys.CurrentVaultResult
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.crypto.CryptoNative
import org.astermail.android.mail.ratchet.expand_pq_identity_secret
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONArray
import org.json.JSONObject

const val calendar_pq_public_bytes = 1184
private const val pq_public_offset = 1152
private const val vault_sync_interval_ms = 10L * 60 * 1000

fun pq_public_of_secret(secret: ByteArray): ByteArray? =
    if (secret.size == calendar_pq_secret_bytes) {
        secret.copyOfRange(pq_public_offset, pq_public_offset + calendar_pq_public_bytes)
    } else {
        null
    }

fun pq_secret_matches_public(secret: ByteArray, public: ByteArray): Boolean {
    val derived = pq_public_of_secret(secret) ?: return false
    return public.size == calendar_pq_public_bytes && MessageDigest.isEqual(derived, public)
}

private fun decode_b64(value: String): ByteArray? =
    value.trim().takeIf { it.isNotEmpty() }?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }

fun vault_calendar_pq_secrets(
    vault_json: JSONObject,
    expand_seed: (String) -> String? = ::expand_pq_identity_secret,
): calendar_pq_secrets {
    val resolved = resolve_calendar_pq_secrets(
        vault_json.optString("ratchet_pq_identity_key", ""),
        vault_json.optString("ratchet_pq_identity_seed", ""),
        vault_json.optJSONArray("ratchet_previous_keys")?.toString(),
        expand_seed,
    )
    val public = decode_b64(vault_json.optString("ratchet_pq_identity_public", ""))
    val current = resolved.current?.takeIf { public == null || pq_secret_matches_public(it, public) }
    return calendar_pq_secrets(current = current, all = resolved.all)
}

fun merge_calendar_pq_secrets(write: ByteArray?, vararg sets: calendar_pq_secrets?): calendar_pq_secrets {
    val all = ArrayList<ByteArray>()
    fun remember(bytes: ByteArray): ByteArray {
        all.firstOrNull { it.contentEquals(bytes) }?.let { return it }
        val copy = bytes.copyOf()
        all.add(copy)
        return copy
    }
    val current = write?.takeIf { it.size == calendar_pq_secret_bytes }?.let(::remember)
    for (set in sets) set?.all?.forEach { remember(it) }
    return calendar_pq_secrets(current = current, all = all)
}

fun fold_missing_pq_secrets(
    vault_json: JSONObject,
    local_secrets: List<ByteArray>,
    expand_seed: (String) -> String? = ::expand_pq_identity_secret,
): Int {
    val held = vault_calendar_pq_secrets(vault_json, expand_seed)
    val missing = ArrayList<ByteArray>()
    try {
        for (secret in local_secrets) {
            if (secret.size != calendar_pq_secret_bytes) continue
            if (held.all.any { it.contentEquals(secret) } || missing.any { it.contentEquals(secret) }) continue
            missing.add(secret)
        }
    } finally {
        held.all.forEach { it.fill(0) }
    }
    if (missing.isEmpty()) return 0
    val encoder = Base64.getEncoder()
    val next = JSONArray()
    for (secret in missing) {
        next.put(
            JSONObject()
                .put("ratchet_pq_identity_key", encoder.encodeToString(secret))
                .put("ratchet_pq_identity_public", encoder.encodeToString(pq_public_of_secret(secret))),
        )
    }
    val previous = vault_json.optJSONArray("ratchet_previous_keys")
    if (previous != null) for (index in 0 until previous.length()) next.put(previous.get(index))
    vault_json.put("ratchet_previous_keys", next)
    return missing.size
}

private fun copy_secrets(source: calendar_pq_secrets): calendar_pq_secrets {
    val all = source.all.map { it.copyOf() }
    val current = source.current?.let { current -> all.firstOrNull { it.contentEquals(current) } }
    return calendar_pq_secrets(current = current, all = all)
}

@Singleton
class calendar_vault_keys(
    private val session_key_store: SessionKeyStore,
    private val fetch_vault: suspend () -> CurrentVaultResult,
    private val upload_vault: suspend (String, String, JSONObject) -> Boolean,
    private val open_vault: (ByteArray, ByteArray, ByteArray) -> ByteArray = CryptoNative::decrypt_vault_with_password,
    private val seal_vault: (ByteArray, ByteArray) -> CryptoNative.VaultEnvelope = CryptoNative::encrypt_vault_with_password,
    private val expand_seed: (String) -> String? = ::expand_pq_identity_secret,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Inject
    constructor(session_key_store: SessionKeyStore, keys_api: KeysApi) : this(
        session_key_store = session_key_store,
        fetch_vault = { keys_api.fetch_current_vault() },
        upload_vault = { _, _, _ -> false },
    )

    private val sync_lock = Mutex()
    private val cache_lock = Any()
    private var cached_envelope: Pair<String, String>? = null
    private var cached_state: calendar_pq_secrets? = null

    @Volatile
    private var verified_envelope: Pair<String, String>? = null

    @Volatile
    private var verified_at_ms = 0L

    fun cached_secrets(): calendar_pq_secrets? {
        val envelope = session_key_store.get_encrypted_vault() ?: return null
        synchronized(cache_lock) {
            val state = cached_state
            if (envelope == cached_envelope && state != null) return copy_secrets(state)
        }
        val vault_json = open_json(envelope) ?: return null
        val state = vault_calendar_pq_secrets(vault_json, expand_seed)
        synchronized(cache_lock) {
            cached_state?.all?.forEach { it.fill(0) }
            cached_envelope = envelope
            cached_state = state
            return copy_secrets(state)
        }
    }

    fun clear() {
        synchronized(cache_lock) {
            cached_state?.all?.forEach { it.fill(0) }
            cached_state = null
            cached_envelope = null
        }
        verified_envelope = null
        verified_at_ms = 0L
    }

    suspend fun synchronize(force: Boolean = false): Boolean = sync_lock.withLock {
        val owner = session_key_store.get_user_id() ?: return@withLock false
        val envelope = session_key_store.get_encrypted_vault()
        if (!force && envelope != null && envelope == verified_envelope &&
            clock() - verified_at_ms < vault_sync_interval_ms
        ) {
            return@withLock true
        }
        val result = try {
            fetch_vault()
        } catch (t: CancellationException) {
            throw t
        } catch (_: Throwable) {
            CurrentVaultResult.Unavailable
        }
        val server = (result as? CurrentVaultResult.Available) ?: return@withLock false
        val server_envelope = server.encrypted_vault to server.vault_nonce
        val vault_json = open_json(server_envelope) ?: return@withLock false
        val kept = session_key_store.write_for_owner(owner) {
            if (session_key_store.get_encrypted_vault() != server_envelope) {
                session_key_store.put_encrypted_vault(server_envelope.first, server_envelope.second)
            }
        }
        if (!kept) return@withLock false
        val local = resolve_calendar_pq_secrets(
            session_key_store.get_ratchet_pq_identity_secret(),
            null,
            session_key_store.get_ratchet_previous_keys_json(),
            expand_seed,
        )
        val added = try {
            fold_missing_pq_secrets(vault_json, local.all, expand_seed)
        } finally {
            local.all.forEach { it.fill(0) }
        }
        val stored = if (added == 0) server_envelope else publish(owner, vault_json) ?: return@withLock false
        verified_envelope = stored
        verified_at_ms = clock()
        true
    }

    private suspend fun publish(owner: String, vault_json: JSONObject): Pair<String, String>? {
        val passphrase = session_key_store.get_passphrase() ?: return null
        val plain = vault_json.toString().toByteArray(Charsets.UTF_8)
        val sealed = try {
            runCatching { seal_vault(plain, passphrase) }.getOrNull()
        } finally {
            plain.fill(0)
            passphrase.fill(0)
        } ?: return null
        val encoder = Base64.getEncoder()
        val envelope = encoder.encodeToString(sealed.encrypted_vault) to encoder.encodeToString(sealed.vault_nonce)
        if (owner != session_key_store.get_user_id()) return null
        val uploaded = try {
            upload_vault(envelope.first, envelope.second, vault_json)
        } catch (t: CancellationException) {
            throw t
        } catch (_: Throwable) {
            false
        }
        if (!uploaded) return null
        val kept = session_key_store.write_for_owner(owner) {
            session_key_store.put_encrypted_vault(envelope.first, envelope.second)
        }
        return envelope.takeIf { kept }
    }

    private fun open_json(envelope: Pair<String, String>): JSONObject? {
        val owner = session_key_store.get_user_id()
        val ciphertext = decode_b64(envelope.first) ?: return null
        val nonce = decode_b64(envelope.second) ?: return null
        val passphrase = session_key_store.get_passphrase() ?: return null
        return try {
            val plain = open_vault(ciphertext, nonce, passphrase)
            try {
                val vault = JSONObject(String(plain, Charsets.UTF_8))
                val generation = org.astermail.android.crypto.storage_rotation.vault_generation(vault)
                if (owner != session_key_store.get_user_id() || generation < session_key_store.vault_generation_floor()) return null
                session_key_store.raise_vault_generation_floor(generation)
                vault
            } finally {
                plain.fill(0)
            }
        } catch (_: Throwable) {
            null
        } finally {
            passphrase.fill(0)
        }
    }
}
