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

import java.io.ByteArrayOutputStream
import java.util.Locale
import org.bouncycastle.bcpg.ArmoredInputStream
import org.bouncycastle.bcpg.ArmoredOutputStream
import org.bouncycastle.bcpg.BCPGInputStream
import org.bouncycastle.bcpg.PacketTags
import org.bouncycastle.openpgp.PGPPublicKey
import org.bouncycastle.openpgp.PGPPublicKeyRing
import org.bouncycastle.openpgp.PGPSecretKeyRing
import org.bouncycastle.openpgp.PGPSignature
import org.bouncycastle.openpgp.PGPUtil
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator

const val PUBLIC_KEY_MIME_TYPE = "application/pgp-keys"

private const val PUBLIC_BLOCK_BEGIN = "-----BEGIN PGP PUBLIC KEY BLOCK-----"
private const val PUBLIC_BLOCK_END = "-----END PGP PUBLIC KEY BLOCK-----"
private const val PRIVATE_BLOCK_BEGIN = "-----BEGIN PGP PRIVATE KEY"

class PublicKeyExport(val filename: String, val bytes: ByteArray)

fun assert_public_key_only(armored: String) {
    val text = armored.trim()
    require(
        text.startsWith(PUBLIC_BLOCK_BEGIN) &&
            text.endsWith(PUBLIC_BLOCK_END) &&
            !text.contains("PRIVATE KEY") &&
            text.indexOf("-----BEGIN", PUBLIC_BLOCK_BEGIN.length) == -1,
    ) { "not a public key block" }

    val packets = BCPGInputStream(ArmoredInputStream(text.byteInputStream()))
    while (true) {
        val tag = packets.nextPacketTag()
        if (tag < 0) break
        require(tag != PacketTags.SECRET_KEY && tag != PacketTags.SECRET_SUBKEY) { "not a public key block" }
        packets.readPacket()
    }

    val ring = PGPPublicKeyRing(
        PGPUtil.getDecoderStream(text.byteInputStream()),
        BcKeyFingerprintCalculator(),
    )
    require(ring.publicKey.isMasterKey) { "not a public key block" }
}

fun same_sender_identity(left: String?, right: String?): Boolean {
    val left_forms = sender_identity_forms(left)
    return left_forms.isNotEmpty() && sender_identity_forms(right).any { it in left_forms }
}

private fun sender_identity_forms(address: String?): Set<String> {
    val value = address?.trim().orEmpty()
    if (value.isEmpty()) return emptySet()
    return listOf(value, without_plus_tag(value))
        .flatMap { identity_addresses_for(it) }
        .map { it.lowercase(Locale.ROOT) }
        .toSet()
}

private fun without_plus_tag(address: String): String {
    val at = address.lastIndexOf('@')
    if (at <= 0) return address
    val local = address.substring(0, at)
    val plus = local.indexOf('+')
    return if (plus <= 0) address else local.substring(0, plus) + address.substring(at)
}

private fun user_id_address(raw_user_id: ByteArray): String {
    val user_id = String(raw_user_id, Charsets.UTF_8)
    val open = user_id.lastIndexOf('<')
    val close = user_id.lastIndexOf('>')
    return if (open in 0 until close) user_id.substring(open + 1, close) else user_id.trim()
}

private fun is_revoked_user_id(master: PGPPublicKey, raw_user_id: ByteArray): Boolean =
    master.getSignaturesForID(raw_user_id)?.asSequence().orEmpty().any {
        it.signatureType == PGPSignature.CERTIFICATION_REVOCATION && it.keyID == master.keyID
    }

private fun is_expired(master: PGPPublicKey, now_ms: Long): Boolean {
    val valid_seconds = master.validSeconds
    return valid_seconds > 0 && now_ms >= master.creationTime.time + valid_seconds * 1000L
}

private fun only_matching_user_ids(master: PGPPublicKey, sender_email: String): PGPPublicKey? {
    var updated = master
    var kept = 0
    for (raw_user_id in master.rawUserIDs.asSequence().toList()) {
        if (same_sender_identity(user_id_address(raw_user_id), sender_email) &&
            !is_revoked_user_id(master, raw_user_id)
        ) {
            kept++
        } else {
            updated = PGPPublicKey.removeCertification(updated, raw_user_id) ?: updated
        }
    }
    for (attribute in master.userAttributes.asSequence().toList()) {
        updated = PGPPublicKey.removeCertification(updated, attribute) ?: updated
    }
    return updated.takeIf { kept > 0 }
}

fun build_public_key_export(
    armored_private_key: String?,
    sender_email: String?,
    now_ms: Long = System.currentTimeMillis(),
): PublicKeyExport? {
    val source = armored_private_key?.trim().orEmpty()
    if (!source.startsWith(PRIVATE_BLOCK_BEGIN) || sender_email.isNullOrBlank()) return null
    return runCatching {
        val secret_ring = PGPSecretKeyRing(
            PGPUtil.getDecoderStream(source.byteInputStream()),
            BcKeyFingerprintCalculator(),
        )
        val keys = secret_ring.publicKeys.asSequence().toList()
        val master = keys.first { it.isMasterKey }
        if (PgpKeyValidity.key_revoked_at(master, master, now_ms) || is_expired(master, now_ms)) return null
        val filtered = only_matching_user_ids(master, sender_email) ?: return null
        val public_ring = PGPPublicKeyRing(keys.map { if (it.keyID == master.keyID) filtered else it })

        val out = ByteArrayOutputStream()
        ArmoredOutputStream(out).use { it.write(public_ring.getEncoded(true)) }
        val armored = out.toString(Charsets.US_ASCII.name())
        assert_public_key_only(armored)

        PublicKeyExport(
            filename = "OpenPGP_0x%016X.asc".format(Locale.ROOT, master.keyID),
            bytes = armored.toByteArray(Charsets.US_ASCII),
        )
    }.getOrNull()
}
