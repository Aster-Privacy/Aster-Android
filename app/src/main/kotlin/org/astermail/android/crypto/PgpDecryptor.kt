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

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.openpgp.PGPEncryptedDataList
import org.bouncycastle.openpgp.PGPLiteralData
import org.bouncycastle.openpgp.PGPObjectFactory
import org.bouncycastle.openpgp.PGPCompressedData
import org.bouncycastle.openpgp.PGPOnePassSignature
import org.bouncycastle.openpgp.PGPOnePassSignatureList
import org.bouncycastle.openpgp.PGPPrivateKey
import org.bouncycastle.openpgp.PGPPublicKeyEncryptedData
import org.bouncycastle.openpgp.PGPPublicKeyRing
import org.bouncycastle.openpgp.PGPPublicKeyRingCollection
import org.bouncycastle.openpgp.PGPSecretKeyRingCollection
import org.bouncycastle.openpgp.PGPSignatureList
import org.bouncycastle.openpgp.PGPUtil
import org.bouncycastle.openpgp.operator.jcajce.JcaKeyFingerprintCalculator
import org.bouncycastle.openpgp.operator.jcajce.JcePBESecretKeyDecryptorBuilder
import org.bouncycastle.openpgp.operator.jcajce.JcePublicKeyDataDecryptorFactoryBuilder

enum class PgpSignatureStatus {
    NONE,
    UNVERIFIED,
    VALID,
    INVALID,
}

data class PgpDecryptionResult(
    val plaintext: String?,
    val signature: PgpSignatureStatus,
    val plaintext_bytes: ByteArray? = null,
)

object PgpDecryptor {

    init {
        java.security.Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
        java.security.Security.addProvider(BouncyCastleProvider())
    }

    fun decrypt(
        armored_ciphertext: String,
        armored_private_key: String,
        passphrase: CharArray,
    ): String? = decrypt_with_status(armored_ciphertext, armored_private_key, passphrase, null).plaintext

