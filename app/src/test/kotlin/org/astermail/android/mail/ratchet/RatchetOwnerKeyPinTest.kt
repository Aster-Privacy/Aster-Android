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
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.astermail.android.mail.safety.SafetyNumberRecord
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RatchetOwnerKeyPinTest {

    private val values = mutableMapOf<String, Any?>()
    private var commit_result = true
    private var broken_prefix: String? = null

    private fun read_value(key: String): Any? {
        broken_prefix?.let { check(!key.contains(it)) { "unreadable" } }
        return values[key]
    }
    private lateinit var store: RatchetIdentityPinStore

    private fun fake_prefs(): SharedPreferences {
        val editor = mockk<SharedPreferences.Editor>()
        every { editor.putString(any(), any()) } answers {
            values[firstArg()] = secondArg<String?>()
            editor
        }
        every { editor.putBoolean(any(), any()) } answers {
            values[firstArg()] = secondArg<Boolean>()
            editor
        }
        every { editor.putInt(any(), any()) } answers {
            values[firstArg()] = secondArg<Int>()
            editor
        }
        every { editor.remove(any()) } answers {
            values.remove(firstArg<String>())
            editor
        }
        every { editor.clear() } answers {
            values.clear()
            editor
        }
        every { editor.commit() } answers { commit_result }
        every { editor.apply() } returns Unit
        val prefs = mockk<SharedPreferences>()
        every { prefs.edit() } returns editor
        every { prefs.getString(any(), any()) } answers {
            read_value(firstArg()) as? String ?: secondArg<String?>()
        }
        every { prefs.getBoolean(any(), any()) } answers {
            read_value(firstArg()) as? Boolean ?: secondArg<Boolean>()
        }
        every { prefs.getInt(any(), any()) } answers {
            read_value(firstArg()) as? Int ?: secondArg<Int>()
        }
        every { prefs.contains(any()) } answers { read_value(firstArg()) != null }
        every { prefs.all } answers { values.toMap() }
        return prefs
    }

    @Before
    fun setup() {
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } returns fake_prefs()
        store = RatchetIdentityPinStore(mockk(relaxed = true), SessionKeyStore(null))
    }

    private fun reopen_store() {
        store = RatchetIdentityPinStore(mockk(relaxed = true), SessionKeyStore(null))
    }

    @After
    fun teardown() {
        unmockkObject(SecurePrefs)
        unmockkStatic(android.util.Base64::class)
    }

    @Test
    fun `first verified owner key is pinned once`() = runTest {
        assertNull(store.owner_key_pin("peer@astermail.org"))
        store.pin_owner_key_if_absent("Peer@astermail.org", "AAAA")
        store.pin_owner_key_if_absent("peer@astermail.org", "BBBB")

        assertEquals("AAAA", store.owner_key_pin("peer@astermail.org"))
    }

    @Test
    fun `a key saved by an earlier version still vouches for other addresses`() = runTest {
        val contact = "peer@astermail.org"
        values["owner_$contact"] = "AAAA"
        values["ownerauth_$contact"] = "AAAA"
        reopen_store()
        store.mark_late_account_key(contact, was_known = true)
        store.remember_sender_identity(contact, java.util.Base64.getEncoder().encodeToString(ByteArray(65) { 4 }))
        assertTrue(store.pin_owner_key_if_absent(contact, "AAAA"))
        assertTrue(store.owner_key_authorizes_siblings(contact, "AAAA"))

        val file_contact = "files@astermail.org"
        values["attachkey_$file_contact"] = "BBBB"
        reopen_store()
        store.mark_late_account_key(file_contact, was_known = true)
        assertTrue(store.pin_owner_key_if_absent(file_contact, "bbbb"))
        assertTrue(store.owner_key_authorizes_siblings(file_contact, "BBBB"))
    }

    @Test
    fun `changed owner key waits for trust and then re-pins`() = runTest {
        store.pin_owner_key_if_absent("peer@astermail.org", "AAAA")
        store.flag_owner_key_change("peer@astermail.org", "BBBB", 1L)

        assertEquals("AAAA", store.owner_key_pin("peer@astermail.org"))
        val pending = store.unacknowledged_changes.value
        assertEquals(1, pending.size)
        assertEquals("peer@astermail.org", pending[0].sender_email)

        store.acknowledge_sender("Peer@astermail.org")

        assertEquals("BBBB", store.owner_key_pin("peer@astermail.org"))
        assertTrue(store.unacknowledged_changes.value.isEmpty())
    }

    @Test
    fun `same owner key raises no change`() = runTest {
        store.pin_owner_key_if_absent("peer@astermail.org", "AAAA")
        store.flag_owner_key_change("peer@astermail.org", "aaaa", 1L)

        assertTrue(store.unacknowledged_changes.value.isEmpty())
    }

    @Test
    fun `owner pin reports a failed write`() = runTest {
        commit_result = false

        assertFalse(store.pin_owner_key_if_absent("peer@astermail.org", "AAAA"))
    }

    @Test
    fun `owner pin reports success when written or already present`() = runTest {
        assertTrue(store.pin_owner_key_if_absent("peer@astermail.org", "AAAA"))
        commit_result = false

        assertTrue(store.pin_owner_key_if_absent("peer@astermail.org", "AAAA"))
        assertFalse(store.pin_owner_key_if_absent("peer@astermail.org", "BBBB"))
    }

    @Test
    fun `a rooted address counts as pinned from any sending alias`() = runTest {
        assertFalse(store.is_peer_pinned("peer@astermail.org"))

        store.mark_address_rooted("alias_one:peer@astermail.org", "Peer@astermail.org")

        assertTrue(store.is_peer_pinned("peer@astermail.org"))
        assertTrue(store.is_peer_pinned("PEER@astermail.org"))
        assertFalse(store.is_address_rooted("alias_two:peer@astermail.org"))
    }

    @Test
    fun `rooting a conversation without an address keeps other peers unpinned`() = runTest {
        store.mark_address_rooted("alias_one:peer@astermail.org")

        assertFalse(store.is_peer_pinned("peer@astermail.org"))
        assertTrue(store.is_address_rooted("alias_one:peer@astermail.org"))
    }

    @Test
    fun `a signed post quantum floor holds across every address pair of a contact`() = runTest {
        val first_pair = "pair-me-peer"
        val second_pair = "pair-alias-peer"

        store.record_pq_signature_seen("peer@astermail.org", first_pair)

        assertTrue(store.is_pq_signature_seen("Peer@astermail.org", second_pair))
        assertFalse(store.is_pq_signature_seen("other@astermail.org", second_pair))
    }

    @Test
    fun `an advertised handshake floor holds across every address pair of a contact`() = runTest {
        val first_pair = "pair-me-peer"
        val second_pair = "pair-alias-peer"

        store.record_advertised_x3dh_version("peer@astermail.org", first_pair, HandshakeV5.VERSION)

        assertEquals(HandshakeV5.VERSION, store.highest_advertised_x3dh_version("peer@astermail.org", second_pair))
        assertEquals(0, store.highest_advertised_x3dh_version("other@astermail.org", second_pair))
    }

    @Test
    fun `floors saved for one address pair still apply`() = runTest {
        val pair = "pair-me-peer"
        values["pqsig_$pair"] = true
        values["x3dhadv_$pair"] = HandshakeV5.VERSION

        assertTrue(store.is_pq_signature_seen("peer@astermail.org", pair))
        assertEquals(HandshakeV5.VERSION, store.highest_advertised_x3dh_version("peer@astermail.org", pair))
    }

    @Test
    fun `a sender padded with lookup whitespace reads the same owner pin`() = runTest {
        store.pin_owner_key_if_absent("bob@astermail.org", "AAAA")
        store.pin_owner_key_if_absent("bob@custom.example", "CCCC")

        assertEquals("AAAA", store.owner_key_pin("bob@astermail.org"))
        assertEquals("AAAA", store.owner_key_pin("Bob@astermail.org "))
        assertEquals("CCCC", store.owner_key_pin("bob@custom.example "))
        assertFalse(store.pin_owner_key_if_absent("bob@astermail.org", "BBBB"))
        assertEquals("AAAA", store.owner_key_pin("bob@astermail.org"))
    }

    @Test
    fun `an owner pin saved under a padded spelling conflicts with a different plain pin`() = runTest {
        values["owner_bob@astermail.org"] = "AAAA"
        values["owner_\u0085bob@astermail.org"] = "BBBB"

        assertEquals(SavedKeyState.CONFLICT, store.sender_key_state("bob@astermail.org"))
        assertEquals(SavedKeyState.CONFLICT, store.sender_key_state("\u0085bob@astermail.org"))
        assertFalse(store.pin_owner_key_if_absent("bob@astermail.org", "CCCC"))
        assertEquals(SavedKeyCheck.CHANGED, store.check_sender_key("bob@astermail.org", "AAAA", 1L))
        assertEquals(1, store.unacknowledged_changes.value.size)
    }

    @Test
    fun `a legacy pin under a padded spelling stays reachable and never re-pins on first use`() = runTest {
        values["owner_\u0085bob@astermail.org"] = "BBBB"

        assertEquals("BBBB", store.owner_key_pin("bob@astermail.org"))
        assertEquals("BBBB", store.owner_key_pin("\u0085bob@astermail.org"))
        assertFalse(store.pin_owner_key_if_absent("bob@astermail.org", "CCCC"))
        assertEquals("BBBB", store.owner_key_pin("bob@astermail.org"))
        assertEquals(SavedKeyCheck.CHANGED, store.check_sender_key("bob@astermail.org", "CCCC", 1L))
        assertEquals("BBBB", store.owner_key_pin("bob@astermail.org"))
        assertEquals(1, store.unacknowledged_changes.value.size)
        assertEquals(SavedKeyCheck.MATCH, store.check_sender_key("bob@astermail.org", "BBBB", 2L))
    }

    @Test
    fun `a control padded pin is not read for the plain contact`() = runTest {
        values["owner_\u001cbob@astermail.org"] = "BBBB"

        assertNull(store.owner_key_pin("bob@astermail.org"))
        assertEquals(SavedKeyCheck.FIRST, store.check_sender_key("bob@astermail.org", "AAAA", 1L))
        assertEquals("AAAA", store.owner_key_pin("bob@astermail.org"))
    }

    @Test
    fun `a pending change saved under an old padded id still waits for acceptance`() = runTest {
        values["owner_\u0085bob@astermail.org"] = "AAAA"
        values["pending_identity_changes"] = org.json.JSONArray().put(
            org.json.JSONObject()
                .put("c", "owner:\u0085bob@astermail.org")
                .put("s", "\u0085bob@astermail.org")
                .put("p", "AAAA")
                .put("n", "BBBB")
                .put("t", 1L),
        ).toString()
        reopen_store()

        assertEquals(1, store.unacknowledged_changes.value.size)
        assertEquals(SavedKeyCheck.CHANGED, store.check_sender_key("bob@astermail.org", "BBBB", 2L))
        assertEquals("AAAA", store.owner_key_pin("bob@astermail.org"))
        assertEquals(SavedKeyCheck.CHANGED, store.check_sender_key("bob@astermail.org", "BBBB", 3L))
        assertEquals("AAAA", store.owner_key_pin("bob@astermail.org"))
        val pending = store.unacknowledged_changes.value.single()
        assertEquals("BBBB", pending.current_fingerprint)
        assertEquals("bob@astermail.org", pending.sender_email)

        store.acknowledge_sender("bob@astermail.org")

        assertEquals("BBBB", store.owner_key_pin("bob@astermail.org"))
        assertTrue(store.unacknowledged_changes.value.isEmpty())
    }

    @Test
    fun `a stale pending change under an old id is replaced by the key now served`() = runTest {
        values["owner_\u0085bob@astermail.org"] = "AAAA"
        values["pending_identity_changes"] = org.json.JSONArray().put(
            org.json.JSONObject()
                .put("c", "owner:\u0085bob@astermail.org")
                .put("s", "\u0085bob@astermail.org")
                .put("p", "AAAA")
                .put("n", "BBBB")
                .put("t", 1L),
        ).toString()
        reopen_store()

        assertEquals(SavedKeyCheck.CHANGED, store.check_sender_key("bob@astermail.org", "CCCC", 2L))
        assertEquals("CCCC", store.unacknowledged_changes.value.single().current_fingerprint)

        store.acknowledge_sender("bob@astermail.org")

        assertEquals("CCCC", store.owner_key_pin("bob@astermail.org"))
    }

    @Test
    fun `accepting two different pending keys for one contact pins neither`() = runTest {
        values["owner_bob@astermail.org"] = "AAAA"
        values["pending_identity_changes"] = org.json.JSONArray()
            .put(
                org.json.JSONObject().put("c", "owner:\u0085bob@astermail.org").put("s", "\u0085bob@astermail.org")
                    .put("p", "AAAA").put("n", "BBBB").put("t", 1L),
            )
            .put(
                org.json.JSONObject().put("c", "owner:bob@astermail.org").put("s", "bob@astermail.org")
                    .put("p", "AAAA").put("n", "CCCC").put("t", 2L),
            ).toString()
        reopen_store()

        assertEquals(2, store.unacknowledged_changes.value.size)
        store.acknowledge_sender("bob@astermail.org")

        assertEquals("AAAA", store.owner_key_pin("bob@astermail.org"))
        assertTrue(store.unacknowledged_changes.value.isEmpty())
        assertEquals(SavedKeyCheck.CHANGED, store.check_sender_key("bob@astermail.org", "CCCC", 3L))
    }

    @Test
    fun `an owner pin saved under a space padded spelling is still found`() = runTest {
        values["owner_ bob@astermail.org"] = "AAAA"

        assertEquals("AAAA", store.owner_key_pin("bob@astermail.org"))
        assertEquals("AAAA", store.owner_key_pin(" Bob@astermail.org "))
    }

    @Test
    fun `a lane pin saved under a padded spelling still applies`() {
        values["lanepin_\u0085bob@astermail.org"] = "1"

        assertEquals(LaneSenderPin.PINNED, store.lane_sender_pin("bob@astermail.org"))
        assertEquals(LaneSenderPin.PINNED, store.lane_sender_pin("\u0085bob@astermail.org"))
    }

    @Test
    fun `a control padded lane pin is not read for the plain contact`() {
        values["lanepin_\u001cbob@astermail.org"] = "1"

        assertEquals(LaneSenderPin.UNPINNED, store.lane_sender_pin("bob@astermail.org"))
    }

    @Test
    fun `a control padded sender still reads lane records an older build saved under the trimmed spelling`() = runTest {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>().filterNot { it.isWhitespace() })
        }
        values["lanepin_bob@astermail.org"] = "1"
        values["lanereplay_bob@astermail.org"] = LaneReplay.claim(
            LaneReplay.EMPTY,
            LaneReplay.key("conv", "n1"),
            LaneReplay.message("m1"),
            100L,
        ).record.to_json().toString()
        val recipient = RatchetRecipientData(
            ephemeral_key = "EPH",
            header = MessageHeader(dh_public = "DH", previous_chain_length = 0, message_number = 0),
            ciphertext = "Yw==",
            nonce = "bg==",
        )
        val key = LaneReplay.legacy_bootstrap_key("IK", "EPH", null, "DH", "0")
        values["bootseen_bob@astermail.org"] =
            LaneReplay.claim_bootstrap(LaneReplay.EMPTY, key, LaneReplay.message("m1"), 10L).record.to_json().toString()
        val sender = "\u001cbob@astermail.org"

        assertEquals(LaneSenderPin.PINNED, store.lane_sender_pin(sender))
        assertEquals(
            LaneFreshness.REPLAYED,
            store.claim_lane_nonce(sender, "conv", "n1", "m2", 200L, vault_record = null)?.freshness,
        )
        assertEquals(BootstrapClaim.REPLAYED, store.claim_bootstrap(sender, "IK", recipient, "m2"))
        assertEquals(LaneSenderPin.UNPINNED, store.lane_sender_pin("\u001calice@astermail.org"))
    }

    @Test
    fun `a lane nonce seen under a padded spelling is still a replay`() = runTest {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>().filterNot { it.isWhitespace() })
        }
        values["lanereplay_\u0085bob@astermail.org"] = LaneReplay.claim(
            LaneReplay.EMPTY,
            LaneReplay.key("conv", "n1"),
            LaneReplay.message("m1"),
            100L,
        ).record.to_json().toString()

        assertEquals(
            LaneFreshness.REPLAYED,
            store.claim_lane_nonce("bob@astermail.org", "conv", "n1", "m2", 200L)?.freshness,
        )
        assertEquals(
            LaneFreshness.FRESH,
            store.claim_lane_nonce("bob@astermail.org", "conv", "n1", "m1", 200L)?.freshness,
        )
        assertEquals(
            LaneFreshness.REPLAYED,
            store.claim_lane_nonce("bob@astermail.org", "conv", "n1", "m3", 300L, vault_record = null)?.freshness,
        )
    }

    @Test
    fun `an opening seen under a padded spelling is still a replay`() = runTest {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>().filterNot { it.isWhitespace() })
        }
        val recipient = RatchetRecipientData(
            ephemeral_key = "EPH",
            header = MessageHeader(dh_public = "DH", previous_chain_length = 0, message_number = 0),
            ciphertext = "Yw==",
            nonce = "bg==",
        )
        val key = LaneReplay.legacy_bootstrap_key("IK", "EPH", null, "DH", "0")
        values["bootseen_\u0085bob@astermail.org"] =
            LaneReplay.claim_bootstrap(LaneReplay.EMPTY, key, LaneReplay.message("m1"), 10L).record.to_json().toString()

        assertEquals(BootstrapClaim.REPLAYED, store.claim_bootstrap("bob@astermail.org", "IK", recipient, "m2"))
        assertEquals(BootstrapClaim.SAME_MESSAGE, store.claim_bootstrap("bob@astermail.org", "IK", recipient, "m1"))
    }

    @Test
    fun `a respelled opening is still a replay`() = runTest {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>().filterNot { it.isWhitespace() })
        }
        val dh = "BAMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM="
        fun opening(dh_public: String) = RatchetRecipientData(
            ephemeral_key = "BAICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI=",
            header = MessageHeader(dh_public = dh_public, previous_chain_length = 0, message_number = 7),
            ciphertext = "BgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgY=",
            nonce = "BQUFBQUFBQUFBQUF",
        )
        val identity = "BAEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="

        assertEquals(BootstrapClaim.FIRST, store.claim_bootstrap("bob@astermail.org", identity, opening(dh), "m1"))
        assertEquals(
            BootstrapClaim.REPLAYED,
            store.claim_bootstrap("bob@astermail.org", identity, opening(" \r\n\t$dh"), "m2"),
        )
        assertEquals(
            BootstrapClaim.SAME_MESSAGE,
            store.claim_bootstrap("bob@astermail.org", identity, opening(" \r\n\t$dh"), "m1"),
        )
    }

    @Test
    fun `an undecided opening read again after its cached copy is gone stays undecided`() = runTest {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>().filterNot { it.isWhitespace() })
        }
        val recipient = RatchetRecipientData(
            ephemeral_key = "BAICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI=",
            header = MessageHeader(
                dh_public = "BAMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM=",
                previous_chain_length = 0,
                message_number = 0,
            ),
            ciphertext = "BgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgY=",
            nonce = "BQUFBQUFBQUFBQUF",
        )
        val identity = "BAEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="
        values["bootseen_bob@astermail.org"] = LaneReplayRecord(5L, emptyList()).to_json().toString()

        assertEquals(BootstrapClaim.UNKNOWN, store.claim_bootstrap("bob@astermail.org", identity, recipient, "m1"))
        assertEquals(BootstrapClaim.UNKNOWN, store.claim_bootstrap("bob@astermail.org", identity, recipient, "m1"))
        assertTrue(store.bootstrap_pending("bob@astermail.org", "m1"))
        assertFalse(store.bootstrap_pending("bob@astermail.org", "m2"))
        assertEquals(BootstrapClaim.REPLAYED, store.claim_bootstrap("bob@astermail.org", identity, recipient, "m2"))
    }

    private val first_identity = java.util.Base64.getEncoder().encodeToString(ByteArray(65) { 4 })
    private val later_identity = java.util.Base64.getEncoder().encodeToString(ByteArray(65) { 5 })
    private val contact = "peer@astermail.org"

    private fun sign_in(account: String = "user_1") {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>())
        }
        val session = mockk<SessionKeyStore>(relaxed = true)
        every { session.get_user_id() } returns account
        every { session.get_user_email() } returns "me@astermail.org"
        store = RatchetIdentityPinStore(mockk(relaxed = true), session)
    }

    private fun standing(key: String = "AAAA") = store.account_key_standing(contact, key)

    @Test
    fun `an account key first seen after mail is unproven until a message names it`() = runTest {
        sign_in()
        store.remember_sender_identity(contact, first_identity)
        store.check_sender_key(contact, "AAAA", 1L)
        assertEquals(AccountKeyStanding.UNPROVEN, standing())

        store.record_owner_evidence(contact, first_identity, "bbbb")
        assertEquals(AccountKeyStanding.UNPROVEN, standing())
        store.record_owner_evidence(contact, first_identity, "aaaa")
        assertEquals(AccountKeyStanding.PROVEN, standing())
    }

    @Test
    fun `a confirmed key stays confirmed once the address list is loaded`() = runTest {
        sign_in()
        store.remember_sender_identity(contact, first_identity)
        store.check_sender_key(contact, "AAAA", 1L)
        store.record_owner_evidence(contact, first_identity, "aaaa")
        store.remember_own_addresses("ALIAS", listOf("other@astermail.org"))
        store.remember_own_addresses("DOMAIN_ADDRESS", emptyList())
        store.remember_own_addresses("GHOST", emptyList())
        assertEquals(AccountKeyStanding.PROVEN, standing())
    }

    @Test
    fun `a contact never heard from keeps first use`() = runTest {
        sign_in()
        assertEquals(AccountKeyStanding.FIRST_CONTACT, standing())
        store.mark_late_account_key(contact, was_known = false)
        store.mark_sent_to(contact, "aaaa")
        assertEquals(AccountKeyStanding.SAVED, standing())
        assertEquals(AccountKeyStanding.UNPROVEN, standing("BBBB"))
        store.check_sender_key(contact, "AAAA", 1L)
        assertEquals(AccountKeyStanding.SAVED, standing())
        assertFalse(store.hold_unconfirmed_account_key(contact))
    }

    @Test
    fun `a key known before any was saved stays unproven`() = runTest {
        sign_in()
        store.mark_late_account_key(contact, was_known = true)
        store.pin_owner_key_if_absent(contact, "AAAA")
        store.mark_sent_to(contact, "AAAA")
        assertEquals(AccountKeyStanding.UNPROVEN, standing())
        store.mark_late_account_key(contact, was_known = false)
        assertTrue(store.approve_account_key("user_1", contact, "aaaa"))
        assertEquals(AccountKeyStanding.APPROVED, standing())
        store.settle_account_key("user_1", contact, "AAAA")
        assertEquals(AccountKeyStanding.PROVEN, standing())
        assertEquals(AccountKeyStanding.UNPROVEN, standing("BBBB"))
    }

    @Test
    fun `a contact of an earlier account at this address is reviewed once`() = runTest {
        sign_in("user_0")
        val conversation = X3dh.derive_conversation_id("me@astermail.org", contact)
        val saves = mapOf<String, suspend () -> Unit>(
            "account key" to { store.pin_owner_key_if_absent(contact, "AAAA") },
            "sent text" to { store.mark_sent_to(contact, "AAAA") },
            "received mail" to { store.remember_sender_identity(contact, first_identity) },
            "conversation key" to { values["acct/user_0/pin_$conversation"] = "saved" },
        )
        for ((name, save) in saves) {
            values.clear()
            sign_in("user_0")
            save()
            store.keep_for_return("user_0", "Me@astermail.org")
            sign_in()

            assertTrue(name, store.awaits_return_review(contact))
            assertFalse(name, store.awaits_return_review("new@astermail.org"))
            assertFalse(name, store.awaits_return_review("me@astermail.org"))
            assertEquals(name, AccountKeyStanding.UNPROVEN, standing())
            assertEquals(name, AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "AAAA"))
            assertEquals(name, AccountKeyReviewKind.UNCONFIRMED, store.file_review_kind(contact, "AAAA"))

            assertTrue(name, store.approve_account_key("user_1", contact, "AAAA"))
            assertEquals(name, AccountKeyStanding.APPROVED, standing())
            assertEquals(name, if (name == "account key") "AAAA" else null, store.owner_key_pin(contact))
            assertEquals(name, AccountKeyStanding.UNPROVEN, standing("BBBB"))
            store.settle_account_key("user_1", contact, "AAAA")
            store.mark_sent_to(contact, "AAAA")
            sign_in()
            assertFalse(name, store.awaits_return_review(contact))
            assertEquals(name, AccountKeyStanding.PROVEN, standing())
            assertEquals(name, AccountKeyStanding.PROVEN, store.file_key_standing(contact, "AAAA"))
        }
    }

    @Test
    fun `mail opened after the return does not replace the review`() = runTest {
        sign_in("user_0")
        store.mark_sent_to(contact, "AAAA")
        store.keep_for_return("user_0", "me@astermail.org")
        sign_in()
        store.check_sender_key(contact, "BBBB", 1L)
        store.remember_sender_identity(contact, first_identity)

        assertTrue(store.awaits_return_review(contact))
        assertEquals(AccountKeyStanding.UNPROVEN, standing("BBBB"))
        assertTrue(store.approve_account_key("user_1", contact, "BBBB"))
        assertEquals(AccountKeyStanding.APPROVED, standing("BBBB"))
    }

    @Test
    fun `a key named in a message does not replace the review`() = runTest {
        sign_in("user_0")
        store.mark_sent_to(contact, "AAAA")
        store.keep_for_return("user_0", "me@astermail.org")
        sign_in()
        store.remember_sender_identity(contact, first_identity)
        store.record_owner_evidence(contact, first_identity, "BBBB")

        assertEquals(AccountKeyStanding.UNPROVEN, standing("BBBB"))
        assertEquals(AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "BBBB"))

        assertTrue(store.approve_account_key("user_1", contact, "BBBB"))
        store.settle_account_key("user_1", contact, "BBBB")
        store.mark_sent_to(contact, "BBBB")
        assertEquals(AccountKeyStanding.PROVEN, standing("BBBB"))
        assertEquals(AccountKeyStanding.PROVEN, store.file_key_standing(contact, "BBBB"))
    }

    @Test
    fun `one approval settles the review and a different key named in a message`() = runTest {
        sign_in("user_0")
        store.mark_sent_to(contact, "AAAA")
        store.keep_for_return("user_0", "me@astermail.org")
        sign_in()
        store.remember_sender_identity(contact, first_identity)
        store.record_owner_evidence(contact, first_identity, "CCCC")

        assertTrue(store.awaits_return_review(contact))
        assertEquals(AccountKeyStanding.UNPROVEN, standing())
        assertEquals(AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "AAAA"))

        assertTrue(store.approve_account_key("user_1", contact, "AAAA"))
        assertEquals(AccountKeyStanding.APPROVED, standing())
        assertEquals(AccountKeyStanding.APPROVED, store.file_key_standing(contact, "AAAA"))
        assertEquals(AccountKeyStanding.UNPROVEN, standing("CCCC"))

        store.settle_account_key("user_1", contact, "AAAA")
        store.mark_sent_to(contact, "AAAA")
        sign_in()
        assertFalse(store.awaits_return_review(contact))
        assertEquals(AccountKeyStanding.PROVEN, standing())
        assertEquals(AccountKeyStanding.PROVEN, store.file_key_standing(contact, "AAAA"))
    }

    @Test
    fun `an encrypted contact of an earlier account keeps its route until it is changed`() = runTest {
        sign_in("user_0")
        store.pin_owner_key_if_absent("peer@custom.example", "AAAA")
        store.mark_sent_to("friend@outside.example", null)
        sign_in()
        assertFalse(store.is_external_route_held("peer@custom.example"))

        store.keep_for_return("user_0", "me@astermail.org")
        assertTrue(store.is_external_route_held("peer@custom.example"))
        assertTrue(store.is_external_route_held("peer+news@custom.example"))
        assertFalse(store.is_external_route_held("friend@outside.example"))

        assertTrue(store.accept_external_route("peer@custom.example"))
        assertFalse(store.is_external_route_held("peer@custom.example"))
    }

    @Test
    fun `a contact without an account key stays in review`() = runTest {
        sign_in("user_0")
        store.mark_sent_to(contact, "AAAA")
        store.keep_for_return("user_0", "me@astermail.org")
        sign_in()
        store.hold_return_review(contact)
        sign_in()

        assertTrue(store.awaits_return_review(contact))
        assertEquals(AccountKeyStanding.UNPROVEN, standing())
        assertEquals(AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "AAAA"))
        assertTrue(store.approve_account_key("user_1", contact, "AAAA"))
        assertEquals(AccountKeyStanding.APPROVED, standing())
        store.settle_account_key("user_1", contact, "AAAA")
        store.mark_sent_to(contact, "AAAA")
        assertFalse(store.awaits_return_review(contact))
        assertEquals(AccountKeyStanding.PROVEN, standing())
    }

    @Test
    fun `contacts of an account with another address or without kept records are not reviewed`() = runTest {
        sign_in("user_0")
        store.mark_sent_to(contact, "AAAA")
        sign_in()
        assertFalse(store.awaits_return_review(contact))

        store.keep_for_return("user_0", "other@astermail.org")
        assertFalse(store.awaits_return_review(contact))
        assertEquals(AccountKeyStanding.FIRST_CONTACT, standing())

        store.keep_for_return("user_0", "me@astermail.org")
        assertTrue(store.awaits_return_review(contact))
        store.clear_account("user_0")
        assertFalse(store.awaits_return_review(contact))
    }

    private fun mock_base64() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
    }

    @Test
    fun `contacts are reviewed when the typed address is the one of an earlier account`() = runTest {
        mock_base64()
        val typed = org.astermail.android.crypto.CryptoNative.hash_email("first@astermail.org")
        sign_in("user_0")
        store.mark_sent_to(contact, "AAAA")
        store.keep_for_return("user_0", "first@astermail.org")
        store.remember_sign_in_address("user_1", "another address")
        sign_in()
        assertFalse(store.awaits_return_review(contact))

        store.remember_sign_in_address("user_1", typed)
        assertTrue(store.awaits_return_review(contact))
        assertEquals(AccountKeyStanding.UNPROVEN, standing())
    }

    @Test
    fun `contacts of every earlier account with the same typed address are reviewed`() = runTest {
        mock_base64()
        sign_in("user_0")
        store.remember_sign_in_address("user_0", "typed")
        store.mark_sent_to(contact, "AAAA")
        store.keep_for_return("user_0", "other@astermail.org")
        store.remember_sign_in_address("user_1", "typed")
        sign_in()

        assertTrue(store.awaits_return_review(contact))
        assertFalse(store.awaits_return_review("new@astermail.org"))
    }

    @Test
    fun `the same account is not reviewed after it signs in again`() = runTest {
        sign_in()
        store.mark_sent_to(contact, "AAAA")
        store.keep_for_return("user_1", "me@astermail.org")
        sign_in()

        assertFalse(store.awaits_return_review(contact))
        assertEquals(AccountKeyStanding.SAVED, standing())
    }

    @Test
    fun `the first file to someone who wrote first is reviewed once`() = runTest {
        val saves = mapOf<String, suspend () -> Unit>(
            "no key" to { },
            "opened mail" to { store.check_sender_key(contact, "AAAA", 1L) },
            "safety number view" to { store.pin_owner_key_if_absent(contact, "AAAA") },
            "text" to {
                store.mark_late_account_key(contact, was_known = false)
                store.save_text_key(contact, "AAAA")
                store.mark_sent_to(contact, "AAAA")
            },
            "text that was not accepted" to {
                store.mark_late_account_key(contact, was_known = true)
                store.save_text_key(contact, "AAAA")
            },
        )
        for ((name, save) in saves) {
            values.clear()
            sign_in()
            store.remember_sender_identity(contact, first_identity)
            save()
            store.mark_late_account_key(contact, was_known = true)
            store.mark_sent_to(contact, null)

            assertEquals(name, AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "AAAA"))
            if (name != "no key") assertEquals(name, AccountKeyReviewKind.FIRST_FILE, store.file_review_kind(contact, "aaaa"))
            if (name != "no key") {
                assertEquals(name, AccountKeyReviewKind.UNCONFIRMED, store.file_review_kind(contact, "BBBB"))
            }
            assertTrue(name, store.approve_account_key("user_1", contact, "AAAA"))
            assertEquals(name, AccountKeyStanding.APPROVED, store.file_key_standing(contact, "AAAA"))
            store.settle_account_key("user_1", contact, "AAAA")
            assertEquals(name, AccountKeyStanding.PROVEN, store.file_key_standing(contact, "AAAA"))
            assertEquals(name, AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "BBBB"))
        }
    }

    @Test
    fun `a first file needs no review when a message proved the key or the contact was written to first`() = runTest {
        sign_in()
        store.remember_sender_identity(contact, first_identity)
        store.record_owner_evidence(contact, first_identity, "aaaa")
        store.mark_late_account_key(contact, was_known = true)
        store.save_text_key(contact, "AAAA")
        assertEquals(AccountKeyStanding.PROVEN, store.file_key_standing(contact, "AAAA"))

        values.clear()
        sign_in()
        store.mark_late_account_key(contact, was_known = false)
        store.save_text_key(contact, "AAAA")
        store.mark_sent_to(contact, "AAAA")
        store.remember_sender_identity(contact, first_identity)
        store.check_sender_key(contact, "AAAA", 1L)
        store.mark_late_account_key(contact, was_known = true)
        assertEquals(AccountKeyStanding.SAVED, store.file_key_standing(contact, "AAAA"))
        assertEquals(AccountKeyReviewKind.UNCONFIRMED, store.file_review_kind(contact, "AAAA"))
    }

    @Test
    fun `a file to someone whose key came from their mail is reviewed once`() = runTest {
        val saves = mapOf<String, suspend () -> Unit>(
            "signed mail first" to {
                store.check_sender_key(contact, "AAAA", 1L)
                store.remember_sender_identity(contact, first_identity)
            },
            "signed mail only" to { store.check_sender_key(contact, "AAAA", 1L) },
            "earlier version" to {
                store.pin_owner_key_if_absent(contact, "AAAA")
                values.keys.filter { it.contains("ownerorigin_") }.forEach { values.remove(it) }
                store.remember_sender_identity(contact, first_identity)
            },
            "reply after a failed lookup" to {
                store.mark_sent_to(contact, null)
                store.remember_sender_identity(contact, first_identity)
                store.check_sender_key(contact, "AAAA", 1L)
            },
        )
        for ((name, save) in saves) {
            for (is_text_first in listOf(false, true)) {
                values.clear()
                sign_in()
                save()
                if (is_text_first) {
                    store.mark_late_account_key(contact, was_known = true)
                    store.mark_sent_to(contact, "AAAA")
                }
                assertEquals(name, AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "AAAA"))
                val kind = when (name) {
                    "earlier version" -> AccountKeyReviewKind.EARLIER_CONTACT
                    "reply after a failed lookup" -> AccountKeyReviewKind.UNCONFIRMED
                    else -> AccountKeyReviewKind.FIRST_FILE
                }
                assertEquals(name, kind, store.file_review_kind(contact, "aaaa"))
                assertEquals(name, AccountKeyReviewKind.UNCONFIRMED, store.file_review_kind(contact, "BBBB"))
                if (name == "signed mail only") assertEquals(AccountKeyStanding.SAVED, standing("AAAA"))
                assertTrue(name, store.approve_account_key("user_1", contact, "AAAA"))
                assertEquals(name, AccountKeyStanding.APPROVED, store.file_key_standing(contact, "AAAA"))
                store.settle_account_key("user_1", contact, "AAAA")
                store.mark_sent_to(contact, "AAAA")
                assertEquals(name, AccountKeyStanding.PROVEN, store.file_key_standing(contact, "AAAA"))
            }
        }
    }

    @Test
    fun `a changed key is refused for a contact whose key came from their mail`() = runTest {
        sign_in()
        store.check_sender_key(contact, "AAAA", 1L)
        assertEquals(SavedKeyCheck.CHANGED, store.check_sender_key(contact, "BBBB", 2L))
        assertEquals(AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "BBBB"))
        assertEquals(AccountKeyReviewKind.UNCONFIRMED, store.file_review_kind(contact, "BBBB"))
    }

    @Test
    fun `a message naming another key is shown as unconfirmed when an earlier version saved the key`() = runTest {
        sign_in()
        store.pin_owner_key_if_absent(contact, "AAAA")
        values.keys.filter { it.contains("ownerorigin_") }.forEach { values.remove(it) }
        store.remember_sender_identity(contact, first_identity)
        assertEquals(AccountKeyReviewKind.EARLIER_CONTACT, store.file_review_kind(contact, "AAAA"))
        store.record_owner_evidence(contact, first_identity, "bbbb")
        assertEquals(AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "AAAA"))
        assertEquals(AccountKeyReviewKind.UNCONFIRMED, store.file_review_kind(contact, "AAAA"))
    }

    @Test
    fun `a key proved by a message needs no review when an earlier version saved it`() = runTest {
        sign_in()
        store.pin_owner_key_if_absent(contact, "AAAA")
        values.keys.filter { it.contains("ownerorigin_") }.forEach { values.remove(it) }
        store.remember_sender_identity(contact, first_identity)
        store.record_owner_evidence(contact, first_identity, "aaaa")
        store.mark_sent_to(contact, "AAAA")
        assertEquals(AccountKeyStanding.PROVEN, store.file_key_standing(contact, "AAAA"))
    }

    @Test
    fun `a first contact is sent files before and after the send is accepted`() = runTest {
        sign_in()
        assertEquals(AccountKeyStanding.FIRST_CONTACT, store.file_key_standing(contact, "AAAA"))
        assertTrue(store.pin_owner_key_if_absent(contact, "AAAA"))
        store.remember_sender_identity(contact, first_identity)
        assertEquals(AccountKeyStanding.SAVED, store.file_key_standing(contact, "AAAA"))
        store.mark_sent_to(contact, "AAAA")
        assertEquals(AccountKeyStanding.SAVED, store.file_key_standing(contact, "AAAA"))
    }

    @Test
    fun `a key saved by an earlier version keeps sending files to a contact already written to`() = runTest {
        sign_in()
        store.remember_sender_identity(contact, first_identity)
        store.mark_sent_to(contact, "AAAA")
        store.mark_late_account_key(contact, was_known = true)
        assertEquals(AccountKeyStanding.SAVED, store.file_key_standing(contact, "AAAA"))
    }

    @Test
    fun `a key saved later does not replace the one files already used`() = runTest {
        val first_uses = listOf<suspend () -> Unit>(
            { store.save_first_file_key(contact, "AAAA") },
            {
                store.approve_account_key("user_1", contact, "AAAA")
                store.settle_account_key("user_1", contact, "AAAA")
            },
        )
        val later_saves = listOf<suspend () -> Unit>(
            { assertEquals(SavedKeyCheck.FIRST, store.check_sender_key(contact, "BBBB", 1L)) },
            { assertTrue(store.pin_owner_key_if_absent(contact, "BBBB")) },
        )
        for (use_first in first_uses) {
            for (save_later in later_saves) {
                values.clear()
                sign_in()
                store.remember_sender_identity(contact, first_identity)
                use_first()
                save_later()
                assertEquals(AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "BBBB"))
                assertEquals(AccountKeyStanding.UNPROVEN, standing("BBBB"))

                assertTrue(store.approve_account_key("user_1", contact, "bbbb"))
                assertEquals(AccountKeyStanding.APPROVED, store.file_key_standing(contact, "BBBB"))
                store.settle_account_key("user_1", contact, "BBBB")
                assertEquals(AccountKeyStanding.PROVEN, store.file_key_standing(contact, "BBBB"))
            }
        }
    }

    @Test
    fun `a key saved after a text whose lookup failed is reviewed at the first file`() = runTest {
        for (wrote_first in listOf(false, true)) {
            values.clear()
            sign_in()
            if (wrote_first) store.remember_sender_identity(contact, first_identity)
            store.mark_late_account_key(contact, was_known = false)
            store.mark_sent_to(contact, null)
            assertEquals(AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "AAAA"))
            store.mark_late_account_key(contact, was_known = false)
            store.pin_owner_key_if_absent(contact, "AAAA")
            assertEquals(AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "AAAA"))
            assertTrue(store.approve_account_key("user_1", contact, "AAAA"))
            assertEquals(AccountKeyStanding.APPROVED, store.file_key_standing(contact, "AAAA"))
        }
    }

    @Test
    fun `a saved key is reviewed for files once a message names another`() = runTest {
        sign_in()
        store.save_first_file_key(contact, "AAAA")
        store.remember_sender_identity(contact, first_identity)
        assertEquals(AccountKeyStanding.SAVED, store.file_key_standing(contact, "AAAA"))
        store.record_owner_evidence(contact, first_identity, "bbbb")
        assertEquals(AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "AAAA"))
        assertTrue(store.approve_account_key("user_1", contact, "AAAA"))
        assertEquals(AccountKeyStanding.APPROVED, store.file_key_standing(contact, "AAAA"))
    }

    @Test
    fun `a key the person accepted is reviewed again once for each other key a message names`() = runTest {
        val accepts = mapOf<String, suspend () -> Unit>(
            "trusted" to {
                assertTrue(store.approve_account_key("user_1", contact, "AAAA"))
                store.settle_account_key("user_1", contact, "AAAA")
            },
            "trusted and not sent" to { assertTrue(store.approve_account_key("user_1", contact, "AAAA")) },
            "compared" to {
                assertTrue(store.save_safety_number_record(contact, SafetyNumberRecord("CCCC", "AAAA", 1L)))
            },
        )
        for ((name, accept) in accepts) {
            values.clear()
            sign_in()
            store.remember_sender_identity(contact, first_identity)
            store.pin_owner_key_if_absent(contact, "AAAA")
            accept()
            assertNotEquals(name, AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "AAAA"))
            for (named in listOf("bbbb", "dddd")) {
                store.record_owner_evidence(contact, first_identity, named)
                assertEquals(name, AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "AAAA"))
                assertEquals(name, AccountKeyStanding.UNPROVEN, standing())
                assertEquals(name, AccountKeyReviewKind.UNCONFIRMED, store.file_review_kind(contact, "AAAA"))
                accept()
                store.record_owner_evidence(contact, first_identity, named)
                assertNotEquals(name, AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "aaaa"))
                assertNotEquals(name, AccountKeyStanding.UNPROVEN, standing())
            }
            store.record_owner_evidence(contact, first_identity, "aaaa")
            assertEquals(name, AccountKeyStanding.PROVEN, store.file_key_standing(contact, "AAAA"))
        }
    }

    @Test
    fun `a saved key waits for one approval before it seals text once a message names another`() = runTest {
        sign_in()
        store.pin_owner_key_if_absent(contact, "AAAA")
        store.remember_sender_identity(contact, first_identity)
        assertEquals(AccountKeyStanding.SAVED, standing())
        store.record_owner_evidence(contact, first_identity, "bbbb")
        assertEquals(AccountKeyStanding.UNPROVEN, standing())
        assertTrue(store.approve_account_key("user_1", contact, "AAAA"))
        assertEquals(AccountKeyStanding.APPROVED, standing())
    }

    @Test
    fun `an accepted key change needs no second review`() = runTest {
        sign_in()
        store.remember_sender_identity(contact, first_identity)
        store.pin_owner_key_if_absent(contact, "AAAA")
        store.record_owner_evidence(contact, first_identity, "aaaa")
        store.flag_owner_key_change(contact, "BBBB", 1L)
        store.acknowledge_sender(contact)
        assertEquals("BBBB", store.owner_key_pin(contact))
        assertNotEquals(AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "BBBB"))
        store.record_owner_evidence(contact, first_identity, "cccc")
        assertEquals(AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "BBBB"))
    }

    @Test
    fun `text sealed to an account key is remembered once it is accepted`() = runTest {
        sign_in()
        for (is_accepted in listOf(false, true)) {
            settling_account_keys(store, "user_1", { sent: Boolean -> sent }) {
                require_usable_account_key(store, contact, "AAAA")
                assertFalse(store.was_sent_to(contact))
                is_accepted
            }
            assertEquals(is_accepted, store.was_sent_to(contact))
        }
        assertEquals("AAAA", store.attachment_key_pin(contact))
        assertEquals(AccountKeyStanding.SAVED, store.file_key_standing(contact, "aaaa"))
        assertEquals(AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "BBBB"))
    }

    @Test
    fun `an accepted send is remembered when its screen closes`() = runTest {
        sign_in()
        val sending = launch {
            settling_account_keys(store, "user_1", { sent: Boolean -> sent }) {
                require_usable_account_key(store, contact, "AAAA")
                coroutineContext[Job]!!.cancel()
                true
            }
        }
        sending.join()
        assertTrue(sending.isCancelled)
        assertTrue(store.was_sent_to(contact))
        assertEquals("AAAA", store.attachment_key_pin(contact))
    }

    @Test
    fun `files are never sent on a record that can't be read`() = runTest {
        val seeds = mapOf<String, suspend () -> Unit>(
            "hist_" to {
                store.save_first_file_key(contact, "AAAA")
                store.remember_sender_identity(contact, first_identity)
            },
            "ownerseen_" to {
                store.remember_sender_identity(contact, first_identity)
                store.record_owner_evidence(contact, first_identity, "aaaa")
            },
            "owner_" to { store.pin_owner_key_if_absent(contact, "AAAA") },
            "attachkey_" to { store.save_first_file_key(contact, "AAAA") },
            "sentto_" to { },
        )
        for ((prefix, seed) in seeds) {
            values.clear()
            sign_in()
            seed()
            assertFalse(prefix, store.file_key_standing(contact, "AAAA") == AccountKeyStanding.UNPROVEN)
            broken_prefix = prefix
            assertEquals(prefix, AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "AAAA"))
            broken_prefix = null
        }
        values.clear()
        sign_in()
        store.mark_sent_to(contact, null)
        broken_prefix = "sentto_"
        assertEquals(AccountKeyStanding.UNPROVEN, store.file_key_standing(contact, "AAAA"))
        broken_prefix = null
    }

    @Test
    fun `keys saved before this version are neither held nor proven`() = runTest {
        sign_in()
        store.pin_owner_key_if_absent(contact, "AAAA")
        store.remember_sender_identity(contact, first_identity)
        assertFalse(store.hold_unconfirmed_account_key(contact))
        store.mark_late_account_key(contact, was_known = true)
        assertEquals(AccountKeyStanding.SAVED, standing("aaaa"))
    }

    @Test
    fun `an approval covers one account one contact and one key`() = runTest {
        sign_in()
        store.remember_sender_identity(contact, first_identity)
        assertTrue(store.hold_unconfirmed_account_key(contact))
        assertFalse(store.approve_account_key("user_2", contact, "AAAA"))
        assertEquals(AccountKeyStanding.UNPROVEN, standing())
        assertTrue(store.approve_account_key("user_1", contact, "AAAA"))
        assertEquals(AccountKeyStanding.APPROVED, standing("aaaa"))
        assertEquals(AccountKeyStanding.UNPROVEN, standing("BBBB"))

        sign_in()
        assertEquals(AccountKeyStanding.APPROVED, standing())
        store.settle_account_key("user_2", contact, "AAAA")
        store.settle_account_key("user_1", contact, "BBBB")
        assertEquals(AccountKeyStanding.APPROVED, standing())
        store.settle_account_key("user_1", contact, "AAAA")
        assertEquals(AccountKeyStanding.PROVEN, standing())
    }

    @Test
    fun `a new identity signed only by an unproven key is not adopted`() = runTest {
        sign_in()
        val conversation = X3dh.derive_conversation_id("me@astermail.org", contact)
        store.record(conversation, contact, first_identity, 1L)
        store.remember_sender_identity(contact, first_identity)
        store.check_sender_key(contact, "AAAA", 1L)
        store.adopt_endorsed_identity(conversation, contact, later_identity, 2L)
        assertEquals(store.fingerprint_of(first_identity), store.pinned_fingerprint(conversation))

        store.record_owner_evidence(contact, first_identity, "aaaa")
        store.adopt_endorsed_identity(conversation, contact, later_identity, 3L)
        assertEquals(store.fingerprint_of(later_identity), store.pinned_fingerprint(conversation))
    }
}
