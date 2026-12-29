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

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import org.astermail.android.api.ratchet.AddressBundleUpload
import org.astermail.android.api.ratchet.EnvelopeCapabilityResponse
import org.astermail.android.api.ratchet.DeleteEcPrekeyRequest
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.settings.ReauthDemand
import org.astermail.android.settings.reauth_demand_of
import org.astermail.android.api.ratchet.ReportEnvelopeCapabilityRequest
import org.astermail.android.api.ratchet.ResealEcPrekeySecretRequest
import org.astermail.android.api.ratchet.StorePqSecretRequest
import org.astermail.android.api.ratchet.UploadAddressBundleRequest
import org.astermail.android.api.ratchet.UploadEcPrekeysRequest
import org.astermail.android.api.ratchet.UploadLaneKeyRequest
import org.astermail.android.api.ratchet.UploadPrekeyBundleRequest
import org.astermail.android.api.security.ReauthProofRequest
import org.astermail.android.guard.guard_step_up_rejection
import org.astermail.android.settings.account_proof_prompts
import org.astermail.android.auth.same_account
import org.astermail.android.auth.session_token_owner
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore

class PublishOwnerChangedException : IllegalStateException("account changed before publish")

fun current_publish_owner(vault_owner: String?, token_owner: String?): String? {
    val owner = vault_owner?.takeIf { it.isNotBlank() } ?: return null
    if (token_owner != null && !same_account(token_owner, owner)) return null
    return owner
}

