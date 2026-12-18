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

import android.content.SharedPreferences
import android.util.Base64
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.math.BigInteger

class OpeningPointFormTest {

    private val sender = "bob@astermail.org"
    private val slot = "bootseen_\u0085$sender"
    private val values = mutableMapOf<String, Any?>()
    private lateinit var store: RatchetIdentityPinStore
    private lateinit var identity: String
    private lateinit var ephemeral: String
    private lateinit var dh_public: String

    private fun fake_prefs(): SharedPreferences {
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { editor.putString(any(), any()) } answers {
            values[firstArg()] = secondArg<String?>()
            editor
        }
        every { editor.commit() } returns true
        val prefs = mockk<SharedPreferences>(relaxed = true)
        every { prefs.edit() } returns editor
        every { prefs.getString(any(), any()) } answers { values[firstArg()] as? String ?: secondArg<String?>() }
        every { prefs.contains(any()) } answers { values.containsKey(firstArg<String>()) }
        every { prefs.all } answers { values.toMap() }
        return prefs
    }

    @Before
    fun set_up() {
        mockkStatic(Base64::class)
        every { Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
        every { Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>().filterNot { it.isWhitespace() })
        }
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } returns fake_prefs()
        store = RatchetIdentityPinStore(mockk(relaxed = true), SessionKeyStore(null))
        identity = new_point()
        ephemeral = new_point()
        dh_public = new_point()
    }

    @After
    fun tear_down() {
        unmockkObject(SecurePrefs)
        unmockkStatic(Base64::class)
    }

    private fun new_point(): String = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)

    private fun negated(point: String): String {
        val raw = RatchetCrypto.b64_decode(point)
        val prime = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
        val y = prime.subtract(BigInteger(1, raw.copyOfRange(33, 65))).toByteArray()
        val fixed = ByteArray(32)
        val tail = y.takeLast(32).toByteArray()
        tail.copyInto(fixed, 32 - tail.size)
        return RatchetCrypto.b64_encode(raw.copyOfRange(0, 33) + fixed)
    }

    private fun opening(
        ephemeral_key: String = ephemeral,
        dh: String = dh_public,
        message_number: Int = 0,
    ) = RatchetRecipientData(
        ephemeral_key = ephemeral_key,
        header = MessageHeader(dh_public = dh, previous_chain_length = 0, message_number = message_number),
        ciphertext = "BgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgY=",
        nonce = "BQUFBQUFBQUFBQUF",
    )

    private suspend fun claim(recipient: RatchetRecipientData, message_id: String, identity_key: String = identity) =
        store.claim_bootstrap(sender, identity_key, recipient, message_id)

    private fun older_key(ephemeral_key: String = ephemeral, dh: String = dh_public): String =
        LaneReplay.legacy_bootstrap_key(identity, ephemeral_key, null, dh, "0")

    private fun save_older_records(vararg entries: Pair<String, String>) {
        values[slot] = LaneReplayRecord(
            0,
            entries.mapIndexed { index, (key, id) -> LaneReplayEntry(key, LaneReplay.message(id), 10L + index) },
        ).to_json().toString()
    }

    @Test
    fun every_point_form_of_a_recorded_opening_is_the_same_opening() = runTest {
        assertEquals(BootstrapClaim.FIRST, claim(opening(), "m1"))

        for (mask in 1..7) {
            val copy = opening(
                ephemeral_key = if (mask and 1 != 0) negated(ephemeral) else ephemeral,
                dh = if (mask and 2 != 0) negated(dh_public) else dh_public,
            )
            val identity_key = if (mask and 4 != 0) negated(identity) else identity
            assertEquals("mask $mask", BootstrapClaim.REPLAYED, claim(copy, "m2", identity_key))
            assertEquals("mask $mask", BootstrapClaim.SAME_MESSAGE, claim(copy, "m1", identity_key))
        }
        assertEquals(BootstrapClaim.SAME_MESSAGE, claim(opening(), "m1"))
    }

    @Test
    fun a_respelled_other_point_form_is_the_same_opening() = runTest {
        assertEquals(BootstrapClaim.FIRST, claim(opening(), "m1"))

        assertEquals(BootstrapClaim.REPLAYED, claim(opening(ephemeral_key = " \r\n${negated(ephemeral)}"), "m2"))
        assertEquals(BootstrapClaim.REPLAYED, claim(opening(dh = " \r\n${negated(dh_public)}"), "m2"))
    }

    @Test
    fun an_older_record_matches_every_point_form() = runTest {
        save_older_records(older_key() to "m1")

        assertEquals(BootstrapClaim.REPLAYED, claim(opening(ephemeral_key = negated(ephemeral)), "m2"))
        assertEquals(BootstrapClaim.REPLAYED, claim(opening(dh = negated(dh_public)), "m2"))
        assertEquals(
            BootstrapClaim.REPLAYED,
            claim(opening(negated(ephemeral), negated(dh_public)), "m2", negated(identity)),
        )
        assertEquals(BootstrapClaim.SAME_MESSAGE, claim(opening(), "m1"))
        assertEquals(BootstrapClaim.REPLAYED, claim(opening(), "m2"))
    }

    @Test
    fun the_original_still_opens_once_an_older_build_recorded_another_form() = runTest {
        save_older_records(older_key() to "m1", older_key(negated(ephemeral)) to "m2")

        assertEquals(BootstrapClaim.SAME_MESSAGE, claim(opening(), "m1"))
        assertEquals(BootstrapClaim.REPLAYED, claim(opening(dh = negated(dh_public)), "m3"))
        assertEquals(BootstrapClaim.SAME_MESSAGE, claim(opening(), "m1"))
    }

    @Test
    fun an_undecided_opening_stays_undecided_in_another_form() = runTest {
        values[slot] = LaneReplayRecord(5, emptyList()).to_json().toString()
        assertEquals(BootstrapClaim.UNKNOWN, claim(opening(), "m1"))

        assertEquals(BootstrapClaim.UNKNOWN, claim(opening(ephemeral_key = negated(ephemeral)), "m1"))
        assertEquals(BootstrapClaim.REPLAYED, claim(opening(ephemeral_key = negated(ephemeral)), "m2"))
    }

    @Test
    fun a_new_opening_is_still_first() = runTest {
        assertEquals(BootstrapClaim.FIRST, claim(opening(), "m1"))

        assertEquals(BootstrapClaim.FIRST, claim(opening(ephemeral_key = new_point()), "m2"))
        assertEquals(BootstrapClaim.FIRST, claim(opening(dh = new_point()), "m3"))
        assertEquals(BootstrapClaim.FIRST, claim(opening(dh = negated(dh_public), message_number = 1), "m4"))
    }

    @Test
    fun a_used_ephemeral_key_matches_its_other_form() = runTest {
        store.record_bootstrap("conv", ephemeral)

        assertTrue(store.is_replayed_bootstrap("conv", ephemeral))
        assertTrue(store.is_replayed_bootstrap("conv", negated(ephemeral)))
        assertFalse(store.is_replayed_bootstrap("conv", new_point()))
        assertFalse(store.is_replayed_bootstrap("other", negated(ephemeral)))
    }

    @Test
    fun keys_that_are_not_points_match_only_themselves() = runTest {
        val off_curve = RatchetCrypto.b64_encode(byteArrayOf(4) + ByteArray(64) { 2 })
        val compressed = RatchetCrypto.b64_encode(byteArrayOf(2) + RatchetCrypto.b64_decode(ephemeral).copyOfRange(1, 33))
        for ((index, key) in listOf(off_curve, compressed, "AA==", "!").withIndex()) {
            store.record_bootstrap("conv$index", key)
            assertTrue(store.is_replayed_bootstrap("conv$index", key))
            assertFalse(store.is_replayed_bootstrap("conv$index", ephemeral))
        }
        assertEquals(BootstrapClaim.FIRST, claim(opening(ephemeral_key = off_curve), "m1"))
        assertEquals(BootstrapClaim.REPLAYED, claim(opening(ephemeral_key = off_curve), "m2"))
        assertEquals(BootstrapClaim.REPLAYED, claim(opening(off_curve, negated(dh_public)), "m2"))
        assertEquals(BootstrapClaim.UNKNOWN, claim(opening(ephemeral_key = "!"), "m3"))
    }

    @Test
    fun the_other_form_exists_only_for_a_point_on_the_curve() {
        val raw = RatchetCrypto.b64_decode(ephemeral)
        val other = RatchetCrypto.other_point_form(raw)!!

        assertEquals(negated(ephemeral), RatchetCrypto.b64_encode(other))
        assertArrayEquals(raw, RatchetCrypto.other_point_form(other))
        val refused = listOf(
            ByteArray(0),
            ByteArray(65),
            raw.copyOfRange(1, 65),
            raw + 0,
            byteArrayOf(2) + raw.copyOfRange(1, 33),
            byteArrayOf(6) + raw.copyOfRange(1, 65),
            byteArrayOf(4) + ByteArray(64),
            byteArrayOf(4) + ByteArray(64) { 2 },
            byteArrayOf(4) + ByteArray(64) { -1 },
        )
        for (value in refused) assertNull(RatchetCrypto.other_point_form(value))
    }

    @Test
    fun a_held_point_matches_its_other_form_and_nothing_else() {
        val off_curve = RatchetCrypto.b64_encode(byteArrayOf(4) + ByteArray(64) { 2 })

        assertTrue(LaneReplay.holds_point(setOf(new_point(), dh_public), negated(dh_public)))
        assertTrue(LaneReplay.holds_point(setOf(negated(dh_public)), " \r\n$dh_public"))
        assertFalse(LaneReplay.holds_point(setOf(dh_public, off_curve, "!"), new_point()))
        assertFalse(LaneReplay.holds_point(setOf(dh_public), off_curve))
        assertFalse(LaneReplay.holds_point(setOf(dh_public), "!"))
        assertFalse(LaneReplay.holds_point(emptySet(), dh_public))
    }

    @Test
    fun an_opening_without_valid_points_has_no_other_form() {
        val off_curve = RatchetCrypto.b64_encode(byteArrayOf(4) + ByteArray(64) { 2 })

        assertEquals(14, LaneReplay.other_form_record_keys(identity, opening()).size)
        assertEquals(6, LaneReplay.other_form_record_keys(identity, opening(ephemeral_key = off_curve)).size)
        assertEquals(emptyList<String>(), LaneReplay.other_form_record_keys("!", opening("AA==", off_curve)))
        assertEquals(emptyList<String>(), LaneReplay.other_form_record_keys(identity, opening(message_number = -1)))
    }
}
