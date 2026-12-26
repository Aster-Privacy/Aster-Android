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

import org.astermail.android.BuildConfig
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.astermail.android.api.auth.AuthApi
import org.astermail.android.api.auth.PublicProfile

private val ASTER_DOMAINS = setOf("astermail.org", "aster.cx", "aster.me", "astermail.me", "astermail.net")

private const val PROFILE_RESOLVE_TTL_MS = 30L * 60L * 1000L
private const val PROFILE_STORE_FILE = "aster_peer_profiles.json"
private const val PROFILE_STORE_MAX_ENTRIES = 400
private const val PROFILE_STORE_MAX_PICTURE_CHARS = 48 * 1024
private const val PROFILE_STORE_SAVE_DELAY_MS = 1500L
private const val LOOKUP_SETTINGS_CHECKS = 10
private const val LOOKUP_SETTINGS_WAIT_MS = 500L

private val profile_store_json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

internal fun encode_profile_store(profiles: Map<String, PublicProfile?>): String {
    val kept = LinkedHashMap<String, PublicProfile>()
    for ((email, profile) in profiles) {
        if (profile == null) continue
        val picture = profile.profile_picture?.takeIf { it.isNotBlank() && it.length <= PROFILE_STORE_MAX_PICTURE_CHARS }
        val trimmed = PublicProfile(display_name = profile.display_name, profile_picture = picture, profile_color = profile.profile_color)
        if (trimmed.profile_picture.isNullOrBlank() && trimmed.profile_color.isNullOrBlank()) continue
        kept[email] = trimmed
        if (kept.size >= PROFILE_STORE_MAX_ENTRIES) break
    }
    return profile_store_json.encodeToString(
        kotlinx.serialization.builtins.MapSerializer(
            kotlinx.serialization.serializer<String>(),
            PublicProfile.serializer(),
        ),
        kept,
    )
}

internal fun decode_profile_store(text: String): Map<String, PublicProfile> =
    runCatching {
        profile_store_json.decodeFromString(
            kotlinx.serialization.builtins.MapSerializer(
                kotlinx.serialization.serializer<String>(),
                PublicProfile.serializer(),
            ),
            text,
        )
    }.getOrDefault(emptyMap())
        .filterKeys { it.contains('@') && is_aster_domain(it.substringAfter('@')) }

private const val MAX_PROFILE_LOOKUP_BATCH = 50

fun is_aster_domain(domain: String): Boolean = ASTER_DOMAINS.contains(domain.lowercase(java.util.Locale.ROOT))

object AsterProfileResolverHolder {
    @Volatile var shared: AsterProfileResolver? = null
}

