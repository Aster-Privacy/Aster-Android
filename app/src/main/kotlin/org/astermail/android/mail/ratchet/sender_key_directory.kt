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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import org.astermail.android.api.ratchet.OwnRatchetIdentityLookup
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.RatchetIdentityHistoryEntry
import org.astermail.android.api.ratchet.RatchetLookupThrottledException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

const val SENDER_KEY_TTL_MS: Long = 5L * 60L * 1000L
const val SENDER_KEY_BACKOFF_BASE_MS: Long = 2_000L
const val SENDER_KEY_BACKOFF_MAX_MS: Long = 5L * 60L * 1000L
private const val SENDER_KEY_MAX_ENTRIES = 2_000

object SenderKeyInvalidation {
    private val generation = AtomicLong(0L)
    private val serials = AtomicLong(0L)

    fun last_serial(): Long = serials.get()

    fun next_serial(): Long = serials.incrementAndGet()

    fun current(): Long = generation.get()

    fun invalidate_all() {
        generation.incrementAndGet()
    }
}

class SenderKeyBackoff(private val clock: () -> Long = System::currentTimeMillis) {
    private var blocked_until = 0L
    private var throttled_in_a_row = 0

    @Synchronized
    fun blocked(): Boolean = clock() < blocked_until

    @Synchronized
    fun note_success() {
        throttled_in_a_row = 0
    }

    @Synchronized
    fun note_throttled(retry_after_ms: Long?) {
        throttled_in_a_row = (throttled_in_a_row + 1).coerceAtMost(16)
        val backoff = (SENDER_KEY_BACKOFF_BASE_MS shl (throttled_in_a_row - 1)).coerceAtMost(SENDER_KEY_BACKOFF_MAX_MS)
        blocked_until = maxOf(blocked_until, clock() + maxOf(retry_after_ms ?: 0L, backoff))
    }

    @Synchronized
    fun reset() {
        blocked_until = 0L
        throttled_in_a_row = 0
    }
}

class TimedLookup<T>(val value: T, val fetched_at: Long, val serial: Long)

class SenderKeyLookupCache<T : Any>(
    private val ttl_ms: Long = SENDER_KEY_TTL_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val backoff: SenderKeyBackoff = SenderKeyBackoff(clock),
) {
    private class AbandonedFetch : Exception()

    private val lock = Any()
    private val entries = HashMap<String, TimedLookup<T>>()
    private val in_flight = HashMap<String, CompletableDeferred<TimedLookup<T>?>>()
    private var generation = 0L

    suspend fun get(key: String, fresh: Boolean, fetch: suspend () -> T?): TimedLookup<T>? {
        while (true) {
            var leader: CompletableDeferred<TimedLookup<T>?>? = null
            var started_generation = 0L
            val flight = synchronized(lock) {
                val now = clock()
                if (!fresh) {
                    val cached = entries[key]
                    if (cached != null && now - cached.fetched_at in 0..ttl_ms) return cached
                }
                in_flight[key] ?: run {
                    if (backoff.blocked()) return null
                    started_generation = generation
                    CompletableDeferred<TimedLookup<T>?>().also {
                        leader = it
                        in_flight[key] = it
                    }
                }
            }
            val own = leader
            if (own == null) {
                try {
                    return flight.await()
                } catch (_: AbandonedFetch) {
                    continue
                }
            }
            return lead(key, own, started_generation, fetch)
        }
    }

    private suspend fun lead(
        key: String,
        flight: CompletableDeferred<TimedLookup<T>?>,
        started_generation: Long,
        fetch: suspend () -> T?,
    ): TimedLookup<T>? {
        val value = try {
            fetch()
        } catch (cancelled: CancellationException) {
            synchronized(lock) { if (in_flight[key] === flight) in_flight.remove(key) }
            flight.completeExceptionally(AbandonedFetch())
            throw cancelled
        } catch (throttled: RatchetLookupThrottledException) {
            backoff.note_throttled(throttled.retry_after_ms)
            null
        } catch (_: Throwable) {
            null
        }
        val hit = synchronized(lock) {
            if (in_flight[key] === flight) in_flight.remove(key)
            if (value == null) return@synchronized null
            val fetched = TimedLookup(value, clock(), SenderKeyInvalidation.next_serial())
            if (generation == started_generation) {
                if (entries.size >= SENDER_KEY_MAX_ENTRIES) entries.clear()
                entries[key] = fetched
            }
            fetched
        }
        if (hit != null) backoff.note_success()
        flight.complete(hit)
        return hit
    }

    fun invalidate(key: String) {
        synchronized(lock) {
            generation++
            entries.remove(key)
            in_flight.remove(key)
        }
    }

    fun clear() {
        synchronized(lock) {
            generation++
            entries.clear()
            in_flight.clear()
        }
    }
}

