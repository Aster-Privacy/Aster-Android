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

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.astermail.android.api.subscriptions.MailingListSubscription
import org.astermail.android.di.database_open_gate
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.subscriptions.UnsubscribeInfoDao
import org.astermail.android.storage.subscriptions.UnsubscribeInfoEntity
import org.astermail.android.ui.mail.UnsubscribeInfo
import org.json.JSONObject

internal const val RETIRED_INFO_PREFS_FILE = "aster_unsubscribe_info"
private const val PRIMED_MARKER = "\u0000primed"
private const val PRIMED_PAYLOAD = "1"
private const val MAX_INFO_FIELD_LENGTH = 2048

private val safe_unsubscribe_schemes = setOf("http", "https", "mailto")

internal fun is_safe_unsubscribe_target(url: String?): Boolean {
    if (url.isNullOrBlank() || url.length > MAX_INFO_FIELD_LENGTH) return false
    val scheme = url.substringBefore(':', "").trim().lowercase(java.util.Locale.ROOT)
    if (scheme !in safe_unsubscribe_schemes) return false
    if (scheme == "mailto") return url.substringAfter(':').substringBefore('?').contains('@')
    return url.substringAfter("://", "").substringBefore('/').isNotBlank()
}

internal fun better_unsubscribe_info(
    existing: UnsubscribeInfo?,
    candidate: UnsubscribeInfo,
    candidate_wins_tie: Boolean = false,
): UnsubscribeInfo {
    if (existing == null || !existing.has_unsubscribe) return candidate
    if (!candidate.has_unsubscribe) return existing
    fun rank(info: UnsubscribeInfo): Int = when (info.method) {
        "one-click" -> 3
        "mailto" -> 2
        "link" -> 1
        else -> 0
    }
    val candidate_rank = rank(candidate)
    val existing_rank = rank(existing)
    return if (candidate_rank > existing_rank || (candidate_wins_tie && candidate_rank == existing_rank)) {
        candidate
    } else {
        existing
    }
}

internal fun fallback_unsubscribe_info(item: MailingListSubscription): UnsubscribeInfo? {
    val link = item.unsubscribe_link?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_INFO_FIELD_LENGTH }
        ?: return null
    return if (link.startsWith("mailto:", ignoreCase = true)) {
        val address = link.substring("mailto:".length)
        if (!address.substringBefore('?').contains('@')) return null
        UnsubscribeInfo(
            has_unsubscribe = true,
            unsubscribe_mailto = address,
            method = "mailto",
        )
    } else if (is_safe_unsubscribe_target(link)) {
        UnsubscribeInfo(
            has_unsubscribe = true,
            unsubscribe_link = link,
            unsubscribe_page_url = link,
            method = "link",
        )
    } else {
        null
    }
}

internal fun encode_unsubscribe_info(info: UnsubscribeInfo): String {
    val json = JSONObject()
    fun put(key: String, value: String?) {
        if (!value.isNullOrBlank() && value.length <= MAX_INFO_FIELD_LENGTH) json.put(key, value)
    }
    json.put("k", info.method)
    put("l", info.unsubscribe_link)
    put("m", info.unsubscribe_mailto)
    put("u", info.unsubscribe_page_url)
    put("h", info.list_unsubscribe_header)
    put("p", info.list_unsubscribe_post)
    return json.toString()
}

internal fun decode_unsubscribe_info(raw: String?): UnsubscribeInfo? {
    if (raw.isNullOrBlank()) return null
    return try {
        val json = JSONObject(raw)
        fun read(key: String): String? = json.optString(key, "").takeIf { it.isNotBlank() }
        val method = read("k") ?: "none"
        val info = UnsubscribeInfo(
            has_unsubscribe = method != "none",
            unsubscribe_link = read("l"),
            unsubscribe_mailto = read("m"),
            unsubscribe_page_url = read("u"),
            method = method,
            list_unsubscribe_header = read("h"),
            list_unsubscribe_post = read("p"),
        )
        info.takeIf { it.has_unsubscribe }
    } catch (_: org.json.JSONException) {
        null
    }
}

@Singleton
class UnsubscribeInfoCache @Inject constructor(
    private val dao_provider: dagger.Lazy<UnsubscribeInfoDao>,
    private val unsubscribed_store: UnsubscribedSendersStore,
    private val session_key_store: SessionKeyStore,
) {
    private val write_lock = Mutex()

    fun current_account(): String? = session_key_store.get_user_id()?.takeIf { it.isNotBlank() }

    private suspend fun <T> with_rows(work: suspend (UnsubscribeInfoDao) -> T): T? = withContext(Dispatchers.IO) {
        try {
            work(database_open_gate.await("unsubscribe info", dao_provider))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun store(dao: UnsubscribeInfoDao, account_id: String, rows: List<UnsubscribeInfoEntity>): Boolean {
        if (current_account() != account_id) return false
        dao.upsert_all(rows)
        if (current_account() == account_id) return true
        dao.clear_for_account(account_id)
        return false
    }

    suspend fun get(sender_email: String): UnsubscribeInfo? {
        if (!sender_email.contains('@')) return null
        val account_id = current_account() ?: return null
        return with_rows { dao ->
            decode_unsubscribe_info(dao.get(account_id, unsubscribed_store.token_for(sender_email))?.payload)
        }
    }

    suspend fun get_all(account_id: String?, sender_emails: Collection<String>): Map<String, UnsubscribeInfo> {
        if (account_id == null || sender_emails.isEmpty() || current_account() != account_id) return emptyMap()
        return with_rows { dao ->
            val stored = dao.get_for_account(account_id).associate { it.sender_token to it.payload }
            sender_emails.filter { it.contains('@') }.mapNotNull { sender_email ->
                decode_unsubscribe_info(stored[unsubscribed_store.token_for(sender_email)])?.let { sender_email to it }
            }.toMap()
        }.orEmpty()
    }

    suspend fun put_all(account_id: String?, entries: Map<String, UnsubscribeInfo>): Boolean {
        if (account_id == null) return false
        if (entries.isEmpty()) return true
        return write_lock.withLock {
            with_rows { dao ->
                if (current_account() != account_id) return@with_rows false
                val stored = dao.get_for_account(account_id).associate { it.sender_token to it.payload }
                val changed = LinkedHashMap<String, UnsubscribeInfoEntity>()
                for ((sender_email, info) in entries) {
                    if (!info.has_unsubscribe || !sender_email.contains('@')) continue
                    val token = unsubscribed_store.token_for(sender_email)
                    val existing = decode_unsubscribe_info(changed[token]?.payload ?: stored[token])
                    val chosen = better_unsubscribe_info(existing, info, candidate_wins_tie = true)
                    if (chosen == existing) continue
                    changed[token] = UnsubscribeInfoEntity(account_id, token, encode_unsubscribe_info(chosen))
                }
                changed.isEmpty() || store(dao, account_id, changed.values.toList())
            } ?: false
        }
    }

    suspend fun is_primed(): Boolean {
        val account_id = current_account() ?: return false
        return with_rows { dao -> dao.get(account_id, unsubscribed_store.token_for(PRIMED_MARKER)) != null } ?: false
    }

    suspend fun mark_primed(account_id: String?) {
        if (account_id == null) return
        write_lock.withLock {
            with_rows { dao ->
                val token = unsubscribed_store.token_for(PRIMED_MARKER)
                store(dao, account_id, listOf(UnsubscribeInfoEntity(account_id, token, PRIMED_PAYLOAD)))
            }
        }
    }
}
