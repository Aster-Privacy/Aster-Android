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
package org.astermail.android.crypto

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import org.astermail.android.auth.STORAGE_REKEY_PENDING
import org.astermail.android.crypto.storage_rotation.ApiReply
import org.astermail.android.crypto.storage_rotation.MemoryProgressStore
import org.astermail.android.crypto.storage_rotation.ResealApi
import org.astermail.android.crypto.storage_rotation.ResealContext
import org.astermail.android.crypto.storage_rotation.ResealProgress
import org.astermail.android.crypto.storage_rotation.ResealRunResult
import org.astermail.android.crypto.storage_rotation.ResealRunStatus
import org.astermail.android.crypto.storage_rotation.ResealStep
import org.astermail.android.crypto.storage_rotation.StepCounts
import org.astermail.android.crypto.storage_rotation.StepResult
import org.astermail.android.crypto.storage_rotation.StorageRekeyFinish
import org.astermail.android.crypto.storage_rotation.VaultKeyView
import org.astermail.android.crypto.storage_rotation.encode_b64
import org.astermail.android.crypto.storage_rotation.public_constants_retire_due
import org.astermail.android.crypto.storage_rotation.run_storage_reseal
import org.astermail.android.crypto.storage_rotation.storage_key_id
import org.astermail.android.mail.LevelTwoEnvelope
import org.astermail.android.storage.SessionKeyStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoragePublicConstantRetireTest {

    private val real_key = ByteArray(32) { (it + 11).toByte() }

    private fun constant(context: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(("undefined" + context).toByteArray(Charsets.UTF_8))

    private fun seal(key: ByteArray, plaintext: String): Pair<ByteArray, ByteArray> {
        val nonce = ByteArray(12) { (it + 3).toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        return cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8)) to nonce
    }

    private fun open(key: ByteArray, sealed: Pair<ByteArray, ByteArray>): String? = runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, sealed.second))
        String(cipher.doFinal(sealed.first), Charsets.UTF_8)
    }.getOrNull()

    private fun store(): SessionKeyStore = SessionKeyStore(null).also {
        it.put_user_id("user-1")
        it.put_data_kek(real_key.copyOf())
    }

    private fun retired_store(): SessionKeyStore = store().also {
        assertTrue(it.retire_legacy_storage_keys(listOf("legacy-hash")))
        assertTrue(it.retire_public_constants())
    }

    private fun open_any(store: SessionKeyStore, keys: List<ByteArray>, sealed: Pair<ByteArray, ByteArray>): String? =
        StorageWriteKey.open_noting_constants(store, keys) { subset -> subset.firstNotNullOfOrNull { open(it, sealed) } }

    @Test
    fun a_constant_sealed_row_still_opens_before_the_marker() {
        val store = store()
        val sealed = seal(constant("astermail-envelope-v1"), "old row")

        assertEquals("old row", open_any(store, StorageWriteKey.read_keys(store), sealed))
        assertTrue(StorageWriteKey.read_keys(store).any(StorageWriteKey::is_public_mail_kek))
        assertTrue(StorageWriteKey.lookup_keys(store).any(StorageWriteKey::is_public_mail_kek))
        assertTrue(store.public_constant_use_pending())
    }

    @Test
    fun the_marker_waits_for_the_legacy_keys_to_retire() {
        val store = store()

        assertFalse(store.retire_public_constants())
        assertFalse(store.public_constants_retired())
    }

    @Test
    fun the_marker_waits_while_a_constant_read_is_pending() {
        val store = store()
        assertTrue(store.retire_legacy_storage_keys(listOf("legacy-hash")))
        store.note_public_constant_use()

        assertFalse(store.retire_public_constants())
        assertFalse(store.public_constants_retired())
        store.clear_public_constant_use(store.public_constant_use_seq())
        assertTrue(store.retire_public_constants())
        assertTrue(store.public_constants_retired())
    }

    @Test
    fun the_marker_belongs_to_one_account() {
        val store = retired_store()
        store.put_user_id("user-2")

        assertFalse(store.public_constants_retired())
        assertTrue(StorageWriteKey.read_keys(store).any(StorageWriteKey::is_public_mail_kek))
    }

    @Test
    fun after_the_marker_a_planted_constant_row_never_opens() {
        val store = retired_store()
        val planted = seal(constant("astermail-envelope-v1"), "planted")
        val with_constants = StorageWriteKey.read_keys(store) + StorageWriteKey.public_mail_kek_raws()

        assertNull(open_any(store, with_constants, planted))
        assertFalse(StorageWriteKey.read_keys(store).any(StorageWriteKey::is_public_mail_kek))
        assertFalse(StorageWriteKey.lookup_keys(store).any(StorageWriteKey::is_public_mail_kek))
        assertTrue(StorageWriteKey.constant_read_keys(store).isEmpty())
        assertFalse(store.public_constant_use_pending())
    }

    @Test
    fun after_the_marker_rows_under_the_real_key_still_open() {
        val store = retired_store()
        val sealed = seal(real_key, "current row")

        assertEquals("current row", open_any(store, StorageWriteKey.read_keys(store), sealed))
        assertTrue(StorageWriteKey.read_keys(store).any { it.contentEquals(real_key) })
        assertTrue(StorageWriteKey.lookup_keys(store).any { it.contentEquals(real_key) })
    }

    @Test
    fun level_two_reads_drop_the_public_constants_after_the_marker() {
        val before = store()
        assertTrue(LevelTwoEnvelope.read_keys(before).any(StorageWriteKey::is_public_mail_kek))

        val after = retired_store()
        after.put_legacy_keks(listOf(java.util.Base64.getEncoder().encodeToString(constant("astermail-envelope-v1"))))
        assertFalse(LevelTwoEnvelope.read_keys(after).any(StorageWriteKey::is_public_mail_kek))
        assertTrue(LevelTwoEnvelope.read_keys(after).any { it.contentEquals(real_key) })
    }

    private fun result(
        status: ResealRunStatus = ResealRunStatus.DONE,
        full_pass: Boolean = true,
        counts: StepCounts = StepCounts(),
    ) = ResealRunResult(status, counts, full_pass = full_pass)

    @Test
    fun only_a_clean_full_pass_retires_the_constants() {
        assertTrue(public_constants_retire_due(result()))
        assertTrue(public_constants_retire_due(result(ResealRunStatus.NOT_NEEDED, false), result()))
        assertFalse(public_constants_retire_due(result(full_pass = false)))
        assertFalse(public_constants_retire_due(result(ResealRunStatus.INTERRUPTED)))
        assertFalse(public_constants_retire_due(result(ResealRunStatus.NOT_NEEDED)))
        assertFalse(public_constants_retire_due(result(counts = StepCounts().also { it.unreadable = 1 })))
        assertFalse(public_constants_retire_due(result(counts = StepCounts().also { it.skipped = 1 })))
        assertFalse(public_constants_retire_due(result(counts = StepCounts().also { it.conflicts = 1 })))
        assertFalse(public_constants_retire_due(result(counts = StepCounts().also { it.rejected = 1 })))
    }

    private val new_raw = ByteArray(32) { 7 }

    private fun pending_view() = VaultKeyView(
        data_kek = encode_b64(new_raw),
        data_kek_random = true,
        storage_rekey_state = STORAGE_REKEY_PENDING,
        prior_keys = listOf(encode_b64(ByteArray(32) { 8 })),
        legacy_keks = emptyList(),
    )

    private val noop_steps: List<ResealStep> = listOf(
        object : ResealStep {
            override val name = "noop"
            override suspend fun run(ctx: ResealContext): StepResult = StepResult.DONE
        },
    )

    private object NoopApi : ResealApi {
        override suspend fun get(path: String) = ApiReply(200)
        override suspend fun post(path: String, body: JsonElement) = ApiReply(200)
        override suspend fun put(path: String, body: JsonElement) = ApiReply(200)
    }

    @Test
    fun a_fresh_reseal_reports_a_full_pass_and_a_resumed_one_does_not() = runBlocking {
        val fresh = run_storage_reseal(
            view = pending_view(),
            api = NoopApi,
            store = MemoryProgressStore(),
            finish = { StorageRekeyFinish.DONE },
            sleep = {},
            steps = noop_steps,
        )
        val resumed = run_storage_reseal(
            view = pending_view(),
            api = NoopApi,
            store = MemoryProgressStore(ResealProgress(storage_key_id(new_raw.copyOf()))),
            finish = { StorageRekeyFinish.DONE },
            sleep = {},
            steps = noop_steps,
        )

        assertEquals(ResealRunStatus.DONE, fresh.status)
        assertTrue(fresh.full_pass)
        assertEquals(ResealRunStatus.DONE, resumed.status)
        assertFalse(resumed.full_pass)
        assertFalse(public_constants_retire_due(resumed))
    }
}