class SenderKeyDirectory(
    private val ratchet_api: RatchetApi,
    private val scope: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
    ttl_ms: Long = SENDER_KEY_TTL_MS,
) {
    private class Evaluation(val standing: SenderKeyStanding, val stamp: Long?)

    private val backoff = SenderKeyBackoff(clock)
    private val current = SenderKeyLookupCache<OwnRatchetIdentityLookup>(ttl_ms, clock, backoff)
    private val history = SenderKeyLookupCache<List<RatchetIdentityHistoryEntry>>(ttl_ms, clock, backoff)
    private val judged = ConcurrentHashMap<String, Long>()
    private val scope_lock = Any()

    @Volatile
    private var seen_generation = SenderKeyInvalidation.current()

    @Volatile
    private var seen_scope: String? = null

    suspend fun standing(
        username: String,
        email: String,
        identity_key: String,
        received_at_us: Long?,
    ): SenderKeyStanding {
        val key = "${follow_scope()}\u0000$email"
        val started = SenderKeyInvalidation.last_serial()
        val first = evaluate(username, email, key, identity_key, received_at_us, fresh = false)
        if (SenderKeyRetirement.confirms(first.standing)) return first.standing
        val stamp = first.stamp ?: return first.standing
        val judged_key = "$key\u0000$identity_key"
        val settled = first.standing != SenderKeyStanding.UNAVAILABLE && judged[judged_key] == stamp
        if (stamp > started || settled) {
            remember_judged(judged_key, first)
            return first.standing
        }
        val second = evaluate(username, email, key, identity_key, received_at_us, fresh = true)
        if (second.stamp == null) return first.standing
        remember_judged(judged_key, second)
        return second.standing
    }

    suspend fun published_history(username: String, email: String): List<RatchetIdentityHistoryEntry>? {
        val key = "${follow_scope()}\u0000$email"
        return history.get(key, false) { ratchet_api.fetch_identity_history(username, email) }?.value
    }

    fun invalidate(email: String) {
        val key = "${follow_scope()}\u0000$email"
        current.invalidate(key)
        history.invalidate(key)
        judged.keys.removeIf { it.startsWith("$key\u0000") }
    }

    private fun remember_judged(judged_key: String, result: Evaluation) {
        val stamp = result.stamp ?: return
        if (result.standing == SenderKeyStanding.UNAVAILABLE) return
        if (judged.size >= SENDER_KEY_MAX_ENTRIES) judged.clear()
        judged[judged_key] = stamp
    }

    private fun follow_scope(): String {
        val generation = SenderKeyInvalidation.current()
        val active = runCatching { scope() }.getOrNull()
        synchronized(scope_lock) {
            if (generation != seen_generation || active != seen_scope) {
                current.clear()
                history.clear()
                judged.clear()
                backoff.reset()
                seen_generation = generation
                seen_scope = active
            }
        }
        return active.orEmpty()
    }

    private suspend fun evaluate(
        username: String,
        email: String,
        key: String,
        identity_key: String,
        received_at_us: Long?,
        fresh: Boolean,
    ): Evaluation {
        val published = current.get(key, fresh) { read_current(username, email) }
        val found = published?.value as? OwnRatchetIdentityLookup.Found
        if (published != null && found != null && found.identity.kem_identity_key == identity_key) {
            if (received_at_us == null) return Evaluation(SenderKeyStanding.CURRENT, published.serial)
            val listed = history.get(key, fresh) { ratchet_api.fetch_identity_history(username, email) }
                ?: return Evaluation(SenderKeyStanding.CURRENT, published.serial)
            return Evaluation(
                SenderKeyRetirement.current_standing(identity_key, listed.value, received_at_us),
                minOf(published.serial, listed.serial),
            )
        }
        val listed = history.get(key, fresh) { ratchet_api.fetch_identity_history(username, email) }
            ?: return Evaluation(SenderKeyStanding.UNAVAILABLE, published?.serial)
        val stamp = published?.let { minOf(it.serial, listed.serial) } ?: listed.serial
        return Evaluation(SenderKeyRetirement.history_standing(identity_key, listed.value, received_at_us), stamp)
    }

    private suspend fun read_current(username: String, email: String): OwnRatchetIdentityLookup? =
        when (val lookup = ratchet_api.fetch_own_ratchet_identity(username, email)) {
            OwnRatchetIdentityLookup.Unavailable -> null
            else -> lookup
        }
}
