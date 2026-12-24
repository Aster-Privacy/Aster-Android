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

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.astermail.android.storage.SecurePrefs

@Serializable
private data class PendingSignOutEntry(
    val access: String,
    val refresh: String? = null,
    val csrf: String? = null,
    val created_at_ms: Long,
)

internal class PendingSignOutStore(
    private val context: Context,
    private val now_ms: () -> Long = System::currentTimeMillis,
) {
    private val prefs by lazy { SecurePrefs.open(context, prefs_name) }
    private val json = Json { ignoreUnknownKeys = true }

    fun hold(tokens: SignOutTokens): Boolean = synchronized(lock) { write(tokens, now_ms()) }

    fun find(id: String): SignOutTokens? = synchronized(lock) {
        read(id)?.let { SignOutTokens(it.access, it.refresh, it.csrf, id) }
    }

    fun update(tokens: SignOutTokens) {
        synchronized(lock) {
            read(tokens.id)?.let { write(tokens, minOf(it.created_at_ms, now_ms())) }
        }
    }

    fun remove(id: String) {
        synchronized(lock) { prefs.edit().remove(id).commit() }
    }

    fun all(): List<SignOutTokens> = synchronized(lock) {
        val now = now_ms()
        val oldest = now - max_age_ms
        prefs.all.keys.toList().mapNotNull { id ->
            val entry = read(id)
            if (entry == null || entry.created_at_ms < oldest) {
                prefs.edit().remove(id).commit()
                null
            } else {
                val tokens = SignOutTokens(entry.access, entry.refresh, entry.csrf, id)
                if (entry.created_at_ms > now) write(tokens, now)
                tokens
            }
        }
    }

    private fun read(id: String): PendingSignOutEntry? = runCatching {
        prefs.getString(id, null)?.let { json.decodeFromString<PendingSignOutEntry>(it) }
    }.getOrNull()

    private fun write(tokens: SignOutTokens, created_at_ms: Long): Boolean {
        val entry = PendingSignOutEntry(tokens.access, tokens.refresh, tokens.csrf, created_at_ms)
        return prefs.edit().putString(tokens.id, json.encodeToString(entry)).commit()
    }

    companion object {
        const val prefs_name = "aster_pending_sign_outs_v1"
        val max_age_ms: Long = TimeUnit.DAYS.toMillis(30)
        private val lock = Any()
    }
}

class PendingSignOutWorker(
    private val context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        val auth = EntryPointAccessors.fromApplication(
            context.applicationContext,
            PendingSignOutEntryPoint::class.java,
        ).auth_repository()
        if (auth.retry_pending_sign_outs(inputData.getString(entry_key))) Result.success() else Result.retry()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        Result.retry()
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface PendingSignOutEntryPoint {
        fun auth_repository(): AuthRepository
    }

    companion object {
        private const val work_prefix = "pending_sign_out_"
        private const val entry_key = "entry_id"
        private const val delay_seconds = 30L

        fun enqueue(manager: WorkManager, entry_id: String) {
            val request = OneTimeWorkRequestBuilder<PendingSignOutWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf(entry_key to entry_id))
                .setInitialDelay(delay_seconds, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, delay_seconds, TimeUnit.SECONDS)
                .build()
            manager.enqueueUniqueWork(work_prefix + entry_id, ExistingWorkPolicy.KEEP, request)
        }

        fun enqueue_if_needed(context: Context) {
            val held = PendingSignOutStore(context).all()
            if (held.isEmpty()) return
            val manager = WorkManager.getInstance(context)
            held.forEach { enqueue(manager, it.id) }
        }
    }
}