@Singleton
class AsterProfileResolver @Inject constructor(
    private val auth_api_provider: dagger.Lazy<AuthApi>,
    private val lookup_settings: SenderLookupSettings? = null,
) {
    private val auth_api: AuthApi
        get() = auth_api_provider.get()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _profiles = MutableStateFlow<Map<String, PublicProfile?>>(emptyMap())
    val profiles: StateFlow<Map<String, PublicProfile?>> = _profiles.asStateFlow()

    private val pending = mutableSetOf<String>()
    private val resolved_at = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private var flush_job: Job? = null
    private val stored_only = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile private var store_file: java.io.File? = null
    private var save_job: Job? = null

    private val clear_generation = java.util.concurrent.atomic.AtomicLong(0L)

    fun attach_store(dir: java.io.File) {
        val file = java.io.File(dir, PROFILE_STORE_FILE)
        val generation = clear_generation.get()
        val stored = runCatching { if (file.isFile) decode_profile_store(file.readText()) else emptyMap() }
            .getOrDefault(emptyMap())
        synchronized(clear_generation) {
            if (clear_generation.get() != generation) {
                runCatching { file.delete() }
                store_file = file
                return
            }
            var unsaved = false
            _profiles.update { current ->
                unsaved = current.keys.any { it !in stored }
                val merged = current.toMutableMap()
                for ((email, profile) in stored) {
                    if (merged.containsKey(email)) continue
                    merged[email] = profile
                    stored_only.add(email)
                }
                merged
            }
            store_file = file
            if (unsaved) schedule_save()
        }
    }

    private fun schedule_save() {
        val file = store_file ?: return
        synchronized(clear_generation) {
            val generation = clear_generation.get()
            save_job?.cancel()
            save_job = scope.launch {
                delay(PROFILE_STORE_SAVE_DELAY_MS)
                runCatching {
                    val tmp = java.io.File(file.parentFile, file.name + ".tmp")
                    tmp.writeText(encode_profile_store(_profiles.value))
                    synchronized(clear_generation) {
                        if (clear_generation.get() != generation) {
                            tmp.delete()
                        } else if (!tmp.renameTo(file)) {
                            file.delete()
                            tmp.renameTo(file)
                        }
                    }
                }
            }
        }
    }

    private fun recently_resolved(email: String): Boolean {
        val at = resolved_at[email] ?: return false
        if (System.currentTimeMillis() - at < PROFILE_RESOLVE_TTL_MS) return true
        resolved_at.remove(email)
        return false
    }

    fun prime(email: String, display_name: String?, profile_picture: String?, profile_color: String? = null) {
        val lower = email.trim().lowercase(java.util.Locale.ROOT)
        if (lower.isEmpty() || !lower.contains('@')) return
        val domain = lower.substringAfter('@', "")
        if (!is_aster_domain(domain)) return
        val has_any = !display_name.isNullOrBlank() || !profile_picture.isNullOrBlank() || !profile_color.isNullOrBlank()
        if (!has_any) return
        synchronized(clear_generation) {
            val existing = _profiles.value[lower]
            val merged = PublicProfile(
                display_name = display_name?.takeIf { it.isNotBlank() } ?: existing?.display_name,
                profile_picture = profile_picture?.takeIf { it.isNotBlank() } ?: existing?.profile_picture,
                profile_color = profile_color?.takeIf { it.isNotBlank() } ?: existing?.profile_color,
            )
            _profiles.value = _profiles.value + (lower to merged)
            stored_only.remove(lower)
        }
    }

    fun request(email: String) {
        val lower = email.trim().lowercase(java.util.Locale.ROOT)
        if (lower.isEmpty() || !lower.contains('@')) return
        val domain = lower.substringAfter('@', "")
        if (!is_aster_domain(domain)) return
        if (_profiles.value[lower]?.profile_picture?.isNotBlank() == true && !stored_only.contains(lower)) return
        if (recently_resolved(lower)) return
        synchronized(clear_generation) {
            if (!pending.add(lower)) return
            if (flush_job == null) {
                flush_job = scope.launch {
                    delay(150)
                    flush()
                }
            }
        }
    }

    suspend fun resolve_picture(email: String): String? {
        val lower = email.trim().lowercase(java.util.Locale.ROOT)
        resolve_pictures(listOf(lower))
        return _profiles.value[lower]?.profile_picture?.takeIf { it.isNotBlank() }
    }

    suspend fun resolve_pictures(emails: Collection<String>) {
        val generation = clear_generation.get()
        val wanted = emails.asSequence()
            .map { it.trim().lowercase(java.util.Locale.ROOT) }
            .filter { it.contains('@') && is_aster_domain(it.substringAfter('@', "")) }
            .distinct()
            .filter { _profiles.value[it]?.profile_picture.isNullOrBlank() && !recently_resolved(it) }
            .take(MAX_PROFILE_LOOKUP_BATCH)
            .toList()
        if (wanted.isEmpty()) return
        if (!withContext(Dispatchers.IO) { lookups_allowed() == true }) return
        val fetched = auth_api.batch_profiles(wanted).profiles
        synchronized(clear_generation) {
            if (clear_generation.get() != generation) return
            val current = _profiles.value
            _profiles.value = current + wanted.associateWith { merge_profiles(current[it], fetched[it]) }
            val now = System.currentTimeMillis()
            for (email in wanted) resolved_at[email] = now
        }
    }

    fun request_all(emails: Collection<String>) {
        if (!org.astermail.android.api.network.should_prefetch_sender_profiles(
                org.astermail.android.api.network.low_network_state.active(),
            )
        ) {
            return
        }
        for (email in emails.toSet()) request(email)
    }

    fun clear() {
        synchronized(clear_generation) {
            clear_generation.incrementAndGet()
            pending.clear()
            resolved_at.clear()
            stored_only.clear()
            flush_job?.cancel()
            flush_job = null
            save_job?.cancel()
            save_job = null
            _profiles.value = emptyMap()
            store_file?.let { runCatching { it.delete() } }
        }
    }

    private fun merge_profiles(existing: PublicProfile?, fetched: PublicProfile?): PublicProfile? {
        if (existing == null) return fetched
        if (fetched == null) return existing
        return PublicProfile(
            display_name = fetched.display_name?.takeIf { it.isNotBlank() } ?: existing.display_name,
            profile_picture = fetched.profile_picture?.takeIf { it.isNotBlank() } ?: existing.profile_picture,
            profile_color = fetched.profile_color?.takeIf { it.isNotBlank() } ?: existing.profile_color,
        )
    }

    fun saved_pictures_allowed(): Boolean = lookups_allowed() == true

    private fun lookups_allowed(): Boolean? = if (lookup_settings == null) true else lookup_settings.lookups_allowed()

    private suspend fun await_lookups_allowed(): Boolean {
        repeat(LOOKUP_SETTINGS_CHECKS) {
            lookups_allowed()?.let { return it }
            delay(LOOKUP_SETTINGS_WAIT_MS)
        }
        return lookups_allowed() == true
    }

    private fun mark_without_profile(emails: List<String>, generation: Long): Boolean =
        synchronized(clear_generation) {
            if (clear_generation.get() != generation) return@synchronized false
            val current = _profiles.value
            _profiles.value = current + emails.filter { !current.containsKey(it) }.associateWith { null }
            true
        }

    private suspend fun flush() {
        val job = currentCoroutineContext()[Job]
        val allowed = await_lookups_allowed()
        val to_query: List<String>
        val generation: Long
        synchronized(clear_generation) {
            if (job?.isActive == false) return
            generation = clear_generation.get()
            to_query = pending.toList()
            pending.clear()
            flush_job = null
        }
        if (to_query.isEmpty()) return
        if (!allowed) {
            mark_without_profile(to_query, generation)
            return
        }
        for (chunk in to_query.chunked(MAX_PROFILE_LOOKUP_BATCH)) {
            try {
                val resp = auth_api.batch_profiles(chunk)
                synchronized(clear_generation) {
                    if (clear_generation.get() != generation) return
                    val current = _profiles.value.toMutableMap()
                    val now = System.currentTimeMillis()
                    for (email in chunk) {
                        val fetched = resp.profiles[email]
                        current[email] = if (stored_only.contains(email)) fetched else merge_profiles(current[email], fetched)
                        stored_only.remove(email)
                        resolved_at[email] = now
                    }
                    _profiles.value = current
                    schedule_save()
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (BuildConfig.DEBUG) android.util.Log.w("AsterProfileResolver", "batch_profiles failed: ${t.javaClass.simpleName}")
                if (!mark_without_profile(chunk, generation)) return
            }
        }
    }
}
