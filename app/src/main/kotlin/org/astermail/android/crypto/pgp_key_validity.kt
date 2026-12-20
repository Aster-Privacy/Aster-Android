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

import org.bouncycastle.bcpg.HashAlgorithmTags
import org.bouncycastle.bcpg.SignatureSubpacketTags
import org.bouncycastle.bcpg.sig.KeyFlags
import org.bouncycastle.openpgp.PGPPublicKey
import org.bouncycastle.openpgp.PGPPublicKeyRing
import org.bouncycastle.openpgp.PGPSignature
import org.bouncycastle.openpgp.operator.bc.BcPGPContentVerifierBuilderProvider

data class PgpRevocation(val reason: Int?, val created_at_ms: Long)

object PgpKeyValidity {
    private const val reason_superseded = 1
    private const val reason_retired = 3

    fun is_soft_revocation(reason: Int?): Boolean = reason == reason_superseded || reason == reason_retired

    fun revoked_at(revocations: List<PgpRevocation>, at_ms: Long): Boolean =
        revocations.any { revocation ->
            !is_soft_revocation(revocation.reason) || at_ms > revocation.created_at_ms
        }

    fun verified_revocations(primary: PGPPublicKey, key: PGPPublicKey): List<PgpRevocation> {
        val type = if (key.isMasterKey) PGPSignature.KEY_REVOCATION else PGPSignature.SUBKEY_REVOCATION
        val found = mutableListOf<PgpRevocation>()
        val signatures = runCatching { key.getSignaturesOfType(type) }.getOrNull() ?: return found
        while (signatures.hasNext()) {
            val signature = signatures.next() as? PGPSignature ?: continue
            if (signature.keyID != primary.keyID) continue
            val verified = runCatching {
                signature.init(BcPGPContentVerifierBuilderProvider(), primary)
                if (key.isMasterKey) signature.verifyCertification(primary) else signature.verifyCertification(primary, key)
            }.getOrDefault(false)
            if (!verified) continue
            val reason = runCatching { signature.hashedSubPackets?.revocationReason?.revocationReason?.toInt() }.getOrNull()
            found += PgpRevocation(reason, signature.creationTime.time)
        }
        return found
    }

    fun key_revoked_at(primary: PGPPublicKey, key: PGPPublicKey, at_ms: Long): Boolean {
        val revocations = verified_revocations(primary, primary) +
            if (key.isMasterKey) emptyList() else verified_revocations(primary, key)
        return revoked_at(revocations, at_ms)
    }

    private fun carries_back_signature(
        binding: PGPSignature,
        primary: PGPPublicKey,
        subkey: PGPPublicKey,
        require_strong_hash: Boolean = false,
    ): Boolean =
        listOfNotNull(binding.hashedSubPackets, binding.unhashedSubPackets)
            .asSequence()
            .flatMap { packets ->
                runCatching { packets.embeddedSignatures.toList() }.getOrDefault(emptyList()).asSequence()
            }
            .filter { it.signatureType == PGPSignature.PRIMARYKEY_BINDING && it.hashAlgorithm !in rejected_hash_algorithms }
            .filter { !require_strong_hash || strong_hash(it.hashAlgorithm) }
            .any { embedded ->
                runCatching {
                    embedded.init(
                        BcPGPContentVerifierBuilderProvider(),
                        subkey,
                    )
                    embedded.verifyCertification(primary, subkey)
                }.getOrDefault(false)
            }

    fun strong_hash(algorithm: Int): Boolean = when (algorithm) {
        HashAlgorithmTags.SHA256, HashAlgorithmTags.SHA384, HashAlgorithmTags.SHA512,
        HashAlgorithmTags.SHA3_256, HashAlgorithmTags.SHA3_512 -> true
        else -> false
    }

