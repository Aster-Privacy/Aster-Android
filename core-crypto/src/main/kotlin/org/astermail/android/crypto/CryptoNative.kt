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

import android.util.Base64
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.MessageDigest
import java.security.SecureRandom

data class IdentityKeypair(val public_key: ByteArray, val private_key: ByteArray)

object CryptoNative {
    private const val derived_key_bits = 256
    private const val gcm_nonce_bytes = 12
    private const val vault_salt_bytes = 16
    private const val vault_iterations = VaultKdf.DEFAULT_ITERATIONS

    private val secure_random = SecureRandom()

    fun derive_password_hash(
        password: ByteArray,
        salt: ByteArray,
        iterations: Int,
    ): ByteArray = pbkdf2(password, salt, iterations)

    fun derive_pbkdf2_hash(
        password: ByteArray,
        salt: ByteArray,
        iterations: Int,
    ): ByteArray = pbkdf2(password, salt, iterations)

    fun generate_identity_keypair(): ByteArray {
        val keypair = generate_identity_keypair_struct()
        return keypair.public_key + keypair.private_key
    }

    fun sign_with_identity(private_key: ByteArray, message: ByteArray): ByteArray {
        val params = Ed25519PrivateKeyParameters(private_key, 0)
        val signer = Ed25519Signer()
        signer.init(true, params)
        signer.update(message, 0, message.size)
        return signer.generateSignature()
    }

    fun verify_with_identity(public_key: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        val params = Ed25519PublicKeyParameters(public_key, 0)
        val verifier = Ed25519Signer()
        verifier.init(false, params)
        verifier.update(message, 0, message.size)
        return verifier.verifySignature(signature)
    }

    data class VaultEnvelope(val encrypted_vault: ByteArray, val vault_nonce: ByteArray, val bound: Boolean = false)

    fun encrypt_vault_with_password(
        plaintext: ByteArray,
        password: ByteArray,
        iterations: Int = vault_iterations,
        bound: Boolean = false,
    ): VaultEnvelope {
        val salt = ByteArray(vault_salt_bytes)
        secure_random.nextBytes(salt)
        val nonce = ByteArray(gcm_nonce_bytes)
        secure_random.nextBytes(nonce)
        val key_bytes = pbkdf2(password, salt, VaultKdf.require_allowed(iterations))
        val sealed_bound = bound || VaultOpenFloor.plaintext_retires_unbound(plaintext)
        val ciphertext = try {
            AesGcm.encrypt(key_bytes, nonce, plaintext, if (sealed_bound) vault_aad else null)
        } finally {
            key_bytes.fill(0)
        }
        return VaultEnvelope(encrypted_vault = salt + ciphertext, vault_nonce = nonce, bound = sealed_bound)
    }

    class OpenedVault(val plaintext: ByteArray, val bound: Boolean)

    fun decrypt_vault_with_password(
        encrypted_vault: ByteArray,
        vault_nonce: ByteArray,
        password: ByteArray,
        iterations: Int = vault_iterations,
        allow_unbound: Boolean? = null,
    ): ByteArray = open_vault_with_password(encrypted_vault, vault_nonce, password, iterations, allow_unbound).plaintext

    fun open_vault_with_password(
        encrypted_vault: ByteArray,
        vault_nonce: ByteArray,
        password: ByteArray,
        iterations: Int = vault_iterations,
        allow_unbound: Boolean? = null,
    ): OpenedVault {
        require(encrypted_vault.size > vault_salt_bytes) { "encrypted_vault too short" }
        require(vault_nonce.size == gcm_nonce_bytes) { "vault_nonce must be $gcm_nonce_bytes bytes" }
        val salt = encrypted_vault.copyOfRange(0, vault_salt_bytes)
        val ciphertext = encrypted_vault.copyOfRange(vault_salt_bytes, encrypted_vault.size)
        VaultSaltLoginCheck.require_usable_vault_salt(salt)
        val key_bytes = pbkdf2(password, salt, VaultKdf.require_allowed(iterations))
        try {
            return try {
                OpenedVault(AesGcm.decrypt(key_bytes, vault_nonce, ciphertext, vault_aad), bound = true)
            } catch (bound_failure: javax.crypto.AEADBadTagException) {
                val unbound = try {
                    AesGcm.decrypt(key_bytes, vault_nonce, ciphertext)
                } catch (_: javax.crypto.AEADBadTagException) {
                    throw bound_failure
                }
                if (!(allow_unbound ?: VaultBindingFloor.allow_unbound(encrypted_vault))) {
                    unbound.fill(0)
                    throw UnboundVaultBelowBindingFloorException()
                }
                OpenedVault(unbound, bound = false)
            }
        } finally {
            key_bytes.fill(0)
        }
    }

    private val vault_aad = "aster-vault-v1".toByteArray(Charsets.UTF_8)

    class UnwrappedVault(val plaintext: ByteArray, val iterations: Int, val bound: Boolean = false)