    fun decrypt_with_status(
        armored_ciphertext: String,
        armored_private_key: String,
        passphrase: CharArray,
        sender_public_key_armored: String?,
    ): PgpDecryptionResult {
        val verifier = sender_public_key_armored
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { load_public_keys(it) }.getOrNull() }
        return decrypt_with_verifier(armored_ciphertext, armored_private_key, passphrase, verifier)
    }

    fun decrypt_signed_by_own_keys(
        armored_ciphertext: String,
        armored_private_keys: List<String>,
        passphrase: CharArray,
    ): String? {
        val unique = armored_private_keys.filter { it.isNotBlank() }.distinct()
        val verifier = own_public_keys(unique) ?: return null
        for (key in unique) {
            val result = runCatching {
                decrypt_with_verifier(armored_ciphertext, key, passphrase, verifier)
            }.getOrNull() ?: continue
            if (result.plaintext == null) continue
            return if (result.signature == PgpSignatureStatus.VALID) result.plaintext else null
        }
        return null
    }

    fun decrypt_with_own_keys_status(
        armored_ciphertext: String,
        armored_private_keys: List<String>,
        passphrase: CharArray,
    ): PgpDecryptionResult? {
        val unique = armored_private_keys.filter { it.isNotBlank() }.distinct()
        val verifier = own_public_keys(unique)
        for (key in unique) {
            val result = runCatching {
                decrypt_with_verifier(armored_ciphertext, key, passphrase, verifier)
            }.getOrNull() ?: continue
            if (result.plaintext != null) return result
        }
        return null
    }

    fun decrypt_with_own_keys_verified_by(
        armored_ciphertext: String,
        armored_private_keys: List<String>,
        passphrase: CharArray,
        verification_public_keys: List<String>,
        trust_own_keys: Boolean,
    ): PgpDecryptionResult? {
        val unique = armored_private_keys.filter { it.isNotBlank() }.distinct()
        val rings = buildList<PGPPublicKeyRing> {
            verification_public_keys.filter { it.isNotBlank() }.forEach { armored ->
                runCatching { load_public_keys(armored).keyRings.asSequence().toList() }
                    .getOrNull()?.let { addAll(it) }
            }
            if (trust_own_keys) {
                own_public_keys(unique)?.keyRings?.asSequence()?.toList()?.let { addAll(it) }
            }
        }
        val verifier = rings.takeIf { it.isNotEmpty() }
            ?.associateBy { it.publicKey.keyID }
            ?.let { runCatching { PGPPublicKeyRingCollection(it.values.toList()) }.getOrNull() }
        for (key in unique) {
            val result = runCatching {
                decrypt_with_verifier(armored_ciphertext, key, passphrase, verifier)
            }.getOrNull() ?: continue
            if (result.plaintext != null) return result
        }
        return null
    }

    private const val SECRET_RING_CACHE_MAX = 48
    private const val PRIVATE_KEY_CACHE_MAX = 64
    private const val FAILED_UNLOCK_CACHE_MAX = 64
    private const val OWN_PUBLIC_CACHE_MAX = 4

    private class LruCache<V>(private val max_entries: Int) :
        LinkedHashMap<String, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>?): Boolean =
            size > max_entries
    }

    private val cache_lock = Any()
    private val secret_ring_cache = LruCache<PGPSecretKeyRingCollection>(SECRET_RING_CACHE_MAX)
    private val private_key_cache = LruCache<PGPPrivateKey>(PRIVATE_KEY_CACHE_MAX)
    private val failed_unlocks = LruCache<Boolean>(FAILED_UNLOCK_CACHE_MAX)
    private val own_public_cache = LruCache<PGPPublicKeyRingCollection>(OWN_PUBLIC_CACHE_MAX)

    fun clear_caches() {
        synchronized(cache_lock) {
            secret_ring_cache.clear()
            private_key_cache.clear()
            failed_unlocks.clear()
            own_public_cache.clear()
        }
    }

    private fun digest_hex(vararg parts: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        for (part in parts) {
            digest.update(part)
            digest.update(0.toByte())
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun key_digest(armored: String): String = digest_hex(armored.toByteArray(Charsets.UTF_8))

    private fun passphrase_digest(key_hash: String, passphrase: CharArray): String {
        val encoded = Charsets.UTF_8.encode(java.nio.CharBuffer.wrap(passphrase))
        val bytes = ByteArray(encoded.remaining())
        encoded.get(bytes)
        return try {
            digest_hex(key_hash.toByteArray(Charsets.UTF_8), bytes)
        } finally {
            bytes.fill(0)
            if (encoded.hasArray()) encoded.array().fill(0)
        }
    }

    private fun secret_rings(armored: String, key_hash: String): PGPSecretKeyRingCollection {
        synchronized(cache_lock) { secret_ring_cache[key_hash] }?.let { return it }
        val parsed = PGPSecretKeyRingCollection(
            PGPUtil.getDecoderStream(ByteArrayInputStream(armored.toByteArray(Charsets.UTF_8))),
            JcaKeyFingerprintCalculator(),
        )
        synchronized(cache_lock) { secret_ring_cache[key_hash] = parsed }
        return parsed
    }

    private fun unlocked_private_key(
        key_rings: PGPSecretKeyRingCollection,
        key_id: Long,
        unlock_id: String,
        passphrase: CharArray,
    ): PGPPrivateKey? {
        val cache_id = "$unlock_id:$key_id"
        synchronized(cache_lock) {
            private_key_cache[cache_id]?.let { return it }
            if (failed_unlocks[cache_id] == true) return null
        }
        @Suppress("DEPRECATION")
        val secret_key = key_rings.getSecretKey(key_id) ?: return null
        val decryptor = JcePBESecretKeyDecryptorBuilder()
            .setProvider(BouncyCastleProvider.PROVIDER_NAME)
            .build(passphrase)
        val private_key = runCatching { secret_key.extractPrivateKey(decryptor) }.getOrNull()
        synchronized(cache_lock) {
            if (private_key != null) private_key_cache[cache_id] = private_key
            else failed_unlocks[cache_id] = true
        }
        return private_key
    }

    private fun own_public_keys(armored_private_keys: List<String>): PGPPublicKeyRingCollection? {
        val hashes = armored_private_keys.map { key_digest(it) }
        val cache_id = digest_hex(*hashes.map { it.toByteArray(Charsets.UTF_8) }.toTypedArray())
        synchronized(cache_lock) { own_public_cache[cache_id] }?.let { return it }
        val rings = armored_private_keys.zip(hashes).flatMap { (armored, hash) ->
            runCatching {
                secret_rings(armored, hash).keyRings.asSequence().map { ring ->
                    PGPPublicKeyRing(ring.publicKeys.asSequence().toList())
                }.toList()
            }.getOrDefault(emptyList())
        }
        if (rings.isEmpty()) return null
        val by_key_id = rings.associateBy { it.publicKey.keyID }
        val collection = runCatching { PGPPublicKeyRingCollection(by_key_id.values.toList()) }.getOrNull()
            ?: return null
        synchronized(cache_lock) { own_public_cache[cache_id] = collection }
        return collection
    }

    private fun decrypt_with_verifier(
        armored_ciphertext: String,
        armored_private_key: String,
        passphrase: CharArray,
        verifier: PGPPublicKeyRingCollection?,
    ): PgpDecryptionResult {
        val status = SignatureTracker(verifier)
        val bytes = decrypt_internal(
            armored_ciphertext.toByteArray(Charsets.UTF_8),
            armored_private_key,
            passphrase,
            status,
        )
        val plaintext = bytes?.toString(Charsets.UTF_8)
        return PgpDecryptionResult(plaintext, if (plaintext == null) PgpSignatureStatus.NONE else status.result(), bytes)
    }

    fun decrypt_bytes_with_own_keys(
        ciphertext: ByteArray,
        armored_private_keys: List<String>,
        passphrase: CharArray,
    ): ByteArray? {
        for (key in armored_private_keys.filter { it.isNotBlank() }.distinct()) {
            val plaintext = runCatching {
                decrypt_internal(ciphertext, key, passphrase, SignatureTracker(null))
            }.getOrNull()
            if (plaintext != null) return plaintext
        }
        return null
    }

    fun decrypt_bytes_signed_by_own_keys(
        ciphertext: ByteArray,
        armored_private_keys: List<String>,
        passphrase: CharArray,
    ): ByteArray? {
        val unique = armored_private_keys.filter { it.isNotBlank() }.distinct()
        val verifier = own_public_keys(unique) ?: return null
        for (key in unique) {
            val tracker = SignatureTracker(verifier)
            val plaintext = runCatching { decrypt_internal(ciphertext, key, passphrase, tracker) }.getOrNull()
                ?: continue
            if (tracker.result() == PgpSignatureStatus.VALID) return plaintext
            plaintext.fill(0)
            return null
        }
        return null
    }

    private fun decrypt_internal(
        ciphertext: ByteArray,
        armored_private_key: String,
        passphrase: CharArray,
        tracker: SignatureTracker,
    ): ByteArray? {
        return try {
            val key_hash = key_digest(armored_private_key)
            val key_rings = secret_rings(armored_private_key, key_hash)
            val unlock_id = passphrase_digest(key_hash, passphrase)
            decrypt_message(ciphertext, tracker) { key_id ->
                @Suppress("DEPRECATION")
                val holds_secret_key = key_rings.getSecretKey(key_id) != null
                if (holds_secret_key) unlocked_private_key(key_rings, key_id, unlock_id, passphrase) else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun decrypt_with_unlocked_keys(
        armored_ciphertext: String,
        private_keys: Map<Long, PGPPrivateKey>,
        sender_public_key_armored: String?,
    ): PgpDecryptionResult {
        if (private_keys.isEmpty()) return PgpDecryptionResult(null, PgpSignatureStatus.NONE)
        val verifier = sender_public_key_armored
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { load_public_keys(it) }.getOrNull() }
        val tracker = SignatureTracker(verifier)
        val bytes = try {
            decrypt_message(armored_ciphertext.toByteArray(Charsets.UTF_8), tracker) { key_id ->
                private_keys[key_id]
            }
        } catch (_: Throwable) {
            null
        }
        val plaintext = bytes?.toString(Charsets.UTF_8)
        return PgpDecryptionResult(plaintext, if (plaintext == null) PgpSignatureStatus.NONE else tracker.result(), bytes)
    }

    private fun decrypt_message(
        ciphertext: ByteArray,
        tracker: SignatureTracker,
        resolve_private_key: (Long) -> PGPPrivateKey?,
    ): ByteArray? {
        val msg_stream = PGPUtil.getDecoderStream(
            ByteArrayInputStream(ciphertext),
        )
        val pgp_factory = PGPObjectFactory(msg_stream, JcaKeyFingerprintCalculator())
        val enc_data_list = find_encrypted_data_list(pgp_factory) ?: return null

        @Suppress("UNCHECKED_CAST")
        val iterator = enc_data_list.encryptedDataObjects as Iterator<Any>
        while (iterator.hasNext()) {
            val pbe = iterator.next()
            if (pbe !is PGPPublicKeyEncryptedData) continue
            if (!pbe.isIntegrityProtected()) continue

            val private_key = resolve_private_key(pbe.keyID) ?: continue

            val decryptor_factory = JcePublicKeyDataDecryptorFactoryBuilder()
                .setProvider(BouncyCastleProvider.PROVIDER_NAME)
                .build(private_key)

            val clear_stream = pbe.getDataStream(decryptor_factory)
            val plaintext = extract_literal_data(clear_stream, tracker)
            if (plaintext != null) {
                if (pbe.verify()) return plaintext
                return null
            }
        }
        return null
    }

    private fun find_encrypted_data_list(factory: PGPObjectFactory): PGPEncryptedDataList? {
        var obj = factory.nextObject()
        while (obj != null) {
            if (obj is PGPEncryptedDataList) return obj
            obj = factory.nextObject()
        }
        return null
    }

    private fun extract_literal_data(stream: InputStream, tracker: SignatureTracker): ByteArray? {
        val factory = PGPObjectFactory(stream, JcaKeyFingerprintCalculator())
        return extract_from_factory(factory, 0, tracker)
    }

    private fun extract_from_factory(
        factory: PGPObjectFactory,
        depth: Int,
        tracker: SignatureTracker,
    ): ByteArray? {
        if (depth > max_compression_depth) {
            throw IllegalStateException("pgp message nests compression too deeply")
        }
        var obj = factory.nextObject()
        var plaintext: ByteArray? = null
        while (obj != null) {
            when {
                obj is PGPOnePassSignatureList -> tracker.begin(obj)
                obj is PGPLiteralData -> plaintext = read_literal(obj, tracker)
                obj is PGPSignatureList -> {
                    tracker.finish(obj)
                    if (plaintext != null) return plaintext
                }
                obj is PGPCompressedData -> {
                    val inner = PGPObjectFactory(obj.dataStream, JcaKeyFingerprintCalculator())
                    val result = extract_from_factory(inner, depth + 1, tracker)
                    if (result != null) return result
                }
            }
            obj = factory.nextObject()
        }
        return plaintext
    }

    private fun read_literal(literal: PGPLiteralData, tracker: SignatureTracker): ByteArray {
        tracker.note_literal()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1 shl 16)
        var total = 0L
        literal.inputStream.use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > max_decompressed_bytes) {
                    throw IllegalStateException("decrypted pgp message exceeds size limit")
                }
                tracker.update(buffer, read)
                out.write(buffer, 0, read)
            }
        }
        buffer.fill(0)
        return out.toByteArray()
    }

    private fun load_public_keys(armored: String): PGPPublicKeyRingCollection =
        PGPPublicKeyRingCollection(
            PGPUtil.getDecoderStream(ByteArrayInputStream(armored.toByteArray(Charsets.UTF_8))),
            JcaKeyFingerprintCalculator(),
        )

    private class SignatureTracker(private val keys: PGPPublicKeyRingCollection?) {
        private var one_pass: PGPOnePassSignature? = null
        private var signing_key: org.bouncycastle.openpgp.PGPPublicKey? = null
        private var signing_primary: org.bouncycastle.openpgp.PGPPublicKey? = null
        private var saw_signature = false
        private var verified: Boolean? = null
        private var key_usable = true
        private var literal_count = 0

        fun note_literal() {
            literal_count += 1
            if (literal_count > 1) throw IllegalStateException("pgp message carries more than one literal packet")
        }

        fun begin(list: PGPOnePassSignatureList) {
            if (list.isEmpty) return
            saw_signature = true
            val key_rings = keys ?: return
            val candidate = list[0]
            val key = runCatching { key_rings.getPublicKey(candidate.keyID) }.getOrNull() ?: return
            runCatching {
                candidate.init(
                    org.bouncycastle.openpgp.operator.jcajce.JcaPGPContentVerifierBuilderProvider()
                        .setProvider(BouncyCastleProvider.PROVIDER_NAME),
                    key,
                )
                one_pass = candidate
                signing_key = key
                signing_primary = runCatching { key_rings.getPublicKeyRing(candidate.keyID)?.publicKey }.getOrNull()
            }
        }

        fun update(buffer: ByteArray, length: Int) {
            val active = one_pass ?: return
            runCatching { active.update(buffer, 0, length) }
        }

        fun finish(list: PGPSignatureList) {
            if (!list.isEmpty) saw_signature = true
            val active = one_pass ?: return
            if (list.isEmpty) return
            val signature = list[0]
            verified = runCatching { active.verify(signature) }.getOrDefault(false)
            val key = signing_key
            if (verified == true && key != null) {
                key_usable = PgpKeyValidity.usable_at(
                    created_at_ms = key.creationTime.time,
                    valid_seconds = key.validSeconds,
                    revoked = runCatching {
                        PgpKeyValidity.key_revoked_at(signing_primary ?: key, key, signature.creationTime.time)
                    }.getOrDefault(true),
                    primary_valid_until_ms = signing_primary?.let { PgpKeyValidity.expiry_ms(it.creationTime.time, it.validSeconds) },
                    at_ms = signature.creationTime.time,
                ) && runCatching { PgpKeyValidity.signs_data(signing_primary ?: key, key) }.getOrDefault(false)
            }
        }

        fun result(): PgpSignatureStatus = when {
            !saw_signature -> PgpSignatureStatus.NONE
            verified == true && key_usable -> PgpSignatureStatus.VALID
            verified == true -> PgpSignatureStatus.UNVERIFIED
            verified == false -> PgpSignatureStatus.INVALID
            else -> PgpSignatureStatus.UNVERIFIED
        }
    }

    private const val max_decompressed_bytes = 48L * 1024 * 1024
    private const val max_compression_depth = 4
}
