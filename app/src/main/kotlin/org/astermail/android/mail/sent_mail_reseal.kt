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


package org.astermail.android.mail

import java.security.SecureRandom
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.astermail.android.api.mail.AttachmentMetaItem
import org.astermail.android.api.mail.MailApi
import org.astermail.android.api.mail.MailItem
import org.astermail.android.api.mail.UpdateAttachmentMetaRequest
import org.astermail.android.api.mail.UpdateMailItemEnvelopeRequest
import org.astermail.android.crypto.AesGcm
import org.astermail.android.crypto.PasswordKdf
import org.astermail.android.storage.SessionKeyStore

data class SentMailResealSummary(
    val checked: Int = 0,
    val rewritten: Int = 0,
    val unreadable: Int = 0,
    val failed: Int = 0,
    val locked_attachments: Int = 0,
) {
    val is_complete: Boolean get() = failed == 0

    fun locked_after_reseal(): Int = unreadable + locked_attachments
}

object SentMailResealCrypto {
    private const val SALT_LENGTH = 16
    private const val NONCE_LENGTH = 12
    private const val PBKDF2_ITERATIONS = 310000
    private const val PGP_MESSAGE_HEADER = "-----BEGIN PGP MESSAGE-----"
    private val INLINE_SENTINEL = byteArrayOf(1)
    private val random = SecureRandom()

    fun sentinel_nonce_b64(): String = Base64.getEncoder().encodeToString(INLINE_SENTINEL)

    fun is_sentinel_nonce(nonce_b64: String?): Boolean {
        if (nonce_b64.isNullOrBlank()) return false
        val decoded = runCatching { Base64.getDecoder().decode(nonce_b64.trim()) }.getOrNull() ?: return false
        return decoded.contentEquals(INLINE_SENTINEL)
    }

    fun open(
        sealed_b64: String,
        passphrase: ByteArray,
        refused_salt: (ByteArray) -> Boolean = { false },
    ): ByteArray? {
        val data = runCatching { Base64.getDecoder().decode(sealed_b64.trim()) }.getOrNull() ?: return null
        if (data.size <= SALT_LENGTH + NONCE_LENGTH) return null
        val salt = data.copyOfRange(0, SALT_LENGTH)
        if (refused_salt(salt)) return null
        val nonce = data.copyOfRange(SALT_LENGTH, SALT_LENGTH + NONCE_LENGTH)
        val ciphertext = data.copyOfRange(SALT_LENGTH + NONCE_LENGTH, data.size)
        val key = PasswordKdf.derive_aes_key(passphrase, salt, PBKDF2_ITERATIONS)
        return try {
            AesGcm.decrypt(key, nonce, ciphertext)
        } catch (_: Throwable) {
            null
        } finally {
            key.fill(0)
        }
    }

    fun seal(plaintext: ByteArray, passphrase: ByteArray): String {
        val salt = ByteArray(SALT_LENGTH).also { random.nextBytes(it) }
        val nonce = ByteArray(NONCE_LENGTH).also { random.nextBytes(it) }
        val key = PasswordKdf.derive_aes_key(passphrase, salt, PBKDF2_ITERATIONS)
        return try {
            Base64.getEncoder().encodeToString(salt + nonce + AesGcm.encrypt(key, nonce, plaintext))
        } finally {
            key.fill(0)
        }
    }

    fun is_pgp_armored_b64(sealed_b64: String?): Boolean {
        if (sealed_b64.isNullOrBlank()) return false
        val decoded = runCatching { Base64.getDecoder().decode(sealed_b64.trim()) }.getOrNull() ?: return false
        return String(decoded, Charsets.UTF_8).trimStart().startsWith(PGP_MESSAGE_HEADER)
    }

    fun opens_with(
        sealed_b64: String,
        passphrase: ByteArray,
        refused_salt: (ByteArray) -> Boolean = { false },
    ): Boolean {
        val plaintext = open(sealed_b64, passphrase, refused_salt) ?: return false
        plaintext.fill(0)
        return true
    }

    fun placeholder_meta_nonce_b64(existing_b64: String?): String {
        val existing = existing_b64?.let { runCatching { Base64.getDecoder().decode(it.trim()) }.getOrNull() }
        if (existing_b64 != null && existing != null && existing.size == NONCE_LENGTH) return existing_b64
        return Base64.getEncoder().encodeToString(ByteArray(NONCE_LENGTH))
    }

    fun resealed_meta_nonce_b64(resealed_nonce_b64: String?, existing_b64: String?): String =
        if (LevelTwoEnvelope.is_marker_b64(resealed_nonce_b64)) {
            LevelTwoEnvelope.meta_marker_b64()
        } else {
            placeholder_meta_nonce_b64(existing_b64)
        }
}