    fun unwrap_vault(
        encrypted_vault: ByteArray,
        vault_nonce: ByteArray,
        password: ByteArray,
        reported_iterations: Int?,
        allow_unbound: Boolean? = null,
        own_vault: Boolean = true,
        recovered_write_count: Long? = null,
    ): UnwrappedVault {
        val binding_account = VaultBindingFloor.current_account()
        val open_account = VaultOpenFloor.current_account()
        val first = if (reported_iterations == VaultKdf.LEVEL2_ITERATIONS) {
            VaultKdf.LEVEL2_ITERATIONS
        } else {
            VaultKdf.DEFAULT_ITERATIONS
        }
        val second = if (first == VaultKdf.LEVEL2_ITERATIONS) VaultKdf.DEFAULT_ITERATIONS else VaultKdf.LEVEL2_ITERATIONS
        val refuse_unbound = own_vault && VaultOpenFloor.refuses_unbound(recovered_write_count)
        val admit_unbound = allow_unbound
        val unwrapped = try {
            open_at(encrypted_vault, vault_nonce, password, first, reported_iterations, admit_unbound, own_vault, refuse_unbound, recovered_write_count)
        } catch (refused: VaultOpenRefusedException) {
            throw refused
        } catch (primary: Exception) {
            try {
                open_at(encrypted_vault, vault_nonce, password, second, reported_iterations, admit_unbound, own_vault, refuse_unbound, recovered_write_count)
            } catch (refused: VaultOpenRefusedException) {
                throw refused
            } catch (_: Exception) {
                throw primary
            }
        }
        if (binding_account != null) VaultBindingFloor.note_opened(unwrapped.bound, binding_account)
        if (own_vault && open_account != null) {
            VaultOpenFloor.note_opened(
                unwrapped.iterations,
                unwrapped.plaintext,
                recovered_write_count,
                unwrapped.bound,
                open_account,
            )
        }
        return unwrapped
    }

    fun unwrap_vault_after_password_sign_in(
        encrypted_vault: ByteArray,
        vault_nonce: ByteArray,
        password: ByteArray,
        reported_iterations: Int?,
        recovered_write_count: Long? = null,
    ): UnwrappedVault {
        val opened = try {
            unwrap_vault(encrypted_vault, vault_nonce, password, reported_iterations, recovered_write_count = recovered_write_count)
        } catch (refused: VaultOpenRefusedException) {
            throw refused
        } catch (bound_failure: Exception) {
            try {
                unwrap_vault(
                    encrypted_vault,
                    vault_nonce,
                    password,
                    reported_iterations,
                    allow_unbound = true,
                    recovered_write_count = recovered_write_count,
                )
            } catch (refused: VaultOpenRefusedException) {
                throw refused
            } catch (_: Exception) {
                throw bound_failure
            }
        }
        if (!opened.bound) VaultBindingFloor.admit_after_password_sign_in(encrypted_vault)
        return opened
    }

    private fun open_at(
        encrypted_vault: ByteArray,
        vault_nonce: ByteArray,
        password: ByteArray,
        iterations: Int,
        reported_iterations: Int?,
        allow_unbound: Boolean?,
        own_vault: Boolean,
        refuse_unbound: Boolean,
        recovered_write_count: Long?,
    ): UnwrappedVault {
        val opened = open_vault_with_password(
            encrypted_vault,
            vault_nonce,
            password,
            iterations,
            if (refuse_unbound) true else allow_unbound,
        )
        if (refuse_unbound && !opened.bound) {
            opened.plaintext.fill(0)
            throw UnboundVaultRefusedException()
        }
        if (own_vault && VaultOpenFloor.refuses_iterations(iterations, reported_iterations, recovered_write_count)) {
            opened.plaintext.fill(0)
            throw VaultKdfBelowFloorException()
        }
        return UnwrappedVault(opened.plaintext, iterations, opened.bound)
    }

    private const val storage_key_info = "aster-storage-encryption-key-v1"
    private const val storage_salt_prefix = "aster-hkdf-salt-v1:"
    private const val storage_key_bytes = 32

    fun derive_storage_key(passphrase: ByteArray): ByteArray {
        val prefix = storage_salt_prefix.toByteArray(Charsets.UTF_8)
        val combined = ByteArray(prefix.size + passphrase.size)
        System.arraycopy(prefix, 0, combined, 0, prefix.size)
        System.arraycopy(passphrase, 0, combined, prefix.size, passphrase.size)
        val salt = MessageDigest.getInstance("SHA-256").digest(combined)
        combined.fill(0)
        val out = ByteArray(storage_key_bytes)
        val hkdf = HKDFBytesGenerator(SHA256Digest())
        hkdf.init(HKDFParameters(passphrase, salt, storage_key_info.toByteArray(Charsets.UTF_8)))
        hkdf.generateBytes(out, 0, storage_key_bytes)
        salt.fill(0)
        return out
    }

