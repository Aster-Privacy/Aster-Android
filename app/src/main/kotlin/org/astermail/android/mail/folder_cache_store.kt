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

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.astermail.android.auth.same_account
import org.astermail.android.storage.search.AsterDatabase
import org.astermail.android.storage.search.FolderRowDao

private const val folder_cache_meta_prefs = "aster_folder_cache_meta"
private const val folder_cache_layout_key = "layout_signature"
private const val folder_cache_categories_key = "categories_signature"
private const val folder_cache_rows_owner_key = "rows_owner"
private const val folder_cache_stats_prefix = "stats_"
private val folder_cache_stats_json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

fun clear_folder_cache_stats(context: android.content.Context, account_id: String?) {
    runCatching {
        val prefs = context.getSharedPreferences(folder_cache_meta_prefs, android.content.Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (account_id == null) {
            prefs.all.keys.filter { it.startsWith(folder_cache_stats_prefix) }.forEach { editor.remove(it) }
        } else {
            editor.remove(folder_cache_stats_prefix + account_id)
        }
        editor.apply()
    }
}

private data class OwnedRows(val owner: String?, val rows: List<InboxItem>)

@Singleton
class FolderCacheStore @Inject constructor(
    private val db_provider: dagger.Lazy<AsterDatabase>,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
) {
    private val rows_gate = Mutex()

    @Volatile
    private var dao_cache: FolderRowDao? = null

    private suspend fun dao(): FolderRowDao =
        dao_cache ?: org.astermail.android.di.database_open_gate.await("folder rows", db_provider).folder_row_dao().also { dao_cache = it }

    private val prefetched = StartupPrefetch<String, OwnedRows>(
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob()),
        Dispatchers.IO,
        ready = { org.astermail.android.storage.SecurePrefs.warm_complete.first { it } },
    )

    fun prefetch(folder: String) {
        prefetched.start(folder) { read_rows(folder, folder_cache_row_limit) }
    }

    private val meta: android.content.SharedPreferences? by lazy {
        runCatching { context.getSharedPreferences(folder_cache_meta_prefs, android.content.Context.MODE_PRIVATE) }
            .getOrNull()
    }

    fun layout_signature(): String? =
        runCatching { meta?.getString(folder_cache_layout_key, null) }.getOrNull()

    fun set_layout_signature(signature: String) {
        runCatching { meta?.edit()?.putString(folder_cache_layout_key, signature)?.apply() }
    }

    fun categories_signature(): String? =
        runCatching { meta?.getString(folder_cache_categories_key, null) }.getOrNull()

    fun set_categories_signature(signature: String) {
        runCatching { meta?.edit()?.putString(folder_cache_categories_key, signature)?.apply() }
    }

    fun cached_stats(account_id: String?): org.astermail.android.api.mail.MailUserStatsResponse? {
        if (account_id.isNullOrBlank()) return null
        val raw = runCatching { meta?.getString(folder_cache_stats_prefix + account_id, null) }.getOrNull()
            ?: return null
        return runCatching {
            folder_cache_stats_json.decodeFromString(
                org.astermail.android.api.mail.MailUserStatsResponse.serializer(),
                raw,
            )
        }.getOrNull()
    }

    fun save_stats(account_id: String?, stats: org.astermail.android.api.mail.MailUserStatsResponse) {
        if (account_id.isNullOrBlank()) return
        runCatching {
            val raw = folder_cache_stats_json.encodeToString(
                org.astermail.android.api.mail.MailUserStatsResponse.serializer(),
                stats,
            )
            meta?.edit()?.putString(folder_cache_stats_prefix + account_id, raw)?.apply()
        }
    }

    suspend fun rows(folder: String, owner: String?, limit: Int = folder_cache_row_limit): List<InboxItem> {
        if (owner.isNullOrBlank()) return emptyList()
        val warmed = if (limit == folder_cache_row_limit) prefetched.take(folder) else null
        val stored = warmed ?: withContext(Dispatchers.IO) { read_rows(folder, limit) }
        return if (same_account(stored.owner, owner)) stored.rows else emptyList()
    }

    private fun rows_owner(): String? =
        runCatching { meta?.getString(folder_cache_rows_owner_key, null) }.getOrNull()

    private suspend fun read_rows(folder: String, limit: Int): OwnedRows = rows_gate.withLock {
        val owner = rows_owner() ?: return@withLock OwnedRows(null, emptyList())
        OwnedRows(
            owner,
            runCatching { dao().rows_for_folder(folder, limit).filterNot(::is_legacy_placeholder_row).map { it.to_inbox_item() } }.getOrDefault(emptyList()),
        )
    }

    suspend fun save(folder: String, items: List<InboxItem>, cached_at: Long, owner: String?) {
        if (owner.isNullOrBlank()) return
        prefetched.invalidate(folder)
        withContext(Dispatchers.IO) {
            rows_gate.withLock {
                runCatching {
                    if (!same_account(rows_owner(), owner)) {
                        prefetched.clear()
                        dao().clear_all()
                        val tagged = meta?.edit()?.putString(folder_cache_rows_owner_key, owner)?.commit() == true
                        if (!tagged) return@runCatching
                    }
                    val rows = folder_cache_rows(folder, items, cached_at)
                    val stale = folder_cache_prune_ids(dao().ids_for_folder(folder), rows.map { it.id })
                    dao().replace_folder(folder, rows, stale)
                }
            }
        }
    }

    suspend fun clear_folder(folder: String) {
        prefetched.invalidate(folder)
        withContext(Dispatchers.IO) { rows_gate.withLock { runCatching { dao().clear_folder(folder) } } }
    }

    suspend fun clear_all() {
        prefetched.clear()
        withContext(Dispatchers.IO) { rows_gate.withLock { runCatching { dao().clear_all() } } }
    }
}
