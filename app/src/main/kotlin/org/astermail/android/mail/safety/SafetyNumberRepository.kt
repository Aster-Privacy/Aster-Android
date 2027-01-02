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

package org.astermail.android.mail.safety

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.astermail.android.api.encryption.EncryptionApi
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.ratchet.PrekeyBundleResponse
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.crypto.CryptoNative
import org.astermail.android.crypto.ratchet.AddressIdentity
import org.astermail.android.mail.ratchet.IdentityProofStatus
import org.astermail.android.mail.ratchet.PrekeyBindingResult
import org.astermail.android.mail.ratchet.PrekeyBindingVerifier
import org.astermail.android.mail.ratchet.PublishedSigningKey
import org.astermail.android.mail.ratchet.RatchetIdentityPinStore
import org.astermail.android.mail.ratchet.recipient_lookup_address
import org.astermail.android.mail.ratchet.recipient_lookup_username
import org.astermail.android.storage.SessionKeyStore

@Singleton
class SafetyNumberRepository @Inject constructor(
    private val pins: RatchetIdentityPinStore,
    private val keys_api: KeysApi,
    private val encryption_api: EncryptionApi,
    private val session_key_store: SessionKeyStore,
    private val ratchet_api: RatchetApi,
) : SafetyNumberSource {

    private val engine = SafetyNumberEngine(this)

    @Volatile
    private var own_cache: Pair<String, String>? = null

    private val revision_flow = MutableStateFlow(0L)
    val revision: StateFlow<Long> = revision_flow.asStateFlow()

    fun read_state(email: String): SafetyNumberState? = engine.read_state(email)

    suspend fun load(email: String): SafetyNumberView? = withContext(Dispatchers.IO) { engine.load(email) }

    suspend fun check_state(email: String): SafetyNumberState? = withContext(Dispatchers.IO) { engine.check_state(email) }

    suspend fun compare(view: SafetyNumberView): SafetyNumberComparison =
        withContext(Dispatchers.IO) { engine.compare(view) }
            .also { if (it == SafetyNumberComparison.SAVED) bump() }

    suspend fun is_record_unreadable(email: String): Boolean =
        withContext(Dispatchers.IO) { engine.is_record_unreadable(email) }

    suspend fun is_held(email: String): Boolean = withContext(Dispatchers.IO) { engine.is_held(email) }

    suspend fun check_hold(email: String): SafetyNumberHold =
        withContext(Dispatchers.IO) { engine.check_hold(email) }

    suspend fun clear(email: String): Boolean =
        withContext(Dispatchers.IO) { engine.clear(email) }.also { if (it) bump() }

    private fun bump() {
        revision_flow.value = revision_flow.value + 1
    }

    override fun contact_pin(email: String): SafetyNumberContactPin {
        val pinned = try {
            pins.owner_key_pin(email)
        } catch (_: Throwable) {
            return SafetyNumberContactPin.Unreadable
        }
        return when {
            pinned.isNullOrBlank() -> SafetyNumberContactPin.Absent
            pinned.contains('|') -> SafetyNumberContactPin.Unreadable
            else -> SafetyNumberContactPin.Found(pinned)
        }
    }

    override suspend fun pin_contact_key_if_absent(email: String, fingerprint: String): Boolean =
        pins.pin_owner_key_if_absent(email, fingerprint)

    override fun read_record(email: String): SafetyNumberRecordRead = pins.safety_number_record(email)

    override suspend fun write_record(email: String, record: SafetyNumberRecord): Boolean =
        pins.save_safety_number_record(email, record)

    override suspend fun delete_record(email: String): Boolean = pins.delete_safety_number_record(email)

    override suspend fun own_fingerprint(): String? {
        val source = session_key_store.get_identity_key()?.takeIf { it.isNotBlank() } ?: return null
        own_cache?.takeIf { it.first == source }?.let { return it.second }
        val armored = encryption_api.get_pgp_key_info().public_key_armored.takeIf { it.isNotBlank() }
            ?: return null
        val fingerprint = PrekeyBindingVerifier.owner_fingerprint(armored)
            ?.let { SafetyNumberEngine.normalize_fingerprint(it) }
            ?: return null
        if (!held_by_vault(source, fingerprint)) return null
        own_cache = source to fingerprint
        return fingerprint
    }

    override fun cached_own_fingerprint(): String? {
        val source = session_key_store.get_identity_key()?.takeIf { it.isNotBlank() } ?: return null
        return own_cache?.takeIf { it.first == source }?.second
    }

    override suspend fun published_key(email: String): SafetyNumberPublishedKey? {
        val lookup = recipient_lookup_address(email)
        val username = recipient_lookup_username(lookup).takeIf { it.isNotBlank() && lookup.contains('@') } ?: return null
        val response = keys_api.get_recipient_public_key(username, lookup)
        val armored = response.public_key.takeIf { it.isNotBlank() } ?: return null
        return SafetyNumberPublishedKey(armored, response.internal)
    }

    override fun fingerprint_of(armored_public_key: String): String? =
        PrekeyBindingVerifier.owner_fingerprint(armored_public_key)

    val identity_changes = pins.unacknowledged_changes

    override fun has_pending_change(email: String): Boolean = pins.has_pending_change(email)

    override fun requires_comparison(email: String): Boolean = pins.requires_comparison(email)

    override fun identity_status(email: String, owner_fingerprint: String): IdentityProofStatus =
        pins.identity_status(email, owner_fingerprint)

    override suspend fun confirm_identity(
        email: String,
        owner_fingerprint: String,
        user_confirmed: Boolean,
    ): IdentityProofStatus {
        if (!pins.own_addresses_known()) return IdentityProofStatus.UNKNOWN
        val lookup = recipient_lookup_address(email)
        val username = recipient_lookup_username(lookup).takeIf { it.isNotBlank() }
            ?: return IdentityProofStatus.UNKNOWN
        val owner_key = keys_api.get_recipient_public_key(username, lookup).public_key
        if (owner_key.isBlank()) return IdentityProofStatus.UNKNOWN
        val served_owner = PrekeyBindingVerifier.owner_fingerprint(owner_key)
            ?.let { SafetyNumberEngine.normalize_fingerprint(it) }
            ?: return IdentityProofStatus.UNKNOWN
        if (served_owner != owner_fingerprint) return IdentityProofStatus.UNSIGNED
        val scoped_entry = ratchet_api.fetch_address_prekey_bundle(username, email)
        val address = scoped_entry?.takeIf { it.address_scoped == true }
            ?.let { confirm_address_entry(it, email, owner_key, served_owner) }
        val pending = pins.has_pending_change(email)
        if (!pending && pins.identity_status(email, owner_fingerprint) == IdentityProofStatus.CONFIRMED) {
            return IdentityProofStatus.CONFIRMED
        }
        val bundle = ratchet_api.fetch_prekey_bundle(username, email)
        val account = bundle?.let { confirm_account_bundle(it, email, owner_key, served_owner) }
        val used = address ?: account
        if (used?.result == PrekeyBindingResult.VERIFIED &&
            pins.identity_status(email, owner_fingerprint) != IdentityProofStatus.CONFIRMED
        ) {
            pins.move_pin_to_sibling(email, used.identity_key)
        }
        val inconclusive = listOfNotNull(address, account)
            .any { it.result == PrekeyBindingResult.UNVERIFIABLE }
        return when {
            pins.identity_status(email, owner_fingerprint) == IdentityProofStatus.CONFIRMED -> {
                if (used != null && used.result == PrekeyBindingResult.VERIFIED &&
                    pins.is_trusted_identity(email, used.identity_key) &&
                    scoped_entry != null && bundle != null &&
                    !pins.serves_flagged_identity(
                        email,
                        listOf(scoped_entry.kem_identity_key, bundle.kem_identity_key),
                        used.identity_key,
                    )
                ) {
                    pins.drop_reverted_changes(email, user_confirmed)
                }
                IdentityProofStatus.CONFIRMED
            }
            used == null -> IdentityProofStatus.UNPUBLISHED
            inconclusive -> IdentityProofStatus.UNKNOWN
            else -> IdentityProofStatus.UNSIGNED
        }
    }

    private class LiveEntry(val result: PrekeyBindingResult?, val identity_key: String)

    private fun confirm_address_entry(
        entry: PrekeyBundleResponse,
        email: String,
        owner_key: String,
        owner: String,
    ): LiveEntry {
        val signature = entry.owner_signature?.takeIf { it.isNotBlank() }
            ?: return LiveEntry(PrekeyBindingResult.UNSIGNED_LEGACY, entry.kem_identity_key)
        val results = AddressIdentity.entry_forms(email).map { form ->
            PrekeyBindingVerifier.verify_text(
                signature,
                owner_key,
                AddressIdentity.owner_binding_text(
                    form,
                    entry.kem_identity_key,
                    entry.signed_prekey,
                    entry.pq_kem_public_key,
                ),
            )
        }
        if (PrekeyBindingResult.VERIFIED !in results) return LiveEntry(results.firstOrNull(), entry.kem_identity_key)
        pins.record_identity_proof(email, entry.kem_identity_key, owner)
        return LiveEntry(PrekeyBindingResult.VERIFIED, entry.kem_identity_key)
    }

    private fun confirm_account_bundle(
        bundle: PrekeyBundleResponse,
        email: String,
        owner_key: String,
        owner: String,
    ): LiveEntry {
        if (!PrekeyBindingVerifier.is_pgp_signature(bundle.signed_prekey_signature)) {
            return LiveEntry(PrekeyBindingResult.UNSIGNED_LEGACY, bundle.kem_identity_key)
        }
        val verdict = PrekeyBindingVerifier.verify_binding(
            signature_block = bundle.signed_prekey_signature,
            recipient_public_key_armored = owner_key,
            kem_identity_key_b64 = bundle.kem_identity_key,
            signed_prekey_b64 = bundle.signed_prekey,
            pq_identity_key_b64 = bundle.pq_kem_public_key,
        )
        if (verdict.result == PrekeyBindingResult.VERIFIED) {
            pins.record_identity_proof(email, bundle.kem_identity_key, owner)
        }
        return LiveEntry(verdict.result, bundle.kem_identity_key)
    }

    override fun now(): Long = System.currentTimeMillis()

    private fun held_by_vault(identity_key: String, fingerprint: String): Boolean {
        val session_held = PublishedSigningKey.candidates(identity_key, session_key_store.get_previous_keys())
            .any { PublishedSigningKey.fingerprint_of(it) == fingerprint }
        if (session_held) return true
        return PublishedSigningKey.candidates(null, vault_keys())
            .any { PublishedSigningKey.fingerprint_of(it) == fingerprint }
    }

    private fun vault_keys(): List<String> {
        val (encrypted_vault_b64, vault_nonce_b64) = session_key_store.get_encrypted_vault() ?: return emptyList()
        val passphrase = session_key_store.get_passphrase() ?: return emptyList()
        return try {
            val plain = CryptoNative.unwrap_vault(
                android.util.Base64.decode(encrypted_vault_b64, android.util.Base64.NO_WRAP),
                android.util.Base64.decode(vault_nonce_b64, android.util.Base64.NO_WRAP),
                passphrase,
                session_key_store.get_vault_kdf_iterations(),
            ).plaintext
            val json = try {
                org.json.JSONObject(String(plain, Charsets.UTF_8))
            } finally {
                plain.fill(0)
            }
            buildList {
                json.optString("identity_key").takeIf { it.isNotBlank() }?.let { add(it) }
                val previous = json.optJSONArray("previous_keys")
                if (previous != null) {
                    for (index in 0 until previous.length()) {
                        previous.optString(index).takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }
            }
        } catch (_: Throwable) {
            emptyList()
        } finally {
            passphrase.fill(0)
        }
    }
}