    fun prekey_signer_usable(primary: PGPPublicKey, key: PGPPublicKey, at_ms: Long): Boolean {
        if (!signing_key_usable(primary, key, at_ms)) return false
        val owner = newest_at(verified_self_certifications(primary), primary, at_ms) ?: return false
        if (!strong_hash(owner.hashAlgorithm) || signature_expired(owner, at_ms)) return false
        if (key.isMasterKey) return true
        val bindings = verified_subkey_signatures(primary, key, PGPSignature.SUBKEY_BINDING)
        val latest = newest_at(bindings, key, at_ms) ?: return false
        val flags = flags_of(latest) ?: return false
        return flags and KeyFlags.SIGN_DATA != 0 && strong_hash(latest.hashAlgorithm) &&
            !signature_expired(latest, at_ms) && carries_back_signature(latest, primary, key, require_strong_hash = true)
    }

    fun signs_data(primary: PGPPublicKey, key: PGPPublicKey, at_ms: Long = System.currentTimeMillis()): Boolean {
        if (key.isMasterKey) {
            val flagged = verified_self_certifications(primary).filter { flags_of(it) != null }
            return allows_signing(newest_at(flagged, primary, at_ms)?.let(::flags_of))
        }
        val bindings = in_window(verified_subkey_signatures(primary, key, PGPSignature.SUBKEY_BINDING), key, at_ms)
        val latest = bindings.maxByOrNull { it.creationTime.time } ?: return false
        if (!allows_signing(flags_of(latest))) return false
        return carries_back_signature(latest, primary, key)
    }

    fun verified_valid_seconds(primary: PGPPublicKey, key: PGPPublicKey, at_ms: Long): Long {
        val newest = if (key.isMasterKey) {
            newest_at(verified_self_certifications(primary), primary, at_ms)
        } else {
            newest_at(verified_subkey_signatures(primary, key, PGPSignature.SUBKEY_BINDING), key, at_ms)
        }
        return newest?.hashedSubPackets?.keyExpirationTime ?: 0L
    }

    fun signing_key_usable(primary: PGPPublicKey, key: PGPPublicKey, at_ms: Long): Boolean {
        if (!primary_usable(primary, at_ms)) return false
        if (!key.isMasterKey && key_revoked_at(primary, key, at_ms)) return false
        val valid = usable_at(
            created_at_ms = key.creationTime.time,
            valid_seconds = verified_valid_seconds(primary, key, at_ms),
            revoked = false,
            primary_valid_until_ms = null,
            at_ms = at_ms,
        )
        return valid && signs_data(primary, key, at_ms)
    }

    private fun allows_signing(flags: Int?): Boolean = flags == null || flags and KeyFlags.SIGN_DATA != 0

    private fun flags_of(signature: PGPSignature): Int? =
        signature.hashedSubPackets?.takeIf { it.hasSubpacket(SignatureSubpacketTags.KEY_FLAGS) }?.keyFlags

    fun encrypts_messages(flags: Int?): Boolean =
        flags == null || flags and (KeyFlags.ENCRYPT_COMMS or KeyFlags.ENCRYPT_STORAGE) != 0

    private val encryption_flags = KeyFlags.ENCRYPT_COMMS or KeyFlags.ENCRYPT_STORAGE

    private val rejected_hash_algorithms = setOf(HashAlgorithmTags.MD5, HashAlgorithmTags.RIPEMD160)

    private fun verifies(signature: PGPSignature, signer: PGPPublicKey, check: (PGPSignature) -> Boolean): Boolean =
        signature.hashAlgorithm !in rejected_hash_algorithms && runCatching {
            signature.init(BcPGPContentVerifierBuilderProvider(), signer)
            check(signature)
        }.getOrDefault(false)

    private fun verified_subkey_signatures(primary: PGPPublicKey, subkey: PGPPublicKey, type: Int): List<PGPSignature> =
        runCatching { subkey.getSignaturesOfType(type).asSequence().filterIsInstance<PGPSignature>().toList() }
            .getOrDefault(emptyList())
            .filter { signature -> verifies(signature, primary) { it.verifyCertification(primary, subkey) } }

