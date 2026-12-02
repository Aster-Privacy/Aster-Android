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

import java.io.ByteArrayInputStream
import org.bouncycastle.bcpg.ArmoredInputStream
import org.bouncycastle.bcpg.SignatureSubpacketTags
import org.bouncycastle.bcpg.sig.KeyFlags
import org.bouncycastle.openpgp.PGPPublicKey
import org.bouncycastle.openpgp.PGPPublicKeyRing
import org.bouncycastle.openpgp.PGPSignature
import org.bouncycastle.openpgp.PGPSignatureList
import org.bouncycastle.openpgp.PGPUtil
import org.bouncycastle.openpgp.jcajce.JcaPGPObjectFactory
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator
import org.bouncycastle.openpgp.operator.bc.BcPGPContentVerifierBuilderProvider

enum class PrekeyBindingResult {
    VERIFIED,
    UNSIGNED_LEGACY,
    UNVERIFIABLE,
    INVALID,
}

data class PrekeyBindingVerdict(
    val result: PrekeyBindingResult,
    val covers_pq_identity: Boolean,
    val signed_at: Long? = null,
)

object PrekeyBindingVerifier {
    private const val signature_header = "-----BEGIN PGP SIGNATURE-----"
    private const val signed_message_header = "-----BEGIN PGP SIGNED MESSAGE-----"
    private const val canonical_prefix_v1 = "aster-ratchet-prekey-v1:"
    private const val canonical_prefix_v2 = "aster-ratchet-prekey-v2:"
    private const val canonical_prefix_v3 = "aster-ratchet-prekey-v3:"
    private const val future_allowance_ms = 24L * 60L * 60L * 1000L

    fun is_pgp_signature(value: String): Boolean = decode_signature_field(value) != null