    const val legacy_storage_kdf_version = 1
    const val stretched_storage_kdf_version = 2
    private const val stretched_storage_key_info = "aster-storage-encryption-key-v2"
    private const val stretched_storage_stretch_salt = "aster-storage-stretch-salt-v2"
    private const val stretched_storage_expansion_salt = "aster-storage-expansion-salt-v2"
    private const val stretched_storage_iterations = 600000

    fun derive_stretched_storage_key(passphrase: ByteArray): ByteArray {
        val generator = PKCS5S2ParametersGenerator(SHA256Digest())
        generator.init(
            passphrase,
            stretched_storage_stretch_salt.toByteArray(Charsets.UTF_8),
            stretched_storage_iterations,
        )
        val stretched = (generator.generateDerivedParameters(storage_key_bytes * 8) as KeyParameter).key
        try {
            val out = ByteArray(storage_key_bytes)
            val hkdf = HKDFBytesGenerator(SHA256Digest())
            hkdf.init(
                HKDFParameters(
                    stretched,
                    stretched_storage_expansion_salt.toByteArray(Charsets.UTF_8),
                    stretched_storage_key_info.toByteArray(Charsets.UTF_8),
                ),
            )
            hkdf.generateBytes(out, 0, storage_key_bytes)
            return out
        } finally {
            stretched.fill(0)
        }
    }

    fun derive_storage_key_for_version(passphrase: ByteArray, kdf_version: Int): ByteArray =
        if (kdf_version == stretched_storage_kdf_version) {
            derive_stretched_storage_key(passphrase)
        } else {
            derive_storage_key(passphrase)
        }

    data class EncryptedField(val ciphertext: ByteArray, val nonce: ByteArray)

    fun random_field_nonce(): ByteArray {
        val nonce = ByteArray(gcm_nonce_bytes)
        secure_random.nextBytes(nonce)
        return nonce
    }

    fun require_field_inputs(storage_key: ByteArray, nonce: ByteArray) {
        require(storage_key.size == storage_key_bytes) { "storage_key must be $storage_key_bytes bytes" }
        require(nonce.size == gcm_nonce_bytes) { "nonce must be $gcm_nonce_bytes bytes" }
    }

    fun encrypt_field(plaintext: ByteArray, storage_key: ByteArray): EncryptedField {
        require(storage_key.size == storage_key_bytes) { "storage_key must be $storage_key_bytes bytes" }
        val nonce = random_field_nonce()
        return EncryptedField(
            ciphertext = AesGcm.encrypt(storage_key, nonce, plaintext),
            nonce = nonce,
        )
    }

    fun decrypt_field(ciphertext: ByteArray, nonce: ByteArray, storage_key: ByteArray): ByteArray {
        require(storage_key.size == storage_key_bytes) { "storage_key must be $storage_key_bytes bytes" }
        require(nonce.size == gcm_nonce_bytes) { "nonce must be $gcm_nonce_bytes bytes" }
        return AesGcm.decrypt(storage_key, nonce, ciphertext)
    }

    fun generate_recovery_bytes(): ByteArray {
        val out = ByteArray(32)
        secure_random.nextBytes(out)
        return out
    }

    fun hash_email(email: String): String =
        sha256_base64(normalize_address_ignoring_dots(email))

    fun hash_email_keeping_dots(email: String): String =
        sha256_base64(email.lowercase().trim())

    private fun sha256_base64(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(digest, Base64.NO_WRAP)
    }

    fun generate_identity_keypair_struct(): IdentityKeypair {
        val seed = ByteArray(32)
        secure_random.nextBytes(seed)
        val private_params = Ed25519PrivateKeyParameters(seed, 0)
        val public_params = private_params.generatePublicKey()
        val priv = private_params.encoded
        val pub = public_params.encoded
        seed.fill(0)
        return IdentityKeypair(pub, priv)
    }

    fun derive_identity_public_key(private_key: ByteArray): ByteArray {
        val params = Ed25519PrivateKeyParameters(private_key, 0)
        return params.generatePublicKey().encoded
    }

    fun fingerprint_hex(public_key: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(public_key)
        val hex = StringBuilder(digest.size * 3)
        for (i in digest.indices) {
            if (i > 0 && i % 2 == 0) hex.append(' ')
            val b = digest[i].toInt() and 0xff
            val hi = b ushr 4
            val lo = b and 0x0f
            hex.append(if (hi < 10) ('0' + hi) else ('A' + (hi - 10)))
            hex.append(if (lo < 10) ('0' + lo) else ('A' + (lo - 10)))
        }
        return hex.toString()
    }

    private fun pbkdf2(password: ByteArray, salt: ByteArray, iterations: Int): ByteArray {
        return PasswordKdf.derive_aes_key(password, salt, iterations, derived_key_bits)
    }
}

fun zeroize(vararg arrays: ByteArray) {
    for (a in arrays) a.fill(0)
}