    private fun verified_self_certifications(primary: PGPPublicKey): List<PGPSignature> {
        val user_ids = runCatching { primary.userIDs.asSequence().toList() }.getOrDefault(emptyList())
        val by_user_id = user_ids.flatMap { user_id ->
            runCatching { primary.getSignaturesForID(user_id)?.asSequence()?.filterIsInstance<PGPSignature>()?.toList() }
                .getOrNull()
                .orEmpty()
                .filter { it.isCertification }
                .filter { signature -> verifies(signature, primary) { it.verifyCertification(user_id, primary) } }
        }
        val direct = runCatching {
            primary.getSignaturesOfType(PGPSignature.DIRECT_KEY).asSequence().filterIsInstance<PGPSignature>().toList()
        }.getOrDefault(emptyList())
            .filter { signature -> verifies(signature, primary) { it.verifyCertification(primary) } }
        return by_user_id + direct
    }

    private fun in_window(signatures: List<PGPSignature>, key: PGPPublicKey, at_ms: Long): List<PGPSignature> =
        signatures.filter { it.creationTime.time >= key.creationTime.time && it.creationTime.time <= at_ms }

    private fun newest_at(signatures: List<PGPSignature>, key: PGPPublicKey, at_ms: Long): PGPSignature? =
        in_window(signatures, key, at_ms).maxByOrNull { it.creationTime.time }

    private fun signature_expired(signature: PGPSignature, at_ms: Long): Boolean {
        val seconds = signature.hashedSubPackets?.signatureExpirationTime ?: 0L
        return seconds > 0L && signature.creationTime.time + seconds * 1000L <= at_ms
    }

    private fun key_expired(key: PGPPublicKey, signature: PGPSignature, at_ms: Long): Boolean {
        val expires_at = expiry_ms(key.creationTime.time, signature.hashedSubPackets?.keyExpirationTime ?: 0L)
        return expires_at != null && expires_at <= at_ms
    }

    fun primary_usable(primary: PGPPublicKey, at_ms: Long): Boolean {
        if (revoked_at(verified_revocations(primary, primary), at_ms)) return false
        val newest = newest_at(verified_self_certifications(primary), primary, at_ms) ?: return false
        return !key_expired(primary, newest, at_ms)
    }

    fun primary_encrypts(primary: PGPPublicKey, at_ms: Long): Boolean {
        if (!primary.isEncryptionKey) return false
        return encrypts_messages(newest_at(verified_self_certifications(primary), primary, at_ms)?.let(::flags_of))
    }

    fun bound_encryption_subkeys(ring: PGPPublicKeyRing, at_ms: Long): List<PGPPublicKey> {
        val primary = ring.publicKey
        return ring.publicKeys.asSequence()
            .filter { !it.isMasterKey && it.isEncryptionKey }
            .filter { subkey ->
                if (verified_subkey_signatures(primary, subkey, PGPSignature.SUBKEY_REVOCATION).isNotEmpty()) {
                    return@filter false
                }
                val newest = newest_at(
                    verified_subkey_signatures(primary, subkey, PGPSignature.SUBKEY_BINDING),
                    subkey,
                    at_ms,
                ) ?: return@filter false
                val flags = flags_of(newest) ?: return@filter false
                flags and encryption_flags != 0 &&
                    !signature_expired(newest, at_ms) &&
                    !key_expired(subkey, newest, at_ms)
            }
            .toList()
    }

    fun expiry_ms(created_at_ms: Long, valid_seconds: Long): Long? {
        if (valid_seconds <= 0L) return null
        return created_at_ms + valid_seconds * 1000L
    }

    fun usable_at(
        created_at_ms: Long,
        valid_seconds: Long,
        revoked: Boolean,
        primary_valid_until_ms: Long?,
        at_ms: Long,
    ): Boolean {
        if (revoked) return false
        if (at_ms < created_at_ms) return false
        val expires_at = expiry_ms(created_at_ms, valid_seconds)
        if (expires_at != null && at_ms >= expires_at) return false
        if (primary_valid_until_ms != null && at_ms >= primary_valid_until_ms) return false
        return true
    }
}