    fun decode_signature_field(value: String): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith(signed_message_header)) return trimmed
        val decoded = decode_b64(trimmed) ?: return null
        val text = runCatching { String(decoded, Charsets.UTF_8) }.getOrNull() ?: return null
        return if (text.trimStart().startsWith(signed_message_header)) text.trimStart() else null
    }

    fun verify(
        signature_block: String,
        recipient_public_key_armored: String?,
        kem_identity_key_b64: String,
        signed_prekey_b64: String,
        pq_identity_key_b64: String? = null,
    ): PrekeyBindingResult {
        val checked = checked_signed_text(signature_block, recipient_public_key_armored)
        val signed_text = checked.signed_text ?: return checked.result

        val parts = when {
            signed_text.startsWith(canonical_prefix_v2) ->
                signed_text.removePrefix(canonical_prefix_v2).split('.')
                    .takeIf { it.size == 3 }
            signed_text.startsWith(canonical_prefix_v1) ->
                signed_text.removePrefix(canonical_prefix_v1).split('.')
                    .takeIf { it.size == 2 }
            else -> null
        } ?: return PrekeyBindingResult.UNVERIFIABLE

        if (!same_key(parts[0], kem_identity_key_b64)) return PrekeyBindingResult.INVALID
        if (!same_key(parts[1], signed_prekey_b64)) return PrekeyBindingResult.INVALID
        if (parts.size == 3) {
            if (pq_identity_key_b64.isNullOrBlank()) return PrekeyBindingResult.INVALID
            if (!same_key(parts[2], pq_identity_key_b64)) return PrekeyBindingResult.INVALID
        }
        return PrekeyBindingResult.VERIFIED
    }

    fun verify_text(
        signature_block: String,
        public_key_armored: String?,
        expected_text: String,
    ): PrekeyBindingResult {
        val checked = checked_signed_text(signature_block, public_key_armored)
        val signed_text = checked.signed_text ?: return checked.result
        return if (signed_text.replace("\r\n", "\n").trimEnd('\n') == expected_text) {
            PrekeyBindingResult.VERIFIED
        } else {
            PrekeyBindingResult.INVALID
        }
    }

    fun verify_account_binding(
        account_signature: String?,
        recipient_public_key_armored: String?,
        kem_identity_key_b64: String,
        signed_prekey_b64: String,
        pq_identity_key_b64: String?,
        signing_public_key_b64: String?,
        x3dh_max_version: Int?,
    ): PrekeyBindingResult {
        if (account_signature.isNullOrBlank()) return PrekeyBindingResult.UNSIGNED_LEGACY
        val checked = checked_signed_text(account_signature, recipient_public_key_armored)
        val signed_text = checked.signed_text ?: return checked.result
        if (!signed_text.startsWith(canonical_prefix_v3)) return PrekeyBindingResult.INVALID
        val expected = PrekeyBindingSigner.canonical_binding_v3(
            kem_identity_key_b64 = kem_identity_key_b64,
            signed_prekey_b64 = signed_prekey_b64,
            pq_identity_key_b64 = pq_identity_key_b64,
            signing_public_key_b64 = signing_public_key_b64.orEmpty(),
            x3dh_max_version = x3dh_max_version ?: 0,
        )
        return if (signed_text == expected) PrekeyBindingResult.VERIFIED else PrekeyBindingResult.INVALID
    }

    private data class SignedTextCheck(
        val result: PrekeyBindingResult,
        val signed_text: String?,
    )

    private fun checked_signed_text(
        signature_block: String,
        recipient_public_key_armored: String?,
    ): SignedTextCheck {
        val armored = decode_signature_field(signature_block)
            ?: return SignedTextCheck(PrekeyBindingResult.UNSIGNED_LEGACY, null)
        if (recipient_public_key_armored.isNullOrBlank()) {
            return SignedTextCheck(PrekeyBindingResult.UNVERIFIABLE, null)
        }
        val unverifiable = SignedTextCheck(PrekeyBindingResult.UNVERIFIABLE, null)

        val signed_text = runCatching { extract_signed_text(armored) }.getOrNull()
            ?: return unverifiable
        val signature = runCatching { extract_signature(armored) }.getOrNull()
            ?: return unverifiable
        val public_key = runCatching {
            find_verifying_key(recipient_public_key_armored, signature.keyID)
        }.getOrNull() ?: return unverifiable

        val signature_valid = runCatching {
            signature.init(BcPGPContentVerifierBuilderProvider(), public_key)
            signature.update(canonical_text_bytes(signed_text))
            signature.verify()
        }.getOrNull() ?: return unverifiable
        if (!signature_valid) return SignedTextCheck(PrekeyBindingResult.INVALID, null)

        val primary = runCatching { owner_ring(recipient_public_key_armored).publicKey }.getOrNull()
            ?: return unverifiable
        val signed_in_time = runCatching {
            signed_while_valid(signature, public_key, primary, System.currentTimeMillis())
        }.getOrDefault(false)
        if (!signed_in_time) return unverifiable
        return SignedTextCheck(PrekeyBindingResult.VERIFIED, signed_text)
    }

    fun verify_binding(
        signature_block: String,
        recipient_public_key_armored: String?,
        kem_identity_key_b64: String,
        signed_prekey_b64: String,
        pq_identity_key_b64: String? = null,
    ): PrekeyBindingVerdict {
        val result = verify(
            signature_block,
            recipient_public_key_armored,
            kem_identity_key_b64,
            signed_prekey_b64,
            pq_identity_key_b64,
        )
        val covers_pq_identity = result == PrekeyBindingResult.VERIFIED &&
            runCatching { decode_signature_field(signature_block)?.let { extract_signed_text(it) } }
                .getOrNull()
                ?.startsWith(canonical_prefix_v2) == true
        val signed_at = if (result == PrekeyBindingResult.VERIFIED) {
            runCatching {
                decode_signature_field(signature_block)?.let { extract_signature(it)?.creationTime?.time }
            }.getOrNull()?.takeIf { it > 0 }
        } else {
            null
        }
        return PrekeyBindingVerdict(result, covers_pq_identity, signed_at)
    }

    fun owner_fingerprint(armored_public_key: String?): String? {
        if (armored_public_key.isNullOrBlank()) return null
        return runCatching {
            owner_ring(armored_public_key).publicKey.fingerprint.joinToString("") { "%02X".format(it) }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private fun owner_ring(armored_public_key: String): PGPPublicKeyRing =
        PGPPublicKeyRing(
            PGPUtil.getDecoderStream(
                ByteArrayInputStream(armored_public_key.toByteArray(Charsets.UTF_8)),
            ),
            BcKeyFingerprintCalculator(),
        )

    private fun signed_while_valid(
        signature: PGPSignature,
        signing_key: PGPPublicKey,
        primary: PGPPublicKey,
        now_ms: Long,
    ): Boolean {
        val created_ms = signature.creationTime?.time ?: return false
        if (created_ms <= 0L) return false
        if (created_ms > now_ms + future_allowance_ms) return false
        val signature_lifetime_seconds = signature.hashedSubPackets?.signatureExpirationTime ?: 0L
        if (signature_lifetime_seconds > 0L && created_ms + signature_lifetime_seconds * 1000L <= now_ms) {
            return false
        }
        if (!key_valid_at(primary, created_ms)) return false
        return signing_key.keyID == primary.keyID || key_valid_at(signing_key, created_ms)
    }

    private fun key_valid_at(key: PGPPublicKey, at_ms: Long): Boolean {
        val key_created_ms = key.creationTime.time
        if (at_ms < key_created_ms) return false
        val lifetime_seconds = key.validSeconds
        return lifetime_seconds <= 0L || at_ms < key_created_ms + lifetime_seconds * 1000L
    }

    private fun same_key(signed_b64: String, published_b64: String): Boolean {
        if (signed_b64 == published_b64) return true
        val signed = decode_b64(signed_b64) ?: return false
        val published = decode_b64(published_b64) ?: return false
        return signed.isNotEmpty() && signed.contentEquals(published)
    }

    private fun decode_b64(value: String): ByteArray? {
        val compact = value.filterNot { it.isWhitespace() }
        if (compact.isEmpty()) return null
        return runCatching { java.util.Base64.getDecoder().decode(compact) }.getOrNull()
            ?: runCatching { java.util.Base64.getUrlDecoder().decode(compact) }.getOrNull()
    }

    private fun extract_signed_text(armored: String): String? {
        val normalized = armored.replace("\r\n", "\n")
        val header_end = normalized.indexOf("\n\n")
        if (header_end < 0) return null
        val body_start = header_end + 2
        val body_end = normalized.indexOf("\n$signature_header", body_start - 1)
        if (body_end < body_start - 1) return null
        val body = if (body_end < body_start) "" else normalized.substring(body_start, body_end)
        return body.split('\n').joinToString("\n") { line ->
            if (line.startsWith("- ")) line.substring(2) else line
        }
    }

    private fun canonical_text_bytes(text: String): ByteArray =
        text.split('\n')
            .joinToString("\r\n") { it.trimEnd(' ', '\t', '\r') }
            .toByteArray(Charsets.UTF_8)

    private fun extract_signature(armored: String): PGPSignature? {
        val start = armored.indexOf(signature_header)
        if (start < 0) return null
        val block = armored.substring(start)
        val input = ArmoredInputStream(ByteArrayInputStream(block.toByteArray(Charsets.UTF_8)))
        val factory = JcaPGPObjectFactory(input)
        var obj = factory.nextObject()
        while (obj != null) {
            if (obj is PGPSignatureList && !obj.isEmpty) return obj[0]
            obj = factory.nextObject()
        }
        return null
    }

    private fun find_verifying_key(armored_public_key: String, key_id: Long): PGPPublicKey? {
        if (key_id == 0L) return null
        val ring = owner_ring(armored_public_key)
        val primary = ring.publicKey
        if (primary.keyID == key_id) return primary
        val subkey = ring.getPublicKey(key_id) ?: return null
        return subkey.takeIf { is_bound_signing_subkey(it, primary) }
    }

    private fun is_bound_signing_subkey(subkey: PGPPublicKey, primary: PGPPublicKey): Boolean {
        if (has_valid_certification(subkey, primary, PGPSignature.SUBKEY_REVOCATION) { true }) {
            return false
        }
        return has_valid_certification(subkey, primary, PGPSignature.SUBKEY_BINDING) { binding ->
            val hashed = binding.hashedSubPackets
            hashed == null ||
                !hashed.hasSubpacket(SignatureSubpacketTags.KEY_FLAGS) ||
                hashed.keyFlags and KeyFlags.SIGN_DATA != 0
        }
    }

    private fun has_valid_certification(
        subkey: PGPPublicKey,
        primary: PGPPublicKey,
        signature_type: Int,
        accepts: (PGPSignature) -> Boolean,
    ): Boolean {
        val signatures = subkey.getSignaturesOfType(signature_type)
        while (signatures.hasNext()) {
            val candidate = signatures.next()
            if (candidate.keyID != primary.keyID) continue
            val valid = runCatching {
                candidate.init(BcPGPContentVerifierBuilderProvider(), primary)
                candidate.verifyCertification(primary, subkey)
            }.getOrDefault(false)
            if (valid && accepts(candidate)) return true
        }
        return false
    }
}
