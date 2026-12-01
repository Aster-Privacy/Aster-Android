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

import java.io.ByteArrayOutputStream
import java.util.Date
import java.util.Locale
import org.bouncycastle.bcpg.ArmoredOutputStream
import org.bouncycastle.bcpg.HashAlgorithmTags
import org.bouncycastle.bcpg.SignatureSubpacketTags
import org.bouncycastle.bcpg.SymmetricKeyAlgorithmTags
import org.bouncycastle.bcpg.sig.Features
import org.bouncycastle.bcpg.sig.KeyFlags
import org.bouncycastle.openpgp.PGPPrivateKey
import org.bouncycastle.openpgp.PGPPublicKey
import org.bouncycastle.openpgp.PGPSecretKey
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
import org.astermail.android.crypto.PgpKeyValidity

const val IDENTITY_KEY_RENEWAL_MARGIN_MS = 7L * 24 * 60 * 60 * 1000

enum class IdentityKeyState { UNREADABLE, KNOWN_BAD, EXPIRED, PUBLISHABLE }

enum class PublishedKeyHolder { IDENTITY_KEY, PREVIOUS_KEY, NOT_HELD }

enum class IdentityKeyHeal { NONE, REPUBLISH, RENEW, NEW_KEY }

private val user_id_certifications = setOf(
    PGPSignature.DEFAULT_CERTIFICATION,
    PGPSignature.NO_CERTIFICATION,
    PGPSignature.CASUAL_CERTIFICATION,
    PGPSignature.POSITIVE_CERTIFICATION,
)

fun published_key_holder(
    published_fingerprint: String,
    published_has_armor: Boolean,
    identity_fingerprint: String?,
    previous_fingerprints: List<String?>,
): PublishedKeyHolder {
    if (!published_has_armor) return PublishedKeyHolder.IDENTITY_KEY
    if (identity_fingerprint?.equals(published_fingerprint, ignoreCase = true) == true) {
        return PublishedKeyHolder.IDENTITY_KEY
    }
    if (previous_fingerprints.any { it?.equals(published_fingerprint, ignoreCase = true) == true }) {
        return PublishedKeyHolder.PREVIOUS_KEY
    }
    return if (identity_fingerprint == null) PublishedKeyHolder.IDENTITY_KEY else PublishedKeyHolder.NOT_HELD
}

fun decide_identity_key_heal(
    holder: PublishedKeyHolder,
    state: IdentityKeyState,
    sealable_at_rest: Boolean?,
    server_identity_matches_vault: Boolean,
): IdentityKeyHeal {
    val wanted = when (holder) {
        PublishedKeyHolder.IDENTITY_KEY -> sealable_at_rest == false || state == IdentityKeyState.EXPIRED
        PublishedKeyHolder.NOT_HELD -> true
        PublishedKeyHolder.PREVIOUS_KEY -> server_identity_matches_vault
    }
    if (!wanted) return IdentityKeyHeal.NONE
    return when (state) {
        IdentityKeyState.PUBLISHABLE -> IdentityKeyHeal.REPUBLISH
        IdentityKeyState.EXPIRED -> IdentityKeyHeal.RENEW
        IdentityKeyState.KNOWN_BAD ->
            if (holder == PublishedKeyHolder.IDENTITY_KEY) IdentityKeyHeal.NEW_KEY else IdentityKeyHeal.NONE
        IdentityKeyState.UNREADABLE -> IdentityKeyHeal.NONE
    }
}

private fun read_identity_ring(armored: String): PGPSecretKeyRing =
    PGPSecretKeyRing(
        PGPUtil.getDecoderStream(armored.byteInputStream()),
        BcKeyFingerprintCalculator(),
    )

private fun verifies(signature: PGPSignature, signer: PGPPublicKey, check: (PGPSignature) -> Boolean): Boolean =
    runCatching {
        signature.init(BcPGPContentVerifierBuilderProvider(), signer)
        check(signature)
    }.getOrDefault(false)

private fun expiry_from(signature: PGPSignature, created_at_ms: Long): Long? {
    val hashed = signature.hashedSubPackets ?: return null
    if (!hashed.hasSubpacket(SignatureSubpacketTags.KEY_EXPIRE_TIME)) return null
    return PgpKeyValidity.expiry_ms(created_at_ms, hashed.keyExpirationTime)
}

