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

import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.contentType
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.astermail.android.api.ApiClient
import org.astermail.android.api.ApiError
import org.astermail.android.storage.SessionKeyStore

const val invite_calendar_context = "astermail-calendar-v2"
const val invite_calendar_api_base = "/api/calendar/v1"
private const val invite_event_page_size = 500
private const val invite_event_page_cap = 40
private const val invite_key_wait_ms = 5_000L
private val invite_path_id_pattern = Regex("^[A-Za-z0-9_-]{1,128}$")

fun invite_path_id(id: String): String? = id.takeIf { invite_path_id_pattern.matches(it) }

object invite_calendar_bases {
    private val lock = Any()
    private var generation: Long = Long.MIN_VALUE
    private val bases = ArrayList<ByteArray>()

    fun replace(next: List<ByteArray>, next_generation: Long, current_generation: () -> Long) {
        synchronized(lock) {
            if (current_generation() != next_generation) return
            bases.forEach { it.fill(0) }
            bases.clear()
            next.filter { it.size == 32 }.forEach { bases.add(it.copyOf()) }
            generation = next_generation
        }
    }

    fun snapshot(current_generation: Long): List<ByteArray> = synchronized(lock) {
        if (current_generation != generation) emptyList() else bases.map { it.copyOf() }
    }

    fun clear() {
        synchronized(lock) {
            bases.forEach { it.fill(0) }
            bases.clear()
            generation = Long.MIN_VALUE
        }
    }
}

@Serializable
data class invite_calendar_row(
    val id: String,
    val is_default: Boolean = false,
    val deleted: Boolean = false,
)

@Serializable
data class invite_calendars_response(
    val calendars: List<invite_calendar_row> = emptyList(),
)

@Serializable
data class invite_event_row(
    val id: String,
    val calendar_id: String,
    val encrypted_blob: String? = null,
    val blob_nonce: String? = null,
    val version: Long = 0,
    val deleted: Boolean = false,
)

@Serializable
data class invite_events_response(
    val events: List<invite_event_row> = emptyList(),
    val next_cursor: String? = null,
)

@Serializable
data class invite_mutation_response(
    val id: String? = null,
    val version: Long = 0,
)

@Serializable
data class invite_create_event_request(
    val calendar_id: String,
    val encrypted_blob: String,
    val blob_nonce: String,
    val id: String,
)

@Serializable
data class invite_update_event_request(
    val calendar_id: String? = null,
    val encrypted_blob: String,
    val blob_nonce: String,
    val expected_version: Long? = null,
)

interface invite_calendar_transport {
    suspend fun calendars(): List<invite_calendar_row>
    suspend fun events(): List<invite_event_row>
    suspend fun event(id: String): invite_event_row?
    suspend fun create(request: invite_create_event_request): invite_mutation_response
    suspend fun update(id: String, request: invite_update_event_request): invite_mutation_response
    suspend fun delete(id: String, expected_version: Long?)
}

class invite_calendar_http(private val client: ApiClient) : invite_calendar_transport {
    private val base get() = "${client.base_url}$invite_calendar_api_base"

    override suspend fun calendars(): List<invite_calendar_row> {
        val response = client.http.get("$base/calendars")
        return decode_or_throw<invite_calendars_response>(response).calendars
    }

    override suspend fun events(): List<invite_event_row> {
        val rows = ArrayList<invite_event_row>()
        var cursor: String? = null
        repeat(invite_event_page_cap) {
            val response = client.http.get("$base/events") {
                parameter("limit", invite_event_page_size)
                cursor?.let { parameter("cursor", it) }
            }
            val page: invite_events_response = decode_or_throw(response)
            rows.addAll(page.events)
            cursor = page.next_cursor?.takeIf { it.isNotBlank() }
            if (cursor == null) return rows
        }
        throw ApiError.UnknownError("event_page_limit")
    }

    override suspend fun event(id: String): invite_event_row? {
        val path = invite_path_id(id) ?: return null
        val response = client.http.get("$base/events/$path")
        if (response.status.value == 404) return null
        return decode_or_throw(response)
    }

    override suspend fun create(request: invite_create_event_request): invite_mutation_response {
        val response = client.http.post("$base/events") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
    }

