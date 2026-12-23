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

import java.security.SecureRandom
import org.astermail.android.crypto.AesGcm
import org.astermail.android.crypto.hkdf_sha256
import org.astermail.android.storage.fake_prefs
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryBackupFormatTest {

    private fun random(size: Int) = ByteArray(size).also { SecureRandom().nextBytes(it) }

    private fun vault(identity_key: String) =
        JSONObject().put("identity_key", identity_key).toString().toByteArray(Charsets.UTF_8)

    private fun identity(plain: ByteArray) = JSONObject(String(plain, Charsets.UTF_8)).getString("identity_key")

    private fun legacy_seal(plain: ByteArray, recovery_key: ByteArray): SealedVaultBackup {
        val salt = random(16)
        val nonce = random(12)
        val key = hkdf_sha256(recovery_key, salt, "Aster Mail_Recovery_Vault_v1".toByteArray(Charsets.UTF_8), 32)
        return SealedVaultBackup(AesGcm.encrypt(key, nonce, plain), nonce, salt)
    }

    private fun open(backup: SealedVaultBackup, key: ByteArray) =
        read_vault_backup(backup.encrypted_data, backup.nonce, backup.salt, key)

    @Test
    fun `sealed backup carries its user and generation and hides them from the vault`() {
        val key = random(32)
        val sealed = seal_vault_backup(vault("bound"), key, RecoveryBackupBinding("user-1", 42L))
        val opened = open(sealed, key)

        assertEquals("bound", identity(opened.plain))
        assertEquals(42L, opened.generation)
        assertEquals("user-1", opened.user_id)
        val fields = JSONObject(String(opened.plain, Charsets.UTF_8))
        assertFalse(fields.has("backup_generation"))
        assertFalse(fields.has("backup_user_id"))
        assertEquals(RecoveryBackupBinding("user-1", 42L), recovery_backup_binding_of(sealed.encrypted_data))
    }

    @Test
    fun `a changed generation or user in the header does not open`() {
        val key = random(32)
        val sealed = seal_vault_backup(vault("bound"), key, RecoveryBackupBinding("user-1", 42L))
        val tampered = sealed.encrypted_data.copyOf().also { it[11] = (it[11].toInt() xor 1).toByte() }

        assertThrows(Exception::class.java) {
            read_vault_backup(tampered, sealed.nonce, sealed.salt, key)
        }
    }

    @Test
    fun `a backup written before generations existed still opens`() {
        val key = random(32)
        val opened = open(legacy_seal(vault("legacy"), key), key)

        assertEquals("legacy", identity(opened.plain))
        assertEquals(0L, opened.generation)
        assertEquals("", opened.user_id)
    }

    @Test
    fun `recovery refuses a generation below the floor and accepts the newest`() {
        val floors = RecoveryBackupFloors(fake_prefs())
        val key = random(32)
        val older = seal_vault_backup(vault("older"), key, RecoveryBackupBinding("user-1", 100L))
        val newer = seal_vault_backup(vault("newer"), key, RecoveryBackupBinding("user-1", 200L))
        floors.raise("user-1", 200L, "user@astermail.org")

        val opened = floors.open_for_recovery(newer.encrypted_data, newer.nonce, newer.salt, key, "user@astermail.org")
        assertEquals("newer", identity(opened.plain))
        assertThrows(RecoveryBackupStaleException::class.java) {
            floors.open_for_recovery(older.encrypted_data, older.nonce, older.salt, key, "user@astermail.org")
        }
        assertThrows(RecoveryBackupStaleException::class.java) {
            floors.open_for_recovery(older.encrypted_data, older.nonce, older.salt, key, null)
        }
    }

    @Test
    fun `this build opens the backup that sign up writes`() {
        val floors = RecoveryBackupFloors(fake_prefs())
        val key = random(32)
        val signed_up = seal_vault_backup(vault("signed up"), key, floors.next_binding(null), format_v2 = false)

        val opened = floors.open_for_recovery(
            signed_up.encrypted_data,
            signed_up.nonce,
            signed_up.salt,
            key,
            "user@astermail.org",
        )

        assertEquals("signed up", identity(opened.plain))
    }

    @Test
    fun `this build renews codes while another device is not ready`() {
        val floors = RecoveryBackupFloors(fake_prefs())
        val renewed = JSONObject()

        val plan = apply_rotated_codes(renewed, listOf("AAAA-BBBB"), floors, "user-1", null, ready_v2 = false)

        assertFalse(plan.format_v2)
        assertEquals("AAAA-BBBB", renewed.getJSONArray("recovery_codes").getString(0))
    }

    @Test
    fun `a backup written before generations is refused once the switch is on`() {
        val key = random(32)
        val legacy = legacy_seal(vault("legacy"), key)
        val current = seal_vault_backup(vault("current"), key, RecoveryBackupBinding("user-1", 1L))
        val refusing = RecoveryBackupFloors(fake_prefs(), refuse_ungenerated = { true })
        val allowing = RecoveryBackupFloors(fake_prefs(), refuse_ungenerated = { false })

        assertThrows(RecoveryBackupStaleException::class.java) {
            refusing.open_for_recovery(legacy.encrypted_data, legacy.nonce, legacy.salt, key, "user@astermail.org")
        }
        val opened = refusing.open_for_recovery(current.encrypted_data, current.nonce, current.salt, key, "user@astermail.org")
        assertEquals("current", identity(opened.plain))
        val still_open = allowing.open_for_recovery(legacy.encrypted_data, legacy.nonce, legacy.salt, key, "user@astermail.org")
        assertEquals("legacy", identity(still_open.plain))
    }

    @Test
    fun `the floor applies in compatibility mode once the user has a newer backup`() {
        val floors = RecoveryBackupFloors(fake_prefs()) { false }
        val key = random(32)
        val legacy = legacy_seal(vault("legacy"), key)

        val before = floors.open_for_recovery(legacy.encrypted_data, legacy.nonce, legacy.salt, key, "user@astermail.org")
        assertEquals("legacy", identity(before.plain))

        floors.raise("user-1", floors.next_binding("user-1").generation, "user@astermail.org")

        assertThrows(RecoveryBackupStaleException::class.java) {
            floors.open_for_recovery(legacy.encrypted_data, legacy.nonce, legacy.salt, key, "user@astermail.org")
        }
        val other_account = floors.open_for_recovery(legacy.encrypted_data, legacy.nonce, legacy.salt, key, "other@astermail.org")
        assertEquals("legacy", identity(other_account.plain))
    }

    @Test
    fun `a backup bound to another account is refused`() {
        val floors = RecoveryBackupFloors(fake_prefs())
        val key = random(32)
        floors.raise("user-1", 10L, "user@astermail.org")
        val foreign = seal_vault_backup(vault("foreign"), key, RecoveryBackupBinding("user-2", 500L))

        assertThrows(RecoveryBackupOtherAccountException::class.java) {
            floors.open_for_recovery(foreign.encrypted_data, foreign.nonce, foreign.salt, key, "user@astermail.org")
        }
    }

    @Test
    fun `next binding always moves past the floor`() {
        val floors = RecoveryBackupFloors(fake_prefs())
        val ahead = System.currentTimeMillis() + 60_000L
        floors.raise("user-1", ahead)

        val binding = floors.next_binding("user-1")
        assertEquals("user-1", binding.user_id)
        assertTrue(binding.generation > ahead)
    }

    @Test
    fun `before readiness the backup is written in the first format`() {
        val key = random(32)
        val sealed = seal_vault_backup(vault("first"), key, RecoveryBackupBinding("user-1", 7L), false)
        val opened = open(sealed, key)

        assertEquals("first", identity(opened.plain))
        assertEquals(0L, opened.generation)
        assertEquals("", opened.user_id)
    }

    @Test
    fun `the backup generation counts up from the vault and the floor`() {
        val floors = RecoveryBackupFloors(fake_prefs())

        assertEquals(8L, floors.next_binding("user-1", null, 7L).generation)
        floors.raise("user-1", 20L)
        assertEquals(21L, floors.next_binding("user-1", null, 7L).generation)
        assertEquals(31L, floors.next_binding("user-1", null, 30L).generation)
    }

    @Test
    fun `a first format backup is refused once the account moved to the new format`() {
        val floors = RecoveryBackupFloors(fake_prefs())
        val key = random(32)
        val legacy = legacy_seal(vault("legacy"), key)

        floors.mark_v2("user-1", "user@astermail.org")

        assertThrows(RecoveryBackupStaleException::class.java) {
            floors.open_for_recovery(legacy.encrypted_data, legacy.nonce, legacy.salt, key, "user@astermail.org")
        }
        val current = seal_vault_backup(vault("current"), key, RecoveryBackupBinding("user-1", 3L))
        val opened = floors.open_for_recovery(current.encrypted_data, current.nonce, current.salt, key, "user@astermail.org")
        assertEquals("current", identity(opened.plain))
    }

    @Test
    fun `archived key restore still opens an older backup`() {
        val key = random(32)
        val older = seal_vault_backup(vault("older"), key, RecoveryBackupBinding("user-1", 1L))
        val floors = RecoveryBackupFloors(fake_prefs())
        floors.raise("user-1", 999L, "user@astermail.org")

        assertEquals("older", identity(open(older, key).plain))
    }

    @Test
    fun a_new_format_backup_without_a_user_id_is_refused() {
        val key = ByteArray(32) { 5 }
        assertThrows(IllegalArgumentException::class.java) {
            seal_vault_backup(vault("unbound"), key, RecoveryBackupBinding("", 3L), true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            seal_vault_backup(vault("unbound"), key, RecoveryBackupBinding("  ", 3L), true)
        }
    }

    @Test
    fun an_old_format_backup_still_seals_without_a_user_id() {
        val key = ByteArray(32) { 5 }
        val sealed = seal_vault_backup(vault("legacy"), key, RecoveryBackupBinding("", 0L), false)
        assertEquals(null, recovery_backup_binding_of(sealed.encrypted_data))
    }

    @Test
    fun rotating_codes_stamps_the_next_generation_into_the_vault() {
        val floors = RecoveryBackupFloors(fake_prefs())
        floors.raise("user-1", 6L)
        val vault = JSONObject().put(RecoveryBackupVaultFields.GENERATION, 4L)

        val plan = apply_rotated_codes(vault, listOf("AAAA-BBBB"), floors, "user-1", null, ready_v2 = true)

        assertEquals(RecoveryBackupBinding("user-1", 7L), plan.binding)
        assertTrue(plan.format_v2)
        assertEquals(7L, RecoveryBackupVaultFields.generation(vault))
        assertTrue(RecoveryBackupVaultFields.format_v2(vault))
        assertEquals("AAAA-BBBB", vault.getJSONArray("recovery_codes").getString(0))
    }

    @Test
    fun rotating_codes_keeps_the_new_format_once_the_vault_records_it() {
        val floors = RecoveryBackupFloors(fake_prefs())
        val vault = JSONObject()
            .put(RecoveryBackupVaultFields.GENERATION, 9L)
            .put(RecoveryBackupVaultFields.FORMAT_V2, true)

        val plan = apply_rotated_codes(vault, listOf("CCCC-DDDD"), floors, "user-1", null, ready_v2 = false)

        assertEquals(10L, plan.binding.generation)
        assertTrue(plan.format_v2)
        assertEquals(10L, RecoveryBackupVaultFields.generation(vault))
    }

    @Test
    fun `the backup generation stays above the one the server holds`() {
        val floors = RecoveryBackupFloors(fake_prefs())

        assertEquals(43L, floors.next_binding("user-1", null, 7L, 42L).generation)
        assertEquals(8L, floors.next_binding("user-1", null, 7L, 0L).generation)
        floors.raise("user-1", 50L)
        assertEquals(51L, floors.next_binding("user-1", null, 7L, 42L).generation)
    }

    @Test
    fun `a retry after a refused backup picks a strictly higher generation`() {
        val floors = RecoveryBackupFloors(fake_prefs())
        val vault = JSONObject().put(RecoveryBackupVaultFields.GENERATION, 4L)

        val first = apply_rotated_codes(vault, listOf("AAAA-BBBB"), floors, "user-1", null, true, 4L)
        val fresh = JSONObject().put(RecoveryBackupVaultFields.GENERATION, 4L)
        val retry = apply_rotated_codes(fresh, listOf("AAAA-BBBB"), floors, "user-1", null, true, 4L, first.binding.generation)

        assertEquals(5L, first.binding.generation)
        assertEquals(6L, retry.binding.generation)
        assertTrue(retry.format_v2)
    }

    @Test
    fun `a server reporting a low generation never pulls the next binding under the floor`() {
        val floors = RecoveryBackupFloors(fake_prefs())
        floors.raise("user-1", 1033L)
        assertEquals(1034L, floors.next_binding("user-1", null, 0L, 10L).generation)

        floors.raise("user-1", 5000L)
        assertEquals(5001L, floors.next_binding("user-1", null, 0L, 10L).generation)
        assertEquals(5001L, floors.next_binding("user-1", null, 0L, 0L).generation)
        assertEquals(90_001L, floors.next_binding("user-1", null, 90_000L, 10L, 90_000L).generation)
    }

    @Test
    fun `raising the floor after a save never lowers it`() {
        val floors = RecoveryBackupFloors(fake_prefs())
        val key = random(32)
        floors.raise("user-1", 5000L, "user@astermail.org")

        floors.raise("user-1", 11L, "user@astermail.org")
        assertEquals(5000L, floors.floor("user-1", "user@astermail.org"))
        assertEquals(5000L, floors.floor(null, "user@astermail.org"))

        val binding = floors.next_binding("user-1", "user@astermail.org", 0L, 10L)
        val sealed = seal_vault_backup(vault("saved"), key, binding)
        floors.raise(binding.user_id, binding.generation, "user@astermail.org")

        assertEquals(5001L, floors.floor("user-1", "user@astermail.org"))
        assertEquals(5001L, floors.floor(null, "user@astermail.org"))
        val opened = floors.open_for_recovery(sealed.encrypted_data, sealed.nonce, sealed.salt, key, "user@astermail.org")
        assertEquals("saved", identity(opened.plain))
        floors.raise("user-1", 0L)
        floors.raise("user-1", MAX_RECOVERY_BACKUP_GENERATION)
        floors.raise("user-1", MAX_RECOVERY_BACKUP_GENERATION + 1)
        assertEquals(5001L, floors.floor("user-1"))
    }

    @Test
    fun `a server generation outside the safe range is ignored`() {
        val floors = RecoveryBackupFloors(fake_prefs())

        assertEquals(1L, floors.next_binding("user-1", null, 0L, 1L shl 60).generation)
        assertEquals(1L, floors.next_binding("user-1", null, 0L, -3L).generation)
        assertEquals(0L, server_side_backup_generation(1L shl 60))
        assertEquals(0L, server_side_backup_generation(MAX_RECOVERY_BACKUP_GENERATION))
        assertEquals(MAX_RECOVERY_BACKUP_GENERATION - 1, server_side_backup_generation(MAX_RECOVERY_BACKUP_GENERATION - 1))
        assertFalse(RecoveryBackupBinding("user-1", MAX_RECOVERY_BACKUP_GENERATION).bindable)
        assertTrue(RecoveryBackupBinding("user-1", MAX_RECOVERY_BACKUP_GENERATION - 1).bindable)
    }

    @Test
    fun `a stored generation at the end of the range does not leave the device stuck`() {
        val floors = RecoveryBackupFloors(fake_prefs())
        floors.raise("user-1", MAX_RECOVERY_BACKUP_GENERATION)
        val vault = JSONObject().put(RecoveryBackupVaultFields.GENERATION, MAX_RECOVERY_BACKUP_GENERATION)

        assertEquals(0L, floors.floor("user-1"))
        assertEquals(0L, RecoveryBackupVaultFields.generation(vault))
        assertEquals(1L, floors.next_binding("user-1", null, RecoveryBackupVaultFields.generation(vault)).generation)
    }

    @Test
    fun `a server near the end of the range stops the write instead of unbinding it`() {
        val floors = RecoveryBackupFloors(fake_prefs())
        floors.raise("user-1", 9L)
        val stored = JSONObject().put(RecoveryBackupVaultFields.GENERATION, 3L)

        assertThrows(RecoveryBackupBindingUnavailableException::class.java) {
            apply_rotated_codes(
                stored,
                listOf("AAAA-BBBB"),
                floors,
                "user-1",
                null,
                true,
                MAX_RECOVERY_BACKUP_GENERATION - 1,
            )
        }

        assertEquals(3L, RecoveryBackupVaultFields.generation(stored))
        assertEquals(9L, floors.floor("user-1"))
    }

    @Test
    fun `a bound vault keeps binding when the server says it is not ready`() {
        val floors = RecoveryBackupFloors(fake_prefs())
        val stored = JSONObject().put(RecoveryBackupVaultFields.GENERATION, 7L)

        val plan = apply_rotated_codes(stored, listOf("AAAA-BBBB"), floors, "user-1", null, ready_v2 = false)

        assertEquals(RecoveryBackupBinding("user-1", 8L), plan.binding)
        assertTrue(plan.format_v2)
        assertTrue(RecoveryBackupVaultFields.format_v2(stored))
    }

    @Test
    fun `a bound floor keeps binding when readiness is unknown`() {
        val floors = RecoveryBackupFloors(fake_prefs())
        floors.raise("user-1", 7L, "user@astermail.org")

        val plan = apply_rotated_codes(JSONObject(), listOf("AAAA-BBBB"), floors, "user-1", "user@astermail.org", ready_v2 = null)

        assertEquals(8L, plan.binding.generation)
        assertTrue(plan.format_v2)
    }

    @Test
    fun `the new format marker alone keeps binding`() {
        val floors = RecoveryBackupFloors(fake_prefs())
        floors.mark_v2("user-1")

        val plan = apply_rotated_codes(JSONObject(), listOf("AAAA-BBBB"), floors, "user-1", null, ready_v2 = false)

        assertEquals(1L, plan.binding.generation)
        assertTrue(plan.format_v2)
    }

    @Test
    fun `a bound generation on the server keeps binding when readiness is unknown`() {
        val floors = RecoveryBackupFloors(fake_prefs())

        val plan = apply_rotated_codes(JSONObject(), listOf("AAAA-BBBB"), floors, "user-1", null, null, 4L)

        assertEquals(5L, plan.binding.generation)
        assertTrue(plan.format_v2)
    }

    @Test
    fun `a deferred first rotation keeps the current codes and vault unchanged`() {
        val floors = RecoveryBackupFloors(fake_prefs(), refuse_ungenerated = { true })
        for (ready in listOf(false, null)) {
            val stored = JSONObject().put("recovery_codes", org.json.JSONArray(listOf("current")))
            val before = stored.toString()

            assertThrows(RecoveryBackupBindingUnavailableException::class.java) {
                apply_rotated_codes(stored, listOf("replacement"), floors, "user-1", null, ready_v2 = ready)
            }
            assertEquals(before, stored.toString())
            assertEquals(0L, floors.floor("user-1"))
            assertFalse(floors.v2_marked("user-1"))
        }
    }

    @Test
    fun `a ready first rotation produces a backup that a fresh device accepts`() {
        val floors = RecoveryBackupFloors(fake_prefs(), refuse_ungenerated = { true })
        val stored = JSONObject()
        val plan = apply_rotated_codes(stored, listOf("replacement"), floors, "user-1", null, ready_v2 = true)
        val key = ByteArray(32) { 5 }
        val sealed = seal_vault_backup(stored.toString().toByteArray(), key, plan.binding, plan.format_v2)
        val reader = RecoveryBackupFloors(fake_prefs(), refuse_ungenerated = { true })

        val opened = reader.open_for_recovery(sealed.encrypted_data, sealed.nonce, sealed.salt, key, null)

        assertEquals(1L, opened.generation)
        assertEquals("user-1", opened.user_id)
        assertEquals("replacement", JSONObject(String(opened.plain)).getJSONArray("recovery_codes").getString(0))
    }

    @Test
    fun `a client accepting the first format can still rotate before readiness`() {
        val floors = RecoveryBackupFloors(fake_prefs(), refuse_ungenerated = { false })
        val stored = JSONObject()

        val plan = apply_rotated_codes(stored, listOf("AAAA-BBBB"), floors, "user-1", null, ready_v2 = false)

        assertFalse(plan.format_v2)
        assertFalse(RecoveryBackupVaultFields.format_v2(stored))
        assertEquals(0L, RecoveryBackupVaultFields.generation(stored))
        assertEquals("AAAA-BBBB", stored.getJSONArray("recovery_codes").getString(0))
    }

    @Test
    fun `a bound backup without a user id is not written`() {
        assertThrows(RecoveryBackupBindingUnavailableException::class.java) {
            choose_backup_format(true, false, RecoveryBackupBinding("", 4L))
        }
        assertFalse(choose_backup_format(false, false, RecoveryBackupBinding("", 1L)))
    }

    @Test
    fun `a device within one step above a lowered server floor keeps writing above its own floor`() {
        val floors = RecoveryBackupFloors(fake_prefs())
        floors.raise("user-1", 2000L)
        val vault = JSONObject().put(RecoveryBackupVaultFields.GENERATION, 2000L)

        val plan = apply_rotated_codes(vault, listOf("AAAA-BBBB"), floors, "user-1", null, true, 1500L)

        assertEquals(2001L, plan.binding.generation)
        assertTrue(plan.format_v2)
        assertTrue(backup_floor_within_reach(floors.floor("user-1"), 1500L))
        assertTrue(floors.reaches_server_floor("user-1", null, 2000L, 1500L))
    }

    @Test
    fun `a device far ahead of the server floor stops instead of lowering its own floor`() {
        val floors = RecoveryBackupFloors(fake_prefs())
        floors.raise("user-1", 3000L)
        val vault = JSONObject().put(RecoveryBackupVaultFields.GENERATION, 3000L)

        val plan = apply_rotated_codes(vault, listOf("AAAA-BBBB"), floors, "user-1", null, true, 5L)

        assertEquals(3001L, plan.binding.generation)
        assertFalse(backup_floor_within_reach(floors.floor("user-1"), 5L))
        assertEquals(3000L, floors.floor("user-1"))
    }

    @Test
    fun `the server floor is within reach only inside one step`() {
        assertTrue(backup_floor_within_reach(0L, 0L))
        assertTrue(backup_floor_within_reach(0L, 9000L))
        assertTrue(backup_floor_within_reach(1023L, 0L))
        assertFalse(backup_floor_within_reach(1024L, 0L))
        assertTrue(backup_floor_within_reach(2000L, 977L))
        assertFalse(backup_floor_within_reach(2000L, 976L))
        assertTrue(backup_floor_within_reach(MAX_RECOVERY_BACKUP_GENERATION, 0L))
    }

    @Test
    fun `a backup request no longer carries a generation claim`() {
        val request = org.astermail.android.api.recovery.SaveRecoveryBackupRequest(
            recovery_shares = emptyList(),
            encrypted_vault_backup = "",
            vault_backup_nonce = "",
            recovery_key_salt = "",
        )
        val encoded = kotlinx.serialization.json.Json { encodeDefaults = true }.encodeToString(
            org.astermail.android.api.recovery.SaveRecoveryBackupRequest.serializer(),
            request,
        )
        assertFalse(encoded.contains("previous_backup_generation"))
    }

    @Test
    fun `a refused write reports its floor through the error details`() {
        assertEquals(2000L, refused_backup_floor_of(mapOf("backup_generation" to "2000")))
        assertEquals(null, refused_backup_floor_of(mapOf("backup_generation" to "0")))
        assertEquals(null, refused_backup_floor_of(emptyMap()))
        assertEquals(null, refused_backup_floor_of(mapOf("backup_generation" to "x")))
        assertEquals(2000L, refused_backup_floor_of(emptyMap(), mapOf("backup_generation" to "2000")))
        assertEquals(2000L, refused_backup_floor_of(mapOf("backup_generation" to "9"), mapOf("backup_generation" to "2000")))
        assertEquals(null, refused_backup_floor_of(emptyMap(), mapOf("backup_generation" to "0")))
    }

    @Test
    fun `a vault far ahead of the server floor is out of reach even with no local floor`() {
        val floors = RecoveryBackupFloors(fake_prefs())

        assertEquals(0L, floors.floor("user-1"))
        assertFalse(floors.reaches_server_floor("user-1", null, 3000L, 5L))
        assertFalse(floors.reaches_server_floor("user-1", null, 1030L, 0L))
        assertTrue(floors.reaches_server_floor("user-1", null, 1000L, 0L))
        assertTrue(floors.reaches_server_floor("user-1", null, 3000L, 2000L))
        assertEquals(0L, floors.floor("user-1"))
    }

    @Test
    fun `a local floor far ahead of the server floor is out of reach`() {
        val floors = RecoveryBackupFloors(fake_prefs())
        floors.raise("user-1", 3000L)

        assertFalse(floors.reaches_server_floor("user-1", null, 0L, 5L))
        assertTrue(floors.reaches_server_floor("user-1", null, 0L, 2000L))
    }

    @Test
    fun `a rotation refused far below the vault generation stops with the ahead message`() {
        val text = java.io.File("src/main/kotlin/org/astermail/android/auth/AuthRepository.kt").readText()
        val start = text.indexOf("suspend fun rotate_recovery_codes(")
        val body = text.substring(start, text.indexOf("private fun backup_vault_bytes(", start))
        val refusal = body.substring(body.indexOf("retry_once_after_backup_refusal("))
        assertTrue(body.contains("vault_generation = RecoveryBackupVaultFields.generation(draft.vault)"))
        assertTrue(refusal.contains("refused_backup_floor_of(outdated.details, outdated.fields)"))
        val check = refusal.substring(refusal.indexOf("recovery_backup_floors.reaches_server_floor("))
        assertTrue(check.substringBefore("R.string.recovery_codes_backup_ahead").contains("vault_generation,"))
    }
}