private fun latest_primary_self_signature(primary: PGPPublicKey): PGPSignature? {
    val found = mutableListOf<PGPSignature>()
    primary.userIDs.asSequence().forEach { user_id ->
        primary.getSignaturesForID(user_id)?.asSequence()
            ?.filter { it.keyID == primary.keyID && it.signatureType in user_id_certifications }
            ?.filter { signature -> verifies(signature, primary) { it.verifyCertification(user_id, primary) } }
            ?.forEach { found += it }
    }
    runCatching { primary.getSignaturesOfType(PGPSignature.DIRECT_KEY).asSequence().toList() }
        .getOrDefault(emptyList())
        .filterIsInstance<PGPSignature>()
        .filter { it.keyID == primary.keyID }
        .filter { signature -> verifies(signature, primary) { it.verifyCertification(primary) } }
        .forEach { found += it }
    return found.maxByOrNull { it.creationTime }
}

private fun latest_subkey_binding(primary: PGPPublicKey, subkey: PGPPublicKey): PGPSignature? =
    runCatching { subkey.getSignaturesOfType(PGPSignature.SUBKEY_BINDING).asSequence().toList() }
        .getOrDefault(emptyList())
        .filterIsInstance<PGPSignature>()
        .filter { it.keyID == primary.keyID }
        .filter { signature -> verifies(signature, primary) { it.verifyCertification(primary, subkey) } }
        .maxByOrNull { it.creationTime }

private fun binding_flags(signature: PGPSignature): Int? =
    signature.hashedSubPackets?.takeIf { it.hasSubpacket(SignatureSubpacketTags.KEY_FLAGS) }?.keyFlags

private fun lasts_until(expiry_ms: Long?, horizon_ms: Long): Boolean = expiry_ms == null || expiry_ms > horizon_ms

fun classify_identity_key(armored: String?, now_ms: Long): IdentityKeyState {
    if (armored.isNullOrBlank() || !armored.contains("-----BEGIN PGP PRIVATE KEY")) return IdentityKeyState.UNREADABLE
    val ring = runCatching { read_identity_ring(armored) }.getOrNull() ?: return IdentityKeyState.UNREADABLE
    if (armored_pgp_key_is_non_standard(armored)) return IdentityKeyState.KNOWN_BAD
    val horizon = now_ms + IDENTITY_KEY_RENEWAL_MARGIN_MS
    val primary = ring.publicKey
    if (PgpKeyValidity.key_revoked_at(primary, primary, now_ms)) return IdentityKeyState.EXPIRED
    val primary_signature = latest_primary_self_signature(primary) ?: return IdentityKeyState.UNREADABLE
    val primary_expiry = expiry_from(primary_signature, primary.creationTime.time)
    if (!lasts_until(primary_expiry, horizon)) return IdentityKeyState.EXPIRED
    val encrypts = ring.publicKeys.asSequence()
        .filter { !it.isMasterKey && it.isEncryptionKey }
        .any { subkey ->
            val binding = latest_subkey_binding(primary, subkey) ?: return@any false
            PgpKeyValidity.encrypts_messages(binding_flags(binding)) &&
                !PgpKeyValidity.key_revoked_at(primary, subkey, now_ms) &&
                lasts_until(expiry_from(binding, subkey.creationTime.time), horizon)
        }
    return if (encrypts) IdentityKeyState.PUBLISHABLE else IdentityKeyState.EXPIRED
}

private fun identity_fingerprint(ring: PGPSecretKeyRing): String =
    ring.publicKey.fingerprint.joinToString("") { "%02x".format(Locale.ROOT, it) }

private fun renewed_user_id_signature(
    primary: PGPPublicKey,
    private_key: PGPPrivateKey,
    previous: PGPSignature,
    user_id: String,
    at: Date,
): PGPSignature {
    val old = previous.hashedSubPackets
    val generator = PGPSignatureGenerator(
        BcPGPContentSignerBuilder(primary.algorithm, HashAlgorithmTags.SHA512),
        primary,
    )
    generator.init(PGPSignature.POSITIVE_CERTIFICATION, private_key)
    generator.setHashedSubpackets(
        PGPSignatureSubpacketGenerator().apply {
            setSignatureCreationTime(false, at)
            setKeyFlags(false, binding_flags(previous) ?: (KeyFlags.SIGN_DATA or KeyFlags.CERTIFY_OTHER))
            setKeyExpirationTime(false, 0L)
            setPreferredHashAlgorithms(
                false,
                old?.preferredHashAlgorithms?.takeIf { it.isNotEmpty() } ?: intArrayOf(
                    HashAlgorithmTags.SHA512,
                    HashAlgorithmTags.SHA384,
                    HashAlgorithmTags.SHA256,
                ),
            )
            setPreferredSymmetricAlgorithms(
                false,
                old?.preferredSymmetricAlgorithms?.takeIf { it.isNotEmpty() } ?: intArrayOf(
                    SymmetricKeyAlgorithmTags.AES_256,
                    SymmetricKeyAlgorithmTags.AES_192,
                    SymmetricKeyAlgorithmTags.AES_128,
                ),
            )
            setFeature(false, Features.FEATURE_MODIFICATION_DETECTION)
            if (old?.isPrimaryUserID == true) setPrimaryUserID(false, true)
        }.generate(),
    )
    return generator.generateCertification(user_id, primary)
}

