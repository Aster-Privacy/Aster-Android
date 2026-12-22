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

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.astermail.android.api.subscriptions.MailingListSubscription
import org.astermail.android.mail.MailRepository
import org.astermail.android.ui.mail.UnsubscribeInfo
import org.json.JSONObject

private const val PLAIN_INFO_PREFS_NAME = "aster_unsubscribe_info"
internal const val SEALED_INFO_PREFS_NAME = "aster_unsubscribe_info_sealed"
private const val PRIMED_FIELD = "primed"
private const val ENTRIES_FIELD = "entries"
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

private class account_unsubscribe_info {
    val entries = HashMap<String, String>()
    var primed = false
    var loaded = false
}

private object unsubscribe_info_memory {
    val disk_lock = Any()
    val accounts = HashMap<String, account_unsubscribe_info>()

    fun account(account_key: String): account_unsubscribe_info =
        accounts.getOrPut(account_key) { account_unsubscribe_info() }
}

private fun open_unsubscribe_info(context: Context) = runCatching {
    org.astermail.android.storage.SecurePrefs.open(context, SEALED_INFO_PREFS_NAME)
}.getOrNull()

fun drop_plain_unsubscribe_info(context: Context) {
    runCatching { context.deleteSharedPreferences(PLAIN_INFO_PREFS_NAME) }
}

fun forget_unsubscribe_info(context: Context, account_email: String?) {
    drop_plain_unsubscribe_info(context)
    if (account_email.isNullOrBlank()) return
    val account_key = deleted_subscriptions_account_key(account_email)
    synchronized(unsubscribe_info_memory.disk_lock) {
        synchronized(unsubscribe_info_memory) { unsubscribe_info_memory.accounts.remove(account_key) }
        open_unsubscribe_info(context)?.edit()?.remove(account_key)?.commit()
    }
}

@Singleton
class UnsubscribeInfoCache @Inject constructor(
    @ApplicationContext private val context: Context,
    private val unsubscribed_store: UnsubscribedSendersStore,
    private val repository: MailRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun account_key(): String = deleted_subscriptions_account_key(repository.get_user_email())

    suspend fun load() {
        val key = account_key()
        withContext(Dispatchers.IO) { load_account(key) }
    }

    fun get(sender_email: String): UnsubscribeInfo? {
        if (!sender_email.contains('@')) return null
        val token = unsubscribed_store.token_for(sender_email)
        val key = account_key()
        return synchronized(unsubscribe_info_memory) {
            decode_unsubscribe_info(unsubscribe_info_memory.accounts[key]?.entries?.get(token))
        }
    }

    fun put_all(entries: Map<String, UnsubscribeInfo>) {
        val tokens = entries
            .filter { (sender_email, info) -> info.has_unsubscribe && sender_email.contains('@') }
            .mapKeys { unsubscribed_store.token_for(it.key) }
        if (tokens.isEmpty()) return
        val key = account_key()
        val changed = synchronized(unsubscribe_info_memory) {
            val stored = unsubscribe_info_memory.account(key).entries
            var updated = false
            for ((token, info) in tokens) {
                val existing = decode_unsubscribe_info(stored[token])
                val chosen = better_unsubscribe_info(existing, info, candidate_wins_tie = true)
                if (chosen == existing) continue
                stored[token] = encode_unsubscribe_info(chosen)
                updated = true
            }
            updated
        }
        if (changed) scope.launch { save_account(key) }
    }

    fun is_primed(): Boolean {
        val key = account_key()
        return synchronized(unsubscribe_info_memory) { unsubscribe_info_memory.accounts[key]?.primed == true }
    }

    fun mark_primed() {
        val key = account_key()
        synchronized(unsubscribe_info_memory) { unsubscribe_info_memory.account(key).primed = true }
        scope.launch { save_account(key) }
    }

    private fun load_account(key: String) {
        synchronized(unsubscribe_info_memory.disk_lock) {
            if (synchronized(unsubscribe_info_memory) { unsubscribe_info_memory.accounts[key]?.loaded == true }) return
            drop_plain_unsubscribe_info(context)
            val store = open_unsubscribe_info(context) ?: return
            val stored = runCatching { store.getString(key, null)?.let { JSONObject(it) } }.getOrNull()
            synchronized(unsubscribe_info_memory) {
                val account = unsubscribe_info_memory.account(key)
                val saved = stored?.optJSONObject(ENTRIES_FIELD)
                saved?.keys()?.forEach { token ->
                    if (token !in account.entries) account.entries[token] = saved.optString(token, "")
                }
                account.primed = account.primed || stored?.optBoolean(PRIMED_FIELD, false) == true
                account.loaded = true
            }
        }
    }

    private fun save_account(key: String) {
        synchronized(unsubscribe_info_memory.disk_lock) {
            if (synchronized(unsubscribe_info_memory) { key !in unsubscribe_info_memory.accounts }) return
            load_account(key)
            val body = synchronized(unsubscribe_info_memory) {
                val account = unsubscribe_info_memory.account(key)
                JSONObject()
                    .put(PRIMED_FIELD, account.primed)
                    .put(ENTRIES_FIELD, JSONObject(account.entries.toMap()))
                    .toString()
            }
            val store = open_unsubscribe_info(context) ?: return
            runCatching { store.edit().putString(key, body).commit() }
        }
    }
}
