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

package org.astermail.android.subscriptions

import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.astermail.android.api.ApiError
import org.astermail.android.api.subscriptions.DeleteSubscriptionsRequest
import org.astermail.android.api.subscriptions.MailingListSubscription
import org.astermail.android.api.subscriptions.SaveEncryptedSubscriptionCacheRequest
import org.astermail.android.api.subscriptions.SubscriptionsApi
import org.astermail.android.crypto.AesGcm
import org.astermail.android.crypto.StorageWriteKey
import org.astermail.android.mail.is_secret_identity_key
import org.astermail.android.storage.SessionKeyStore

internal const val SUBSCRIPTIONS_KEY_SUFFIX = "astermail-subscriptions-v1"

private fun string_field(obj: JsonObject, name: String): String? =
    (obj[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun merge_tombstones(
    vararg sources: Map<String, String>,
    max_entries: Int = MAX_DELETED_SUBSCRIPTIONS,
): Map<String, String> {
    val latest = LinkedHashMap<String, Pair<String, Instant>>()
    for (source in sources) {
        for ((raw_sender, deleted_at) in source) {
            val sender = normalize_sender_email(raw_sender)
            if (!sender.contains('@')) continue
            val time = parse_subscription_instant(deleted_at) ?: continue
            val existing = latest[sender]
            if (existing == null || existing.second.isBefore(time)) {
                latest[sender] = deleted_at to time
            }
        }
    }
    return latest.entries
        .sortedByDescending { it.value.second }
        .take(max_entries)
        .associateTo(LinkedHashMap()) { it.key to it.value.first }
}

internal fun cache_tombstones(cache: JsonObject): Map<String, String> {
    val entries = cache["deleted"] as? JsonArray ?: return emptyMap()
    return merge_tombstones(
        *entries.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val sender = string_field(obj, "sender_email") ?: return@mapNotNull null
            val deleted_at = string_field(obj, "deleted_at") ?: return@mapNotNull null
            mapOf(sender to deleted_at)
        }.toTypedArray(),
    )
}

internal fun apply_tombstones_to_cache(cache: JsonObject, tombstones: Map<String, String>): JsonObject {
    val merged = merge_tombstones(cache_tombstones(cache), tombstones)
    if (merged.isEmpty()) {
        if (!cache.containsKey("deleted")) return cache
        return JsonObject(cache.filterKeys { it != "deleted" })
    }
    val result = LinkedHashMap<String, JsonElement>(cache)
    val subscriptions = cache["subscriptions"] as? JsonArray
    if (subscriptions != null) {
        result["subscriptions"] = JsonArray(
            subscriptions.filterNot { element ->
                val obj = element as? JsonObject ?: return@filterNot false
                val sender = string_field(obj, "sender_email") ?: return@filterNot false
                is_deleted_subscription(merged, sender, string_field(obj, "last_received").orEmpty())
            },
        )
    }
    result["deleted"] = buildJsonArray {
        merged.forEach { (sender, deleted_at) ->
            add(
                buildJsonObject {
                    put("sender_email", sender)
                    put("deleted_at", deleted_at)
                },
            )
        }
    }
    return JsonObject(result)
}

internal fun cache_needs_upload(before: JsonObject, after: JsonObject): Boolean =
    cache_tombstones(before) != cache_tombstones(after) ||
        before["subscriptions"] != after["subscriptions"]

internal fun derive_subscriptions_key(source: String): ByteArray =
    MessageDigest.getInstance("SHA-256")
        .digest((source + SUBSCRIPTIONS_KEY_SUFFIX).toByteArray(Charsets.UTF_8))

internal fun seal_subscription_cache(plaintext: ByteArray, identity_key: String): Pair<String, String> {
    val key = derive_subscriptions_key(identity_key)
    val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
    try {
        val ciphertext = AesGcm.encrypt(key, nonce, plaintext)
        val encoder = java.util.Base64.getEncoder()
        return encoder.encodeToString(ciphertext) to encoder.encodeToString(nonce)
    } finally {
        key.fill(0)
    }
}

internal class OpenedSubscriptionCache(val plaintext: ByteArray, val under_constant: Boolean)

private fun open_cache_with(key: ByteArray, nonce: ByteArray, ciphertext: ByteArray): ByteArray? =
    try {
        AesGcm.decrypt(key, nonce, ciphertext)
    } catch (_: Throwable) {
        null
    } finally {
        key.fill(0)
    }

internal fun open_subscription_cache_noting(
    encrypted_b64: String,
    nonce_b64: String,
    key_sources: List<String>,
    raw_keks_b64: List<String>,
    constants_retired: Boolean,
): OpenedSubscriptionCache? {
    val decoder = java.util.Base64.getMimeDecoder()
    val ciphertext = runCatching { decoder.decode(encrypted_b64) }.getOrNull() ?: return null
    val nonce = runCatching { decoder.decode(nonce_b64) }.getOrNull() ?: return null
    if (nonce.size != 12) return null
    val (secret_sources, placeholder_sources) = key_sources.distinct().partition(::is_secret_identity_key)
    for (source in secret_sources) {
        open_cache_with(derive_subscriptions_key(source), nonce, ciphertext)
            ?.let { return OpenedSubscriptionCache(it, under_constant = false) }
    }
    for (kek_b64 in StorageWriteKey.real_decrypt_keks(raw_keks_b64)) {
        val raw = runCatching { decoder.decode(kek_b64) }.getOrNull() ?: continue
        if (raw.size != 32 || StorageWriteKey.is_public_mail_kek(raw)) {
            raw.fill(0)
            continue
        }
        open_cache_with(raw, nonce, ciphertext)?.let { return OpenedSubscriptionCache(it, under_constant = false) }
    }
    if (constants_retired) return null
    for (source in placeholder_sources) {
        open_cache_with(derive_subscriptions_key(source), nonce, ciphertext)
            ?.let { return OpenedSubscriptionCache(it, under_constant = true) }
    }
    for (raw in StorageWriteKey.public_mail_kek_raws()) {
        open_cache_with(raw, nonce, ciphertext)?.let { return OpenedSubscriptionCache(it, under_constant = true) }
    }
    return null
}

internal fun open_subscription_cache(
    encrypted_b64: String,
    nonce_b64: String,
    key_sources: List<String>,
    raw_keks_b64: List<String>,
    constants_retired: Boolean = false,
): ByteArray? =
    open_subscription_cache_noting(encrypted_b64, nonce_b64, key_sources, raw_keks_b64, constants_retired)?.plaintext

private const val CACHE_SAVE_ATTEMPTS = 4
private const val MAX_DELETE_SENDER_LENGTH = 255

data class SubscriptionCacheSnapshot(
    val tombstones: Map<String, String>,
    val entries: List<CachedSubscriptionEntry>?,
)

enum class SubscriptionCacheSave { saved, unwritable, failed }

data class StoredScan(val save: SubscriptionCacheSave, val new_senders: Set<String> = emptySet())

private fun is_deletable_sender(sender_email: String): Boolean =
    sender_email.length <= MAX_DELETE_SENDER_LENGTH && !sender_email.startsWith('@') && !sender_email.endsWith('@')

private class RemoteSubscriptionCache(
    val cache: JsonObject?,
    val nonce: String,
    val under_constant: Boolean,
)

private class SubscriptionCacheChange(
    val save: SubscriptionCacheSave,
    val cache: JsonObject? = null,
)

@Singleton
class SubscriptionCacheSync @Inject constructor(
    private val api: SubscriptionsApi,
    private val session_key_store: SessionKeyStore,
    private val deleted_store: DeletedSubscriptionsStore,
) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun sync_tombstones(): Map<String, String> = sync_subscriptions().tombstones

    suspend fun sync_subscriptions(): SubscriptionCacheSnapshot = mutex.withLock {
        val local = deleted_store.tombstones()
        try {
            sync_with_remote(local)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            SubscriptionCacheSnapshot(local, null)
        }
    }

    suspend fun store_scan_results(
        found: List<DiscoveredSubscription>,
        is_full_scan: Boolean,
    ): StoredScan {
        var known = emptySet<String>()
        val change = change_cache { cache ->
            known = cache_entries(cache).mapTo(HashSet()) { it.sender_email }
            if (found.isEmpty()) null else with_scanned_senders(cache, found, is_full_scan)
        }
        val new_senders = cache_entries(change.cache).map { it.sender_email }.filterTo(HashSet()) { it !in known }
        return StoredScan(change.save, new_senders)
    }

    suspend fun set_sender_status(
        sender_email: String,
        unsubscribed: Boolean,
        details: UnsubscribedSenderDetails? = null,
    ): SubscriptionCacheSave =
        change_cache { cache -> with_sender_status(cache, sender_email, unsubscribed, details) }.save

    suspend fun move_server_records(
        records: List<MailingListSubscription>,
        header_for: (String) -> String?,
    ): Set<String> {
        if (records.isEmpty()) return emptySet()
        var moved = emptySet<String>()
        val change = change_cache { cache ->
            val next = with_server_records(cache, records, header_for)
            moved = next.senders
            next.cache
        }
        if (change.save != SubscriptionCacheSave.saved || moved.isEmpty()) return emptySet()
        val stored = cache_entries(change.cache).mapTo(HashSet()) { it.sender_email }
        val tombstones = change.cache?.let(::cache_tombstones).orEmpty()
        val removable = moved.filter { sender ->
            (sender in stored || sender in tombstones) && is_deletable_sender(sender)
        }
        val removed = HashSet<String>()
        for (chunk in removable.chunked(DELETE_SUBSCRIPTIONS_LIMIT)) {
            val done = try {
                api.delete_senders(DeleteSubscriptionsRequest(chunk)).success
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                false
            }
            if (!done) break
            removed += chunk
        }
        return removed
    }

    private suspend fun read_remote(identity_key: String, constants_retired: Boolean): RemoteSubscriptionCache? {
        val remote = api.get_encrypted_cache()
        val encrypted = remote.encrypted_subscriptions?.takeIf { it.isNotBlank() }
            ?: return RemoteSubscriptionCache(null, "", false)
        val nonce = remote.subscriptions_nonce?.takeIf { it.isNotBlank() } ?: return null
        val opened = open_subscription_cache_noting(
            encrypted,
            nonce,
            listOf(identity_key) + session_key_store.get_previous_keys().orEmpty(),
            session_key_store.get_decrypt_keks(),
            constants_retired,
        ) ?: return null
        if (opened.under_constant) session_key_store.note_public_constant_use()
        val plaintext = opened.plaintext
        val cache = try {
            runCatching { json.parseToJsonElement(String(plaintext, Charsets.UTF_8)) as? JsonObject }.getOrNull()
        } finally {
            plaintext.fill(0)
        } ?: return null
        return RemoteSubscriptionCache(cache, nonce, opened.under_constant)
    }

    private suspend fun save_remote(cache: JsonObject, writable_key: String, expected_nonce: String): Boolean {
        val payload = cache.toString().toByteArray(Charsets.UTF_8)
        val sealed = try {
            seal_subscription_cache(payload, writable_key)
        } finally {
            payload.fill(0)
        }
        return try {
            api.save_encrypted_cache(
                SaveEncryptedSubscriptionCacheRequest(sealed.first, sealed.second, expected_nonce),
            ).success
        } catch (_: ApiError.Conflict) {
            false
        }
    }

    private suspend fun change_cache(change: (JsonObject?) -> JsonObject?): SubscriptionCacheChange = mutex.withLock {
        try {
            apply_change(change)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            SubscriptionCacheChange(SubscriptionCacheSave.failed)
        }
    }

    private suspend fun apply_change(change: (JsonObject?) -> JsonObject?): SubscriptionCacheChange {
        val failed = SubscriptionCacheChange(SubscriptionCacheSave.failed)
        val identity_key = session_key_store.get_identity_key()?.takeIf { it.isNotBlank() } ?: return failed
        if (!is_secret_identity_key(identity_key)) return SubscriptionCacheChange(SubscriptionCacheSave.unwritable)
        val constants_retired = session_key_store.public_constants_retired()
        repeat(CACHE_SAVE_ATTEMPTS) {
            val remote = read_remote(identity_key, constants_retired) ?: return failed
            val changed = change(remote.cache)
                ?: return SubscriptionCacheChange(SubscriptionCacheSave.saved, remote.cache)
            val next = compact_subscription_cache(
                apply_tombstones_to_cache(changed, deleted_store.tombstones()),
            )
            if (session_key_store.get_identity_key() != identity_key) return failed
            if (save_remote(next, identity_key, remote.nonce)) {
                return SubscriptionCacheChange(SubscriptionCacheSave.saved, next)
            }
        }
        return failed
    }

    private suspend fun sync_with_remote(local: Map<String, String>): SubscriptionCacheSnapshot {
        val identity_key = session_key_store.get_identity_key()?.takeIf { it.isNotBlank() }
            ?: return SubscriptionCacheSnapshot(local, null)
        val constants_retired = session_key_store.public_constants_retired()
        val writable_key = identity_key.takeIf(::is_secret_identity_key)
        if (writable_key == null && constants_retired) return SubscriptionCacheSnapshot(local, emptyList())
        val remote = read_remote(identity_key, constants_retired) ?: return SubscriptionCacheSnapshot(local, null)
        val cache = remote.cache ?: return SubscriptionCacheSnapshot(local, emptyList())
        val merged = merge_tombstones(cache_tombstones(cache), local)
        if (merged != local) deleted_store.replace_all(merged)
        val updated = compact_subscription_cache(apply_tombstones_to_cache(cache, merged))
        if (writable_key != null && (remote.under_constant || cache_needs_upload(cache, updated))) {
            try {
                save_remote(updated, writable_key, remote.nonce)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }
        return SubscriptionCacheSnapshot(merged, cache_entries(updated))
    }
}