@Singleton
class SentMailResealer @Inject constructor(
    private val mail_api: MailApi,
    private val session_key_store: SessionKeyStore? = null,
    private val imported_access: ImportedAttachmentAccess = NoImportedAttachmentAccess,
) {
    suspend fun run(
        old_passphrase: ByteArray,
        new_passphrase: ByteArray,
        on_progress: ((SentMailResealSummary) -> Unit)? = null,
    ): SentMailResealSummary {
        var summary = SentMailResealSummary()
        var cursor: String? = null
        while (true) {
            val page = list_sent_page(cursor)
            for (item in page.items) {
                summary = when (reseal_item(item, old_passphrase, new_passphrase)) {
                    Outcome.REWRITTEN -> summary.copy(checked = summary.checked + 1, rewritten = summary.rewritten + 1)
                    Outcome.UNREADABLE -> summary.copy(checked = summary.checked + 1, unreadable = summary.unreadable + 1)
                    Outcome.FAILED -> summary.copy(checked = summary.checked + 1, failed = summary.failed + 1)
                    Outcome.SKIPPED -> summary.copy(checked = summary.checked + 1)
                }
                on_progress?.invoke(summary)
            }
            cursor = page.next_cursor
            if (!page.has_more || cursor == null) break
        }
        return reseal_imported_attachments(old_passphrase, new_passphrase, summary, on_progress)
    }

    suspend fun reseal_imported_only(
        old_passphrase: ByteArray,
        new_passphrase: ByteArray,
    ): SentMailResealSummary = reseal_imported_attachments(old_passphrase, new_passphrase, SentMailResealSummary(), null)

    suspend fun imported_attachments_locked(passphrase: ByteArray): Boolean? {
        var message_checks = 0
        return any_imported_row_locked(
            fetch_page = { after ->
                val page = retry(3) { mail_api.list_imported_password_meta(after, IMPORTED_PROBE_SIZE) }
                ImportedProbePage(page.attachments, page.next_cursor)
            },
            is_locked = { row ->
                if (imported_row_opens(row, passphrase)) {
                    false
                } else {
                    message_checks += 1
                    when (imported_access.message_key(row, refresh_keys = true)) {
                        ImportedRowKey.CARRIED -> false
                        ImportedRowKey.MISSING -> true
                        ImportedRowKey.UNKNOWN -> null
                    }
                }
            },
            stop = { message_checks >= IMPORTED_PROBE_MESSAGE_CHECKS },
        )
    }

    private fun imported_row_opens(row: AttachmentMetaItem, passphrase: ByteArray): Boolean {
        val sealed = row.encrypted_meta
        if (sealed.isEmpty() || SentMailResealCrypto.is_pgp_armored_b64(sealed)) return true
        if (opens_as_level2(sealed) || is_plain_imported_row(row)) return true
        return SentMailResealCrypto.opens_with(sealed, passphrase) || imported_access.opens_row(row)
    }

    private suspend fun reseal_imported_attachments(
        old_passphrase: ByteArray,
        new_passphrase: ByteArray,
        start: SentMailResealSummary,
        on_progress: ((SentMailResealSummary) -> Unit)?,
    ): SentMailResealSummary {
        var summary = start
        var after: String? = null
        while (true) {
            val page = try {
                retry(3) { mail_api.list_imported_password_meta(after, PAGE_SIZE) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                return summary.copy(failed = summary.failed + 1)
            }
            val outcomes = reseal_imported_page(page.attachments, old_passphrase, new_passphrase)
            for (outcome in outcomes) {
                summary = when (outcome) {
                    Outcome.REWRITTEN -> summary.copy(rewritten = summary.rewritten + 1)
                    Outcome.UNREADABLE -> summary.copy(locked_attachments = summary.locked_attachments + 1)
                    Outcome.FAILED -> summary.copy(failed = summary.failed + 1)
                    Outcome.SKIPPED -> summary
                }
                on_progress?.invoke(summary)
            }
            val next = page.next_cursor
            if (next.isNullOrEmpty() || next == after || page.attachments.isEmpty()) break
            after = next
        }
        return summary
    }

    private suspend fun reseal_imported_page(
        rows: List<AttachmentMetaItem>,
        old_passphrase: ByteArray,
        new_passphrase: ByteArray,
    ): List<Outcome> = coroutineScope {
        val permits = Semaphore(IMPORTED_RESEAL_CONCURRENCY)
        rows.map { row ->
            async(Dispatchers.Default) {
                permits.withPermit { reseal_imported_row(row, old_passphrase, new_passphrase) }
            }
        }.awaitAll()
    }

    private suspend fun reseal_imported_row(
        row: AttachmentMetaItem,
        old_passphrase: ByteArray,
        new_passphrase: ByteArray,
    ): Outcome {
        val sealed = row.encrypted_meta
        if (sealed.isEmpty() || SentMailResealCrypto.is_pgp_armored_b64(sealed)) return Outcome.SKIPPED
        if (opens_as_level2(sealed) || is_plain_imported_row(row)) return Outcome.SKIPPED
        val plaintext = SentMailResealCrypto.open(sealed, old_passphrase, ::is_login_salt)
        if (plaintext == null) {
            if (SentMailResealCrypto.opens_with(sealed, new_passphrase, ::is_login_salt)) return Outcome.SKIPPED
            return when (imported_access.message_key(row)) {
                ImportedRowKey.CARRIED -> Outcome.SKIPPED
                ImportedRowKey.MISSING -> Outcome.UNREADABLE
                ImportedRowKey.UNKNOWN -> Outcome.FAILED
            }
        }
        val (resealed, resealed_nonce) = try {
            reseal_plaintext(plaintext, new_passphrase, null)
        } finally {
            plaintext.fill(0)
        }
        return try {
            mail_api.update_attachment_meta(
                row.id,
                UpdateAttachmentMetaRequest(
                    encrypted_meta = resealed,
                    meta_nonce = SentMailResealCrypto.resealed_meta_nonce_b64(resealed_nonce, row.meta_nonce),
                ),
            )
            Outcome.REWRITTEN
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            Outcome.FAILED
        }
    }

    private suspend fun list_sent_page(cursor: String?) = retry(3) {
        mail_api.list_messages(
            limit = PAGE_SIZE,
            cursor = cursor,
            item_type = "sent",
            skip_total = true,
            include_envelope = true,
        )
    }

    private suspend fun <T> retry(attempts: Int, block: suspend () -> T): T {
        var last: Throwable? = null
        repeat(attempts) {
            try {
                return block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                last = t
            }
        }
        throw last ?: IllegalStateException("sent mail listing failed")
    }

    private fun listing_dropped_envelope(item: MailItem): Boolean =
        item.payload_unavailable == true ||
            (item.encrypted_envelope.isNullOrBlank() && SentMailResealCrypto.is_sentinel_nonce(item.envelope_nonce))

    private suspend fun load_full_item(item: MailItem): MailItem? = try {
        mail_api.get_message(item.id).takeUnless { it.encrypted_envelope.isNullOrBlank() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }

    private suspend fun reseal_item(listed: MailItem, old_passphrase: ByteArray, new_passphrase: ByteArray): Outcome {
        val item = if (listing_dropped_envelope(listed)) {
            load_full_item(listed) ?: return Outcome.FAILED
        } else {
            listed
        }
        val sealed = item.encrypted_envelope
        if (sealed.isNullOrBlank() || !SentMailResealCrypto.is_sentinel_nonce(item.envelope_nonce)) {
            return reseal_converted_item_meta(item, old_passphrase, new_passphrase)
        }
        val plaintext = SentMailResealCrypto.open(sealed, old_passphrase, ::is_login_salt)
        if (plaintext == null) {
            return if (SentMailResealCrypto.opens_with(sealed, new_passphrase, ::is_login_salt)) Outcome.SKIPPED else Outcome.UNREADABLE
        }
        val (resealed, resealed_nonce) = try {
            reseal_plaintext(plaintext, new_passphrase, SentMailResealCrypto.sentinel_nonce_b64())
        } finally {
            plaintext.fill(0)
        }
        try {
            mail_api.update_envelope(
                item.id,
                UpdateMailItemEnvelopeRequest(
                    encrypted_envelope = resealed,
                    envelope_nonce = resealed_nonce ?: SentMailResealCrypto.sentinel_nonce_b64(),
                    expected_envelope_sha256 = if (LevelTwoEnvelope.is_marker_b64(resealed_nonce)) {
                        LevelTwoEnvelope.stored_sha256_hex(sealed)
                    } else {
                        null
                    },
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return Outcome.FAILED
        }
        if (!may_have_attachments(item)) return Outcome.REWRITTEN
        val meta = reseal_attachment_meta(item.id, old_passphrase, new_passphrase, legacy_only = false)
        return if (meta != null) Outcome.REWRITTEN else Outcome.FAILED
    }

    private fun is_login_salt(salt: ByteArray): Boolean = session_key_store?.is_login_salt(salt) == true

    private fun may_have_attachments(item: MailItem): Boolean =
        item.has_attachments == true || (item.attachment_count ?: 0) > 0

    private suspend fun reseal_converted_item_meta(
        item: MailItem,
        old_passphrase: ByteArray,
        new_passphrase: ByteArray,
    ): Outcome {
        if (!may_have_attachments(item)) return Outcome.SKIPPED
        val resealed = reseal_attachment_meta(item.id, old_passphrase, new_passphrase, legacy_only = true)
            ?: return Outcome.FAILED
        return if (resealed > 0) Outcome.REWRITTEN else Outcome.SKIPPED
    }

    private suspend fun reseal_attachment_meta(
        item_id: String,
        old_passphrase: ByteArray,
        new_passphrase: ByteArray,
        legacy_only: Boolean,
    ): Int? {
        return try {
            val attachments = mail_api.list_attachments(item_id).attachments
            var resealed_count = 0
            for (attachment in attachments) {
                if (attachment.encrypted_meta.isEmpty()) continue
                if (SentMailResealCrypto.is_pgp_armored_b64(attachment.encrypted_meta)) continue
                if (legacy_only && !AccountDataConversion.is_legacy_meta_nonce(attachment.meta_nonce)) continue
                if (opens_as_level2(attachment.encrypted_meta)) continue
                val plaintext = SentMailResealCrypto.open(attachment.encrypted_meta, old_passphrase, ::is_login_salt)
                if (plaintext == null) {
                    if (SentMailResealCrypto.opens_with(attachment.encrypted_meta, new_passphrase, ::is_login_salt)) continue
                    return null
                }
                val (resealed, resealed_nonce) = try {
                    reseal_plaintext(plaintext, new_passphrase, null)
                } finally {
                    plaintext.fill(0)
                }
                mail_api.update_attachment_meta(
                    attachment.id,
                    UpdateAttachmentMetaRequest(
                        encrypted_meta = resealed,
                        meta_nonce = SentMailResealCrypto.resealed_meta_nonce_b64(resealed_nonce, attachment.meta_nonce),
                    ),
                )
                resealed_count += 1
            }
            resealed_count
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }

    private fun reseal_plaintext(
        plaintext: ByteArray,
        new_passphrase: ByteArray,
        password_nonce: String?,
    ): Pair<String, String?> {
        val store = session_key_store ?: return Pair(SentMailResealCrypto.seal(plaintext, new_passphrase), password_nonce)
        val level2_key = LevelTwoEnvelope.write_key(store)
            ?: return Pair(SentMailResealCrypto.seal(plaintext, new_passphrase), password_nonce)
        return try {
            Pair(LevelTwoEnvelope.seal_b64(plaintext, level2_key), LevelTwoEnvelope.marker_b64())
        } finally {
            level2_key.fill(0)
        }
    }

    private fun opens_as_level2(sealed_b64: String): Boolean {
        val store = session_key_store ?: return false
        val opened = LevelTwoEnvelope.open_with_store(sealed_b64, store) ?: return false
        opened.fill(0)
        return true
    }

    private enum class Outcome { REWRITTEN, SKIPPED, UNREADABLE, FAILED }

    companion object {
        private const val PAGE_SIZE = 100
        const val IMPORTED_PROBE_SIZE = 100
        const val IMPORTED_RESEAL_CONCURRENCY = 4
    }
}

data class ImportedProbePage<T>(val rows: List<T>, val next_cursor: String?)

const val IMPORTED_PROBE_MAX_ROWS = 200
const val IMPORTED_PROBE_MESSAGE_CHECKS = 20

suspend fun <T> any_imported_row_locked(
    fetch_page: suspend (String?) -> ImportedProbePage<T>,
    is_locked: suspend (T) -> Boolean?,
    max_rows: Int = IMPORTED_PROBE_MAX_ROWS,
    stop: () -> Boolean = { false },
): Boolean? {
    var after: String? = null
    var checked = 0
    var unknown = false
    while (checked < max_rows) {
        val page = try {
            fetch_page(after)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return null
        }
        val next = page.next_cursor
        val has_next_page = !next.isNullOrEmpty() && next != after && page.rows.isNotEmpty()
        val rows = page.rows.take(max_rows - checked)
        for ((index, row) in rows.withIndex()) {
            when (is_locked(row)) {
                true -> return true
                null -> unknown = true
                false -> Unit
            }
            if (stop()) {
                val has_more = index < page.rows.lastIndex || has_next_page
                return if (unknown || has_more) null else false
            }
        }
        checked += page.rows.size
        if (!has_next_page) break
        after = next
    }
    return if (unknown) null else false
}
