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

package org.astermail.android.accountlink

import java.security.SecureRandom

data class AccountLinkRequest(
    val code: String,
    val account_id: String,
    val binding_tag: String,
    val caller: String,
    val peer_envelope_versions: List<Int>? = null,
)

data class AccountLinkPrompt(
    val caller_label: String,
    val account_email: String,
)

data class AccountLinkResult(val error: String?)

class AccountLinkApprovals(
    private val now_ms: () -> Long = System::currentTimeMillis,
    private val ttl_ms: Long = DEFAULT_TTL_MS,
    private val random: SecureRandom = SecureRandom(),
) {
    private class Entry(
        val request: AccountLinkRequest,
        val prompt: AccountLinkPrompt,
        var opened_at: Long,
        var approved: Boolean = false,
        var result: AccountLinkResult? = null,
    )

    private val entries = LinkedHashMap<String, Entry>()

    @Synchronized
    fun open(request: AccountLinkRequest, prompt: AccountLinkPrompt): String {
        drop_expired()
        entries.entries.removeAll { it.value.request == request }
        while (entries.size >= MAX_OPEN) entries.remove(entries.keys.first())
        val id = new_id()
        entries[id] = Entry(request, prompt, now_ms())
        return id
    }

    @Synchronized
    fun prompt_for(id: String): AccountLinkPrompt? {
        drop_expired()
        return entries[id]?.takeIf { it.is_open() }?.prompt
    }

    @Synchronized
    fun request_for(id: String): AccountLinkRequest? {
        drop_expired()
        return entries[id]?.takeIf { it.is_open() }?.request
    }

    @Synchronized
    fun approve(id: String): Boolean {
        drop_expired()
        val entry = entries[id]?.takeIf { it.result == null } ?: return false
        entry.approved = true
        return true
    }

    @Synchronized
    fun finish(id: String, error: String?): Boolean {
        drop_expired()
        val entry = entries[id]?.takeIf { it.is_open() } ?: return false
        entry.result = AccountLinkResult(error)
        entry.opened_at = now_ms()
        return true
    }

    @Synchronized
    fun take_result(request: AccountLinkRequest): AccountLinkResult? {
        drop_expired()
        val (id, entry) = entries.entries.firstOrNull { it.value.result != null && it.value.request == request }
            ?: return null
        val result = entry.result
        entries.remove(id)
        return result
    }

    @Synchronized
    fun decline(id: String) {
        entries.remove(id)
    }

    @Synchronized
    fun consume(request: AccountLinkRequest): Boolean {
        drop_expired()
        val id = entries.entries.firstOrNull { it.value.approved && it.value.request == request }?.key
            ?: return false
        entries.remove(id)
        return true
    }

    private fun Entry.is_open(): Boolean = !approved && result == null

    private fun drop_expired() {
        val now = now_ms()
        entries.entries.removeAll { now - it.value.opened_at !in 0..ttl_ms }
    }

    private fun new_id(): String {
        val bytes = ByteArray(ID_BYTES)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val DEFAULT_TTL_MS = 5L * 60L * 1000L
        private const val MAX_OPEN = 8
        private const val ID_BYTES = 16

        val shared = AccountLinkApprovals()
    }
}
