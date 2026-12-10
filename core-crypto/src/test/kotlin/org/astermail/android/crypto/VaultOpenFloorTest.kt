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

package org.astermail.android.crypto

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class VaultOpenFloorTest {

    private val password = "correct horse battery staple".toByteArray(Charsets.UTF_8)
    private val wrong_password = "not the password".toByteArray(Charsets.UTF_8)
    private val plaintext = "{\"identity_key\":\"test\"}".toByteArray(Charsets.UTF_8)
    private val retiring_plaintext = JSONObject()
        .put("identity_key", "test")
        .put(
            "format_retirements",
            JSONObject().put("v", 1).put(
                "classes",
                JSONObject().put("vault_unbound", JSONObject().put("v", 1).put("at", "2026-12-08T00:00:00Z")),
            ),
        )
        .toString()
        .toByteArray(Charsets.UTF_8)
    private var account: String? = null

    @Before
    fun set_up() {
        VaultBindingFloor.reset()
        VaultOpenFloor.reset()
        account = "user-a"
        VaultBindingFloor.bind_account_source { account }
        VaultOpenFloor.bind_account_source { account }
    }

    @After
    fun tear_down() {
        VaultBindingFloor.reset()
        VaultOpenFloor.reset()
        VaultBindingFloor.bind_account_source { null }
        VaultOpenFloor.bind_account_source { null }
    }

    private fun seal(body: ByteArray, bound: Boolean, iterations: Int = VaultKdf.DEFAULT_ITERATIONS) =
        CryptoNative.encrypt_vault_with_password(body, password, iterations, bound)

    private fun unwrap(
        envelope: CryptoNative.VaultEnvelope,
        secret: ByteArray = password,
        own_vault: Boolean = true,
        reported: Int? = null,
        recovered: Long? = null,
    ): CryptoNative.UnwrappedVault =
        CryptoNative.unwrap_vault(
            envelope.encrypted_vault,
            envelope.vault_nonce,
            secret,
            reported,
            allow_unbound = true,
            own_vault = own_vault,
            recovered_write_count = recovered,
        )

    private fun retire_unbound() {
        VaultOpenFloor.enforced = true
        unwrap(seal(retiring_plaintext, bound = true))
    }

    @Test
    fun opens_an_unbound_vault_with_the_switch_off() {
        VaultOpenFloor.note_format_retired()
        val opened = unwrap(seal(plaintext, bound = false))
        assertArrayEquals(plaintext, opened.plaintext)
        assertFalse(opened.bound)
    }

    @Test
    fun refuses_an_unbound_own_vault_once_enforced_and_retired() {
        retire_unbound()
        assertTrue(VaultOpenFloor.refuses_unbound())
        assertThrows(UnboundVaultRefusedException::class.java) { unwrap(seal(plaintext, bound = false)) }
    }

    @Test
    fun refusal_is_not_swallowed_by_the_sign_in_fallback() {
        retire_unbound()
        val legacy = seal(plaintext, bound = false)
        assertThrows(UnboundVaultRefusedException::class.java) {
            CryptoNative.unwrap_vault_after_password_sign_in(legacy.encrypted_vault, legacy.vault_nonce, password, null)
        }
    }

    @Test
    fun seals_a_vault_that_retires_the_unbound_format_as_bound() {
        assertTrue(seal(retiring_plaintext, bound = false).bound)
        retire_unbound()
        val opened = unwrap(seal(retiring_plaintext, bound = false))
        assertTrue(opened.bound)
    }

    @Test
    fun opens_an_unbound_vault_after_a_reset_on_every_later_sign_in() {
        retire_unbound()
        val reset = seal(plaintext, bound = false)
        assertArrayEquals(plaintext, unwrap(reset, recovered = 5).plaintext)
        assertFalse(VaultOpenFloor.refuses_unbound(5))
        assertArrayEquals(plaintext, unwrap(reset, recovered = 5).plaintext)
    }

    @Test
    fun refuses_an_unbound_vault_when_no_new_recovery_is_reported() {
        retire_unbound()
        unwrap(seal(plaintext, bound = true), recovered = 5)
        assertThrows(UnboundVaultRefusedException::class.java) {
            unwrap(seal(plaintext, bound = false), recovered = 5)
        }
    }

    @Test
    fun a_recovery_count_seen_with_the_switch_off_is_not_new_once_enforced() {
        unwrap(seal(plaintext, bound = true), recovered = 5)
        retire_unbound()
        assertTrue(VaultOpenFloor.refuses_unbound(5))
        assertThrows(UnboundVaultRefusedException::class.java) {
            unwrap(seal(plaintext, bound = false), recovered = 5)
        }
        assertArrayEquals(plaintext, unwrap(seal(plaintext, bound = false), recovered = 6).plaintext)
    }

    @Test
    fun opens_a_bound_vault_once_enforced() {
        retire_unbound()
        val opened = unwrap(seal(plaintext, bound = true))
        assertArrayEquals(plaintext, opened.plaintext)
        assertTrue(opened.bound)
    }

    @Test
    fun a_wrong_password_is_not_the_refusal() {
        retire_unbound()
        val error = runCatching { unwrap(seal(plaintext, bound = false), secret = wrong_password) }.exceptionOrNull()
        assertTrue(error != null)
        assertFalse(error is VaultOpenRefusedException)
    }

    @Test
    fun opens_an_unbound_vault_that_is_not_the_own_vault() {
        retire_unbound()
        val opened = unwrap(seal(plaintext, bound = false), own_vault = false)
        assertArrayEquals(plaintext, opened.plaintext)
    }

    @Test
    fun the_retirement_marker_needs_a_valid_record() {
        assertTrue(VaultOpenFloor.vault_retires_unbound(JSONObject(String(retiring_plaintext, Charsets.UTF_8))))
        val missing_at = JSONObject().put(
            "format_retirements",
            JSONObject().put("v", 1).put("classes", JSONObject().put("vault_unbound", JSONObject().put("v", 1))),
        )
        val fractional = JSONObject().put(
            "format_retirements",
            JSONObject().put("v", 1.5).put(
                "classes",
                JSONObject().put("vault_unbound", JSONObject().put("v", 1).put("at", "x")),
            ),
        )
        assertFalse(VaultOpenFloor.vault_retires_unbound(missing_at))
        assertFalse(VaultOpenFloor.vault_retires_unbound(fractional))
        assertFalse(VaultOpenFloor.vault_retires_unbound(JSONObject()))
    }

    @Test
    fun refuses_the_older_strength_after_the_current_strength_was_seen() {
        VaultOpenFloor.enforced = true
        val opened = unwrap(seal(plaintext, bound = true, iterations = VaultKdf.LEVEL2_ITERATIONS), reported = VaultKdf.LEVEL2_ITERATIONS)
        assertEquals(VaultKdf.LEVEL2_ITERATIONS, opened.iterations)
        assertThrows(VaultKdfBelowFloorException::class.java) {
            unwrap(seal(plaintext, bound = true, iterations = VaultKdf.DEFAULT_ITERATIONS), reported = VaultKdf.LEVEL2_ITERATIONS)
        }
    }

    @Test
    fun a_written_current_strength_also_sets_the_floor() {
        VaultOpenFloor.enforced = true
        VaultOpenFloor.note_written(VaultKdf.LEVEL2_ITERATIONS)
        assertThrows(VaultKdfBelowFloorException::class.java) {
            unwrap(seal(plaintext, bound = true, iterations = VaultKdf.DEFAULT_ITERATIONS), reported = VaultKdf.LEVEL2_ITERATIONS)
        }
        account = "user-b"
        val other = unwrap(seal(plaintext, bound = true, iterations = VaultKdf.DEFAULT_ITERATIONS), reported = VaultKdf.LEVEL2_ITERATIONS)
        assertEquals(VaultKdf.DEFAULT_ITERATIONS, other.iterations)
    }

    @Test
    fun a_recovered_vault_at_the_older_strength_still_opens() {
        VaultOpenFloor.enforced = true
        VaultOpenFloor.note_written(VaultKdf.LEVEL2_ITERATIONS)
        val recovered = unwrap(seal(plaintext, bound = true, iterations = VaultKdf.DEFAULT_ITERATIONS), recovered = 4)
        assertEquals(VaultKdf.DEFAULT_ITERATIONS, recovered.iterations)
        assertArrayEquals(plaintext, recovered.plaintext)
        val reset = unwrap(
            seal(plaintext, bound = true, iterations = VaultKdf.DEFAULT_ITERATIONS),
            reported = VaultKdf.DEFAULT_ITERATIONS,
            recovered = 4,
        )
        assertEquals(VaultKdf.DEFAULT_ITERATIONS, reset.iterations)
    }

    @Test
    fun the_older_strength_is_refused_whatever_strength_the_server_reports() {
        VaultOpenFloor.enforced = true
        unwrap(seal(plaintext, bound = true, iterations = VaultKdf.LEVEL2_ITERATIONS), reported = VaultKdf.LEVEL2_ITERATIONS)
        val older = seal(plaintext, bound = true, iterations = VaultKdf.DEFAULT_ITERATIONS)
        assertThrows(VaultKdfBelowFloorException::class.java) { unwrap(older, reported = VaultKdf.DEFAULT_ITERATIONS) }
        assertThrows(VaultKdfBelowFloorException::class.java) { unwrap(older, reported = null) }
    }

    @Test
    fun a_recovered_write_count_already_seen_does_not_lower_the_floor() {
        VaultOpenFloor.enforced = true
        unwrap(
            seal(plaintext, bound = true, iterations = VaultKdf.LEVEL2_ITERATIONS),
            reported = VaultKdf.LEVEL2_ITERATIONS,
            recovered = 3,
        )
        val older = seal(plaintext, bound = true, iterations = VaultKdf.DEFAULT_ITERATIONS)
        assertThrows(VaultKdfBelowFloorException::class.java) { unwrap(older, recovered = 3) }
        assertThrows(VaultKdfBelowFloorException::class.java) { unwrap(older, recovered = 2) }
        assertEquals(VaultKdf.DEFAULT_ITERATIONS, unwrap(older, recovered = 4).iterations)
        assertEquals(VaultKdf.DEFAULT_ITERATIONS, unwrap(older, recovered = 4).iterations)
        assertFalse(VaultOpenFloor.refuses_iterations(VaultKdf.DEFAULT_ITERATIONS, null))
    }

    @Test
    fun a_vault_always_at_the_older_strength_is_never_refused() {
        VaultOpenFloor.enforced = true
        val older = seal(plaintext, bound = true, iterations = VaultKdf.DEFAULT_ITERATIONS)
        assertEquals(VaultKdf.DEFAULT_ITERATIONS, unwrap(older).iterations)
        assertEquals(VaultKdf.DEFAULT_ITERATIONS, unwrap(older, reported = VaultKdf.LEVEL2_ITERATIONS).iterations)
        assertEquals(VaultKdf.DEFAULT_ITERATIONS, unwrap(older, recovered = 0).iterations)
    }

    @Test
    fun a_wrong_password_with_a_recovered_write_keeps_the_floor() {
        VaultOpenFloor.enforced = true
        VaultOpenFloor.note_written(VaultKdf.LEVEL2_ITERATIONS)
        val older = seal(plaintext, bound = true, iterations = VaultKdf.DEFAULT_ITERATIONS)
        assertTrue(runCatching { unwrap(older, secret = wrong_password, recovered = 2) }.isFailure)
        assertTrue(VaultOpenFloor.refuses_iterations(VaultKdf.DEFAULT_ITERATIONS, null))
        assertEquals(VaultKdf.DEFAULT_ITERATIONS, unwrap(older, recovered = 2).iterations)
    }

    @Test
    fun the_current_strength_reported_and_opened_is_admitted() {
        VaultOpenFloor.enforced = true
        VaultOpenFloor.note_written(VaultKdf.LEVEL2_ITERATIONS)
        val opened = unwrap(
            seal(plaintext, bound = true, iterations = VaultKdf.LEVEL2_ITERATIONS),
            reported = VaultKdf.LEVEL2_ITERATIONS,
        )
        assertEquals(VaultKdf.LEVEL2_ITERATIONS, opened.iterations)
    }

    @Test
    fun opens_the_older_strength_with_the_switch_off() {
        VaultOpenFloor.note_written(VaultKdf.LEVEL2_ITERATIONS)
        val opened = unwrap(
            seal(plaintext, bound = true, iterations = VaultKdf.DEFAULT_ITERATIONS),
            reported = VaultKdf.LEVEL2_ITERATIONS,
        )
        assertEquals(VaultKdf.DEFAULT_ITERATIONS, opened.iterations)
    }

    @Test
    fun forgetting_the_account_clears_its_floor() {
        VaultOpenFloor.enforced = true
        VaultOpenFloor.note_written(VaultKdf.LEVEL2_ITERATIONS)
        VaultOpenFloor.note_format_retired()
        VaultOpenFloor.forget("user-a")
        assertFalse(VaultOpenFloor.refuses_unbound())
        assertFalse(VaultOpenFloor.refuses_iterations(VaultKdf.DEFAULT_ITERATIONS, VaultKdf.LEVEL2_ITERATIONS))
    }

    @Test
    fun a_refusal_is_its_own_type_and_not_a_state_error() {
        retire_unbound()
        val error = runCatching { unwrap(seal(plaintext, bound = false)) }.exceptionOrNull()
        assertTrue(error is VaultOpenRefusedException)
        assertFalse(error is IllegalStateException)
    }

    private class MemoryFloorStore : VaultOpenFloorStore {
        val saved_iterations = HashMap<String, Int>()
        val retired = HashSet<String>()
        val seen = HashMap<String, Long>()
        var writes = 0

        override fun recovery_seen(account: String): Long? = seen[account]

        override fun save_recovery_seen(account: String, count: Long): Boolean {
            writes += 1
            seen[account] = count
            return true
        }

        override fun iterations(account: String): Int? = saved_iterations[account]

        override fun save_iterations(account: String, iterations: Int): Boolean {
            writes += 1
            saved_iterations[account] = iterations
            return true
        }

        override fun unbound_retired(account: String): Boolean = account in retired

        override fun save_unbound_retired(account: String): Boolean {
            writes += 1
            return retired.add(account)
        }

        override fun forget(account: String): Boolean {
            writes += 1
            saved_iterations.remove(account)
            retired.remove(account)
            seen.remove(account)
            return true
        }
    }

    private class BrokenFloorStore : VaultOpenFloorStore {
        override fun iterations(account: String): Int? = throw IllegalStateException("unreadable")
        override fun save_iterations(account: String, iterations: Int): Boolean = throw IllegalStateException("unwritable")
        override fun unbound_retired(account: String): Boolean = throw IllegalStateException("unreadable")
        override fun save_unbound_retired(account: String): Boolean = throw IllegalStateException("unwritable")
        override fun forget(account: String): Boolean = throw IllegalStateException("unwritable")
    }

    private fun restart_with(store: VaultOpenFloorStore) {
        VaultOpenFloor.reset()
        VaultOpenFloor.bind_account_source { account }
        VaultOpenFloor.bind_store(store)
        VaultOpenFloor.enforced = true
    }

    @Test
    fun the_strength_floor_survives_a_restart() {
        val store = MemoryFloorStore()
        restart_with(store)
        VaultOpenFloor.note_written(VaultKdf.LEVEL2_ITERATIONS)
        restart_with(store)
        assertThrows(VaultKdfBelowFloorException::class.java) {
            unwrap(seal(plaintext, bound = true, iterations = VaultKdf.DEFAULT_ITERATIONS), reported = VaultKdf.LEVEL2_ITERATIONS)
        }
        account = "user-b"
        assertEquals(VaultKdf.DEFAULT_ITERATIONS, unwrap(seal(plaintext, bound = true)).iterations)
    }

    @Test
    fun the_seen_recovered_write_survives_a_restart() {
        val store = MemoryFloorStore()
        restart_with(store)
        unwrap(
            seal(plaintext, bound = true, iterations = VaultKdf.LEVEL2_ITERATIONS),
            reported = VaultKdf.LEVEL2_ITERATIONS,
            recovered = 5,
        )
        restart_with(store)
        assertThrows(VaultKdfBelowFloorException::class.java) {
            unwrap(seal(plaintext, bound = true, iterations = VaultKdf.DEFAULT_ITERATIONS), recovered = 5)
        }
    }

    @Test
    fun the_retired_format_survives_a_restart() {
        val store = MemoryFloorStore()
        restart_with(store)
        unwrap(seal(retiring_plaintext, bound = true))
        restart_with(store)
        assertThrows(UnboundVaultRefusedException::class.java) { unwrap(seal(plaintext, bound = false)) }
    }

    @Test
    fun an_unreadable_floor_store_never_refuses() {
        restart_with(BrokenFloorStore())
        VaultOpenFloor.note_written(VaultKdf.DEFAULT_ITERATIONS)
        assertArrayEquals(plaintext, unwrap(seal(plaintext, bound = false)).plaintext)
        assertEquals(VaultKdf.DEFAULT_ITERATIONS, unwrap(seal(plaintext, bound = true)).iterations)
        VaultOpenFloor.forget("user-a")
    }

    @Test
    fun with_the_switch_off_nothing_is_persisted() {
        val store = MemoryFloorStore()
        VaultOpenFloor.bind_store(store)
        VaultOpenFloor.note_written(VaultKdf.LEVEL2_ITERATIONS)
        unwrap(seal(retiring_plaintext, bound = true, iterations = VaultKdf.LEVEL2_ITERATIONS), reported = VaultKdf.LEVEL2_ITERATIONS)
        VaultOpenFloor.note_format_retired()
        VaultOpenFloor.forget("user-a")
        assertEquals(0, store.writes)
    }

    @Test
    fun forgetting_the_account_clears_its_saved_floor() {
        val store = MemoryFloorStore()
        restart_with(store)
        VaultOpenFloor.note_written(VaultKdf.LEVEL2_ITERATIONS)
        VaultOpenFloor.note_format_retired()
        VaultOpenFloor.forget("user-a")
        restart_with(store)
        assertFalse(VaultOpenFloor.refuses_unbound())
        assertFalse(VaultOpenFloor.refuses_iterations(VaultKdf.DEFAULT_ITERATIONS, VaultKdf.LEVEL2_ITERATIONS))
    }
}
