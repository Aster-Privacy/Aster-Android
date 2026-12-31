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
import org.bouncycastle.bcpg.ArmoredOutputStream
import org.bouncycastle.bcpg.HashAlgorithmTags
import org.bouncycastle.bcpg.SignatureSubpacketTags
import org.bouncycastle.openpgp.PGPPublicKey
import org.bouncycastle.openpgp.PGPPublicKeyRing
import org.bouncycastle.openpgp.PGPSecretKeyRing
import org.bouncycastle.openpgp.PGPSignature
import org.bouncycastle.openpgp.PGPSignatureGenerator
import org.bouncycastle.openpgp.PGPSignatureSubpacketGenerator
import org.bouncycastle.openpgp.PGPUtil
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator
import org.bouncycastle.openpgp.operator.bc.BcPBESecretKeyDecryptorBuilder
import org.bouncycastle.openpgp.operator.bc.BcPGPContentSignerBuilder
import org.bouncycastle.openpgp.operator.bc.BcPGPContentVerifierBuilderProvider
import org.bouncycastle.openpgp.operator.bc.BcPGPDigestCalculatorProvider

const val COMPACT_KEY_USER_ID = "Aster Mail key"

private const val PREFERRED_CIPHER_SUITES = 39

private val copied_terms = setOf(
    SignatureSubpacketTags.KEY_FLAGS,
    SignatureSubpacketTags.KEY_EXPIRE_TIME,
    SignatureSubpacketTags.PREFERRED_SYM_ALGS,
    SignatureSubpacketTags.PREFERRED_HASH_ALGS,
    SignatureSubpacketTags.PREFERRED_COMP_ALGS,
    SignatureSubpacketTags.FEATURES,
    PREFERRED_CIPHER_SUITES,
)

fun build_compact_public_key(
    published_armored: String,
    armored_private_key: String,
    passphrase: CharArray,
): String {
    PgpProvider.install()
    val published = PGPPublicKeyRing(
        PGPUtil.getDecoderStream(published_armored.byteInputStream()),
        BcKeyFingerprintCalculator(),
    )
    val primary = published.publicKey
    val secret = PGPSecretKeyRing(
        PGPUtil.getDecoderStream(armored_private_key.byteInputStream()),
        BcKeyFingerprintCalculator(),
    ).secretKey
    require(secret.publicKey.fingerprint.contentEquals(primary.fingerprint)) { "compact key source mismatch" }

    val source = current_self_certification(primary)
    val private_key = secret.extractPrivateKey(
        BcPBESecretKeyDecryptorBuilder(BcPGPDigestCalculatorProvider()).build(passphrase),
    )
    val generator = PGPSignatureGenerator(
        BcPGPContentSignerBuilder(primary.algorithm, HashAlgorithmTags.SHA512),
        primary,
    )
    generator.init(PGPSignature.POSITIVE_CERTIFICATION, private_key)
    generator.setHashedSubpackets(
        PGPSignatureSubpacketGenerator().apply {
            setSignatureCreationTime(false, source.creationTime)
            source.hashedSubPackets?.toArray().orEmpty()
                .filter { it.type in copied_terms }
                .forEach { addCustomSubpacket(it) }
        }.generate(),
    )

    val bare = without_certifications(primary)
    val compact = PGPPublicKey.addCertification(
        bare,
        COMPACT_KEY_USER_ID,
        generator.generateCertification(COMPACT_KEY_USER_ID, primary),
    )
    val keys = listOf(compact) + published.publicKeys.asSequence().filter { !it.isMasterKey }.toList()

    val out = ByteArrayOutputStream()
    ArmoredOutputStream(out).use { PGPPublicKeyRing(keys).encode(it) }
    return out.toString(Charsets.UTF_8.name())
}

private fun current_self_certification(primary: PGPPublicKey): PGPSignature {
    require(!primary.getSignaturesOfType(PGPSignature.KEY_REVOCATION).hasNext()) { "compact key source is revoked" }
    val certified = primary.userIDs.asSequence().toList().map { user_id ->
        val signatures = primary.getSignaturesForID(user_id)?.asSequence()?.toList().orEmpty()
        user_id to signatures
    }
    val verified = certified.map { (user_id, signatures) ->
        signatures.filter { it.isCertification && certifies(it, user_id, primary) }
    }
    val flagged = verified.indices.filter { index ->
        verified[index].any { it.hashedSubPackets?.isPrimaryUserID == true }
    }
    val primary_users = flagged.ifEmpty { verified.indices.toList() }
    require(
        primary_users.none { index ->
            certified[index].second.any { it.signatureType == PGPSignature.CERTIFICATION_REVOCATION }
        },
    ) { "compact key source is revoked" }
    return requireNotNull(
        primary_users.flatMap { verified[it] }.maxByOrNull { it.creationTime.time },
    ) { "compact key source is unsigned" }
}

private fun certifies(signature: PGPSignature, user_id: String, primary: PGPPublicKey): Boolean =
    runCatching {
        signature.init(BcPGPContentVerifierBuilderProvider(), primary)
        signature.verifyCertification(user_id, primary)
    }.getOrDefault(false)

private fun without_certifications(primary: PGPPublicKey): PGPPublicKey {
    var bare = primary
    primary.userIDs.asSequence().toList().forEach { user_id ->
        bare = PGPPublicKey.removeCertification(bare, user_id) ?: bare
    }
    primary.userAttributes.asSequence().toList().forEach { attribute ->
        bare = PGPPublicKey.removeCertification(bare, attribute) ?: bare
    }
    primary.keySignatures.asSequence().toList().forEach { signature ->
        bare = PGPPublicKey.removeCertification(bare, signature) ?: bare
    }
    return bare
}
