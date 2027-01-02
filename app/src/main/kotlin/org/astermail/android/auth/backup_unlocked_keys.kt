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

import java.time.Instant
import org.astermail.android.crypto.AesGcm
import org.astermail.android.crypto.PasswordKdf
import org.json.JSONArray
import org.json.JSONObject

const val MAX_BACKUP_UNLOCKED_KEYS = 512
const val BACKUP_UNLOCKED_KEYS_FIELD = "unlocked_keys"

private const val RECOVERY_CODE_PBKDF2_ITERATIONS = 310000

class BackupKeyLimitReached : IllegalStateException("backup holds more keys than it can carry")

class VaultKeyRelockFailed : IllegalStateException("a vault key could not be locked under the new password")

data class CodeRestoreResult(
    val restored: Int = 0,
    val incomplete: Int = 0,
    val no_room: Boolean = false,
)

fun strip_backup_fields(vault: JSONObject): JSONObject {
    val stripped = JSONObject(vault.toString())
    stripped.remove(BACKUP_UNLOCKED_KEYS_FIELD)
    return stripped
}

fun read_unlocked_keys(vault: JSONObject): Map<String, String> {
    val unlocked = linkedMapOf<String, String>()
    val pairs = vault.optJSONArray(BACKUP_UNLOCKED_KEYS_FIELD) ?: return unlocked

    for (i in 0 until pairs.length()) {
        val pair = pairs.optJSONArray(i) ?: continue
        if (pair.length() != 2) continue
        val locked = pair.opt(0) as? String ?: continue
        val open = pair.opt(1) as? String ?: continue
        if (locked.isEmpty() || open.isEmpty()) continue
        if (unlocked.size >= MAX_BACKUP_UNLOCKED_KEYS) break
        unlocked[locked] = open
    }

    return unlocked
}

private fun backup_key_materials(vault: JSONObject): List<String> {
    val seen = mutableSetOf<String>()
    return (
        listOf(vault_identity_key(vault)) +
            json_strings(vault.optJSONArray("previous_keys")) +
            json_strings(vault.optJSONArray("legacy_identity_keys"))
        )
        .filter { it.isNotEmpty() && seen.add(it) }
}

private fun with_unlocked_keys(base: JSONObject, pairs: List<Pair<String, String>>): JSONObject {
    if (pairs.size > MAX_BACKUP_UNLOCKED_KEYS) throw BackupKeyLimitReached()
    if (pairs.isEmpty()) return base
    val array = JSONArray()
    for ((locked, open) in pairs) array.put(JSONArray().put(locked).put(open))
    base.put(BACKUP_UNLOCKED_KEYS_FIELD, array)
    return base
}

fun build_backup_vault(
    vault: JSONObject,
    passphrase: CharArray,
    unlock: (String, CharArray) -> String = ::unlock_pgp_key,
): JSONObject {
    val base = strip_backup_fields(vault)
    val pairs = mutableListOf<Pair<String, String>>()

    for (armored in backup_key_materials(base)) {
        val open = runCatching { unlock(armored, passphrase) }.getOrNull() ?: continue
        pairs.add(armored to open)
    }

    return with_unlocked_keys(base, pairs)
}

fun carry_backup_unlocked_keys(vault: JSONObject, unlocked: Map<String, String>): JSONObject {
    val base = strip_backup_fields(vault)
    val pairs = backup_key_materials(base)
        .mapNotNull { armored -> unlocked[armored]?.let { armored to it } }

    return with_unlocked_keys(base, pairs)
}

fun carries_master_key(vault: JSONObject): Boolean =
    vault.optInt("vault_format", 1) >= MASTER_KEY_VAULT_FORMAT &&
        vault.optString("data_kek", "").isNotBlank()

fun relock_vault_keys(
    vault: JSONObject,
    unlocked: Map<String, String>,
    passphrase: CharArray,
    lock: (String, CharArray) -> String = ::lock_unlocked_pgp_key,
): Map<String, String> {
    val relocked = linkedMapOf<String, String>()
    val replaced = mutableListOf<String>()
    val usable_ids = mutableSetOf<String>()

    fun relock(armored: String): String {
        val open = unlocked[armored] ?: return armored
        val next = try {
            lock(open, passphrase)
        } catch (e: Exception) {
            throw VaultKeyRelockFailed().apply { initCause(e) }
        }
        relocked[next] = open
        usable_ids.add(pgp_key_identity(armored))
        if (next != armored) replaced.add(armored)
        return next
    }

    val identity = vault_identity_key(vault)
    if (identity.isNotEmpty()) {
        val next = relock(identity)
        if (next != identity) {
            vault.put("identity_key", next)
            vault.remove("identity_private_key")
            vault.put(
                "legacy_keks",
                merge_legacy_keks(
                    vault.optJSONArray("legacy_keks"),
                    identity_derived_keks(identity),
                    Instant.now().toString(),
                ),
            )
        }
    }

    val previous = json_strings(vault.optJSONArray("previous_keys")).map(::relock).toMutableList()
    val legacy = json_strings(vault.optJSONArray("legacy_identity_keys"))
    for (armored in legacy) {
        if (armored !in unlocked || pgp_key_identity(armored) in usable_ids) continue
        previous.add(relock(armored))
    }
    if (previous.isNotEmpty()) vault.put("previous_keys", JSONArray(previous))

    val retained = unique_non_empty(legacy + replaced)
    if (retained.isNotEmpty()) vault.put("legacy_identity_keys", JSONArray(retained))

    return relocked
}

fun relock_with_unlocked_keys(
    unlocked: Map<String, String>,
    passphrase: CharArray,
    lock: (String, CharArray) -> String = ::lock_unlocked_pgp_key,
): (String) -> String = { armored ->
    val open = unlocked[armored] ?: error("no unlocked copy for this key")
    try {
        lock(open, passphrase)
    } catch (e: Exception) {
        throw VaultKeyRelockFailed().apply { initCause(e) }
    }
}

fun open_recovery_key_with_code(
    code: String,
    encrypted_recovery_key: ByteArray,
    recovery_key_nonce: ByteArray,
    code_salt: ByteArray,
): ByteArray {
    val code_key = PasswordKdf.derive_aes_key(
        canonicalize_recovery_code(code),
        code_salt,
        RECOVERY_CODE_PBKDF2_ITERATIONS,
    )
    return try {
        AesGcm.decrypt(code_key, recovery_key_nonce, encrypted_recovery_key)
    } finally {
        code_key.fill(0)
    }
}

fun open_recovery_vault_backup(
    code: String,
    encrypted_recovery_key: ByteArray,
    recovery_key_nonce: ByteArray,
    code_salt: ByteArray,
    encrypted_vault_backup: ByteArray,
    vault_backup_nonce: ByteArray,
    recovery_key_salt: ByteArray,
): JSONObject {
    val recovery_key = open_recovery_key_with_code(code, encrypted_recovery_key, recovery_key_nonce, code_salt)

    val plain = try {
        read_vault_backup(encrypted_vault_backup, vault_backup_nonce, recovery_key_salt, recovery_key).plain
    } finally {
        recovery_key.fill(0)
    }

    try {
        return JSONObject(String(plain, Charsets.UTF_8))
    } finally {
        plain.fill(0)
    }
}