class PublishOwnerSource(
    private val session_key_store: SessionKeyStore,
    private val token_store: TokenStore?,
) {
    fun vault_owner(): String? = runCatching { session_key_store.get_user_id() }.getOrNull()

    fun token_owner(): String? =
        token_store?.let { runCatching { session_token_owner(it.refresh_token, it.access_token) }.getOrNull() }

    fun current(): String? = current_publish_owner(vault_owner(), token_owner())

    fun state_mark(): String? {
        var data_kek: ByteArray? = null
        var passphrase: ByteArray? = null
        return try {
            runCatching {
                data_kek = session_key_store.get_data_kek()
                passphrase = session_key_store.get_passphrase()
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                listOf(
                    session_key_store.account_session_epoch().toString().toByteArray(),
                    session_key_store.get_ratchet_identity_public_b64().orEmpty().toByteArray(),
                    data_kek ?: ByteArray(0),
                    passphrase ?: ByteArray(0),
                    session_key_store.get_account_keks().orEmpty().joinToString(",").toByteArray(),
                ).forEach {
                    digest.update(it.size.toString().toByteArray())
                    digest.update(0)
                    digest.update(it)
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }.getOrNull()
        } finally {
            data_kek?.fill(0)
            passphrase?.fill(0)
        }
    }
}

class PublishOwner(
    val user_id: String,
    private val current_owner: () -> String?,
) : AbstractCoroutineContextElement(PublishOwner) {
    companion object Key : CoroutineContext.Key<PublishOwner>

    fun holds(): Boolean = same_account(user_id, current_owner())
}

suspend fun <T> with_publish_owner(source: PublishOwnerSource, block: suspend () -> T): T {
    if (currentCoroutineContext()[PublishOwner] != null) return block()
    val user_id = source.vault_owner()?.takeIf { it.isNotBlank() } ?: return block()
    return withContext(PublishOwner(user_id, source::current)) { block() }
}

suspend fun require_publish_owner() {
    val owner = currentCoroutineContext()[PublishOwner] ?: return
    if (!owner.holds()) throw PublishOwnerChangedException()
}

suspend fun require_publish_owner(fallback: PublishOwnerSource?) {
    if (currentCoroutineContext()[PublishOwner] != null || fallback == null) return require_publish_owner()
    if (fallback.vault_owner().isNullOrBlank()) return
    if (fallback.current() == null) throw PublishOwnerChangedException()
}

class OwnerBoundRatchetApi(
    private val delegate: RatchetApi,
    private val fallback: PublishOwnerSource? = null,
    private val password_hash: suspend () -> String? = { null },
    private val ask_password: (String?, String, suspend (ReauthProofRequest) -> Unit) -> Unit =
        { account, purpose, call -> account_proof_prompts.ask(account, purpose, call) },
) : RatchetApi by delegate {
    private suspend fun guard() = require_publish_owner(fallback)

    private suspend fun with_proof_on_demand(
        purpose: String,
        send: suspend () -> Boolean,
        send_proved: suspend (ReauthProofRequest) -> Boolean,
    ): Boolean {
        val asked_for = fallback?.vault_owner()?.takeIf { it.isNotBlank() }
        val mark = fallback?.state_mark()
        fun settle(sent: Boolean): Boolean {
            if (sent) account_proof_prompts.drop(asked_for, purpose)
            return sent
        }
        return try {
            settle(send())
        } catch (refused: Throwable) {
            if (reauth_demand_of(refused) != ReauthDemand.password) throw refused
            val owner = currentCoroutineContext()[PublishOwner]
            val prompted: suspend (ReauthProofRequest) -> Unit = prompted@{ proof ->
                if (asked_for != null && !same_account(asked_for, fallback?.current())) return@prompted
                if (owner != null && !owner.holds()) return@prompted
                if (fallback != null && (mark == null || fallback.state_mark() != mark)) return@prompted
                guard()
                check(send_proved(proof))
            }
            val hash = password_hash()
            if (hash == null) {
                ask_password(asked_for, purpose, prompted)
                throw refused
            }
            guard()
            try {
                settle(send_proved(ReauthProofRequest(hash)))
            } catch (rejected: Throwable) {
                if (reauth_demand_of(rejected) != null || guard_step_up_rejection(rejected) != null) {
                    ask_password(asked_for, purpose, prompted)
                }
                throw rejected
            }
        }
    }

    override suspend fun upload_prekey_bundle(request: UploadPrekeyBundleRequest): Boolean {
        guard()
        return with_proof_on_demand(
            purpose = "prekey_bundle",
            send = { delegate.upload_prekey_bundle(request) },
            send_proved = {
                delegate.upload_prekey_bundle(
                    request.copy(
                        password_hash = it.password_hash,
                        totp_code = it.totp_code,
                        hardware_key_assertion = it.hardware_key_assertion,
                    ),
                )
            },
        )
    }

    override suspend fun delete_ec_prekey(key_id: Int): Boolean = with_proof_on_demand(
        purpose = "ec_prekey_$key_id",
        send = { delegate.delete_ec_prekey(key_id) },
        send_proved = {
            delegate.delete_ec_prekey_with_proof(
                key_id,
                DeleteEcPrekeyRequest(it.password_hash, it.totp_code, it.hardware_key_assertion),
            )
        },
    )

    override suspend fun upload_address_bundle(request: UploadAddressBundleRequest): AddressBundleUpload {
        guard()
        return delegate.upload_address_bundle(request)
    }

    override suspend fun put_lane_key(request: UploadLaneKeyRequest): Boolean {
        guard()
        return delegate.put_lane_key(request)
    }

    override suspend fun upload_ec_prekeys(request: UploadEcPrekeysRequest): Boolean {
        guard()
        val sent = delegate.upload_ec_prekeys(request)
        if (sent) {
            val asked_for = fallback?.vault_owner()?.takeIf { it.isNotBlank() }
            request.prekeys.forEach {
                account_proof_prompts.drop(asked_for, "ec_prekey_${it.key_id}")
                account_proof_prompts.drop(asked_for, "ec_prekey_secret_${it.key_id}")
            }
        }
        return sent
    }

    override suspend fun put_ec_prekey_secret(key_id: Int, request: ResealEcPrekeySecretRequest): Boolean {
        guard()
        return with_proof_on_demand(
            purpose = "ec_prekey_secret_$key_id",
            send = { delegate.put_ec_prekey_secret(key_id, request) },
            send_proved = {
                delegate.put_ec_prekey_secret(
                    key_id,
                    request.copy(
                        password_hash = it.password_hash,
                        totp_code = it.totp_code,
                        hardware_key_assertion = it.hardware_key_assertion,
                    ),
                )
            },
        )
    }

    override suspend fun store_pq_secret(request: StorePqSecretRequest): Boolean {
        guard()
        return delegate.store_pq_secret(request)
    }

    override suspend fun report_envelope_capability(
        request: ReportEnvelopeCapabilityRequest,
    ): EnvelopeCapabilityResponse? {
        guard()
        return delegate.report_envelope_capability(request)
    }
}

internal suspend fun publish_signed_bundle(
    api: RatchetApi,
    sign: suspend () -> String?,
    request: (String) -> UploadPrekeyBundleRequest,
): RatchetBootstrapOutcome? {
    val signature = sign()
        ?: return RatchetBootstrapOutcome.Deferred("no pgp signature available for the prekey bundle")
    val uploaded = try {
        api.upload_prekey_bundle(request(signature))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (changed: PublishOwnerChangedException) {
        throw changed
    } catch (error: Throwable) {
        return RatchetBootstrapOutcome.Failed("upload_prekey_bundle threw ${error.javaClass.simpleName}")
    }
    if (uploaded) SenderKeyInvalidation.invalidate_all()
    return if (uploaded) null else RatchetBootstrapOutcome.Failed("upload_prekey_bundle rejected")
}
