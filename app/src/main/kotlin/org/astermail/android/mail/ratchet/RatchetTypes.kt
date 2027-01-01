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

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

@Serializable
data class MessageHeader(
    val dh_public: String,
    val previous_chain_length: Int,
    val message_number: Int,
    val v: Int? = null,
    val sb: String? = null,
)

@Serializable
data class RecoveryLaneData(
    val v: Int,
    val epk: String,
    val kem_ct: String? = null,
    val ciphertext: String? = null,
    val nonce: String? = null,
    val rid: String,
    val sct: String? = null,
    val snonce: String? = null,
    val t: Long? = null,
    val lk: Long? = null,
)

@Serializable
data class RatchetRecipientData(
    val ephemeral_key: String? = null,
    val header: MessageHeader,
    val ciphertext: String,
    val nonce: String,
    val pq_ciphertext: String? = null,
    val pq_key_id: Int? = null,
    val x3dh_v: Int? = null,
    val recovery: RecoveryLaneData? = null,
    val opk_id: Int? = null,
    val spk_id: String? = null,
    val ifp: String? = null,
    val kc: String? = null,
)

@Serializable
data class RatchetEnvelope(
    val type: String,
    val sender_identity_key: String,
    val recipients: Map<String, RatchetRecipientData>,
)

@Serializable
data class SkippedMessageKey(
    val dh_public: String,
    val message_number: Int,
    val message_key: String,
    val timestamp: Long,
)

@Serializable
data class ConsumedMessageKey(
    val dh_public: String,
    val message_number: Int,
)

@Serializable
data class RatchetDhKeyPair(
    val public_key: String,
    val secret_key: String,
)

@Serializable
data class BootstrapData(
    val ephemeral_key: String,
    val pq_ciphertext: String? = null,
    val pq_key_id: Int? = null,
    val sender_identity_key: String? = null,
    val recipient_identity_key: String? = null,
    val recipient_pq_identity_key: String? = null,
    val x3dh_version: Int? = null,
    val one_time_prekey_id: Int? = null,
    val signed_prekey_id: String? = null,
    val initiator_fingerprint: String? = null,
    val recipient_pq_signed: Boolean? = null,
)

@Serializable
data class RatchetReceivedChain(val dh_public: String, val next: Int)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class RatchetState(
    val conversation_id: String,
    var dh_keypair: RatchetDhKeyPair,
    var dh_remote_public: String? = null,
    var root_key: String,
    var chain_key_send: String? = null,
    var chain_key_recv: String? = null,
    var send_message_number: Int = 0,
    var recv_message_number: Int = 0,
    var previous_chain_length: Int = 0,
    var epoch: Int = 0,
    val skipped_message_keys: MutableList<SkippedMessageKey> = mutableListOf(),
    var version: Int = 1,
    var created_at: Long = 0L,
    var updated_at: Long = 0L,
    var bootstrap: BootstrapData? = null,
    var remote_identity_key: String? = null,
    var header_bound: Boolean = false,
    var key_committed: Boolean = false,
    val consumed_message_keys: MutableList<ConsumedMessageKey> = mutableListOf(),
    var session_binding: String? = null,
    var account_unbound: Boolean = false,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val received_chains: List<RatchetReceivedChain>? = null,
)

@Serializable
data class ArchivedRatchetState(
    val state: RatchetState,
    val archived_at: Long,
)

internal fun session_peer_key(state: RatchetState?): String? =
    state?.bootstrap?.recipient_identity_key?.takeIf { it.isNotBlank() }
        ?: state?.remote_identity_key?.takeIf { it.isNotBlank() }

data class RatchetIdentity(
    val identity_private: java.security.PrivateKey,
    val identity_public_raw: ByteArray,
    val signed_prekey_private: java.security.PrivateKey,
    val signed_prekey_public_raw: ByteArray,
    val signed_prekey_public_key: java.security.PublicKey,
)