    override suspend fun update(id: String, request: invite_update_event_request): invite_mutation_response {
        val path = invite_path_id(id) ?: throw ApiError.NotFoundError
        val response = client.http.put("$base/events/$path") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            setBody(request)
        }
        return decode_or_throw(response)
    }

    override suspend fun delete(id: String, expected_version: Long?) {
        val path = invite_path_id(id) ?: throw ApiError.NotFoundError
        val response = client.http.delete("$base/events/$path") {
            expected_version?.let { parameter("expected_version", it) }
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
        }
        if (response.status.value !in 200..299) {
            val body = try { response.body<String>() } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
    }

    private suspend inline fun <reified T> decode_or_throw(response: HttpResponse): T {
        if (response.status.value !in 200..299) {
            val body = try { response.body<String>() } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
        return try {
            response.body()
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            throw ApiError.UnknownError(t.message ?: "decode failed")
        }
    }
}

private fun expected_version(version: Long?): Long? = version?.takeIf { it >= 1 }

class invite_calendar_ledger(private val store: android.content.SharedPreferences? = null) {
    private val lock: Any = store ?: Any()
    private val levels = HashMap<String, Int>()
    private val revisions = HashMap<String, Long>()

    fun rejects(id: String, level: Int): Boolean = synchronized(lock) {
        val known = store?.getInt("level:$id", 0) ?: levels[id] ?: return false
        calendar_record_rejected(level, in_v3_ledger = known >= calendar_format_v3, in_bound_ledger = known >= 2)
    }

    fun record(id: String, level: Int) {
        synchronized(lock) {
            val old = store?.getInt("level:$id", 0) ?: levels[id] ?: 0
            if (level <= old) return
            if (store == null) levels[id] = level else check(store.edit().putInt("level:$id", level).commit())
        }
    }

    fun known_revision(id: String): Long = synchronized(lock) { store?.getLong("revision:$id", 0L) ?: revisions[id] ?: 0L }

    fun observe_revision(id: String, revision: Long) {
        synchronized(lock) {
            if (revision <= known_revision(id)) return
            if (store == null) revisions[id] = revision else check(store.edit().putLong("revision:$id", revision).commit())
        }
    }

    fun clear() {
        synchronized(lock) {
            levels.clear()
            revisions.clear()
        }
    }
}

class invite_calendar_session(
    private val transport: invite_calendar_transport,
    private val keys: calendar_keys,
    private val ledger: invite_calendar_ledger,
    private val clock: () -> Long = System::currentTimeMillis,
    private val new_id: () -> String = { UUID.randomUUID().toString() },
) : invite_calendar_backend {
    private var cached: MutableList<invite_stored_event>? = null

    private fun ledger_key(calendar_id: String, id: String): String = "$calendar_id\u0000$id"

    fun open_row(row: invite_event_row): invite_stored_event? {
        if (row.deleted) return null
        val encrypted = row.encrypted_blob ?: return null
        val nonce = row.blob_nonce ?: return null
        val binding = calendar_binding(row.calendar_id, row.id)
        return try {
            val result = keys.decrypt_detailed(encrypted, nonce, binding)
            val level = calendar_record_level(result)
            val key = ledger_key(row.calendar_id, row.id)
            if (ledger.rejects(key, level)) return null
            val revision = read_calendar_revision(result.plaintext)
            if (calendar_revision_rejected(revision, ledger.known_revision(key))) return null
            val blob = decode_event_blob(result.plaintext)
            ledger.record(key, level)
            ledger.observe_revision(key, revision)
            invite_stored_event(row.id, row.calendar_id, row.version, blob)
        } catch (t: CancellationException) {
            throw t
        } catch (_: Throwable) {
            null
        }
    }

    private fun seal(blob: event_blob, calendar_id: String, id: String): encrypted_payload {
        val key = ledger_key(calendar_id, id)
        val revision = next_calendar_revision(clock(), ledger.known_revision(key))
        val payload = keys.encrypt(stamp_calendar_revision(encode_event_blob(blob), revision), calendar_binding(calendar_id, id))
        ledger.observe_revision(key, revision)
        ledger.record(key, keys.write_format)
        return payload
    }

    private fun remember(event: invite_stored_event) {
        val list = cached ?: return
        val index = list.indexOfFirst { it.id == event.id }
        if (index >= 0) list[index] = event else list.add(event)
    }

    override suspend fun events(): List<invite_stored_event> {
        cached?.let { return it.toList() }
        val opened = withContext(Dispatchers.IO) { transport.events() }
            .let { rows -> withContext(Dispatchers.Default) { rows.mapNotNull { open_row(it) } } }
        cached = opened.toMutableList()
        return opened
    }

    override suspend fun event(id: String): invite_stored_event? {
        val row = withContext(Dispatchers.IO) { transport.event(id) } ?: return null
        val opened = withContext(Dispatchers.Default) { open_row(row) }
        if (opened == null) {
            cached?.removeAll { it.id == id }
        } else {
            remember(opened)
        }
        return opened
    }

    override suspend fun calendars(): List<invite_calendar_info> =
        withContext(Dispatchers.IO) { transport.calendars() }
            .filter { !it.deleted && invite_path_id(it.id) != null }
            .map { invite_calendar_info(it.id, it.is_default) }

    override suspend fun create(calendar_id: String, blob: event_blob): invite_stored_event? {
        if (invite_path_id(calendar_id) == null) return null
        val id = new_id()
        val payload = withContext(Dispatchers.Default) { seal(blob, calendar_id, id) }
        val response = withContext(Dispatchers.IO) {
            transport.create(invite_create_event_request(calendar_id, payload.encrypted_blob, payload.blob_nonce, id))
        }
        val created = invite_stored_event(response.id ?: id, calendar_id, response.version, blob)
        remember(created)
        return created
    }

    override suspend fun update(event: invite_stored_event, blob: event_blob): invite_stored_event? {
        val payload = withContext(Dispatchers.Default) { seal(blob, event.calendar_id, event.id) }
        val response = withContext(Dispatchers.IO) {
            transport.update(
                event.id,
                invite_update_event_request(
                    encrypted_blob = payload.encrypted_blob,
                    blob_nonce = payload.blob_nonce,
                    expected_version = expected_version(event.version),
                ),
            )
        }
        val updated = event.copy(version = response.version.takeIf { it > 0 } ?: event.version, blob = blob)
        remember(updated)
        return updated
    }

    override suspend fun delete(event: invite_stored_event): Boolean {
        withContext(Dispatchers.IO) { transport.delete(event.id, expected_version(event.version)) }
        cached?.removeAll { it.id == event.id }
        return true
    }

    fun close() {
        keys.clear()
        cached = null
    }
}

@Singleton
class invite_calendar_service @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val client: ApiClient,
    private val session_key_store: SessionKeyStore,
    private val vault_keys: calendar_vault_keys,
) {
    private val transport: invite_calendar_transport by lazy { invite_calendar_http(client) }

    @Volatile
    private var available: Pair<Long, Boolean>? = null

    init {
        session_key_store.add_clear_listener {
            vault_keys.clear()
            available = null
        }
    }

    suspend fun calendar_available(): Boolean {
        val generation = session_key_store.account_kek_generation()
        available?.takeIf { it.first == generation }?.let { return it.second }
        return try {
            withContext(Dispatchers.IO) { transport.calendars() }
            available = generation to true
            true
        } catch (t: CancellationException) {
            throw t
        } catch (_: ApiError.NotFoundError) {
            available = generation to false
            false
        } catch (_: Throwable) {
            true
        }
    }

    private fun build_keys(): calendar_keys? {
        val identity_key = session_key_store.get_identity_key()?.takeIf { it.isNotBlank() } ?: return null
        val generation = session_key_store.account_kek_generation()
        val write_kek = session_key_store.get_account_write_kek(invite_calendar_context)?.takeIf { it.size == 32 }
        val bases = invite_calendar_bases.snapshot(generation).toMutableList()
        if (write_kek != null && bases.none { it.contentEquals(write_kek) }) bases.add(write_kek.copyOf())
        val local_pq = resolve_calendar_pq_secrets(
            session_key_store.get_ratchet_pq_identity_secret(),
            null,
            session_key_store.get_ratchet_previous_keys_json(),
        )
        val vault_pq = vault_keys.cached_secrets()
        val pq = merge_calendar_pq_secrets(vault_pq?.current, vault_pq, local_pq)
        val v3 = try {
            build_calendar_v3_keyring(write_kek, bases, pq)
        } finally {
            pq.all.forEach { it.fill(0) }
            local_pq.all.forEach { it.fill(0) }
            vault_pq?.all?.forEach { it.fill(0) }
        }
        val legacy = (listOf(identity_key) + session_key_store.get_previous_keys().orEmpty())
            .filter { it.isNotBlank() }
            .distinct()
            .mapNotNull { runCatching { derive_calendar_key(it) }.getOrNull() }
        if (legacy.isEmpty()) {
            write_kek?.fill(0)
            bases.forEach { it.fill(0) }
            v3.clear()
            return null
        }
        return calendar_keys(write_kek = write_kek, read_keks = bases, legacy_keys = legacy, v3 = v3)
    }

    suspend fun open_session(write: Boolean): invite_calendar_session? {
        session_key_store.await_account_key_load(invite_key_wait_ms)
        val generation = session_key_store.account_kek_generation()
        val owner = session_key_store.get_user_id()?.takeIf { it.isNotBlank() } ?: return null
        val ledger = withContext(Dispatchers.IO) {
            invite_calendar_ledger(org.astermail.android.storage.SecurePrefs.open(context, "aster_calendar_ledger_$owner"))
        }
        val keys = withContext(Dispatchers.Default) { build_keys() } ?: return null
        if ((write && !keys.can_write) || owner != session_key_store.get_user_id() ||
            generation != session_key_store.account_kek_generation()
        ) {
            keys.clear()
            return null
        }
        return invite_calendar_session(transport, keys, ledger)
    }

    suspend fun <T> with_session(write: Boolean, block: suspend (invite_calendar_session) -> T): T? {
        val session = open_session(write) ?: return null
        return try {
            block(session)
        } finally {
            session.close()
        }
    }
}