private fun renewed_subkey_binding(
    primary: PGPPublicKey,
    private_key: PGPPrivateKey,
    subkey: PGPPublicKey,
    flags: Int,
    at: Date,
): PGPSignature {
    val generator = PGPSignatureGenerator(
        BcPGPContentSignerBuilder(primary.algorithm, HashAlgorithmTags.SHA512),
        primary,
    )
    generator.init(PGPSignature.SUBKEY_BINDING, private_key)
    generator.setHashedSubpackets(
        PGPSignatureSubpacketGenerator().apply {
            setSignatureCreationTime(false, at)
            setKeyFlags(false, flags)
            setKeyExpirationTime(false, 0L)
        }.generate(),
    )
    return generator.generateCertification(primary, subkey)
}

fun renew_identity_key_in_place(armored_private_key: String, passphrase: CharArray, now_ms: Long): String? = try {
    renew_identity_key(armored_private_key, passphrase, now_ms)
} catch (_: Throwable) {
    null
}

private fun renew_identity_key(armored_private_key: String, passphrase: CharArray, now_ms: Long): String? {
    if (armored_pgp_key_is_non_standard(armored_private_key)) return null
    var ring = read_identity_ring(armored_private_key)
    val original_fingerprint = identity_fingerprint(ring)
    val master = ring.secretKey
    if (!master.isMasterKey) return null
    val private_key = master.extractPrivateKey(
        BcPBESecretKeyDecryptorBuilder(BcPGPDigestCalculatorProvider()).build(passphrase),
    ) ?: return null
    val at = Date(now_ms)

    var primary = master.publicKey
    val user_ids = primary.userIDs.asSequence().toList()
    user_ids.forEach { user_id ->
        val previous = primary.getSignaturesForID(user_id)?.asSequence()
            ?.filter { it.keyID == primary.keyID && it.signatureType in user_id_certifications }
            ?.filter { signature -> verifies(signature, primary) { it.verifyCertification(user_id, primary) } }
            ?.maxByOrNull { it.creationTime }
            ?: return@forEach
        primary = PGPPublicKey.addCertification(
            primary,
            user_id,
            renewed_user_id_signature(primary, private_key, previous, user_id, at),
        )
    }
    ring = PGPSecretKeyRing.insertSecretKey(ring, PGPSecretKey.replacePublicKey(master, primary))

    ring.secretKeys.asSequence().toList()
        .filter { !it.isMasterKey && it.publicKey.isEncryptionKey }
        .forEach { secret_subkey ->
            val subkey = secret_subkey.publicKey
            val binding = latest_subkey_binding(primary, subkey) ?: return@forEach
            val flags = binding_flags(binding) ?: (KeyFlags.ENCRYPT_COMMS or KeyFlags.ENCRYPT_STORAGE)
            if (!PgpKeyValidity.encrypts_messages(flags)) return@forEach
            if (flags and KeyFlags.SIGN_DATA != 0) return@forEach
            val renewed = PGPPublicKey.addCertification(
                subkey,
                renewed_subkey_binding(primary, private_key, subkey, flags, at),
            )
            ring = PGPSecretKeyRing.insertSecretKey(ring, PGPSecretKey.replacePublicKey(secret_subkey, renewed))
        }

    if (identity_fingerprint(ring) != original_fingerprint) return null
    val out = ByteArrayOutputStream()
    ArmoredOutputStream(out).use { ring.encode(it) }
    val renewed = out.toString(Charsets.UTF_8.name())
    if (classify_identity_key(renewed, now_ms) != IdentityKeyState.PUBLISHABLE) return null
    return renewed
}

fun prepend_renewed_identity_key(vault: org.json.JSONObject, renewed_identity_key: String) {
    val old_identity_key = vault_identity_key(vault)
    if (old_identity_key.isEmpty() || old_identity_key == renewed_identity_key) return
    val legacy = listOf(old_identity_key) +
        json_strings(vault.optJSONArray("legacy_identity_keys")).filter { it != old_identity_key }
    vault.put("legacy_identity_keys", org.json.JSONArray(legacy.distinct().take(MAX_LEGACY_IDENTITY_KEYS)))
    vault.put("identity_key", renewed_identity_key)
}

fun prepend_new_identity_key(vault: org.json.JSONObject, new_identity_key: String) {
    val previous = listOf(new_identity_key) +
        json_strings(vault.optJSONArray("previous_keys")).filter { it != new_identity_key }
    vault.put("previous_keys", org.json.JSONArray(previous.distinct().take(MAX_PREVIOUS_IDENTITY_KEYS)))
}
