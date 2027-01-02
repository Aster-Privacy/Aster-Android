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

import org.astermail.android.crypto.StorageWriteKey
import org.astermail.android.BuildConfig
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import org.astermail.android.R
import java.security.MessageDigest
import java.security.SecureRandom
import org.astermail.android.crypto.ScheduledContentTag
import org.astermail.android.crypto.AccountFieldRead
import org.astermail.android.crypto.AesGcm
import org.astermail.android.crypto.PasswordKdf
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import org.astermail.android.api.ApiError
import org.astermail.android.api.mail.BulkLabelRequest
import org.astermail.android.api.mail.PhishingReportRequest
import org.astermail.android.api.mail.BulkPatchMetadataItem
import org.astermail.android.api.mail.BulkPatchMetadataRequest
import org.astermail.android.api.mail.BulkScopeFilter
import org.astermail.android.api.mail.BulkScopeRequest
import org.astermail.android.api.mail.BulkScopeResponse
import org.astermail.android.api.mail.BulkTagRequest
import org.astermail.android.api.mail.CreateAttachmentRequestBody
import org.astermail.android.api.mail.CreateMailItemRequest
import org.astermail.android.api.mail.MailApi
import org.astermail.android.api.mail.MailItem
import org.astermail.android.api.mail.MailItemMetadata
import org.astermail.android.api.mail.MailUserStatsResponse
import org.astermail.android.api.mail.PatchMetadataRequest
import org.astermail.android.api.mail.SpamSenderRequest
import org.astermail.android.api.mail.ThreadMessageItem
import org.astermail.android.api.mail.ThreadWithMessages
import org.astermail.android.api.labels.LabelsApi
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.mail.ratchet.PinIdentity
import org.astermail.android.mail.ratchet.PostQuantumCoverage
import org.astermail.android.mail.ratchet.expand_pq_identity_secret
import org.astermail.android.mail.ratchet.recipient_lookup_address
import org.astermail.android.mail.ratchet.recipient_lookup_username
import org.astermail.android.mail.ratchet.trim_lookup_address
import org.astermail.android.api.preferences.UserPreferences
import org.astermail.android.api.scheduled.CreateScheduledRequest
import org.astermail.android.api.scheduled.ScheduledApi
import org.astermail.android.api.scheduled.ScheduledDetailResponse
import org.astermail.android.api.scheduled.ScheduledSummary
import org.astermail.android.api.send.ExternalAttachmentPayload
import org.astermail.android.api.send.ExternalSendRequest
import org.astermail.android.api.send.QueueEmailRequest
import org.astermail.android.api.send.SendApi
import org.astermail.android.api.send.SendAttachmentPayload
import org.astermail.android.api.send.SimpleSendRequest
import org.astermail.android.api.send.SimpleSendResponse
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.astermail.android.api.keys.ExternalKeyInfo
import org.astermail.android.crypto.ClientPgpCopies
import org.astermail.android.crypto.ClientPgpCopyOutcome
import org.astermail.android.crypto.RecipientEncryption
import org.astermail.android.crypto.RecipientEncryptionRules
import org.astermail.android.crypto.SentEncryptionEvidenceRules
import org.astermail.android.crypto.SentEncryptionScope
import org.astermail.android.crypto.CryptoNative
import org.astermail.android.crypto.DetachedSignature
import org.astermail.android.crypto.ExternalPgpKeyCodec
import org.astermail.android.crypto.PgpDecryptor
import org.astermail.android.crypto.PgpEncryptor
import org.astermail.android.crypto.PgpSigner
import org.astermail.android.crypto.ProtectedMimeAttachment
import org.astermail.android.crypto.ProtectedMimeBuilder
import org.astermail.android.crypto.ProtectedMimeInput
import org.astermail.android.notifications.UndoSendWorker
import org.astermail.android.storage.PreferencesCacheStore
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.outbox.PendingSendDao
import org.astermail.android.storage.outbox.PendingSendEntity
import org.astermail.android.storage.search.MessageBodyDao
import org.astermail.android.storage.search.MessageBodyEntity
import org.astermail.android.storage.search.MessageBodyIndexEntity
import org.astermail.android.storage.search.ThreadSnapshotDao
import org.astermail.android.storage.search.ThreadSnapshotEntity
import org.astermail.android.storage.search.message_body_cache_limit
import org.astermail.android.storage.search.thread_snapshot_cache_limit

enum class PendingSendOutcome { SENT, GONE, RETRY, FAILED, DEFERRED, WAIT_FOR_NETWORK, LOCKED }

class TransientSendException : Exception("send retry pending")

class MixedRecipientsPasswordException : Exception("message password with internal recipients")

const val MIXED_SEND_QUEUE_DELAY_SECONDS = 1

const val MIXED_SEND_STATUS_POLLS = 8

const val MIXED_SEND_STATUS_POLL_MS = 1_250L

class QueuedSendFailedException : Exception("queued send did not go out")

class QueuedSendUnconfirmedException : Exception("queued send not confirmed yet")

class WeakMessagePasswordException(message: String) : Exception(message)

class EncryptionRequiredException(message: String) : Exception(message)

class ExternalKeyChangedException(message: String) : Exception(message)

class ExternalKeyPinUnavailableException(message: String) : Exception(message)

class EncryptionSettingUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

fun has_mixed_recipients(recipients: List<String>): Boolean {
    val addresses = recipients.filter { it.isNotBlank() }
    return addresses.any { is_internal_recipient(it) } && addresses.any { !is_internal_recipient(it) }
}

internal fun split_display_address(raw: String): Pair<String, String>? {
    val trimmed = raw.trim()
    val angle = trimmed.indexOf('<')
    val close = if (angle >= 0) trimmed.indexOf('>', angle + 1) else -1
    if (angle < 0 || close <= angle) return null
    val name = trimmed.substring(0, angle).trim().trim('"')
    val email = trimmed.substring(angle + 1, close).trim()
    return name to email
}

internal fun parse_envelope_from_field(obj: org.json.JSONObject): Pair<String, String> {
    val (name, email) = parse_envelope_from_value(obj)
    val flat_email = envelope_text(obj, "from_email")
    val flat_name = envelope_text(obj, "from_name")
    val resolved_email = email.ifBlank { flat_email }
    val resolved_name = name.ifBlank {
        if (flat_name.equals(resolved_email, ignoreCase = true)) "" else flat_name
    }
    return resolved_name to resolved_email
}

private fun envelope_text(obj: org.json.JSONObject, key: String): String =
    if (obj.isNull(key)) "" else obj.optString(key, "").trim()

private fun parse_envelope_from_value(obj: org.json.JSONObject): Pair<String, String> {
    val from_obj = obj.optJSONObject("from")
    if (from_obj != null) {
        return envelope_text(from_obj, "name") to envelope_text(from_obj, "email")
    }
    val from_str = envelope_text(obj, "from")
    if (from_str.isBlank()) return "" to ""
    split_display_address(from_str)?.let { return it }
    if (from_str.contains('@')) return "" to from_str
    return from_str to ""
}

class SentCopyAttachmentException(val failed_count: Int) :
    Exception("sent copy attachments not stored")

fun bounded_retry_outcome(attempt: Int): PendingSendOutcome =
    if (attempt >= SEND_RETRY_MAX_ATTEMPTS) PendingSendOutcome.DEFERRED else PendingSendOutcome.RETRY

private const val SEND_RETRY_QUIET_ATTEMPTS = 2
internal const val SEND_RETRY_MAX_ATTEMPTS = 8
private val RECIPIENT_LOOKUP_RETRY_DELAYS_MS = listOf(200L, 600L)
internal const val SEND_OFFLINE_MAX_AGE_MS = 3L * 24 * 60 * 60 * 1000

fun should_wait_for_network(err: Throwable?, is_permanent: Boolean, created_at_ms: Long, now_ms: Long): Boolean =
    !is_permanent && is_connectivity_failure(err) && now_ms - created_at_ms < SEND_OFFLINE_MAX_AGE_MS

fun should_wait_for_key_lookup(err: Throwable?, created_at_ms: Long, now_ms: Long): Boolean =
    (is_connectivity_failure(err) || has_cause(err) { it is java.io.IOException }) &&
        now_ms - created_at_ms < SEND_OFFLINE_MAX_AGE_MS

private const val DRAIN_PAUSE_WAIT_MS = 15_000L
private const val STATUS_PENDING = "pending"
private const val STATUS_FAILED = "failed"
private const val STATUS_SENDING = "sending"
private const val STATUS_UNDONE = "undone"
private const val SEND_FAILURE_PREFS = "outbox_send_failures"
private const val SEND_FAILURE_REASON_PREFIX = "reason_"
private const val SEND_FAILURE_HELD_PREFIX = "held_"
private const val SEND_FAILURE_KEY_PREFIX = "reviewkey_"
private const val SEND_FAILURE_ACKNOWLEDGED_KEY = "acknowledged"
private const val SENDING_CLAIM_STALE_MS = 5 * 60 * 1000L
private const val MAX_ATTACHMENT_META_BATCH_SIZE = 50
private const val MAX_ATTACHMENT_META_CACHE_SIZE = 200

internal const val RATCHET_PENDING_MARKER = "\u0000aster_ratchet_pending"
private val thread_decrypt_dispatcher = Dispatchers.IO.limitedParallelism(
    Runtime.getRuntime().availableProcessors().coerceIn(4, 8),
)

private const val RATCHET_PREFETCH_CONCURRENCY = 8
private val ENVELOPE_OPEN_CONCURRENCY = (Runtime.getRuntime().availableProcessors() * 2).coerceIn(8, 32)
private const val RATCHET_PREFETCH_BUDGET_MS = 1_500L
private const val RATCHET_BACKFILL_BUDGET_MS = 60_000L
private const val RATCHET_INLINE_TIMEOUT_MS = 6_000L
private const val SENDER_KEY_FETCH_TIMEOUT_MS = 4_000L
private const val OUTBOX_FILE_REF_PREFIX = "@file:"
private const val EMPTY_ATTACHMENTS_JSON = "[]"
private const val OUTBOX_FILE_KEY_PREFS = "aster_outbox_file_key"
private const val OUTBOX_FILE_KEY = "file_key"
private const val SENT_FOLDER_TOKEN_ATTEMPTS = 3
private const val SENT_FOLDER_TOKEN_RETRY_MS = 350L
private const val SENT_FOLDER_TOKEN_MATERIAL = "folder:sent"
private const val SENT_FOLDER_RESOLVE_TIMEOUT_MS = 20_000L
private const val SEND_KEY_WAIT_MS = 30_000L
private const val SENDER_ALIAS_BACKFILL_PAGE_SIZE = 100
private const val SENDER_ALIAS_BACKFILL_CHUNK = 200
private const val SENDER_ALIAS_BACKFILL_MAX_PAGES = 500
private const val SENDER_ALIAS_BACKFILL_MAX_ATTEMPTS = 3
private const val UNDO_SAFETY_DRAFT_TIMEOUT_MS = 12_000L
private const val UNDO_RESTORE_DRAFT_WAIT_MS = 10_000L
private const val LOCAL_DRAFT_MAP_LIMIT = 500
private const val METADATA_PATCH_ATTEMPTS = 3
private const val METADATA_PATCH_RETRY_DELAY_MS = 400L
private const val DRAFT_UPDATE_CONFLICT_RETRIES = 2
private const val DRAFT_SENT_HASH_LIMIT = 8
private const val DRAFT_BASE_MAP_LIMIT = 200
private const val DRAFT_MOVE_MAX_HOPS = 5
private const val HELD_DRAFT_LIMIT = 20
const val HELD_DRAFTS_DIR_NAME = "held_drafts"
private const val UNDO_DRAFT_VERSION_PREFS = "outbox_undo_draft_versions"
private const val METADATA_PATCH_BATCH_SIZE = 100
private const val METADATA_RESOLVE_CONCURRENCY = 8
private const val BULK_SCOPE_COMPLETION_ATTEMPTS = 10
internal const val SCOPE_ID_PAGE_SIZE = 500
internal const val SCOPE_ID_MAX = 50_000
private const val SCOPE_ID_MAX_PAGES = 200
private const val BULK_SCOPE_COMPLETION_DELAY_MS = 750L
private const val BULK_SCOPE_MAX_ROUNDS = 1_000
internal const val SNOOZE_BULK_LIMIT = 100
internal const val PERMANENT_DELETE_BULK_LIMIT = 100
internal const val BULK_SCOPE_ID_LIMIT = 1_000
private val cached_custom_categories_json = kotlinx.serialization.json.Json {
    ignoreUnknownKeys = true
}

private val SYSTEM_FOLDER_IDS = setOf("inbox", "sent", "drafts", "starred", "trash", "spam", "archive", "scheduled", "snoozed")
internal const val ENVELOPE_KEY_CACHE_MAX_ENTRIES = 512
private const val SCHEDULED_KEY_VERSION = "astermail-scheduled-v1"
private val ACTIVE_SCHEDULED_STATUSES = setOf("pending", "sending", "failed")
private const val ENVELOPE_HEAL_COOLDOWN_MS = 5L * 60L * 1000L
private const val ENVELOPE_HEAL_FORCED_WINDOW_MS = 30_000L
private const val ENVELOPE_HEAL_RECENT_CHANGE_MS = 10_000L
private const val MAX_SIGNED_ATTACHMENT_BYTES = 11L * 1024L * 1024L

private data class SignedMimePayload(
    val mime_base64: String,
    val signature: String,
    val micalg: String,
)

class IndexWalkPage(
    val items: List<InboxItem>,
    val bodies: Map<String, MessageBodyIndexEntity> = emptyMap(),
)

data class DecryptedEnvelope(
    val subject: String,
    val body_text: String,
    val body_html: String?,
    val from_name: String,
    val from_email: String,
    val to: List<Pair<String, String>>,
    val cc: List<Pair<String, String>>,
    val bcc: List<Pair<String, String>> = emptyList(),
    val sent_at: String?,
    val raw_headers: List<Pair<String, String>> = emptyList(),
    val list_unsubscribe: String? = null,
    val sender_verification: String? = null,
    val is_undecryptable: Boolean = false,
    val is_unauthenticated: Boolean = false,
    val is_unconfirmed_sender: Boolean = false,
    val pgp_encrypted: Boolean = false,
    val pgp_signature: org.astermail.android.crypto.PgpSignatureStatus =
        org.astermail.android.crypto.PgpSignatureStatus.NONE,
    val draft_attachments: List<ExternalAttachmentPayload> = emptyList(),
    val is_decrypt_pending: Boolean = false,
    val sent_encryption_scope: SentEncryptionScope? = null,
    val is_pgp_placeholder: Boolean = false,
    val ratchet_verified: Boolean = false,
    val signed_sender_name: String? = null,
    val own_sealed: Boolean = false,
    val details_sealed: Boolean = false,
    val send_options: DraftSendOptions = DraftSendOptions(),
)

const val PGP_ENCRYPTED_MESSAGE_HEADER = "-----BEGIN PGP MESSAGE-----"

fun merge_pgp_signature(
    current: org.astermail.android.crypto.PgpSignatureStatus,
    incoming: org.astermail.android.crypto.PgpSignatureStatus,
): org.astermail.android.crypto.PgpSignatureStatus {
    val rank = { status: org.astermail.android.crypto.PgpSignatureStatus ->
        when (status) {
            org.astermail.android.crypto.PgpSignatureStatus.INVALID -> 0
            org.astermail.android.crypto.PgpSignatureStatus.NONE -> 1
            org.astermail.android.crypto.PgpSignatureStatus.UNVERIFIED -> 2
            org.astermail.android.crypto.PgpSignatureStatus.VALID -> 3
        }
    }
    return if (rank(incoming) < rank(current)) incoming else current
}

const val ASTER_SUBJECT_BUNDLE_MARKER = "ASTER_BUNDLE_V2"

const val BUNDLE_MARKER_DELIMITER = '\u0001'

const val ASTER_SUBJECT_BUNDLE_PREFIX =
    "$BUNDLE_MARKER_DELIMITER$ASTER_SUBJECT_BUNDLE_MARKER$BUNDLE_MARKER_DELIMITER"

const val ASTER_GHOST_ALIAS_DOMAIN = "realiased.me"

val ASTER_INTERNAL_DOMAINS =
    listOf(
        "astermail.org",
        "aster.cx",
        "aster.me",
        "astermail.me",
        "astermail.net",
        ASTER_GHOST_ALIAS_DOMAIN,
    )

fun is_internal_recipient(email: String): Boolean =
    is_aster_domain_recipient(email) || HostedRecipientDirectory.is_hosted(email)

internal data class SubjectBundle(
    val subject: String?,
    val body: String,
    val details: SealedMessageDetails? = null,
    val attachment_manifest: org.json.JSONArray? = null,
    val details_unusable: Boolean = false,
)

private fun unescape_json_char(escape: Char): Char = when (escape) {
    'b' -> '\b'
    'f' -> 12.toChar()
    'n' -> '\n'
    'r' -> '\r'
    't' -> '\t'
    else -> escape
}

private data class LenientJsonString(val value: String, val next_index: Int)

private fun read_lenient_json_string(text: String, open_quote_index: Int): LenientJsonString? {
    if (open_quote_index >= text.length || text[open_quote_index] != '"') return null
    val value = StringBuilder()
    var index = open_quote_index + 1
    while (index < text.length) {
        val char = text[index]
        if (char == '"') return LenientJsonString(value.toString(), index + 1)
        if (char != '\\') {
            value.append(char)
            index += 1
            continue
        }
        if (index + 1 >= text.length) break
        val escape = text[index + 1]
        if (escape == 'u') {
            val code = if (index + 6 <= text.length) text.substring(index + 2, index + 6) else ""
            if (code.length == 4 && code.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) {
                value.append(code.toInt(16).toChar())
                index += 6
                continue
            }
            value.append(escape)
            index += 2
            continue
        }
        value.append(unescape_json_char(escape))
        index += 2
    }
    return LenientJsonString(value.toString(), text.length)
}

private fun scan_bundle_payload(payload: String): SubjectBundle? {
    val open_brace = payload.indexOf('{')
    if (open_brace == -1) return null

    var subject: String? = null
    var body: String? = null
    var index = open_brace + 1

    while (index < payload.length) {
        val key_quote = payload.indexOf('"', index)
        if (key_quote == -1) break
        val key = read_lenient_json_string(payload, key_quote) ?: break
        val colon = payload.indexOf(':', key.next_index)
        if (colon == -1) break
        var value_start = colon + 1
        while (value_start < payload.length && payload[value_start].isWhitespace()) value_start += 1
        if (value_start >= payload.length) break
        if (payload[value_start] != '"') {
            val comma = payload.indexOf(',', value_start)
            if (comma == -1) break
            index = comma + 1
            continue
        }
        val value = read_lenient_json_string(payload, value_start) ?: break
        if (key.value == "s") subject = value.value
        if (key.value == "b") body = value.value
        if (subject != null && body != null) break
        index = value.next_index
    }

    if (body == null) return null
    return SubjectBundle(subject, body)
}

private const val MAX_SUBJECT_BUNDLE_DEPTH = 8
private const val ATTACHMENT_LIST_FIELD = "attachment_manifest"
private const val ATTACHMENT_COUNT_FIELD = "attachment_count"
private const val DETAILS_FIELD = "details"

private fun unusable_attachment_list(): org.json.JSONArray = org.json.JSONArray().put(org.json.JSONObject.NULL)

private fun declared_attachment_list(bundle: org.json.JSONObject): org.json.JSONArray? {
    val list = bundle.opt(ATTACHMENT_LIST_FIELD)
    if (list == null) return if (bundle.has(ATTACHMENT_COUNT_FIELD)) unusable_attachment_list() else null
    return list as? org.json.JSONArray ?: unusable_attachment_list()
}

private fun unwrap_subject_bundle_layer(text: String): SubjectBundle? {
    val marker_index = text.indexOf(ASTER_SUBJECT_BUNDLE_MARKER)
    if (marker_index == -1) return null

    val start_index = if (marker_index > 0 && text[marker_index - 1] == BUNDLE_MARKER_DELIMITER) {
        marker_index - 1
    } else {
        marker_index
    }
    if (!is_body_framing_only(text.substring(0, start_index))) return null

    var payload_index = marker_index + ASTER_SUBJECT_BUNDLE_MARKER.length
    if (payload_index < text.length && text[payload_index] == BUNDLE_MARKER_DELIMITER) {
        payload_index += 1
    }

    val payload = text.substring(payload_index)
    try {
        val obj = org.json.JSONObject(payload)
        val s = obj.opt("s")
        val b = obj.opt("b")
        if (s is String && b is String) {
            val details = parse_sealed_details(obj.opt(DETAILS_FIELD))
            return SubjectBundle(
                s,
                b,
                details,
                declared_attachment_list(obj),
                details_unusable = details == null && !obj.isNull(DETAILS_FIELD),
            )
        }
    } catch (_: Throwable) {
    }
    val scanned = (scan_bundle_payload(payload) ?: SubjectBundle(null, payload))
        .copy(details_unusable = payload.contains("\"$DETAILS_FIELD\""))
    if (!payload.contains("\"$ATTACHMENT_LIST_FIELD\"") && !payload.contains("\"$ATTACHMENT_COUNT_FIELD\"")) return scanned
    return scanned.copy(attachment_manifest = unusable_attachment_list())
}

internal fun extract_subject_bundle(body: String): SubjectBundle {
    if (body.isEmpty()) return SubjectBundle(null, body)

    var subject: String? = null
    var details: SealedMessageDetails? = null
    var attachment_manifest: org.json.JSONArray? = null
    var details_unusable = false
    var current = body
    var unwrapped = false

    for (depth in 0 until MAX_SUBJECT_BUNDLE_DEPTH) {
        val layer = unwrap_subject_bundle_layer(current) ?: break
        if (depth == 0) {
            details = layer.details
            attachment_manifest = layer.attachment_manifest
            details_unusable = layer.details_unusable
        }
        if (subject.isNullOrEmpty()) subject = layer.subject
        current = layer.body
        unwrapped = true
    }

    if (!unwrapped) return SubjectBundle(null, body)
    return SubjectBundle(subject, current, details, attachment_manifest, details_unusable)
}

data class InboxItem(
    val id: String,
    val thread_token: String?,
    val thread_message_count: Int,
    val sender_name: String,
    val sender_email: String,
    val subject: String,
    val preview: String,
    val timestamp: String,
    val is_read: Boolean,
    val is_starred: Boolean,
    val is_encrypted: Boolean,
    val has_attachments: Boolean,
    val is_trashed: Boolean,
    val is_archived: Boolean,
    val is_spam: Boolean,
    val labels: List<String>,
    val tag_tokens: List<String> = emptyList(),
    val category: String = "primary",
    val received_on: String? = null,
    val display_sender_name: String? = null,
    val display_sender_email: String? = null,
    val to_addresses: List<String> = emptyList(),
    val recipient_names: List<String> = emptyList(),
    val recipient_addresses: List<String> = emptyList(),
    val routing_token: String? = null,
    val is_undecryptable: Boolean = false,
    val raw_item: MailItem,
    val is_decrypt_pending: Boolean = false,
    val sender_verification: String? = null,
    val has_unseen_reaction: Boolean = false,
    val is_pgp_placeholder: Boolean = false,
    val is_envelope_missing: Boolean = false,
    val is_envelope_settling: Boolean = false,
    val is_thread_carried: Boolean = false,
)

class MetadataUndecryptableException : IllegalStateException("metadata cannot be decrypted on this device")

class DraftSessionClosedException : IllegalStateException("draft session closed")

class HeldUndoDraftChangedException : IllegalStateException("draft changed since undo")

class DraftDecryptionException : IllegalStateException("draft could not be opened")

private class DraftFormRefusedException : IllegalStateException("draft form refused")

private class EnvelopeKeysMissingException : IllegalStateException("all envelope keys failed")

data class CategoryWrite(
    val item: MailItem,
    val prior_category: String?,
    val prior_pinned: Boolean,
)

data class AttachmentMeta(
    val filename: String,
    val content_type: String,
    val session_key: String,
    val content_id: String? = null,
    val size_bytes: Long? = null,
    val is_placeholder: Boolean = false,
    val is_unverified: Boolean = false,
    val verification_failed: Boolean = false,
    val is_plain_details: Boolean = false,
)

data class DecryptedReaction(
    val reaction_mail_item_id: String,
    val emoji: String,
    val reactor_email: String,
    val is_own: Boolean = false,
    val is_unseen: Boolean = false,
)

data class ThreadMessageDecrypted(
    val id: String,
    val sender_name: String,
    val sender_email: String,
    val to_label: String,
    val timestamp: String,
    val body_text: String,
    val body_html: String?,
    val is_encrypted: Boolean,
    val is_read: Boolean,
    val raw_item: ThreadMessageItem,
    val to_addresses: List<String> = emptyList(),
    val cc_addresses: List<String> = emptyList(),
    val bcc_addresses: List<String> = emptyList(),
    val has_attachments: Boolean = false,
    val raw_headers: List<Pair<String, String>> = emptyList(),
    val is_undecryptable: Boolean = false,
    val is_sealed_to_missing_keys: Boolean = false,
    val subject: String = "",
    val display_sender_name: String? = null,
    val display_sender_email: String? = null,
    val is_body_pending: Boolean = false,
    val pgp_encrypted: Boolean = false,
    val pgp_signature: org.astermail.android.crypto.PgpSignatureStatus =
        org.astermail.android.crypto.PgpSignatureStatus.NONE,
    val draft_attachments: List<DraftAttachmentFile> = emptyList(),
    val sender_verification: String? = null,
    val pending_send_at_ms: Long? = null,
    val sent_encryption_scope: SentEncryptionScope? = null,
    val is_trashed: Boolean = false,
    val is_pgp_placeholder: Boolean = false,
    val e2e_verified: Boolean = false,
    val signed_sender_name: String? = null,
    val own_sealed: Boolean = false,
    val sealed_sent_at: String? = null,
    val send_options: DraftSendOptions = DraftSendOptions(),
)

class ScheduledDraftCopyException(cause: Throwable? = null) : Exception(cause)

@Singleton
class MailRepository @Inject constructor(
    private val mail_api: MailApi,
    private val send_api: SendApi,
    private val snooze_api: org.astermail.android.api.snooze.SnoozeApi,
    private val labels_api: LabelsApi,
    private val keys_api: org.astermail.android.api.keys.KeysApi,
    private val session_key_store: SessionKeyStore,
    private val scheduled_api: ScheduledApi,
    private val ratchet_decryptor: org.astermail.android.mail.ratchet.RatchetDecryptor,
    private val ratchet_encryptor: org.astermail.android.mail.ratchet.RatchetEncryptor,
    private val ratchet_plaintext_cache: org.astermail.android.mail.ratchet.RatchetPlaintextCache,
    private val system_folder_bootstrap: SystemFolderBootstrap,
    private val pending_send_dao_provider: dagger.Lazy<PendingSendDao>,
    private val message_body_dao_provider: dagger.Lazy<MessageBodyDao>,
    private val thread_snapshot_dao_provider: dagger.Lazy<ThreadSnapshotDao>,
    @ApplicationContext private val context: Context,
    private val auth_repository: dagger.Lazy<org.astermail.android.auth.AuthRepository>,
    private val pending_action_queue_provider: dagger.Lazy<PendingMailActionQueue>? = null,
    private val encryption_api_provider: dagger.Lazy<org.astermail.android.api.encryption.EncryptionApi>? = null,
    private val storage_rekey_service_provider: dagger.Lazy<org.astermail.android.crypto.storage_rotation.StorageRekeyService>? = null,
    private val external_pgp_key_store_provider: dagger.Lazy<org.astermail.android.crypto.ExternalPgpKeyStore>? = null,
    private val contacts_repository_provider: dagger.Lazy<org.astermail.android.contacts.ContactsRepository>? = null,
    private val identity_pins_provider: dagger.Lazy<org.astermail.android.mail.ratchet.RatchetIdentityPinStore>? = null,
    private val address_directory_provider: dagger.Lazy<org.astermail.android.mail.ratchet.AddressIdentityDirectory>? = null,
    private val body_index_dao_provider: dagger.Lazy<org.astermail.android.storage.search.MessageBodyIndexDao>? = null,
    private val external_key_pins_provider: dagger.Lazy<ExternalKeyPinSource>? = null,
) {
    private val external_pgp_key_store: org.astermail.android.crypto.ExternalPgpKeyStore?
        get() = external_pgp_key_store_provider?.get()

    private val pending_action_queue: PendingMailActionQueue?
        get() = pending_action_queue_provider?.get()

    private val drain_mutex = Mutex()

    private val drain_holds = java.util.concurrent.atomic.AtomicInteger(0)

    suspend fun pause_pending_drain() {
        drain_holds.incrementAndGet()
        kotlinx.coroutines.withTimeoutOrNull(DRAIN_PAUSE_WAIT_MS) { drain_mutex.withLock { } }
    }

    fun resume_pending_drain() {
        if (drain_holds.decrementAndGet() <= 0) {
            drain_holds.set(0)
            if (pending_action_queue?.has_pending(current_account_id()) == true) pending_action_queue?.schedule_drain()
        }
    }

    val pending_actions: kotlinx.coroutines.flow.StateFlow<List<PendingMailAction>>?
        get() = pending_action_queue?.actions

    val network_online: kotlinx.coroutines.flow.StateFlow<Boolean>?
        get() = pending_action_queue?.online

    fun is_network_available(): Boolean = pending_action_queue?.is_network_available() != false

    fun pending_actions_for_current_account(): List<PendingMailAction> =
        pending_action_queue?.for_account(current_account_id()).orEmpty()

    suspend fun clear_pending_actions(account_id: String) {
        forget_held_drafts(account_id)
        pending_action_queue?.clear_account(account_id)
    }

    private suspend fun <T> run_or_queue(
        kind: PendingActionKind,
        payload: PendingActionPayload,
        queued_value: T,
        block: suspend () -> Result<T>,
    ): Result<T> {
        val queue = pending_action_queue ?: return block()
        val account = current_account_id()?.takeIf { it.isNotBlank() } ?: return block()
        queue.await_loaded()
        if (queue.for_account(account).any { !it.kind.is_contact } || !queue.is_network_available()) {
            queue.enqueue(account, kind, payload)
            return Result.success(queued_value)
        }
        val result = try {
            block()
        } catch (error: Throwable) {
            Result.failure(error)
        }
        val error = result.exceptionOrNull() ?: return result
        if (error is CancellationException) {
            if (error !is TimeoutCancellationException || !currentCoroutineContext().isActive) throw error
        }
        if (!is_transient_failure(error)) return result
        queue.enqueue(account, kind, payload)
        return Result.success(queued_value)
    }

    private suspend fun run_or_queue_set(
        kind: PendingActionKind,
        payload: PendingActionPayload,
        block: suspend () -> Set<String>,
    ): Set<String> = run_or_queue(kind, payload, emptySet<String>()) { runCatching { block() } }
        .getOrElse { error ->
            if (error is CancellationException) throw error
            payload.ids.toSet()
        }

    suspend fun drain_pending_actions(): PendingDrainOutcome {
        val queue = pending_action_queue ?: return PendingDrainOutcome.Done
        return drain_mutex.withLock { drain_locked(queue) }
    }

    private suspend fun drain_locked(queue: PendingMailActionQueue): PendingDrainOutcome {
        queue.await_loaded()
        val account = current_account_id()?.takeIf { it.isNotBlank() } ?: return PendingDrainOutcome.Done
        val blocked_lanes = mutableSetOf<Boolean>()
        while (true) {
            if (drain_holds.get() > 0 || current_account_id() != account) return PendingDrainOutcome.Done
            val next = queue.for_account(account).firstOrNull { it.kind.is_contact !in blocked_lanes }
                ?: return if (blocked_lanes.isEmpty()) PendingDrainOutcome.Done else PendingDrainOutcome.Retry
            if (!next.kind.is_contact && pending_action_expired(next, System.currentTimeMillis())) {
                queue.complete(next.id)
                continue
            }
            val step = if (next.kind.is_contact) {
                drain_contact_action(queue, account, next)
            } else {
                settle_pending_action(queue, next, replay_guarded(next))
            }
            when (step) {
                PendingDrainStep.Next -> Unit
                PendingDrainStep.Stop -> return PendingDrainOutcome.Done
                PendingDrainStep.Blocked -> blocked_lanes.add(next.kind.is_contact)
            }
        }
    }

    private enum class PendingDrainStep { Next, Stop, Blocked }

    private suspend fun replay_guarded(action: PendingMailAction): Result<*> = try {
        replay_pending_action(action)
    } catch (error: Throwable) {
        if (error is CancellationException && !currentCoroutineContext().isActive) throw error
        Result.failure<Unit>(error)
    }

    private suspend fun settle_pending_action(
        queue: PendingMailActionQueue,
        action: PendingMailAction,
        result: Result<*>,
    ): PendingDrainStep {
        val error = result.exceptionOrNull()
        if (error is ApiError.UnauthorizedError) return PendingDrainStep.Stop
        if (error == null || !is_transient_failure(error) || pending_action_exhausted(action, error)) {
            queue.complete(action.id)
            return PendingDrainStep.Next
        }
        if (pending_action_counts_attempt(error)) queue.record_attempt(action.id)
        return PendingDrainStep.Blocked
    }

    private suspend fun drain_contact_action(
        queue: PendingMailActionQueue,
        account: String,
        action: PendingMailAction,
    ): PendingDrainStep {
        val contacts = contacts_repository_provider?.get()
        if (contacts == null) {
            queue.complete(action.id)
            return PendingDrainStep.Next
        }
        return contacts.with_op_lock {
            val fresh = queue.for_account(account).firstOrNull { it.id == action.id } ?: return@with_op_lock PendingDrainStep.Next
            val result = try {
                contacts.replay_pending_op(account, fresh)
            } catch (error: Throwable) {
                if (error is CancellationException && !currentCoroutineContext().isActive) throw error
                Result.failure<Unit>(error)
            }
            settle_pending_action(queue, fresh, result)
        }
    }

    fun identity_key_events(): kotlinx.coroutines.flow.StateFlow<Long> = session_key_store.identity_key_events()

    fun has_identity_key(): Boolean = !session_key_store.get_identity_key().isNullOrBlank()

    fun session_locked(): Boolean = runCatching { session_key_store.is_locked() }.getOrDefault(false)

    fun key_readiness_events(): kotlinx.coroutines.flow.Flow<Long> = kotlinx.coroutines.flow.combine(
        session_key_store.identity_key_events(),
        session_key_store.account_keys_ready_events(),
        session_key_store.key_material_events(),
        external_key_events(),
    ) { identity, account, material, external -> identity + account + material + external }

    private fun external_key_events(): kotlinx.coroutines.flow.Flow<Long> =
        runCatching { external_pgp_key_store?.load_events() }.getOrNull() ?: kotlinx.coroutines.flow.flowOf(0L)

    fun keys_settled(): Boolean = session_key_store.keys_settled()

    suspend fun await_decrypt_keys(timeout_ms: Long): Boolean = await_keys_settled(
        settled = { session_key_store.keys_settled() },
        locked = { session_key_store.is_locked() },
        timeout_ms = timeout_ms,
    )

    suspend fun settle_pending_rows(items: List<InboxItem>): Map<String, InboxItem> =
        withContext(Dispatchers.IO) {
            val raw = items.filter(::is_envelope_pending_row)
                .map { it.raw_item }
                .filterNot { it.encrypted_envelope.isNullOrBlank() }
            if (raw.isEmpty()) return@withContext emptyMap()
            decrypt_items_batch(raw).visible.associateBy { it.id }
        }

    suspend fun drain_pending_actions_now() {
        val queue = pending_action_queue ?: return
        if (!queue.has_pending(current_account_id())) return
        if (!queue.is_network_available()) return
        if (drain_pending_actions() == PendingDrainOutcome.Retry) queue.schedule_drain()
    }

    private suspend fun replay_each(ids: List<String>, block: suspend (String) -> Result<*>): Result<Unit> {
        for (id in ids) {
            val error = block(id).exceptionOrNull() ?: continue
            if (error is CancellationException || is_transient_failure(error) || error is ApiError.UnauthorizedError) {
                return Result.failure(error)
            }
        }
        return Result.success(Unit)
    }

    private suspend fun replay_membership(block: suspend () -> Set<String>): Result<Unit> =
        runCatching { block() }.map { }

    private suspend fun replay_pending_action(action: PendingMailAction): Result<*> {
        val payload = action.payload
        val ids = payload.ids
        val patch = payload.value == PENDING_PATCH_MODE
        val token = payload.token
        return when (action.kind) {
            PendingActionKind.archive -> archive_now(ids, emptyList(), payload.threads)
            PendingActionKind.unarchive -> unarchive_now(ids, emptyList(), payload.threads)
            PendingActionKind.trash -> trash_now(ids, emptyList(), payload.threads, payload.covered.toSet())
            PendingActionKind.restore_trash -> restore_trash_now(ids)
            PendingActionKind.mark_spam -> mark_spam_now(ids, emptyList(), payload.threads)
            PendingActionKind.unmark_spam -> unmark_spam_now(ids, payload.threads)
            PendingActionKind.mark_read,
            PendingActionKind.mark_unread -> {
                val read = action.kind == PendingActionKind.mark_read
                when {
                    patch -> replay_each(ids) { mark_read_now(it, read) }
                    read -> mark_read_bulk_now(ids)
                    else -> mark_unread_bulk_now(ids)
                }
            }
            PendingActionKind.mark_thread_read -> replay_each(payload.threads) { mark_thread_read_all_now(it) }
            PendingActionKind.star,
            PendingActionKind.unstar -> {
                val starred = action.kind == PendingActionKind.star
                if (patch) replay_each(ids) { toggle_star_now(it, starred) } else star_bulk_now(ids, starred)
            }
            PendingActionKind.star_scope ->
                payload.folder?.let { star_scope_now(it, payload.value == "true") } ?: Result.success(Unit)
            PendingActionKind.pin -> replay_each(ids) { toggle_pin_now(it, true) }
            PendingActionKind.unpin -> replay_each(ids) { toggle_pin_now(it, false) }
            PendingActionKind.snooze -> snooze_bulk_now(ids, payload.value.orEmpty())
            PendingActionKind.unsnooze -> unsnooze_bulk_now(ids).map { }
            PendingActionKind.add_label -> when {
                token == null -> Result.success(Unit)
                patch -> replay_each(ids) { add_label_to_item_now(it, token, payload.moved_from_sent) }
                else -> replay_membership { add_label_bulk_now(ids, token, payload.moved_from_sent, payload.include_thread) }
            }
            PendingActionKind.remove_label -> when {
                token == null -> Result.success(Unit)
                patch -> replay_each(ids) { remove_label_from_item_now(it, token) }
                else -> replay_membership { remove_label_bulk_now(ids, token) }
            }
            PendingActionKind.add_tag -> when {
                token == null -> Result.success(Unit)
                patch -> replay_each(ids) { add_tag_to_item_now(it, token) }
                else -> replay_membership { add_tag_bulk_now(ids, token) }
            }
            PendingActionKind.remove_tag -> when {
                token == null -> Result.success(Unit)
                patch -> replay_each(ids) { remove_tag_from_item_now(it, token) }
                else -> replay_membership { remove_tag_bulk_now(ids, token) }
            }
            PendingActionKind.move_to_folder ->
                if (token == null) Result.success(Unit)
                else replay_membership { move_to_folder_bulk_now(ids, token, payload.from_token, payload.moved_from_sent) }
            PendingActionKind.scope_action -> {
                val folder = payload.folder
                val scope_action = payload.value
                if (folder == null || scope_action == null) Result.success(Unit)
                else bulk_scope_action_now(folder, scope_action)
            }
            PendingActionKind.delete_permanent ->
                if (ids.size == 1) delete_permanent_now(ids.first()) else bulk_delete_permanent_now(ids)
            PendingActionKind.delete_draft -> replay_each(ids) { delete_draft_now(it) }
            PendingActionKind.empty_trash -> empty_trash_now()
            PendingActionKind.empty_spam -> empty_spam_now()
            PendingActionKind.report_spam_senders -> runCatching { report_spam_senders_now(ids) }
            PendingActionKind.remove_spam_senders -> runCatching { remove_spam_senders_now(ids) }
            PendingActionKind.save_draft -> replay_save_draft(action)
            PendingActionKind.contact_create,
            PendingActionKind.contact_update,
            PendingActionKind.contact_delete -> Result.success(Unit)
        }
    }

    @Volatile
    private var pending_send_dao_cache: SealedPendingSendDao? = null

    private suspend fun pending_send_dao(): SealedPendingSendDao =
        pending_send_dao_cache ?: SealedPendingSendDao(org.astermail.android.di.database_open_gate.await("pending send", pending_send_dao_provider)) { outbox_file_cipher }
            .also { pending_send_dao_cache = it }

    private suspend fun message_body_dao(): MessageBodyDao =
        org.astermail.android.di.database_open_gate.await("message bodies", message_body_dao_provider)

    suspend fun cached_message_body(id: String): Pair<String, String?>? = withContext(Dispatchers.IO) {
        if (is_locally_expired(id)) {
            drop_cached_copies(listOf(id))
            return@withContext null
        }
        val row = runCatching { message_body_dao().get(id) }.getOrNull() ?: return@withContext null
        if (row.body_text.isBlank() && row.body_html.isNullOrBlank()) return@withContext null
        if (is_cached_pgp_placeholder(row.body_text, row.body_html)) null else row.body_text to row.body_html
    }

    private fun is_cached_pgp_placeholder(body_text: String, body_html: String?): Boolean {
        if (!body_html.isNullOrBlank()) return false
        val placeholder = runCatching { context.getString(R.string.pgp_encrypted_body) }.getOrNull()
        return !placeholder.isNullOrBlank() && body_text == placeholder
    }

    suspend fun cached_message_bodies(ids: List<String>): Map<String, Pair<String, String?>> =
        withContext(Dispatchers.IO) {
            if (ids.isEmpty()) return@withContext emptyMap()
            val rows = runCatching { message_body_dao().get_many(ids.filterNot { is_locally_expired(it) }) }.getOrNull().orEmpty()
            rows.filterNot { it.body_text.isBlank() && it.body_html.isNullOrBlank() }
                .filterNot { is_cached_pgp_placeholder(it.body_text, it.body_html) }
                .associate { it.id to (it.body_text to it.body_html) }
        }

    private suspend fun thread_snapshot_dao(): ThreadSnapshotDao =
        org.astermail.android.di.database_open_gate.await("thread snapshots", thread_snapshot_dao_provider)

    suspend fun cached_thread_messages(thread_token: String): List<ThreadMessageDecrypted>? =
        withContext(Dispatchers.IO) {
            val row = runCatching { thread_snapshot_dao().get(thread_token) }.getOrNull()
                ?: return@withContext null
            val parsed = runCatching {
                thread_snapshot_json.decodeFromString<List<thread_snapshot_message>>(row.payload)
            }.getOrNull() ?: return@withContext null
            val expired = parsed.filter { is_locally_expired(it.id, it.expires_at) }
            if (expired.isNotEmpty()) {
                drop_cached_copies(expired.map { it.id })
                return@withContext null
            }
            parsed.map { thread_message_of(it) }
                .takeIf { messages ->
                    messages.isNotEmpty() &&
                        messages.none { is_cached_pgp_placeholder(it.body_text, it.body_html) }
                }
        }

    private class thread_snapshot_ids(val cached_at: Long, val message_ids: Set<String>)

    private val thread_snapshot_id_cache = java.util.concurrent.ConcurrentHashMap<String, thread_snapshot_ids>()

    private suspend fun cached_snapshot_message_ids(thread_tokens: List<String>): Map<String, Set<String>> {
        if (thread_tokens.isEmpty()) return emptyMap()
        val stamps = runCatching { thread_snapshot_dao().stamps(thread_tokens) }.getOrNull() ?: return emptyMap()
        val present = stamps.mapTo(HashSet()) { it.thread_token }
        thread_tokens.filterNot { it in present }.forEach { thread_snapshot_id_cache.remove(it) }
        val result = HashMap<String, Set<String>>()
        for (stamp in stamps) {
            val known = thread_snapshot_id_cache[stamp.thread_token]
            val ids = if (known != null && known.cached_at == stamp.cached_at) {
                known.message_ids
            } else {
                load_snapshot_message_ids(stamp.thread_token) ?: continue
            }
            result[stamp.thread_token] = ids
        }
        return result
    }

    private suspend fun load_snapshot_message_ids(thread_token: String): Set<String>? {
        val row = runCatching { thread_snapshot_dao().get(thread_token) }.getOrNull() ?: return null
        val ids = runCatching {
            thread_snapshot_json.decodeFromString<List<thread_snapshot_message>>(row.payload).map { it.id }.toSet()
        }.getOrNull().orEmpty()
        thread_snapshot_id_cache[thread_token] = thread_snapshot_ids(row.cached_at, ids)
        return ids
    }

    private val offline_prefetch_mutex = kotlinx.coroutines.sync.Mutex()

    private val offline_prefetch_settled = java.util.concurrent.ConcurrentHashMap<String, Long>()

    suspend fun prefetch_threads_for_offline(items: List<InboxItem>, limit: Int = OFFLINE_PREFETCH_LIMIT) {
        if (org.astermail.android.api.network.low_network_state.extend_timeouts()) return
        if (pending_action_queue?.is_network_available() == false) return
        if (!offline_prefetch_mutex.tryLock()) return
        try {
            val now = System.currentTimeMillis()
            val targets = offline_prefetch_targets(items, offline_prefetch_settled, now, limit)
            val missing = withContext(Dispatchers.IO) {
                val cached = cached_snapshot_message_ids(targets.map { it.thread_token!! })
                targets.filterNot { item -> cached[item.thread_token!!]?.contains(item.id) == true }
            }
            if (missing.isEmpty()) return
            val gate = kotlinx.coroutines.sync.Semaphore(OFFLINE_PREFETCH_CONCURRENCY)
            coroutineScope {
                missing.forEach { item ->
                    launch(Dispatchers.IO) {
                        gate.acquire()
                        try {
                            val slow_link = org.astermail.android.api.network.low_network_state.extend_timeouts()
                            if (!slow_link && pending_action_queue?.is_network_available() != false) {
                                val fetched = kotlinx.coroutines.withTimeoutOrNull(OFFLINE_PREFETCH_TIMEOUT_MS) {
                                    fetch_thread(item.thread_token!!)
                                }
                                if (fetched?.getOrNull()?.none { it.is_content_unavailable() } == true) {
                                    offline_prefetch_settled[offline_prefetch_key(item)] = System.currentTimeMillis()
                                }
                            }
                        } finally {
                            gate.release()
                        }
                    }
                }
            }
        } finally {
            offline_prefetch_mutex.unlock()
        }
    }

    private data class CacheOwner(val user_id: String?, val epoch: Long)

    private fun current_cache_owner(): CacheOwner =
        CacheOwner(session_key_store.get_user_id(), session_key_store.account_session_epoch())

    private suspend fun store_for_owner(owner: CacheOwner, store: suspend () -> Unit) {
        if (current_cache_owner() != owner) return
        try {
            store()
        } finally {
            if (current_cache_owner() != owner) {
                withContext(kotlinx.coroutines.NonCancellable) {
                    clear_cached_message_bodies()
                    runCatching { body_index_dao_provider?.get()?.clear_all() }
                }
            }
        }
    }

    private suspend fun store_thread_snapshot(
        thread_token: String,
        messages: List<ThreadMessageDecrypted>,
    ) {
        if (messages.isEmpty() || messages.any { it.is_undecryptable || it.is_body_pending || it.is_pgp_placeholder }) return
        val payload = runCatching {
            thread_snapshot_json.encodeToString(messages.map { thread_snapshot_of(it).copy(expires_at = expiry_of(it.id)) })
        }.getOrNull() ?: return
        val cached_at = System.currentTimeMillis()
        runCatching {
            thread_snapshot_dao().upsert(
                ThreadSnapshotEntity(
                    thread_token = thread_token,
                    payload = payload,
                    cached_at = cached_at,
                ),
            )
            thread_snapshot_id_cache[thread_token] = thread_snapshot_ids(cached_at, messages.map { it.id }.toSet())
            thread_snapshot_dao().trim_to(thread_snapshot_cache_limit)
        }
    }

    suspend fun clear_cached_message_bodies() {
        thread_snapshot_id_cache.clear()
        offline_prefetch_settled.clear()
        runCatching { message_body_dao().clear_all() }
        runCatching { thread_snapshot_dao().clear_all() }
    }

    private suspend fun drop_cached_copies(ids: List<String>) {
        thread_snapshot_id_cache.clear()
        offline_prefetch_settled.clear()
        runCatching { thread_snapshot_dao().clear_all() }
        if (ids.isEmpty()) {
            runCatching { message_body_dao().clear_all() }
            return
        }
        ids.chunked(PERMANENT_DELETE_BULK_LIMIT).forEach { chunk ->
            runCatching { message_body_dao().delete_by_ids(chunk) }
        }
    }

    private suspend fun forget_deleted_messages(ids: List<String>) {
        drop_cached_copies(ids)
        if (ids.isEmpty()) return
        runCatching { ratchet_plaintext_cache.remove(ids) }
        val account = session_key_store.get_user_id() ?: return
        app_scope.launch { runCatching { forget_server_copies(account, ids) } }
    }

    private val server_forget_mutex = kotlinx.coroutines.sync.Mutex()

    private suspend fun forget_server_copies(account: String, ids: List<String>) {
        server_forget_mutex.withLock {
            val prefs = runCatching { context.getSharedPreferences("aster_escrow_forget", Context.MODE_PRIVATE) }.getOrNull()
            val stored = runCatching { prefs?.getStringSet(account, null)?.toList() }.getOrNull().orEmpty()
            val pending = (ids + stored).distinct()
            runCatching { prefs?.edit()?.putStringSet(account, pending.toSet())?.apply() }
            val done = ratchet_decryptor.forget_server_copies(pending) { session_key_store.get_user_id() == account }
            if (done) runCatching { prefs?.edit()?.remove(account)?.apply() }
        }
    }

    suspend fun store_body_index(messages: List<ThreadMessageDecrypted>, processed_ids: Collection<String> = emptyList()) {
        val dao = body_index_dao_provider?.let { org.astermail.android.di.database_open_gate.await("body index", it) } ?: return
        val now = System.currentTimeMillis()
        val rows = body_index_rows(messages, InboundAttachmentKeyStore::filenames, now)
        val seen = rows.mapTo(HashSet()) { it.message_id }
        val unavailable = messages.filter { it.is_content_unavailable() }.mapTo(HashSet()) { it.id }
        val placeholders = placeholder_index_rows(processed_ids.filterNot { it in seen || it in unavailable }, now)
        runCatching { dao.replace_all(rows + placeholders) }
    }

    suspend fun index_thread_bodies(
        thread_token: String,
        expected_ids: Collection<String>,
        on_bodies: ((Map<String, String>) -> Unit)? = null,
    ): Result<Int> = runCatching {
        val owner = current_cache_owner()
        val response = mail_api.get_thread_messages(thread_token)
        withContext(Dispatchers.IO) {
            val decrypted = response.messages.distinctBy { it.id }.map { msg ->
                async(thread_decrypt_dispatcher) { decrypt_thread_message(msg) }
            }.awaitAll()
            store_for_owner(owner) { store_body_index(decrypted, expected_ids) }
            if (on_bodies != null) {
                val expected = expected_ids.toHashSet()
                val bodies = decrypted.asSequence()
                    .filter { it.id in expected }
                    .filterNot { it.is_undecryptable || it.is_body_pending || it.is_pgp_placeholder }
                    .mapNotNull { message -> message.body_html?.takeIf { it.isNotBlank() }?.let { message.id to it } }
                    .toMap()
                if (bodies.isNotEmpty()) runCatching { on_bodies(bodies) }
            }
            decrypted.size
        }
    }

    suspend fun thread_body_index_rows(
        thread_token: String,
        expected_ids: Collection<String>,
        on_bodies: ((Map<String, String>) -> Unit)? = null,
    ): List<org.astermail.android.storage.search.MessageBodyIndexEntity> {
        val cached = cached_thread_messages(thread_token)
        val ready_ids = cached.orEmpty()
            .filterNot { it.is_body_pending || it.is_pgp_placeholder }
            .mapTo(HashSet()) { it.id }
        val messages = if (cached != null && snapshot_covers(ready_ids, expected_ids)) {
            cached
        } else {
            val response = mail_api.get_thread_messages(thread_token)
            withContext(Dispatchers.Default) {
                response.messages.distinctBy { it.id }.map { msg ->
                    async(thread_decrypt_dispatcher) { decrypt_thread_message(msg) }
                }.awaitAll()
            }
        }
        return withContext(Dispatchers.Default) {
            if (on_bodies != null) {
                val expected = expected_ids.toHashSet()
                val bodies = messages.asSequence()
                    .filter { it.id in expected }
                    .filterNot { it.is_undecryptable || it.is_body_pending || it.is_pgp_placeholder }
                    .mapNotNull { message -> message.body_html?.takeIf { it.isNotBlank() }?.let { message.id to it } }
                    .toMap()
                if (bodies.isNotEmpty()) runCatching { on_bodies(bodies) }
            }
            body_index_thread_rows(messages, expected_ids, InboundAttachmentKeyStore::filenames, System.currentTimeMillis())
        }
    }

    suspend fun store_body_index_rows(rows: List<org.astermail.android.storage.search.MessageBodyIndexEntity>) {
        if (rows.isEmpty()) return
        val dao = body_index_dao_provider?.let { org.astermail.android.di.database_open_gate.await("body index", it) } ?: return
        withContext(Dispatchers.IO) { dao.replace_all(rows) }
    }

    fun cached_user_preferences(): UserPreferences? {
        val account_key = session_key_store.get_user_id()?.takeIf { it.isNotBlank() } ?: return null
        val raw = runCatching {
            PreferencesCacheStore(context).read(account_key)
        }.getOrNull() ?: return null
        return runCatching {
            cached_custom_categories_json.decodeFromString(UserPreferences.serializer(), raw)
        }.getOrNull()
    }

    private suspend fun store_message_bodies(messages: List<ThreadMessageDecrypted>) {
        store_body_index(messages)
        val now = System.currentTimeMillis()
        val rows = messages.filterNot { it.is_undecryptable || it.is_body_pending || it.is_pgp_placeholder }
            .filterNot { it.body_text.isBlank() && it.body_html.isNullOrBlank() }
            .map {
                MessageBodyEntity(
                    id = it.id,
                    body_text = it.body_text,
                    body_html = it.body_html,
                    built_key = 0L,
                    built_html = null,
                    cached_at = now,
                )
            }
        if (rows.isEmpty()) return
        runCatching {
            message_body_dao().upsert_all(rows)
            message_body_dao().trim_to(message_body_cache_limit)
        }
    }

    @Volatile
    private var custom_categories: List<org.astermail.android.api.preferences.CustomCategoryRule> =
        emptyList()

    @Volatile
    private var custom_categories_set = false

    fun set_custom_categories(
        rules: List<org.astermail.android.api.preferences.CustomCategoryRule>,
    ): Boolean {
        custom_categories_set = true
        val sanitized = sanitize_custom_categories(rules)
        if (custom_categories == sanitized) return false
        custom_categories = sanitized
        return true
    }

    @Volatile
    private var learned_category_entries: List<org.astermail.android.api.preferences.LearnedCategorySender> =
        emptyList()

    @Volatile
    private var learned_category_map: Map<String, String> = emptyMap()

    @Volatile
    private var learn_from_category_moves: Boolean = true

    @Volatile
    private var learned_categories_set = false

    val learned_category_senders: List<org.astermail.android.api.preferences.LearnedCategorySender>
        get() = learned_category_entries

    val is_learning_from_category_moves: Boolean
        get() = learn_from_category_moves

    fun set_learned_categories(
        enabled: Boolean,
        entries: List<org.astermail.android.api.preferences.LearnedCategorySender>,
    ): Boolean {
        learned_categories_set = true
        learn_from_category_moves = enabled
        val sanitized = org.astermail.android.api.preferences.sanitize_learned_category_senders(entries)
        if (learned_category_entries == sanitized) return false
        learned_category_entries = sanitized
        learned_category_map = learned_category_lookup(sanitized)
        return true
    }

    fun ensure_custom_categories_loaded() {
        if (custom_categories_set && learned_categories_set) return
        val account_key = session_key_store.get_user_id()?.takeIf { it.isNotBlank() } ?: return
        val raw = runCatching {
            PreferencesCacheStore(context).read(account_key)
        }.getOrNull() ?: return
        val cached = runCatching {
            cached_custom_categories_json.decodeFromString(
                UserPreferences.serializer(),
                raw,
            )
        }.getOrNull() ?: return
        if (!custom_categories_set) set_custom_categories(cached.custom_categories.orEmpty())
        if (!learned_categories_set) {
            set_learned_categories(cached.learn_from_category_moves, cached.learned_category_senders)
        }
    }

    fun cached_avatar_preferences(): Pair<Boolean, Boolean>? {
        val account_key = session_key_store.get_user_id()?.takeIf { it.isNotBlank() } ?: return null
        val raw = runCatching {
            PreferencesCacheStore(context).read(account_key)
        }.getOrNull() ?: return null
        val cached = runCatching {
            cached_custom_categories_json.decodeFromString(
                UserPreferences.serializer(),
                raw,
            )
        }.getOrNull() ?: return null
        return cached.show_profile_pictures to cached.low_network_mode
    }

    fun cached_encrypt_by_default(): Boolean? {
        val account_key = session_key_store.get_user_id()?.takeIf { it.isNotBlank() } ?: return null
        val raw = runCatching {
            PreferencesCacheStore(context).read(account_key)
        }.getOrNull() ?: return null
        return runCatching {
            cached_custom_categories_json.decodeFromString(
                UserPreferences.serializer(),
                raw,
            ).encrypt_emails
        }.getOrNull()
    }

    internal var local_require_encryption_override: (() -> Boolean?)? = null

    fun cached_require_encryption(): Boolean? {
        local_require_encryption_override?.let { return it() }
        val account_key = session_key_store.get_user_id()?.takeIf { it.isNotBlank() } ?: return null
        val raw = runCatching {
            PreferencesCacheStore(context).read(account_key)
        }.getOrNull() ?: return null
        return runCatching {
            cached_custom_categories_json.decodeFromString(
                UserPreferences.serializer(),
                raw,
            ).require_encryption
        }.getOrNull()
    }

    private val last_known_encrypt_by_default = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private val last_known_alias_pgp = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private suspend fun alias_pgp_allowed(): Boolean {
        val account = current_account_id()?.takeIf { it.isNotBlank() }
        val fresh = try {
            encryption_api_provider?.get()?.get_encryption_settings()?.alias_pgp_enabled
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        if (fresh == null) return account?.let { last_known_alias_pgp[it] } == true
        if (account != null && current_account_id() == account) last_known_alias_pgp[account] = fresh
        return fresh
    }

    suspend fun public_key_export_for(sender_email: String?): org.astermail.android.crypto.PublicKeyExport? {
        val primary = session_key_store.get_user_email()
        val sender = sender_email?.takeIf { it.isNotBlank() } ?: primary ?: return null
        val export = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            org.astermail.android.crypto.build_public_key_export(session_key_store.get_identity_key(), sender)
        } ?: return null
        if (sends_as_primary_for_alias_policy(sender, primary)) return export
        return export.takeIf { alias_pgp_allowed() }
    }

    suspend fun encrypt_by_default_setting(): Boolean? {
        val account = current_account_id()?.takeIf { it.isNotBlank() }
        val api = encryption_api_provider?.get()
        val fresh = if (api == null) {
            null
        } else {
            try {
                api.get_encryption_settings().encrypt_by_default
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }
        if (fresh != null) {
            if (account != null && current_account_id() == account) last_known_encrypt_by_default[account] = fresh
            return fresh
        }
        return account?.let { last_known_encrypt_by_default[it] } ?: cached_encrypt_by_default()
    }

    val custom_categories_fingerprint: Int
        get() = (custom_categories.toString() + "|" + learned_category_map.toSortedMap().toString()).hashCode()

    @Volatile
    private var conversation_grouping: Boolean = true

    val is_conversation_grouping_enabled: Boolean
        get() = conversation_grouping

    fun set_conversation_grouping(enabled: Boolean): Boolean {
        if (conversation_grouping == enabled) return false
        conversation_grouping = enabled
        return true
    }

    private val pbkdf2_key_cache = BoundedKeyCache(ENVELOPE_KEY_CACHE_MAX_ENTRIES)
    private val identity_key_cache = BoundedKeyCache(ENVELOPE_KEY_CACHE_MAX_ENTRIES)
    private val account_key_capabilities = org.astermail.android.crypto.AccountKeyCapabilities(
        { keys_api.get_account_key_format_writes() },
    )
    private val account_data_writer = org.astermail.android.crypto.AccountDataWriter(
        session_key_store,
        account_key_capabilities,
    )
    private val ratchet_undecryptable_at = RatchetFailureMemo()
    private val envelope_heal_mutex = kotlinx.coroutines.sync.Mutex()
    @Volatile private var last_envelope_heal_at = 0L
    @Volatile private var last_envelope_heal_changed = false
    @Volatile private var last_envelope_heal_session = -1L
    @Volatile private var forced_envelope_heal_until = 0L
    @Volatile private var cached_kek_candidates: List<ByteArray>? = null
    @Volatile private var cached_kek_source: List<String>? = null
    private class MetadataKeySet(
        val source: String,
        val keys: List<ByteArray>,
        val has_write_key: Boolean,
        val public_indices: Set<Int> = emptySet(),
    )
    @Volatile private var cached_metadata: MetadataKeySet? = null

    private class DecryptBatchSnapshot(val legacy_retired: Boolean)

    private val decrypt_batch_snapshot = ThreadLocal<DecryptBatchSnapshot?>()

    private fun mail_legacy_retired_now(): Boolean =
        decrypt_batch_snapshot.get()?.legacy_retired ?: session_key_store.mail_legacy_retired()
    @Volatile private var cached_sent_folder_token: String? = null
    private val draft_item_cache =
        java.util.Collections.synchronizedMap(
            object : LinkedHashMap<String, org.astermail.android.api.mail.DraftItem>(16, 0.75f, true) {
                override fun removeEldestEntry(
                    eldest: MutableMap.MutableEntry<String, org.astermail.android.api.mail.DraftItem>?,
                ): Boolean = size > 120
            },
        )
    private val draft_save_mutex = kotlinx.coroutines.sync.Mutex()
    private val draft_session_ids = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val draft_versions = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val draft_bases = java.util.concurrent.ConcurrentHashMap<String, DraftBase>()
    private val opened_drafts = java.util.concurrent.ConcurrentHashMap<String, DraftBase>()
    private val copied_draft_ids = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val closed_draft_sessions = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val retiring_draft_ids = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val _draft_changes = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val draft_changes: kotlinx.coroutines.flow.SharedFlow<Unit> = _draft_changes

    fun get_user_email(): String? = session_key_store.get_user_email().also {
        org.astermail.android.security.SenderTrustStore.set_primary_address(it)
    }

    fun current_account_id(): String? = session_key_store.get_user_id()

    private val held_draft_epoch = java.util.concurrent.atomic.AtomicLong()
    private val held_draft_sign_outs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val held_draft_live_marks = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun held_mark_key(account_id: String): String = account_id.trim().lowercase()

    internal fun send_owner_holds(send_owner: String?): Boolean {
        if (send_owner == null) return true
        val owner = send_owner.trim().takeIf { it.isNotEmpty() } ?: return false
        val epoch = held_draft_epoch.get()
        val live = session_key_store.get_user_id()?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (!org.astermail.android.auth.same_account(owner, live)) return false
        held_draft_live_marks.merge(held_mark_key(owner), epoch) { old, new -> maxOf(old, new) }
        return true
    }

    fun mark_account_live(account_id: String) {
        send_owner_holds(account_id)
    }

    private fun held_drafts_allowed(owner: String): Boolean {
        val key = held_mark_key(owner)
        return (held_draft_live_marks[key] ?: 0L) >= (held_draft_sign_outs[key] ?: 0L)
    }

    private val _visible_order = kotlinx.coroutines.flow.MutableStateFlow<List<String>>(emptyList())
    val visible_order: kotlinx.coroutines.flow.StateFlow<List<String>> = _visible_order

    fun set_visible_order(ids: List<String>) {
        if (_visible_order.value != ids) _visible_order.value = ids
    }

    data class PendingUndoSend(
        val started_at_ms: Long,
        val duration_ms: Long,
        val draft_id: String?,
        val to: List<String>,
        val cc: List<String>,
        val bcc: List<String>,
        val subject: String,
        val body_html: String,
        val sender_email: String?,
        val sender_display_name: String?,
        val attachment_names: List<String>,
        val attachment_types: List<String>,
        val attachment_sizes: List<Long>,
        val undo: () -> Unit,
    )

    private val app_scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default,
    )
    private val _pending_undo_send = kotlinx.coroutines.flow.MutableStateFlow<PendingUndoSend?>(null)
    val pending_undo_send: kotlinx.coroutines.flow.StateFlow<PendingUndoSend?> = _pending_undo_send
    private val _send_result_events = kotlinx.coroutines.flow.MutableSharedFlow<Result<Unit>>(extraBufferCapacity = 8)
    val send_result_events: kotlinx.coroutines.flow.SharedFlow<Result<Unit>> = _send_result_events
    private val _sent_message_events = kotlinx.coroutines.flow.MutableSharedFlow<String?>(extraBufferCapacity = 8)
    val sent_message_events: kotlinx.coroutines.flow.SharedFlow<String?> = _sent_message_events
    private val optimistic_send_store = OptimisticSendStore()
    val optimistic_sends: kotlinx.coroutines.flow.StateFlow<List<OptimisticSend>> = optimistic_send_store.sends
    private val _undo_restored_drafts = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
    val undo_restored_drafts: kotlinx.coroutines.flow.SharedFlow<String> = _undo_restored_drafts
    private val _undo_send_too_late = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val undo_send_too_late: kotlinx.coroutines.flow.SharedFlow<Unit> = _undo_send_too_late
    private val _undo_send_held = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val undo_send_held: kotlinx.coroutines.flow.SharedFlow<Unit> = _undo_send_held
    val reaction_holds: ReactionHoldQueue = ReactionHoldQueue(app_scope) { session_key_store.get_user_id() }
    private val late_safety_draft_waiters =
        java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<String>>()
    private val undo_fallback_pending_ids = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<String, Boolean>(),
    )

    fun <T> durable_async(block: suspend () -> T): kotlinx.coroutines.Deferred<T> =
        app_scope.async { block() }

    fun notify_send_success(mail_item_id: String? = null) {
        _send_result_events.tryEmit(Result.success(Unit))
        _sent_message_events.tryEmit(mail_item_id?.takeIf { it.isNotBlank() })
        org.astermail.android.billing.ReviewPrompt.record_send(context)
    }
    private val _send_problem = kotlinx.coroutines.flow.MutableStateFlow(false)
    val send_problem: kotlinx.coroutines.flow.StateFlow<Boolean> = _send_problem
    private val _failed_send_count = kotlinx.coroutines.flow.MutableStateFlow(0)
    val failed_send_count: kotlinx.coroutines.flow.StateFlow<Int> = _failed_send_count
    private val _failed_send_notice = kotlinx.coroutines.flow.MutableStateFlow<FailedSendNotice?>(null)
    val failed_send_notice: kotlinx.coroutines.flow.StateFlow<FailedSendNotice?> = _failed_send_notice

    fun clear_send_problem() {
        _send_problem.value = false
    }

    private val _new_mail_events = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val new_mail_events: kotlinx.coroutines.flow.SharedFlow<Unit> = _new_mail_events

    fun signal_new_mail() {
        _new_mail_events.tryEmit(Unit)
    }

    private val outbox_json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val undo_canceled_ids = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<String, Boolean>(),
    )
    private val undo_canceled_prefs by lazy {
        context.getSharedPreferences("aster_outbox_undo", android.content.Context.MODE_PRIVATE)
    }

    private fun is_undo_canceled(pending_id: String): Boolean {
        if (undo_canceled_ids.contains(pending_id)) return true
        return runCatching { undo_canceled_prefs.getBoolean(pending_id, false) }.getOrDefault(false)
    }

    private fun clear_undo_canceled(pending_id: String): Boolean {
        val was_canceled = is_undo_canceled(pending_id)
        undo_canceled_ids.remove(pending_id)
        runCatching { undo_canceled_prefs.edit().remove(pending_id).commit() }
        return was_canceled
    }

    private val sent_folder_prefs by lazy {
        context.getSharedPreferences("aster_sent_folder", android.content.Context.MODE_PRIVATE)
    }

    private fun sent_folder_prefs_key(): String = session_key_store.get_user_id() ?: "anonymous"

    private val own_authored_prefs: android.content.SharedPreferences? by lazy {
        runCatching {
            context.getSharedPreferences(OWN_AUTHORED_PREFS, android.content.Context.MODE_PRIVATE)
        }.getOrNull()
    }

    private val own_authored_writes = java.util.concurrent.atomic.AtomicInteger()

    private fun own_authored_key(mail_item_id: String): String? =
        session_key_store.get_user_id()?.takeIf { it.isNotBlank() }?.let { "$it:$mail_item_id" }

    private fun remember_own_authored(mail_item_id: String?) {
        if (mail_item_id.isNullOrBlank()) return
        InboundAttachmentKeyStore.note_own_authored(mail_item_id)
        val prefs = own_authored_prefs ?: return
        runCatching {
            val key = own_authored_key(mail_item_id) ?: return
            if (prefs.contains(key)) return
            prefs.edit().putLong(key, System.currentTimeMillis()).apply()
            if (own_authored_writes.incrementAndGet() % OWN_AUTHORED_PRUNE_EVERY == 0) prune_own_authored(prefs)
        }
    }

    private fun prune_own_authored(prefs: android.content.SharedPreferences) {
        val entries = prefs.all
        if (entries.size <= OWN_AUTHORED_MAX_ENTRIES) return
        val editor = prefs.edit()
        entries.entries
            .sortedBy { (it.value as? Long) ?: 0L }
            .take(entries.size - OWN_AUTHORED_MAX_ENTRIES)
            .forEach { editor.remove(it.key) }
        editor.apply()
    }

    private val seal_mark_prefs: android.content.SharedPreferences? by lazy {
        runCatching {
            context.getSharedPreferences(SEAL_MARK_PREFS, android.content.Context.MODE_PRIVATE)
        }.getOrNull()
    }

    private val seal_mark_writes = java.util.concurrent.atomic.AtomicInteger()

    @Volatile
    private var seal_marks_partial: Boolean? = null

    private fun seal_marks_incomplete(): Boolean {
        seal_marks_partial?.let { return it }
        val prefs = seal_mark_prefs ?: return false
        val partial = runCatching {
            if (!prefs.contains(SEAL_MARK_SINCE_KEY)) {
                prefs.edit().putLong(SEAL_MARK_SINCE_KEY, System.currentTimeMillis().coerceAtLeast(1L)).apply()
            }
            prefs.getLong(SEAL_MARK_SINCE_KEY, 0L) != 0L || prefs.getLong(SEAL_MARK_PRUNED_KEY, 0L) != 0L
        }.getOrDefault(true)
        seal_marks_partial = partial
        return partial
    }

    private fun is_seal_marked(mail_item_id: String): Boolean {
        val prefs = seal_mark_prefs ?: return false
        val key = own_authored_key(mail_item_id) ?: return false
        return runCatching { prefs.contains(key) }.getOrDefault(false)
    }

    private fun remember_seal_mark(mail_item_id: String) {
        val prefs = seal_mark_prefs ?: return
        runCatching {
            val key = own_authored_key(mail_item_id) ?: return
            if (prefs.contains(key)) return
            prefs.edit().putLong(key, System.currentTimeMillis()).apply()
            if (seal_mark_writes.incrementAndGet() % OWN_AUTHORED_PRUNE_EVERY == 0) prune_seal_marks(prefs)
        }
    }

    private fun prune_seal_marks(prefs: android.content.SharedPreferences) {
        val entries = prefs.all
        if (entries.size <= SEAL_MARK_MAX_ENTRIES) return
        val editor = prefs.edit()
        entries.entries
            .filter { it.key != SEAL_MARK_PRUNED_KEY && it.key != SEAL_MARK_SINCE_KEY }
            .sortedBy { (it.value as? Long) ?: 0L }
            .take(entries.size - SEAL_MARK_MAX_ENTRIES)
            .forEach { editor.remove(it.key) }
        editor.putLong(SEAL_MARK_PRUNED_KEY, Long.MAX_VALUE)
        editor.apply()
        seal_marks_partial = true
    }

    fun forget_seal_marks(user_id: String) {
        InboundAttachmentKeyStore.forget_seal_marks()
        if (user_id.isBlank()) return
        val prefs = seal_mark_prefs ?: return
        runCatching {
            val editor = prefs.edit()
            prefs.all.keys.filter { it.startsWith("$user_id:") }.forEach { editor.remove(it) }
            editor.apply()
        }
    }

    fun forget_own_authored(user_id: String) {
        if (user_id.isBlank()) return
        val prefs = own_authored_prefs ?: return
        runCatching {
            val prefixes = listOf("$user_id:", "anonymous:")
            val editor = prefs.edit()
            prefs.all.keys.filter { key -> prefixes.any { key.startsWith(it) } }.forEach { editor.remove(it) }
            editor.apply()
        }
    }

    private fun is_item_own_authored(mail_item_id: String?): Boolean {
        if (mail_item_id.isNullOrBlank()) return false
        if (InboundAttachmentKeyStore.is_own_authored(mail_item_id)) return true
        val prefs = own_authored_prefs ?: return false
        val key = own_authored_key(mail_item_id) ?: return false
        val known = runCatching { prefs.contains(key) }.getOrDefault(false)
        if (known) InboundAttachmentKeyStore.note_own_authored(mail_item_id)
        return known
    }

    enum class SenderAliasBackfillStatus { idle, running, done }

    private val _sender_alias_backfill_status = kotlinx.coroutines.flow.MutableStateFlow(SenderAliasBackfillStatus.idle)
    val sender_alias_backfill_status: kotlinx.coroutines.flow.StateFlow<SenderAliasBackfillStatus> =
        _sender_alias_backfill_status

    private val sender_alias_backfill_mutex = kotlinx.coroutines.sync.Mutex()

    private val sender_alias_backfill_prefs by lazy {
        context.getSharedPreferences("aster_sender_alias_backfill", android.content.Context.MODE_PRIVATE)
    }

    suspend fun release_acknowledged_identity(changes: List<org.astermail.android.mail.ratchet.IdentityChange>) {
        if (changes.isEmpty()) return
        ratchet_decryptor.release_acknowledged(changes)
    }

    suspend fun backfill_sender_alias(hash_by_address: Map<String, String>) {
        if (hash_by_address.isEmpty()) return
        val user_key = session_key_store.get_user_id() ?: return
        if (sender_alias_backfill_prefs.getBoolean(user_key, false)) {
            _sender_alias_backfill_status.value = SenderAliasBackfillStatus.done
            return
        }
        if (sender_alias_backfill_prefs.getInt("${user_key}_attempts", 0) >= SENDER_ALIAS_BACKFILL_MAX_ATTEMPTS) {
            mark_sender_alias_backfill_done(user_key)
            return
        }
        if (!sender_alias_backfill_mutex.tryLock()) return
        try {
            _sender_alias_backfill_status.value = SenderAliasBackfillStatus.running
            var cursor: String? = sender_alias_backfill_prefs.getString("${user_key}_cursor", null)
            var pages = 0
            do {
                val response = mail_api.list_messages(
                    limit = SENDER_ALIAS_BACKFILL_PAGE_SIZE,
                    cursor = cursor,
                    item_type = "sent",
                    group_by_thread = false,
                    skip_total = true,
                )
                val batch = decrypt_items_batch(response.items)
                val entries = batch.visible.mapNotNull { item ->
                    hash_by_address[item.sender_email.trim().lowercase()]?.let { hash ->
                        org.astermail.android.api.mail.SenderAliasBackfillItem(item.id, hash)
                    }
                }
                entries.chunked(SENDER_ALIAS_BACKFILL_CHUNK).forEach { chunk ->
                    mail_api.backfill_sender_alias(
                        org.astermail.android.api.mail.SenderAliasBackfillRequest(chunk),
                    )
                }
                cursor = response.next_cursor
                pages += 1
                sender_alias_backfill_prefs.edit().putString("${user_key}_cursor", cursor).commit()
            } while (response.has_more && cursor != null && pages < SENDER_ALIAS_BACKFILL_MAX_PAGES)
            mark_sender_alias_backfill_done(user_key)
        } catch (cancelled: CancellationException) {
            _sender_alias_backfill_status.value = SenderAliasBackfillStatus.idle
            throw cancelled
        } catch (error: Throwable) {
            val attempts = sender_alias_backfill_prefs.getInt("${user_key}_attempts", 0) + 1
            sender_alias_backfill_prefs.edit().putInt("${user_key}_attempts", attempts).commit()
            if (attempts >= SENDER_ALIAS_BACKFILL_MAX_ATTEMPTS) {
                mark_sender_alias_backfill_done(user_key)
            } else {
                _sender_alias_backfill_status.value = SenderAliasBackfillStatus.idle
            }
        } finally {
            sender_alias_backfill_mutex.unlock()
        }
    }

    private fun refreshed_sender_alias_hash(stored: String?, sender_email: String?): String? {
        if (stored.isNullOrBlank()) return stored
        val write = StorageWriteKey.write_key(session_key_store)
        val reads = runCatching { StorageWriteKey.read_keys(session_key_store) }.getOrDefault(emptyList())
        return try {
            runCatching {
                org.astermail.android.crypto.storage_rotation.current_sender_alias_hash(stored, sender_email, write, reads)
            }.getOrDefault(stored)
        } finally {
            write?.fill(0)
            reads.forEach { it.fill(0) }
        }
    }

    private fun mark_sender_alias_backfill_done(user_key: String) {
        sender_alias_backfill_prefs.edit()
            .putBoolean(user_key, true)
            .remove("${user_key}_cursor")
            .remove("${user_key}_attempts")
            .commit()
        _sender_alias_backfill_status.value = SenderAliasBackfillStatus.done
    }

    private suspend fun resolve_sent_folder_token(): String? {
        cached_sent_folder_token?.takeIf { it.isNotBlank() }?.let { return it }
        return kotlinx.coroutines.withTimeoutOrNull(SENT_FOLDER_RESOLVE_TIMEOUT_MS) {
            resolve_sent_folder_token_uncapped()
        }
    }

    private suspend fun resolve_sent_folder_token_uncapped(): String? {
        val stored = runCatching { sent_folder_prefs.getString(sent_folder_prefs_key(), null) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
        var last_error: Throwable? = null
        var listed_without_sent = false
        for (attempt in 0 until SENT_FOLDER_TOKEN_ATTEMPTS) {
            val labels = try {
                labels_api.list_labels(include_counts = false).labels
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                last_error = t
                null
            }
            if (labels != null) {
                val token = labels.firstOrNull { it.folder_type == "sent" }?.label_token
                if (!token.isNullOrBlank()) return remember_sent_folder_token(token)
                listed_without_sent = true
                break
            }
            if (attempt < SENT_FOLDER_TOKEN_ATTEMPTS - 1) {
                kotlinx.coroutines.delay(SENT_FOLDER_TOKEN_RETRY_MS)
            }
        }
        if (listed_without_sent) {
            val healed = try {
                system_folder_bootstrap.ensure_system_folders(attempts = 1)["sent"]
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                last_error = t
                null
            }
            if (!healed.isNullOrBlank()) return remember_sent_folder_token(healed)
        }
        if (stored != null) {
            cached_sent_folder_token = stored
            return stored
        }
        if (listed_without_sent) {
            derive_sent_folder_token()?.let { return remember_sent_folder_token(it) }
        }
        if (last_error != null && BuildConfig.DEBUG) {
            android.util.Log.w("MailRepository", "sent folder token unresolved", last_error)
        }
        return null
    }

    private fun remember_sent_folder_token(token: String): String {
        cached_sent_folder_token = token
        runCatching {
            sent_folder_prefs.edit().putString(sent_folder_prefs_key(), token).apply()
        }
        return token
    }

    private fun derive_sent_folder_token(): String? {
        val identity_key = session_key_store.get_identity_key()?.takeIf { it.isNotBlank() } ?: return null
        val material = (identity_key + SENT_FOLDER_TOKEN_MATERIAL).toByteArray(Charsets.UTF_8)
        val digest = MessageDigest.getInstance("SHA-256").digest(material)
        material.fill(0)
        return android.util.Base64.encodeToString(digest, android.util.Base64.NO_WRAP)
    }

    @Volatile
    private var registered_own_addresses: Set<String> = emptySet()

    fun set_own_addresses(addresses: Collection<String>) {
        registered_own_addresses = addresses
            .map { normalize_own_address(it) }
            .filter { it.isNotBlank() }
            .toSet()
        org.astermail.android.security.SenderTrustStore.set_own_addresses("registered", addresses)
        val directory = address_directory_provider?.get() ?: return
        val targets = registered_own_addresses.toList()
        if (targets.isEmpty()) return
        app_scope.launch {
            runCatching { directory.publish_address_entries(targets) }
                .onFailure { if (it is CancellationException) throw it }
        }
    }

    private val learned_own_by_account = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()

    private fun learned_account_key(): String =
        session_key_store.get_user_email()?.trim()?.lowercase().orEmpty()

    private fun learned_own_addresses(): Set<String> =
        learned_own_by_account[learned_account_key()] ?: emptySet()

    internal fun learn_own_addresses(candidates: Collection<String>, sender_email: String?): Boolean {
        val account = learned_account_key()
        if (account.isEmpty()) return false
        val known = ArrayList<String?>(registered_own_addresses)
        known.addAll(learned_own_addresses())
        known.add(sender_email)
        known.add(session_key_store.get_user_email())
        val accepted = org.astermail.android.mail.ratchet.accept_learned_own_addresses(candidates, known)
            .map { org.astermail.android.mail.ratchet.canonical_own_address_form(it) }
        val before = learned_own_addresses()
        val after = before + accepted
        if (after == before) return false
        learned_own_by_account[account] = after
        return true
    }

    internal fun is_own_address(address: String, sender_email: String?): Boolean {
        val known = ArrayList<String?>(registered_own_addresses)
        known.addAll(learned_own_addresses())
        known.add(sender_email)
        known.add(session_key_store.get_user_email())
        return org.astermail.android.mail.ratchet.matches_own_address(address, known)
    }

    private fun own_public_key(): String? =
        armored_public_key_from_private(session_key_store.get_identity_key())

    private val completed_pending_ids = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<String, Boolean>(),
    )

    private suspend fun adopt_late_safety_draft(pending_id: String, assigned_draft_id: String) {
        if (undo_fallback_pending_ids.remove(pending_id)) {
            delete_sent_draft(assigned_draft_id)
            return
        }
        late_safety_draft_waiters[pending_id]?.complete(assigned_draft_id)
        val row = runCatching { pending_send_dao().get_by_id(pending_id) }.getOrNull()
        when {
            row != null -> if (row.draft_id.isNullOrBlank()) {
                runCatching { pending_send_dao().update_draft_id(pending_id, assigned_draft_id) }
                if (pending_id in completed_pending_ids) delete_sent_draft(assigned_draft_id)
            }
            pending_id in completed_pending_ids -> delete_sent_draft(assigned_draft_id)
        }
    }

    private val outbox_attachments_dir: java.io.File by lazy {
        java.io.File(context.filesDir, "outbox_attachments").apply { mkdirs() }
    }

    internal var outbox_file_cipher_override: OutboxFileCipher? = null

    private val outbox_file_cipher: OutboxFileCipher
        get() = outbox_file_cipher_override ?: default_outbox_file_cipher

    private val default_outbox_file_cipher: OutboxFileCipher by lazy {
        val prefs by lazy { org.astermail.android.storage.SecurePrefs.open(context, OUTBOX_FILE_KEY_PREFS) }
        val key_store = OutboxFileKeyStore(
            read_encoded = { prefs.getString(OUTBOX_FILE_KEY, null) },
            write_encoded = { encoded -> prefs.edit().putString(OUTBOX_FILE_KEY, encoded).commit() },
            encode = { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) },
            decode = { runCatching { android.util.Base64.decode(it, android.util.Base64.NO_WRAP) }.getOrNull() },
        )
        OutboxFileCipher { key_store.key() }
    }

    internal fun seal_draft_file(name: String, plaintext: ByteArray): ByteArray =
        outbox_file_cipher.seal(name, plaintext)

    fun open_draft_file(path: String?, stored: ByteArray): ByteArray {
        if (!is_draft_attachment_path(context.cacheDir, path)) return stored
        return outbox_file_cipher.open(java.io.File(path!!).name, stored)
    }

    private fun stage_outbox_attachments(
        pending_id: String,
        attachments: List<ExternalAttachmentPayload>,
    ): String {
        if (attachments.isEmpty()) return EMPTY_ATTACHMENTS_JSON
        val file = java.io.File(outbox_attachments_dir, "$pending_id.json")
        val plaintext = outbox_json.encodeToString(attachments).toByteArray(Charsets.UTF_8)
        try {
            file.writeBytes(outbox_file_cipher.seal(file.name, plaintext))
        } finally {
            plaintext.fill(0)
        }
        return OUTBOX_FILE_REF_PREFIX + file.name
    }

    private fun load_outbox_attachments(attachments_json: String): List<ExternalAttachmentPayload> {
        if (attachments_json.startsWith(OUTBOX_FILE_REF_PREFIX)) {
            val name = attachments_json.removePrefix(OUTBOX_FILE_REF_PREFIX)
            val file = java.io.File(outbox_attachments_dir, name)
            if (!file.exists()) throw java.io.FileNotFoundException("staged outbox attachments missing: $name")
            val stored = file.readBytes()
            val plaintext = outbox_file_cipher.open(name, stored)
            try {
                val decoded: List<ExternalAttachmentPayload> =
                    outbox_json.decodeFromString(String(plaintext, Charsets.UTF_8))
                if (!OutboxFileCipher.is_sealed(stored)) {
                    reseal_outbox_file(file, outbox_file_cipher, plaintext)
                }
                return decoded
            } finally {
                plaintext.fill(0)
            }
        }
        return outbox_json.decodeFromString(attachments_json)
    }

    private fun delete_outbox_attachments(pending_id: String) {
        runCatching { java.io.File(outbox_attachments_dir, "$pending_id.json").delete() }
        forget_undo_draft_version(pending_id)
        runCatching { unpinned_key_acknowledgments.drop(pending_ack_scope(pending_id)) }
    }

    init {
        InboundAttachmentKeyStore.attach_seal_marks(
            lookup = { id -> is_seal_marked(id) },
            record = { id -> remember_seal_mark(id) },
            incomplete = { seal_marks_incomplete() },
        )
        LocalDraftActivity.attach { draft_id -> is_draft_in_use(draft_id) }
        ratchet_decryptor.use_lane_stripper { item_id -> strip_recovery_lanes(item_id) }
        app_scope.launch { runCatching { reconcile_pending_sends() } }
        app_scope.launch { runCatching { sweep_sent_drafts() } }
        org.astermail.android.storage.LockKeyHolder.add_open_listener {
            app_scope.launch { runCatching { reconcile_pending_sends() } }
            app_scope.launch { runCatching { drain_pending_actions_now() } }
        }
        app_scope.launch {
            val online = runCatching { network_online }.getOrNull() ?: return@launch
            online.drop(1).collect { up -> if (up) runCatching { retry_waiting_sends() } }
        }
    }

    suspend fun schedule_send_with_undo(
        to: List<String>,
        cc: List<String>,
        bcc: List<String>,
        subject: String,
        body_html: String,
        sender_email: String?,
        sender_display_name: String?,
        thread_token: String? = null,
        expires_at: String? = null,
        expiry_password: String? = null,
        attachments: List<ExternalAttachmentPayload> = emptyList(),
        sender_alias_hash: String? = null,
        suppress_branding: Boolean? = null,
        undo_seconds: Int,
        draft_id: String? = null,
        allow_non_post_quantum: Boolean = false,
        reply_to_id: String? = null,
        force_pgp: Boolean? = null,
        pgp_recipients: List<String> = emptyList(),
        ack_scope: String? = null,
        priority: String? = null,
        post_quantum_consent: Map<String, String> = emptyMap(),
        send_owner: String? = null,
        forward_source_id: String? = null,
        attach_public_key: Boolean? = null,
    ): Result<String> {
        if (!send_owner_holds(send_owner)) {
            return Result.failure(org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException(null))
        }
        val owner_id = send_owner?.trim() ?: session_key_store.get_user_id()
        val delay_ms = clamp_undo_send_seconds(undo_seconds) * 1000L
        val pending_id = java.util.UUID.randomUUID().toString()
        val started_at_ms = System.currentTimeMillis()
        add_optimistic_send(
            pending_id = pending_id,
            started_at_ms = started_at_ms,
            send_at_ms = started_at_ms + delay_ms,
            thread_token = thread_token,
            reply_to_id = reply_to_id,
            sender_email = sender_email,
            sender_display_name = sender_display_name,
            to = to,
            cc = cc,
            bcc = bcc,
            subject = subject,
            body_html = body_html,
            has_attachments = attachments.isNotEmpty(),
            attachments = optimistic_send_attachment_files(attachments),
            account_id = owner_id,
        )
        val persisted = app_scope.async {
            runCatching {
                persist_and_schedule_undo_send(
                    pending_id = pending_id,
                    to = to,
                    cc = cc,
                    bcc = bcc,
                    subject = subject,
                    body_html = body_html,
                    sender_email = sender_email,
                    sender_display_name = sender_display_name,
                    thread_token = thread_token,
                    expires_at = expires_at,
                    expiry_password = expiry_password,
                    attachments = attachments,
                    sender_alias_hash = sender_alias_hash,
                    suppress_branding = suppress_branding,
                    delay_ms = delay_ms,
                    draft_id = draft_id,
                    allow_non_post_quantum = allow_non_post_quantum,
                    reply_to_id = reply_to_id,
                    force_pgp = force_pgp,
                    pgp_recipients = pgp_recipients,
                    priority = priority,
                    post_quantum_consent = post_quantum_consent,
                    send_owner = owner_id,
                    forward_source_id = forward_source_id,
                    attach_public_key = attach_public_key,
                )
            }
        }
        val result = persisted.await()
        if (result.isFailure) {
            optimistic_send_store.remove(pending_id)
            delete_outbox_attachments(pending_id)
            runCatching { pending_send_dao().delete_by_id(pending_id) }
            return result
        }
        val queued_id = result.getOrThrow()
        unpinned_key_acknowledgments.move(ack_scope, pending_ack_scope(queued_id))
        if (queued_id != pending_id) optimistic_send_store.remove(pending_id)
        val pending = PendingUndoSend(
            started_at_ms = started_at_ms,
            duration_ms = delay_ms,
            draft_id = draft_id?.takeIf { it.isNotBlank() },
            to = to,
            cc = cc,
            bcc = bcc,
            subject = subject,
            body_html = body_html,
            sender_email = sender_email,
            sender_display_name = sender_display_name,
            attachment_names = attachments.map { it.filename },
            attachment_types = attachments.map { it.content_type },
            attachment_sizes = attachments.map { it.size_bytes },
            undo = { undo_pending_send(queued_id) },
        )
        _pending_undo_send.value = pending
        app_scope.launch {
            kotlinx.coroutines.delay(delay_ms)
            _pending_undo_send.compareAndSet(pending, null)
        }
        return result
    }

    suspend fun persist_and_schedule_undo_send(
        pending_id: String,
        to: List<String>,
        cc: List<String>,
        bcc: List<String>,
        subject: String,
        body_html: String,
        sender_email: String?,
        sender_display_name: String?,
        thread_token: String?,
        expires_at: String?,
        expiry_password: String?,
        attachments: List<ExternalAttachmentPayload>,
        sender_alias_hash: String?,
        suppress_branding: Boolean?,
        delay_ms: Long,
        draft_id: String?,
        allow_non_post_quantum: Boolean = false,
        reply_to_id: String? = null,
        force_pgp: Boolean? = null,
        pgp_recipients: List<String> = emptyList(),
        priority: String? = null,
        post_quantum_consent: Map<String, String> = emptyMap(),
        send_owner: String? = null,
        forward_source_id: String? = null,
        attach_public_key: Boolean? = null,
    ): String {
        if (!send_owner_holds(send_owner)) throw org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException(null)
        val owner_id = send_owner?.trim() ?: session_key_store.get_user_id()
        val already_queued = draft_id?.takeIf { it.isNotBlank() }?.let { existing_draft_id ->
            pending_rows_for_current_account()?.firstOrNull { queued ->
                queued.draft_id == existing_draft_id &&
                    queued.id != pending_id &&
                    queued.status != STATUS_FAILED &&
                    queued.status != STATUS_UNDONE
            }
        }
        if (already_queued != null) return already_queued.id
        val now = System.currentTimeMillis()
        val row = PendingSendEntity(
            id = pending_id,
            to_json = outbox_json.encodeToString(to),
            cc_json = outbox_json.encodeToString(cc),
            bcc_json = outbox_json.encodeToString(bcc),
            subject = subject,
            body_html = body_html,
            sender_email = sender_email,
            sender_display_name = sender_display_name,
            thread_token = thread_token,
            expires_at = expires_at,
            expiry_password = expiry_password,
            attachments_json = stage_outbox_attachments(pending_id, attachments),
            sender_alias_hash = sender_alias_hash,
            suppress_branding = suppress_branding,
            draft_id = draft_id?.takeIf { it.isNotBlank() },
            fire_at_ms = now + delay_ms,
            status = STATUS_PENDING,
            created_at_ms = now,
            account_id = owner_id,
            allow_non_post_quantum = allow_non_post_quantum,
            non_post_quantum_consent_json = if (allow_non_post_quantum) {
                org.astermail.android.mail.ratchet.encode_post_quantum_consent(post_quantum_consent)
            } else {
                null
            },
            force_pgp = force_pgp,
            pgp_recipients_json = pgp_recipients.takeIf { it.isNotEmpty() }?.let { outbox_json.encodeToString(it) },
            priority = MailPriorityRules.outgoing(MailPriorityRules.from_wire(priority)),
            reply_to_id = reply_to_id?.takeIf { it.isNotBlank() },
            attach_public_key = attach_public_key,
        )
        pending_send_dao().upsert(row)
        if (clear_undo_canceled(pending_id)) {
            runCatching { pending_send_dao().delete_by_id(pending_id) }
            delete_outbox_attachments(pending_id)
            return pending_id
        }
        val safety_draft_id = draft_id?.takeIf { it.isNotBlank() } ?: run {
            val timed_out = java.util.concurrent.atomic.AtomicBoolean(false)
            val saved = kotlinx.coroutines.withTimeoutOrNull(UNDO_SAFETY_DRAFT_TIMEOUT_MS) {
                save_draft(
                    subject = subject,
                    body_html = body_html,
                    sender_email = sender_email,
                    to = to,
                    cc = cc,
                    bcc = bcc,
                    existing_draft_id = null,
                    draft_type = when {
                        !forward_source_id.isNullOrBlank() -> "forward"
                        thread_token.isNullOrBlank() -> "new"
                        else -> "reply"
                    },
                    reply_to_id = (forward_source_id ?: reply_to_id)?.takeIf { it.isNotBlank() },
                    thread_token = thread_token?.takeIf { it.isNotBlank() },
                    attachments = without_inline_images(attachments),
                    send_options = DraftSendOptions().resolved_with(expires_at, expiry_password, force_pgp == true)
                        .with_public_key_choice(attach_public_key),
                    on_id_assigned = { assigned ->
                        if (timed_out.get()) app_scope.launch { adopt_late_safety_draft(pending_id, assigned) }
                    },
                    send_owner = owner_id?.trim()?.takeIf { it.isNotEmpty() },
                    hold_if_refused = false,
                ).getOrNull()
            }
            if (saved == null) timed_out.set(true)
            saved
        }
        if (!safety_draft_id.isNullOrBlank()) {
            runCatching { pending_send_dao().update_draft_id(pending_id, safety_draft_id) }
        }
        safety_draft_id?.let { known_draft_version(it) }?.let { remember_undo_draft_version(pending_id, it) }
        if (clear_undo_canceled(pending_id)) {
            runCatching { pending_send_dao().delete_by_id(pending_id) }
            delete_outbox_attachments(pending_id)
            return pending_id
        }
        draft_id?.takeIf { it.isNotBlank() }?.let { drop_send_held_for_review(it, pending_id) }
        runCatching { UndoSendWorker.enqueue(context, pending_id, delay_ms, owner_id) }
        return pending_id
    }

    private fun undo_pending_send(pending_id: String) {
        _pending_undo_send.value?.let { _pending_undo_send.compareAndSet(it, null) }
        app_scope.launch { runCatching { undo_pending_send_now(pending_id) } }
    }

    internal suspend fun undo_pending_send_now(pending_id: String): Boolean {
        org.astermail.android.mail.ratchet.RecoveryLaneDrops.disarm(pending_id)
        val waiter = kotlinx.coroutines.CompletableDeferred<String>()
        late_safety_draft_waiters[pending_id] = waiter
        try {
            held_undo_mutex.withLock {
            val opened = runCatching { pending_send_dao().get_readable(pending_id) }
            val content_lost = opened.exceptionOrNull() is OutboxPayloadException
            val row = opened.getOrNull() ?: runCatching { pending_send_dao().get_by_id(pending_id) }.getOrNull()
            val bound_owner = row?.account_id?.trim()?.takeIf { it.isNotEmpty() }
            val owner = row?.let { bound_owner ?: adopt_ownerless_row(pending_id, it) }
            val sessionless = row != null && owner == null && current_account_id()?.trim().isNullOrEmpty()
            val stopped = if (row == null) 0 else runCatching { pending_send_dao().mark_undone(pending_id) }.getOrDefault(0)
            if (row == null || stopped == 0) {
                if (pending_id in completed_pending_ids || row?.status == STATUS_SENDING) _undo_send_too_late.tryEmit(Unit)
                return false
            }
            runCatching { UndoSendWorker.cancel(context, pending_id) }
            optimistic_send_store.remove(pending_id)
            row.draft_id?.let { known_draft_version(it) }?.let { remember_undo_draft_version(pending_id, it) }
            if (!sessionless && (owner == null || !send_owner_holds(owner))) {
                _undo_send_held.tryEmit(Unit)
                return false
            }
            val restored_draft_id = if (content_lost) {
                row.draft_id?.takeIf { it.isNotBlank() }
            } else {
                restore_undone_draft(pending_id, row, waiter, owner)
            }
            val still_owned = if (owner == null) current_account_id()?.trim().isNullOrEmpty() else send_owner_holds(owner)
            if (!content_lost && (!still_owned || restored_draft_id == null)) {
                runCatching {
                    pending_send_dao().upsert(
                        row.copy(status = STATUS_UNDONE, draft_id = restored_draft_id ?: row.draft_id),
                    )
                }
                _undo_send_held.tryEmit(Unit)
                return false
            }
            runCatching { pending_send_dao().delete_by_id(pending_id) }
            delete_outbox_attachments(pending_id)
            _draft_changes.tryEmit(Unit)
            restored_draft_id?.let { _undo_restored_drafts.tryEmit(it) }
            return true
            }
        } finally {
            late_safety_draft_waiters.remove(pending_id, waiter)
        }
    }

    private val held_undo_mutex = kotlinx.coroutines.sync.Mutex()

    private suspend fun restore_held_undo(seen: PendingSendEntity) = held_undo_mutex.withLock {
        val row = runCatching { pending_send_dao().get_by_id(seen.id) }.getOrNull() ?: return@withLock
        if (row.status != STATUS_UNDONE) return@withLock
        val owner = row.account_id ?: adopt_ownerless_row(row.id, row) ?: return@withLock
        if (!send_owner_holds(owner)) return@withLock
        suspend fun drop_row() {
            runCatching { pending_send_dao().delete_by_id(row.id) }
            delete_outbox_attachments(row.id)
            _draft_changes.tryEmit(Unit)
        }
        val recorded_version = undo_draft_version(row.id)
        var server_draft = row.draft_id?.takeIf { is_uuid(it) }
        var deleted_elsewhere = false
        var changed_elsewhere = false
        if (server_draft != null) {
            val current = try {
                mail_api.get_draft(server_draft)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (error !is org.astermail.android.api.ApiError.NotFoundError) return@withLock
                null
            }
            if (!send_owner_holds(owner)) return@withLock
            if (current == null) {
                deleted_elsewhere = true
            } else if (recorded_version != null) {
                changed_elsewhere = current.version != recorded_version
                if (!changed_elsewhere) draft_versions[server_draft.orEmpty()] = current.version
            }
        }
        val into_server_draft =
            server_draft != null && recorded_version != null && !changed_elsewhere && !deleted_elsewhere
        val readable = runCatching { pending_send_dao().get_readable(row.id) }
        val content = readable.getOrNull()
        val restored = if (content == null) {
            if (readable.exceptionOrNull() !is OutboxPayloadException) return@withLock
            row.draft_id?.takeIf { it.isNotBlank() }
        } else {
            val target = if (server_draft != null && !into_server_draft) content.copy(draft_id = null) else content
            restore_undone_draft(row.id, target, null, owner, strict_version = into_server_draft)
        }
        if (restored == null && content != null) return@withLock
        if (restored != null && restored != row.draft_id && is_uuid(restored)) {
            draft_versions[restored]?.let { remember_undo_draft_version(row.id, it) }
            runCatching { pending_send_dao().update_draft_id(row.id, restored) }
        }
        if (!send_owner_holds(owner)) return@withLock
        drop_row()
    }

    private fun known_draft_version(draft_id: String): Int? =
        draft_versions[draft_id] ?: draft_item_cache[draft_id]?.version

    private val undo_draft_version_prefs by lazy {
        context.getSharedPreferences(UNDO_DRAFT_VERSION_PREFS, android.content.Context.MODE_PRIVATE)
    }

    internal fun remember_undo_draft_version(pending_id: String, version: Int) {
        runCatching { undo_draft_version_prefs.edit().putString(pending_id, version.toString()).apply() }
    }

    private fun undo_draft_version(pending_id: String): Int? =
        runCatching { undo_draft_version_prefs.getString(pending_id, null) }.getOrNull()?.toIntOrNull()

    private fun forget_undo_draft_version(pending_id: String) {
        runCatching { undo_draft_version_prefs.edit().remove(pending_id).apply() }
    }

    private suspend fun restore_undone_draft(
        pending_id: String,
        row: PendingSendEntity,
        waiter: kotlinx.coroutines.CompletableDeferred<String>?,
        owner: String?,
        strict_version: Boolean = false,
    ): String? {
        val to = runCatching { decode_outbox_recipients(outbox_json, row.to_json, "to") }.getOrDefault(emptyList())
        val cc = runCatching { decode_outbox_recipients(outbox_json, row.cc_json, "cc") }.getOrDefault(emptyList())
        val bcc = runCatching { decode_outbox_recipients(outbox_json, row.bcc_json, "bcc") }.getOrDefault(emptyList())
        val attachments = runCatching { load_outbox_attachments(row.attachments_json) }.getOrDefault(emptyList())
        suspend fun save_sent_content(existing_draft_id: String?): String? = save_draft(
            subject = row.subject,
            body_html = row.body_html,
            sender_email = row.sender_email,
            to = to,
            cc = cc,
            bcc = bcc,
            existing_draft_id = existing_draft_id,
            draft_type = if (row.thread_token.isNullOrBlank()) "new" else "reply",
            thread_token = row.thread_token?.takeIf { it.isNotBlank() },
            attachments = without_inline_images(attachments),
            send_options = DraftSendOptions().resolved_with(row.expires_at, row.expiry_password, row.force_pgp == true)
                .with_public_key_choice(row.attach_public_key),
            send_owner = owner,
            strict_version = strict_version && existing_draft_id != null,
            queue_offline = true,
            hold_if_refused = false,
        ).getOrNull()?.takeIf { it.isNotBlank() }
        row.draft_id?.takeIf { it.isNotBlank() }?.let { existing ->
            return save_sent_content(existing)
        }
        if (waiter != null) {
            val late = kotlinx.coroutines.withTimeoutOrNull(UNDO_RESTORE_DRAFT_WAIT_MS) { waiter.await() }
            if (!late.isNullOrBlank()) return late
            undo_fallback_pending_ids.add(pending_id)
        }
        return save_sent_content(null)
    }

    suspend fun run_pending_send(
        pending_id: String,
        expected_owner: String? = null,
        attempt: Int = 0,
    ): PendingSendOutcome {
        if (optimistic_send_store.get(pending_id)?.phase != OptimisticSendPhase.SENDING) {
            optimistic_send_store.mark_phase(pending_id, OptimisticSendPhase.SENDING)
        }
        val outcome = try {
            run_pending_send_inner(pending_id, expected_owner, attempt)
        } finally {
            org.astermail.android.mail.ratchet.RecoveryLaneDrops.disarm(pending_id)
        }
        when (outcome) {
            PendingSendOutcome.FAILED -> optimistic_send_store.mark_phase(pending_id, failed_phase_for(pending_id))
            PendingSendOutcome.DEFERRED -> if (park_deferred_send(pending_id)) {
                optimistic_send_store.mark_phase(pending_id, OptimisticSendPhase.WAITING)
            }
            PendingSendOutcome.WAIT_FOR_NETWORK -> optimistic_send_store.mark_phase(pending_id, OptimisticSendPhase.WAITING)
            PendingSendOutcome.GONE -> if (optimistic_send_store.get(pending_id)?.committed == false) {
                optimistic_send_store.remove(pending_id)
            }
            else -> Unit
        }
        return outcome
    }

    private fun failed_phase_for(pending_id: String): OptimisticSendPhase =
        if (stored_failure_reason(pending_id) == SendFailureReason.CONNECTION) {
            OptimisticSendPhase.WAITING
        } else {
            OptimisticSendPhase.FAILED
        }

    private suspend fun retry_waiting_sends() {
        val account_id = session_key_store.get_user_id() ?: return
        optimistic_send_store.sends.value
            .filter { !it.committed && it.phase == OptimisticSendPhase.WAITING && it.account_id == account_id }
            .forEach { send -> retry_failed_send(send.pending_id) }
    }

    suspend fun pending_send_attachment_bytes(pending_id: String, index: Int): Result<ByteArray> = runCatching {
        val account_id = session_key_store.get_user_id()
        val row = pending_send_dao().get_readable(pending_id) ?: throw java.io.FileNotFoundException("pending send gone")
        if (row.account_id != null && row.account_id != account_id) throw SecurityException("pending send owner mismatch")
        val attachment = without_inline_images(load_outbox_attachments(row.attachments_json)).getOrNull(index)
            ?: throw java.io.FileNotFoundException("pending attachment gone")
        java.util.Base64.getMimeDecoder().decode(attachment.data)
    }

    private fun restore_optimistic_send(row: PendingSendEntity) {
        val token = row.thread_token?.takeIf { it.isNotBlank() }
        val parent = row.reply_to_id?.takeIf { it.isNotBlank() }
        if (token == null && parent == null) return
        if (optimistic_send_store.get(row.id) != null) return
        fun addresses(raw: String): List<String> =
            runCatching { outbox_json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
        val to = addresses(row.to_json)
        val cc = addresses(row.cc_json)
        val bcc = addresses(row.bcc_json)
        if (to.isEmpty() && cc.isEmpty() && bcc.isEmpty()) return
        val files = runCatching {
            optimistic_send_attachment_files(load_outbox_attachments(row.attachments_json))
        }.getOrDefault(emptyList())
        val phase = if (row.status == STATUS_FAILED) failed_phase_for(row.id) else OptimisticSendPhase.SENDING
        optimistic_send_store.add(
            OptimisticSend(
                pending_id = row.id,
                account_id = row.account_id ?: session_key_store.get_user_id(),
                thread_token = token,
                reply_to_id = parent,
                started_at_ms = row.created_at_ms,
                send_at_ms = row.fire_at_ms,
                phase = phase,
                message = build_optimistic_send_message(
                    pending_id = row.id,
                    started_at_ms = row.created_at_ms,
                    sender_email = row.sender_email,
                    sender_display_name = row.sender_display_name,
                    to = to,
                    cc = cc,
                    bcc = bcc,
                    subject = row.subject,
                    body_html = row.body_html,
                    has_attachments = files.isNotEmpty(),
                    attachments = files,
                ),
            ),
        )
    }

    private suspend fun park_deferred_send(pending_id: String): Boolean {
        val row = runCatching { pending_send_dao().get_by_id(pending_id) }.getOrNull() ?: return false
        val owner = row.account_id ?: adopt_ownerless_row(pending_id, row) ?: return false
        if (owner != session_key_store.get_user_id()) return false
        if (row.status != STATUS_PENDING) return false
        _send_problem.value = true
        _send_result_events.tryEmit(Result.failure(TransientSendException()))
        mark_send_failed(pending_id, SendFailureReason.CONNECTION)
        refresh_failed_send_count()
        _draft_changes.tryEmit(Unit)
        return true
    }

    private fun add_optimistic_send(
        pending_id: String,
        started_at_ms: Long,
        send_at_ms: Long,
        thread_token: String?,
        reply_to_id: String?,
        sender_email: String?,
        sender_display_name: String?,
        to: List<String>,
        cc: List<String>,
        bcc: List<String>,
        subject: String,
        body_html: String,
        has_attachments: Boolean,
        attachments: List<DraftAttachmentFile> = emptyList(),
        account_id: String? = session_key_store.get_user_id(),
    ): Boolean {
        val token = thread_token?.takeIf { it.isNotBlank() }
        val parent = reply_to_id?.takeIf { it.isNotBlank() }
        if (token == null && parent == null) return false
        optimistic_send_store.add(
            OptimisticSend(
                pending_id = pending_id,
                account_id = account_id,
                thread_token = token,
                reply_to_id = parent,
                started_at_ms = started_at_ms,
                send_at_ms = send_at_ms,
                message = build_optimistic_send_message(
                    pending_id = pending_id,
                    started_at_ms = started_at_ms,
                    sender_email = sender_email,
                    sender_display_name = sender_display_name,
                    to = to,
                    cc = cc,
                    bcc = bcc,
                    subject = subject,
                    body_html = body_html,
                    has_attachments = has_attachments,
                    attachments = attachments,
                ),
            ),
        )
        return true
    }

    fun begin_direct_optimistic_send(
        thread_token: String?,
        reply_to_id: String?,
        sender_email: String?,
        sender_display_name: String?,
        to: List<String>,
        cc: List<String>,
        bcc: List<String>,
        subject: String,
        body_html: String,
        has_attachments: Boolean,
        attachments: List<ExternalAttachmentPayload> = emptyList(),
    ): String? {
        val pending_id = java.util.UUID.randomUUID().toString()
        val started_at_ms = System.currentTimeMillis()
        val added = add_optimistic_send(
            pending_id = pending_id,
            started_at_ms = started_at_ms,
            send_at_ms = started_at_ms,
            thread_token = thread_token,
            reply_to_id = reply_to_id,
            sender_email = sender_email,
            sender_display_name = sender_display_name,
            to = to,
            cc = cc,
            bcc = bcc,
            subject = subject,
            body_html = body_html,
            has_attachments = has_attachments,
            attachments = optimistic_send_attachment_files(attachments),
        )
        return pending_id.takeIf { added }
    }

    fun finish_direct_optimistic_send(pending_id: String?, delivered: Boolean, mail_item_id: String?) {
        if (pending_id.isNullOrBlank()) return
        if (delivered) {
            commit_optimistic_send(pending_id, mail_item_id)
        } else if (optimistic_send_store.get(pending_id)?.committed == false) {
            optimistic_send_store.remove(pending_id)
        }
    }

    private fun commit_optimistic_send(pending_id: String, mail_item_id: String?) {
        if (!optimistic_send_store.mark_committed(pending_id, mail_item_id)) return
        val committed = optimistic_send_store.get(pending_id)
        if (committed != null) {
            message_preloader.invalidate_thread(
                committed.thread_token,
                listOfNotNull(committed.reply_to_id),
            )
            app_scope.launch { patch_thread_snapshot_with_send(committed) }
        }
        app_scope.launch {
            kotlinx.coroutines.delay(OPTIMISTIC_SEND_LINGER_MS)
            optimistic_send_store.remove(pending_id)
        }
    }

    private val snapshot_patch_mutex = kotlinx.coroutines.sync.Mutex()

    private suspend fun patch_thread_snapshot_with_send(send: OptimisticSend) {
        val token = send.thread_token?.takeIf { it.isNotBlank() } ?: return
        if (send.account_id != session_key_store.get_user_id()) return
        snapshot_patch_mutex.withLock {
            withContext(Dispatchers.IO) {
                suspend fun stamp(): Long? =
                    runCatching { thread_snapshot_dao().stamps(listOf(token)) }.getOrNull()?.firstOrNull()?.cached_at
                val before = stamp() ?: return@withContext
                val existing = cached_thread_messages(token)
                val patched = thread_snapshot_with_sent_copy(existing, send) ?: return@withContext
                if (stamp() != before) return@withContext
                store_thread_snapshot(token, patched)
            }
        }
    }

    private suspend fun adopt_ownerless_row(pending_id: String, row: PendingSendEntity): String? {
        if (row.account_id != null || session_key_store.is_locked()) return null
        val live = session_key_store.get_user_id()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val from = row.sender_email?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (!is_own_address(from, null)) return null
        val adopted = runCatching { pending_send_dao().adopt_owner(pending_id, live) }.getOrDefault(0)
        if (adopted == 0) {
            val stored = runCatching { pending_send_dao().get_by_id(pending_id)?.account_id }.getOrNull()
            return stored?.takeIf { it == live }
        }
        return live
    }

    private suspend fun run_pending_send_inner(
        pending_id: String,
        expected_owner: String?,
        attempt: Int,
    ): PendingSendOutcome {
        val stored_row = try {
            pending_send_dao().get_readable(pending_id)
        } catch (err: OutboxPayloadException) {
            _send_problem.value = true
            _send_result_events.tryEmit(Result.failure(IllegalStateException("queued message unreadable", err)))
            mark_send_failed(pending_id, SendFailureReason.OTHER)
            refresh_failed_send_count()
            _draft_changes.tryEmit(Unit)
            return PendingSendOutcome.FAILED
        }
        val row = stored_row ?: run {
            if (BuildConfig.DEBUG) android.util.Log.w("MailRepository", "run_pending_send id=$pending_id GONE: no row")
            return PendingSendOutcome.GONE
        }
        if (row.status == STATUS_UNDONE) return PendingSendOutcome.GONE
        if (session_key_store.is_locked()) return PendingSendOutcome.LOCKED
        val owner = row.account_id ?: expected_owner ?: adopt_ownerless_row(pending_id, row)
        if (owner == null || owner != session_key_store.get_user_id()) {
            if (BuildConfig.DEBUG) android.util.Log.w("MailRepository", "run_pending_send id=$pending_id RETRY: owner mismatch")
            return bounded_retry_outcome(attempt)
        }
        if (is_undo_canceled(pending_id)) {
            clear_undo_canceled(pending_id)
            runCatching { pending_send_dao().delete_by_id(pending_id) }
            delete_outbox_attachments(pending_id)
            if (BuildConfig.DEBUG) android.util.Log.w("MailRepository", "run_pending_send id=$pending_id GONE: undo canceled")
            return PendingSendOutcome.GONE
        }
        val now_ms = System.currentTimeMillis()
        val claimed = pending_send_dao().mark_sending(pending_id, now_ms)
        if (claimed == 0) {
            val stale_claimed = pending_send_dao().claim_stale_sending(
                pending_id,
                now_ms,
                now_ms - SENDING_CLAIM_STALE_MS,
            )
            if (stale_claimed == 0) {
                if (BuildConfig.DEBUG) android.util.Log.w("MailRepository", "run_pending_send id=$pending_id RETRY: already claimed")
                return bounded_retry_outcome(attempt)
            }
        }
        if (BuildConfig.DEBUG) android.util.Log.w("MailRepository", "run_pending_send id=$pending_id claimed, calling send_email")
        _pending_undo_send.value?.let { _pending_undo_send.compareAndSet(it, null) }
        val attachments = runCatching { load_outbox_attachments(row.attachments_json) }.getOrElse { err ->
            if (!is_permanent_attachment_failure_cause(err) && attempt < SEND_RETRY_MAX_ATTEMPTS) {
                runCatching { pending_send_dao().mark_pending(pending_id) }
                return PendingSendOutcome.RETRY
            }
            _send_problem.value = true
            _send_result_events.tryEmit(Result.failure(IllegalStateException("attachment payload unavailable", err)))
            mark_send_failed(pending_id, SendFailureReason.ATTACHMENT)
            refresh_failed_send_count()
            _draft_changes.tryEmit(Unit)
            return PendingSendOutcome.FAILED
        }
        val recipients = runCatching {
            Triple(
                decode_outbox_recipients(outbox_json, row.to_json, "to"),
                decode_outbox_recipients(outbox_json, row.cc_json, "cc"),
                decode_outbox_recipients(outbox_json, row.bcc_json, "bcc"),
            )
        }.getOrElse { err ->
            _send_problem.value = true
            _send_result_events.tryEmit(Result.failure(IllegalStateException("recipient list unreadable", err)))
            mark_send_failed(pending_id, SendFailureReason.OTHER)
            refresh_failed_send_count()
            _draft_changes.tryEmit(Unit)
            return PendingSendOutcome.FAILED
        }
        if (recipients.first.isEmpty() && recipients.second.isEmpty() && recipients.third.isEmpty()) {
            _send_problem.value = true
            _send_result_events.tryEmit(Result.failure(IllegalStateException("recipient list empty")))
            mark_send_failed(pending_id, SendFailureReason.OTHER)
            refresh_failed_send_count()
            _draft_changes.tryEmit(Unit)
            return PendingSendOutcome.FAILED
        }
        val all_recipients = recipients.first + recipients.second + recipients.third
        val row_pgp_recipients = row.pgp_recipients_json
            ?.let { decode_outbox_recipients(outbox_json, it, "pgp_recipients") }
            .orEmpty()
        classify_recipients(all_recipients)
        val key_changes = if (all_recipients.any { !is_internal_recipient(it) }) {
            verified_external_key_fingerprint_changes(
                all_recipients,
                row.force_pgp,
                row_pgp_recipients,
                ack_scope = pending_ack_scope(pending_id),
            )
        } else {
            Result.success(emptyList())
        }
        if (key_changes.isFailure) {
            if (attempt < SEND_RETRY_MAX_ATTEMPTS) {
                runCatching { pending_send_dao().mark_pending(pending_id) }
                return PendingSendOutcome.RETRY
            }
            if (should_wait_for_key_lookup(key_changes.exceptionOrNull(), row.created_at_ms, System.currentTimeMillis())) {
                runCatching { pending_send_dao().mark_pending(pending_id) }
                return PendingSendOutcome.WAIT_FOR_NETWORK
            }
            _send_problem.value = true
            _send_result_events.tryEmit(Result.failure(TransientSendException()))
            mark_send_failed(pending_id, SendFailureReason.CONNECTION)
            refresh_failed_send_count()
            preserve_failed_send_draft(pending_id, row, recipients, attachments)
            _draft_changes.tryEmit(Unit)
            return PendingSendOutcome.FAILED
        }
        val (unreadable_pins, changed_keys) = key_changes.getOrDefault(emptyList())
            .partition { it.prior_fingerprint == ExternalKeyPinRule.UNREADABLE_PRIOR }
        if (!replay_blocked_by_key_change(all_recipients, changed_keys) &&
            replay_blocked_by_key_change(all_recipients, unreadable_pins)
        ) {
            runCatching { pending_send_dao().mark_pending(pending_id) }
            return bounded_retry_outcome(attempt)
        }
        if (replay_blocked_by_key_change(all_recipients, changed_keys)) {
            _send_problem.value = true
            _send_result_events.tryEmit(
                Result.failure(IllegalStateException(context.getString(R.string.send_key_changed_while_waiting))),
            )
            mark_send_failed(pending_id, SendFailureReason.KEY_CHANGED)
            refresh_failed_send_count()
            preserve_failed_send_draft(pending_id, row, recipients, attachments)
            _draft_changes.tryEmit(Unit)
            return PendingSendOutcome.FAILED
        }
        val consent = org.astermail.android.mail.ratchet.post_quantum_consent_from_row(
            row.allow_non_post_quantum,
            row.non_post_quantum_consent_json,
        )
        val result = org.astermail.android.mail.ratchet.with_queued_send_owner(owner) {
            with_post_quantum_consent(consent) {
                send_email(
                    to = recipients.first,
                    cc = recipients.second,
                    bcc = recipients.third,
                    subject = row.subject,
                    body_html = row.body_html,
                    sender_email = row.sender_email,
                    sender_display_name = row.sender_display_name,
                    thread_token = row.thread_token,
                    expires_at = row.expires_at,
                    expiry_password = row.expiry_password,
                    attachments = attachments,
                    sender_alias_hash = refreshed_sender_alias_hash(row.sender_alias_hash, row.sender_email),
                    suppress_branding = row.suppress_branding,
                    allow_non_post_quantum = row.allow_non_post_quantum,
                    client_send_id = client_send_id_for(pending_id),
                    force_pgp = row.force_pgp,
                    pgp_recipients = row_pgp_recipients,
                    ack_scope = pending_ack_scope(pending_id),
                    priority = row.priority,
                    attach_public_key = row.attach_public_key == true,
                )
            }
        }
        val response = result.getOrNull()
        return if (result.isSuccess && response?.success == true) {
            completed_pending_ids.add(pending_id)
            commit_optimistic_send(pending_id, response?.mail_item_id)
            val sent_draft_id = runCatching { pending_send_dao().get_by_id(pending_id)?.draft_id }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: row.draft_id
            runCatching { pending_send_dao().delete_by_id(pending_id) }
            delete_outbox_attachments(pending_id)
            sent_draft_id?.takeIf { it.isNotBlank() }?.let { delete_sent_draft(it) }
            drop_held_drafts_of_sent(row.account_id, listOf(sent_draft_id, row.draft_id))
            _send_problem.value = false
            _send_result_events.tryEmit(Result.success(Unit))
            _sent_message_events.tryEmit(response?.mail_item_id?.takeIf { it.isNotBlank() })
            org.astermail.android.billing.ReviewPrompt.record_send(context)
            if (BuildConfig.DEBUG) android.util.Log.w("MailRepository", "run_pending_send id=$pending_id SENT mail_item_id=${response?.mail_item_id}")
            PendingSendOutcome.SENT
        } else {
            val err = result.exceptionOrNull()
            if (has_cause(err) { it is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException }) {
                runCatching { pending_send_dao().mark_pending(pending_id) }
                return bounded_retry_outcome(attempt)
            }
            if (BuildConfig.DEBUG) {
                android.util.Log.w(
                    "MailRepository",
                    "send_pending attempt=$attempt failed cause=${err?.javaClass?.name} msg=${err?.message} inner=${err?.cause?.javaClass?.name}",
                )
            }
            val permanent = is_permanent_send_failure(err)
            if (attempt >= SEND_RETRY_MAX_ATTEMPTS &&
                should_wait_for_network(err, permanent, row.created_at_ms, System.currentTimeMillis())
            ) {
                runCatching { pending_send_dao().mark_pending(pending_id) }
                PendingSendOutcome.WAIT_FOR_NETWORK
            } else if (permanent || attempt >= SEND_RETRY_MAX_ATTEMPTS) {
                if (!org.astermail.android.is_sending_limited(err)) _send_problem.value = true
                _send_result_events.tryEmit(
                    Result.failure(server_rejection_cause(err) ?: err ?: IllegalStateException("send rejected")),
                )
                note_post_quantum_refusal(pending_id, err)
                mark_send_failed(
                    pending_id,
                    send_failure_reason_for(err),
                    held_recipient_positions(row, err),
                    key_review_of(err)?.fingerprint,
                )
                refresh_failed_send_count()
                preserve_failed_send_draft(pending_id, row, recipients, attachments)
                _draft_changes.tryEmit(Unit)
                PendingSendOutcome.FAILED
            } else {
                runCatching { pending_send_dao().mark_pending(pending_id) }
                if (attempt == SEND_RETRY_QUIET_ATTEMPTS) {
                    _send_result_events.tryEmit(Result.failure(TransientSendException()))
                }
                PendingSendOutcome.RETRY
            }
        }
    }

    private suspend fun preserve_failed_send_draft(
        pending_id: String,
        row: PendingSendEntity,
        recipients: Triple<List<String>, List<String>, List<String>>,
        attachments: List<ExternalAttachmentPayload>,
    ): Boolean {
        val current_draft_id = runCatching { pending_send_dao().get_by_id(pending_id)?.draft_id }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: row.draft_id?.takeIf { it.isNotBlank() }
        if (attachments.isEmpty() && current_draft_id != null) return true
        val saved_id = runCatching {
            save_draft(
                subject = row.subject,
                body_html = row.body_html,
                sender_email = row.sender_email,
                to = recipients.first,
                cc = recipients.second,
                bcc = recipients.third,
                existing_draft_id = current_draft_id,
                attachments = attachments,
                send_options = DraftSendOptions().resolved_with(row.expires_at, row.expiry_password, row.force_pgp == true)
                    .with_public_key_choice(row.attach_public_key),
                send_owner = row.account_id,
            ).getOrNull()
        }.getOrNull()
        if (!saved_id.isNullOrBlank() && saved_id != current_draft_id) {
            runCatching { pending_send_dao().update_draft_id(pending_id, saved_id) }
        }
        return !saved_id.isNullOrBlank()
    }

    private val postponed_failure_ids: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private suspend fun keeps_copy_of_failed_send(pending_id: String): Boolean = runCatching {
        val row = pending_send_dao().get_readable(pending_id) ?: return@runCatching false
        if (!row.thread_token.isNullOrBlank() || !row.reply_to_id.isNullOrBlank()) return@runCatching true
        preserve_failed_send_draft(
            pending_id,
            row,
            Triple(
                decode_outbox_recipients(outbox_json, row.to_json, "to"),
                decode_outbox_recipients(outbox_json, row.cc_json, "cc"),
                decode_outbox_recipients(outbox_json, row.bcc_json, "bcc"),
            ),
            load_outbox_attachments(row.attachments_json),
        )
    }.getOrDefault(false)

    private suspend fun await_sending_keys() {
        await_keys_settled(
            settled = { !session_key_store.key_recovery_pending() },
            locked = { session_key_store.is_locked() },
            timeout_ms = SEND_KEY_WAIT_MS,
        )
        if (session_key_store.key_recovery_pending()) {
            throw IllegalStateException(context.getString(R.string.e2e_keys_not_ready))
        }
    }

    private suspend fun ensure_ratchet_keys_ready(): Boolean {
        if (session_key_store.has_ratchet_keys()) return true
        runCatching { auth_repository.get().try_recover_identity_key() }
        if (session_key_store.has_ratchet_keys()) return true
        runCatching { auth_repository.get().try_refresh_vault_keys() }
        return session_key_store.has_ratchet_keys()
    }

    private suspend fun await_queued_send(queue_id: String, client_send_id: String?): String? {
        if (queue_id.isBlank()) return null
        repeat(MIXED_SEND_STATUS_POLLS) {
            kotlinx.coroutines.delay(MIXED_SEND_STATUS_POLL_MS)
            val status = try {
                send_api.queue_status(queue_id)
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            when (status?.status) {
                "sent" -> return status.mail_item_id
                "failed", "cancelled" -> throw QueuedSendFailedException()
            }
        }
        if (!client_send_id.isNullOrBlank()) throw QueuedSendUnconfirmedException()
        return null
    }

    private fun is_permanent_send_failure(err: Throwable?): Boolean = is_permanent_send_failure_cause(err)

    private suspend fun pending_rows_for_current_account(): List<org.astermail.android.storage.outbox.PendingSendEntity>? {
        val account_id = session_key_store.get_user_id() ?: return null

        return runCatching { pending_send_dao().get_for_account(account_id) }.getOrNull()
    }

    private val sent_draft_sweep_prefs by lazy {
        context.getSharedPreferences("outbox_sent_drafts", android.content.Context.MODE_PRIVATE)
    }

    private fun pending_sweep_ids(): Set<String> =
        sent_draft_sweep_prefs.getStringSet(SENT_DRAFT_SWEEP_KEY, emptySet())?.toSet() ?: emptySet()

    private fun remember_sweep_id(draft_id: String) {
        sent_draft_sweep_prefs.edit()
            .putStringSet(SENT_DRAFT_SWEEP_KEY, pending_sweep_ids() + draft_id)
            .apply()
    }

    private fun forget_sweep_id(draft_id: String) {
        sent_draft_sweep_prefs.edit()
            .putStringSet(SENT_DRAFT_SWEEP_KEY, pending_sweep_ids() - draft_id)
            .apply()
    }

    internal suspend fun delete_sent_draft(draft_id: String) {
        remember_sweep_id(draft_id)
        if (try_delete_draft(draft_id)) forget_sweep_id(draft_id)
    }

    private fun is_missing_draft_error(error: Throwable?): Boolean {
        var current = error
        var depth = 0
        while (current != null && depth < 5) {
            if (current is org.astermail.android.api.ApiError.NotFoundError) return true
            current = current.cause
            depth++
        }
        return false
    }

    private suspend fun try_delete_draft(draft_id: String): Boolean {
        if (is_local_draft_id(draft_id)) {
            val server_id = draft_save_mutex.withLock {
                pending_action_queue?.remove_drafts(draft_id)
                local_draft_server_id(draft_id)
            }
            if (server_id == null) {
                forget_local_draft(draft_id)
                return true
            }
            val deleted = try_delete_draft(server_id)
            if (deleted) forget_local_draft(draft_id)
            return deleted
        }
        val moved_id = moved_draft_id(draft_id)
        draft_save_mutex.withLock {
            pending_action_queue?.remove_drafts(draft_id)
            if (moved_id != draft_id) pending_action_queue?.remove_drafts(moved_id)
        }
        when (sent_draft_state(moved_id)) {
            SentDraftState.changed -> return true
            SentDraftState.unreadable -> return false
            SentDraftState.unchanged -> Unit
        }
        repeat(SENT_DRAFT_DELETE_MAX_ATTEMPTS) { attempt ->
            val outcome = runCatching { mail_api.delete_draft(moved_id) }
            val error = outcome.exceptionOrNull()
            if (error == null || is_missing_draft_error(error)) {
                forget_draft(moved_id)
                return true
            }
            if (error is CancellationException) throw error
            if (attempt < SENT_DRAFT_DELETE_MAX_ATTEMPTS - 1) {
                kotlinx.coroutines.delay(SENT_DRAFT_DELETE_RETRY_DELAY_MS * (attempt + 1))
            }
        }
        return false
    }

    suspend fun sweep_sent_drafts() {
        for (draft_id in pending_sweep_ids()) {
            if (try_delete_draft(draft_id)) forget_sweep_id(draft_id)
        }
    }

    internal suspend fun is_draft_in_use(draft_id: String): Boolean {
        if (draft_save_mutex.isLocked) return true
        if (draft_id in retiring_draft_ids) return true
        val open = draft_session_ids.values.any { held ->
            held == draft_id || (is_local_draft_id(held) && local_draft_server_id(held) == draft_id)
        }
        if (open) return true
        val queued = pending_action_queue?.actions?.value.orEmpty().any { action ->
            action.kind == PendingActionKind.save_draft &&
                (action.payload.key == draft_id || draft_id in action.payload.ids)
        }
        if (queued) return true
        val sending = runCatching { pending_send_dao().active_draft_ids() }.getOrNull() ?: return true
        return sending.any { held ->
            held == draft_id || (is_local_draft_id(held) && local_draft_server_id(held) == draft_id)
        }
    }

    private suspend fun hidden_draft_ids(): Set<String> {
        val active = runCatching { pending_send_dao().active_draft_ids() }.getOrDefault(emptyList())
        return (pending_sweep_ids() + active.filter { it.isNotBlank() })
            .mapTo(HashSet()) { id -> if (is_local_draft_id(id)) local_draft_server_id(id) ?: id else id }
    }

    fun keys_locked(): Boolean = session_key_store.is_locked()

    suspend fun reconcile_pending_sends() {
        val rows = pending_rows_for_current_account() ?: return
        val now = System.currentTimeMillis()
        for (row in rows) {
            if (row.status == STATUS_UNDONE) {
                runCatching { restore_held_undo(row) }
                continue
            }
            runCatching { restore_optimistic_send(row) }
            if (row.status == STATUS_FAILED) continue
            val remaining = (row.fire_at_ms - now).coerceAtLeast(0L)
            runCatching { UndoSendWorker.enqueue_if_absent(context, row.id, remaining, row.account_id) }
        }
        refresh_failed_send_count()
        val notice = _failed_send_notice.value
        val held_by_limit = notice?.reason == SendFailureReason.SENDING_LIMITED &&
            org.astermail.android.api.SendingLimitBus.state.value.limited
        if (notice != null && !held_by_limit) _send_problem.value = true
    }

    private val send_failure_prefs by lazy {
        context.getSharedPreferences(SEND_FAILURE_PREFS, android.content.Context.MODE_PRIVATE)
    }

    private fun acknowledged_failure_ids(): Set<String> =
        runCatching {
            send_failure_prefs.getStringSet(SEND_FAILURE_ACKNOWLEDGED_KEY, emptySet())?.toSet()
        }.getOrNull() ?: emptySet()

    private fun stored_failure_reason(pending_id: String): SendFailureReason =
        SendFailureReason.from_code(
            runCatching { send_failure_prefs.getString(SEND_FAILURE_REASON_PREFIX + pending_id, null) }.getOrNull(),
        )

    private fun forget_send_failure(pending_id: String) {
        postponed_failure_ids.remove(pending_id)
        runCatching {
            send_failure_prefs.edit()
                .remove(SEND_FAILURE_REASON_PREFIX + pending_id)
                .remove(SEND_FAILURE_HELD_PREFIX + pending_id)
                .remove(SEND_FAILURE_KEY_PREFIX + pending_id)
                .putStringSet(SEND_FAILURE_ACKNOWLEDGED_KEY, acknowledged_failure_ids() - pending_id)
                .apply()
        }
    }

    private fun outbox_recipients(row: PendingSendEntity): List<String> =
        listOf(row.to_json, row.cc_json, row.bcc_json).flatMap { raw ->
            runCatching { outbox_json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
        }

    private fun held_recipient_positions(row: PendingSendEntity, err: Throwable?): List<Int> {
        val causes = generateSequence(err) { it.cause }.take(8).toList()
        val held = causes
            .filterIsInstance<org.astermail.android.mail.ratchet.RecipientRouteUnconfirmedException>()
            .firstOrNull()
            ?.recipients
            ?.toSet()
            ?: causes.filterIsInstance<org.astermail.android.mail.ratchet.RatchetIdentityPinException>()
                .firstOrNull {
                    it is org.astermail.android.mail.ratchet.RecipientKeyUnconfirmedException ||
                        it is org.astermail.android.mail.ratchet.AccountKeyReviewException ||
                        it is org.astermail.android.mail.ratchet.RecipientComparisonRequiredException
                }
                ?.recipient
                ?.let { setOf(HostedRecipientDirectory.normalize(it)) }
            ?: causes.filterIsInstance<org.astermail.android.mail.ratchet.RecipientKeyMissingException>()
                .firstOrNull()
                ?.recipient
                ?.let { setOf(HostedRecipientDirectory.normalize(it)) }
            ?: return emptyList()
        return outbox_recipients(row).mapIndexedNotNull { position, address ->
            position.takeIf { HostedRecipientDirectory.normalize(address) in held }
        }
    }

    private fun stored_held_recipients(pending_id: String, recipients: List<String>): List<String> =
        runCatching { send_failure_prefs.getString(SEND_FAILURE_HELD_PREFIX + pending_id, null) }
            .getOrNull()
            .orEmpty()
            .split(',')
            .mapNotNull { it.toIntOrNull() }
            .mapNotNull { recipients.getOrNull(it) }

    private suspend fun mark_send_failed(
        pending_id: String,
        reason: SendFailureReason,
        held_positions: List<Int> = emptyList(),
        review_fingerprint: String? = null,
    ) {
        postponed_failure_ids.remove(pending_id)
        runCatching {
            send_failure_prefs.edit()
                .putString(SEND_FAILURE_REASON_PREFIX + pending_id, reason.code)
                .putString(SEND_FAILURE_HELD_PREFIX + pending_id, held_positions.joinToString(","))
                .putString(SEND_FAILURE_KEY_PREFIX + pending_id, review_fingerprint)
                .putStringSet(SEND_FAILURE_ACKNOWLEDGED_KEY, acknowledged_failure_ids() - pending_id)
                .apply()
        }
        runCatching { pending_send_dao().mark_failed(pending_id) }
    }

    private fun failed_send_notice_for(
        row: org.astermail.android.storage.outbox.PendingSendEntity,
        more_count: Int,
    ): FailedSendNotice {
        val recipients = outbox_recipients(row)
        val held_recipients = stored_held_recipients(row.id, recipients)
        val review_fingerprint = runCatching {
            send_failure_prefs.getString(SEND_FAILURE_KEY_PREFIX + row.id, null)
        }.getOrNull()
        return FailedSendNotice(
            id = row.id,
            subject = row.subject,
            recipients = recipients,
            reason = stored_failure_reason(row.id),
            more_count = more_count,
            held_recipients = held_recipients,
            review_fingerprint = review_fingerprint,
            account = row.account_id,
            review_kind = held_recipients.firstOrNull()
                ?.takeIf { !review_fingerprint.isNullOrBlank() && row.attachments_json.orEmpty().length > 2 }
                ?.let { identity_pins_provider?.get()?.file_review_kind(it, review_fingerprint.orEmpty()) }
                ?: org.astermail.android.mail.ratchet.AccountKeyReviewKind.UNCONFIRMED,
        )
    }

    private suspend fun owned_failed_rows(): List<PendingSendEntity>? {
        val rows = pending_rows_for_current_account() ?: return null
        return rows
            .filter { it.status == STATUS_FAILED }
            .filter { row -> !row.account_id.isNullOrBlank() || adopt_ownerless_row(row.id, row) != null }
    }

    private suspend fun refresh_failed_send_count() {
        val failed = (owned_failed_rows() ?: return).sortedBy { it.created_at_ms }
        _failed_send_count.value = failed.size
        val acknowledged = acknowledged_failure_ids() + postponed_failure_ids
        val open = failed.filterNot { it.id in acknowledged }
        _failed_send_notice.value = open.firstOrNull()?.let { failed_send_notice_for(it, open.size - 1) }
    }

    private suspend fun settle_send_problem() {
        refresh_failed_send_count()
        _send_problem.value = _failed_send_notice.value != null
    }

    suspend fun retry_failed_send(pending_id: String, allow_non_post_quantum: Boolean = false) {
        val row = runCatching { pending_send_dao().get_by_id(pending_id) }.getOrNull()
        if (row == null || row.status != STATUS_FAILED) {
            forget_send_failure(pending_id)
            settle_send_problem()
            return
        }
        if (owned_failed_rows()?.any { it.id == pending_id } != true) return
        val readable = if (allow_non_post_quantum) {
            runCatching { pending_send_dao().get_readable(pending_id) }.getOrNull()
        } else {
            null
        }
        if (readable != null) {
            runCatching {
                pending_send_dao().upsert(
                    readable.copy(
                        status = STATUS_PENDING,
                        allow_non_post_quantum = true,
                        non_post_quantum_consent_json = readable.non_post_quantum_consent_json,
                    ),
                )
            }
        } else {
            runCatching { pending_send_dao().mark_pending(pending_id) }
        }
        forget_send_failure(pending_id)
        optimistic_send_store.mark_phase(pending_id, OptimisticSendPhase.SENDING, send_at_ms = System.currentTimeMillis())
        runCatching { UndoSendWorker.enqueue(context, pending_id, 0L, row.account_id) }
        settle_send_problem()
    }

    private suspend fun note_post_quantum_refusal(pending_id: String, err: Throwable?) {
        val refusal = generateSequence(err) { it.cause }.take(8)
            .filterIsInstance<org.astermail.android.mail.ratchet.PostQuantumUnavailableException>()
            .firstOrNull() ?: return
        runCatching {
            val readable = pending_send_dao().get_readable(pending_id) ?: return@runCatching
            pending_send_dao().upsert(
                readable.copy(
                    allow_non_post_quantum = false,
                    non_post_quantum_consent_json = org.astermail.android.mail.ratchet.encode_post_quantum_consent(
                        refusal.identities,
                    ),
                ),
            )
        }
    }

    private suspend fun <T> with_post_quantum_consent(
        consent: org.astermail.android.mail.ratchet.PostQuantumConsent?,
        block: suspend () -> T,
    ): T = if (consent == null) block() else withContext(consent) { block() }

    private suspend fun <T> with_granted_post_quantum_consent(
        allow_non_post_quantum: Boolean,
        granted: Map<String, String>,
        block: suspend () -> T,
    ): T = with_post_quantum_consent(
        if (allow_non_post_quantum && granted.isNotEmpty()) {
            org.astermail.android.mail.ratchet.PostQuantumConsent(granted)
        } else {
            null
        },
        block,
    )

    private suspend fun drop_send_held_for_review(draft_id: String, kept_id: String) {
        owned_failed_rows().orEmpty()
            .filter { it.id != kept_id && it.draft_id == draft_id }
            .filter { stored_failure_reason(it.id) == SendFailureReason.KEY_REVIEW }
            .forEach { discard_failed_send(it.id) }
    }

    suspend fun discard_failed_send(pending_id: String) {
        val row = runCatching { pending_send_dao().get_by_id(pending_id) }.getOrNull()
        if (row != null && row.status == STATUS_FAILED) {
            runCatching { UndoSendWorker.cancel(context, pending_id) }
            runCatching { pending_send_dao().delete_by_id(pending_id) }
            delete_outbox_attachments(pending_id)
            optimistic_send_store.remove(pending_id)
        }
        forget_send_failure(pending_id)
        settle_send_problem()
    }

    suspend fun dismiss_failed_send(pending_id: String) {
        if (stored_failure_reason(pending_id) == SendFailureReason.KEY_REVIEW) {
            postponed_failure_ids.add(pending_id)
            settle_send_problem()
            if (!keeps_copy_of_failed_send(pending_id)) return
            if (pending_id !in postponed_failure_ids) return
        }
        runCatching {
            send_failure_prefs.edit()
                .putStringSet(SEND_FAILURE_ACKNOWLEDGED_KEY, acknowledged_failure_ids() + pending_id)
                .apply()
        }
        settle_send_problem()
    }

    suspend fun retry_failed_sends() {
        val rows = owned_failed_rows() ?: return
        for (row in rows) {
            runCatching { pending_send_dao().mark_pending(row.id) }
            forget_send_failure(row.id)
            optimistic_send_store.mark_phase(row.id, OptimisticSendPhase.SENDING, send_at_ms = System.currentTimeMillis())
            runCatching { UndoSendWorker.enqueue(context, row.id, 0L, row.account_id) }
        }
        _failed_send_count.value = 0
        _failed_send_notice.value = null
        _send_problem.value = false
    }

    suspend fun discard_failed_sends() {
        val rows = owned_failed_rows() ?: return
        for (row in rows) {
            runCatching { UndoSendWorker.cancel(context, row.id) }
            runCatching { pending_send_dao().delete_by_id(row.id) }
            delete_outbox_attachments(row.id)
            optimistic_send_store.remove(row.id)
            forget_send_failure(row.id)
        }
        _failed_send_count.value = 0
        _failed_send_notice.value = null
        _send_problem.value = false
    }

    fun forget_decrypt_failures() {
        ratchet_undecryptable_at.clear()
    }

    fun begin_decrypt_retry() {
        ratchet_undecryptable_at.clear()
        forced_envelope_heal_until = System.currentTimeMillis() + ENVELOPE_HEAL_FORCED_WINDOW_MS
        ratchet_decryptor.begin_forced_recovery()
    }

    fun is_sealed_inbound_nonce(envelope_nonce: String?): Boolean {
        if (envelope_nonce.isNullOrBlank()) return false
        val nonce = runCatching {
            android.util.Base64.decode(envelope_nonce, android.util.Base64.DEFAULT)
        }.getOrNull() ?: return false
        return nonce.size == 12
    }

    private suspend fun heal_envelope_keys(keys_epoch: Long): Boolean {
        if (refresh_envelope_keys()) return true
        if (session_key_store.key_readiness_epoch() == keys_epoch) return false
        identity_key_cache.clear()
        return true
    }

    private fun envelope_heal_cooling_down(now: Long): Boolean =
        now >= forced_envelope_heal_until &&
            now - last_envelope_heal_at < ENVELOPE_HEAL_COOLDOWN_MS &&
            last_envelope_heal_session == session_key_store.account_session_epoch()

    private suspend fun refresh_envelope_keys(): Boolean {
        val now = System.currentTimeMillis()
        if (envelope_heal_cooling_down(now)) {
            return last_envelope_heal_changed && now - last_envelope_heal_at < ENVELOPE_HEAL_RECENT_CHANGE_MS
        }
        return envelope_heal_mutex.withLock {
            val at_lock = System.currentTimeMillis()
            if (envelope_heal_cooling_down(at_lock)) {
                return@withLock last_envelope_heal_changed &&
                    at_lock - last_envelope_heal_at < ENVELOPE_HEAL_RECENT_CHANGE_MS
            }
            forced_envelope_heal_until = 0L
            val session = session_key_store.account_session_epoch()
            val changed = runCatching { auth_repository.get().try_refresh_vault_keys() }.getOrDefault(false)
            last_envelope_heal_at = System.currentTimeMillis()
            last_envelope_heal_changed = changed
            last_envelope_heal_session = session
            if (changed) identity_key_cache.clear()
            changed
        }
    }

    private fun needs_envelope_heal(
        is_undecryptable: Boolean,
        is_pgp_placeholder: Boolean,
        envelope_nonce: String?,
    ): Boolean = is_pgp_placeholder || (is_undecryptable && is_sealed_inbound_nonce(envelope_nonce))

    private suspend fun heal_undecryptable_items(
        decrypted: List<InboxItem>,
        overrides: Map<String, String>,
        keys_epoch: Long,
    ): List<InboxItem> {
        val needs_heal = decrypted.any {
            needs_envelope_heal(it.is_undecryptable, it.is_pgp_placeholder, it.raw_item.envelope_nonce)
        }
        if (!needs_heal || !heal_envelope_keys(keys_epoch)) return decrypted
        return decrypted.map { existing ->
            if (needs_envelope_heal(existing.is_undecryptable, existing.is_pgp_placeholder, existing.raw_item.envelope_nonce)) {
                runCatching { decrypt_inbox_item(existing.raw_item, overrides[existing.id]) }
                    .getOrNull() ?: existing
            } else {
                existing
            }
        }
    }

    private suspend fun heal_undecryptable_thread_messages(
        decrypted: List<ThreadMessageDecrypted>,
        keys_epoch: Long,
    ): List<ThreadMessageDecrypted> {
        val needs_heal = decrypted.any {
            needs_envelope_heal(it.is_undecryptable, it.is_pgp_placeholder, it.raw_item.envelope_nonce)
        }
        if (!needs_heal || !heal_envelope_keys(keys_epoch)) return decrypted
        return decrypted.map { existing ->
            if (needs_envelope_heal(existing.is_undecryptable, existing.is_pgp_placeholder, existing.raw_item.envelope_nonce)) {
                runCatching { decrypt_thread_message(existing.raw_item) }.getOrNull() ?: existing
            } else {
                existing
            }
        }
    }

    data class HealingEnvelopeResult(
        val envelope: DecryptedEnvelope?,
        val heal_pending: Boolean,
    )

    suspend fun decrypt_envelope_with_heal(
        encrypted_envelope: String?,
        envelope_nonce: String?,
        message_id: String? = null,
        allow_external_pgp: Boolean = false,
        received_at: String? = null,
    ): HealingEnvelopeResult = withContext(Dispatchers.IO) {
        val keys_epoch = session_key_store.key_readiness_epoch()
        val envelope = try_decrypt_envelope(
            encrypted_envelope,
            envelope_nonce,
            message_id,
            allow_external_pgp = allow_external_pgp,
            received_at = received_at,
        )
        val is_placeholder = envelope?.is_pgp_placeholder == true
        if (!is_placeholder && (envelope != null || !is_sealed_inbound_nonce(envelope_nonce))) {
            return@withContext HealingEnvelopeResult(envelope, false)
        }
        if (!heal_envelope_keys(keys_epoch)) return@withContext HealingEnvelopeResult(envelope, envelope == null)
        HealingEnvelopeResult(
            try_decrypt_envelope(
                encrypted_envelope,
                envelope_nonce,
                message_id,
                allow_external_pgp = allow_external_pgp,
                received_at = received_at,
            ) ?: envelope,
            false,
        )
    }

    data class RuleEnvelopeText(
        val envelope_json: String,
        val body_text: String?,
    )

    suspend fun decrypt_envelope_for_rules(
        encrypted_envelope: String?,
        envelope_nonce: String?,
        message_id: String?,
        received_at: String?,
    ): RuleEnvelopeText? = withContext(Dispatchers.IO) {
        var captured: String? = null
        val sink: (String) -> Unit = { captured = it }
        val allow_external_pgp = ExternalPgpKeyCodec.allows_item_type(null)
        val keys_epoch = session_key_store.key_readiness_epoch()
        var envelope = try_decrypt_envelope(
            encrypted_envelope,
            envelope_nonce,
            message_id,
            allow_external_pgp = allow_external_pgp,
            received_at = received_at,
            json_sink = sink,
        )
        val needs_heal = envelope?.is_pgp_placeholder == true ||
            (envelope == null && is_sealed_inbound_nonce(envelope_nonce))
        if (needs_heal && heal_envelope_keys(keys_epoch)) {
            captured = null
            envelope = try_decrypt_envelope(
                encrypted_envelope,
                envelope_nonce,
                message_id,
                allow_external_pgp = allow_external_pgp,
                received_at = received_at,
                json_sink = sink,
            )
        }
        val json = captured ?: return@withContext null
        val readable = envelope ?: return@withContext null
        if (readable.is_undecryptable || readable.is_decrypt_pending || readable.is_pgp_placeholder) {
            return@withContext null
        }
        RuleEnvelopeText(json, readable.body_text)
    }

    private fun attachment_meta_needs_heal(meta: AttachmentMeta): Boolean =
        meta.is_placeholder || meta.session_key.isBlank()

    private suspend fun heal_attachment_keys_for_message(mail_item_id: String?): Boolean {
        if (mail_item_id.isNullOrBlank()) return false
        val item = resolve_raw_item(mail_item_id) ?: return false
        if (!is_sealed_inbound_nonce(item.envelope_nonce) && InboundAttachmentKeyStore.is_opened(mail_item_id)) return false
        return decrypt_envelope_with_heal(
            item.encrypted_envelope,
            item.envelope_nonce,
            item.id,
            allow_external_pgp = ExternalPgpKeyCodec.allows_item_type(item.item_type ?: item.metadata?.item_type),
            received_at = item.created_at,
        ).envelope != null
    }

    private suspend fun heal_attachment_keys_for_messages(mail_item_ids: Collection<String>): Boolean {
        var healed = false
        for (id in mail_item_ids) {
            if (heal_attachment_keys_for_message(id)) healed = true
        }
        return healed
    }

    private fun ratchet_recently_undecryptable(message_id: String): Boolean =
        ratchet_undecryptable_at.is_recent(message_id, session_key_store.key_readiness_epoch())

    fun clear_caches() {
        HostedRecipientDirectory.clear()
        pbkdf2_key_cache.clear()
        identity_key_cache.clear()
        cached_kek_candidates?.forEach { it.fill(0) }
        cached_kek_candidates = null
        cached_kek_source = null
        cached_metadata = null
        cached_sent_folder_token = null
        runCatching { sent_folder_prefs.edit().remove(sent_folder_prefs_key()).apply() }
        draft_item_cache.clear()
        draft_versions.clear()
        draft_bases.clear()
        opened_drafts.clear()
        copied_draft_ids.clear()
        draft_session_ids.clear()
        ratchet_undecryptable_at.clear()
        thread_snapshot_id_cache.clear()
        offline_prefetch_settled.clear()
        clear_key_trust_lookups()
        InboundAttachmentKeyStore.clear()
        message_preloader.clear()
        org.astermail.android.ui.mail.sanitized_html_memo.clear()
        org.astermail.android.ui.mail.inline_images_memo.clear()
        org.astermail.android.ui.mail.InlineImageStore.clear()
        org.astermail.android.translation.TranslationMemory.clear()
        DecryptedMimeAttachments.clear()
        synchronized(attachment_meta_cache) { attachment_meta_cache.clear() }
    }

    fun clear_account_data() {
        clear_caches()
        ratchet_plaintext_cache.clear()
        sender_pgp_key_cache.clear()
        learned_own_by_account.clear()
        registered_own_addresses = emptySet()
        address_directory_provider?.get()?.clear()
        org.astermail.android.security.SenderTrustStore.clear_contacts()
        org.astermail.android.contacts.ContactPhotoDirectory.clear()
    }

    suspend fun fetch_inbox(
        limit: Int = 50,
        cursor: String? = null,
        item_type: String? = "received",
        label_token: String? = null,
        tag_token: String? = null,
        offset: Int? = null,
        routing_token: String? = null,
        order: String? = null,
        include_spam: Boolean? = null,
        include_trash: Boolean? = null,
        direction: String? = null,
        is_read: Boolean? = null,
        has_attachments: Boolean? = null,
        backfill_envelopes: Boolean = false,
        include_envelope: Boolean? = null,
    ): Result<InboxPage> = runCatching {
        val is_received = item_type == "received"
        val is_plain_inbox = is_received && label_token == null && tag_token == null && routing_token == null
        val is_token_scope = label_token != null || tag_token != null || routing_token != null
        val response = mail_api.list_messages(
            limit = limit,
            cursor = if (is_token_scope) null else cursor,
            offset = if (is_token_scope) offset else null,
            item_type = item_type,
            label_token = label_token,
            tag_token = tag_token,
            is_snoozed = if (is_received) false else null,
            is_archived = if (is_plain_inbox) false else null,
            is_trashed = if (is_plain_inbox || (is_token_scope && include_trash != true)) false else null,
            is_spam = if (is_plain_inbox) false else null,
            include_spam = include_spam,
            include_trash = include_trash,
            routing_token = routing_token,
            direction = direction,
            order = order,
            group_by_thread = conversation_grouping,
            skip_total = if (cursor != null || (offset ?: 0) > 0) true else null,
            pinned_first = true,
            is_read = is_read,
            has_attachments = has_attachments,
            include_envelope = include_envelope,
            exclude_moved_sent = exclude_moved_sent_for(item_type),
        )
        val filtered_raw = if (is_received) {
            val now_ms = System.currentTimeMillis()
            response.items.filter { raw ->
                val until = raw.snoozed_until ?: raw.metadata?.snoozed_until
                until == null || (parse_timestamp_ms(until) ?: 0L) <= now_ms
            }
        } else response.items
        if (item_type?.trim()?.lowercase() in OWN_AUTHORED_ITEM_TYPES) {
            filtered_raw.forEach { remember_own_authored(it.id) }
        }
        if (label_token != null && include_envelope != false) offer_unlocked_folder_rekey(label_token, response.items)
        val batch = decrypt_items_batch(filtered_raw, list_envelope_backfill_budget_ms(backfill_envelopes))
        val next_cursor = if (is_token_scope && response.next_cursor == null && response.has_more) {
            ((offset ?: 0) + response.items.size).toString()
        } else {
            response.next_cursor
        }
        val moved_out = if (item_type == "sent") {
            batch.visible.filter { it.is_moved_out_of_sent }.mapTo(HashSet()) { it.id }
        } else {
            emptySet<String>()
        }
        InboxPage(
            items = if (moved_out.isEmpty()) batch.visible else batch.visible.filterNot { it.id in moved_out },
            has_more = response.has_more,
            next_cursor = next_cursor,
            total = response.total.takeIf { it >= 0 },
            raw_ids = if (moved_out.isEmpty()) batch.server_ids else batch.server_ids - moved_out,
        )
    }

    private fun offer_unlocked_folder_rekey(label_token: String, items: List<MailItem>) {
        MailLegacyFolderHook.folder_opened(label_token)
        val provider = storage_rekey_service_provider ?: return
        runCatching {
            val folder_id = org.astermail.android.folders.folder_lock_store.unlocked_protected_folder_id(label_token)
                ?: return
            val rows = items.filter { it.item_type == "sent" || it.item_type == "draft" }.map { item ->
                org.astermail.android.crypto.storage_rotation.json_object(
                    "id" to item.id,
                    "item_type" to item.item_type,
                    "encrypted_envelope" to item.encrypted_envelope,
                    "envelope_nonce" to item.envelope_nonce,
                    "has_attachments" to item.has_attachments,
                    "attachment_count" to item.attachment_count,
                )
            }
            provider.get().offer_unlocked_folder_items(folder_id, rows)
        }
    }

    private fun parse_timestamp_ms(value: String): Long? = runCatching {
        java.time.Instant.parse(value).toEpochMilli()
    }.getOrElse {
        runCatching { java.time.OffsetDateTime.parse(value).toInstant().toEpochMilli() }.getOrNull()
    }

    suspend fun fetch_sent(limit: Int = 50, cursor: String? = null, order: String? = null, is_read: Boolean? = null, has_attachments: Boolean? = null, include_envelope: Boolean? = null): Result<InboxPage> {
        return fetch_inbox(limit, cursor, "sent", label_token = null, order = order, is_read = is_read, has_attachments = has_attachments, include_envelope = include_envelope)
    }

    suspend fun fetch_drafts(limit: Int = 50, cursor: String? = null): Result<InboxPage> = runCatching {
        val response = mail_api.list_drafts(limit = limit, cursor = cursor)
        val hidden = hidden_draft_ids()
        response.items.forEach { draft ->
            draft_item_cache[draft.id] = draft
            remember_own_authored(draft.id)
        }
        val items = withContext(Dispatchers.IO) {
            response.items
                .filterNot { hidden.contains(it.id) }
                .map { draft -> decrypt_draft_item_isolated(draft) }
        }
        InboxPage(
            items = items,
            has_more = response.has_more,
            next_cursor = response.next_cursor,
            total = null,
            raw_ids = items.mapTo(HashSet()) { it.id },
        )
    }

    suspend fun fetch_starred(limit: Int = 50, cursor: String? = null, order: String? = null, is_read: Boolean? = null, has_attachments: Boolean? = null, include_envelope: Boolean? = null): Result<InboxPage> = runCatching {
        val response = mail_api.list_messages(limit = limit, cursor = cursor, is_starred = true, skip_total = if (cursor != null) true else null, order = order, group_by_thread = conversation_grouping, pinned_first = true, is_read = is_read, has_attachments = has_attachments, include_envelope = include_envelope)
        val batch = decrypt_items_batch(response.items)
        InboxPage(batch.visible.filterNot { it.is_spam }, response.has_more, response.next_cursor, response.total.takeIf { it >= 0 }, batch.server_ids)
    }

    suspend fun fetch_trash(limit: Int = 50, cursor: String? = null, order: String? = null, is_read: Boolean? = null, has_attachments: Boolean? = null, include_envelope: Boolean? = null): Result<InboxPage> = runCatching {
        val response = mail_api.list_messages(limit = limit, cursor = cursor, is_trashed = true, skip_total = if (cursor != null) true else null, order = order, group_by_thread = conversation_grouping, pinned_first = true, is_read = is_read, has_attachments = has_attachments, include_envelope = include_envelope)
        val batch = decrypt_items_batch(response.items)
        InboxPage(batch.visible, response.has_more, response.next_cursor, response.total.takeIf { it >= 0 }, batch.server_ids)
    }

    suspend fun fetch_spam(limit: Int = 50, cursor: String? = null, order: String? = null, is_read: Boolean? = null, has_attachments: Boolean? = null, include_envelope: Boolean? = null): Result<InboxPage> = runCatching {
        val response = mail_api.list_messages(limit = limit, cursor = cursor, is_spam = true, skip_total = if (cursor != null) true else null, order = order, group_by_thread = conversation_grouping, pinned_first = true, is_read = is_read, has_attachments = has_attachments, include_envelope = include_envelope)
        val batch = decrypt_items_batch(response.items)
        InboxPage(batch.visible, response.has_more, response.next_cursor, response.total.takeIf { it >= 0 }, batch.server_ids)
    }

    suspend fun fetch_archive(limit: Int = 50, cursor: String? = null, order: String? = null, is_read: Boolean? = null, has_attachments: Boolean? = null, include_envelope: Boolean? = null): Result<InboxPage> = runCatching {
        val response = mail_api.list_messages(limit = limit, cursor = cursor, is_archived = true, skip_total = if (cursor != null) true else null, order = order, group_by_thread = conversation_grouping, pinned_first = true, is_read = is_read, has_attachments = has_attachments, include_envelope = include_envelope)
        val batch = decrypt_items_batch(response.items)
        InboxPage(batch.visible, response.has_more, response.next_cursor, response.total.takeIf { it >= 0 }, batch.server_ids)
    }

    suspend fun fetch_scheduled(limit: Int = 50, cursor: String? = null, @Suppress("UNUSED_PARAMETER") order: String? = null): Result<InboxPage> = runCatching {
        val offset = cursor?.toIntOrNull() ?: 0
        val voucher_owner = session_key_store.get_user_id()
        val voucher_epoch = session_key_store.account_session_epoch()
        val vouched_before = if (offset == 0 && voucher_owner != null) {
            withContext(Dispatchers.IO) { session_key_store.scheduled_voucher_ids(voucher_owner) }
        } else {
            null
        }
        val response = scheduled_api.list_scheduled(limit = limit, offset = offset)
        val active = response.items.filter { it.status in ACTIVE_SCHEDULED_STATUSES }
        if (voucher_owner != null && !vouched_before.isNullOrEmpty()) {
            scheduled_voucher_scope.launch {
                try {
                    prune_scheduled_vouchers(voucher_owner, voucher_epoch, vouched_before, response, offset)
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                }
            }
        }
        val untagged_snapshot = scheduled_untagged_snapshot(response, offset)
        val items = coroutineScope {
            active.map { summary ->
                async(Dispatchers.IO) { decrypt_scheduled_summary(summary, untagged_snapshot) }
            }.awaitAll()
        }
        val next_offset = offset + response.items.size
        val has_more = next_offset < response.total
        val ordered = items.sortedBy { it.timestamp }
        InboxPage(
            ordered,
            has_more,
            if (has_more) next_offset.toString() else null,
            response.total.toInt(),
            ordered.map { it.id }.toSet(),
        )
    }

    private val scheduled_voucher_sweeps = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val scheduled_voucher_locks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    internal var scheduled_voucher_scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO,
    )
    private val scheduled_voucher_absent = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Set<String>>>()
    internal var scheduled_voucher_clock: () -> Long = System::currentTimeMillis

    private fun same_voucher_session(owner: String, epoch: Long): Boolean =
        session_key_store.get_user_id() == owner && session_key_store.account_session_epoch() == epoch

    private suspend fun prune_scheduled_vouchers(
        owner: String,
        epoch: Long,
        vouched_before: Set<String>,
        page: org.astermail.android.api.scheduled.ListScheduledResponse,
        offset: Int,
    ) {
        if (offset != 0 || vouched_before.isEmpty()) return
        if (page.items.isEmpty() || page.total <= 0) return
        scheduled_voucher_locks.computeIfAbsent(owner) { Mutex() }.withLock {
            prune_scheduled_vouchers_locked(owner, epoch, vouched_before, page)
        }
    }

    private suspend fun prune_scheduled_vouchers_locked(
        owner: String,
        epoch: Long,
        vouched_before: Set<String>,
        page: org.astermail.android.api.scheduled.ListScheduledResponse,
    ) {
        if (!same_voucher_session(owner, epoch)) return
        val first_ids = page.items.mapTo(HashSet()) { it.id }
        if (first_ids.size != page.items.size) return
        if (page.items.size.toLong() == page.total) {
            val active = page.items.filter { it.status in ACTIVE_SCHEDULED_STATUSES }.mapTo(HashSet()) { it.id }
            scheduled_voucher_absent.remove(owner)
            session_key_store.drop_scheduled_vouchers(owner, vouched_before.filterNot { it in active })
            return
        }
        val first_active = page.items.filter { it.status in ACTIVE_SCHEDULED_STATUSES }.mapTo(HashSet()) { it.id }
        scheduled_voucher_absent.computeIfPresent(owner) { _, record ->
            val remaining = record.second - first_active
            if (remaining.isEmpty()) null else record.first to remaining
        }
        val finished = vouched_before.filter { it in first_ids && it !in first_active }
        if (finished.isNotEmpty()) session_key_store.drop_scheduled_vouchers(owner, finished)
        val unseen = vouched_before.filterNotTo(HashSet()) { it in first_ids }
        if (unseen.isEmpty()) return
        if (page.total > SCHEDULED_VOUCHER_SWEEP_MAX_ITEMS) return
        val last = scheduled_voucher_sweeps[owner]
        val now = scheduled_voucher_clock()
        if (last != null && now >= last && now - last < SCHEDULED_VOUCHER_SWEEP_INTERVAL_MS) return
        scheduled_voucher_sweeps[owner] = now
        val listing = sweep_scheduled_listing(page) { same_voucher_session(owner, epoch) } ?: return
        if (!same_voucher_session(owner, epoch)) return
        val active = listing.filter { it.status in ACTIVE_SCHEDULED_STATUSES }.mapTo(HashSet()) { it.id }
        val absent = unseen.filterNotTo(HashSet()) { it in active }
        val prior = scheduled_voucher_absent.put(owner, epoch to absent)
        if (prior == null || prior.first != epoch) return
        session_key_store.drop_scheduled_vouchers(owner, absent.filter { it in prior.second })
    }

    private suspend fun sweep_scheduled_listing(
        first: org.astermail.android.api.scheduled.ListScheduledResponse,
        still_current: () -> Boolean,
    ): List<org.astermail.android.api.scheduled.ScheduledSummary>? {
        val items = ArrayList(first.items)
        val ids = first.items.mapTo(HashSet()) { it.id }
        repeat(SCHEDULED_VOUCHER_SWEEP_MAX_PAGES) {
            if (items.size.toLong() == first.total) return items
            if (!still_current()) return null
            val listed = try {
                scheduled_api.list_scheduled(limit = SCHEDULED_SNAPSHOT_PAGE_SIZE, offset = items.size)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                return null
            }
            if (listed.total != first.total || listed.items.isEmpty()) return null
            for (item in listed.items) {
                if (!ids.add(item.id)) return null
                items.add(item)
            }
            if (items.size.toLong() > first.total) return null
        }
        return if (items.size.toLong() == first.total) items else null
    }

    private suspend fun scheduled_untagged_snapshot(
        page: org.astermail.android.api.scheduled.ListScheduledResponse,
        offset: Int,
    ): org.astermail.android.storage.ScheduledUntaggedSnapshot {
        session_key_store.scheduled_untagged_snapshot()?.let { return it }
        val taken_ms = System.currentTimeMillis()
        val ids = all_scheduled_ids(page, offset) ?: return org.astermail.android.storage.ScheduledUntaggedSnapshot.EMPTY
        val snapshot = session_key_store.put_scheduled_untagged_snapshot(
            org.astermail.android.storage.ScheduledUntaggedSnapshot.taken_at(ids, taken_ms),
        )
        if (snapshot == org.astermail.android.storage.ScheduledUntaggedSnapshot.EMPTY) return snapshot
        try {
            auth_repository.get().record_scheduled_untagged_snapshot(snapshot)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
        }
        return session_key_store.scheduled_untagged_snapshot() ?: snapshot
    }

    private suspend fun all_scheduled_ids(
        page: org.astermail.android.api.scheduled.ListScheduledResponse,
        offset: Int,
    ): Set<String>? {
        val ids = HashSet<String>()
        var next = 0
        var current: org.astermail.android.api.scheduled.ListScheduledResponse? = if (offset == 0) page else null
        repeat(SCHEDULED_SNAPSHOT_MAX_PAGES) {
            val listed = current ?: try {
                scheduled_api.list_scheduled(limit = SCHEDULED_SNAPSHOT_PAGE_SIZE, offset = next)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                return null
            }
            current = null
            listed.items.forEach { ids.add(it.id) }
            next += listed.items.size
            if (listed.items.isEmpty() || next >= listed.total) return ids
        }
        return null
    }

    private fun fallback_scheduled_item(
        summary: org.astermail.android.api.scheduled.ScheduledSummary,
    ): InboxItem = InboxItem(
        id = summary.id,
        thread_token = summary.id,
        thread_message_count = 1,
        sender_name = "",
        sender_email = "",
        subject = "",
        preview = "",
        timestamp = summary.scheduled_at,
        is_read = true,
        is_starred = false,
        is_encrypted = true,
        has_attachments = summary.has_attachments,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = emptyList(),
        is_undecryptable = true,
        raw_item = MailItem(
            id = summary.id,
            item_type = "scheduled",
            scheduled_at = summary.scheduled_at,
            send_status = summary.status,
            send_error = summary.failure_reason,
            created_at = summary.created_at,
            message_ts = summary.scheduled_at,
            is_external = summary.is_external,
            is_read = true,
        ),
    )

    suspend fun fetch_scheduled_content(id: String): Result<ScheduledMessageContent?> = runCatching {
        val detail = scheduled_api.get_scheduled(id)
        val snapshot = session_key_store.scheduled_untagged_snapshot()
            ?: org.astermail.android.storage.ScheduledUntaggedSnapshot.EMPTY
        decrypt_scheduled_envelope(detail, snapshot)?.let(::scheduled_message_content)
    }

    private suspend fun decrypt_scheduled_summary(
        summary: org.astermail.android.api.scheduled.ScheduledSummary,
        untagged_snapshot: org.astermail.android.storage.ScheduledUntaggedSnapshot,
    ): InboxItem {
        remember_own_authored(summary.id)
        val detail = runCatching { scheduled_api.get_scheduled(summary.id) }.getOrNull()
            ?: return fallback_scheduled_item(summary)
        val envelope = decrypt_scheduled_envelope(detail, untagged_snapshot)
        val recipients = envelope?.optJSONArray("to_recipients")?.let { array ->
            (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
        } ?: emptyList()
        val cc = envelope?.optJSONArray("cc_recipients")?.let { array ->
            (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
        } ?: emptyList()
        val bcc = envelope?.optJSONArray("bcc_recipients")?.let { array ->
            (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
        } ?: emptyList()
        val subject = envelope?.optString("subject").orEmpty()
        val body = envelope?.optString("body").orEmpty()
        val from = envelope?.optJSONObject("from")
        val sender_email = from?.optString("email").orEmpty().ifBlank { get_user_email().orEmpty() }
        val sender_name = from?.optString("name").orEmpty().ifBlank { sender_email }

        return InboxItem(
            id = detail.id,
            thread_token = detail.thread_token?.takeIf { it.isNotBlank() } ?: detail.id,
            thread_message_count = 1,
            sender_name = sender_name,
            sender_email = sender_email,
            subject = subject.ifBlank { context.getString(R.string.no_subject) },
            preview = clean_preview("", body),
            timestamp = detail.scheduled_at,
            is_read = true,
            is_starred = false,
            is_encrypted = true,
            has_attachments = detail.has_attachments,
            is_trashed = false,
            is_archived = false,
            is_spam = false,
            labels = emptyList(),
            to_addresses = recipients + cc + bcc,
            is_undecryptable = envelope == null,
            raw_item = MailItem(
                id = detail.id,
                item_type = "scheduled",
                thread_token = detail.thread_token,
                scheduled_at = detail.scheduled_at,
                send_status = detail.status,
                send_error = detail.failure_reason ?: summary.failure_reason,
                created_at = detail.created_at,
                message_ts = detail.scheduled_at,
                is_external = detail.is_external,
                is_read = true,
            ),
        )
    }

    private fun decrypt_scheduled_envelope(
        detail: org.astermail.android.api.scheduled.ScheduledDetailResponse,
        untagged_snapshot: org.astermail.android.storage.ScheduledUntaggedSnapshot,
    ): org.json.JSONObject? {
        val ciphertext = runCatching {
            android.util.Base64.decode(detail.encrypted_envelope, android.util.Base64.DEFAULT)
        }.getOrNull() ?: return null
        val nonce = runCatching {
            android.util.Base64.decode(detail.envelope_nonce, android.util.Base64.DEFAULT)
        }.getOrNull() ?: return null

        val ephemeral = detail.ephemeral_key
        if (!ephemeral.isNullOrBlank()) {
            val key = runCatching {
                android.util.Base64.decode(ephemeral, android.util.Base64.DEFAULT)
            }.getOrNull()
            if (key != null) {
                val plaintext = try {
                    runCatching { AesGcm.decrypt(key, nonce, ciphertext) }.getOrNull()
                } finally {
                    key.fill(0)
                }
                if (plaintext != null) return parse_scheduled_envelope(plaintext)?.takeIf { envelope ->
                    scheduled_envelope_vouched(envelope, detail, untagged_snapshot)
                }
            }
        }

        val identity_key = session_key_store.get_identity_key()
        val candidates = buildList {
            if (identity_key != null) add(identity_key)
            session_key_store.get_previous_keys()?.let { addAll(it) }
        }.filter { it.isNotBlank() }.distinct()
        val constants_retired = session_key_store.public_constants_retired()
        for (candidate in candidates) {
            val key = MessageDigest.getInstance("SHA-256")
                .digest((candidate + SCHEDULED_KEY_VERSION).toByteArray(Charsets.UTF_8))
            try {
                val placeholder = is_placeholder_identity_open(candidate, key)
                val plaintext = runCatching { AesGcm.decrypt(key, nonce, ciphertext) }.getOrNull() ?: continue
                val envelope = parse_scheduled_envelope(plaintext)
                if (placeholder) {
                    if (envelope == null || !scheduled_envelope_vouched(envelope, detail, untagged_snapshot)) continue
                    if (!constants_retired) session_key_store.note_public_constant_use()
                }
                return envelope
            } finally {
                key.fill(0)
            }
        }

        if (session_key_store.mail_legacy_retired()) return null
        for (kek in kek_candidates().filterNot(StorageWriteKey::is_public_mail_kek)) {
            val plaintext = runCatching { AccountFieldRead.open_stored(kek, nonce, ciphertext) }.getOrNull()
            if (plaintext != null) {
                promote_kek(kek)
                return parse_scheduled_envelope(plaintext)
            }
        }

        return null
    }

    private fun scheduled_envelope_vouched(
        envelope: org.json.JSONObject,
        detail: org.astermail.android.api.scheduled.ScheduledDetailResponse,
        untagged_snapshot: org.astermail.android.storage.ScheduledUntaggedSnapshot,
    ): Boolean = if (ScheduledContentTag.is_tagged(envelope)) {
        ScheduledContentTag.verifies(envelope, scheduled_tag_keys())
    } else {
        untagged_snapshot.allows(detail.id, detail.updated_at) ||
            scheduled_envelope_digest(detail.encrypted_envelope)
                ?.let { session_key_store.scheduled_write_vouched(detail.id, it) } == true
    }

    private fun scheduled_tag_keys(): List<String> = buildList {
        session_key_store.get_identity_key()?.let { add(it) }
        session_key_store.get_previous_keys()?.let { addAll(it) }
    }

    private fun parse_scheduled_envelope(plaintext: ByteArray): org.json.JSONObject? = try {
        org.json.JSONObject(String(plaintext, Charsets.UTF_8))
    } catch (_: Throwable) {
        null
    } finally {
        plaintext.fill(0)
    }

    suspend fun cancel_scheduled(id: String, without_copy: Boolean = false): Result<Boolean> = runCatching {
        val draft_id = if (without_copy) {
            null
        } else {
            val detail = scheduled_api.get_scheduled(id)
            try {
                save_scheduled_copy(detail)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                throw ScheduledDraftCopyException(error)
            } ?: throw ScheduledDraftCopyException()
        }
        try {
            scheduled_api.cancel_scheduled(id)
        } catch (error: Throwable) {
            if (draft_id != null && is_definite_refusal(error)) delete_draft(draft_id)
            throw error
        }
        session_key_store.drop_scheduled_voucher(id)
        draft_id != null
    }

    private suspend fun save_scheduled_copy(
        detail: org.astermail.android.api.scheduled.ScheduledDetailResponse,
    ): String? {
        suspend fun open(): org.json.JSONObject? {
            val untagged_snapshot = session_key_store.scheduled_untagged_snapshot()
                ?: runCatching { scheduled_untagged_snapshot(scheduled_api.list_scheduled(SCHEDULED_RECHECK_PAGE, 0), 0) }
                    .getOrNull()
                ?: org.astermail.android.storage.ScheduledUntaggedSnapshot.EMPTY
            return decrypt_scheduled_envelope(detail, untagged_snapshot)
        }
        val envelope = open() ?: run {
            account_data_writer.write_key(org.astermail.android.crypto.AccountDataWriter.DRAFT_CONTEXT)?.fill(0)
            open()
        } ?: return null
        fun addresses(field: String): List<String> = envelope.optJSONArray(field)?.let { array ->
            (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
        } ?: emptyList()
        fun text(field: String): String = if (envelope.isNull(field)) "" else envelope.optString(field)
        val body = text("body")
        val reply_to = text("reply_to_id").ifBlank { text("in_reply_to") }
        val thread = detail.thread_token?.takeIf { it.isNotBlank() } ?: text("thread_id").ifBlank { null }
        return save_draft(
            subject = text("subject"),
            body_html = if (looks_like_html_body(body)) body else plain_body_as_html(body),
            sender_email = envelope.optJSONObject("from")?.optString("email")?.ifBlank { null } ?: get_user_email(),
            to = addresses("to_recipients"),
            cc = addresses("cc_recipients"),
            bcc = addresses("bcc_recipients"),
            draft_type = if (reply_to.isNotBlank() || thread != null) "reply" else "new",
            reply_to_id = reply_to.takeIf { is_uuid(it) },
            thread_token = thread,
        ).getOrThrow()
    }

    private val SCHEDULED_RECHECK_PAGE = 50

    private fun plain_body_as_html(body: String): String = body
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\r\n", "\n")
        .replace("\n", "<br>")

    private fun is_definite_refusal(error: Throwable): Boolean = error is ApiError &&
        error !is ApiError.NetworkError &&
        error !is ApiError.NotFoundError &&
        error !is ApiError.ServerError &&
        error !is ApiError.UnknownError

    suspend fun reschedule_scheduled(id: String, scheduled_at: String): Result<Unit> = runCatching {
        val scheduled_at_ms = java.time.Instant.parse(scheduled_at).toEpochMilli()
        if (exceeds_sealed_schedule_window(scheduled_at_ms, System.currentTimeMillis())) {
            throw IllegalStateException(context.getString(R.string.scheduled_too_far_ahead))
        }
        scheduled_api.reschedule(id, scheduled_at)
        Unit
    }

    suspend fun send_scheduled_now(id: String): Result<Unit> = runCatching {
        scheduled_api.send_now(id)
        Unit
    }

    suspend fun fetch_snoozed(limit: Int = 50, cursor: String? = null, order: String? = null, is_read: Boolean? = null, has_attachments: Boolean? = null): Result<InboxPage> = runCatching {
        val response = mail_api.list_messages(limit = limit, cursor = cursor, is_snoozed = true, skip_total = if (cursor != null) true else null, order = order, group_by_thread = conversation_grouping, pinned_first = true, is_read = is_read, has_attachments = has_attachments)
        val batch = decrypt_items_batch(response.items)
        InboxPage(batch.visible, response.has_more, response.next_cursor, response.total.takeIf { it >= 0 }, batch.server_ids)
    }

    suspend fun fetch_thread_draft(thread_token: String): InboxItem? {
        if (thread_token.isBlank()) return null
        val probe = runCatching { mail_api.get_thread_draft(thread_token) }
        val draft = probe.getOrNull() ?: return null
        if (is_draft_leaving_thread(draft.id)) return null
        draft_item_cache[draft.id] = draft
        return withContext(Dispatchers.IO) { decrypt_draft_item(draft) }
    }

    private suspend fun is_draft_leaving_thread(draft_id: String): Boolean {
        if (draft_id in retiring_draft_ids) return true
        return pending_rows_for_current_account().orEmpty().any { row ->
            row.draft_id == draft_id && row.status != STATUS_FAILED && row.status != STATUS_UNDONE
        }
    }

    suspend fun fetch_draft_for_compose(
        draft_id: String,
    ): Result<Pair<InboxItem, DecryptedEnvelope?>> = runCatching {
        val queued = queued_draft_payload(draft_id)
        val server = try {
            find_server_draft(draft_id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (queued == null) throw error
            null
        }
        if (queued == null && server != null) {
            opened_drafts[server.id] = DraftBase(server.version, listOfNotNull(server_content_hash(server)))
        } else {
            opened_drafts.remove(draft_id)
        }
        val found = if (queued == null) {
            server ?: throw IllegalStateException("draft not found")
        } else {
            (server ?: queued_draft_stub(draft_id, queued)).copy(
                encrypted_content = queued.content.orEmpty(),
                content_nonce = queued.nonce.orEmpty(),
                has_attachments = queued.count > 0,
                attachment_count = queued.count,
            )
        }
        val envelope = account_data_writer.retry_after_key_load {
            withContext(Dispatchers.IO) {
                try_decrypt_envelope(
                    found.encrypted_content,
                    found.content_nonce,
                    found.id,
                    include_draft_attachments = true,
                    own_authored_only = true,
                )
            }
        }
        if (envelope == null && !found.encrypted_content.isNullOrBlank()) throw DraftDecryptionException()
        val item = withContext(Dispatchers.IO) { decrypt_draft_item(found) }
        Pair(item, envelope)
    }

    private suspend fun find_server_draft(draft_id: String): org.astermail.android.api.mail.DraftItem? {
        draft_item_cache[draft_id]?.let { return it }
        runCatching { mail_api.get_draft(draft_id) }.getOrNull()?.takeIf { it.id == draft_id }?.let { return it }
        var cursor: String? = null
        var pages = 0
        while (pages < 50) {
            val response = mail_api.list_drafts(limit = 100, cursor = cursor)
            response.items.firstOrNull { it.id == draft_id }?.let { return it }
            if (!response.has_more || response.next_cursor == null) break
            cursor = response.next_cursor
            pages++
        }
        return null
    }

    private suspend fun queued_draft_payload(draft_id: String): PendingActionPayload? {
        val queue = pending_action_queue ?: return null
        val account = current_account_id()?.takeIf { it.isNotBlank() } ?: return null
        queue.await_loaded()
        return queue.for_account(account).lastOrNull { action ->
            action.kind == PendingActionKind.save_draft &&
                (action.payload.key == draft_id || draft_id in action.payload.ids) &&
                action.payload.content != null &&
                action.payload.nonce != null
        }?.payload
    }

    private fun queued_draft_stub(draft_id: String, queued: PendingActionPayload) =
        org.astermail.android.api.mail.DraftItem(
            id = draft_id,
            draft_type = normalize_draft_type(queued.value ?: "new"),
            reply_to_id = queued.reply_to,
            thread_token = queued.token,
        )

    suspend fun fetch_draft_source_link(draft_id: String): Pair<String, Boolean>? {
        val draft = draft_item_cache[draft_id]
            ?: runCatching { mail_api.get_draft(draft_id) }.getOrNull()?.takeIf { it.id == draft_id }
            ?: return null
        draft.forward_from_id?.takeIf { it.isNotBlank() }?.let { return it to true }
        val parent = draft.reply_to_id?.takeIf { it.isNotBlank() } ?: return null
        return parent to (draft.draft_type == "forward")
    }

    suspend fun fetch_source_item(item_id: String): org.astermail.android.api.mail.MailItem = mail_api.get_message(item_id)

    suspend fun fetch_folder_for_search(folder: String, max_pages: Int = 25): Result<List<InboxItem>> = runCatching {
        val seen = HashSet<String>()
        val all = mutableListOf<InboxItem>()
        var cursor: String? = null
        var pages = 0
        while (pages < max_pages) {
            pages++
            val items: List<InboxItem>
            val next: String?
            when (folder) {
                "sent" -> {
                    val response = mail_api.list_messages(
                        limit = 200,
                        cursor = cursor,
                        item_type = "sent",
                        skip_total = true,
                    )
                    items = decrypt_items_parallel(response.items)
                    next = if (response.has_more) response.next_cursor else null
                }
                "drafts" -> {
                    val response = fetch_drafts(limit = 50, cursor = cursor).getOrThrow()
                    items = response.items
                    next = if (response.has_more) response.next_cursor else null
                }
                else -> return@runCatching emptyList()
            }
            for (item in items) if (seen.add(item.id)) all.add(item)
            if (next == null) break
            cursor = next
        }
        all.toList()
    }

    suspend fun fetch_all_for_search(max_pages: Int = 100): Result<List<InboxItem>> = runCatching {
        val seen = HashSet<String>()
        val all = mutableListOf<InboxItem>()
        suspend fun drain(
            is_trashed: Boolean? = null,
            is_archived: Boolean? = null,
            is_spam: Boolean? = null,
            item_type: String? = null,
        ) {
            var cursor: String? = null
            repeat(max_pages) {
                val response = mail_api.list_messages(
                    limit = 200,
                    cursor = cursor,
                    item_type = item_type,
                    is_trashed = is_trashed,
                    is_archived = is_archived,
                    is_spam = is_spam,
                    skip_total = true,
                )
                val received = response.items.filter { it.item_type == null || it.item_type == "received" }
                val items = decrypt_items_parallel(received).map {
                    it.copy(
                        is_trashed = is_trashed ?: it.is_trashed,
                        is_archived = is_archived ?: it.is_archived,
                        is_spam = is_spam ?: it.is_spam,
                    )
                }
                for (item in items) if (seen.add(item.id)) all.add(item)
                if (!response.has_more || response.next_cursor == null) return
                cursor = response.next_cursor
            }
        }
        drain(is_trashed = true)
        drain(is_archived = true)
        drain(is_spam = true)
        drain(item_type = "all")
        all.toList()
    }

    suspend fun persist_opened_thread(thread_token: String, messages: List<ThreadMessageDecrypted>) {
        if (messages.isEmpty()) return
        val owner = current_cache_owner()
        withContext(Dispatchers.IO) {
            store_for_owner(owner) {
                store_message_bodies(messages)
                store_thread_snapshot(thread_token, messages)
            }
            prefetch_sender_profiles(messages.map { org.astermail.android.ui.mail.displayed_sender_email(it.display_sender_email, it.sender_email) })
        }
    }

    private val thread_page_states = java.util.concurrent.ConcurrentHashMap<String, ThreadPageState>()

    private fun current_thread_page_limit(): Int = thread_page_limit(
        org.astermail.android.api.network.thread_message_load_limit(
            org.astermail.android.api.network.low_network_state.active(),
        ),
    )

    fun thread_has_more_messages(thread_token: String): Boolean =
        thread_page_states[thread_token]?.has_more == true

    fun thread_loads_newer_messages(thread_token: String): Boolean =
        thread_page_states[thread_token]?.loads_newer == true

    fun reset_thread_paging(thread_token: String) {
        thread_page_states.remove(thread_token)
    }

    suspend fun fetch_thread(
        thread_token: String,
        persist: Boolean = true,
        on_partial: ((ThreadDecryptProgress<ThreadMessageDecrypted>) -> Unit)? = null,
    ): Result<List<ThreadMessageDecrypted>> = runCatching {
        val owner = current_cache_owner()
        val page_limit = current_thread_page_limit()
        val response = mail_api.get_thread_page(thread_token, page_limit)
        if (thread_page_states[thread_token]?.has_progressed != true) {
            thread_page_states[thread_token] = ThreadPageState.from_first_page(response)
        }
        val unique = response.messages.distinctBy { it.id }
        val capped = if (unique.size > page_limit) unique.takeLast(page_limit) else unique
        withContext(Dispatchers.IO) {
            val keys_epoch = session_key_store.key_readiness_epoch()
            val decrypted = decrypt_thread_items(capped, on_partial)
            val healed = heal_undecryptable_thread_messages(decrypted, keys_epoch)
            if (persist) {
                store_for_owner(owner) {
                    store_message_bodies(healed)
                    store_thread_snapshot(thread_token, healed)
                }
                prefetch_sender_profiles(healed.map { org.astermail.android.ui.mail.displayed_sender_email(it.display_sender_email, it.sender_email) })
            }
            healed
        }
    }

    private suspend fun decrypt_thread_items(
        messages: List<ThreadMessageItem>,
        on_partial: ((ThreadDecryptProgress<ThreadMessageDecrypted>) -> Unit)?,
    ): List<ThreadMessageDecrypted> = decrypt_thread_progressively(
        messages = messages,
        needs_refill = ::needs_thread_envelope_refill,
        refill = { waiting -> refill_thread_envelopes(waiting, ::fetch_envelope_single) },
        decrypt = { msg -> decrypt_thread_message(msg) },
        shows_early = { msg -> !msg.is_undecryptable && !msg.is_pgp_placeholder && !msg.is_body_pending },
        on_partial = on_partial,
        decrypt_context = thread_decrypt_dispatcher,
        decrypt_deadline_ms = THREAD_MESSAGE_DECRYPT_DEADLINE_MS,
        on_late = ::late_thread_message,
    )

    suspend fun fetch_more_thread_messages(
        thread_token: String,
        known_ids: Set<String>,
    ): Result<List<ThreadMessageDecrypted>> = runCatching {
        val owner = current_cache_owner()
        val state = thread_page_states[thread_token] ?: return@runCatching emptyList()
        val cursor = state.claim() ?: return@runCatching emptyList()
        val page = try {
            if (state.loads_newer) {
                mail_api.get_thread_page(thread_token, current_thread_page_limit(), after = cursor)
            } else {
                mail_api.get_thread_page(thread_token, current_thread_page_limit(), before = cursor)
            }
        } catch (error: Throwable) {
            state.release(cursor)
            throw error
        }
        val fresh = page.messages.distinctBy { it.id }.filter { it.id !in known_ids }
        state.advance(page, fresh.size)
        if (fresh.isEmpty()) return@runCatching emptyList()
        withContext(Dispatchers.IO) {
            val keys_epoch = session_key_store.key_readiness_epoch()
            val decrypted = decrypt_thread_items(fresh, null)
            val healed = heal_undecryptable_thread_messages(decrypted, keys_epoch)
            store_for_owner(owner) { store_message_bodies(healed) }
            healed
        }
    }

    fun thread_token_for(original_email_id: String): String? {
        if (!is_uuid(original_email_id)) return null
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(("astermail-thread:" + original_email_id).toByteArray(Charsets.UTF_8))
            android.util.Base64.encodeToString(digest, android.util.Base64.NO_WRAP)
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun get_or_create_thread_token(
        original_email_id: String,
        existing_thread_token: String?,
    ): String? {
        if (!existing_thread_token.isNullOrBlank()) return existing_thread_token
        val server_thread_token = try {
            mail_api.get_message(original_email_id).thread_token?.takeIf { it.isNotBlank() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        if (server_thread_token != null) return server_thread_token
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(("astermail-thread:" + original_email_id).toByteArray(Charsets.UTF_8))
            val thread_token = android.util.Base64.encodeToString(digest, android.util.Base64.NO_WRAP)
            try {
                mail_api.create_thread(thread_token, "", "")
            } catch (conflict: org.astermail.android.api.ApiError.Conflict) {
                Unit
            } catch (e: org.astermail.android.api.ApiError.UnknownError) {
                if (!e.detail.contains("already exists", ignoreCase = true)) throw e
            }
            try {
                mail_api.link_mail_to_thread(original_email_id, thread_token)
            } catch (conflict: org.astermail.android.api.ApiError.Conflict) {
                Unit
            } catch (e: org.astermail.android.api.ApiError.UnknownError) {
                if (!e.detail.contains("already", ignoreCase = true)) throw e
            }
            thread_token
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun fetch_single_message(item_id: String): Result<InboxItem> = runCatching {
        val item = mail_api.get_message(item_id).copy(thread_unread_count = null)
        withContext(Dispatchers.IO) {
            val readiness = capture_decrypt_readiness(session_key_store)
            val decrypted = try {
                decrypt_inbox_item(item)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                fallback_undecryptable_item(item, readiness, error)
            }
            if (decrypted.is_undecryptable && is_sealed_inbound_nonce(item.envelope_nonce) &&
                heal_envelope_keys(readiness.key_epoch)
            ) {
                runCatching { decrypt_inbox_item(item) }.getOrElse { decrypted }
            } else {
                decrypted
            }
        }
    }

    private val sent_moves_prefs by lazy {
        context.getSharedPreferences("aster_sent_moves", android.content.Context.MODE_PRIVATE)
    }

    val supports_sent_moves: Boolean
        get() = session_key_store.get_user_id()?.let { account_id ->
            runCatching { sent_moves_prefs.getBoolean(account_id, false) }.getOrDefault(false)
        } ?: false

    private fun exclude_moved_sent_for(item_type: String?): Boolean? =
        if (item_type == "sent" && supports_sent_moves) true else null

    suspend fun get_stats(): Result<MailUserStatsResponse> = runCatching {
        val account_id = session_key_store.get_user_id()
        val stats = mail_api.get_stats()
        if (account_id != null && account_id == session_key_store.get_user_id()) {
            runCatching { sent_moves_prefs.edit().putBoolean(account_id, stats.sent_not_moved != null).apply() }
        }
        stats
    }

    suspend fun mark_read(item_id: String, is_read: Boolean, raw_item: MailItem? = null): Result<Unit> =
        run_or_queue(
            if (is_read) PendingActionKind.mark_read else PendingActionKind.mark_unread,
            PendingActionPayload(ids = listOf(item_id), value = PENDING_PATCH_MODE),
            Unit,
        ) { mark_read_now(item_id, is_read, raw_item) }

    private suspend fun mark_read_now(item_id: String, is_read: Boolean, raw_item: MailItem? = null): Result<Unit> = runCatching {
        val resolved = raw_item ?: resolve_action_item(item_id)
        val request = build_metadata_patch(resolved, mapOf("is_read" to is_read))
        mail_api.patch_metadata(item_id, request)
        Unit
    }

    private suspend fun resolve_raw_item(item_id: String): MailItem? =
        runCatching { mail_api.get_message(item_id) }.getOrNull()

    private suspend fun resolve_action_item(item_id: String): MailItem? {
        val result = runCatching { mail_api.get_message(item_id) }
        rethrow_if_transient(result.exceptionOrNull())
        return result.getOrNull()
    }

    private fun rethrow_if_transient(error: Throwable?) {
        if (error == null) return
        if (error is CancellationException || is_transient_failure(error)) throw error
    }

    suspend fun mark_thread_message_read(message: ThreadMessageItem, is_read: Boolean): Result<Unit> =
        run_or_queue(
            if (is_read) PendingActionKind.mark_read else PendingActionKind.mark_unread,
            PendingActionPayload(ids = listOf(message.id), value = PENDING_PATCH_MODE),
            Unit,
        ) { mark_thread_message_read_now(message, is_read) }

    private suspend fun mark_thread_message_read_now(message: ThreadMessageItem, is_read: Boolean): Result<Unit> = runCatching {
        val carrier = MailItem(
            id = message.id,
            encrypted_metadata = message.encrypted_metadata,
            metadata_nonce = message.metadata_nonce,
            metadata_version = message.metadata_version,
            metadata = message.metadata,
        )
        mail_api.patch_metadata(message.id, build_metadata_patch(carrier, mapOf("is_read" to is_read)))
        Unit
    }

    suspend fun toggle_star(item_id: String, is_starred: Boolean, raw_item: MailItem? = null): Result<Unit> =
        run_or_queue(
            if (is_starred) PendingActionKind.star else PendingActionKind.unstar,
            PendingActionPayload(ids = listOf(item_id), value = PENDING_PATCH_MODE),
            Unit,
        ) { toggle_star_now(item_id, is_starred, raw_item) }

    private suspend fun toggle_star_now(item_id: String, is_starred: Boolean, raw_item: MailItem? = null): Result<Unit> = runCatching {
        val resolved = raw_item ?: resolve_action_item(item_id)
        val request = build_metadata_patch(resolved, mapOf("is_starred" to is_starred))
        mail_api.patch_metadata(item_id, request)
        Unit
    }

    suspend fun toggle_pin(item_id: String, is_pinned: Boolean, raw_item: MailItem? = null): Result<Unit> =
        run_or_queue(
            if (is_pinned) PendingActionKind.pin else PendingActionKind.unpin,
            PendingActionPayload(ids = listOf(item_id)),
            Unit,
        ) { toggle_pin_now(item_id, is_pinned, raw_item) }

    private suspend fun toggle_pin_now(item_id: String, is_pinned: Boolean, raw_item: MailItem? = null): Result<Unit> = runCatching {
        val resolved = raw_item ?: resolve_action_item(item_id)
        val request = build_metadata_patch(resolved, mapOf("is_pinned" to is_pinned))
        mail_api.patch_metadata(item_id, request)
        Unit
    }

    suspend fun set_category(item_id: String, category: String, raw_item: MailItem? = null): Result<MailItem> =
        write_category(item_id, category, pinned = true, raw_item = raw_item).map { it.item }

    suspend fun category_thread_targets(thread_token: String): Result<List<MailItem>> = runCatching {
        mail_api.get_thread_messages(thread_token).messages
            .distinctBy { it.id }
            .filter { it.is_reaction != true && (it.item_type == null || it.item_type == "received") }
            .mapNotNull { message ->
                val meta = decrypt_blob_metadata(message.encrypted_metadata, message.metadata_nonce) ?: message.metadata
                if (meta?.is_trashed == true || meta?.is_spam == true || meta?.is_archived == true) {
                    return@mapNotNull null
                }
                MailItem(
                    id = message.id,
                    item_type = message.item_type,
                    thread_token = thread_token,
                    encrypted_metadata = message.encrypted_metadata,
                    metadata_nonce = message.metadata_nonce,
                    message_ts = message.message_ts,
                    created_at = message.created_at,
                    is_read = message.is_read,
                    is_starred = message.is_starred,
                    metadata = meta,
                )
            }
    }

    suspend fun write_category(
        item_id: String,
        category: String?,
        pinned: Boolean,
        raw_item: MailItem? = null,
    ): Result<CategoryWrite> =
        runCatching {
            val known = raw_item?.takeIf { !it.encrypted_metadata.isNullOrBlank() && !it.metadata_nonce.isNullOrBlank() }
            val first = known ?: mail_api.get_message(item_id)
            val first_opened = open_item_metadata(first)
            val resolved = if (known != null && first_opened == null) {
                runCatching { mail_api.get_message(item_id) }.getOrNull()
                    ?.takeIf { !it.encrypted_metadata.isNullOrBlank() && !it.metadata_nonce.isNullOrBlank() }
                    ?.takeIf { it.encrypted_metadata != first.encrypted_metadata || it.metadata_nonce != first.metadata_nonce }
                    ?: first
            } else {
                first
            }
            val opened = if (resolved === first) first_opened else open_item_metadata(resolved)
            val has_blob = !resolved.encrypted_metadata.isNullOrBlank() && !resolved.metadata_nonce.isNullOrBlank()
            if (opened == null && has_blob) {
                throw MetadataUndecryptableException()
            }
            val plaintext = opened?.plaintext
            val decrypted = plaintext?.let { decode_metadata_plaintext(it) }
            val now = java.time.Instant.now().toString()
            val base = decrypted?.let { merge_server_flags(it, resolved) } ?: default_metadata_for(resolved, now)
            val updated = base.copy(category = category, category_pinned = pinned && category != null, updated_at = now)
            val merged_json = merge_metadata_json(metadata_json, plaintext, updated)
            org.astermail.android.crypto.StorageKeyGate.await_write_key(session_key_store).fill(0)
            val (encrypted, nonce) = encrypt_metadata_plaintext(merged_json, metadata_write_key())
                ?: throw IllegalStateException("metadata key unavailable")
            mail_api.patch_metadata(item_id, PatchMetadataRequest(encrypted_metadata = encrypted, metadata_nonce = nonce))
            CategoryWrite(
                item = resolved.copy(
                    encrypted_metadata = encrypted,
                    metadata_nonce = nonce,
                    metadata_version = (resolved.metadata_version ?: 0) + 1,
                    metadata = updated,
                ),
                prior_category = decrypted?.category,
                prior_pinned = decrypted?.category_pinned == true && decrypted.category != null,
            )
        }

    private fun default_metadata_for(item: MailItem, now: String): MailItemMetadata = MailItemMetadata(
        is_read = item.is_read ?: false,
        is_starred = item.is_starred ?: false,
        is_pinned = item.is_pinned ?: false,
        is_trashed = item.is_trashed ?: false,
        is_archived = item.is_archived ?: false,
        is_spam = item.is_spam ?: false,
        has_attachments = item.has_attachments ?: false,
        attachment_count = item.attachment_count ?: 0,
        message_ts = item.message_ts ?: now,
        created_at = now,
        updated_at = now,
        item_type = item.item_type ?: "received",
    )

    suspend fun snooze(item_id: String, snoozed_until_iso: String): Result<Unit> =
        run_or_queue(
            PendingActionKind.snooze,
            PendingActionPayload(ids = listOf(item_id), value = snoozed_until_iso),
            Unit,
        ) { snooze_now(item_id, snoozed_until_iso) }

    private suspend fun snooze_now(item_id: String, snoozed_until_iso: String): Result<Unit> = runCatching {
        snooze_api.snooze(
            org.astermail.android.api.snooze.SnoozeRequest(
                mail_item_id = item_id,
                snoozed_until = snoozed_until_iso,
            ),
        )
        Unit
    }

    data class SnoozeBulkOutcome(val failed_ids: Set<String> = emptySet(), val skipped: Int = 0)

    suspend fun snooze_bulk(item_ids: List<String>, snoozed_until_iso: String): Result<SnoozeBulkOutcome> =
        run_or_queue(
            PendingActionKind.snooze,
            PendingActionPayload(ids = item_ids, value = snoozed_until_iso),
            SnoozeBulkOutcome(),
        ) { snooze_bulk_now(item_ids, snoozed_until_iso) }

    private suspend fun snooze_bulk_now(item_ids: List<String>, snoozed_until_iso: String): Result<SnoozeBulkOutcome> {
        val failed = mutableSetOf<String>()
        var skipped = 0
        for (chunk in item_ids.filter { it.isNotBlank() }.distinct().chunked(SNOOZE_BULK_LIMIT)) {
            try {
                val response = snooze_api.bulk_snooze(
                    org.astermail.android.api.snooze.BulkSnoozeRequest(
                        mail_item_ids = chunk,
                        snoozed_until = snoozed_until_iso,
                    ),
                )
                skipped += (chunk.size - response.snoozed_count).coerceAtLeast(0)
            } catch (error: Throwable) {
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                if (is_transient_failure(error) || error is ApiError.UnauthorizedError) return Result.failure(error)
                failed.addAll(chunk)
            }
        }
        return Result.success(SnoozeBulkOutcome(failed, skipped))
    }

    suspend fun unsnooze(item_id: String): Result<Unit> =
        run_or_queue(PendingActionKind.unsnooze, PendingActionPayload(ids = listOf(item_id)), Unit) {
            unsnooze_now(item_id)
        }

    private suspend fun unsnooze_now(item_id: String): Result<Unit> = runCatching {
        snooze_api.unsnooze_by_mail_item(item_id)
    }

    suspend fun unsnooze_bulk(item_ids: List<String>): Result<Set<String>> =
        run_or_queue(PendingActionKind.unsnooze, PendingActionPayload(ids = item_ids), emptySet()) {
            unsnooze_bulk_now(item_ids)
        }

    private suspend fun unsnooze_bulk_now(item_ids: List<String>): Result<Set<String>> {
        val failed = mutableSetOf<String>()
        var per_item = false
        for (chunk in item_ids.filter { it.isNotBlank() }.distinct().chunked(SNOOZE_BULK_LIMIT)) {
            if (!per_item) {
                try {
                    snooze_api.bulk_unsnooze(org.astermail.android.api.snooze.BulkUnsnoozeRequest(mail_item_ids = chunk))
                    continue
                } catch (error: Throwable) {
                    if (error is CancellationException && error !is TimeoutCancellationException) throw error
                    if (!is_missing_endpoint(error)) {
                        if (is_transient_failure(error) || error is ApiError.UnauthorizedError) return Result.failure(error)
                        failed.addAll(chunk)
                        continue
                    }
                    per_item = true
                }
            }
            for (id in chunk) {
                val error = unsnooze_now(id).exceptionOrNull() ?: continue
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                if (is_transient_failure(error) || error is ApiError.UnauthorizedError) return Result.failure(error)
                failed.add(id)
            }
        }
        return Result.success(failed)
    }

    private fun is_missing_endpoint(error: Throwable): Boolean =
        error is ApiError.NotFoundError || (error is ApiError.ServerError && error.code == 405)

    suspend fun list_notifiable_folders(): Result<List<org.astermail.android.api.labels.LabelItem>> = runCatching {
        labels_api.list_labels(include_counts = true)
            .labels
            .filter {
                !it.is_system &&
                    (it.unread_count ?: 0L) > 0L &&
                    !org.astermail.android.folders.is_folder_protected(it)
            }
    }

    suspend fun add_label_to_item(item_id: String, label_token: String, moved_from_sent: Boolean? = null): Result<Unit> =
        run_or_queue(
            PendingActionKind.add_label,
            PendingActionPayload(ids = listOf(item_id), token = label_token, value = PENDING_PATCH_MODE, moved_from_sent = moved_from_sent),
            Unit,
        ) { add_label_to_item_now(item_id, label_token, moved_from_sent) }

    private suspend fun add_label_to_item_now(item_id: String, label_token: String, moved_from_sent: Boolean? = null): Result<Unit> = runCatching {
        mail_api.add_label_to_item(item_id, label_token, moved_from_sent)
    }

    suspend fun move_to_folder_bulk(
        item_ids: List<String>,
        folder_token: String,
        from_label_token: String? = null,
        moved_from_sent: Boolean? = null,
    ): Set<String> {
        if (item_ids.isEmpty()) return emptySet()
        return run_or_queue_set(
            PendingActionKind.move_to_folder,
            PendingActionPayload(ids = item_ids, token = folder_token, from_token = from_label_token, moved_from_sent = moved_from_sent),
        ) { move_to_folder_bulk_now(item_ids, folder_token, from_label_token, moved_from_sent) }
    }

    private suspend fun move_to_folder_bulk_now(
        item_ids: List<String>,
        folder_token: String,
        from_label_token: String? = null,
        moved_from_sent: Boolean? = null,
    ): Set<String> {
        if (item_ids.isEmpty()) return emptySet()
        val failed = add_label_bulk_now(item_ids, folder_token, moved_from_sent).toMutableSet()
        val moved = item_ids.filter { it !in failed }
        if (moved.isEmpty()) return failed
        if (from_label_token != null && from_label_token != folder_token) {
            failed.addAll(remove_label_bulk_now(moved, from_label_token))
        }
        return failed
    }

    suspend fun remove_label_from_item(item_id: String, label_token: String): Result<Unit> =
        run_or_queue(
            PendingActionKind.remove_label,
            PendingActionPayload(ids = listOf(item_id), token = label_token, value = PENDING_PATCH_MODE),
            Unit,
        ) { remove_label_from_item_now(item_id, label_token) }

    private suspend fun remove_label_from_item_now(item_id: String, label_token: String): Result<Unit> = runCatching {
        mail_api.remove_label_from_item(item_id, label_token)
    }

    suspend fun add_tag_to_item(item_id: String, tag_token: String): Result<Unit> =
        run_or_queue(
            PendingActionKind.add_tag,
            PendingActionPayload(ids = listOf(item_id), token = tag_token, value = PENDING_PATCH_MODE),
            Unit,
        ) { add_tag_to_item_now(item_id, tag_token) }

    private suspend fun add_tag_to_item_now(item_id: String, tag_token: String): Result<Unit> = runCatching {
        mail_api.add_tag_to_item(item_id, tag_token)
    }

    suspend fun remove_tag_from_item(item_id: String, tag_token: String): Result<Unit> =
        run_or_queue(
            PendingActionKind.remove_tag,
            PendingActionPayload(ids = listOf(item_id), token = tag_token, value = PENDING_PATCH_MODE),
            Unit,
        ) { remove_tag_from_item_now(item_id, tag_token) }

    private suspend fun remove_tag_from_item_now(item_id: String, tag_token: String): Result<Unit> = runCatching {
        mail_api.remove_tag_from_item(item_id, tag_token)
    }

    private suspend fun bulk_membership(
        item_ids: List<String>,
        per_item: suspend (String) -> Unit,
        per_chunk: suspend (List<String>) -> Unit,
    ): Set<String> {
        val failed = mutableSetOf<String>()
        item_ids.chunked(METADATA_PATCH_BATCH_SIZE).forEach { chunk ->
            val chunk_error = runCatching { per_chunk(chunk) }.exceptionOrNull() ?: return@forEach
            rethrow_if_transient(chunk_error)
            chunk.forEach { item_id ->
                val item_error = runCatching { per_item(item_id) }.exceptionOrNull() ?: return@forEach
                rethrow_if_transient(item_error)
                failed.add(item_id)
            }
        }
        return failed
    }

    suspend fun add_label_bulk(
        item_ids: List<String>,
        label_token: String,
        moved_from_sent: Boolean? = null,
        include_thread: Boolean? = null,
    ): Set<String> {
        if (item_ids.isEmpty()) return emptySet()
        return run_or_queue_set(
            PendingActionKind.add_label,
            PendingActionPayload(ids = item_ids, token = label_token, moved_from_sent = moved_from_sent, include_thread = include_thread),
        ) { add_label_bulk_now(item_ids, label_token, moved_from_sent, include_thread) }
    }

    private suspend fun add_label_bulk_now(
        item_ids: List<String>,
        label_token: String,
        moved_from_sent: Boolean? = null,
        include_thread: Boolean? = null,
    ): Set<String> =
        bulk_membership(
            item_ids,
            per_item = { mail_api.add_label_to_item(it, label_token, moved_from_sent) },
            per_chunk = {
                mail_api.bulk_add_label(
                    BulkLabelRequest(
                        ids = it,
                        label_token = label_token,
                        include_thread = include_thread ?: conversation_grouping,
                        moved_from_sent = moved_from_sent,
                    ),
                )
            },
        )

    suspend fun remove_label_bulk(item_ids: List<String>, label_token: String): Set<String> {
        if (item_ids.isEmpty()) return emptySet()
        return run_or_queue_set(
            PendingActionKind.remove_label,
            PendingActionPayload(ids = item_ids, token = label_token),
        ) { remove_label_bulk_now(item_ids, label_token) }
    }

    private suspend fun remove_label_bulk_now(item_ids: List<String>, label_token: String): Set<String> =
        bulk_membership(
            item_ids,
            per_item = { mail_api.remove_label_from_item(it, label_token) },
            per_chunk = { mail_api.bulk_remove_label(BulkLabelRequest(ids = it, label_token = label_token, include_thread = conversation_grouping)) },
        )

    suspend fun add_tag_bulk(item_ids: List<String>, tag_token: String): Set<String> {
        if (item_ids.isEmpty()) return emptySet()
        return run_or_queue_set(
            PendingActionKind.add_tag,
            PendingActionPayload(ids = item_ids, token = tag_token),
        ) { add_tag_bulk_now(item_ids, tag_token) }
    }

    private suspend fun add_tag_bulk_now(item_ids: List<String>, tag_token: String): Set<String> =
        bulk_membership(
            item_ids,
            per_item = { mail_api.add_tag_to_item(it, tag_token) },
            per_chunk = { mail_api.bulk_add_tag(BulkTagRequest(ids = it, tag_token = tag_token)) },
        )

    suspend fun remove_tag_bulk(item_ids: List<String>, tag_token: String): Set<String> {
        if (item_ids.isEmpty()) return emptySet()
        return run_or_queue_set(
            PendingActionKind.remove_tag,
            PendingActionPayload(ids = item_ids, token = tag_token),
        ) { remove_tag_bulk_now(item_ids, tag_token) }
    }

    private suspend fun remove_tag_bulk_now(item_ids: List<String>, tag_token: String): Set<String> =
        bulk_membership(
            item_ids,
            per_item = { mail_api.remove_tag_from_item(it, tag_token) },
            per_chunk = { mail_api.bulk_remove_tag(BulkTagRequest(ids = it, tag_token = tag_token)) },
        )

    suspend fun star_bulk(
        item_ids: List<String>,
        is_starred: Boolean,
        raw_items: List<MailItem?> = emptyList(),
    ): Result<Unit> = run_or_queue(
        if (is_starred) PendingActionKind.star else PendingActionKind.unstar,
        PendingActionPayload(ids = item_ids),
        Unit,
    ) { star_bulk_now(item_ids, is_starred, raw_items) }

    private suspend fun star_bulk_now(
        item_ids: List<String>,
        is_starred: Boolean,
        raw_items: List<MailItem?> = emptyList(),
    ): Result<Unit> = runCatching {
        patch_metadata_for_items(item_ids, raw_items, mapOf("is_starred" to is_starred), require_patch = true)
    }

    suspend fun star_scope(folder: String, is_starred: Boolean): Result<BulkScopeResponse> =
        run_or_queue(
            PendingActionKind.star_scope,
            PendingActionPayload(folder = folder, value = is_starred.toString()),
            queued_scope_response(0),
        ) { star_scope_now(folder, is_starred) }

    private suspend fun star_scope_now(folder: String, is_starred: Boolean): Result<BulkScopeResponse> = runCatching {
        mail_api.bulk_action(
            BulkScopeRequest(
                action = if (is_starred) "star" else "unstar",
                scope = folder_to_bulk_scope(folder),
            ),
        )
    }

    private suspend fun patch_metadata_with_retry(
        item_id: String,
        request: PatchMetadataRequest,
    ): Boolean {
        var last_error: Throwable? = null
        repeat(METADATA_PATCH_ATTEMPTS) { attempt ->
            last_error = runCatching { mail_api.patch_metadata(item_id, request) }.exceptionOrNull() ?: return true
            if (attempt < METADATA_PATCH_ATTEMPTS - 1) {
                delay(METADATA_PATCH_RETRY_DELAY_MS * (attempt + 1))
            }
        }
        rethrow_if_transient(last_error)
        return false
    }

    private suspend fun resolve_raw_items(
        item_ids: List<String>,
        raw_items: List<MailItem?>,
    ): List<MailItem?> {
        val resolved = arrayOfNulls<MailItem>(item_ids.size)
        val missing = mutableListOf<Int>()
        item_ids.indices.forEach { index ->
            val known = raw_items.getOrNull(index)
            if (known != null) resolved[index] = known else missing.add(index)
        }
        missing.chunked(METADATA_RESOLVE_CONCURRENCY).forEach { chunk ->
            coroutineScope {
                chunk.map { index ->
                    async(Dispatchers.IO) { index to resolve_action_item(item_ids[index]) }
                }.awaitAll()
            }.forEach { (index, item) -> resolved[index] = item }
        }
        return resolved.toList()
    }

    private suspend fun bulk_patch_with_retry(items: List<BulkPatchMetadataItem>): Boolean {
        var last_error: Throwable? = null
        repeat(METADATA_PATCH_ATTEMPTS) { attempt ->
            val result = runCatching { mail_api.bulk_patch_metadata(BulkPatchMetadataRequest(items)) }
            last_error = result.exceptionOrNull() ?: return true
            if (attempt < METADATA_PATCH_ATTEMPTS - 1) {
                delay(METADATA_PATCH_RETRY_DELAY_MS * (attempt + 1))
            }
        }
        rethrow_if_transient(last_error)
        return false
    }

    private suspend fun patch_metadata_for_items(
        item_ids: List<String>,
        raw_items: List<MailItem?>,
        updates: Map<String, Any>,
        require_patch: Boolean = false,
    ) {
        if (item_ids.isEmpty()) return
        val resolved = resolve_raw_items(item_ids, raw_items)
        val requests = item_ids.mapIndexed { index, item_id ->
            item_id to build_metadata_patch(resolved.getOrNull(index), updates)
        }
        var failures = 0
        requests.chunked(METADATA_PATCH_BATCH_SIZE).forEach { chunk ->
            val batch = chunk.map { (item_id, request) ->
                BulkPatchMetadataItem(
                    id = item_id,
                    encrypted_metadata = request.encrypted_metadata,
                    metadata_nonce = request.metadata_nonce,
                    is_read = request.is_read,
                    is_starred = request.is_starred,
                    is_pinned = request.is_pinned,
                    is_trashed = request.is_trashed,
                    is_archived = request.is_archived,
                    is_spam = request.is_spam,
                )
            }
            if (bulk_patch_with_retry(batch)) return@forEach
            chunk.forEach { (item_id, request) ->
                if (!patch_metadata_with_retry(item_id, request)) failures++
            }
        }
        if (require_patch && failures > 0) {
            throw IllegalStateException("metadata patch failed for $failures of ${item_ids.size} items")
        }
    }

    suspend fun archive(
        item_ids: List<String>,
        raw_items: List<MailItem?> = emptyList(),
        thread_tokens: List<String> = emptyList(),
    ): Result<Unit> =
        run_or_queue(PendingActionKind.archive, PendingActionPayload(ids = item_ids, threads = thread_tokens), Unit) {
            archive_now(item_ids, raw_items, thread_tokens)
        }

    private suspend fun archive_now(
        item_ids: List<String>,
        raw_items: List<MailItem?> = emptyList(),
        thread_tokens: List<String> = emptyList(),
    ): Result<Unit> = runCatching {
        val thread_ids = conversation_member_ids(thread_tokens, item_ids)
        bulk_action_by_ids("archive", item_ids + thread_ids)
        val archive_patch = mapOf("is_archived" to true, "is_trashed" to false, "is_spam" to false)
        patch_metadata_for_items(item_ids, raw_items, archive_patch, require_patch = false)
        patch_metadata_for_items(thread_ids, emptyList(), archive_patch, require_patch = false)
        Unit
    }

    private suspend fun conversation_member_ids(thread_tokens: List<String>, exclude: Collection<String>): List<String> {
        val targets = thread_tokens.filter { it.isNotBlank() }.distinct()
        if (targets.isEmpty()) return emptyList()
        val excluded = exclude.toHashSet()
        val ids = LinkedHashSet<String>()
        targets.forEach { token ->
            runCatching { with_rate_limit_wait { mail_api.get_thread_messages(token) } }
                .onSuccess { thread ->
                    thread.messages
                        .filter { it.item_type == "received" && it.is_trashed != true && it.id !in excluded }
                        .forEach { ids.add(it.id) }
                }
                .onFailure { rethrow_if_transient(it) }
        }
        return ids.toList()
    }

    suspend fun trash(
        item_ids: List<String>,
        raw_items: List<MailItem?> = emptyList(),
        thread_tokens: List<String> = emptyList(),
        thread_covered_ids: Set<String> = emptySet(),
    ): Result<Unit> = run_or_queue(
        PendingActionKind.trash,
        PendingActionPayload(ids = item_ids, threads = thread_tokens, covered = thread_covered_ids.toList()),
        Unit,
    ) { trash_now(item_ids, raw_items, thread_tokens, thread_covered_ids) }

    private suspend fun trash_now(
        item_ids: List<String>,
        raw_items: List<MailItem?> = emptyList(),
        thread_tokens: List<String> = emptyList(),
        thread_covered_ids: Set<String> = emptySet(),
    ): Result<Unit> = runCatching {
        val failed_threads = trash_threads(thread_tokens)
        trash_ids_verified(item_ids.filter { it !in thread_covered_ids })
        if (failed_threads.isNotEmpty()) {
            throw IllegalStateException(
                "trash failed for ${failed_threads.size} of ${thread_tokens.size} conversations",
            )
        }
        patch_metadata_for_items(
            item_ids,
            raw_items,
            mapOf(
                "is_trashed" to true,
                "is_archived" to false,
            ),
            require_patch = false,
        )
        Unit
    }

    suspend fun trash_thread(thread_token: String, is_trashed: Boolean = true): Result<Unit> = runCatching {
        mail_api.trash_thread(thread_token, is_trashed)
    }

    private suspend fun trash_threads(thread_tokens: List<String>): Set<String> {
        val targets = thread_tokens.filter { it.isNotBlank() }.distinct()
        if (targets.isEmpty()) return emptySet()
        val failed = mutableSetOf<String>()
        targets.forEach { token ->
            val error = runCatching { with_rate_limit_wait { mail_api.trash_thread(token, true) } }.exceptionOrNull()
                ?: return@forEach
            if (error is ApiError.NotFoundError) return@forEach
            rethrow_if_transient(error)
            failed.add(token)
        }
        return failed
    }

    private suspend fun trash_ids_verified(item_ids: List<String>) {
        val targets = item_ids.filter { it.isNotBlank() }.distinct()
        if (targets.isEmpty()) return
        var affected = 0
        targets.chunked(METADATA_PATCH_BATCH_SIZE).forEach { chunk ->
            affected += with_rate_limit_wait {
                mail_api.bulk_action(BulkScopeRequest(action = "trash", ids = chunk))
            }.affected_count
        }
        if (affected >= targets.size) return
        val uncovered = ids_not_trashed(targets)
        if (uncovered.isNotEmpty()) {
            throw IllegalStateException(
                "trash covered ${targets.size - uncovered.size} of ${targets.size} items",
            )
        }
    }

    private suspend fun ids_not_trashed(item_ids: List<String>): List<String> {
        val covered = mutableSetOf<String>()
        item_ids.chunked(METADATA_RESOLVE_CONCURRENCY).forEach { chunk ->
            coroutineScope {
                chunk.map { id -> async(Dispatchers.IO) { id to item_trashed_or_gone(id) } }.awaitAll()
            }.forEach { (id, done) -> if (done) covered.add(id) }
        }
        return item_ids.filter { it !in covered }
    }

    private suspend fun item_trashed_or_gone(item_id: String): Boolean {
        val result = runCatching { mail_api.get_message(item_id) }
        val error = result.exceptionOrNull()
        if (error is ApiError.NotFoundError) return true
        rethrow_if_transient(error)
        val item = result.getOrNull() ?: return false
        return (item.is_trashed ?: item.metadata?.is_trashed) == true
    }

    suspend fun mark_spam(
        item_ids: List<String>,
        raw_items: List<MailItem?> = emptyList(),
        thread_tokens: List<String> = emptyList(),
    ): Result<Unit> =
        run_or_queue(PendingActionKind.mark_spam, PendingActionPayload(ids = item_ids, threads = thread_tokens), Unit) {
            mark_spam_now(item_ids, raw_items, thread_tokens)
        }

    private suspend fun mark_spam_now(
        item_ids: List<String>,
        raw_items: List<MailItem?> = emptyList(),
        thread_tokens: List<String> = emptyList(),
    ): Result<Unit> = runCatching {
        bulk_action_by_ids("mark_spam", item_ids)
        val thread_ids = spam_threads(thread_tokens, true).filter { it !in item_ids }
        val spam_patch = mapOf(
            "is_spam" to true,
            "is_trashed" to false,
            "is_archived" to false,
        )
        patch_metadata_for_items(item_ids, raw_items, spam_patch, require_patch = false)
        patch_metadata_for_items(thread_ids, emptyList(), spam_patch, require_patch = false)
        Unit
    }

    suspend fun unmark_spam(
        item_ids: List<String>,
        thread_tokens: List<String> = emptyList(),
    ): Result<BulkScopeResponse> =
        run_or_queue(
            PendingActionKind.unmark_spam,
            PendingActionPayload(ids = item_ids, threads = thread_tokens),
            queued_scope_response(item_ids.size),
        ) {
            unmark_spam_now(item_ids, thread_tokens)
        }

    private suspend fun unmark_spam_now(
        item_ids: List<String>,
        thread_tokens: List<String> = emptyList(),
    ): Result<BulkScopeResponse> = runCatching {
        val response = bulk_action_by_ids("unmark_spam", item_ids)
        val thread_ids = spam_threads(thread_tokens, false).filter { it !in item_ids }
        val unspam_patch = mapOf(
            "is_spam" to false,
            "is_trashed" to false,
        )
        patch_metadata_for_items(item_ids, emptyList(), unspam_patch, require_patch = false)
        patch_metadata_for_items(thread_ids, emptyList(), unspam_patch, require_patch = false)
        response
    }

    private suspend fun spam_threads(thread_tokens: List<String>, is_spam: Boolean): List<String> {
        val targets = thread_tokens.filter { it.isNotBlank() }.distinct()
        if (targets.isEmpty()) return emptyList()
        val ids = LinkedHashSet<String>()
        targets.forEach { token ->
            runCatching { with_rate_limit_wait { mail_api.spam_thread(token, is_spam) } }
                .onSuccess { ids.addAll(it.ids) }
                .onFailure { rethrow_if_transient(it) }
        }
        return ids.toList()
    }

    suspend fun report_spam_senders(sender_emails: List<String>) {
        val emails = normalize_sender_emails(sender_emails)
        if (emails.isEmpty()) return
        run_or_queue(PendingActionKind.report_spam_senders, PendingActionPayload(ids = emails), Unit) {
            runCatching { report_spam_senders_now(emails) }
        }
    }

    private suspend fun report_spam_senders_now(sender_emails: List<String>) {
        for (email in normalize_sender_emails(sender_emails)) {
            val domain = email.substringAfterLast('@', "")
            rethrow_if_transient(
                runCatching {
                    mail_api.report_spam_sender(
                        SpamSenderRequest(
                            sender_hash = sha256_hex(email),
                            sender_domain_hash = if (domain.isNotEmpty()) sha256_hex(domain) else null,
                        ),
                    )
                }.exceptionOrNull(),
            )
        }
    }

    suspend fun send_phishing_verdict(verdict: String, link_hosts: List<String>, sender_email: String) {
        val domain = sender_email.trim().lowercase().substringAfterLast('@', "")
        runCatching {
            mail_api.report_phishing(
                PhishingReportRequest(
                    verdict = verdict,
                    domain_hashes = link_hosts.take(50).map { sha256_hex(it) },
                    sender_domain_hash = if (domain.isNotEmpty()) sha256_hex(domain) else null,
                ),
            )
        }
    }

    suspend fun remove_spam_senders(sender_emails: List<String>) {
        val emails = normalize_sender_emails(sender_emails)
        if (emails.isEmpty()) return
        run_or_queue(PendingActionKind.remove_spam_senders, PendingActionPayload(ids = emails), Unit) {
            runCatching { remove_spam_senders_now(emails) }
        }
    }

    private suspend fun remove_spam_senders_now(sender_emails: List<String>) {
        for (email in normalize_sender_emails(sender_emails)) {
            val domain = email.substringAfterLast('@', "")
            rethrow_if_transient(
                runCatching {
                    mail_api.remove_spam_sender(
                        sender_hash = sha256_hex(email),
                        sender_domain_hash = if (domain.isNotEmpty()) sha256_hex(domain) else null,
                    )
                }.exceptionOrNull(),
            )
        }
    }

    private fun normalize_sender_emails(sender_emails: List<String>): List<String> =
        sender_emails
            .map { it.trim().lowercase(java.util.Locale.ROOT) }
            .filter { it.contains('@') }
            .distinct()

    private fun sha256_hex(value: String): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    suspend fun unarchive(
        item_ids: List<String>,
        raw_items: List<MailItem?> = emptyList(),
        thread_tokens: List<String> = emptyList(),
    ): Result<BulkScopeResponse> =
        run_or_queue(
            PendingActionKind.unarchive,
            PendingActionPayload(ids = item_ids, threads = thread_tokens),
            queued_scope_response(item_ids.size),
        ) {
            unarchive_now(item_ids, raw_items, thread_tokens)
        }

    private suspend fun unarchive_now(
        item_ids: List<String>,
        raw_items: List<MailItem?> = emptyList(),
        thread_tokens: List<String> = emptyList(),
    ): Result<BulkScopeResponse> = runCatching {
        val thread_ids = conversation_member_ids(thread_tokens, item_ids)
        val response = bulk_action_by_ids("unarchive", item_ids + thread_ids)
        val unarchive_patch = mapOf("is_archived" to false)
        patch_metadata_for_items(item_ids, raw_items, unarchive_patch, require_patch = false)
        patch_metadata_for_items(thread_ids, emptyList(), unarchive_patch, require_patch = false)
        response
    }

    suspend fun restore_trash(item_ids: List<String>): Result<BulkScopeResponse> =
        run_or_queue(PendingActionKind.restore_trash, PendingActionPayload(ids = item_ids), queued_scope_response(item_ids.size)) {
            restore_trash_now(item_ids)
        }

    private suspend fun restore_trash_now(item_ids: List<String>): Result<BulkScopeResponse> = runCatching {
        val response = bulk_action_by_ids("restore_trash", item_ids)
        patch_metadata_for_items(
            item_ids,
            emptyList(),
            mapOf(
                "is_trashed" to false,
                "is_spam" to false,
            ),
            require_patch = false,
        )
        response
    }

    suspend fun mark_read_bulk(item_ids: List<String>): Result<BulkScopeResponse> =
        run_or_queue(PendingActionKind.mark_read, PendingActionPayload(ids = item_ids), queued_scope_response(item_ids.size)) {
            mark_read_bulk_now(item_ids)
        }

    private suspend fun mark_read_bulk_now(item_ids: List<String>): Result<BulkScopeResponse> = runCatching {
        bulk_action_by_ids("mark_read", item_ids)
    }

    suspend fun mark_thread_read_all(thread_token: String): Result<Unit> =
        run_or_queue(PendingActionKind.mark_thread_read, PendingActionPayload(threads = listOf(thread_token)), Unit) {
            mark_thread_read_all_now(thread_token)
        }

    private suspend fun mark_thread_read_all_now(thread_token: String): Result<Unit> = runCatching {
        mail_api.mark_thread_read(thread_token)
    }

    suspend fun mark_unread_bulk(item_ids: List<String>): Result<BulkScopeResponse> =
        run_or_queue(PendingActionKind.mark_unread, PendingActionPayload(ids = item_ids), queued_scope_response(item_ids.size)) {
            mark_unread_bulk_now(item_ids)
        }

    private suspend fun mark_unread_bulk_now(item_ids: List<String>): Result<BulkScopeResponse> = runCatching {
        bulk_action_by_ids("mark_unread", item_ids)
    }

    suspend fun mark_all_read_scope(folder: String): Result<BulkScopeResponse> =
        run_or_queue(
            PendingActionKind.scope_action,
            PendingActionPayload(folder = folder, value = "mark_read"),
            queued_scope_response(0),
        ) { mark_all_read_scope_now(folder) }

    private suspend fun mark_all_read_scope_now(folder: String): Result<BulkScopeResponse> = runCatching {
        val scope = folder_to_bulk_scope(folder)
        mail_api.bulk_action(BulkScopeRequest(action = "mark_read", scope = scope))
    }

    suspend fun mark_all_unread_scope(folder: String): Result<BulkScopeResponse> =
        run_or_queue(
            PendingActionKind.scope_action,
            PendingActionPayload(folder = folder, value = "mark_unread"),
            queued_scope_response(0),
        ) { mark_all_unread_scope_now(folder) }

    private suspend fun mark_all_unread_scope_now(folder: String): Result<BulkScopeResponse> = runCatching {
        val scope = folder_to_bulk_scope(folder)
        mail_api.bulk_action(BulkScopeRequest(action = "mark_unread", scope = scope))
    }

    suspend fun bulk_scope_action(folder: String, action: String): Result<BulkScopeResponse> =
        run_or_queue(
            PendingActionKind.scope_action,
            PendingActionPayload(folder = folder, value = action),
            queued_scope_response(0),
        ) { bulk_scope_action_now(folder, action) }

    private suspend fun bulk_scope_action_now(folder: String, action: String): Result<BulkScopeResponse> = runCatching {
        val scope = folder_to_bulk_scope(folder)
        var response = mail_api.bulk_action(BulkScopeRequest(action = action, scope = scope))
        var total = response.affected_count
        var attempts = 0
        var stalled = 0
        while (!response.completed && stalled < BULK_SCOPE_COMPLETION_ATTEMPTS && attempts < BULK_SCOPE_MAX_ROUNDS) {
            attempts++
            delay(BULK_SCOPE_COMPLETION_DELAY_MS)
            response = mail_api.bulk_action(BulkScopeRequest(action = action, scope = scope))
            total += response.affected_count
            stalled = if (response.affected_count > 0) 0 else stalled + 1
        }
        if (!response.completed) {
            throw IllegalStateException("bulk $action on $folder did not finish after $attempts retries")
        }
        response.copy(affected_count = total)
    }

    fun action_supports_bulk_scope(action: String): Boolean = when (action) {
        "archive", "trash", "mark_spam", "unmark_spam", "unarchive", "restore_trash", "mark_read", "mark_unread" -> true
        else -> false
    }

    fun folder_supports_bulk_scope(folder: String): Boolean = when (folder) {
        "inbox", "sent", "starred", "trash", "spam", "archive", "snoozed" -> true
        else -> scope_label_token(folder) != null ||
            (folder.startsWith("tag:") && folder.length > "tag:".length)
    }

    internal fun scope_label_token(folder: String): String? = when {
        folder.startsWith("label:") -> folder.removePrefix("label:").takeIf { it.isNotEmpty() }
        folder in SYSTEM_FOLDER_IDS || is_all_mail_folder(folder) -> null
        is_folder_token(folder) -> folder
        else -> null
    }

    suspend fun collect_routing_ids(routing_token: String, direction: String?): Result<ScopeIds> = runCatching {
        val locked = org.astermail.android.folders.folder_lock_store.locked_folder_tokens()
        val ids = LinkedHashSet<String>()
        var offset = 0
        var capped = false
        var pages = 0
        while (pages < SCOPE_ID_MAX_PAGES) {
            pages++
            val response = mail_api.list_messages(
                limit = SCOPE_ID_PAGE_SIZE,
                offset = offset,
                item_type = null,
                is_trashed = false,
                routing_token = routing_token,
                direction = direction,
                group_by_thread = false,
                order = "desc",
                skip_total = true,
                include_envelope = false,
            )
            if (response.items.isEmpty()) break
            offset += response.items.size
            for (raw in response.items) {
                if (raw.is_reaction == true) continue
                if (locked.isNotEmpty() &&
                    org.astermail.android.folders.raw_item_folder_tokens(raw).any { it in locked }
                ) continue
                ids.add(raw.id)
                if (ids.size >= SCOPE_ID_MAX) {
                    capped = true
                    break
                }
            }
            if (capped || !response.has_more) break
        }
        ScopeIds(ids = ids.toList(), capped = capped)
    }

    suspend fun collect_scope_ids(folder: String): Result<ScopeIds> = runCatching {
        require(folder_supports_bulk_scope(folder)) { "folder $folder has no scope listing" }
        val label_token = scope_label_token(folder)
        val tag_token = folder.takeIf { it.startsWith("tag:") }?.removePrefix("tag:")
        val is_token_scope = label_token != null || tag_token != null
        val locked = org.astermail.android.folders.folder_lock_store.locked_folder_tokens()
        val now_ms = System.currentTimeMillis()
        val ids = LinkedHashSet<String>()
        var offset = 0
        var cursor: String? = null
        var capped = false
        var pages = 0
        while (pages < SCOPE_ID_MAX_PAGES) {
            pages++
            val response = mail_api.list_messages(
                limit = SCOPE_ID_PAGE_SIZE,
                cursor = if (is_token_scope) null else cursor,
                offset = if (is_token_scope) offset else null,
                item_type = when (folder) {
                    "inbox" -> "received"
                    "sent" -> "sent"
                    else -> null
                },
                is_starred = if (folder == "starred") true else null,
                is_trashed = when {
                    folder == "trash" -> true
                    folder == "inbox" || is_token_scope -> false
                    else -> null
                },
                is_archived = when (folder) {
                    "archive" -> true
                    "inbox" -> false
                    else -> null
                },
                is_spam = when (folder) {
                    "spam" -> true
                    "inbox", "starred" -> false
                    else -> null
                },
                is_snoozed = when (folder) {
                    "snoozed" -> true
                    "inbox" -> false
                    else -> null
                },
                label_token = label_token,
                tag_token = tag_token,
                group_by_thread = false,
                order = "desc",
                skip_total = true,
                include_envelope = false,
                exclude_moved_sent = exclude_moved_sent_for(folder),
            )
            if (response.items.isEmpty()) break
            offset += response.items.size
            for (raw in response.items) {
                if (raw.is_reaction == true) continue
                if (folder == "inbox") {
                    val until = raw.snoozed_until ?: raw.metadata?.snoozed_until
                    if (until != null && (parse_timestamp_ms(until) ?: 0L) > now_ms) continue
                }
                if (locked.isNotEmpty() &&
                    org.astermail.android.folders.raw_item_folder_tokens(raw).any { it in locked }
                ) continue
                ids.add(raw.id)
                if (ids.size >= SCOPE_ID_MAX) {
                    capped = true
                    break
                }
            }
            if (capped || !response.has_more) break
            if (!is_token_scope) {
                cursor = response.next_cursor ?: break
            }
        }
        ScopeIds(ids = ids.toList(), capped = capped)
    }

    private suspend fun bulk_action_by_ids(action: String, item_ids: List<String>): BulkScopeResponse {
        val chunks = item_ids.chunked(BULK_SCOPE_ID_LIMIT)
        if (chunks.size <= 1) {
            return with_rate_limit_wait { mail_api.bulk_action(BulkScopeRequest(action = action, ids = item_ids)) }
        }
        var affected = 0
        var completed = true
        chunks.forEach { chunk ->
            val response = with_rate_limit_wait { mail_api.bulk_action(BulkScopeRequest(action = action, ids = chunk)) }
            affected += response.affected_count
            completed = completed && response.completed
        }
        return BulkScopeResponse(affected_count = affected, completed = completed)
    }

    internal fun folder_to_bulk_scope(folder: String): org.astermail.android.api.mail.BulkScopeFilter {
        return when (folder) {
            "inbox" -> BulkScopeFilter(
                item_type = "received",
                is_archived = false,
                is_trashed = false,
                is_spam = false,
                is_snoozed = false,
            )
            "sent" -> BulkScopeFilter(
                item_type = "sent",
                is_trashed = false,
                is_spam = false,
                exclude_moved_sent = exclude_moved_sent_for(folder),
            )
            "starred" -> BulkScopeFilter(is_starred = true, is_trashed = false, is_spam = false)
            "trash" -> BulkScopeFilter(is_trashed = true)
            "spam" -> BulkScopeFilter(is_spam = true)
            "archive" -> BulkScopeFilter(is_archived = true, is_trashed = false, is_spam = false)
            "snoozed" -> BulkScopeFilter(is_snoozed = true, is_trashed = false, is_spam = false)
            else -> {
                val label_token = scope_label_token(folder)
                val tag_token = folder.takeIf { it.startsWith("tag:") }?.removePrefix("tag:")?.takeIf { it.isNotEmpty() }
                when {
                    label_token != null -> BulkScopeFilter(label_token = label_token, is_trashed = false, is_spam = false)
                    tag_token != null -> BulkScopeFilter(tag_token = tag_token, is_trashed = false, is_spam = false)
                    else -> throw IllegalArgumentException("folder $folder has no bulk scope")
                }
            }
        }
    }

    suspend fun delete_draft(draft_id: String): Result<Unit> {
        if (is_local_draft_id(draft_id)) {
            val server_id = draft_save_mutex.withLock {
                pending_action_queue?.remove_drafts(draft_id)
                local_draft_server_id(draft_id)
            }
            val result = server_id?.let { delete_draft(it) } ?: Result.success(Unit)
            if (result.isSuccess) {
                forget_local_draft(draft_id)
                _draft_changes.tryEmit(Unit)
            }
            return result
        }
        draft_save_mutex.withLock { pending_action_queue?.remove_drafts(draft_id) }
        val result = run_or_queue(PendingActionKind.delete_draft, PendingActionPayload(ids = listOf(draft_id)), Unit) {
            delete_draft_now(draft_id)
        }
        if (result.isSuccess) {
            forget_draft(draft_id)
            _draft_changes.tryEmit(Unit)
        }
        return result
    }

    private suspend fun delete_draft_now(draft_id: String): Result<Unit> = runCatching {
        val error = runCatching { mail_api.delete_draft(draft_id) }.exceptionOrNull()
        if (error != null && error !is ApiError.NotFoundError) throw error
        forget_draft(draft_id)
        _draft_changes.tryEmit(Unit)
        Unit
    }

    private fun forget_draft(draft_id: String) {
        runCatching { draft_attachments_dir(context.cacheDir, draft_id).deleteRecursively() }
        draft_item_cache.remove(draft_id)
        draft_versions.remove(draft_id)
        draft_bases.remove(draft_id)
        opened_drafts.remove(draft_id)
        runCatching { draft_base_prefs.edit().remove(draft_id).apply() }
        draft_session_ids.entries.removeAll { it.value == draft_id }
    }

    suspend fun delete_permanent(item_id: String): Result<Unit> =
        run_or_queue(PendingActionKind.delete_permanent, PendingActionPayload(ids = listOf(item_id)), Unit) {
            delete_permanent_now(item_id)
        }

    private suspend fun delete_permanent_now(item_id: String): Result<Unit> = runCatching {
        val error = runCatching { mail_api.delete_permanent(item_id) }.exceptionOrNull()
        if (error != null && error !is ApiError.NotFoundError) throw error
        forget_deleted_messages(listOf(item_id))
    }

    suspend fun empty_trash(): Result<Int> =
        run_or_queue(PendingActionKind.empty_trash, PendingActionPayload(), PENDING_UNKNOWN_COUNT) { empty_trash_now() }

    private suspend fun empty_trash_now(): Result<Int> = runCatching {
        val emptied = collect_scope_ids("trash").getOrNull()?.ids.orEmpty()
        val deleted = mail_api.empty_trash().deleted_count
        if (deleted >= emptied.size) forget_deleted_messages(emptied) else drop_cached_copies(emptied)
        deleted
    }

    suspend fun empty_spam(): Result<Int> =
        run_or_queue(PendingActionKind.empty_spam, PendingActionPayload(), PENDING_UNKNOWN_COUNT) { empty_spam_now() }

    private suspend fun empty_spam_now(): Result<Int> = runCatching {
        val emptied = collect_scope_ids("spam").getOrNull()?.ids.orEmpty()
        val deleted = mail_api.empty_spam().deleted_count
        if (deleted >= emptied.size) forget_deleted_messages(emptied) else drop_cached_copies(emptied)
        deleted
    }

    suspend fun bulk_delete_permanent(ids: List<String>): Result<Int> =
        run_or_queue(PendingActionKind.delete_permanent, PendingActionPayload(ids = ids), ids.size) {
            bulk_delete_permanent_now(ids)
        }

    private suspend fun bulk_delete_permanent_now(ids: List<String>): Result<Int> = runCatching {
        var deleted = 0
        ids.filter { it.isNotBlank() }.chunked(PERMANENT_DELETE_BULK_LIMIT).forEach { chunk ->
            val response = with_rate_limit_wait {
                mail_api.bulk_delete_permanent(
                    org.astermail.android.api.mail.BulkPermanentDeleteRequest(ids = chunk),
                )
            }
            deleted += response.deleted_count
            if (response.deleted_count >= chunk.size) forget_deleted_messages(chunk) else drop_cached_copies(chunk)
        }
        deleted
    }

    private fun decrypt_draft_item_isolated(draft: org.astermail.android.api.mail.DraftItem): InboxItem =
        try {
            decrypt_draft_item(draft)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            draft_placeholder_item(draft)
        }

    private fun draft_placeholder_item(draft: org.astermail.android.api.mail.DraftItem): InboxItem =
        draft_row(draft, subject = context.getString(R.string.decrypt_failed_title), preview = "", undecryptable = true)

    private fun draft_row(
        draft: org.astermail.android.api.mail.DraftItem,
        subject: String,
        preview: String,
        undecryptable: Boolean,
    ): InboxItem = InboxItem(
        id = draft.id,
        thread_token = draft.thread_token?.takeIf { it.isNotBlank() } ?: draft.id,
        thread_message_count = 1,
        sender_name = context.getString(R.string.sender_draft),
        sender_email = get_user_email() ?: "",
        subject = subject,
        preview = preview,
        timestamp = draft.updated_at ?: draft.created_at ?: "",
        is_read = true,
        is_starred = false,
        is_encrypted = true,
        has_attachments = draft.has_attachments || draft.attachment_count > 0,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = emptyList(),
        is_undecryptable = undecryptable,
        raw_item = MailItem(
            id = draft.id,
            item_type = "draft",
            encrypted_envelope = draft.encrypted_content,
            envelope_nonce = draft.content_nonce,
            thread_token = draft.thread_token,
            created_at = draft.created_at,
        ),
    )

    private fun decrypt_draft_item(draft: org.astermail.android.api.mail.DraftItem): InboxItem {
        val envelope = try_decrypt_envelope(
            draft.encrypted_content,
            draft.content_nonce,
            draft.id,
            own_authored_only = true,
        )
        if (envelope == null && !draft.encrypted_content.isNullOrBlank()) {
            return draft_placeholder_item(draft)
        }
        return draft_row(
            draft,
            subject = envelope?.subject?.takeIf { it.isNotBlank() } ?: context.getString(R.string.no_subject),
            preview = envelope?.let { clean_preview(it.body_text, it.body_html) } ?: "",
            undecryptable = false,
        )
    }

    private fun fallback_undecryptable_item(
        item: MailItem,
        readiness: DecryptReadiness,
        error: Throwable,
    ): InboxItem {
        val missing = needs_envelope_backfill(item)
        val settling = !missing && classify_decrypt_failure(
            readiness,
            capture_decrypt_readiness(session_key_store),
            is_transient_decrypt_error(error),
        ) == DecryptVerdict.pending
        return fallback_row(item, missing, settling)
    }

    private fun fallback_row(item: MailItem, missing: Boolean, settling: Boolean = false): InboxItem = InboxItem(
        id = item.id,
        thread_token = item.thread_token,
        thread_message_count = item.thread_message_count ?: 1,
        sender_name = context.getString(if (missing || settling) R.string.loading else R.string.encrypted),
        sender_email = "",
        subject = context.getString(if (missing || settling) R.string.loading else R.string.decrypt_failed_title),
        preview = "",
        timestamp = item.message_ts ?: item.created_at ?: "",
        is_read = item.is_read ?: item.metadata?.is_read ?: false,
        is_starred = item.is_starred ?: item.metadata?.is_starred ?: false,
        is_encrypted = true,
        has_attachments = (item.metadata?.has_attachments ?: false) || (item.has_attachments ?: false),
        is_trashed = item.is_trashed ?: item.metadata?.is_trashed ?: false,
        is_archived = item.is_archived ?: item.metadata?.is_archived ?: false,
        is_spam = item.is_spam ?: item.metadata?.is_spam ?: false,
        labels = emptyList(),
        tag_tokens = item.tag_tokens ?: emptyList(),
        routing_token = item.routing_token,
        is_undecryptable = !missing,
        is_decrypt_pending = missing || settling,
        is_envelope_missing = missing,
        is_envelope_settling = settling,
        raw_item = item,
        has_unseen_reaction = item.has_unseen_reaction == true,
    )

    suspend fun decrypt_items_for_cache(items: List<MailItem>): List<InboxItem> =
        decrypt_items_parallel(items)

    suspend fun decrypt_items_for_index_walk(items: List<MailItem>): IndexWalkPage {
        val bodies = java.util.concurrent.ConcurrentHashMap<String, MessageBodyIndexEntity>()
        val visible = decrypt_items_batch(items, body_rows = bodies).visible
        val shown = visible.mapTo(HashSet()) { it.id }
        return IndexWalkPage(visible, bodies.filterKeys { it in shown })
    }

    private suspend fun decrypt_items_parallel(items: List<MailItem>): List<InboxItem> =
        decrypt_items_batch(items).visible

    private data class DecryptBatch(
        val visible: List<InboxItem>,
        val server_ids: Set<String>,
    )

    private suspend fun fetch_envelope_batch(ids: List<String>): List<MailItem> =
        mail_api.batch_messages(ids).items

    suspend fun received_times_for(ids: List<String>): Map<String, String> =
        fetch_envelope_batch(ids).mapNotNull { item -> item.created_at?.let { item.id to it } }.toMap()

    private suspend fun fetch_envelope_single(id: String): MailItem? = mail_api.get_message(id)

    suspend fun refill_missing_envelopes(
        items: List<InboxItem>,
        budget_ms: Long = envelope_refill_budget_ms,
    ): Map<String, InboxItem> =
        withContext(Dispatchers.IO) {
            val raw = items.filter { it.is_envelope_missing }.map { it.raw_item }
            if (raw.isEmpty()) return@withContext emptyMap()
            val filled = refill_missing_envelopes_with_fallback(
                raw,
                ::fetch_envelope_batch,
                ::fetch_envelope_single,
                budget_ms = budget_ms,
            )
            val ready = filled.filterNot(::needs_envelope_backfill)
            if (ready.isEmpty()) return@withContext emptyMap()
            decrypt_items_batch(ready).visible
                .filterNot { it.is_envelope_missing }
                .associateBy { it.id }
        }

    suspend fun resolve_missing_envelope(item: InboxItem): InboxItem {
        if (!item.is_envelope_missing) return item
        val refilled = runCatching { refill_missing_envelopes(listOf(item), envelope_open_budget_ms) }
            .getOrElse { if (it is CancellationException) throw it else emptyMap() }
        refilled[item.id]?.let { return replace_refilled_items(listOf(item), refilled).first() }
        val fetched = runCatching { mail_api.get_message(item.id) }
            .getOrElse { if (it is CancellationException) throw it else null }
            ?: return item
        val merged = merge_backfilled_envelope(item.raw_item, fetched)
        if (needs_envelope_backfill(merged)) return item
        val decrypted = withContext(Dispatchers.IO) {
            decrypt_items_batch(listOf(merged)).visible.firstOrNull()
        } ?: return item
        if (decrypted.is_envelope_missing) return item
        return replace_refilled_items(listOf(item), mapOf(item.id to decrypted)).first()
    }

    private val message_expiries = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun note_message_expiries(items: List<MailItem>) {
        val expiring = items.mapNotNull { item -> item.expires_at?.takeIf { it.isNotBlank() }?.let { item.id to it } }
        if (expiring.isEmpty()) return
        expiring.forEach { (id, expires_at) -> message_expiries[id] = expires_at }
        runCatching {
            expiry_prefs()?.edit()?.also { editor -> expiring.forEach { editor.putString(it.first, it.second) } }?.apply()
        }
    }

    private fun expiry_prefs() = context.getSharedPreferences("aster_message_expiries", Context.MODE_PRIVATE)

    private fun expiry_of(id: String): String? =
        message_expiries[id] ?: runCatching { expiry_prefs()?.getString(id, null) }.getOrNull()

    private fun is_locally_expired(id: String, saved: String? = null): Boolean =
        is_expired_mail(saved ?: expiry_of(id), System.currentTimeMillis())

    private suspend fun decrypt_items_batch(
        source: List<MailItem>,
        backfill_budget_ms: Long = 0L,
        body_rows: java.util.concurrent.ConcurrentHashMap<String, MessageBodyIndexEntity>? = null,
    ): DecryptBatch {
        note_message_expiries(source)
        val snapshot = DecryptBatchSnapshot(legacy_retired = session_key_store.mail_legacy_retired())
        return withContext(Dispatchers.IO + decrypt_batch_snapshot.asContextElement(snapshot)) {
            val items = if (backfill_budget_ms > 0L) {
                try {
                    backfill_missing_envelopes(
                        source,
                        ::fetch_envelope_batch,
                        attempts = envelope_inline_backfill_attempts,
                        budget_ms = backfill_budget_ms,
                        skip_server_unavailable = true,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    source
                }
            } else {
                source
            }
            val keys_epoch = session_key_store.key_readiness_epoch()
            val key_sets = lazy { inbound_ratchet_key_sets() }
            val base_envelopes = java.util.concurrent.ConcurrentHashMap<String, DecryptedEnvelope>()
            open_base_envelopes(items, key_sets, base_envelopes)
            val ratchet_items = items.filter { item ->
                base_envelopes[item.id]?.let { ratchet_body_candidate(it) != null } ?: false
            }
            val overrides = prefetch_ratchet_plaintexts(ratchet_items, key_sets, base_envelopes)
            val gate = kotlinx.coroutines.sync.Semaphore(ENVELOPE_OPEN_CONCURRENCY)
            val decrypted = items.map { item ->
                async(Dispatchers.IO) {
                    gate.withPermit {
                        val readiness = capture_decrypt_readiness(session_key_store)
                        try {
                            decrypt_inbox_item(
                                item,
                                overrides[item.id],
                                key_sets,
                                base_envelopes[item.id],
                                body_rows?.let { rows -> { row -> rows[row.message_id] = row } },
                            )
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Throwable) {
                            fallback_undecryptable_item(item, readiness, error)
                        }
                    }
                }
            }.awaitAll().filterNotNull()
            val healed = heal_undecryptable_items(decrypted, overrides, keys_epoch)
            org.astermail.android.folders.record_item_folders(healed)
            val visible = org.astermail.android.folders.filter_locked_items(healed)
            prefetch_sender_profiles(visible.map { org.astermail.android.ui.mail.displayed_sender_email(it.display_sender_email, it.sender_email) })
            val locked_ids = if (visible.size == healed.size) {
                emptySet()
            } else {
                val shown = visible.mapTo(HashSet()) { it.id }
                healed.asSequence().map { it.id }.filterNot { it in shown }.toHashSet()
            }
            val server_ids = items.asSequence().map { it.id }.filterNot { it in locked_ids }.toHashSet()
            DecryptBatch(visible, server_ids)
        }
    }

    private suspend fun open_base_envelopes(
        items: List<MailItem>,
        key_sets: Lazy<List<InboundRatchetKeySet>>,
        base_envelopes: java.util.concurrent.ConcurrentHashMap<String, DecryptedEnvelope>,
    ) {
        if (items.isEmpty()) return
        val gate = kotlinx.coroutines.sync.Semaphore(ENVELOPE_OPEN_CONCURRENCY)
        coroutineScope {
            items.forEach { item ->
                launch(Dispatchers.IO) {
                    gate.withPermit {
                        runCatching {
                            try_decrypt_envelope(
                                item.encrypted_envelope,
                                item.envelope_nonce,
                                item.id,
                                received_at = item.created_at,
                                decrypt_body_fields = false,
                                key_sets = key_sets,
                                base_sink = base_envelopes,
                                allow_external_pgp = ExternalPgpKeyCodec.allows_item_type(item.item_type ?: item.metadata?.item_type),
                            )
                        }.onFailure { if (it is CancellationException) throw it }
                    }
                }
            }
        }
    }

    private fun prefetch_sender_profiles(emails: List<String>) {
        val addresses = emails.filter { it.isNotBlank() }
        if (addresses.isEmpty()) return
        AsterProfileResolverHolder.shared?.request_all(addresses)
    }

    private fun decrypt_inbox_item(
        item: MailItem,
        ratchet_override: String? = null,
        key_sets: Lazy<List<InboundRatchetKeySet>>? = null,
        base_envelope: DecryptedEnvelope? = null,
        body_sink: ((MessageBodyIndexEntity) -> Unit)? = null,
    ): InboxItem {
        get_user_email()
        note_own_authored(item.id, item.item_type ?: item.metadata?.item_type)
        val readiness = capture_decrypt_readiness(session_key_store)
        var envelope_error: Throwable? = null
        val opened = try_decrypt_envelope(
            item.encrypted_envelope,
            item.envelope_nonce,
            item.id,
            received_at = item.created_at,
            ratchet_override = ratchet_override,
            key_sets = key_sets,
            base_envelope = base_envelope,
            allow_external_pgp = ExternalPgpKeyCodec.allows_item_type(item.item_type ?: item.metadata?.item_type),
            on_error = { envelope_error = it },
        )
        val envelope = hold_unready_pgp_placeholder(
            opened,
            pgp_keys_loaded(item.item_type ?: item.metadata?.item_type),
            readiness,
            capture_decrypt_readiness(session_key_store),
        )
        val is_pgp_held = opened != null && envelope == null
        val is_envelope_missing = envelope == null && needs_envelope_backfill(item)
        val is_undecryptable = envelope?.is_undecryptable
            ?: !item.encrypted_envelope.isNullOrBlank()
        val is_envelope_settling = envelope == null && is_undecryptable && !is_envelope_missing && (
            is_pgp_held ||
                classify_decrypt_failure(
                    readiness,
                    capture_decrypt_readiness(session_key_store),
                    is_transient_decrypt_error(envelope_error),
                ) == DecryptVerdict.pending
            )
        val is_decrypt_pending = (is_undecryptable && envelope?.is_decrypt_pending == true) ||
            is_envelope_missing || is_envelope_settling
        if (body_sink != null && envelope != null && !is_undecryptable && !is_decrypt_pending && !envelope.is_pgp_placeholder) {
            walk_body_index_row_of(
                item.id,
                item.message_ts ?: item.created_at ?: "",
                envelope.body_text,
                envelope.body_html,
                InboundAttachmentKeyStore.filenames(item.id),
                System.currentTimeMillis(),
            )?.let(body_sink)
        }
        val show_placeholder = is_undecryptable && !is_decrypt_pending
        val loading_text = if (is_envelope_missing || is_envelope_settling) {
            context.getString(R.string.loading)
        } else {
            null
        }
        val decrypted_meta = decrypt_blob_metadata(item.encrypted_metadata, item.metadata_nonce)
            ?: item.metadata
        val meta = decrypted_meta?.let { merge_server_flags(it, item) }
        val forwarding = envelope?.let {
            org.astermail.android.ui.mail.resolve_forwarding_display(
                it.from_email,
                it.raw_headers,
                org.astermail.android.ui.mail.ForwardingAuthResults(
                    dkim_result = item.dkim_result,
                    dmarc_result = item.dmarc_result,
                    sender_aligned = item.sender_aligned,
                ),
            )
        }
        return InboxItem(
            id = item.id,
            thread_token = item.thread_token,
            thread_message_count = item.thread_message_count ?: 1,
            sender_name = when {
                show_placeholder -> context.getString(R.string.encrypted)
                loading_text != null -> loading_text
                else -> envelope?.from_name ?: ""
            },
            sender_email = envelope?.from_email ?: "",
            subject = when {
                show_placeholder -> context.getString(R.string.decrypt_failed_title)
                loading_text != null -> loading_text
                else -> envelope?.subject ?: ""
            },
            preview = when {
                show_placeholder -> context.getString(R.string.undecryptable_message_preview)
                is_decrypt_pending -> ""
                else -> envelope?.let { clean_preview(it.body_text, it.body_html) } ?: ""
            },
            timestamp = item.message_ts ?: item.created_at ?: "",
            is_read = inbox_row_is_read(
                item_type = item.item_type,
                server_is_read = item.is_read,
                meta_is_read = meta?.is_read,
                is_trashed = is_message_trashed(item.is_trashed, meta?.is_trashed),
                thread_unread_count = item.thread_unread_count,
                grouped = conversation_grouping,
            ),
            is_starred = item.is_starred ?: meta?.is_starred ?: false,
            is_encrypted = item.encrypted_envelope != null &&
                envelope?.is_unauthenticated != true &&
                envelope?.is_unconfirmed_sender != true,
            has_attachments = (meta?.has_attachments ?: false) || (item.has_attachments ?: false) ||
                DecryptedMimeAttachments.has(item.id),
            is_trashed = is_message_trashed(item.is_trashed, meta?.is_trashed),
            is_archived = (meta?.is_archived ?: false) || (item.is_archived ?: false),
            is_spam = (meta?.is_spam ?: false) || (item.is_spam ?: false),
            labels = item.labels?.mapNotNull { it.folder_token } ?: emptyList(),
            tag_tokens = item.tag_tokens ?: emptyList(),
            category = if (envelope != null) {
                classify(
                    envelope,
                    meta,
                    item.rule_category,
                    custom_categories,
                    learned_category_map,
                    sender_auth_failed(item.spf_result, item.dkim_result, item.dmarc_result),
                    is_primary_locked_mail(envelope.from_email, item.system_origin, item.is_external),
                )
            } else {
                "primary"
            },
            received_on = envelope?.raw_headers?.let {
                org.astermail.android.ui.mail.resolve_inbox_received_on(it, get_user_email())
            },
            display_sender_name = forwarding?.display_sender_name,
            display_sender_email = forwarding?.display_sender_email,
            to_addresses = envelope?.let {
                org.astermail.android.ui.mail.collect_recipient_addresses(it.to, it.cc, it.raw_headers)
            } ?: emptyList(),
            recipient_names = envelope?.let {
                org.astermail.android.ui.mail.envelope_recipient_names(it.to, get_user_email())
            } ?: emptyList(),
            recipient_addresses = envelope?.let {
                org.astermail.android.ui.mail.envelope_recipient_addresses(it.to, get_user_email())
            } ?: emptyList(),
            routing_token = if (item.item_type == "received") {
                item.routing_token?.takeIf { it.isNotBlank() }
            } else {
                null
            },
            is_undecryptable = is_undecryptable,
            raw_item = if (meta != null) item.copy(metadata = meta) else item,
            is_decrypt_pending = is_decrypt_pending,
            sender_verification = envelope?.sender_verification,
            has_unseen_reaction = item.has_unseen_reaction == true,
            is_pgp_placeholder = envelope?.is_pgp_placeholder == true,
            is_envelope_missing = is_envelope_missing,
            is_envelope_settling = is_envelope_settling,
        )
    }

    suspend fun decrypt_single_thread_message(item: ThreadMessageItem): ThreadMessageDecrypted =
        withContext(Dispatchers.IO) {
            val owner = current_cache_owner()
            val readiness = capture_decrypt_readiness(session_key_store)
            val decrypted = decrypt_thread_message(item, readiness)
            val resolved =
                if (needs_envelope_heal(decrypted.is_undecryptable, decrypted.is_pgp_placeholder, item.envelope_nonce) &&
                    heal_envelope_keys(readiness.key_epoch)
                ) {
                    runCatching { decrypt_thread_message(item) }.getOrElse { decrypted }
                } else {
                    decrypted
                }
            store_for_owner(owner) { store_message_bodies(listOf(resolved)) }
            resolved
        }

    private fun merge_server_flags(meta: MailItemMetadata, item: MailItem): MailItemMetadata = meta.copy(
        is_read = item.is_read ?: meta.is_read,
        is_starred = item.is_starred ?: meta.is_starred,
        is_pinned = item.is_pinned ?: meta.is_pinned,
        is_trashed = item.is_trashed ?: meta.is_trashed,
        is_archived = item.is_archived ?: meta.is_archived,
        is_spam = item.is_spam ?: meta.is_spam,
    )

    private fun resolve_read_state(item_type: String?, server_is_read: Boolean?, meta_is_read: Boolean?): Boolean {
        val is_sent_type = item_type == "sent" || item_type == "draft" || item_type == "scheduled"
        if (is_sent_type) return true
        return server_is_read ?: meta_is_read ?: false
    }

    private fun note_own_authored(mail_item_id: String, item_type: String?) {
        if (item_type?.trim()?.lowercase() in OWN_AUTHORED_ITEM_TYPES) {
            remember_own_authored(mail_item_id)
        }
    }

    private fun decrypt_thread_message(
        item: ThreadMessageItem,
        readiness: DecryptReadiness = capture_decrypt_readiness(session_key_store),
    ): ThreadMessageDecrypted {
        get_user_email()
        note_own_authored(item.id, item.item_type ?: item.metadata?.item_type)
        var keys_missing = false
        var envelope_error: Throwable? = null
        val opened = try_decrypt_envelope(
            item.encrypted_envelope,
            item.envelope_nonce,
            item.id,
            received_at = item.created_at,
            on_keys_missing = { keys_missing = true },
            allow_external_pgp = ExternalPgpKeyCodec.allows_item_type(item.item_type ?: item.metadata?.item_type),
            on_error = { envelope_error = it },
        )
        val envelope = hold_unready_pgp_placeholder(
            opened,
            pgp_keys_loaded(item.item_type ?: item.metadata?.item_type),
            readiness,
            capture_decrypt_readiness(session_key_store),
        )
        val is_envelope_settling = envelope == null && !item.encrypted_envelope.isNullOrBlank() && (
            opened != null ||
                classify_decrypt_failure(
                    readiness,
                    capture_decrypt_readiness(session_key_store),
                    is_transient_decrypt_error(envelope_error),
                ) == DecryptVerdict.pending
            )
        val is_body_settling = is_envelope_settling || envelope?.is_decrypt_pending == true ||
            (envelope == null && needs_thread_envelope_refill(item))
        val meta = decrypt_blob_metadata(item.encrypted_metadata, item.metadata_nonce)
            ?: item.metadata
        val to_names = envelope?.to?.map { it.second.ifBlank { it.first } } ?: listOf("me")
        val forwarding = envelope?.let {
            org.astermail.android.ui.mail.resolve_forwarding_display(
                it.from_email,
                it.raw_headers,
                org.astermail.android.ui.mail.ForwardingAuthResults(
                    dkim_result = item.dkim_result,
                    dmarc_result = item.dmarc_result,
                    sender_aligned = item.sender_aligned,
                ),
            )
        }
        return ThreadMessageDecrypted(
            id = item.id,
            sender_name = envelope?.from_name ?: "",
            sender_email = envelope?.from_email ?: "",
            to_label = to_names.joinToString(", "),
            timestamp = item.message_ts ?: item.created_at ?: "",
            body_text = envelope?.body_text ?: "",
            body_html = envelope?.body_html,
            is_encrypted = item.encrypted_envelope != null &&
                envelope?.is_unauthenticated != true &&
                envelope?.is_unconfirmed_sender != true,
            is_read = resolve_read_state(item.item_type, item.is_read, meta?.is_read),
            raw_item = item,
            is_trashed = is_message_trashed(item.is_trashed, meta?.is_trashed),
            to_addresses = envelope?.to?.map { it.second } ?: emptyList(),
            cc_addresses = envelope?.cc?.map { it.second } ?: emptyList(),
            bcc_addresses = envelope?.bcc?.map { it.second } ?: emptyList(),
            has_attachments = (meta?.has_attachments ?: false) || (item.has_attachments ?: false) ||
                DecryptedMimeAttachments.has(item.id),
            raw_headers = envelope?.raw_headers ?: emptyList(),
            is_undecryptable = !is_body_settling &&
                (envelope?.is_undecryptable ?: !item.encrypted_envelope.isNullOrBlank()),
            is_sealed_to_missing_keys = !is_body_settling && envelope == null && keys_missing,
            subject = envelope?.subject ?: "",
            display_sender_name = forwarding?.display_sender_name,
            display_sender_email = forwarding?.display_sender_email,
            is_body_pending = is_body_settling,
            pgp_encrypted = envelope?.pgp_encrypted ?: false,
            pgp_signature = envelope?.pgp_signature
                ?: org.astermail.android.crypto.PgpSignatureStatus.NONE,
            sender_verification = envelope?.sender_verification,
            sent_encryption_scope = envelope?.sent_encryption_scope,
            is_pgp_placeholder = envelope?.is_pgp_placeholder == true,
            e2e_verified = envelope?.ratchet_verified == true,
            own_sealed = envelope?.own_sealed == true,
            sealed_sent_at = envelope?.takeIf { it.details_sealed }?.sent_at,
            signed_sender_name = envelope?.signed_sender_name,
        )
    }

    private fun pgp_placeholder_envelope(is_encrypted_armor: Boolean = true): DecryptedEnvelope =
        pgp_placeholder_envelope_of(
            subject = context.getString(R.string.pgp_encrypted_subject),
            body_text = context.getString(R.string.pgp_encrypted_body),
            is_encrypted_armor = is_encrypted_armor,
        )

    fun decrypt_envelope_public(
        encrypted_envelope: String?,
        envelope_nonce: String?,
        message_id: String? = null,
        allow_external_pgp: Boolean = false,
        received_at: String? = null,
    ): DecryptedEnvelope? = try_decrypt_envelope(
        encrypted_envelope,
        envelope_nonce,
        message_id,
        allow_external_pgp = allow_external_pgp,
        received_at = received_at,
    )

    fun notification_preview(envelope: DecryptedEnvelope): String =
        clean_preview(envelope.body_text, envelope.body_html)

    suspend fun decrypt_item_for_export(item: MailItem): DecryptedEnvelope? =
        decrypt_envelope_with_heal(
            item.encrypted_envelope,
            item.envelope_nonce,
            item.id,
            allow_external_pgp = ExternalPgpKeyCodec.allows_item_type(item.item_type ?: item.metadata?.item_type),
            received_at = item.created_at,
        ).envelope

    private fun try_decrypt_envelope(
        encrypted_envelope: String?,
        envelope_nonce: String?,
        message_id: String? = null,
        ratchet_override: String? = null,
        decrypt_body_fields: Boolean = true,
        include_draft_attachments: Boolean = false,
        key_sets: Lazy<List<InboundRatchetKeySet>>? = null,
        base_envelope: DecryptedEnvelope? = null,
        base_sink: MutableMap<String, DecryptedEnvelope>? = null,
        on_keys_missing: (() -> Unit)? = null,
        allow_external_pgp: Boolean = false,
        received_at: String? = null,
        own_authored_only: Boolean = false,
        on_error: ((Throwable) -> Unit)? = null,
        json_sink: ((String) -> Unit)? = null,
    ): DecryptedEnvelope? {
        if (encrypted_envelope.isNullOrBlank()) return null
        var unauthenticated = false
        var envelope_pgp_signature = org.astermail.android.crypto.PgpSignatureStatus.NONE
        var envelope_own_seal_verified = false
        var own_sealed = true
        return try {
            if (base_envelope != null) {
                return if (decrypt_body_fields) {
                    decrypt_pgp_body_fields(base_envelope, message_id, ratchet_override, allow_external_pgp, received_at)
                } else {
                    base_envelope
                }
            }
            val nonce_bytes = if (envelope_nonce.isNullOrBlank()) null
                else android.util.Base64.decode(envelope_nonce, android.util.Base64.DEFAULT)

            val decrypted: ByteArray = when {
                nonce_bytes == null || nonce_bytes.isEmpty() -> {
                    val raw = android.util.Base64.decode(encrypted_envelope, android.util.Base64.DEFAULT)
                    val text = String(raw, Charsets.UTF_8)
                    if (body_starts_with(text, "-----BEGIN PGP")) {
                        val armored_is_encrypted =
                            body_starts_with(text, PGP_ENCRYPTED_MESSAGE_HEADER)
                        val own_result = try_pgp_decrypt_own_result(text)
                        if (own_authored_only) {
                            if (own_result?.plaintext == null) return null
                            if (own_result?.signature != org.astermail.android.crypto.PgpSignatureStatus.VALID) {
                                throw DraftFormRefusedException()
                            }
                        }
                        val pgp_result = own_result
                            ?: if (allow_external_pgp) try_external_pgp_decrypt(text, null) else null
                        val pgp_plaintext = pgp_result?.plaintext
                        if (pgp_plaintext != null) {
                            envelope_pgp_signature = pgp_result.signature
                            envelope_own_seal_verified = own_result?.plaintext != null &&
                                own_result.signature == org.astermail.android.crypto.PgpSignatureStatus.VALID
                            own_sealed = envelope_own_seal_verified
                            if (!own_authored_only && message_id != null && encrypted_envelope != null && own_result?.plaintext != null &&
                                own_result.signature == org.astermail.android.crypto.PgpSignatureStatus.NONE &&
                                !MimeParser.looks_like_mime(pgp_plaintext)
                            ) {
                                ServerSealHook.offer(message_id, encrypted_envelope)
                            }
                            if (MimeParser.looks_like_mime(pgp_plaintext)) {
                                DecryptedMimeAttachments.keep_from_plaintext(message_id, pgp_plaintext, pgp_result.plaintext_bytes)
                                val mime = MimeParser.parse(pgp_plaintext)
                                if (decrypt_body_fields) note_mime_body_opened(message_id, mime)
                                return DecryptedEnvelope(
                                    subject = "",
                                    body_text = mime.text ?: "",
                                    body_html = mime.html,
                                    from_email = "",
                                    from_name = "",
                                    to = emptyList(),
                                    cc = emptyList(),
                                    sent_at = null,
                                    pgp_encrypted = armored_is_encrypted,
                                    pgp_signature = pgp_result.signature,
                                    own_sealed = envelope_own_seal_verified,
                                )
                            }
                            pgp_plaintext.toByteArray(Charsets.UTF_8)
                        } else {
                            return pgp_placeholder_envelope(armored_is_encrypted)
                        }
                    } else {
                        if (own_authored_only) throw DraftFormRefusedException()
                        unauthenticated = true
                        own_sealed = false
                        raw
                    }
                }
                nonce_bytes.size == 1 && nonce_bytes[0] == 1.toByte() -> {
                    decrypt_envelope_pbkdf2(encrypted_envelope)
                }
                nonce_bytes.size == 1 && nonce_bytes[0] == 2.toByte() -> {
                    if (own_authored_only) {
                        open_draft_v2(encrypted_envelope) ?: throw DraftFormRefusedException()
                    } else {
                        decrypt_envelope_v2(encrypted_envelope) ?: throw EnvelopeKeysMissingException()
                    }
                }
                else -> {
                    val allow_legacy = !mail_legacy_retired_now()
                    (if (own_authored_only) open_with_draft_write_key(encrypted_envelope, nonce_bytes) else null)
                        ?: decrypt_inbound_envelope(encrypted_envelope, nonce_bytes, key_sets?.value)
                        ?.also { opened ->
                            own_sealed = false
                            if (own_authored_only) {
                                opened.fill(0)
                                throw DraftFormRefusedException()
                            }
                        }
                        ?: runCatching {
                            decrypt_envelope_identity_key(encrypted_envelope, nonce_bytes, allow_legacy)
                        }.getOrNull()
                        ?: (if (allow_legacy) decrypt_envelope_legacy_key_material(encrypted_envelope, nonce_bytes) else null)
                            ?.also { own_sealed = false }
                        ?: throw EnvelopeKeysMissingException()
                }
            }

            val json_str = String(decrypted, Charsets.UTF_8)
            decrypted.fill(0)
            json_sink?.invoke(json_str)
            if (own_authored_only && SentEncryptionEvidenceRules.is_legacy_unverified(json_str)) {
                throw DraftFormRefusedException()
            }
            if (SentEncryptionEvidenceRules.is_legacy_unverified(json_str)) {
                envelope_own_seal_verified = false
                own_sealed = false
                if (envelope_pgp_signature == org.astermail.android.crypto.PgpSignatureStatus.VALID) {
                    envelope_pgp_signature = org.astermail.android.crypto.PgpSignatureStatus.UNVERIFIED
                }
            }
            InboundAttachmentKeyStore.register_from_envelope_json(
                message_id,
                json_str,
                unencrypted = unauthenticated,
            )
            val parsed = parse_envelope_json(json_str)?.let { envelope ->
                if (include_draft_attachments) {
                    envelope.copy(draft_attachments = parse_draft_attachments(json_str))
                } else {
                    envelope
                }
            }
            val sent_scope = if (envelope_own_seal_verified) {
                SentEncryptionEvidenceRules.scope_from_envelope_json(json_str)
            } else {
                null
            }
            if (sent_scope != null || own_authored_only) remember_own_authored(message_id)
            val carried = if (envelope_pgp_signature != org.astermail.android.crypto.PgpSignatureStatus.NONE || sent_scope != null) {
                parsed?.copy(
                    pgp_encrypted = false,
                    pgp_signature = envelope_pgp_signature,
                    sent_encryption_scope = sent_scope,
                )
            } else {
                parsed
            }
            val envelope = carried?.copy(
                is_unauthenticated = unauthenticated || carried.is_unauthenticated,
                own_sealed = own_sealed,
            )
            if (envelope != null && message_id != null) base_sink?.put(message_id, envelope)
            when {
                envelope == null -> null
                !decrypt_body_fields -> envelope
                else -> decrypt_pgp_body_fields(envelope, message_id, ratchet_override, allow_external_pgp, received_at)
            }
        } catch (t: Throwable) {
            if (org.astermail.android.BuildConfig.DEBUG) {
                android.util.Log.w("MailRepository", "envelope decrypt failed: ${t.javaClass.simpleName}")
            }
            if (t is EnvelopeKeysMissingException) on_keys_missing?.invoke()
            on_error?.invoke(t)
            null
        }
    }

    private fun note_mime_body_opened(message_id: String?, mime: MimeResult) {
        val text = mime.text.orEmpty()
        if (text.contains(ASTER_SUBJECT_BUNDLE_MARKER) || mime.html?.contains(ASTER_SUBJECT_BUNDLE_MARKER) == true) {
            InboundAttachmentKeyStore.note_unreadable_list(message_id)
        }
        val readable = (mime.text != null || mime.html != null) && !is_body_still_encrypted(text, mime.html)
        InboundAttachmentKeyStore.note_body_checked(message_id, readable)
    }

    private fun open_with_draft_write_key(encrypted_b64: String, nonce: ByteArray): ByteArray? {
        val key = session_key_store.get_account_write_kek(
            org.astermail.android.crypto.AccountDataWriter.DRAFT_CONTEXT,
        ) ?: return null
        try {
            if (key.size != StorageWriteKey.KEY_LENGTH || StorageWriteKey.is_public_mail_kek(key)) return null
            val ciphertext = runCatching {
                android.util.Base64.decode(encrypted_b64, android.util.Base64.DEFAULT)
            }.getOrNull() ?: return null
            return runCatching { aes_gcm_decrypt(ciphertext, key, nonce) }.getOrNull()
        } finally {
            key.fill(0)
        }
    }

    private fun open_draft_v2(encrypted_b64: String): ByteArray? {
        val keys = account_secret_keys()
        try {
            return LevelTwoEnvelope.open_b64(encrypted_b64, keys)
        } finally {
            keys.forEach { it.fill(0) }
        }
    }

    private fun account_secret_keys(): List<ByteArray> {
        val candidates = listOfNotNull(
            session_key_store.get_data_kek(),
            session_key_store.get_account_write_kek(org.astermail.android.crypto.AccountDataWriter.DRAFT_CONTEXT),
        ) + session_key_store.get_account_keks().orEmpty().mapNotNull(StorageWriteKey::decode_key)
        val seen = HashSet<String>()
        val keys = ArrayList<ByteArray>()
        for (key in candidates) {
            val usable = key.size == StorageWriteKey.KEY_LENGTH &&
                !StorageWriteKey.is_public_mail_kek(key) &&
                seen.add(StorageWriteKey.encode_key(key)) &&
                !is_known_login_hash(key)
            if (usable) keys.add(key) else key.fill(0)
        }
        return keys
    }

    private fun is_known_login_hash(kek: ByteArray): Boolean {
        val salts = legacy_key_salts()
        try {
            return salts.any { salt -> is_login_hash_kek(kek, salt) == true }
        } finally {
            salts.forEach { it.fill(0) }
        }
    }

    private fun is_account_token_kek(kek: ByteArray): Boolean =
        session_key_store.get_account_keks().orEmpty().any { encoded ->
            val held = StorageWriteKey.decode_key(encoded) ?: return@any false
            try {
                held.size == kek.size && MessageDigest.isEqual(held, kek)
            } finally {
                held.fill(0)
            }
        }

    private fun kek_candidates(): List<ByteArray> {
        val raw = StorageWriteKey.with_public_fallback(session_key_store.get_decrypt_keks(), session_key_store.public_constants_retired())
        val cached = cached_kek_candidates
        if (cached != null && cached_kek_source == raw) return cached
        val decoded = raw.mapNotNull { kek_b64 ->
            runCatching { android.util.Base64.decode(kek_b64, android.util.Base64.DEFAULT) }.getOrNull()
        }
        cached_kek_source = raw
        cached_kek_candidates = decoded
        return decoded
    }

    private fun promote_kek(kek: ByteArray) {
        StorageWriteKey.note_if_public(session_key_store, kek)
        val current = cached_kek_candidates ?: return
        if (current.firstOrNull() === kek) return
        cached_kek_candidates = listOf(kek) + current.filterNot { it === kek }
    }

    private fun decrypt_envelope_pbkdf2(
        encrypted_b64: String,
        allow_legacy: Boolean = !mail_legacy_retired_now(),
    ): ByteArray {
        val data = android.util.Base64.decode(encrypted_b64, android.util.Base64.DEFAULT)
        val salt = data.sliceArray(0 until 16)
        val iv = data.sliceArray(16 until 28)
        val ciphertext = data.sliceArray(28 until data.size)
        val salt_hex = salt.joinToString("") { "%02x".format(it) }
        if (session_key_store.is_login_salt(salt)) throw EnvelopeKeysMissingException()

        pbkdf2_key_cache.get_copy(salt_hex)?.let { cached ->
            try {
                runCatching { return aes_gcm_decrypt(ciphertext, cached, iv) }
            } finally {
                cached.fill(0)
            }
        }
        for (kek in if (allow_legacy) kek_candidates() else emptyList()) {
            val plaintext = runCatching { aes_gcm_decrypt(ciphertext, kek, iv) }.getOrNull() ?: continue
            promote_kek(kek)
            return settle_fallback_open(plaintext, kek)
        }

        val passphrase = session_key_store.get_passphrase()
            ?: throw IllegalStateException("no passphrase")
        val key_bytes = try {
            derive_password_envelope_key(passphrase, salt)
        } finally {
            passphrase.fill(0)
        }
        val plaintext = runCatching { aes_gcm_decrypt(ciphertext, key_bytes, iv) }.getOrElse {
            key_bytes.fill(0)
            throw IllegalStateException("pbkdf2 decryption failed with all keys")
        }

        pbkdf2_key_cache.put(salt_hex, key_bytes)

        return plaintext
    }

    private fun derive_password_envelope_key(passphrase: ByteArray, salt: ByteArray): ByteArray =
        PasswordKdf.derive_aes_key(passphrase, salt, PBKDF2_ITERATIONS)

    private fun is_login_hash_kek(kek: ByteArray, salt: ByteArray): Boolean? {
        val v1 = legacy_key_material(salt) ?: return null
        try {
            if (MessageDigest.isEqual(v1, kek)) return true
            val v2 = org.astermail.android.auth.LoginProof.derive_v2(v1)
            try {
                return MessageDigest.isEqual(v2, kek)
            } finally {
                v2.fill(0)
            }
        } finally {
            v1.fill(0)
        }
    }

    private fun is_server_derivable_kek(kek: ByteArray): Boolean {
        if (StorageWriteKey.is_public_mail_kek(kek)) return true
        val salts = legacy_key_salts()
        try {
            if (salts.any { salt -> is_login_hash_kek(kek, salt) == true }) return true
            if (is_account_token_kek(kek)) return false
            if (salts.isEmpty()) return true
            return salts.any { salt -> is_login_hash_kek(kek, salt) != false }
        } finally {
            salts.forEach { it.fill(0) }
        }
    }

    private fun mark_server_derivable_open(plaintext: ByteArray): ByteArray {
        try {
            return SentEncryptionEvidenceRules.mark_legacy_unverified(plaintext)
                ?: throw IllegalStateException("unmarkable legacy open")
        } finally {
            plaintext.fill(0)
        }
    }

    private fun settle_fallback_open(plaintext: ByteArray, kek: ByteArray): ByteArray =
        if (is_server_derivable_kek(kek)) mark_server_derivable_open(plaintext) else plaintext

    private fun settle_public_open(plaintext: ByteArray, key: ByteArray, material: String): ByteArray =
        if (StorageWriteKey.is_public_mail_kek(key) || !is_secret_identity_key(material)) {
            mark_server_derivable_open(plaintext)
        } else {
            plaintext
        }

    private fun legacy_key_salts(): List<ByteArray> {
        val current = session_key_store.get_password_salt()
        val retired = session_key_store.get_retired_password_salts()
            .take(org.astermail.android.storage.RetiredLoginSalts.max_per_user)
        val seen = HashSet<String>()
        val salts = ArrayList<ByteArray>()
        for (salt in listOfNotNull(current) + retired) {
            val hex = salt.joinToString("") { "%02x".format(it) }
            if (salt.isEmpty() || !seen.add(hex)) {
                salt.fill(0)
            } else {
                salts.add(salt)
            }
        }
        return salts
    }

    private fun legacy_key_material(salt: ByteArray): ByteArray? {
        val salt_hex = LEGACY_KEY_MATERIAL_CACHE_PREFIX + salt.joinToString("") { "%02x".format(it) }

        pbkdf2_key_cache.get_copy(salt_hex)?.let { cached ->
            return cached
        }

        val passphrase = session_key_store.get_passphrase() ?: return null

        val derived = try {
            CryptoNative.derive_pbkdf2_hash(passphrase, salt, PBKDF2_ITERATIONS)
        } catch (_: Throwable) {
            null
        } finally {
            passphrase.fill(0)
        }

        if (derived != null) pbkdf2_key_cache.put(salt_hex, derived.copyOf())

        return derived
    }

    private fun decrypt_envelope_legacy_key_material(
        encrypted_b64: String,
        nonce: ByteArray,
    ): ByteArray? {
        if (nonce.size != LEGACY_KEY_MATERIAL_NONCE_LENGTH) return null

        val ciphertext = runCatching {
            android.util.Base64.decode(encrypted_b64, android.util.Base64.DEFAULT)
        }.getOrNull() ?: return null
        val salts = legacy_key_salts()

        try {
            for (salt in salts) {
                val key = legacy_key_material(salt) ?: continue
                try {
                    runCatching { aes_gcm_decrypt(ciphertext, key, nonce) }.getOrNull()?.let {
                        return runCatching { mark_server_derivable_open(it) }.getOrNull()
                    }
                } finally {
                    key.fill(0)
                }
            }
            return null
        } finally {
            salts.forEach { it.fill(0) }
        }
    }

    private fun identity_key_cache_tag(identity_key: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(("astermail-key-cache-tag" + identity_key).toByteArray(Charsets.UTF_8))
        return java.util.Base64.getEncoder().withoutPadding().encodeToString(digest.copyOf(12))
    }

    internal fun decrypt_envelope_identity_key(
        encrypted_b64: String,
        nonce: ByteArray,
        allow_legacy: Boolean = !mail_legacy_retired_now(),
    ): ByteArray {
        val ciphertext = android.util.Base64.decode(encrypted_b64, android.util.Base64.DEFAULT)
        if (!allow_legacy) {
            return open_with_current_keys(ciphertext, nonce)
                ?: open_with_older_identity_keys(ciphertext, nonce)
                ?: throw EnvelopeKeysMissingException()
        }
        val identity_key = session_key_store.get_identity_key()
            ?: throw IllegalStateException("no identity key")

        val constants_retired = session_key_store.public_constants_retired()
        val identity_tag = identity_key_cache_tag(identity_key)
        for (version in ENVELOPE_VERSIONS) {
            open_identity_derived(ciphertext, nonce, identity_key, "cur_${identity_tag}_$version", version, constants_retired)
                ?.let { return it }
        }

        val previous_keys = session_key_store.get_previous_keys()
        if (!previous_keys.isNullOrEmpty()) {
            for (prev_key in previous_keys) {
                for (version in ENVELOPE_VERSIONS) {
                    val cache_key = "prev_${identity_key_cache_tag(prev_key)}_$version"
                    open_identity_derived(ciphertext, nonce, prev_key, cache_key, version, constants_retired)
                        ?.let { return it }
                }
            }
        }

        val legacy_identity_keys = session_key_store.get_legacy_identity_keys()
        if (!legacy_identity_keys.isNullOrEmpty()) {
            for (legacy_key in legacy_identity_keys) {
                for (version in ENVELOPE_VERSIONS) {
                    try {
                        val cache_key = "legacy_${legacy_key.hashCode()}_$version"
                        val key = identity_key_cache.get_or_put(cache_key) {
                            val material = (legacy_key + version).toByteArray(Charsets.UTF_8)
                            MessageDigest.getInstance("SHA-256").digest(material)
                        }
                        return aes_gcm_decrypt(ciphertext, key, nonce)
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        val data_kek = session_key_store.get_data_kek()
        if (data_kek != null && data_kek.size == 32) {
            try {
                val public = StorageWriteKey.is_public_mail_kek(data_kek)
                if (!public || !constants_retired) {
                    val plaintext = runCatching { aes_gcm_decrypt(ciphertext, data_kek, nonce) }.getOrNull()
                    if (plaintext != null) {
                        if (!public) return plaintext
                        session_key_store.note_public_constant_use()
                        return mark_server_derivable_open(plaintext)
                    }
                }
            } finally {
                data_kek.fill(0)
            }
        }

        for (raw_key in kek_candidates()) {
            if (raw_key.size != 32) continue
            if (constants_retired && StorageWriteKey.is_public_mail_kek(raw_key)) continue
            val plaintext = runCatching { aes_gcm_decrypt(ciphertext, raw_key, nonce) }.getOrNull() ?: continue
            if (StorageWriteKey.is_public_mail_kek(raw_key)) session_key_store.note_public_constant_use()
            promote_kek(raw_key)
            return settle_fallback_open(plaintext, raw_key)
        }

        throw IllegalStateException("all identity key versions failed")
    }

    private fun open_identity_derived(
        ciphertext: ByteArray,
        nonce: ByteArray,
        material: String,
        cache_key: String,
        version: String,
        constants_retired: Boolean,
    ): ByteArray? {
        val key = identity_key_cache.get_or_put(cache_key) {
            MessageDigest.getInstance("SHA-256").digest((material + version).toByteArray(Charsets.UTF_8))
        }
        try {
            if (!identity_open_allowed(material, key, constants_retired)) return null
            val plaintext = runCatching { aes_gcm_decrypt(ciphertext, key, nonce) }.getOrNull() ?: return null
            if (is_placeholder_identity_open(material, key)) session_key_store.note_public_constant_use()
            return settle_public_open(plaintext, key, material)
        } finally {
            key.fill(0)
        }
    }

    private fun decrypt_envelope_current_keys(encrypted_b64: String, nonce: ByteArray): ByteArray {
        val ciphertext = android.util.Base64.decode(encrypted_b64, android.util.Base64.DEFAULT)
        return open_with_current_keys(ciphertext, nonce) ?: throw EnvelopeKeysMissingException()
    }

    private fun open_with_older_identity_keys(ciphertext: ByteArray, nonce: ByteArray): ByteArray? {
        val older_keys = session_key_store.get_previous_keys().orEmpty() +
            session_key_store.get_legacy_identity_keys().orEmpty()
        for (older_key in older_keys.distinct().filter(::is_secret_identity_key)) {
            val tag = identity_key_cache_tag(older_key)
            for (version in ENVELOPE_VERSIONS) {
                open_identity_derived(ciphertext, nonce, older_key, "prev_${tag}_$version", version, constants_retired = true)
                    ?.let { return it }
            }
        }
        return null
    }

    private fun open_with_current_keys(ciphertext: ByteArray, nonce: ByteArray): ByteArray? {
        val identity_key = session_key_store.get_identity_key()?.takeIf(::is_secret_identity_key)
        if (identity_key != null) {
            val identity_tag = identity_key_cache_tag(identity_key)
            for (version in ENVELOPE_VERSIONS) {
                val key = identity_key_cache.get_or_put("cur_${identity_tag}_$version") {
                    MessageDigest.getInstance("SHA-256").digest((identity_key + version).toByteArray(Charsets.UTF_8))
                }
                try {
                    runCatching { aes_gcm_decrypt(ciphertext, key, nonce) }.getOrNull()?.let { return it }
                } finally {
                    key.fill(0)
                }
            }
        }
        val write_key = org.astermail.android.crypto.StorageWriteKey.write_key(session_key_store)
        if (write_key != null) {
            try {
                runCatching { aes_gcm_decrypt(ciphertext, write_key, nonce) }.getOrNull()?.let { return it }
            } finally {
                write_key.fill(0)
            }
        }
        return null
    }

    private fun inbound_ratchet_key_sets(): List<InboundRatchetKeySet> = inbound_key_sets_from(
        identity_jwk = session_key_store.get_ratchet_identity_jwk(),
        pq_identity_secret_b64 = session_key_store.get_ratchet_pq_identity_secret(),
        previous_keys_json = session_key_store.get_ratchet_previous_keys_json(),
        expand_seed = ::expand_pq_identity_secret,
    )

    private class VaultInboundKeys(val vault_b64: String, val key_sets: List<InboundRatchetKeySet>)

    @Volatile private var vault_inbound_keys: VaultInboundKeys? = null

    @Volatile private var vault_inbound_failed_b64: String? = null

    private val vault_inbound_lock = Any()

    private fun cached_vault_inbound_key_sets(): List<InboundRatchetKeySet> = runCatching {
        val vault_b64 = session_key_store.get_encrypted_vault()?.first ?: return@runCatching emptyList()
        vault_inbound_keys?.takeIf { it.vault_b64 == vault_b64 }?.let { return@runCatching it.key_sets }
        if (vault_inbound_failed_b64 == vault_b64) return@runCatching emptyList()
        synchronized(vault_inbound_lock) { load_vault_inbound_key_sets() }
    }.getOrNull().orEmpty()

    private fun load_vault_inbound_key_sets(): List<InboundRatchetKeySet> {
        val vault = session_key_store.get_encrypted_vault() ?: return emptyList()
        val vault_b64: String = vault.first
        val vault_nonce_b64: String = vault.second
        vault_inbound_keys?.takeIf { it.vault_b64 == vault_b64 }?.let { return it.key_sets }
        if (vault_inbound_failed_b64 == vault_b64) return emptyList()
        val passphrase = session_key_store.get_passphrase() ?: return emptyList()
        val key_sets = try {
            val plain = try {
                CryptoNative.unwrap_vault(
                    android.util.Base64.decode(vault_b64, android.util.Base64.DEFAULT),
                    android.util.Base64.decode(vault_nonce_b64, android.util.Base64.DEFAULT),
                    passphrase,
                    session_key_store.get_vault_kdf_iterations(),
                ).plaintext
            } catch (e: Exception) {
                vault_inbound_failed_b64 = vault_b64
                throw e
            }
            try {
                vault_inbound_key_sets(org.json.JSONObject(String(plain, Charsets.UTF_8)), ::expand_pq_identity_secret)
            } finally {
                plain.fill(0)
            }
        } finally {
            passphrase.fill(0)
        }
        vault_inbound_keys = VaultInboundKeys(vault_b64, key_sets)
        return key_sets
    }

    private fun decrypt_inbound_envelope(
        encrypted_b64: String,
        nonce: ByteArray,
        key_sets: List<InboundRatchetKeySet>?,
    ): ByteArray? {
        val owner_user_id = session_key_store.get_user_id()
        val local = key_sets ?: inbound_ratchet_key_sets()
        InboundSealOpener.open(encrypted_b64, nonce, local, owner_user_id)?.let { return it }
        val fallback = fallback_inbound_key_sets(local, cached_vault_inbound_key_sets())
        if (fallback.isEmpty()) return null
        return InboundSealOpener.open(encrypted_b64, nonce, fallback, owner_user_id)
    }

    private fun aes_gcm_decrypt(ciphertext: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
        AccountFieldRead.open_stored(key, iv, ciphertext)

    private fun aes_gcm_encrypt(plaintext: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
        AesGcm.encrypt(key, iv, plaintext)

    private fun seal_attachment_data(raw: ByteArray, key: ByteArray, nonce: ByteArray, seq_num: Int): ByteArray =
        seal_attachment_bytes(raw, key, nonce, seq_num)

    private fun derive_metadata_key(master: ByteArray): ByteArray {
        val salt = "aster-metadata-salt-v1".toByteArray(Charsets.UTF_8)
        val info = "aster-metadata-encryption-v1:mail-item-metadata".toByteArray(Charsets.UTF_8)
        return org.astermail.android.crypto.ratchet.RatchetCrypto.hkdf_sha256(master, salt, info, 32)
    }

    private val metadata_json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun metadata_key_source(): String {
        val data_kek = session_key_store.get_data_kek()
        val encoded = data_kek?.let { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) }.orEmpty()
        data_kek?.fill(0)
        return encoded + "|" + session_key_store.get_storage_kdf_version() + "|" +
            StorageWriteKey.with_public_fallback(session_key_store.get_decrypt_keks(), session_key_store.public_constants_retired()).joinToString(",") + "|" +
            mail_legacy_retired_now() + "|" + session_key_store.legacy_storage_keys_retired() + "|" +
            session_key_store.public_constants_retired()
    }

    private fun metadata_key_set(): MetadataKeySet {
        val source = metadata_key_source()
        val cached = cached_metadata
        if (cached != null && cached.source == source) return cached
        val write_master = StorageWriteKey.write_key(session_key_store)
        val masters = ArrayList<ByteArray>()
        write_master?.let { masters.add(it) }
        if (!mail_legacy_retired_now()) {
            masters.addAll(StorageWriteKey.read_keys(session_key_store))
            kek_candidates().filter { it.size == 32 }.forEach { masters.add(it.copyOf()) }
            StorageWriteKey.unverified_login_proof_key(session_key_store)?.let { masters.add(it) }
        }
        val keys = ArrayList<ByteArray>()
        val public_indices = HashSet<Int>()
        for (master in masters) {
            val derived = derive_metadata_key(master)
            val from_constant = StorageWriteKey.is_public_mail_kek(master) ||
                StorageWriteKey.is_login_proof(session_key_store, master)
            master.fill(0)
            if (keys.none { it.contentEquals(derived) }) {
                if (from_constant) public_indices.add(keys.size)
                keys.add(derived)
            } else {
                derived.fill(0)
            }
        }
        val built = MetadataKeySet(source, keys, write_master != null, public_indices)
        cached_metadata = built
        return built
    }

    private fun metadata_key(): ByteArray? = metadata_write_key()

    private class OpenedMetadata(val plaintext: String, val key: ByteArray)

    private fun decrypt_mail_metadata(encrypted_b64: String, nonce_b64: String): MailItemMetadata? =
        decrypt_metadata_plaintext(encrypted_b64, nonce_b64)?.let { decode_metadata_plaintext(it) }

    private fun decrypt_metadata_plaintext(encrypted_b64: String, nonce_b64: String): String? =
        open_metadata(encrypted_b64, nonce_b64)?.plaintext

    private fun open_item_metadata(item: MailItem): OpenedMetadata? {
        val enc_meta = item.encrypted_metadata
        val meta_nonce = item.metadata_nonce
        if (enc_meta.isNullOrBlank() || meta_nonce.isNullOrBlank()) return null
        return open_metadata(enc_meta, meta_nonce)
    }

    private fun open_metadata(encrypted_b64: String, nonce_b64: String): OpenedMetadata? {
        val key_set = metadata_key_set()
        val keys = key_set.keys
        if (keys.isEmpty()) return null
        val ciphertext = runCatching { android.util.Base64.decode(encrypted_b64, android.util.Base64.DEFAULT) }.getOrNull() ?: return null
        val nonce = runCatching { android.util.Base64.decode(nonce_b64, android.util.Base64.DEFAULT) }.getOrNull() ?: return null
        for ((index, key) in keys.withIndex()) {
            val plaintext = runCatching { aes_gcm_decrypt(ciphertext, key, nonce) }.getOrNull() ?: continue
            if (index in key_set.public_indices) session_key_store.note_public_constant_use()
            val json_str = String(plaintext, Charsets.UTF_8)
            plaintext.fill(0)
            return OpenedMetadata(json_str, key)
        }
        return null
    }

    private fun metadata_write_key(): ByteArray? {
        val set = metadata_key_set()
        return if (set.has_write_key) set.keys.firstOrNull() else null
    }

    private fun decode_metadata_plaintext(json_str: String): MailItemMetadata? =
        decode_metadata_tolerant(metadata_json, json_str)

    private fun decrypt_blob_metadata(encrypted_b64: String?, nonce_b64: String?): MailItemMetadata? =
        if (!encrypted_b64.isNullOrBlank() && !nonce_b64.isNullOrBlank()) {
            decrypt_mail_metadata(encrypted_b64, nonce_b64)
        } else {
            null
        }

    private fun encrypt_metadata_plaintext(json_str: String, key: ByteArray? = metadata_key()): Pair<String, String>? {
        if (key == null) return null
        return try {
            val plaintext = json_str.toByteArray(Charsets.UTF_8)
            val nonce = ByteArray(12)
            SecureRandom().nextBytes(nonce)
            val ciphertext = aes_gcm_encrypt(plaintext, key, nonce)
            plaintext.fill(0)
            val enc_b64 = android.util.Base64.encodeToString(ciphertext, android.util.Base64.NO_WRAP)
            val nonce_b64 = android.util.Base64.encodeToString(nonce, android.util.Base64.NO_WRAP)
            enc_b64 to nonce_b64
        } catch (_: Throwable) {
            null
        }
    }

    private fun build_metadata_patch(raw_item: MailItem?, updates: Map<String, Any>): PatchMetadataRequest {
        val enc_meta = raw_item?.encrypted_metadata
        val meta_nonce = raw_item?.metadata_nonce
        val opened = if (enc_meta != null && meta_nonce != null) open_metadata(enc_meta, meta_nonce) else null
        val decrypted = opened?.let { decode_metadata_plaintext(it.plaintext) }
        val is_undecryptable = decrypted == null && enc_meta != null && meta_nonce != null
        val current_metadata = if (decrypted != null && raw_item != null) merge_server_flags(decrypted, raw_item) else null

        val base = current_metadata ?: MailItemMetadata()
        val updated = base.copy(
            is_read = (updates["is_read"] as? Boolean) ?: base.is_read,
            is_starred = (updates["is_starred"] as? Boolean) ?: base.is_starred,
            is_pinned = (updates["is_pinned"] as? Boolean) ?: base.is_pinned,
            is_trashed = (updates["is_trashed"] as? Boolean) ?: base.is_trashed,
            is_archived = (updates["is_archived"] as? Boolean) ?: base.is_archived,
            is_spam = (updates["is_spam"] as? Boolean) ?: base.is_spam,
        )

        val encrypted = if (current_metadata != null && !is_undecryptable && opened != null) {
            encrypt_metadata_plaintext(merge_metadata_json(metadata_json, opened.plaintext, updated), metadata_write_key())
        } else {
            null
        }

        return PatchMetadataRequest(
            encrypted_metadata = encrypted?.first,
            metadata_nonce = encrypted?.second,
            is_read = if (updates.containsKey("is_read")) updated.is_read else null,
            is_starred = if (updates.containsKey("is_starred")) updated.is_starred else null,
            is_pinned = if (updates.containsKey("is_pinned")) updated.is_pinned else null,
            is_trashed = if (updates.containsKey("is_trashed")) updated.is_trashed else null,
            is_archived = if (updates.containsKey("is_archived")) updated.is_archived else null,
            is_spam = if (updates.containsKey("is_spam")) updated.is_spam else null,
        )
    }

    fun decrypt_attachment_meta(
        encrypted_meta: String,
        meta_nonce: String?,
        mail_item_id: String? = null,
        seq_num: Int? = null,
        size_bytes: Long? = null,
    ): AttachmentMeta {
        val entry = InboundAttachmentKeyStore.entry(mail_item_id, seq_num)
        if (entry?.sealed == true) return sealed_attachment_meta(entry)
        val nonce_bytes = runCatching {
            if (meta_nonce.isNullOrBlank()) null
            else android.util.Base64.decode(meta_nonce, android.util.Base64.DEFAULT)
        }.getOrNull()

        val row_meta = if (is_sealed_meta_nonce(nonce_bytes)) {
            open_meta_or_null {
                read_sealed_attachment_meta(
                    encrypted_meta,
                    nonce_bytes!!,
                    entry?.key,
                    mail_item_id,
                    seq_num,
                    is_item_own_authored(mail_item_id),
                )
            }
        } else {
            val own_authored = is_item_own_authored(mail_item_id)
            read_legacy_attachment_meta(encrypted_meta, own_authored)
                ?: if (own_authored || nonce_bytes == null || !is_placeholder_meta_nonce(nonce_bytes)) {
                    null
                } else {
                    read_imported_attachment_meta(encrypted_meta)
                        ?: if (entry == null && seq_num != null &&
                            InboundAttachmentKeyStore.is_opened_without_entries(mail_item_id)
                        ) {
                            read_keyed_row_meta(encrypted_meta)
                        } else {
                            null
                        }
                }
        }

        return merge_attachment_meta(entry, row_meta, size_bytes)
    }

    fun opens_imported_row(row: org.astermail.android.api.mail.AttachmentMetaItem): Boolean {
        val meta = decrypt_attachment_meta(row.encrypted_meta, row.meta_nonce)
        return !meta.is_placeholder && !meta.verification_failed
    }

    suspend fun imported_row_message_key(
        row: org.astermail.android.api.mail.AttachmentMetaItem,
        refresh_keys: Boolean = false,
    ): ImportedRowKey = withContext(Dispatchers.IO) {
        if (row.mail_item_id.isBlank()) return@withContext ImportedRowKey.MISSING
        val known = InboundAttachmentKeyStore.entry(row.mail_item_id, row.seq_num)
        if (known != null && key_opens_row(row, known.key)) {
            return@withContext ImportedRowKey.CARRIED
        }
        val item = try {
            mail_api.get_message(row.mail_item_id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            val retry_later = is_transient_failure(error) ||
                error is org.astermail.android.api.ApiError.UnauthorizedError ||
                error is org.astermail.android.api.ApiError.RefreshTokenRevoked
            return@withContext if (retry_later) ImportedRowKey.UNKNOWN else ImportedRowKey.MISSING
        }
        if (item.encrypted_envelope.isNullOrBlank()) {
            return@withContext if (item.payload_unavailable == true) ImportedRowKey.UNKNOWN else ImportedRowKey.MISSING
        }
        var envelope_json: String? = null
        val open = {
            envelope_json = null
            try_decrypt_envelope(
                item.encrypted_envelope,
                item.envelope_nonce,
                decrypt_body_fields = false,
                allow_external_pgp = ExternalPgpKeyCodec.allows_item_type(item.item_type),
                json_sink = { envelope_json = it },
            )
        }
        val keys_epoch = session_key_store.key_readiness_epoch()
        var envelope = open()
        val needs_refresh = needs_envelope_heal(
            is_undecryptable = envelope == null,
            is_pgp_placeholder = envelope?.is_pgp_placeholder == true,
            envelope_nonce = item.envelope_nonce,
        )
        if (refresh_keys && needs_refresh && heal_envelope_keys(keys_epoch)) envelope = open()
        val key = envelope_attachment_key(envelope_json, row.seq_num)
        val opens = envelope != null && key != null && key_opens_row(row, key)
        if (opens) ImportedRowKey.CARRIED else ImportedRowKey.MISSING
    }

    private fun key_opens_row(row: org.astermail.android.api.mail.AttachmentMetaItem, key: String): Boolean {
        val nonce = runCatching {
            android.util.Base64.decode(row.meta_nonce.orEmpty(), android.util.Base64.DEFAULT)
        }.getOrNull() ?: return false
        return is_sealed_meta_nonce(nonce) && decrypt_sealed_attachment_meta(row.encrypted_meta, nonce, key) != null
    }

    private fun sealed_attachment_meta(entry: InboundAttachmentEntry): AttachmentMeta {
        val filename = entry.filename?.takeIf { it.isNotBlank() }
        return AttachmentMeta(
            filename = filename ?: context.getString(R.string.attachment_unnamed),
            content_type = entry.content_type?.takeIf { it.isNotBlank() } ?: DEFAULT_ATTACHMENT_CONTENT_TYPE,
            session_key = entry.key,
            content_id = entry.content_id?.takeIf { it.isNotBlank() },
            size_bytes = entry.size,
            is_placeholder = filename == null,
        )
    }

    private fun merge_attachment_meta(
        entry: InboundAttachmentEntry?,
        row_meta: AttachmentMeta?,
        size_bytes: Long?,
    ): AttachmentMeta {
        val entry_filename = entry?.filename?.takeIf { it.isNotBlank() }
        val entry_content_type = entry?.content_type?.takeIf { it.isNotBlank() }
        val row_filename = row_meta?.filename?.takeIf { it.isNotBlank() }
        val row_content_type = row_meta?.content_type?.takeIf { it.isNotBlank() }
        val row_unverified = row_meta?.is_unverified == true
        val filename = entry_filename ?: row_filename
        val content_type = entry_content_type ?: row_content_type ?: DEFAULT_ATTACHMENT_CONTENT_TYPE
        val row_key = row_meta?.session_key?.takeIf { it.isNotBlank() }
        val entry_key = entry?.key?.takeIf { it.isNotBlank() }
        val session_key = if (row_unverified) {
            entry_key ?: row_key.orEmpty()
        } else {
            row_key ?: entry_key.orEmpty()
        }
        val content_id = entry?.content_id?.takeIf { it.isNotBlank() }
            ?: row_meta?.content_id?.takeIf { it.isNotBlank() }
        val size = entry?.size ?: size_bytes
        val shows_row_fields = (entry_filename == null && row_filename != null) ||
            (entry_content_type == null && row_content_type != null) ||
            (entry_key == null && row_key != null)

        return AttachmentMeta(
            filename = filename ?: context.getString(R.string.attachment_unnamed),
            content_type = content_type,
            session_key = session_key,
            content_id = content_id,
            size_bytes = size,
            is_placeholder = filename == null,
            is_unverified = row_unverified && shows_row_fields,
            verification_failed = row_meta?.verification_failed == true && shows_row_fields,
            is_plain_details = row_meta?.is_plain_details == true && shows_row_fields,
        )
    }

    private fun read_sealed_attachment_meta(
        encrypted_meta: String,
        nonce_bytes: ByteArray,
        session_key_b64: String?,
        mail_item_id: String?,
        seq_num: Int?,
        own_authored: Boolean,
    ): AttachmentMeta? {
        val sealed = decrypt_sealed_attachment_meta(encrypted_meta, nonce_bytes, session_key_b64)
        if (sealed != null) return sealed

        if (InboundAttachmentKeyStore.is_unreadable(mail_item_id, seq_num)) return null

        val decrypted = runCatching {
            decrypt_envelope_identity_key(encrypted_meta, nonce_bytes)
        }.recoverCatching {
            decrypt_envelope_v2(encrypted_meta) ?: throw IllegalStateException()
        }.recoverCatching {
            decrypt_envelope_pbkdf2(encrypted_meta)
        }.recoverCatching {
            open_level2_meta(encrypted_meta, nonce_bytes) ?: throw IllegalStateException()
        }.getOrNull() ?: run {
            session_key_store.get_identity_key()
                ?.let { InboundAttachmentKeyStore.mark_unreadable(mail_item_id, seq_num) }
            return null
        }

        return parse_attachment_meta_json(decrypted)?.takeUnless { own_authored && it.is_unverified }
    }

    private fun read_legacy_attachment_meta(encrypted_meta: String, own_authored: Boolean): AttachmentMeta? {
        val raw = runCatching {
            android.util.Base64.decode(encrypted_meta, android.util.Base64.DEFAULT)
        }.getOrNull() ?: return null

        val text = String(raw, Charsets.UTF_8)
        if (body_starts_with(text, "-----BEGIN PGP")) {
            val result = try_pgp_decrypt_own_account_result(text)
            val plaintext = result?.plaintext
            val signed = result?.signature == org.astermail.android.crypto.PgpSignatureStatus.VALID
            val forged = result?.signature == org.astermail.android.crypto.PgpSignatureStatus.INVALID
            if (plaintext != null && (signed || !own_authored)) {
                parse_attachment_meta_json(plaintext.toByteArray(Charsets.UTF_8))?.let { meta ->
                    return if (signed) meta else meta.copy(is_unverified = true, verification_failed = forged)
                }
            }
        }

        val decrypted = open_meta_or_null { decrypt_envelope_v2(encrypted_meta) }
            ?: open_meta_or_null { decrypt_envelope_pbkdf2(encrypted_meta) }
            ?: return null

        return parse_attachment_meta_json(decrypted)?.takeUnless { own_authored && it.is_unverified }
    }

    private inline fun <T> open_meta_or_null(open: () -> T?): T? =
        try {
            open()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    private fun open_for_lane_strip(encrypted: String, nonce_b64: String): ByteArray? {
        if (LevelTwoEnvelope.is_marker_b64(nonce_b64)) {
            val keys = LevelTwoEnvelope.read_keys(session_key_store)
            try {
                return keys.filterNot(StorageWriteKey::is_public_mail_kek)
                    .firstNotNullOfOrNull { LevelTwoEnvelope.open_b64(encrypted, listOf(it)) }
            } finally {
                keys.forEach { it.fill(0) }
            }
        }
        val nonce = runCatching { android.util.Base64.decode(nonce_b64, android.util.Base64.DEFAULT) }.getOrNull()
            ?: return null
        if (nonce.size != LEGACY_KEY_MATERIAL_NONCE_LENGTH) return null
        return runCatching { decrypt_envelope_current_keys(encrypted, nonce) }.getOrNull()
    }

    suspend fun strip_recovery_lanes(item_id: String): Boolean {
        val item = try {
            mail_api.get_message(item_id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return false
        }
        val encrypted = item.encrypted_envelope?.takeIf { it.isNotBlank() } ?: return false
        val nonce = item.envelope_nonce?.takeIf { it.isNotBlank() } ?: return false
        val opened = open_for_lane_strip(encrypted, nonce) ?: return false
        val stripped = try {
            val parsed = runCatching {
                Json.parseToJsonElement(String(opened, Charsets.UTF_8)) as? kotlinx.serialization.json.JsonObject
            }.getOrNull() ?: return false
            org.astermail.android.mail.ratchet.RecoveryLaneStrip.without_recovery_lanes(parsed) ?: return false
        } finally {
            opened.fill(0)
        }
        val crypto = mail_legacy_crypto()
        val expected = crypto.stored_sha256_hex(encrypted) ?: return false
        val plaintext = stripped.toString().toByteArray(Charsets.UTF_8)
        val sealed = try {
            crypto.reseal_envelope(plaintext) ?: return false
        } finally {
            plaintext.fill(0)
        }
        if (!is_rewrap_nonce(sealed.nonce)) return false
        return try {
            mail_api.rewrap_envelope(
                item_id,
                org.astermail.android.api.mail.UpdateMailItemEnvelopeRequest(
                    encrypted_envelope = sealed.encrypted,
                    envelope_nonce = sealed.nonce,
                    expected_envelope_sha256 = expected,
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            false
        }
    }

    private fun decrypt_envelope_v2(encrypted_b64: String): ByteArray? {
        val keys = LevelTwoEnvelope.read_keys(session_key_store)
        try {
            val ordered = keys.filterNot(StorageWriteKey::is_public_mail_kek) +
                keys.filter(StorageWriteKey::is_public_mail_kek)
            for (key in ordered) {
                val opened = LevelTwoEnvelope.open_b64(encrypted_b64, listOf(key)) ?: continue
                if (StorageWriteKey.is_public_mail_kek(key)) {
                    session_key_store.note_public_constant_use()
                    return mark_server_derivable_open(opened)
                }
                return if (is_current_data_kek(key)) opened else settle_fallback_open(opened, key)
            }
            return null
        } finally {
            keys.forEach { it.fill(0) }
        }
    }

    private fun is_current_data_kek(key: ByteArray): Boolean {
        val data_kek = session_key_store.get_data_kek() ?: return false
        try {
            return MessageDigest.isEqual(data_kek, key)
        } finally {
            data_kek.fill(0)
        }
    }

    private fun open_level2_meta(encrypted_meta: String, nonce_bytes: ByteArray?): ByteArray? {
        var opened_with_constant = false
        val opened = LevelTwoEnvelope.open_raw_with_store(encrypted_meta, nonce_bytes, session_key_store) {
            opened_with_constant = true
        } ?: return null
        return if (opened_with_constant) mark_server_derivable_open(opened) else opened
    }

    fun decrypt_attachment_data(
        encrypted_data_b64: String,
        data_nonce_b64: String,
        session_key_b64: String,
        mail_item_id: String? = null,
        seq_num: Int? = null,
    ): ByteArray = decrypt_attachment_bytes(
        encrypted_data_b64,
        data_nonce_b64,
        session_key_b64,
        mail_item_id,
        seq_num,
    )

    private suspend fun batch_attachment_meta_chunked(
        mail_item_ids: List<String>,
    ) = mail_item_ids.distinct().chunked(MAX_ATTACHMENT_META_BATCH_SIZE).fold(
        emptyMap<String, List<org.astermail.android.api.mail.AttachmentMetaItem>>(),
    ) { acc, chunk -> acc + mail_api.batch_attachment_meta(chunk).items }

    suspend fun probe_messages_with_attachments(mail_item_ids: List<String>): Result<List<String>> {
        return try {
            val items = batch_attachment_meta_chunked(mail_item_ids)
            Result.success(items.filter { it.value.isNotEmpty() }.keys.toList())
        } catch (t: kotlin.coroutines.cancellation.CancellationException) {
            throw t
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun find_messages_with_attachments(mail_item_ids: List<String>): List<String> {
        val server = probe_messages_with_attachments(mail_item_ids).getOrDefault(emptyList())
        val local = mail_item_ids.filter { DecryptedMimeAttachments.has(it) }
        return (server + local).distinct()
    }

    private val attachment_meta_cache = object :
        LinkedHashMap<String, List<org.astermail.android.ui.mail.MessageAttachment>>(64, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, List<org.astermail.android.ui.mail.MessageAttachment>>?,
        ): Boolean = size > MAX_ATTACHMENT_META_CACHE_SIZE
    }

    fun cached_attachment_metas(
        mail_item_ids: List<String>,
    ): Map<String, List<org.astermail.android.ui.mail.MessageAttachment>> = synchronized(attachment_meta_cache) {
        mail_item_ids.distinct().mapNotNull { id ->
            attachment_meta_cache[id]
                ?.let { cached ->
                    DecryptedMimeAttachments.merge_into(id, cached.filterNot { DecryptedMimeAttachments.is_local(it.id) })
                }
                ?.takeIf { it.isNotEmpty() }
                ?.let { id to it }
        }.toMap()
    }

    fun local_attachment_metas(
        mail_item_ids: List<String>,
    ): Map<String, List<org.astermail.android.ui.mail.MessageAttachment>> =
        mail_item_ids.distinct()
            .filter { DecryptedMimeAttachments.has(it) }
            .associateWith { DecryptedMimeAttachments.merge_into(it, emptyList()) }
            .filterValues { it.isNotEmpty() }

    suspend fun fetch_raw_attachment_metas(
        mail_item_ids: List<String>,
    ): Result<Map<String, List<org.astermail.android.api.mail.AttachmentMetaItem>>> = try {
        Result.success(batch_attachment_meta_chunked(mail_item_ids))
    } catch (t: kotlin.coroutines.cancellation.CancellationException) {
        throw t
    } catch (t: Throwable) {
        Result.failure(t)
    }

    suspend fun fetch_attachment_metas_for_messages(
        mail_item_ids: List<String>,
    ): Result<Map<String, List<org.astermail.android.ui.mail.MessageAttachment>>> =
        fetch_raw_attachment_metas(mail_item_ids).mapCatching { decrypt_attachment_metas(it, mail_item_ids) }

    suspend fun decrypt_attachment_metas(
        batch_items: Map<String, List<org.astermail.android.api.mail.AttachmentMetaItem>>,
        mail_item_ids: List<String>,
    ): Map<String, List<org.astermail.android.ui.mail.MessageAttachment>> {
        var opened = mail_item_ids.filterTo(HashSet()) { InboundAttachmentKeyStore.is_opened(it) }
        var metas = decrypt_batch_attachment_metas(batch_items)
        val stale_parents = metas.filterValues { list ->
            list.any { (_, meta) -> attachment_meta_needs_heal(meta) }
        }.keys
        if (stale_parents.isNotEmpty() && heal_attachment_keys_for_messages(stale_parents)) {
            opened = mail_item_ids.filterTo(HashSet()) { InboundAttachmentKeyStore.is_opened(it) }
            metas = decrypt_batch_attachment_metas(batch_items)
        }
        val server = metas.mapValues { (_, list) ->
            list.map { (att, meta) ->
                org.astermail.android.ui.mail.MessageAttachment(
                    id = att.id,
                    filename = meta.filename,
                    content_type = meta.content_type,
                    size_bytes = meta.size_bytes ?: att.size_bytes,
                    session_key = meta.session_key,
                    content_id = meta.content_id,
                    mail_item_id = att.mail_item_id,
                    seq_num = att.seq_num,
                    is_unverified = attachment_row_unverified(att.mail_item_id, att.seq_num, meta),
                )
            }
        }
        val merged = mail_item_ids.distinct().associateWith { id ->
            DecryptedMimeAttachments.merge_into(id, server[id].orEmpty())
        }
        synchronized(attachment_meta_cache) {
            merged.forEach { (id, list) ->
                val settled = opened.contains(id) || list.none { it.session_key?.isBlank() == true }
                if (settled && !InboundAttachmentKeyStore.needs_sealed_list(id)) attachment_meta_cache[id] = list
            }
        }
        return merged.filterValues { it.isNotEmpty() }
    }

    private fun belongs_to_message(row_mail_item_id: String?, seq_num: Int?, shown_mail_item_id: String): Boolean =
        row_mail_item_id == shown_mail_item_id && InboundAttachmentKeyStore.is_row_listed(row_mail_item_id, seq_num)

    private fun attachment_row_unverified(mail_item_id: String?, seq_num: Int?, meta: AttachmentMeta): Boolean {
        if (meta.verification_failed) return true
        if (!InboundAttachmentKeyStore.is_sealed(mail_item_id)) return meta.is_plain_details
        return InboundAttachmentKeyStore.entry(mail_item_id, seq_num)?.sealed != true
    }

    private suspend fun restore_sealed_list(mail_item_id: String?) {
        if (!InboundAttachmentKeyStore.needs_sealed_list(mail_item_id)) return
        runCatching { fetch_single_message(mail_item_id!!) }
    }

    private suspend fun fetch_owned_attachment(
        attachment_id: String,
        expected_mail_item_id: String?,
        expected_seq_num: Int?,
    ): org.astermail.android.api.mail.AttachmentResponse {
        val att = mail_api.get_attachment(attachment_id)
        if (expected_mail_item_id != null && att.mail_item_id != expected_mail_item_id) {
            throw IllegalStateException("attachment belongs to another message")
        }
        if (att.id != attachment_id || (expected_seq_num != null && att.seq_num != expected_seq_num)) {
            throw IllegalStateException("attachment is not the requested part")
        }
        restore_sealed_list(att.mail_item_id)
        if (!InboundAttachmentKeyStore.is_row_listed(att.mail_item_id, att.seq_num)) {
            throw IllegalStateException("attachment is not listed by its message")
        }
        return att
    }

    private fun decrypt_batch_attachment_metas(
        items: Map<String, List<org.astermail.android.api.mail.AttachmentMetaItem>>,
    ): Map<String, List<Pair<org.astermail.android.api.mail.AttachmentMetaItem, AttachmentMeta>>> =
        items.mapValues { (parent_id, rows) ->
            rows.filter { belongs_to_message(it.mail_item_id, it.seq_num, parent_id) }.map { att ->
                att to decrypt_attachment_meta(
                    att.encrypted_meta,
                    att.meta_nonce,
                    att.mail_item_id,
                    att.seq_num,
                    att.size_bytes,
                )
            }
        }

    suspend fun fetch_attachments_for_message(
        mail_item_id: String,
    ): Result<List<org.astermail.android.ui.mail.MessageAttachment>> {
        return try {
            restore_sealed_list(mail_item_id)
            val api_response = mail_api.list_attachments(mail_item_id)
            val api_attachments = api_response.attachments
                .filter { belongs_to_message(it.mail_item_id, it.seq_num, mail_item_id) }
            var metas = api_attachments.map { att ->
                decrypt_attachment_meta(
                    att.encrypted_meta,
                    att.meta_nonce,
                    att.mail_item_id,
                    att.seq_num,
                    att.size_bytes,
                )
            }
            if (metas.any { attachment_meta_needs_heal(it) } &&
                heal_attachment_keys_for_message(mail_item_id)
            ) {
                metas = api_attachments.map { att ->
                    decrypt_attachment_meta(
                        att.encrypted_meta,
                        att.meta_nonce,
                        att.mail_item_id,
                        att.seq_num,
                        att.size_bytes,
                    )
                }
            }
            val resolved = api_attachments.zip(metas) { att, meta ->
                org.astermail.android.ui.mail.MessageAttachment(
                    id = att.id,
                    filename = meta.filename,
                    content_type = meta.content_type,
                    size_bytes = meta.size_bytes ?: att.size_bytes,
                    encrypted_data = att.encrypted_data,
                    data_nonce = att.data_nonce,
                    session_key = meta.session_key,
                    content_id = meta.content_id,
                    mail_item_id = att.mail_item_id,
                    seq_num = att.seq_num,
                    is_unverified = attachment_row_unverified(att.mail_item_id, att.seq_num, meta),
                )
            }
            Result.success(DecryptedMimeAttachments.merge_into(mail_item_id, resolved))
        } catch (t: kotlin.coroutines.cancellation.CancellationException) {
            throw t
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private suspend fun resolve_single_attachment_meta(
        att: org.astermail.android.api.mail.AttachmentResponse,
    ) = decrypt_attachment_meta(
        att.encrypted_meta,
        att.meta_nonce,
        att.mail_item_id,
        att.seq_num,
        att.size_bytes,
    ).let { meta ->
        if (attachment_meta_needs_heal(meta) && heal_attachment_keys_for_message(att.mail_item_id)) {
            decrypt_attachment_meta(
                att.encrypted_meta,
                att.meta_nonce,
                att.mail_item_id,
                att.seq_num,
                att.size_bytes,
            )
        } else {
            meta
        }
    }

    suspend fun fetch_attachment(
        attachment_id: String,
        expected_mail_item_id: String? = null,
        expected_seq_num: Int? = null,
    ): Result<org.astermail.android.ui.mail.MessageAttachment> {
        if (DecryptedMimeAttachments.is_local(attachment_id)) {
            if (!DecryptedMimeAttachments.owned_by(attachment_id, expected_mail_item_id)) {
                return Result.failure(NoSuchElementException())
            }
            return DecryptedMimeAttachments.attachment_for(attachment_id)
                ?.let { Result.success(it) }
                ?: Result.failure(NoSuchElementException())
        }
        return try {
            val att = fetch_owned_attachment(attachment_id, expected_mail_item_id, expected_seq_num)
            val meta = resolve_single_attachment_meta(att)
            Result.success(
                org.astermail.android.ui.mail.MessageAttachment(
                    id = att.id,
                    filename = meta.filename,
                    content_type = meta.content_type,
                    size_bytes = meta.size_bytes ?: att.size_bytes,
                    encrypted_data = att.encrypted_data,
                    data_nonce = att.data_nonce,
                    session_key = meta.session_key,
                    content_id = meta.content_id,
                    mail_item_id = att.mail_item_id,
                    seq_num = att.seq_num,
                    is_unverified = attachment_row_unverified(att.mail_item_id, att.seq_num, meta),
                ),
            )
        } catch (t: kotlin.coroutines.cancellation.CancellationException) {
            throw t
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private suspend fun read_local_attachment(
        attachment_id: String,
    ): Result<Pair<org.astermail.android.ui.mail.MessageAttachment, ByteArray>> = try {
        DecryptedMimeAttachments.load(attachment_id) { fetch_single_message(it).getOrThrow() }
            ?.let { Result.success(it) }
            ?: Result.failure(NoSuchElementException())
    } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        Result.failure(error)
    }

    suspend fun download_attachment(
        attachment_id: String,
        expected_mail_item_id: String? = null,
        expected_seq_num: Int? = null,
    ): Result<Pair<org.astermail.android.ui.mail.MessageAttachment, ByteArray>> {
        if (DecryptedMimeAttachments.is_local(attachment_id)) {
            if (!DecryptedMimeAttachments.owned_by(attachment_id, expected_mail_item_id)) {
                return Result.failure(NoSuchElementException())
            }
            return read_local_attachment(attachment_id)
        }
        return try {
            val att = fetch_owned_attachment(attachment_id, expected_mail_item_id, expected_seq_num)
            val (meta, data) = with_attachment_key_recovery(
                att.mail_item_id,
                rehydrate = { owner -> fetch_single_message(owner) },
            ) {
                val resolved = resolve_single_attachment_meta(att)
                resolved to decrypt_attachment_data(
                    att.encrypted_data,
                    att.data_nonce,
                    resolved.session_key,
                    att.mail_item_id,
                    att.seq_num,
                )
            }
            Pair(
                org.astermail.android.ui.mail.MessageAttachment(
                    id = att.id,
                    filename = meta.filename,
                    content_type = meta.content_type,
                    size_bytes = att.size_bytes,
                    session_key = meta.session_key,
                    mail_item_id = att.mail_item_id,
                    seq_num = att.seq_num,
                    is_unverified = attachment_row_unverified(att.mail_item_id, att.seq_num, meta),
                ),
                data,
            ).let { Result.success(it) }
        } catch (t: kotlin.coroutines.cancellation.CancellationException) {
            throw t
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun parse_envelope_json(json_str: String): DecryptedEnvelope? {
        return try {
            val obj = org.json.JSONObject(json_str)

            val (from_name_raw, from_email_raw) = parse_from_field(obj)
            val from_email = from_email_raw
            val from_name = from_name_raw.ifBlank {
                from_email.substringBefore('@').ifBlank { from_email }
            }

            val to_arr = if (obj.has("to_recipients")) {
                parse_email_string_list(obj.optJSONArray("to_recipients"))
            } else {
                parse_address_list(obj.optJSONArray("to"))
            }
            val cc_arr = if (obj.has("cc_recipients")) {
                parse_email_string_list(obj.optJSONArray("cc_recipients"))
            } else {
                parse_address_list(obj.optJSONArray("cc"))
            }
            val bcc_arr = if (obj.has("bcc_recipients")) {
                parse_email_string_list(obj.optJSONArray("bcc_recipients"))
            } else {
                parse_address_list(obj.optJSONArray("bcc"))
            }

            val raw_text = read_string(obj, "body_text", "text_body", "message")
            val raw_html = read_string(obj, "body_html", "html_body")

            val resolved = resolve_body(raw_text, raw_html)

            val raw_headers = parse_raw_headers(obj.optJSONArray("raw_headers"))
            val list_unsubscribe = raw_headers.firstOrNull {
                it.first.equals("list-unsubscribe", ignoreCase = true)
            }?.second

            DecryptedEnvelope(
                subject = obj.optString("subject", ""),
                body_text = resolved.first,
                body_html = resolved.second,
                from_name = from_name,
                from_email = from_email,
                to = to_arr,
                cc = cc_arr,
                bcc = bcc_arr,
                sent_at = if (obj.has("sent_at")) obj.getString("sent_at") else null,
                raw_headers = raw_headers,
                list_unsubscribe = list_unsubscribe,
                send_options = read_draft_send_options(obj),
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun parse_raw_headers(arr: org.json.JSONArray?): List<Pair<String, String>> {
        if (arr == null) return emptyList()
        val result = mutableListOf<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val name = obj.optString("name", "")
            if (name.isEmpty()) continue
            result.add(name to obj.optString("value", ""))
        }
        return result
    }

    private fun parse_email_string_list(arr: org.json.JSONArray?): List<Pair<String, String>> {
        if (arr == null) return emptyList()
        val result = mutableListOf<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val raw = arr.optString(i, "").trim()
            if (raw.isEmpty()) continue
            result.add(split_display_address(raw) ?: ("" to raw))
        }
        return result
    }

    private fun read_string(obj: org.json.JSONObject, vararg keys: String): String? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val v = obj.optString(key, "")
            if (v.isNotEmpty()) return v
        }
        return null
    }

    private fun resolve_body(raw_text: String?, raw_html: String?): Pair<String, String?> {
        var html = raw_html
        var text = raw_text

        html?.let { extracted ->
            MimeExtractor.try_extract_typed(extracted)?.let { mime ->
                if (mime.is_html) html = mime.content
                else { text = text ?: mime.content; html = null }
            }
        }
        text?.let { extracted ->
            MimeExtractor.try_extract_typed(extracted)?.let { mime ->
                if (mime.is_html && html == null) html = mime.content
                else if (!mime.is_html) text = mime.content
            }
        }

        if (html.isNullOrBlank()) html = null

        val body_text = when {
            !text.isNullOrBlank() -> text!!
            html != null -> html_to_plain_text(html!!)
            else -> ""
        }

        return body_text to html
    }

    private fun parse_from_field(obj: org.json.JSONObject): Pair<String, String> =
        parse_envelope_from_field(obj)

    private fun parse_address_list(arr: org.json.JSONArray?): List<Pair<String, String>> {
        if (arr == null) return emptyList()
        val result = mutableListOf<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val item = arr.opt(i) ?: continue
            if (item is org.json.JSONObject) {
                result.add(item.optString("name", "") to item.optString("email", ""))
            } else {
                val s = item.toString()
                result.add(split_display_address(s) ?: ("" to s.trim()))
            }
        }
        return result
    }

    private fun clean_preview(body_text: String, body_html: String?): String =
        clean_body_preview(body_text, body_html)

    private fun report_signing_skipped(reason: String) {
        if (BuildConfig.DEBUG) {
            android.util.Log.w("MailRepository", "outbound pgp message left unsigned: $reason")
        }
    }

    private suspend fun build_signed_mime(
        subject: String,
        body_html: String,
        from: String,
        to: List<String>,
        cc: List<String>,
        bcc: List<String>,
        attachments: List<ExternalAttachmentPayload>,
        expiry_password: String?,
    ): SignedMimePayload? {
        if (expiry_password != null) return null
        if (from.isBlank()) return null
        if ((to + cc + bcc).none { it.isNotBlank() && !is_internal_recipient(it) }) return null
        if (!sender_may_sign_outbound(from, session_key_store.get_user_email())) {
            report_signing_skipped("sender_has_no_signing_key")
            return null
        }

        val attachment_bytes = attachments.sumOf { it.size_bytes }
        if (attachment_bytes > MAX_SIGNED_ATTACHMENT_BYTES) {
            report_signing_skipped("attachments_too_large")
            return null
        }

        val mime_bytes = try {
            build_protected_mime_bytes(subject, body_html, from, to, cc, attachments)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            report_signing_skipped("signed_mime_build_threw")
            return null
        }
        val signed = sign_mime_bytes(mime_bytes, from) ?: return null
        return SignedMimePayload(
            mime_base64 = android.util.Base64.encodeToString(mime_bytes, android.util.Base64.NO_WRAP),
            signature = signed.signature,
            micalg = signed.micalg,
        )
    }

    private fun build_protected_mime_bytes(
        subject: String,
        body_html: String,
        from: String,
        to: List<String>,
        cc: List<String>,
        attachments: List<ExternalAttachmentPayload>,
    ): ByteArray = ProtectedMimeBuilder.build(
        ProtectedMimeInput(
            subject = subject,
            body = body_html,
            is_html = true,
            from = from,
            to = to,
            cc = cc,
            attachments = with_valid_content_ids(attachments).map {
                ProtectedMimeAttachment(
                    filename = it.filename,
                    content_type = it.content_type,
                    data_base64 = it.data,
                    content_id = it.content_id,
                )
            },
        ),
    ).toByteArray(Charsets.UTF_8)

    private suspend fun sign_mime_bytes(mime_bytes: ByteArray, from: String): DetachedSignature? {
        val external_signer = if (ExternalPgpKeyCodec.is_primary_sender(from, session_key_store.get_user_email())) {
            runCatching { external_pgp_key_store?.signing_key_if_ready() }.getOrNull()
        } else {
            null
        }
        if (external_signer != null) {
            PgpSigner.sign_detached_unlocked(mime_bytes, external_signer)?.let { return it }
        }
        val vault_identity_key = session_key_store.get_identity_key()
        if (vault_identity_key == null) {
            report_signing_skipped("vault_identity_key_unavailable")
            return null
        }
        if (!vault_identity_key.contains("-----BEGIN PGP")) {
            report_signing_skipped("vault_identity_key_not_pgp")
            return null
        }
        val identity_key = runCatching {
            auth_repository.get().select_signing_identity_key()
        }.getOrNull()
        if (identity_key == null) {
            report_signing_skipped("published_key_mismatch_unhealed")
            return null
        }
        val passphrase = session_key_store.get_passphrase()
        if (passphrase == null) {
            report_signing_skipped("vault_passphrase_unavailable")
            return null
        }
        val chars = String(passphrase, Charsets.UTF_8).toCharArray()
        passphrase.fill(0)

        return try {
            val signed = PgpSigner.sign_detached(mime_bytes, identity_key, chars)
            if (signed == null) report_signing_skipped("detached_signature_failed")
            signed
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            report_signing_skipped("signed_mime_build_threw")
            null
        } finally {
            chars.fill('\u0000')
        }
    }

    private suspend fun discover_keys_in_batches(recipients: List<String>): List<ExternalKeyInfo> =
        recipients
            .map { it.trim().lowercase() }
            .distinct()
            .chunked(RecipientEncryptionRules.DISCOVERY_BATCH_SIZE)
            .flatMap { keys_api.discover_external_keys_batch(it) }

    private fun pgp_copy_failure(
        explicit: Boolean,
        listed: Boolean,
        too_large: Boolean,
        require_encryption: Boolean,
    ): Map<String, String>? {
        if (!RecipientEncryptionRules.copy_failure_throws(explicit, listed, too_large, require_encryption)) return null
        throw pgp_copy_exception(too_large)
    }

    private fun pgp_copy_exception(too_large: Boolean): EncryptionRequiredException =
        EncryptionRequiredException(
            if (too_large) {
                context.getString(
                    R.string.send_pgp_attachments_too_large,
                    "${ClientPgpCopies.MAX_COPY_ATTACHMENT_BYTES / (1024L * 1024L)} MB",
                )
            } else {
                context.getString(R.string.send_pgp_encrypt_failed)
            },
        )

    private suspend fun build_client_pgp_copies(
        subject: String,
        body_html: String,
        from: String,
        to: List<String>,
        cc: List<String>,
        bcc: List<String>,
        attachments: List<ExternalAttachmentPayload>,
        expires_at: String?,
        expiry_password: String?,
        force_pgp: Boolean?,
        pgp_recipients: List<String>,
        require_encryption: Boolean,
        ack_scope: String?,
        used_acknowledgments: MutableList<ExternalKeyAcknowledgmentUse>,
        sign_copy: Boolean,
    ): Map<String, String>? {
        val outside = ClientPgpCopies.outside_recipients(to + cc + bcc, ::is_internal_recipient)
        if (outside.isEmpty()) return null
        val listed = outside.any { RecipientEncryptionRules.is_listed(it, pgp_recipients) }
        if (expires_at != null || !expiry_password.isNullOrEmpty() || from.isBlank()) {
            if (RecipientEncryptionRules.skipped_copies_throw(listed, require_encryption)) {
                throw pgp_copy_exception(too_large = false)
            }
            return null
        }
        if (!RecipientEncryptionRules.wants_copies(force_pgp, require_encryption, pgp_recipients)) return null
        val explicit = RecipientEncryptionRules.is_explicit(force_pgp, require_encryption, listed)
        val attachment_bytes = attachments.sumOf { it.size_bytes }
        if (attachment_bytes > ClientPgpCopies.MAX_COPY_ATTACHMENT_BYTES) {
            return pgp_copy_failure(explicit, listed, too_large = true, require_encryption)
        }
        val discovered = try {
            discover_keys_in_batches(outside)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return pgp_copy_failure(explicit, listed, too_large = false, require_encryption)
        }
        val by_address = discovered.associateBy { RecipientEncryptionRules.normalize(it.email) }
        val recipient_keys = LinkedHashMap<String, String>()
        val without_copy = mutableListOf<String>()
        val build_acknowledgments = mutableListOf<ExternalKeyAcknowledgmentUse>()
        val encrypt_by_default = encrypt_by_default_setting()
        val now_ms = System.currentTimeMillis()
        fun use_unverified_key(recipient: String, armored: String, fingerprint: String) {
            val step = ExternalKeyPinRule.unreadable_step(
                explicit = RecipientEncryptionRules.unmatched_key_throws(
                    force_pgp,
                    require_encryption,
                    RecipientEncryptionRules.is_listed(recipient, pgp_recipients),
                ),
                acknowledged = { has_unpinned_acknowledgment(ack_scope, recipient, fingerprint) },
            )
            when (step) {
                ExternalKeyUnreadableStep.USE -> {
                    recipient_keys[recipient] = armored
                    build_acknowledgments.add(ExternalKeyAcknowledgmentUse(recipient, fingerprint))
                }
                ExternalKeyUnreadableStep.SEND_WITHOUT_COPY -> without_copy.add(recipient)
                ExternalKeyUnreadableStep.RETRY -> throw ExternalKeyPinUnavailableException(
                    context.getString(R.string.send_key_check_failed),
                )
            }
        }
        for (recipient in outside) {
            val info = by_address[RecipientEncryptionRules.normalize(recipient)]
            val decision = RecipientEncryptionRules.decide(
                info,
                force_pgp,
                require_encryption,
                RecipientEncryptionRules.is_listed(recipient, pgp_recipients),
                encrypt_by_default,
                now_ms,
            )
            when (decision) {
                RecipientEncryption.SERVER -> throw pgp_copy_exception(too_large = false)
                RecipientEncryption.PLAIN -> without_copy.add(recipient)
                RecipientEncryption.ENCRYPT -> {
                    val armored = info!!.public_key!!
                    val pin_read = read_external_key_pin(recipient)
                    val vetting = ExternalKeyPinRule.vet_armored(
                        recipient,
                        armored,
                        pin_read.fingerprint,
                        pin_read.readable,
                        explicit = RecipientEncryptionRules.is_explicit(
                            force_pgp,
                            require_encryption,
                            RecipientEncryptionRules.is_listed(recipient, pgp_recipients),
                        ),
                    )
                    when (ExternalKeyPinRule.send_step(vetting)) {
                        ExternalKeySendStep.USE_AND_PIN -> {
                            val fingerprint = (vetting as ExternalKeyVetting.Accepted).fingerprint
                            if (pin_external_key(recipient, fingerprint)) {
                                recipient_keys[recipient] = armored
                            } else {
                                use_unverified_key(recipient, armored, fingerprint)
                            }
                        }
                        ExternalKeySendStep.USE -> recipient_keys[recipient] = armored
                        ExternalKeySendStep.STOP_CHANGED -> throw ExternalKeyChangedException(
                            context.getString(R.string.key_trust_change_message, recipient),
                        )
                        ExternalKeySendStep.STOP_UNREADABLE -> use_unverified_key(
                            recipient,
                            armored,
                            (vetting as ExternalKeyVetting.Unverified).fingerprint,
                        )
                        ExternalKeySendStep.SKIP_OR_REQUIRE -> {
                            val recipient_listed = RecipientEncryptionRules.is_listed(recipient, pgp_recipients)
                            if (RecipientEncryptionRules.unmatched_key_throws(force_pgp, require_encryption, recipient_listed)) {
                                throw pgp_copy_exception(too_large = false)
                            }
                            without_copy.add(recipient)
                        }
                    }
                }
            }
        }
        if (without_copy.isNotEmpty()) {
            return pgp_copy_failure(listed, listed, too_large = false, require_encryption)
        }
        val outcome = try {
            val mime_bytes = build_protected_mime_bytes(subject, body_html, from, to, cc, attachments)
            val entity = (if (sign_copy) sign_mime_bytes(mime_bytes, from) else null)
                ?.let { ClientPgpCopies.build_signed_mime_entity(mime_bytes, it.signature, it.micalg) }
                ?: mime_bytes
            ClientPgpCopies.encrypt_copies_outcome(entity, recipient_keys, attachment_bytes)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            ClientPgpCopyOutcome.Failed(too_large = false)
        }
        return when (outcome) {
            is ClientPgpCopyOutcome.Copies -> outcome.copies.also { used_acknowledgments.addAll(build_acknowledgments) }
            is ClientPgpCopyOutcome.Failed -> pgp_copy_failure(explicit, listed, outcome.too_large, require_encryption)
        }
    }

    private fun try_pgp_decrypt_result(
        ciphertext: String,
        sender_public_key: String? = null,
        allow_external_pgp: Boolean = false,
    ): org.astermail.android.crypto.PgpDecryptionResult? =
        try_pgp_decrypt_account_result(ciphertext, sender_public_key)
            ?: if (allow_external_pgp) try_external_pgp_decrypt(ciphertext, sender_public_key) else null

    private fun try_external_pgp_decrypt(
        ciphertext: String,
        sender_public_key: String?,
    ): org.astermail.android.crypto.PgpDecryptionResult? {
        val keys = runCatching { external_pgp_key_store?.decryption_keys() }.getOrNull().orEmpty()
        if (keys.isEmpty()) return null
        return runCatching { PgpDecryptor.decrypt_with_unlocked_keys(ciphertext, keys, sender_public_key) }
            .getOrNull()
            ?.takeIf { it.plaintext != null }
    }

    private fun try_pgp_decrypt_account_result(
        ciphertext: String,
        sender_public_key: String?,
    ): org.astermail.android.crypto.PgpDecryptionResult? {
        val keys_to_try = own_pgp_key_candidates(
            session_key_store.get_identity_key(),
            session_key_store.get_previous_keys(),
        )
        if (keys_to_try.isEmpty()) return null
        val passphrase = session_key_store.get_passphrase() ?: return null
        var chars: CharArray? = null
        return try {
            val decoded = org.astermail.android.util.passphrase_chars(passphrase)
            chars = decoded
            var result: org.astermail.android.crypto.PgpDecryptionResult? = null
            for (key in keys_to_try) {
                result = try {
                    PgpDecryptor.decrypt_with_status(ciphertext, key, decoded, sender_public_key)
                        .takeIf { it.plaintext != null }
                } catch (_: Throwable) {
                    null
                }
                if (result != null) break
            }
            result
        } catch (_: Throwable) {
            null
        } finally {
            passphrase.fill(0)
            chars?.fill(' ')
        }
    }

    private fun pgp_keys_loaded(item_type: String?): Boolean {
        val awaits_external = ExternalPgpKeyCodec.allows_item_type(item_type) &&
            runCatching { external_pgp_key_store?.is_loading() }.getOrNull() == true
        return !awaits_external && own_pgp_keys_loaded()
    }

    private fun own_pgp_keys_loaded(): Boolean {
        if (session_key_store.get_identity_key().isNullOrBlank()) return false
        val passphrase = session_key_store.get_passphrase() ?: return false
        passphrase.fill(0)
        return true
    }

    private fun try_pgp_decrypt_own_result(
        ciphertext: String,
    ): org.astermail.android.crypto.PgpDecryptionResult? =
        try_pgp_decrypt_own_account_result(ciphertext)

    private fun try_pgp_decrypt_own_account_result(
        ciphertext: String,
    ): org.astermail.android.crypto.PgpDecryptionResult? {
        val keys_to_try = own_pgp_key_candidates(
            session_key_store.get_identity_key(),
            session_key_store.get_previous_keys(),
        )
        if (keys_to_try.isEmpty()) return null
        val passphrase = session_key_store.get_passphrase() ?: return null
        var chars: CharArray? = null
        return try {
            val decoded = org.astermail.android.util.passphrase_chars(passphrase)
            chars = decoded
            PgpDecryptor.decrypt_with_own_keys_status(ciphertext, keys_to_try, decoded)
        } catch (_: Throwable) {
            null
        } finally {
            passphrase.fill(0)
            chars?.fill(' ')
        }
    }

    private val sender_pgp_key_cache = SenderKeyCache()

    private fun remember_pgp_bytes(
        target: MutableMap<String, ByteArray>,
        result: org.astermail.android.crypto.PgpDecryptionResult?,
    ) {
        val plaintext = result?.plaintext ?: return
        val bytes = result.plaintext_bytes ?: return
        target[plaintext] = bytes
    }

    private fun verify_with_outside_sender_key(
        ciphertext: String,
        sender_email: String?,
        allow_external_pgp: Boolean,
        first: org.astermail.android.crypto.PgpDecryptionResult?,
    ): org.astermail.android.crypto.PgpDecryptionResult? {
        if (first?.plaintext == null || first.signature != org.astermail.android.crypto.PgpSignatureStatus.UNVERIFIED) {
            return first
        }
        val outside_key = outside_sender_verification_key(sender_email) ?: return first
        val retried = try_pgp_decrypt_result(ciphertext, outside_key, allow_external_pgp)
            ?.takeIf { it.plaintext != null }
            ?: return first
        return settle_sender_signature(
            result = retried,
            saved_key_check = { saved_sender_key_check(sender_email, outside_key) },
            is_own_signature = { false },
        )
    }

    private fun normalized_sender(sender_email: String?): String? =
        sender_email?.let { trim_lookup_address(it) }?.lowercase(java.util.Locale.ROOT)?.takeIf { it.isNotBlank() && it.contains('@') }

    private fun sender_verification_key(sender_email: String?): String? {
        val normalized = normalized_sender(sender_email) ?: return null
        if (!is_internal_recipient(normalized)) return null
        val username = recipient_lookup_username(normalized)
        if (username.isEmpty()) return null
        return cached_sender_key(normalized) {
            keys_api.get_recipient_public_key(username, normalized).public_key
        }
    }

    private fun outside_sender_verification_key(sender_email: String?): String? {
        val normalized = normalized_sender(sender_email) ?: return null
        if (is_internal_recipient(normalized)) return null
        if (org.astermail.android.security.LockdownStore.is_enabled(context)) {
            return sender_pgp_key_cache.fresh_key(normalized)
        }
        return cached_sender_key(normalized) {
            keys_api.discover_external_key(normalized)
                .takeIf { RecipientEncryptionRules.normalize(it.email) == normalized }
                ?.takeIf { RecipientEncryptionRules.is_recipient_controlled_key(it, System.currentTimeMillis()) }
                ?.public_key
        }
    }

    private fun cached_sender_key(normalized: String, fetch: suspend () -> String?): String? {
        sender_pgp_key_cache.fresh_key(normalized)?.let { return it }
        if (sender_pgp_key_cache.recently_missed(normalized)) return null
        val key = runCatching {
            kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeout(SENDER_KEY_FETCH_TIMEOUT_MS) { fetch() }
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
        sender_pgp_key_cache.remember(normalized, key)
        return key
    }

    private fun saved_sender_key_check(
        sender_email: String?,
        sender_public_key: String?,
    ): org.astermail.android.mail.ratchet.SavedKeyCheck? {
        val store = identity_pins_provider?.get() ?: return null
        val email = sender_email?.takeIf { it.isNotBlank() } ?: return null
        val fingerprint = org.astermail.android.mail.ratchet.PrekeyBindingVerifier
            .owner_fingerprint(sender_public_key)
            ?.takeIf { it.isNotBlank() }
            ?: return null
        return runCatching {
            kotlinx.coroutines.runBlocking {
                store.check_sender_key(email, fingerprint, System.currentTimeMillis())
            }
        }.getOrNull()
    }

    private fun ratchet_body_digest(body: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(body.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun ratchet_body_candidate(envelope: DecryptedEnvelope): String? {
        val body_text = envelope.body_text
        val body_html = envelope.body_html
        return when {
            ratchet_decryptor.looks_like_ratchet_envelope(body_text) -> body_text
            body_html != null && ratchet_decryptor.looks_like_ratchet_envelope(body_html) -> body_html
            else -> null
        }
    }

    private suspend fun resolve_ratchet_body(
        envelope: DecryptedEnvelope,
        candidate: String,
        message_id: String?,
        received_at: String? = null,
    ): String? {
        val delivered_to = org.astermail.android.ui.mail.extract_delivered_to(envelope.raw_headers)
        val our_addresses = buildList {
            session_key_store.get_user_email()?.let { add(it) }
            if (!delivered_to.isNullOrBlank()) add(delivered_to)
        }
        val cached = if (!message_id.isNullOrBlank()) ratchet_plaintext_cache.get(message_id, envelope.from_email) else null
        if (cached != null) {
            val received_at_us = received_at?.let { parse_server_time_us(it) }
            ratchet_decryptor.settle_cached_sender(candidate, our_addresses, envelope.from_email, message_id, received_at_us)
            ratchet_decryptor.schedule_escrow_upgrade(candidate, our_addresses, envelope.from_email, message_id, received_at_us)
            return cached
        }
        if (!message_id.isNullOrBlank() && ratchet_recently_undecryptable(message_id)) {
            return org.astermail.android.mail.ratchet.RATCHET_UNDECRYPTABLE_SENTINEL
        }
        val readiness = capture_decrypt_readiness(session_key_store)
        val attempted = ratchet_decryptor.try_decrypt(
            candidate,
            our_addresses,
            envelope.from_email,
            message_id,
            received_at?.let { parse_server_time_us(it) },
        )
        val result = if (
            attempted == org.astermail.android.mail.ratchet.RATCHET_UNDECRYPTABLE_SENTINEL && !message_id.isNullOrBlank()
        ) {
            ratchet_plaintext_cache.get(message_id, envelope.from_email) ?: attempted
        } else {
            attempted
        }
        val settled = settle_ratchet_result(result, readiness, capture_decrypt_readiness(session_key_store))
        if (!message_id.isNullOrBlank()) {
            when (settled) {
                org.astermail.android.mail.ratchet.RATCHET_UNDECRYPTABLE_SENTINEL ->
                    ratchet_undecryptable_at.record(
                        message_id,
                        ratchet_decryptor.take_authentication_failure(message_id),
                        readiness.key_epoch,
                    )
                null -> ratchet_decryptor.take_authentication_failure(message_id)
                else -> {
                    ratchet_decryptor.take_authentication_failure(message_id)
                    ratchet_undecryptable_at.forget(message_id)
                }
            }
        }
        return settled
    }

    private suspend fun resolve_ratchet_plaintext(
        item: MailItem,
        key_sets: Lazy<List<InboundRatchetKeySet>>? = null,
        base_envelopes: java.util.concurrent.ConcurrentHashMap<String, DecryptedEnvelope>? = null,
    ): String? {
        val envelope = try_decrypt_envelope(
            item.encrypted_envelope,
            item.envelope_nonce,
            item.id,
            received_at = item.created_at,
            decrypt_body_fields = false,
            key_sets = key_sets,
            base_envelope = base_envelopes?.get(item.id),
            base_sink = base_envelopes,
            allow_external_pgp = ExternalPgpKeyCodec.allows_item_type(item.item_type ?: item.metadata?.item_type),
        ) ?: return null
        val candidate = ratchet_body_candidate(envelope) ?: return null
        val our_email = session_key_store.get_user_email()
        if (our_email.isNullOrBlank() || envelope.from_email.isBlank()) return null
        return resolve_ratchet_body(envelope, candidate, item.id, item.created_at) ?: RATCHET_PENDING_MARKER
    }

    private val ratchet_backfill_running = java.util.concurrent.atomic.AtomicBoolean(false)

    private suspend fun prefetch_ratchet_plaintexts(
        items: List<MailItem>,
        key_sets: Lazy<List<InboundRatchetKeySet>>? = null,
        base_envelopes: java.util.concurrent.ConcurrentHashMap<String, DecryptedEnvelope>? = null,
    ): Map<String, String> {
        if (items.isEmpty()) return emptyMap()
        val gate = kotlinx.coroutines.sync.Semaphore(RATCHET_PREFETCH_CONCURRENCY)
        val resolved = java.util.concurrent.ConcurrentHashMap<String, String>()
        val settled = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val within_budget = runCatching {
            kotlinx.coroutines.withTimeout(RATCHET_PREFETCH_BUDGET_MS) {
                coroutineScope {
                    items.forEach { item ->
                        launch(Dispatchers.IO) {
                            gate.withPermit {
                                runCatching { resolve_ratchet_plaintext(item, key_sets, base_envelopes) }
                                    .getOrNull()
                                    ?.let { resolved[item.id] = it }
                                settled.add(item.id)
                            }
                        }
                    }
                }
            }
            true
        }.getOrDefault(false)
        if (!within_budget) {
            schedule_ratchet_backfill(items.filterNot { settled.contains(it.id) })
        }
        return resolved
    }

    private fun schedule_ratchet_backfill(pending: List<MailItem>) {
        if (pending.isEmpty()) return
        if (!ratchet_backfill_running.compareAndSet(false, true)) return
        app_scope.launch {
            try {
                val gate = kotlinx.coroutines.sync.Semaphore(RATCHET_PREFETCH_CONCURRENCY)
                val recovered = java.util.concurrent.atomic.AtomicBoolean(false)
                runCatching {
                    kotlinx.coroutines.withTimeout(RATCHET_BACKFILL_BUDGET_MS) {
                        coroutineScope {
                            pending.forEach { item ->
                                launch(Dispatchers.IO) {
                                    gate.withPermit {
                                        val plaintext = runCatching { resolve_ratchet_plaintext(item) }.getOrNull()
                                        if (plaintext != null &&
                                            plaintext != RATCHET_PENDING_MARKER &&
                                            plaintext != org.astermail.android.mail.ratchet.RATCHET_UNDECRYPTABLE_SENTINEL
                                        ) {
                                            recovered.set(true)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (recovered.get()) _new_mail_events.tryEmit(Unit)
            } finally {
                ratchet_backfill_running.set(false)
            }
        }
    }

    private fun decrypt_pgp_body_fields(
        envelope: DecryptedEnvelope,
        message_id: String? = null,
        ratchet_override: String? = null,
        allow_external_pgp: Boolean = false,
        received_at: String? = null,
    ): DecryptedEnvelope {
        var body_text = envelope.body_text
        var body_html = envelope.body_html
        var is_undecryptable = false
        var is_decrypt_pending = false
        var is_unauthenticated = envelope.is_unauthenticated
        var is_unconfirmed_sender = envelope.is_unconfirmed_sender
        var ratchet_decrypted = false

        val ratchet_candidate = ratchet_body_candidate(envelope)
        if (ratchet_candidate != null) {
            val our_email = session_key_store.get_user_email()
            val sender_email = envelope.from_email
            if (!our_email.isNullOrBlank() && sender_email.isNotBlank()) {
                val decrypted = when (ratchet_override) {
                    RATCHET_PENDING_MARKER -> null
                    null -> kotlinx.coroutines.runBlocking {
                        try {
                            kotlinx.coroutines.withTimeoutOrNull(RATCHET_INLINE_TIMEOUT_MS) {
                                resolve_ratchet_body(envelope, ratchet_candidate, message_id, received_at)
                            }
                        } catch (_: Throwable) {
                            null
                        }
                    }
                    else -> ratchet_override
                }
                if (decrypted == null) {
                    body_text = ""
                    body_html = null
                    is_undecryptable = true
                    is_decrypt_pending = true
                } else if (decrypted != org.astermail.android.mail.ratchet.RATCHET_UNDECRYPTABLE_SENTINEL) {
                    is_unauthenticated = envelope.is_unauthenticated ||
                        ratchet_plaintext_cache.is_sender_unauthenticated(message_id)
                    is_unconfirmed_sender = ratchet_plaintext_cache.is_sender_unconfirmed(message_id)
                    body_text = decrypted
                    body_html = null
                    ratchet_decrypted = true
                } else {
                    body_text = ""
                    body_html = null
                    is_undecryptable = true
                }
            }
        }

        val pgp_source_bytes = HashMap<String, ByteArray>()
        val pgp_fields = resolve_pgp_body_fields(
            PgpBodyFields(body_text, body_html, envelope.pgp_encrypted, envelope.pgp_signature, sender_email = envelope.from_email, subject = envelope.subject),
        ) { armored ->
            val sender_key = sender_verification_key(envelope.from_email)
            val settled = settle_sender_signature(
                result = try_pgp_decrypt_result(armored, sender_key, allow_external_pgp),
                saved_key_check = { saved_sender_key_check(envelope.from_email, sender_key) },
                is_own_signature = {
                    try_pgp_decrypt_own_result(armored)?.signature ==
                        org.astermail.android.crypto.PgpSignatureStatus.VALID
                },
            )
            verify_with_outside_sender_key(armored, envelope.from_email, allow_external_pgp, settled)
                .also { remember_pgp_bytes(pgp_source_bytes, it) }
        }
        val text_signature = pgp_fields.text_signature
        if (pgp_fields.body_text != body_text) {
            DecryptedMimeAttachments.set_signed_parts_only(message_id, pgp_fields.signed_mime)
            DecryptedMimeAttachments.keep_from_plaintext(
                message_id,
                pgp_fields.body_text,
                pgp_source_bytes[pgp_fields.body_text],
            )
        }
        body_text = pgp_fields.body_text
        body_html = pgp_fields.body_html
        val pgp_encrypted = pgp_fields.pgp_encrypted
        var pgp_signature = pgp_fields.pgp_signature

        if (MimeParser.looks_like_mime(body_text)) {
            val parsed = MimeParser.parse(body_text)
            if (parsed.text != null || parsed.html != null) {
                body_text = parsed.text ?: ""
                if (parsed.html != null) body_html = parsed.html
            }
        }
        if (body_html != null && MimeParser.looks_like_mime(body_html)) {
            val parsed = MimeParser.parse(body_html)
            if (parsed.html != null) body_html = parsed.html
            else if (parsed.text != null) body_html = null
        }

        var resolved_subject = envelope.subject
        val bundle = extract_subject_bundle(body_text)
        body_text = bundle.body
        if (ratchet_decrypted && body_html == null && looks_like_html_body(body_text)) {
            val plain = html_to_plain_text(body_text)
            if (plain.isNotBlank()) {
                body_html = body_text
                body_text = plain
            }
        }
        if (bundle.subject != null && resolved_subject.isBlank()) {
            resolved_subject = bundle.subject
        }

        var attachment_manifest = bundle.attachment_manifest
        val html = body_html
        if (html != null && html.contains(ASTER_SUBJECT_BUNDLE_MARKER)) {
            val html_bundle = extract_subject_bundle(html)
            if (attachment_manifest == null) attachment_manifest = html_bundle.attachment_manifest
            if (html_bundle.body != html) {
                body_html = html_bundle.body.ifBlank { null }
                if (html_bundle.subject != null && resolved_subject.isBlank()) {
                    resolved_subject = html_bundle.subject
                }
            }
        }

        val ratchet_verified = ratchet_decrypted && !is_unauthenticated && !is_unconfirmed_sender
        val sealed_fields_trusted =
            carries_sealed_details(ratchet_decrypted, is_unauthenticated, is_unconfirmed_sender) ||
                carries_signed_details(text_signature, is_unauthenticated, is_unconfirmed_sender)
        val sealed_details = bundle.details.takeIf { sealed_fields_trusted }
        val signed_sender_name = covered_sender_name(
            envelope.signed_sender_name,
            pgp_fields,
            sealed_details?.from_name,
            bundle.subject,
        )
        if (
            pgp_signature == org.astermail.android.crypto.PgpSignatureStatus.VALID &&
            signed_details_left_out(text_signature, bundle, sealed_details)
        ) {
            pgp_signature = org.astermail.android.crypto.PgpSignatureStatus.UNVERIFIED
        }
        if (ratchet_decrypted &&
            InboundAttachmentKeyStore.register_sealed_manifest(
                message_id,
                attachment_manifest,
                ratchet_candidate?.let { ratchet_body_digest(it) },
                verified_sender = ratchet_verified,
            ) &&
            message_id != null
        ) {
            synchronized(attachment_meta_cache) { attachment_meta_cache.remove(message_id) }
        }
        if (!ratchet_decrypted && attachment_manifest != null) {
            InboundAttachmentKeyStore.note_unreadable_list(message_id)
        }
        if (attachment_manifest != null && message_id != null) {
            synchronized(attachment_meta_cache) { attachment_meta_cache.remove(message_id) }
        }
        if (!is_undecryptable && !is_decrypt_pending) {
            val readable = !envelope.is_undecryptable && !envelope.is_decrypt_pending && !envelope.is_pgp_placeholder &&
                (ratchet_candidate == null || ratchet_decrypted) && !is_body_still_encrypted(body_text, body_html)
            InboundAttachmentKeyStore.note_body_checked(message_id, readable)
        }

        return if (
            sealed_details != null ||
            body_text != envelope.body_text ||
            body_html != envelope.body_html ||
            resolved_subject != envelope.subject ||
            is_undecryptable != envelope.is_undecryptable ||
            is_decrypt_pending != envelope.is_decrypt_pending ||
            is_unauthenticated != envelope.is_unauthenticated ||
            is_unconfirmed_sender != envelope.is_unconfirmed_sender ||
            pgp_encrypted != envelope.pgp_encrypted ||
            pgp_signature != envelope.pgp_signature ||
            ratchet_verified != envelope.ratchet_verified ||
            signed_sender_name != envelope.signed_sender_name
        ) {
            envelope.copy(
                subject = resolved_subject,
                body_text = body_text,
                body_html = body_html,
                is_undecryptable = is_undecryptable,
                is_decrypt_pending = is_decrypt_pending,
                is_unauthenticated = is_unauthenticated,
                is_unconfirmed_sender = is_unconfirmed_sender,
                pgp_encrypted = pgp_encrypted,
                pgp_signature = pgp_signature,
                ratchet_verified = ratchet_verified,
                signed_sender_name = signed_sender_name,
            ).with_sealed_details(sealed_details, bundle.subject)
        } else {
            envelope
        }
    }

    private val key_trust_cache = ExternalKeyTrustCache()
    private val external_key_pins: ExternalKeyPinSource by lazy {
        external_key_pins_provider?.get() ?: SecureExternalKeyPins(context)
    }

    private val unpinned_key_acknowledgments = ExternalKeyAcknowledgments {
        runCatching { org.astermail.android.storage.SecurePrefs.open(context, ExternalKeyAcknowledgments.PREFS_NAME) }.getOrNull()
    }

    private fun note_unpinned_acknowledgment(scope: String?, email: String, fingerprint: String): Boolean =
        session_key_store.get_user_id()?.let { unpinned_key_acknowledgments.note(it, scope, email, fingerprint) } ?: false

    private fun has_unpinned_acknowledgment(scope: String?, email: String, fingerprint: String): Boolean =
        session_key_store.get_user_id()?.let { unpinned_key_acknowledgments.matches(it, scope, email, fingerprint) } ?: false

    private fun consume_unpinned_acknowledgments(scope: String?, used: List<ExternalKeyAcknowledgmentUse>) {
        val account = session_key_store.get_user_id() ?: return
        used.forEach { unpinned_key_acknowledgments.consume(account, scope, it.email, it.fingerprint) }
    }

    private fun pinned_external_key(email: String): String? =
        session_key_store.get_user_id()?.let { external_key_pins.pinned(it, email) }

    private val failed_key_pins: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    private fun read_external_key_pin(email: String): ExternalKeyPinRead =
        session_key_store.get_user_id()?.let { external_key_pins.read(it, email) }
            ?: ExternalKeyPinRead(readable = false, fingerprint = null)

    private fun review_external_key_pin(email: String): ExternalKeyPinRead {
        val account = session_key_store.get_user_id() ?: return ExternalKeyPinRead(readable = false, fingerprint = null)
        val read = external_key_pins.read(account, email)
        if (read.fingerprint == null && ExternalKeyPinRule.entry_key(account, email) in failed_key_pins) {
            return ExternalKeyPinRead(readable = false, fingerprint = null)
        }
        return read
    }

    private fun pin_external_key(email: String, fingerprint: String): Boolean {
        val account = session_key_store.get_user_id() ?: return false
        val entry = ExternalKeyPinRule.entry_key(account, email)
        val pinned = runCatching { external_key_pins.pin(account, email, fingerprint) }.getOrDefault(false)
        if (pinned) failed_key_pins.remove(entry) else failed_key_pins.add(entry)
        return pinned
    }

    private fun opportunistic_key_trust(info: ExternalKeyInfo): org.astermail.android.crypto.OpportunisticKeyTrust {
        val armored = info.public_key ?: return org.astermail.android.crypto.OpportunisticKeyTrust.UNPINNED
        return ExternalKeyPinRule.opportunistic_trust(info.email, armored, pinned_external_key(info.email))
    }

    private val key_trust_lookups = HashMap<List<String>, kotlinx.coroutines.Deferred<Result<List<RecipientKeyChange>>>>()
    private var key_trust_generation = 0L

    private fun clear_key_trust_lookups() {
        synchronized(key_trust_lookups) {
            key_trust_generation++
            key_trust_lookups.values.forEach { it.cancel() }
            key_trust_lookups.clear()
            key_trust_cache.clear()
        }
    }

    private fun key_trust_lookup(
        external: List<String>,
    ): kotlinx.coroutines.Deferred<Result<List<RecipientKeyChange>>> = synchronized(key_trust_lookups) {
        val lookup_key = external.sorted()
        key_trust_lookups[lookup_key]?.takeUnless { it.isCompleted }?.let { return@synchronized it }
        val generation = key_trust_generation
        val lookup = app_scope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val keys = keys_api.discover_external_keys_batch(external)
                val changes = ExternalKeyPinRule.merge_changes(
                    key_changes_from_discovery(keys),
                    ExternalKeyPinRule.local_changes(keys, ::review_external_key_pin),
                )
                synchronized(key_trust_lookups) {
                    if (generation == key_trust_generation) {
                        key_trust_cache.store(external, changes, keyed_recipients_from_discovery(keys) + changes.map { it.email })
                    }
                }
                Result.success(changes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
        }
        lookup.invokeOnCompletion {
            synchronized(key_trust_lookups) { key_trust_lookups.remove(lookup_key, lookup) }
        }
        key_trust_lookups[lookup_key] = lookup
        lookup.start()
        lookup
    }

    suspend fun recipient_lock_statuses(
        outside_recipients: List<String>,
    ): Map<String, org.astermail.android.crypto.RecipientLockStatus> {
        classify_recipients(outside_recipients)
        val (hosted, outside) = outside_recipients.partition {
            HostedRecipientDirectory.is_hosted(it) && !HostedRecipientDirectory.is_held(it)
        }
        val found = if (outside.isEmpty()) {
            emptyMap()
        } else if (!auto_discover_keys_enabled()) {
            outside.associateWith { org.astermail.android.crypto.RecipientLockStatus.UNKNOWN }
        } else {
            RecipientEncryptionRules.lookup_lock_statuses(
                outside_recipients = outside,
                now_ms = { System.currentTimeMillis() },
                wait = { kotlinx.coroutines.delay(it) },
                discover = { discover_keys_in_batches(it) },
                encrypt_by_default = cached_encrypt_by_default() ?: encrypt_by_default_setting(),
                key_trust = ::opportunistic_key_trust,
            )
        }
        return found + hosted.associateWith { org.astermail.android.crypto.RecipientLockStatus.ENCRYPTED }
    }

    suspend fun classify_recipients(recipients: List<String>) {
        resolve_recipient_routes(recipients)
    }

    suspend fun require_classified_recipients(recipients: List<String>) {
        var unresolved = resolve_recipient_routes(recipients)
        for (wait_ms in RECIPIENT_LOOKUP_RETRY_DELAYS_MS) {
            if (unresolved.isEmpty()) break
            kotlinx.coroutines.delay(wait_ms)
            unresolved = resolve_recipient_routes(unresolved.keys.toList())
        }
        unresolved.entries.firstOrNull()?.let { (address, cause) ->
            throw org.astermail.android.mail.ratchet.RecipientLookupUnavailableException(address, cause)
        }
        val held = recipients
            .filter { HostedRecipientDirectory.is_held(it) }
            .map { HostedRecipientDirectory.normalize(it) }
            .distinct()
        if (held.isNotEmpty()) throw org.astermail.android.mail.ratchet.RecipientRouteUnconfirmedException(held)
    }

    suspend fun approve_account_key(account: String?, recipient: String, fingerprint: String): Boolean {
        val pins = identity_pins_provider?.get() ?: return false
        return pins.approve_account_key(account.orEmpty(), recipient, fingerprint)
    }

    suspend fun accept_external_routes(recipients: List<String>): Boolean {
        val store = identity_pins_provider?.get() ?: return false
        val addresses = recipients
            .filter { HostedRecipientDirectory.is_routable(it) }
            .map { HostedRecipientDirectory.normalize(it) }
            .distinct()
        for (address in addresses) {
            val held = runCatching { store.is_external_route_held(address) }.getOrElse { return false }
            if (!held) continue
            if (!store.accept_external_route(address)) return false
            HostedRecipientDirectory.record(address, false)
        }
        return true
    }

    private suspend fun resolve_recipient_routes(recipients: List<String>): Map<String, Throwable> {
        val addresses = recipients
            .filter { HostedRecipientDirectory.is_routable(it) }
            .map { HostedRecipientDirectory.normalize(it) }
            .distinct()
        val failures = java.util.concurrent.ConcurrentHashMap<String, Throwable>()
        val pending = ArrayList<String>()
        for (address in addresses) {
            if (HostedRecipientDirectory.needs_lookup(address)) {
                pending.add(address)
            } else if (HostedRecipientDirectory.is_recorded_external(address)) {
                try {
                    if (is_external_route_held(address)) pending.add(address)
                } catch (e: Exception) {
                    failures[address] = e
                }
            }
        }
        if (pending.isEmpty()) return failures
        coroutineScope {
            pending.map { address ->
                async {
                    try {
                        resolve_recipient_route(address)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failures[address] = e
                    }
                }
            }.awaitAll()
        }
        return failures
    }

    private fun is_external_route_held(address: String): Boolean =
        identity_pins_provider?.get()?.is_external_route_held(address) ?: false

    private suspend fun resolve_recipient_route(address: String) {
        val username = HostedRecipientDirectory.lookup_username(address) ?: return
        val served_internal = try {
            keys_api.get_recipient_public_key(username, recipient_lookup_address(address)).internal
        } catch (_: org.astermail.android.api.ApiError.NotFoundError) {
            false
        }
        if (HostedRecipientDirectory.classify(served_internal, pinned_external_key(address))) {
            identity_pins_provider?.get()?.forget_external_route(address)
            HostedRecipientDirectory.record(address, true)
        } else if (is_external_route_held(address)) {
            HostedRecipientDirectory.hold(address)
        } else {
            HostedRecipientDirectory.record(address, false)
        }
    }

    fun prefetch_external_key_trust(recipients: List<String>) {
        val external = external_key_trust_candidates(recipients)
        if (external.isEmpty() || key_trust_cache.fresh_changes(external) != null) return
        app_scope.launch {
            if (!auto_discover_keys_enabled()) return@launch
            synchronized(key_trust_lookups) {
                if (key_trust_cache.fresh_changes(external) == null) key_trust_lookup(external)
            }
        }
    }

    private suspend fun auto_discover_keys_enabled(): Boolean {
        val api = encryption_api_provider?.get() ?: return false
        return try {
            api.get_encryption_settings().auto_discover_keys
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun verified_external_key_fingerprint_changes(
        recipients: List<String>,
        force_pgp: Boolean? = null,
        pgp_recipients: List<String> = emptyList(),
        ack_scope: String? = null,
    ): Result<List<RecipientKeyChange>> {
        val external = external_key_trust_candidates(recipients)
        if (external.isEmpty()) return Result.success(emptyList())
        if (key_trust_cache.all_fresh_without_key(external)) return Result.success(emptyList())
        val found = try {
            key_trust_lookup(external).await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            Result.failure(e)
        }
        val changes = found.getOrElse { return found }
        if (changes.none { it.prior_fingerprint == ExternalKeyPinRule.UNREADABLE_PRIOR }) return found
        val require_encryption = require_encryption_setting() ?: true
        return Result.success(
            ExternalKeyPinRule.changes_to_confirm(
                changes,
                explicit_for = { email ->
                    RecipientEncryptionRules.unmatched_key_throws(
                        force_pgp,
                        require_encryption,
                        RecipientEncryptionRules.is_listed(email, pgp_recipients),
                    )
                },
                acknowledged = { change -> has_unpinned_acknowledgment(ack_scope, change.email, change.new_fingerprint) },
            ),
        )
    }

    suspend fun acknowledge_external_key_fingerprint_change(
        change: RecipientKeyChange,
        ack_scope: String? = null,
    ): Boolean = runCatching {
        val pinned = pin_external_key(change.email, change.new_fingerprint)
        if (change.prior_fingerprint == ExternalKeyPinRule.UNREADABLE_PRIOR) {
            pinned || note_unpinned_acknowledgment(ack_scope, change.email, change.new_fingerprint)
        } else {
            keys_api.acknowledge_external_key_fingerprint_change(
                change.email,
                change.prior_fingerprint,
                change.new_fingerprint,
            )
        }
    }.getOrDefault(false).also { key_trust_cache.forget(change.email) }

    suspend fun check_post_quantum_coverage(
        recipients: List<String>,
        sender_email: String? = null,
    ): PostQuantumCoverage {
        val from_addr = sender_email ?: session_key_store.get_user_email() ?: return PostQuantumCoverage()
        if (from_addr.isBlank()) return PostQuantumCoverage()
        val internal_recipients = post_quantum_candidates(recipients) { is_own_address(it, from_addr) }
        if (internal_recipients.isEmpty()) return PostQuantumCoverage()
        if (!ensure_ratchet_keys_ready()) return PostQuantumCoverage()
        return runCatching {
            ratchet_encryptor.check_post_quantum_coverage(from_addr, internal_recipients)
        }.getOrDefault(PostQuantumCoverage())
    }

    suspend fun find_unregistered_aster_addresses(
        recipients: List<String>,
        sender_email: String? = null,
    ): List<String> {
        val candidates = recipients.filterNot { is_own_address(it, sender_email) }
        if (candidates.isEmpty()) return emptyList()
        return collect_unregistered_aster_addresses(candidates) { username, email ->
            keys_api.get_recipient_public_key(username, email)
        }
    }

    private suspend fun not_on_aster_failure(error: Throwable, recipients: List<String>, from_addr: String): Throwable? {
        val missing = runCatching {
            recipients_not_on_aster_for_failure(error, recipients) { find_unregistered_aster_addresses(it, from_addr) }
        }.getOrElse { if (it is CancellationException) throw it else emptyList() }
        if (missing.isEmpty()) return null
        return RecipientNotOnAsterException(
            missing,
            context.getString(R.string.recipient_not_on_aster, missing.joinToString(", ")),
        )
    }

    private val last_known_require_encryption = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private suspend fun require_outside_recipient_keys(
        recipients: List<String>,
        force_pgp: Boolean?,
        pgp_recipients: List<String>,
    ) {
        val outside = ClientPgpCopies.outside_recipients(recipients, ::is_internal_recipient)
        if (outside.isEmpty()) return
        val missing = RecipientEncryptionRules.recipients_failing_required_encryption(
            outside,
            discover_keys_in_batches(outside),
            force_pgp,
            pgp_recipients,
        )
        if (missing.isNotEmpty()) {
            throw EncryptionRequiredException(
                context.getString(R.string.send_requires_encryption_missing_key, missing.joinToString(", ")),
            )
        }
    }

    suspend fun require_encryption_setting(): Boolean? = try {
        require_encryption_enabled()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }

    private suspend fun require_encryption_enabled(): Boolean {
        val local = runCatching { cached_require_encryption() }.getOrNull()
        if (local == true) return true
        val account = current_account_id()?.takeIf { it.isNotBlank() }
        val api = encryption_api_provider?.get()
        var failure: Throwable? = null
        val fresh = if (api == null) {
            null
        } else {
            try {
                api.get_encryption_settings().require_encryption
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                failure = t
                null
            }
        }
        if (fresh != null) {
            if (account != null && current_account_id() == account) last_known_require_encryption[account] = fresh
            return RequireEncryptionFloor.effective(local, fresh) ?: fresh
        }
        return account?.let { last_known_require_encryption[it] }?.takeIf { it }
            ?: throw EncryptionSettingUnavailableException(
                context.getString(R.string.send_encryption_setting_unavailable),
                failure,
            )
    }

    suspend fun send_email(
        to: List<String>,
        cc: List<String> = emptyList(),
        bcc: List<String> = emptyList(),
        subject: String,
        body_html: String,
        sender_email: String? = null,
        sender_display_name: String? = null,
        thread_token: String? = null,
        expires_at: String? = null,
        expiry_password: String? = null,
        attachments: List<ExternalAttachmentPayload> = emptyList(),
        sender_alias_hash: String? = null,
        suppress_branding: Boolean? = null,
        allow_non_post_quantum: Boolean = false,
        client_send_id: String? = null,
        force_pgp: Boolean? = null,
        pgp_recipients: List<String> = emptyList(),
        ack_scope: String? = null,
        priority: String? = null,
        post_quantum_consent: Map<String, String> = emptyMap(),
        attach_public_key: Boolean = false,
    ): Result<SimpleSendResponse> {
        suspend fun attempt(): Result<SimpleSendResponse> {
            val used_acknowledgments = java.util.Collections.synchronizedList(mutableListOf<ExternalKeyAcknowledgmentUse>())
            return org.astermail.android.mail.ratchet.settling_account_keys(
                identity_pins_provider?.get(),
                session_key_store.get_user_id(),
                { sent: Result<SimpleSendResponse> -> sent.getOrNull()?.success == true },
            ) {
                with_granted_post_quantum_consent(allow_non_post_quantum, post_quantum_consent) {
                    send_email_inner(
                        to, cc, bcc, clamp_subject(subject), body_html, sender_email, sender_display_name, thread_token,
                        expires_at, expiry_password, attachments, sender_alias_hash, suppress_branding,
                        allow_non_post_quantum, client_send_id, force_pgp, pgp_recipients, ack_scope, used_acknowledgments,
                        MailPriorityRules.outgoing(MailPriorityRules.from_wire(priority)),
                        attach_public_key,
                    )
                }
            }.also { result ->
                if (result.getOrNull()?.success == true) {
                    consume_unpinned_acknowledgments(ack_scope, used_acknowledgments.toList())
                }
            }
        }
        val first = attempt()
        val failure = first.exceptionOrNull()
        val learned = if (failure is ApiError.ValidationError &&
            failure.code == org.astermail.android.mail.ratchet.SELF_COPY_REQUIRED_CODE
        ) {
            org.astermail.android.mail.ratchet.read_self_addresses(failure.details, failure.messages.joinToString(" "))
        } else {
            emptyList()
        }
        if (learned.isEmpty()) return first
        if (!learn_own_addresses(learned, sender_email)) return first
        return attempt()
    }

    private suspend fun send_email_inner(
        to: List<String>,
        cc: List<String>,
        bcc: List<String>,
        subject: String,
        body_html: String,
        sender_email: String?,
        sender_display_name: String?,
        thread_token: String?,
        expires_at: String?,
        expiry_password: String?,
        base_attachments: List<ExternalAttachmentPayload>,
        sender_alias_hash: String?,
        suppress_branding: Boolean?,
        allow_non_post_quantum: Boolean,
        client_send_id: String?,
        force_pgp: Boolean?,
        pgp_recipients: List<String>,
        ack_scope: String?,
        used_acknowledgments: MutableList<ExternalKeyAcknowledgmentUse>,
        priority: String?,
        attach_public_key: Boolean,
    ): Result<SimpleSendResponse> = runCatching {
        await_sending_keys()
        val attachments = if (attach_public_key) {
            with_public_key_attachment(base_attachments, public_key_export_for(sender_email))
        } else {
            base_attachments
        }
        require_classified_recipients(to + cc + bcc)
        val is_mixed = has_mixed_recipients(to + cc + bcc)
        if (is_mixed && !expiry_password.isNullOrEmpty()) throw MixedRecipientsPasswordException()
        val require_encryption = has_external_recipient(to + cc + bcc) && require_encryption_enabled()
        if (require_encryption) {
            if (expires_at != null || !expiry_password.isNullOrEmpty()) {
                throw EncryptionRequiredException(context.getString(R.string.send_requires_encryption))
            }
            require_outside_recipient_keys(to + cc + bcc, force_pgp, pgp_recipients)
        }
        val outside_recipients = ClientPgpCopies.outside_recipients(to + cc + bcc, ::is_internal_recipient)
        val listed_pgp_recipients = outside_recipients
            .filter { RecipientEncryptionRules.is_listed(it, pgp_recipients) }
            .map { RecipientEncryptionRules.normalize(it) }
            .distinct()
        suspend fun sealed_sent_envelope(
            client_copies: Map<String, String>?,
            internal_copy_is_encrypted: Boolean,
            listed_files: org.json.JSONArray?,
        ): Pair<String, String> {
            val evidence = SentEncryptionEvidenceRules.build(
                all_recipients = to + cc + bcc,
                outside_recipients = outside_recipients,
                client_copies = client_copies,
                internal_copy_is_encrypted = internal_copy_is_encrypted,
            )
            val envelope = SentEncryptionEvidenceRules.with_evidence(
                build_envelope_json(
                    subject = subject,
                    body_html = body_html,
                    from_email = sender_email.orEmpty(),
                    from_name = sender_display_name.orEmpty(),
                    to = to,
                    cc = cc,
                    bcc = bcc,
                    raw_headers = MailPriorityRules.headers(MailPriorityRules.from_wire(priority)),
                    listed_files = listed_files,
                ),
                evidence,
            )
            org.astermail.android.mail.ratchet.require_queued_send_owner(null) { session_key_store.get_user_id() }
            return encrypt_sent_envelope(envelope)
        }
        val recipient_body_html = with_cid_image_references(body_html, with_valid_content_ids(attachments))

        val sent_folder_token = resolve_sent_folder_token()

        val all_external = (to + cc + bcc).any { !is_internal_recipient(it) }

        if (sent_folder_token.isNullOrBlank()) {
            throw IllegalStateException(context.getString(R.string.send_sent_folder_unavailable))
        }

        if (is_mixed) {
            val from_addr = sender_email ?: session_key_store.get_user_email() ?: ""
            if (from_addr.isBlank() || !ensure_ratchet_keys_ready()) {
                throw IllegalStateException(context.getString(R.string.e2e_keys_not_ready))
            }
            val hidden_bcc = hidden_internal_bcc(to, cc, bcc)
            val shared_internal = shared_targets(to, cc, bcc).filter { is_internal_recipient(it) }
            val attachment_plan = plan_outbound_attachments(attachments)
            val wrapped = build_subject_bundle_text(
                subject,
                recipient_body_html,
                build_sealed_details(
                    from_name = sealed_sender_name(sender_display_name, sender_alias_hash, null),
                    to = to,
                    cc = cc,
                ),
                attachment_plan?.manifest,
            )
            val known_recipients = if (attachments.isEmpty()) {
                emptySet()
            } else {
                known_contacts_before_send(shared_internal + hidden_bcc, from_addr)
            }
            val sealed = seal_with_private_bcc(
                from_addr,
                shared_internal,
                hidden_bcc,
                wrapped,
                allow_non_post_quantum,
            )
            val client_copies = build_client_pgp_copies(
                subject = subject,
                body_html = recipient_body_html,
                from = from_addr,
                to = to,
                cc = cc,
                bcc = bcc,
                attachments = attachments,
                expires_at = expires_at,
                expiry_password = null,
                force_pgp = force_pgp,
                pgp_recipients = listed_pgp_recipients,
                require_encryption = require_encryption,
                ack_scope = ack_scope,
                used_acknowledgments = used_acknowledgments,
                sign_copy = copy_may_carry_signature(from_addr, session_key_store.get_user_email()),
            )
            val (encrypted_envelope, envelope_nonce) = sealed_sent_envelope(
                client_copies,
                internal_copy_is_encrypted = true,
                listed_files = attachment_plan?.manifest,
            )
            val mixed_attachments = if (attachments.isNotEmpty()) {
                build_mixed_attachments(
                    shared_internal + hidden_bcc,
                    attachments,
                    from_addr,
                    sealing_recipients = shared_internal.takeIf { client_copies != null },
                    attachment_plan = attachment_plan,
                    known_recipients = known_recipients,
                )
            } else {
                emptyList()
            }
            val signed_payload = if (client_copies != null) {
                null
            } else {
                build_signed_mime(
                    subject = subject,
                    body_html = recipient_body_html,
                    from = from_addr,
                    to = to,
                    cc = cc,
                    bcc = bcc,
                    attachments = attachments,
                    expiry_password = null,
                )
            }
            org.astermail.android.mail.ratchet.require_queued_send_owner(null) { session_key_store.get_user_id() }
            val queued = send_api.queue_email(
                QueueEmailRequest(
                    to = to,
                    cc = cc,
                    bcc = bcc,
                    subject = if (client_copies != null) "" else subject,
                    body = if (client_copies != null) ClientPgpCopies.PLACEHOLDER_BODY else recipient_body_html,
                    delay_seconds = MIXED_SEND_QUEUE_DELAY_SECONDS,
                    is_e2e_encrypted = false,
                    internal_encrypted_body = sealed.first,
                    recipient_bodies = sealed.second.takeIf { it.isNotEmpty() },
                    hosted_recipients = hosted_recipients_of(to + cc + bcc).takeIf { it.isNotEmpty() },
                    encrypted_envelope = encrypted_envelope,
                    envelope_nonce = envelope_nonce,
                    folder_token = sent_folder_token,
                    thread_token = ensure_external_thread_token(thread_token),
                    sender_email = sender_email,
                    sender_alias_hash = sender_alias_hash,
                    sender_display_name = sender_display_name,
                    expires_at = expires_at,
                    attachments = mixed_attachments,
                    signed_mime = signed_payload?.mime_base64,
                    signed_mime_signature = signed_payload?.signature,
                    signed_mime_micalg = signed_payload?.micalg,
                    client_send_id = client_send_id,
                    external_pgp_bodies = client_copies,
                    primary_only_signing = true,
                    force_pgp = force_pgp,
                    pgp_recipients = listed_pgp_recipients.takeIf { it.isNotEmpty() },
                    priority = priority,
                ),
            )
            val mail_item_id = await_queued_send(queued.queue_id, client_send_id)
            return@runCatching SimpleSendResponse(success = true, message = "", mail_item_id = mail_item_id)
        }

        if (all_external) {
            if (!expiry_password.isNullOrEmpty() && !is_strong_message_password(expiry_password)) {
                throw WeakMessagePasswordException(context.getString(R.string.message_password_too_weak))
            }
            val ephemeral_key = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
            val base_nonce = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }

            fun derive_nonce(base: ByteArray, xor_byte: Byte): ByteArray {
                val n = base.copyOf()
                n[11] = (n[11].toInt() xor xor_byte.toInt()).toByte()
                return n
            }

            fun encrypt_field(plaintext: String, nonce: ByteArray): String =
                android.util.Base64.encodeToString(
                    AesGcm.encrypt(ephemeral_key, nonce, plaintext.toByteArray(Charsets.UTF_8)),
                    android.util.Base64.NO_WRAP,
                )

            val recipients_json = org.json.JSONObject().apply {
                put("to", org.json.JSONArray(to))
                if (cc.isNotEmpty()) put("cc", org.json.JSONArray(cc))
                if (bcc.isNotEmpty()) put("bcc", org.json.JSONArray(bcc))
            }.toString()

            val from_addr = sender_email ?: session_key_store.get_user_email().orEmpty()
            val client_copies = build_client_pgp_copies(
                subject = subject,
                body_html = recipient_body_html,
                from = from_addr,
                to = to,
                cc = cc,
                bcc = bcc,
                attachments = attachments,
                expires_at = expires_at,
                expiry_password = expiry_password,
                force_pgp = force_pgp,
                pgp_recipients = listed_pgp_recipients,
                require_encryption = require_encryption,
                ack_scope = ack_scope,
                used_acknowledgments = used_acknowledgments,
                sign_copy = copy_may_carry_signature(from_addr, session_key_store.get_user_email()),
            )
            val sent_copy_plan = if (client_copies != null) plan_sent_copy_files(attachments, client_send_id) else null
            val (encrypted_envelope, envelope_nonce) = sealed_sent_envelope(
                client_copies,
                internal_copy_is_encrypted = true,
                listed_files = sent_copy_plan?.manifest,
            )
            val secure_message = if (uses_password_sealed_message(expiry_password)) {
                withContext(Dispatchers.Default) {
                    build_secure_message_payload(
                        password = expiry_password.orEmpty(),
                        subject = subject,
                        body_html = recipient_body_html,
                        attachments = attachments,
                    )
                }
            } else {
                null
            }
            val encrypted_recipients = encrypt_field(recipients_json, derive_nonce(base_nonce, 0x01))
            val encrypted_subject = encrypt_field(
                when {
                    secure_message != null -> SECURE_MESSAGE_PLACEHOLDER
                    client_copies != null -> ""
                    else -> subject
                },
                derive_nonce(base_nonce, 0x02),
            )
            val encrypted_body = encrypt_field(
                when {
                    secure_message != null -> SECURE_MESSAGE_PLACEHOLDER
                    client_copies != null -> ClientPgpCopies.PLACEHOLDER_BODY
                    else -> recipient_body_html
                },
                derive_nonce(base_nonce, 0x03),
            )
            val ephemeral_key_b64 = android.util.Base64.encodeToString(ephemeral_key, android.util.Base64.NO_WRAP)
            ephemeral_key.fill(0)
            val signed_payload = if (client_copies != null || secure_message != null) {
                null
            } else {
                build_signed_mime(
                    subject = subject,
                    body_html = recipient_body_html,
                    from = from_addr,
                    to = to,
                    cc = cc,
                    bcc = bcc,
                    attachments = attachments,
                    expiry_password = expiry_password,
                )
            }
            org.astermail.android.mail.ratchet.require_queued_send_owner(null) { session_key_store.get_user_id() }
            val result = send_api.send_external(
                ExternalSendRequest(
                    client_send_id = client_send_id,
                    encrypted_recipients = encrypted_recipients,
                    encrypted_subject = encrypted_subject,
                    encrypted_body = encrypted_body,
                    ephemeral_key = ephemeral_key_b64,
                    nonce = android.util.Base64.encodeToString(base_nonce, android.util.Base64.NO_WRAP),
                    encrypted_envelope = encrypted_envelope,
                    envelope_nonce = envelope_nonce,
                    folder_token = sent_folder_token,
                    thread_token = ensure_external_thread_token(thread_token),
                    sender_email = sender_email,
                    sender_display_name = sender_display_name,
                    expires_at = expires_at,
                    expiry_password = null,
                    acknowledge_server_readable = true,
                    attachments = if (client_copies != null || secure_message != null) emptyList() else attachments,
                    sender_alias_hash = sender_alias_hash,
                    suppress_branding = suppress_branding,
                    signed_mime = signed_payload?.mime_base64,
                    signed_mime_signature = signed_payload?.signature,
                    signed_mime_micalg = signed_payload?.micalg,
                    external_pgp_bodies = client_copies,
                    primary_only_signing = true,
                    force_pgp = force_pgp.takeIf { expiry_password.isNullOrEmpty() },
                    pgp_recipients = listed_pgp_recipients.takeIf {
                        it.isNotEmpty() && expiry_password.isNullOrEmpty()
                    },
                    secure_message = secure_message,
                    priority = priority,
                ),
            )
            val sent_item_id = result.mail_item_id
            if (result.success && !sent_item_id.isNullOrBlank() && attachments.isNotEmpty()) {
                link_sender_attachments(sent_item_id, attachments, sent_copy_plan)
            }
            sent_copy_plan?.wipe()
            SimpleSendResponse(
                success = result.success,
                message = result.message,
                mail_item_id = result.mail_item_id,
            )
        } else {
            val from_addr = sender_email ?: session_key_store.get_user_email() ?: ""
            val internal_recipients = (to + cc + bcc).filter { is_internal_recipient(it) }
            val hidden_bcc = hidden_internal_bcc(to, cc, bcc)
            val shared_internal = shared_targets(to, cc, bcc).filter { is_internal_recipient(it) }

            var recipient_bodies: Map<String, String>? = null
            var attachment_plan: SealedAttachmentPlan? = null
            var known_recipients = emptySet<String>()
            val ratchet_body = if (internal_recipients.isNotEmpty()) {
                if (from_addr.isBlank() || !ensure_ratchet_keys_ready()) {
                    throw IllegalStateException(context.getString(R.string.e2e_keys_not_ready))
                }
                attachment_plan = plan_outbound_attachments(attachments)
                val wrapped = build_subject_bundle_text(
                    subject,
                    recipient_body_html,
                    build_sealed_details(
                        from_name = sealed_sender_name(sender_display_name, sender_alias_hash, null),
                        to = to,
                        cc = cc,
                    ),
                    attachment_plan?.manifest,
                )
                if (attachments.isNotEmpty()) {
                    known_recipients = known_contacts_before_send(shared_internal + hidden_bcc, from_addr)
                }
                val sealed = seal_with_private_bcc(
                    from_addr,
                    shared_internal,
                    hidden_bcc,
                    wrapped,
                    allow_non_post_quantum,
                )
                recipient_bodies = sealed.second.takeIf { it.isNotEmpty() }
                sealed.first
            } else null

            val final_body = ratchet_body ?: recipient_body_html
            val final_subject = if (ratchet_body != null) "" else subject
            val (encrypted_envelope, envelope_nonce) = sealed_sent_envelope(
                client_copies = null,
                internal_copy_is_encrypted = ratchet_body != null,
                listed_files = attachment_plan?.manifest,
            )

            val internal_attachments = if (attachments.isNotEmpty()) {
                build_internal_attachments(
                    shared_targets(to, cc, bcc),
                    attachments,
                    from_addr,
                    hidden_bcc,
                    attachment_plan,
                    known_recipients,
                )
            } else {
                emptyList()
            }

            send_api.send_simple(
                SimpleSendRequest(
                    client_send_id = client_send_id,
                    to = to,
                    cc = cc,
                    bcc = bcc,
                    subject = final_subject,
                    body = final_body,
                    attachments = internal_attachments,
                    is_e2e_encrypted = ratchet_body != null,
                    encrypted_envelope = encrypted_envelope,
                    envelope_nonce = envelope_nonce,
                    folder_token = sent_folder_token,
                    sender_email = sender_email,
                    sender_display_name = sender_display_name,
                    thread_token = thread_token,
                    expires_at = expires_at,
                    sender_alias_hash = sender_alias_hash,
                    suppress_branding = suppress_branding,
                    recipient_bodies = recipient_bodies,
                    hosted_recipients = hosted_recipients_of(to + cc + bcc)
                        .takeIf { ratchet_body != null && it.isNotEmpty() },
                    priority = priority,
                ),
            )
        }
    }

    private suspend fun seal_internal_envelope(
        from_addr: String,
        recipients: List<String>,
        wrapped: String,
        allow_non_post_quantum: Boolean,
    ): String {
        val encrypted = try {
            run {
                org.astermail.android.mail.ratchet.seal_internal_body(
                    recipients = recipients,
                    allow_non_post_quantum = allow_non_post_quantum,
                    seal_ratchet = { without_one_time ->
                        ratchet_encryptor.encrypt_envelope(
                            from_addr,
                            recipients,
                            wrapped,
                            allow_non_post_quantum,
                            without_one_time,
                        )
                    },
                    seal_pgp = { seal_internal_body_with_pgp(from_addr, recipients, wrapped) },
                    warn = { message -> android.util.Log.w("AsterRatchet", message) },
                    is_known_recipient = { recipient -> ratchet_encryptor.refuses_account_key(from_addr, recipient) },
                    current_identities = {
                        ratchet_encryptor.check_post_quantum_coverage(from_addr, recipients).identities
                    },
                    refuses_classical = { recipient ->
                        ratchet_encryptor.refuses_classical_fallback(from_addr, recipient)
                    },
                )
            }
        } catch (t: org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException) {
            throw t
        } catch (t: org.astermail.android.mail.ratchet.HandshakeFloorRefusedException) {
            throw E2eEncryptionException(context.getString(R.string.e2e_handshake_floor_refused), t)
        } catch (t: org.astermail.android.mail.ratchet.PostQuantumUnavailableException) {
            throw not_on_aster_failure(t, recipients, from_addr) ?: t
        } catch (t: org.astermail.android.mail.ratchet.RecipientComparisonRequiredException) {
            throw comparison_required(t)
        } catch (t: org.astermail.android.mail.ratchet.AccountKeyReviewException) {
            throw key_review_required(t)
        } catch (t: org.astermail.android.mail.ratchet.RatchetIdentityPinException) {
            throw IllegalStateException(context.getString(R.string.e2e_identity_changed_blocked), t)
        } catch (t: org.astermail.android.mail.ratchet.RecipientPublicKeyMissingException) {
            throw not_on_aster_failure(t, recipients, from_addr)
                ?: E2eEncryptionException(context.getString(R.string.e2e_recipient_key_missing), t)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            throw not_on_aster_failure(t, recipients, from_addr)
                ?: E2eEncryptionException(context.getString(R.string.e2e_encryption_failed), t)
        }
        return encrypted ?: throw E2eEncryptionException(context.getString(R.string.e2e_encryption_failed))
    }

    private suspend fun seal_internal_body_with_pgp(
        from_addr: String,
        recipients: List<String>,
        wrapped: String,
    ): String {
        val identity_key = session_key_store.get_identity_key()
            ?.takeIf { it.contains("-----BEGIN PGP") }
            ?: throw org.astermail.android.mail.ratchet.PgpFallbackSealException("sender signing key unavailable")
        val own_key = own_public_key()
        return org.astermail.android.mail.ratchet.seal_pgp_for_recipients(
            recipients = recipients,
            own_public_key = own_key,
            fetch_public_key = { recipient -> pgp_fallback_recipient_key(recipient, from_addr, own_key) },
            is_owner_key_trusted = { recipient, key -> ratchet_encryptor.owner_key_matches_pin(recipient, key) },
            require_compared = { recipient ->
                if (!is_own_address(recipient, from_addr)) {
                    ratchet_encryptor.require_compared(recipient, account_key_only = true)
                }
            },
            require_usable_key = { recipient, key ->
                val pins = identity_pins_provider?.get()
                if (pins != null && !is_own_address(recipient, from_addr)) {
                    org.astermail.android.mail.ratchet.require_usable_account_key(
                        pins,
                        recipient,
                        org.astermail.android.mail.ratchet.PrekeyBindingVerifier.owner_fingerprint(key),
                    )
                }
            },
            can_encrypt_to = { key -> PgpEncryptor.can_encrypt_to(key) },
            encrypt_and_sign = { keys ->
                val passphrase = session_key_store.get_passphrase()
                    ?: throw org.astermail.android.mail.ratchet.PgpFallbackSealException("passphrase unavailable")
                var chars: CharArray? = null
                try {
                    val decoded = org.astermail.android.util.passphrase_chars(passphrase)
                    chars = decoded
                    PgpEncryptor.encrypt_and_sign(wrapped, keys, identity_key, decoded)
                } finally {
                    passphrase.fill(0)
                    chars?.fill(' ')
                }
            },
        )
    }

    private fun seal_own_copy_to_local_key(wrapped: String): String {
        val identity_key = session_key_store.get_identity_key()
            ?.takeIf { it.contains("-----BEGIN PGP") }
            ?: throw org.astermail.android.mail.ratchet.PgpFallbackSealException("sender signing key unavailable")
        return org.astermail.android.mail.ratchet.seal_to_own_key_only(
            own_public_key = own_public_key(),
            can_encrypt_to = { key -> PgpEncryptor.can_encrypt_to(key) },
            encrypt_and_sign = { keys ->
                val passphrase = session_key_store.get_passphrase()
                    ?: throw org.astermail.android.mail.ratchet.PgpFallbackSealException("passphrase unavailable")
                var chars: CharArray? = null
                try {
                    val decoded = org.astermail.android.util.passphrase_chars(passphrase)
                    chars = decoded
                    PgpEncryptor.encrypt_and_sign(wrapped, keys, identity_key, decoded)
                } finally {
                    passphrase.fill(0)
                    chars?.fill(' ')
                }
            },
        )
    }

    private suspend fun pgp_fallback_recipient_key(
        recipient: String,
        from_addr: String,
        own_key: String?,
    ): String? {
        val own = is_own_address(recipient, from_addr)
        if (own) return own_key?.takeIf { it.isNotBlank() }
        val lookup = recipient_lookup_address(recipient)
        val username = recipient_lookup_username(lookup)
        val server_key = if (username.isEmpty()) {
            null
        } else {
            try {
                keys_api.get_recipient_public_key(username, lookup).public_key
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiError) {
                if (e !is ApiError.NotFoundError && !own) throw e
                null
            }
        }
        return server_key?.takeIf { it.isNotBlank() } ?: if (own) own_key else null
    }

    private suspend fun seal_with_private_bcc(
        from_addr: String,
        shared_internal: List<String>,
        hidden_bcc: List<String>,
        wrapped: String,
        allow_non_post_quantum: Boolean,
    ): Pair<String, Map<String, String>> {
        val sealed = org.astermail.android.mail.ratchet.seal_with_self_policy(
            from_addr = from_addr,
            shared_internal = shared_internal,
            hidden_bcc = hidden_bcc,
            is_own_address = { is_own_address(it, from_addr) },
            seal_ratchet = { targets ->
                seal_internal_envelope(from_addr, targets, wrapped, allow_non_post_quantum)
            },
            seal_own_copy = { _ -> seal_own_copy_to_local_key(wrapped) },
        )
        return sealed.shared_body to sealed.recipient_bodies
    }

    private suspend fun <T> settling_sent_contacts(send: suspend () -> Result<T>): Result<T> =
        org.astermail.android.mail.ratchet.settling_account_keys(
            identity_pins_provider?.get(),
            session_key_store.get_user_id(),
            { it.isSuccess },
            send,
        )

    suspend fun send_reaction(
        target_message_id: String,
        message_group_id: String?,
        thread_token: String?,
        recipient: String,
        emoji: String,
        sender_email: String? = null,
        sender_alias_hash: String? = null,
        reply_subject: String? = null,
        in_reply_to: String? = null,
        allow_non_post_quantum: Boolean = false,
        post_quantum_consent: Map<String, String> = emptyMap(),
    ): Result<String?> = org.astermail.android.mail.ratchet.with_queued_send_owner(session_key_store.get_user_id()) {
        with_granted_post_quantum_consent(allow_non_post_quantum, post_quantum_consent) {
            settling_sent_contacts {
                send_reaction_sealed(
                    target_message_id, message_group_id, thread_token, recipient, emoji, sender_email,
                    sender_alias_hash, reply_subject, in_reply_to, allow_non_post_quantum,
                )
            }
        }
    }

    private suspend fun send_reaction_sealed(
        target_message_id: String,
        message_group_id: String?,
        thread_token: String?,
        recipient: String,
        emoji: String,
        sender_email: String?,
        sender_alias_hash: String?,
        reply_subject: String?,
        in_reply_to: String?,
        allow_non_post_quantum: Boolean,
    ): Result<String?> = runCatching {
        val target = recipient.trim()
        if (target.isEmpty() || !PinIdentity.trims_alike(recipient)) {
            throw IllegalStateException(context.getString(R.string.reaction_failed))
        }
        require_classified_recipients(listOf(target))
        val internal = is_internal_recipient(target)
        if (!internal && require_encryption_enabled()) {
            throw EncryptionRequiredException(context.getString(R.string.send_requires_encryption))
        }
        val from_addr = sender_email ?: session_key_store.get_user_email() ?: ""
        val payload = org.json.JSONObject().apply {
            put("aster_reaction", true)
            put("emoji", emoji)
        }.toString()
        val envelope = build_envelope_json(
            subject = "",
            body_html = payload,
            from_email = from_addr,
            from_name = "",
            to = listOf(target),
            cc = emptyList(),
        )
        val (encrypted_envelope, envelope_nonce) = encrypt_sent_envelope(envelope)

        val sent_folder_token = resolve_sent_folder_token()

        if (sent_folder_token.isNullOrBlank()) {
            throw IllegalStateException(context.getString(R.string.send_sent_folder_unavailable))
        }

        val resolved_group_id = message_group_id
            ?: if (internal) {
                runCatching { mail_api.get_message(target_message_id).message_group_id }.getOrNull()
            } else {
                null
            }

        val body = if (internal) {
            if (from_addr.isBlank() || !ensure_ratchet_keys_ready()) {
                throw IllegalStateException(context.getString(R.string.e2e_keys_not_ready))
            }
            seal_with_private_bcc(from_addr, listOf(target), emptyList(), payload, allow_non_post_quantum).first
        } else {
            payload
        }

        org.astermail.android.mail.ratchet.require_queued_send_owner(null) { session_key_store.get_user_id() }

        val response = send_api.react(
            org.astermail.android.api.send.ReactRequest(
                target_message_id = target_message_id,
                message_group_id = resolved_group_id,
                thread_token = thread_token,
                to = listOf(target),
                body = body,
                is_e2e_encrypted = internal,
                encrypted_envelope = encrypted_envelope,
                envelope_nonce = envelope_nonce,
                folder_token = sent_folder_token,
                sender_email = from_addr.ifBlank { null },
                sender_alias_hash = sender_alias_hash?.takeIf { it.isNotBlank() },
                reply_subject = if (internal) null else reply_subject?.takeIf { it.isNotBlank() }?.let(::clamp_subject),
                in_reply_to = if (internal) null else in_reply_to?.takeIf { it.isNotBlank() },
                hosted_recipients = hosted_recipients_of(listOf(target)).takeIf { it.isNotEmpty() },
            ),
        )
        if (!response.success) {
            throw IllegalStateException(
                response.message.ifBlank { context.getString(R.string.reaction_failed) },
            )
        }
        response.own_reaction_mail_item_id?.takeIf { it.isNotBlank() }
    }

    suspend fun remove_reaction(reaction_mail_item_id: String): Result<Unit> = runCatching {
        val response = send_api.unreact(
            org.astermail.android.api.send.UnreactRequest(reaction_mail_item_id = reaction_mail_item_id),
        )
        if (!response.success) {
            throw IllegalStateException(
                response.message.ifBlank { context.getString(R.string.reaction_remove_failed) },
            )
        }
    }

    suspend fun mark_reactions_seen(thread_token: String?, message_id: String): Result<Unit> = runCatching {
        val token = thread_token?.takeIf { it.isNotBlank() }
        send_api.mark_reactions_seen(
            org.astermail.android.api.send.ReactionsSeenRequest(
                thread_token = token,
                target_message_ids = if (token == null) listOf(message_id) else emptyList(),
            ),
        )
        Unit
    }

    suspend fun resolve_reaction(mail_item_id: String): DecryptedReaction? =
        withContext(Dispatchers.IO) {
            runCatching {
                val item = mail_api.get_message(mail_item_id)
                val envelope = try_decrypt_envelope(
                    item.encrypted_envelope,
                    item.envelope_nonce,
                    item.id,
                    received_at = item.created_at,
                ) ?: return@runCatching null
                val raw = listOf(envelope.body_text, envelope.body_html.orEmpty())
                    .map { it.trim() }
                    .firstOrNull { it.startsWith("{") } ?: return@runCatching null
                val json = org.json.JSONObject(raw)
                if (!json.optBoolean("aster_reaction")) return@runCatching null
                val emoji = json.optString("emoji")
                if (emoji.isBlank()) return@runCatching null
                DecryptedReaction(
                    reaction_mail_item_id = mail_item_id,
                    emoji = emoji,
                    reactor_email = opened_reaction_sender(
                        ratchet_verified = envelope.ratchet_verified,
                        from_email = envelope.from_email,
                        item_type = item.item_type,
                        own_email = session_key_store.get_user_email(),
                    ),
                )
            }.getOrNull()
        }

    internal fun known_contacts_before_send(recipients: List<String>, sender_email: String): Set<String> =
        identity_pins_provider?.get()?.let { pins ->
            recipients.filter {
                is_internal_recipient(it) && !is_own_address(it, sender_email) && pins.was_sent_to(it)
            }.toSet()
        }.orEmpty()

    internal suspend fun fetch_internal_public_keys(
        recipients: List<String>,
        sender_email: String? = null,
        known_recipients: Set<String> = emptySet(),
    ): List<String> {
        val keys = ArrayList<String>()
        val seen = HashSet<String>()
        for (recipient in recipients.filter { is_internal_recipient(it) }) {
            if (!seen.add(org.astermail.android.mail.ratchet.canonical_own_address_form(recipient).ifEmpty { normalize_own_address(recipient) })) continue
            val lookup = recipient_lookup_address(recipient)
            val username = recipient_lookup_username(lookup)
            if (username.isEmpty()) {
                throw E2eEncryptionException(context.getString(R.string.e2e_encryption_failed))
            }
            val own = is_own_address(recipient, sender_email)
            if (own) {
                val own_key = own_public_key()
                if (own_key.isNullOrBlank()) {
                    throw E2eEncryptionException(context.getString(R.string.e2e_encryption_failed))
                }
                keys.add(own_key)
                continue
            }
            var lookup_error: Throwable? = null
            val server_key = try {
                keys_api.get_recipient_public_key(username, lookup).public_key
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                lookup_error = t
                null
            }
            val key = server_key?.takeIf { it.isNotBlank() }
                ?: if (own) own_public_key() else null
            if (key.isNullOrBlank()) {
                throw E2eEncryptionException(context.getString(R.string.e2e_encryption_failed), lookup_error)
            }
            require_pinned_recipient_key(recipient, key, recipient in known_recipients)
            require_usable_file_key(recipient, key)
            keys.add(key)
        }
        return keys
    }

    private suspend fun require_usable_file_key(recipient: String, served_key: String) {
        val pins = identity_pins_provider?.get() ?: return
        val served = org.astermail.android.mail.ratchet.PrekeyBindingVerifier.owner_fingerprint(served_key).orEmpty()
        when (pins.file_key_standing(recipient, served)) {
            org.astermail.android.mail.ratchet.AccountKeyStanding.UNPROVEN ->
                throw key_review_required(
                    org.astermail.android.mail.ratchet.AccountKeyReviewException(
                        recipient,
                        served,
                        pins.file_review_kind(recipient, served),
                    ),
                )
            org.astermail.android.mail.ratchet.AccountKeyStanding.APPROVED ->
                org.astermail.android.mail.ratchet.note_account_key_use(recipient, served)
            org.astermail.android.mail.ratchet.AccountKeyStanding.FIRST_CONTACT ->
                runCatching { pins.save_first_file_key(recipient, served) }.onFailure {
                    if (it is CancellationException) throw it
                    throw E2eEncryptionException(context.getString(R.string.e2e_encryption_failed), it)
                }
            else -> Unit
        }
    }

    private fun key_review_required(
        cause: org.astermail.android.mail.ratchet.AccountKeyReviewException,
    ) = IllegalStateException(
        context.getString(
            org.astermail.android.ui.mail.key_review_message(cause.kind),
            cause.recipient.orEmpty(),
        ),
        cause,
    )

    private suspend fun require_pinned_recipient_key(recipient: String, served_key: String, known_contact: Boolean) {
        val pins = identity_pins_provider?.get() ?: return
        val served = org.astermail.android.mail.ratchet.PrekeyBindingVerifier.owner_fingerprint(served_key)
        val verdict = try {
            org.astermail.android.mail.ratchet.attachment_key_verdict(pins, recipient, served, known_contact)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            throw E2eEncryptionException(context.getString(R.string.e2e_encryption_failed), t)
        }
        when (verdict) {
            org.astermail.android.mail.ratchet.AttachmentKeyVerdict.ALLOWED -> Unit
            org.astermail.android.mail.ratchet.AttachmentKeyVerdict.COMPARISON_REQUIRED -> throw comparison_required(
                org.astermail.android.mail.ratchet.RecipientComparisonRequiredException(recipient),
            )
            org.astermail.android.mail.ratchet.AttachmentKeyVerdict.UNCONFIRMED ->
                throw unconfirmed_attachment_key(recipient)
            org.astermail.android.mail.ratchet.AttachmentKeyVerdict.CHANGED -> {
                if (served != null) {
                    runCatching { pins.flag_owner_key_change(recipient, served, System.currentTimeMillis()) }
                }
                throw untrusted_attachment_key(recipient)
            }
        }
    }

    private fun comparison_required(
        cause: org.astermail.android.mail.ratchet.RecipientComparisonRequiredException,
    ) = IllegalStateException(
        context.getString(R.string.outbox_failed_reason_compare, cause.recipient.orEmpty()),
        cause,
    )

    private fun untrusted_attachment_key(recipient: String) = IllegalStateException(
        context.getString(R.string.e2e_identity_changed_blocked),
        org.astermail.android.mail.ratchet.RecipientKeyUntrustedException(recipient, "recipient key is not trusted"),
    )

    private fun unconfirmed_attachment_key(recipient: String) = IllegalStateException(
        context.getString(R.string.outbox_failed_reason_key_unconfirmed, recipient),
        org.astermail.android.mail.ratchet.RecipientKeyUnconfirmedException(recipient),
    )

    private fun decode_attachment_data(data: String): ByteArray =
        android.util.Base64.decode(data, android.util.Base64.DEFAULT)

    internal fun plan_outbound_attachments(attachments: List<ExternalAttachmentPayload>): SealedAttachmentPlan? =
        plan_sealed_attachments(attachments, ::decode_attachment_data)

    private fun plan_sent_copy_files(
        attachments: List<ExternalAttachmentPayload>,
        client_send_id: String?,
    ): SealedAttachmentPlan? {
        if (attachments.isEmpty()) return null
        val seed = client_send_id?.let { outbox_file_cipher.sent_file_seed(it) }
        return try {
            plan_sealed_attachments(attachments, ::decode_attachment_data, sent_file_seed = seed)
        } finally {
            seed?.fill(0)
        }
    }

    internal suspend fun build_internal_attachments(
        recipients: List<String>,
        attachments: List<ExternalAttachmentPayload>,
        sender_email: String? = null,
        hidden_bcc: List<String> = emptyList(),
        attachment_plan: SealedAttachmentPlan? = null,
        known_recipients: Set<String> = emptySet(),
    ): List<SendAttachmentPayload> = try {
        build_internal_attachment_payloads(recipients, attachments, sender_email, hidden_bcc, attachment_plan, known_recipients)
    } finally {
        attachment_plan?.wipe()
    }

    private suspend fun build_internal_attachment_payloads(
        recipients: List<String>,
        attachments: List<ExternalAttachmentPayload>,
        sender_email: String?,
        hidden_bcc: List<String>,
        attachment_plan: SealedAttachmentPlan?,
        known_recipients: Set<String>,
    ): List<SendAttachmentPayload> {
        val shared_keys = fetch_internal_public_keys(recipients, sender_email, known_recipients)
        val recipient_keys = if (shared_keys.isEmpty() && hidden_bcc.isNotEmpty()) {
            listOfNotNull(own_public_key()?.takeIf { it.isNotBlank() })
        } else {
            shared_keys
        }
        val has_internal_recipients = (recipients + hidden_bcc).any { is_internal_recipient(it) }
        if (has_internal_recipients && recipient_keys.isEmpty()) {
            throw E2eEncryptionException(context.getString(R.string.e2e_encryption_failed))
        }
        val private_keys = hidden_bcc.associateWith { recipient ->
            fetch_internal_public_keys(listOf(recipient), sender_email, known_recipients).ifEmpty {
                throw E2eEncryptionException(context.getString(R.string.e2e_encryption_failed))
            }
        }
        val own_seal = if (attachments.isEmpty()) null else own_seal_inputs()
        try {
            return build_attachment_payloads(attachments, recipient_keys, own_seal, private_keys, attachment_plan)
        } finally {
            own_seal?.second?.fill(' ')
        }
    }

    internal suspend fun build_mixed_attachments(
        internal_recipients: List<String>,
        attachments: List<ExternalAttachmentPayload>,
        sender_email: String,
        sealing_recipients: List<String>? = null,
        attachment_plan: SealedAttachmentPlan? = null,
        known_recipients: Set<String> = emptySet(),
    ): List<SendAttachmentPayload> = try {
        build_mixed_attachment_payloads(internal_recipients, attachments, sender_email, sealing_recipients, attachment_plan, known_recipients)
    } finally {
        attachment_plan?.wipe()
    }

    private suspend fun build_mixed_attachment_payloads(
        internal_recipients: List<String>,
        attachments: List<ExternalAttachmentPayload>,
        sender_email: String,
        sealing_recipients: List<String>?,
        attachment_plan: SealedAttachmentPlan?,
        known_recipients: Set<String>,
    ): List<SendAttachmentPayload> {
        val seen = HashSet<String>()
        val unique = internal_recipients.filter { seen.add(org.astermail.android.mail.ratchet.canonical_own_address_form(it).ifEmpty { normalize_own_address(it) }) }
        if (unique.isEmpty()) {
            throw E2eEncryptionException(context.getString(R.string.e2e_encryption_failed))
        }
        val private_keys = unique.associateWith { recipient ->
            fetch_internal_public_keys(listOf(recipient), sender_email, known_recipients).ifEmpty {
                throw E2eEncryptionException(context.getString(R.string.e2e_encryption_failed))
            }
        }
        val sealing_keys = sealing_recipients?.let { recipients ->
            val sealing = recipients.map(::normalize_own_address).toSet()
            private_keys.filterKeys { normalize_own_address(it) in sealing }.values.flatten()
                .ifEmpty { listOfNotNull(own_public_key()) }
                .ifEmpty { throw E2eEncryptionException(context.getString(R.string.e2e_encryption_failed)) }
        } ?: emptyList()
        val own_seal = own_seal_inputs()
        try {
            return build_attachment_payloads(attachments, sealing_keys, own_seal, private_keys, attachment_plan)
        } finally {
            own_seal?.second?.fill(' ')
        }
    }

    private suspend fun build_attachment_payloads(
        attachments: List<ExternalAttachmentPayload>,
        recipient_keys: List<String>,
        own_seal: Pair<String, CharArray>?,
        private_keys: Map<String, List<String>> = emptyMap(),
        attachment_plan: SealedAttachmentPlan? = null,
    ): List<SendAttachmentPayload> {
        if (attachment_plan != null && attachment_plan.session_keys.size != attachments.size) {
            throw E2eEncryptionException(context.getString(R.string.e2e_encryption_failed))
        }
        return attachments.mapIndexed { index, att ->
            try {
                val raw = decode_attachment_data(att.data)
                val session_key = attachment_plan?.key_for(index)
                    ?: ByteArray(32).also { SecureRandom().nextBytes(it) }
                val data_nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
                val encrypted_data = seal_attachment_data(raw, session_key, data_nonce, index)

                val meta_json = org.json.JSONObject().apply {
                    put("filename", att.filename)
                    put("content_type", att.content_type)
                    put(
                        "session_key",
                        android.util.Base64.encodeToString(session_key, android.util.Base64.NO_WRAP),
                    )
                    att.content_id?.let {
                        put("content_id", it)
                        put("is_inline", true)
                    }
                }.toString()
                session_key.fill(0)

                val sealed_meta = if (recipient_keys.isNotEmpty()) {
                    PgpEncryptor.encrypt_to_keys(meta_json, recipient_keys)
                        ?: throw E2eEncryptionException(
                            context.getString(R.string.e2e_encryption_failed),
                        )
                } else {
                    meta_json
                }

                val recipient_metas = private_keys.mapValues { (_, keys) ->
                    val sealed = PgpEncryptor.encrypt_to_keys(meta_json, keys)
                        ?: throw E2eEncryptionException(
                            context.getString(R.string.e2e_encryption_failed),
                        )
                    android.util.Base64.encodeToString(
                        sealed.toByteArray(Charsets.UTF_8),
                        android.util.Base64.NO_WRAP,
                    )
                }

                val (sender_encrypted_meta, sender_meta_nonce) = own_seal?.let { (key, chars) ->
                    withContext(Dispatchers.Default) {
                        org.astermail.android.crypto.SentCopySeal.seal(meta_json, key, chars)
                    }
                } ?: encrypt_envelope(meta_json)

                SendAttachmentPayload(
                    encrypted_data = android.util.Base64.encodeToString(
                        encrypted_data,
                        android.util.Base64.NO_WRAP,
                    ),
                    data_nonce = android.util.Base64.encodeToString(
                        data_nonce,
                        android.util.Base64.NO_WRAP,
                    ),
                    sender_encrypted_meta = sender_encrypted_meta,
                    sender_meta_nonce = server_meta_nonce(sender_meta_nonce),
                    recipient_encrypted_meta = android.util.Base64.encodeToString(
                        sealed_meta.toByteArray(Charsets.UTF_8),
                        android.util.Base64.NO_WRAP,
                    ),
                    recipient_metas = recipient_metas.takeIf { it.isNotEmpty() },
                    size_bytes = att.size_bytes,
                )
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                throw AttachmentPrepareException(
                    context.getString(R.string.attachment_prepare_failed, att.filename),
                    t,
                )
            }
        }
    }

    internal suspend fun link_sender_attachments(
        mail_item_id: String,
        attachments: List<ExternalAttachmentPayload>,
        plan: SealedAttachmentPlan? = null,
    ) {
        var failed = 0
        attachments.forEachIndexed { index, att ->
            val outcome = runCatching {
                val raw = android.util.Base64.decode(att.data, android.util.Base64.DEFAULT)
                val session_key = plan?.key_for(index) ?: ByteArray(32).also { SecureRandom().nextBytes(it) }
                val data_nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
                val encrypted_data = seal_attachment_data(raw, session_key, data_nonce, index)

                val meta_json = org.json.JSONObject().apply {
                    put("filename", att.filename)
                    put("content_type", att.content_type)
                    put(
                        "session_key",
                        android.util.Base64.encodeToString(session_key, android.util.Base64.NO_WRAP),
                    )
                    att.content_id?.let {
                        put("content_id", it)
                        put("is_inline", true)
                    }
                }.toString()
                session_key.fill(0)

                val (encrypted_meta, meta_nonce) = encrypt_envelope(meta_json)

                val body = CreateAttachmentRequestBody(
                    encrypted_data = android.util.Base64.encodeToString(
                        encrypted_data,
                        android.util.Base64.NO_WRAP,
                    ),
                    data_nonce = android.util.Base64.encodeToString(
                        data_nonce,
                        android.util.Base64.NO_WRAP,
                    ),
                    encrypted_meta = encrypted_meta,
                    meta_nonce = server_meta_nonce(meta_nonce),
                    seq_num = index,
                )
                create_attachment_with_retry(mail_item_id, body)
            }
            outcome.exceptionOrNull()?.let { err ->
                if (err is CancellationException) throw err
                failed += 1
                if (BuildConfig.DEBUG) {
                    android.util.Log.w("MailRepository", "sent copy attachment ${att.filename} not stored", err)
                }
            }
        }
        if (failed > 0) {
            _send_result_events.tryEmit(Result.failure(SentCopyAttachmentException(failed)))
        }
    }

    private suspend fun create_attachment_with_retry(
        mail_item_id: String,
        body: CreateAttachmentRequestBody,
    ) {
        var attempt = 0
        while (true) {
            val outcome = runCatching { mail_api.create_attachment(mail_item_id, body) }
            val error = outcome.exceptionOrNull() ?: return
            if (error is CancellationException) throw error
            attempt += 1
            if (attempt >= SENT_COPY_ATTACHMENT_MAX_ATTEMPTS || !is_retryable_upload_error(error)) {
                throw error
            }
            kotlinx.coroutines.delay(SENT_COPY_ATTACHMENT_RETRY_DELAY_MS * attempt)
        }
    }

    private fun is_retryable_upload_error(error: Throwable): Boolean {
        var cause: Throwable? = error
        while (cause != null) {
            if (cause is java.io.IOException) return true
            cause = cause.cause
        }
        return false
    }

    suspend fun save_draft(
        subject: String,
        body_html: String,
        sender_email: String? = null,
        to: List<String> = emptyList(),
        cc: List<String> = emptyList(),
        bcc: List<String> = emptyList(),
        existing_draft_id: String? = null,
        draft_type: String = "new",
        reply_to_id: String? = null,
        thread_token: String? = null,
        session_id: String? = null,
        on_id_assigned: ((String) -> Unit)? = null,
        attachments: List<ExternalAttachmentPayload> = emptyList(),
        queue_offline: Boolean = false,
        send_owner: String? = null,
        strict_version: Boolean = false,
        hold_if_refused: Boolean = true,
        on_attachments_left_out: (() -> Unit)? = null,
        send_options: DraftSendOptions = DraftSendOptions(),
    ): Result<String> = runCatching {
        if (!send_owner_holds(send_owner)) throw org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException(null)
        fun envelope_for(list: List<ExternalAttachmentPayload>): String = build_envelope_json(
            subject = subject,
            body_html = body_html,
            from_email = sender_email.orEmpty(),
            from_name = "",
            to = to,
            cc = cc,
            bcc = bcc,
            attachments = list,
            send_options = send_options,
        )
        val (sealed_with_attachments, sealed_envelope, content_hash) = withContext(Dispatchers.Default) {
            val with_attachments_sealed = if (attachments.isNotEmpty() && draft_attachments_may_fit(attachments)) {
                try {
                    val with_attachments = envelope_for(attachments)
                    if (draft_envelope_fits(with_attachments)) encrypt_draft_envelope(with_attachments) else null
                } catch (oom: OutOfMemoryError) {
                    null
                }
            } else {
                null
            }
            val sealed = with_attachments_sealed ?: encrypt_draft_envelope(envelope_for(emptyList()))
            Triple(with_attachments_sealed, sealed, content_hash_of(sealed.first))
        }
        if (attachments.isNotEmpty() && sealed_with_attachments == null) on_attachments_left_out?.invoke()
        val stored_attachment_count = if (sealed_with_attachments != null) attachments.size else 0
        val (encrypted_envelope, envelope_nonce) = sealed_envelope

        draft_save_mutex.withLock {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                if (session_id != null && session_id in closed_draft_sessions) {
                    throw DraftSessionClosedException()
                }
                if (!send_owner_holds(send_owner)) throw org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException(null)
                val requested_id = session_id?.let { draft_session_ids[it] }
                    ?: existing_draft_id?.takeIf { it.isNotBlank() }
                val local_key = requested_id?.takeIf { is_local_draft_id(it) }
                val target_id = if (local_key != null) {
                    local_draft_server_id(local_key)
                } else {
                    requested_id?.let { moved_draft_id(it) }
                }
                val queue = pending_action_queue
                val account = send_owner?.trim()?.takeIf { it.isNotBlank() }
                    ?: current_account_id()?.takeIf { it.isNotBlank() }

                suspend fun keep_on_device(): String? {
                    if (!queue_offline || queue == null || account == null) return null
                    if (encrypted_envelope.length > PENDING_DRAFT_MAX_CHARS) return null
                    val key = local_key ?: target_id ?: (LOCAL_DRAFT_PREFIX + java.util.UUID.randomUUID())
                    queue.replace_draft(
                        account,
                        key,
                        PendingActionPayload(
                            ids = listOfNotNull(target_id),
                            key = key,
                            content = encrypted_envelope,
                            nonce = envelope_nonce,
                            hash = content_hash,
                            reply_to = reply_to_id?.takeIf { is_uuid(it) },
                            token = thread_token?.takeIf { it.isNotBlank() },
                            value = draft_type,
                            count = stored_attachment_count,
                        ),
                    )
                    session_id?.let { draft_session_ids[it] = key }
                    on_id_assigned?.invoke(key)
                    return key
                }

                if (queue_offline && queue != null && !queue.is_network_available()) {
                    keep_on_device()?.let { return@withContext it }
                }
                val written = try {
                    write_draft_remote(
                        target_id = target_id,
                        encrypted_content = encrypted_envelope,
                        content_nonce = envelope_nonce,
                        content_hash = content_hash,
                        attachment_count = stored_attachment_count,
                        draft_type = draft_type,
                        reply_to_id = reply_to_id,
                        thread_token = thread_token,
                        send_owner = send_owner,
                        strict_version = strict_version,
                    )
                } catch (error: Throwable) {
                    if (error is CancellationException || !is_transient_failure(error)) throw error
                    keep_on_device()?.let { return@withContext it }
                    throw error
                }
                target_id?.let { queue?.remove_drafts(it) }
                val assigned = if (local_key != null) {
                    queue?.remove_drafts(local_key)
                    remember_local_draft(local_key, written)
                    local_key
                } else {
                    written
                }
                session_id?.let { draft_session_ids[it] = assigned }
                on_id_assigned?.invoke(assigned)
                assigned
            }
        }
    }.onFailure { error ->
        if (error !is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException || !hold_if_refused) return@onFailure
        val owner = send_owner?.trim()?.takeIf { it.isNotEmpty() } ?: return@onFailure
        val held_draft_id = (session_id?.let { draft_session_ids[it] } ?: existing_draft_id)?.takeIf { it.isNotBlank() }
        hold_refused_draft(
            owner,
            HeldDraft(
                key = session_id ?: existing_draft_id?.takeIf { it.isNotBlank() } ?: java.util.UUID.randomUUID().toString(),
                subject = subject,
                body_html = body_html,
                sender_email = sender_email,
                to = to,
                cc = cc,
                bcc = bcc,
                existing_draft_id = held_draft_id,
                draft_type = draft_type,
                reply_to_id = reply_to_id,
                thread_token = thread_token,
                attachments = attachments,
                held_version = held_draft_id?.takeIf { is_uuid(it) }?.let { draft_versions[it] ?: draft_base(it)?.version },
                held_at = held_draft_clock.incrementAndGet(),
                send_options = send_options,
            ),
        )
    }

    @kotlinx.serialization.Serializable
    internal data class HeldDraft(
        val key: String,
        val subject: String,
        val body_html: String,
        val sender_email: String?,
        val to: List<String>,
        val cc: List<String>,
        val bcc: List<String>,
        val existing_draft_id: String?,
        val draft_type: String,
        val reply_to_id: String?,
        val thread_token: String?,
        val attachments: List<ExternalAttachmentPayload>,
        val held_version: Int? = null,
        val held_at: Long = 0L,
        val send_options: DraftSendOptions = DraftSendOptions(),
    )

    private val held_drafts = java.util.concurrent.ConcurrentHashMap<String, LinkedHashMap<String, HeldDraft>>()
    private val unreadable_held_drafts = java.util.concurrent.ConcurrentHashMap<String, LinkedHashMap<String, HeldDraft>>()
    private val released_unreadable_held_drafts = java.util.concurrent.ConcurrentHashMap<String, MutableMap<String, Long>>()
    private val held_draft_clock = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())

    private fun held_drafts_file(owner: String): java.io.File? = runCatching {
        java.io.File(java.io.File(context.filesDir, HELD_DRAFTS_DIR_NAME), "${sha256_hex(owner)}.json")
    }.getOrNull()

    private fun read_held_drafts(owner: String): LinkedHashMap<String, HeldDraft>? {
        val file = held_drafts_file(owner) ?: return null
        val present = runCatching { file.exists() }.getOrNull() ?: return null
        if (!present) return LinkedHashMap()
        val stored = runCatching { file.readBytes() }.getOrNull() ?: return null
        val plaintext = runCatching { outbox_file_cipher.open(file.name, stored) }.getOrNull() ?: return null
        try {
            val decoded = runCatching {
                outbox_json.decodeFromString<List<HeldDraft>>(String(plaintext, Charsets.UTF_8))
            }.getOrNull() ?: return null
            val kept = LinkedHashMap<String, HeldDraft>()
            decoded.forEach { kept[it.key] = it }
            return kept
        } finally {
            plaintext.fill(0)
        }
    }

    private fun write_held_drafts(owner: String, drafts: Collection<HeldDraft>): Boolean {
        val file = held_drafts_file(owner) ?: return false
        val dir = file.parentFile ?: return false
        if (drafts.isEmpty()) return runCatching { !file.exists() || file.delete() }.getOrDefault(false)
        return runCatching {
            val plaintext = outbox_json.encodeToString(drafts.toList()).toByteArray(Charsets.UTF_8)
            try {
                dir.mkdirs()
                val staged = java.io.File(dir, "${file.name}.tmp")
                staged.writeBytes(outbox_file_cipher.seal(file.name, plaintext))
                if (!staged.renameTo(file)) {
                    file.delete()
                    check(staged.renameTo(file))
                }
            } finally {
                plaintext.fill(0)
            }
        }.isSuccess
    }

    private fun held_drafts_for(owner: String): LinkedHashMap<String, HeldDraft>? {
        held_drafts[owner]?.let { return it }
        val loaded = read_held_drafts(owner) ?: return null
        val released = released_unreadable_held_drafts.remove(owner)
        val unread = unreadable_held_drafts.remove(owner)
        if (released != null || unread != null) {
            released?.forEach { (key, released_at) ->
                if ((loaded[key]?.held_at ?: Long.MAX_VALUE) <= released_at) loaded.remove(key)
            }
            unread?.forEach { (key, draft) ->
                if ((loaded[key]?.held_at ?: Long.MIN_VALUE) <= draft.held_at) {
                    loaded.remove(key)
                    loaded[key] = draft
                }
            }
            while (loaded.size > HELD_DRAFT_LIMIT) loaded.remove(loaded.keys.first())
            write_held_drafts(owner, loaded.values)
        }
        held_drafts[owner] = loaded
        return loaded
    }

    private fun held_drafts_snapshot(owner: String): List<HeldDraft> = synchronized(held_drafts) {
        (held_drafts_for(owner) ?: unreadable_held_drafts[owner])?.values?.toList().orEmpty()
    }

    private fun update_held_drafts(owner: String, change: (LinkedHashMap<String, HeldDraft>) -> Unit) {
        synchronized(held_drafts) {
            if (!held_drafts_allowed(owner)) return
            val loaded = held_drafts_for(owner)
            val before = loaded ?: unreadable_held_drafts[owner] ?: LinkedHashMap()
            val kept = LinkedHashMap(before)
            change(kept)
            while (kept.size > HELD_DRAFT_LIMIT) kept.remove(kept.keys.first())
            if (loaded == null) {
                before.forEach { (key, draft) ->
                    if (kept[key] != draft) {
                        released_unreadable_held_drafts.getOrPut(owner) { java.util.concurrent.ConcurrentHashMap() }
                            .merge(key, draft.held_at) { old, new -> maxOf(old, new) }
                    }
                }
                if (kept.isEmpty()) unreadable_held_drafts.remove(owner) else unreadable_held_drafts[owner] = kept
                return
            }
            held_drafts[owner] = kept
            write_held_drafts(owner, kept.values)
        }
    }

    private suspend fun update_held_drafts_off_main(owner: String, change: (LinkedHashMap<String, HeldDraft>) -> Unit) {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            runCatching { update_held_drafts(owner, change) }
        }
    }

    private suspend fun hold_refused_draft(owner: String, draft: HeldDraft) {
        update_held_drafts_off_main(owner) { kept ->
            kept.remove(draft.key)
            kept[draft.key] = draft
        }
    }

    private suspend fun release_held_draft(owner: String, draft: HeldDraft) {
        update_held_drafts_off_main(owner) { kept ->
            if (kept[draft.key] == draft) kept.remove(draft.key)
        }
    }

    internal fun held_draft_count(owner: String): Int = held_drafts_snapshot(owner).size

    fun forget_held_drafts(account_id: String) {
        synchronized(held_drafts) {
            held_draft_sign_outs[held_mark_key(account_id)] = held_draft_epoch.incrementAndGet()
            held_drafts.remove(account_id)
            unreadable_held_drafts.remove(account_id)
            released_unreadable_held_drafts.remove(account_id)
            runCatching { held_drafts_file(account_id)?.delete() }
        }
    }

    fun forget_all_held_drafts() {
        synchronized(held_drafts) {
            val epoch = held_draft_epoch.incrementAndGet()
            (held_draft_live_marks.keys + held_drafts.keys + unreadable_held_drafts.keys).forEach {
                held_draft_sign_outs[held_mark_key(it)] = epoch
            }
            held_drafts.clear()
            unreadable_held_drafts.clear()
            released_unreadable_held_drafts.clear()
            runCatching { org.astermail.android.auth.wipe_held_drafts(context.filesDir) }
        }
    }

    private suspend fun drop_held_drafts_of_sent(owner: String?, draft_ids: Collection<String?>) {
        val account = owner?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val sent = draft_ids.mapNotNull { it?.trim()?.takeIf { id -> id.isNotEmpty() } }.toSet()
        if (sent.isEmpty()) return
        update_held_drafts_off_main(account) { kept ->
            kept.values.removeAll { it.existing_draft_id in sent || it.key in sent }
        }
    }

    private suspend fun is_held_draft_sending(owner: String, draft: HeldDraft): Boolean {
        val draft_id = draft.existing_draft_id?.takeIf { it.isNotBlank() } ?: return false
        return pending_rows_for_current_account().orEmpty().any {
            it.account_id == owner && it.draft_id == draft_id && it.status != STATUS_UNDONE && it.status != STATUS_FAILED
        }
    }

    private suspend fun flush_held_drafts(owner: String) {
        val held = held_drafts_snapshot(owner)
        for (draft in held) {
            if (!send_owner_holds(owner)) break
            if (is_held_draft_sending(owner, draft)) {
                release_held_draft(owner, draft)
                continue
            }
            val pinned_id = draft.existing_draft_id?.takeIf { is_uuid(it) }
            val held_version = draft.held_version
            val stale = pinned_id != null && (
                held_version == null ||
                    moved_draft_id(pinned_id) != pinned_id ||
                    (draft_base(pinned_id)?.version ?: 0) > held_version
                )
            if (pinned_id != null && held_version != null && !stale) draft_versions[pinned_id] = held_version
            val saved = save_draft(
                subject = draft.subject,
                body_html = draft.body_html,
                sender_email = draft.sender_email,
                to = draft.to,
                cc = draft.cc,
                bcc = draft.bcc,
                existing_draft_id = draft.existing_draft_id.takeUnless { stale },
                draft_type = draft.draft_type,
                reply_to_id = draft.reply_to_id,
                thread_token = draft.thread_token,
                attachments = draft.attachments,
                send_options = draft.send_options,
                queue_offline = true,
                send_owner = owner,
                hold_if_refused = false,
            )
            if (saved.isSuccess) release_held_draft(owner, draft)
        }
        if (held.isNotEmpty()) _draft_changes.tryEmit(Unit)
    }

    suspend fun on_account_restored(account_id: String) {
        val owner = account_id.trim().takeIf { it.isNotEmpty() } ?: return
        if (!send_owner_holds(owner)) return
        val rows = pending_rows_for_current_account().orEmpty()
        for (row in rows) {
            if (row.status != STATUS_UNDONE) continue
            runCatching { restore_held_undo(row) }
        }
        flush_held_drafts(owner)
        refresh_failed_send_count()
    }

    private suspend fun write_draft_remote(
        target_id: String?,
        encrypted_content: String,
        content_nonce: String,
        content_hash: String,
        attachment_count: Int,
        draft_type: String,
        reply_to_id: String?,
        thread_token: String?,
        send_owner: String? = null,
        strict_version: Boolean = false,
    ): String {
        var replaced_id = target_id
        var copying = false
        if (target_id != null && is_uuid(target_id)) {
            val outcome = update_existing_draft(
                draft_id = target_id,
                encrypted_content = encrypted_content,
                content_nonce = content_nonce,
                content_hash = content_hash,
                attachment_count = attachment_count,
                send_owner = send_owner,
                strict_version = strict_version,
            )
            if (outcome == DraftUpdateOutcome.updated) {
                draft_item_cache.remove(target_id)
                return target_id
            }
            if (outcome == DraftUpdateOutcome.changed) {
                replaced_id = null
                copying = true
            }
        }
        val original = if (copying && target_id != null) {
            runCatching { server_draft_or_null(target_id) }.getOrNull()?.takeIf { it.id == target_id }
        } else {
            null
        }
        val requested_draft_type = normalize_draft_type(draft_type)
        val normalized_draft_type = original?.draft_type?.takeIf { requested_draft_type == "new" }
            ?.let { normalize_draft_type(it) }
            ?: requested_draft_type
        val source_reply_to_id = reply_to_id?.takeIf { is_uuid(it) } ?: original?.reply_to_id
        val linked_thread_token = thread_token?.takeIf { it.isNotBlank() }
            ?: original?.thread_token?.takeIf { it.isNotBlank() }
            ?: source_reply_to_id
                ?.takeIf { is_uuid(it) && normalized_draft_type == "reply" }
                ?.let { runCatching { get_or_create_thread_token(it, null) }.getOrNull() }
        if (!send_owner_holds(send_owner)) throw org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException(null)
        val response = mail_api.create_draft(
            org.astermail.android.api.mail.CreateDraftRequestBody(
                draft_type = normalized_draft_type,
                encrypted_content = encrypted_content,
                content_nonce = content_nonce,
                content_hash = content_hash,
                reply_to_id = source_reply_to_id,
                forward_from_id = original?.forward_from_id,
                thread_token = linked_thread_token,
                size_bytes = encrypted_content.length,
                has_attachments = attachment_count > 0,
                attachment_count = attachment_count,
            ),
        )
        val new_id = response.id
        draft_versions[new_id] = response.version
        store_draft_base(new_id, DraftBase(response.version, listOf(content_hash_of(encrypted_content))))
        if (copying && target_id != null) {
            draft_session_ids.entries.forEach { if (it.value == target_id) it.setValue(new_id) }
            draft_item_cache.remove(target_id)
            copied_draft_ids.add(new_id)
            remember_draft_move(target_id, new_id)
        }
        if (replaced_id != null && replaced_id != new_id) {
            runCatching { mail_api.delete_draft(replaced_id) }
            draft_versions.remove(replaced_id)
            draft_item_cache.remove(replaced_id)
        }
        draft_item_cache.remove(new_id)
        return new_id
    }

    private suspend fun replay_save_draft(action: PendingMailAction): Result<Unit> = runCatching {
        val payload = action.payload
        val key = payload.key ?: return@runCatching
        val content = payload.content ?: return@runCatching
        val nonce = payload.nonce ?: return@runCatching
        val hash = payload.hash ?: return@runCatching
        val wrote = draft_save_mutex.withLock {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                if (pending_action_queue?.is_queued(action.id) != true) return@withContext false
                val local = is_local_draft_id(key)
                val target_id = (if (local) local_draft_server_id(key) else payload.ids.firstOrNull())?.let { moved_draft_id(it) }
                val written = write_draft_remote(
                    target_id = target_id,
                    encrypted_content = content,
                    content_nonce = nonce,
                    content_hash = hash,
                    attachment_count = payload.count,
                    draft_type = payload.value ?: "new",
                    reply_to_id = payload.reply_to,
                    thread_token = payload.token,
                )
                if (local) remember_local_draft(key, written)
                true
            }
        }
        if (wrote) _draft_changes.tryEmit(Unit)
    }

    private val local_draft_prefs by lazy {
        context.getSharedPreferences("offline_draft_ids", android.content.Context.MODE_PRIVATE)
    }

    private fun local_draft_server_id(key: String): String? =
        runCatching { local_draft_prefs.getString(key, null) }.getOrNull()?.takeIf { is_uuid(it) }

    fun server_draft_id_for(draft_id: String?, session_id: String? = null): String? {
        val resolved = session_id?.let { draft_session_ids[it] }
            ?: draft_id?.takeIf { it.isNotBlank() }
            ?: return null
        return if (is_local_draft_id(resolved)) local_draft_server_id(resolved) else resolved
    }


    private fun remember_local_draft(key: String, server_id: String) {
        runCatching {
            val editor = local_draft_prefs.edit()
            if (local_draft_prefs.all.size >= LOCAL_DRAFT_MAP_LIMIT) editor.clear()
            editor.putString(key, server_id).apply()
        }
    }

    private fun forget_local_draft(key: String) {
        runCatching { local_draft_prefs.edit().remove(key).apply() }
    }

    private data class DraftBase(val version: Int, val content_hashes: List<String>)

    private enum class DraftUpdateOutcome { updated, missing, changed }

    private val draft_base_prefs by lazy {
        context.getSharedPreferences("draft_bases", android.content.Context.MODE_PRIVATE)
    }

    private fun draft_base(draft_id: String): DraftBase? = draft_bases[draft_id] ?: runCatching {
        val stored = draft_base_prefs.getString(draft_id, null) ?: return@runCatching null
        val version = stored.substringBefore('|').toIntOrNull() ?: return@runCatching null
        DraftBase(version, stored.substringAfter('|').split(',').filter { it.isNotEmpty() })
    }.getOrNull()

    private fun store_draft_base(draft_id: String, base: DraftBase) {
        draft_bases[draft_id] = base
        runCatching {
            val editor = draft_base_prefs.edit()
            if (draft_base_prefs.all.size >= DRAFT_BASE_MAP_LIMIT) editor.clear()
            editor.putString(draft_id, "${base.version}|${base.content_hashes.joinToString(",")}").apply()
        }
    }

    private fun server_content_hash(draft: org.astermail.android.api.mail.DraftItem): String? =
        if (draft.encrypted_content.isNotEmpty()) content_hash_of(draft.encrypted_content)
        else draft.content_hash.takeIf { it.isNotEmpty() }

    private val draft_move_prefs by lazy {
        context.getSharedPreferences("draft_moves", android.content.Context.MODE_PRIVATE)
    }

    private fun moved_draft_id(draft_id: String): String {
        var current = draft_id
        repeat(DRAFT_MOVE_MAX_HOPS) {
            val next = runCatching { draft_move_prefs.getString(current, null) }.getOrNull()
                ?.takeIf { is_uuid(it) }
                ?: return current
            current = next
        }
        return current
    }

    private suspend fun remember_draft_move(from_id: String, to_id: String) {
        runCatching {
            val editor = draft_move_prefs.edit()
            if (draft_move_prefs.all.size >= DRAFT_BASE_MAP_LIMIT) editor.clear()
            editor.putString(from_id, to_id).apply()
        }
        for (row in pending_rows_for_current_account().orEmpty()) {
            if (row.draft_id == from_id) runCatching { pending_send_dao().update_draft_id(row.id, to_id) }
        }
    }

    private enum class SentDraftState { unchanged, changed, unreadable }

    private suspend fun sent_draft_state(draft_id: String): SentDraftState {
        val known = draft_base(draft_id) ?: return SentDraftState.unchanged
        val server = try {
            server_draft_or_null(draft_id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return SentDraftState.unreadable
        }
        if (server == null || server.id != draft_id) return SentDraftState.unchanged
        if (server.version == (draft_versions[draft_id] ?: known.version)) return SentDraftState.unchanged
        val own = server_content_hash(server)?.let { it in known.content_hashes } == true
        return if (own) SentDraftState.unchanged else SentDraftState.changed
    }

    fun note_draft_opened(draft_id: String) {
        val opened = opened_drafts.remove(draft_id) ?: return
        if (pending_action_queue?.has_queued_draft(draft_id) == true) return
        runCatching { draft_move_prefs.edit().remove(draft_id).apply() }
        draft_versions[draft_id] = opened.version
        store_draft_base(draft_id, opened)
    }

    fun take_draft_copy_notice(draft_id: String?): Boolean {
        if (draft_id == null) return false
        val server_id = if (is_local_draft_id(draft_id)) local_draft_server_id(draft_id) else draft_id
        return server_id != null && copied_draft_ids.remove(server_id)
    }

    private suspend fun server_draft_or_null(draft_id: String): org.astermail.android.api.mail.DraftItem? =
        try {
            mail_api.get_draft(draft_id)
        } catch (error: org.astermail.android.api.ApiError.NotFoundError) {
            null
        }

    private suspend fun update_existing_draft(
        draft_id: String,
        encrypted_content: String,
        content_nonce: String,
        content_hash: String,
        attachment_count: Int = 0,
        send_owner: String? = null,
        strict_version: Boolean = false,
    ): DraftUpdateOutcome {
        val known = draft_base(draft_id)
        var sent_hashes = known?.content_hashes.orEmpty()
        fun is_own(draft: org.astermail.android.api.mail.DraftItem): Boolean =
            server_content_hash(draft)?.let { it in sent_hashes } == true

        var version = draft_versions[draft_id] ?: known?.version
        if (version == null && strict_version) {
            version = draft_item_cache[draft_id]?.version
                ?: server_draft_or_null(draft_id)?.version
                ?: return DraftUpdateOutcome.missing
        }
        if (version == null) {
            val server = server_draft_or_null(draft_id) ?: return DraftUpdateOutcome.missing
            if (!is_own(server)) return DraftUpdateOutcome.changed
            version = server.version
        }

        repeat(DRAFT_UPDATE_CONFLICT_RETRIES) {
            if (!send_owner_holds(send_owner)) throw org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException(null)
            val base_version: Int = version!!
            sent_hashes = (sent_hashes + content_hash_of(encrypted_content)).distinct().takeLast(DRAFT_SENT_HASH_LIMIT)
            store_draft_base(draft_id, DraftBase(base_version, sent_hashes))
            val response = runCatching {
                mail_api.update_draft(
                    draft_id,
                    org.astermail.android.api.mail.UpdateDraftRequestBody(
                        encrypted_content = encrypted_content,
                        content_nonce = content_nonce,
                        content_hash = content_hash,
                        version = base_version,
                        size_bytes = encrypted_content.length,
                        has_attachments = attachment_count > 0,
                        attachment_count = attachment_count,
                    ),
                )
            }.getOrElse { error ->
                if (error is org.astermail.android.api.ApiError.NotFoundError) {
                    draft_versions.remove(draft_id)
                    if (strict_version) throw HeldUndoDraftChangedException()
                    return DraftUpdateOutcome.missing
                }
                throw error
            }
            if (response.success) {
                draft_versions[draft_id] = response.version
                store_draft_base(draft_id, DraftBase(response.version, sent_hashes))
                return DraftUpdateOutcome.updated
            }
            if (strict_version) throw HeldUndoDraftChangedException()
            val server = server_draft_or_null(draft_id) ?: return DraftUpdateOutcome.missing
            if (!is_own(server)) return DraftUpdateOutcome.changed
            version = server.version
        }
        return DraftUpdateOutcome.changed
    }

    fun release_draft_session(session_id: String) {
        draft_session_ids.remove(session_id)
    }

    fun end_draft_session(session_id: String) {
        closed_draft_sessions.add(session_id)
        draft_session_ids.remove(session_id)
    }

    suspend fun claim_draft_session_for_send(session_id: String?, fallback_draft_id: String?): String? =
        draft_save_mutex.withLock {
            val resolved = session_id?.let { draft_session_ids[it] } ?: fallback_draft_id?.takeIf { it.isNotBlank() }
            session_id?.let { closed_draft_sessions.add(it) }
            resolved
        }

    fun reopen_draft_session(session_id: String, draft_id: String?) {
        closed_draft_sessions.remove(session_id)
        draft_id?.takeIf { it.isNotBlank() }?.let { draft_session_ids.putIfAbsent(session_id, it) }
    }

    fun discard_sent_draft(draft_id: String?, session_id: String?): kotlinx.coroutines.Deferred<Boolean> =
        app_scope.async {
            var dropped_local = false
            val target = draft_save_mutex.withLock {
                val resolved = session_id?.let { draft_session_ids[it] }
                    ?: draft_id?.takeIf { it.isNotBlank() }
                session_id?.let { end_draft_session(it) }
                val server_id = resolved?.let { resolved_id ->
                    pending_action_queue?.remove_drafts(resolved_id)
                    if (!is_local_draft_id(resolved_id)) return@let resolved_id
                    dropped_local = true
                    local_draft_server_id(resolved_id).also { if (it == null) forget_local_draft(resolved_id) }
                }
                server_id?.let { moved_draft_id(it) }?.also {
                    pending_action_queue?.remove_drafts(it)
                    retiring_draft_ids.add(it)
                }
            }
            if (target == null) return@async dropped_local
            _draft_changes.tryEmit(Unit)
            val state = sent_draft_state(target)
            if (state != SentDraftState.unchanged) {
                if (state == SentDraftState.unreadable) remember_sweep_id(target)
                retiring_draft_ids.remove(target)
                _draft_changes.tryEmit(Unit)
                return@async state == SentDraftState.changed
            }
            val deleted = runCatching { mail_api.delete_draft(target) }.fold(
                onSuccess = { true },
                onFailure = { it is org.astermail.android.api.ApiError.NotFoundError },
            )
            if (deleted) {
                forget_draft(target)
                forget_local_drafts_for(target)
            } else {
                retiring_draft_ids.remove(target)
            }
            _draft_changes.tryEmit(Unit)
            deleted
        }

    private fun forget_local_drafts_for(server_id: String) {
        runCatching {
            val keys = local_draft_prefs.all.filterValues { it == server_id }.keys
            if (keys.isEmpty()) return@runCatching
            val editor = local_draft_prefs.edit()
            keys.forEach { editor.remove(it) }
            editor.apply()
        }
    }

    private fun normalize_draft_type(mode: String): String = when (mode) {
        "reply", "reply_all" -> "reply"
        "forward" -> "forward"
        else -> "new"
    }

    private fun is_uuid(value: String): Boolean =
        runCatching { java.util.UUID.fromString(value) }.isSuccess

    private fun content_hash_of(encrypted_content: String): String =
        android.util.Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(encrypted_content.toByteArray(Charsets.UTF_8)),
            android.util.Base64.NO_WRAP,
        )

    suspend fun schedule_email(
        subject: String,
        body_html: String,
        sender_email: String? = null,
        sender_display_name: String? = null,
        to: List<String>,
        cc: List<String> = emptyList(),
        bcc: List<String> = emptyList(),
        scheduled_at: String,
        sender_alias_hash: String? = null,
        allow_non_post_quantum: Boolean = false,
        post_quantum_consent: Map<String, String> = emptyMap(),
        send_owner: String? = null,
    ): Result<String> {
        if (!send_owner_holds(send_owner)) {
            return Result.failure(org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException(null))
        }
        return org.astermail.android.mail.ratchet.with_queued_send_owner(send_owner?.trim()) {
            with_granted_post_quantum_consent(allow_non_post_quantum, post_quantum_consent) {
                settling_sent_contacts {
                    schedule_email_sealed(
                        subject, body_html, sender_email, sender_display_name, to, cc, bcc, scheduled_at,
                        sender_alias_hash, allow_non_post_quantum,
                    )
                }
            }
        }
    }

    private suspend fun schedule_email_sealed(
        subject: String,
        body_html: String,
        sender_email: String?,
        sender_display_name: String?,
        to: List<String>,
        cc: List<String>,
        bcc: List<String>,
        scheduled_at: String,
        sender_alias_hash: String?,
        allow_non_post_quantum: Boolean,
    ): Result<String> = runCatching {
        val all_recipients = to + cc + bcc
        await_sending_keys()
        require_classified_recipients(all_recipients)
        org.astermail.android.mail.ratchet.require_queued_send_owner(null) { session_key_store.get_user_id() }
        if (has_external_recipient(all_recipients) && require_encryption_enabled()) {
            throw EncryptionRequiredException(context.getString(R.string.send_requires_encryption))
        }
        val is_mixed = has_mixed_recipients(all_recipients)
        val scheduled_at_ms = java.time.Instant.parse(scheduled_at).toEpochMilli()
        if (exceeds_sealed_schedule_window(scheduled_at_ms, System.currentTimeMillis())) {
            throw IllegalStateException(context.getString(R.string.scheduled_too_far_ahead))
        }
        val is_external = all_recipients.any { !is_internal_recipient(it) }

        val envelope_json = org.json.JSONObject().apply {
            put("to_recipients", org.json.JSONArray(to))
            put("cc_recipients", org.json.JSONArray(cc))
            put("bcc_recipients", org.json.JSONArray(bcc))
            put("subject", subject)
            put("body", body_html)
            put("scheduled_at", scheduled_at)
            put("from", org.json.JSONObject().apply {
                put("name", sender_display_name.orEmpty())
                put("email", sender_email.orEmpty())
            })
        }.toString()
        val recipients_json = org.json.JSONArray().apply {
            all_recipients.forEach { put(it) }
        }.toString()

        val sent_folder_token = resolve_sent_folder_token()
        if (sent_folder_token.isNullOrBlank()) {
            throw IllegalStateException(context.getString(R.string.send_sent_folder_unavailable))
        }

        var vouched_envelope: String? = null
        val request = if (is_external) {
            val external_request = build_external_scheduled_request(
                envelope_json,
                recipients_json,
                all_recipients.size,
                scheduled_at,
                sent_folder_token,
                sender_alias_hash,
            )
            if (is_mixed) {
                external_request.copy(
                    delivery = build_scheduled_delivery(
                        subject, body_html, sender_email, sender_display_name, to, cc, bcc,
                        shared_targets(to, cc, bcc).filter { is_internal_recipient(it) },
                        allow_non_post_quantum,
                        scheduled_at,
                        sender_alias_hash,
                    ),
                )
            } else {
                external_request
            }
        } else {
            val delivery = build_scheduled_delivery(
                subject, body_html, sender_email, sender_display_name, to, cc, bcc,
                shared_targets(to, cc, bcc),
                allow_non_post_quantum,
                scheduled_at,
                sender_alias_hash,
            )
            val (key, placeholder) = scheduled_local_key()
                ?: throw IllegalStateException(context.getString(R.string.e2e_keys_not_ready))
            try {
                val envelope_nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
                val recipients_nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
                val sealed_envelope = seal_scheduled_field(key, envelope_nonce, envelope_json)
                if (placeholder) vouched_envelope = sealed_envelope
                CreateScheduledRequest(
                    encrypted_envelope = sealed_envelope,
                    envelope_nonce = scheduled_b64(envelope_nonce),
                    encrypted_recipients = seal_scheduled_field(key, recipients_nonce, recipients_json),
                    recipients_nonce = scheduled_b64(recipients_nonce),
                    recipient_count = all_recipients.size,
                    scheduled_at = scheduled_at,
                    folder_token = sent_folder_token,
                    is_external = false,
                    sender_alias_hash = sender_alias_hash,
                    delivery = delivery,
                )
            } finally {
                key.fill(0)
            }
        }

        val voucher_digest = vouched_envelope?.let(::scheduled_envelope_digest)
        val voucher_owner = session_key_store.get_user_id()
        if (!org.astermail.android.mail.ratchet.queued_send_owner_is(voucher_owner)) {
            throw org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException(null)
        }
        val response = scheduled_api.create_scheduled(request)
        val id = response.id ?: throw IllegalStateException("no scheduled item id returned")
        if (voucher_digest != null) session_key_store.vouch_scheduled_write(voucher_owner, id, voucher_digest)
        id
    }

    private suspend fun build_scheduled_delivery(
        subject: String,
        body_html: String,
        sender_email: String?,
        sender_display_name: String?,
        to: List<String>,
        cc: List<String>,
        bcc: List<String>,
        shared_internal: List<String>,
        allow_non_post_quantum: Boolean,
        scheduled_at: String,
        sender_alias_hash: String?,
    ): org.astermail.android.api.scheduled.ScheduledDelivery {
        val from_addr = sender_email?.takeIf { it.isNotBlank() }
            ?: session_key_store.get_user_email().orEmpty()
        if (from_addr.isBlank() || !ensure_ratchet_keys_ready()) {
            throw IllegalStateException(context.getString(R.string.e2e_keys_not_ready))
        }
        val wrapped = build_subject_bundle_text(
            subject,
            body_html,
            build_sealed_details(
                from_name = sealed_sender_name(sender_display_name, sender_alias_hash, null),
                to = to,
                cc = cc,
                sent_at = scheduled_at,
            ),
        )
        val sealed = seal_with_private_bcc(
            from_addr,
            shared_internal,
            hidden_internal_bcc(to, cc, bcc),
            wrapped,
            allow_non_post_quantum,
        )
        return org.astermail.android.api.scheduled.ScheduledDelivery(
            to = to,
            cc = cc,
            bcc = bcc,
            sender_email = sender_email?.takeIf { it.isNotBlank() },
            sender_display_name = sender_display_name?.takeIf { it.isNotBlank() },
            internal_encrypted_body = sealed.first,
            recipient_bodies = sealed.second,
            hosted_recipients = hosted_recipients_of(to + cc + bcc),
        )
    }

    private fun scheduled_b64(bytes: ByteArray): String =
        android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)

    private fun seal_scheduled_field(key: ByteArray, nonce: ByteArray, plaintext: String): String =
        scheduled_b64(AesGcm.encrypt(key, nonce, plaintext.toByteArray(Charsets.UTF_8)))

    private suspend fun scheduled_local_key(): Pair<ByteArray, Boolean>? {
        account_data_writer.write_key(org.astermail.android.crypto.AccountDataWriter.SCHEDULED_CONTEXT)
            ?.let { return it to StorageWriteKey.is_public_mail_kek(it) }
        val identity_key = session_key_store.get_identity_key()?.takeIf { it.isNotBlank() } ?: return null
        if (!is_secret_identity_key(identity_key)) {
            if (session_key_store.public_constants_retired()) return null
            session_key_store.note_public_constant_use()
        }
        val key = MessageDigest.getInstance("SHA-256")
            .digest((identity_key + SCHEDULED_KEY_VERSION).toByteArray(Charsets.UTF_8))
        return key to is_placeholder_identity_open(identity_key, key)
    }

    private fun scheduled_envelope_digest(encrypted_envelope: String): ByteArray? {
        val bytes = runCatching {
            android.util.Base64.decode(encrypted_envelope, android.util.Base64.DEFAULT)
        }.getOrNull() ?: return null
        if (bytes.isEmpty()) return null
        return MessageDigest.getInstance("SHA-256").digest(bytes)
    }

    private fun build_external_scheduled_request(
        envelope_json: String,
        recipients_json: String,
        recipient_count: Int,
        scheduled_at: String,
        folder_token: String,
        sender_alias_hash: String?,
    ): CreateScheduledRequest {
        val identity_key = session_key_store.get_identity_key()
            ?.takeIf { ScheduledContentTag.is_usable_key(it) }
            ?: throw IllegalStateException(context.getString(R.string.e2e_keys_not_ready))
        val tagged_envelope_json = ScheduledContentTag.tagged(identity_key, org.json.JSONObject(envelope_json)).toString()
        val ephemeral_key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val base_nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        fun derive_nonce(xor_byte: Int): ByteArray = base_nonce.copyOf().also {
            it[11] = (it[11].toInt() xor xor_byte).toByte()
        }
        try {
            val envelope_nonce = derive_nonce(0x01)
            val recipients_nonce = derive_nonce(0x02)
            return CreateScheduledRequest(
                encrypted_envelope = seal_scheduled_field(ephemeral_key, envelope_nonce, tagged_envelope_json),
                envelope_nonce = scheduled_b64(envelope_nonce),
                encrypted_recipients = seal_scheduled_field(ephemeral_key, recipients_nonce, recipients_json),
                recipients_nonce = scheduled_b64(recipients_nonce),
                recipient_count = recipient_count,
                scheduled_at = scheduled_at,
                folder_token = folder_token,
                is_external = true,
                ephemeral_key = scheduled_b64(ephemeral_key),
                base_nonce = scheduled_b64(base_nonce),
                sender_alias_hash = sender_alias_hash,
            )
        } finally {
            ephemeral_key.fill(0)
        }
    }

    private fun build_envelope_json(
        subject: String,
        body_html: String,
        from_email: String,
        from_name: String,
        to: List<String>,
        cc: List<String>,
        bcc: List<String> = emptyList(),
        attachments: List<ExternalAttachmentPayload> = emptyList(),
        raw_headers: List<Pair<String, String>> = emptyList(),
        send_options: DraftSendOptions = DraftSendOptions(),
        listed_files: org.json.JSONArray? = null,
    ): String {
        val obj = org.json.JSONObject()
        obj.put("subject", subject)
        obj.put("body_text", "")
        obj.put("body_html", body_html)
        obj.put("from", org.json.JSONObject().apply {
            put("name", from_name)
            put("email", from_email)
        })
        obj.put("to", org.json.JSONArray().apply {
            to.forEach { put(org.json.JSONObject().apply { put("name", ""); put("email", it) }) }
        })
        obj.put("cc", org.json.JSONArray().apply {
            cc.forEach { put(org.json.JSONObject().apply { put("name", ""); put("email", it) }) }
        })
        obj.put("bcc", org.json.JSONArray().apply {
            bcc.forEach { put(org.json.JSONObject().apply { put("name", ""); put("email", it) }) }
        })
        obj.put("sent_at", java.text.SimpleDateFormat(
            "yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US,
        ).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date()))
        if (attachments.isNotEmpty()) obj.put(DRAFT_ATTACHMENTS_KEY, draft_attachments_json(attachments))
        if (raw_headers.isNotEmpty()) {
            obj.put("raw_headers", org.json.JSONArray().apply {
                raw_headers.forEach { (name, value) ->
                    put(org.json.JSONObject().apply { put("name", name); put("value", value) })
                }
            })
        }
        listed_files?.takeIf { it.length() > 0 }?.let { obj.put("attachment_manifest", it) }
        send_options.write_to(obj)
        return obj.toString()
    }

    private suspend fun encrypt_sent_envelope(json: String): Pair<String, String> {
        return seal_sent_envelope_when_enabled(json) ?: encrypt_envelope(json)
    }

    private suspend fun seal_sent_envelope_when_enabled(json: String): Pair<String, String>? {
        val (identity_key, chars) = own_seal_inputs() ?: return null
        return try {
            withContext(Dispatchers.Default) {
                org.astermail.android.crypto.SentCopySeal.seal(json, identity_key, chars)
            }
        } finally {
            chars.fill(' ')
        }
    }

    private suspend fun own_seal_inputs(): Pair<String, CharArray>? {
        val identity_key = session_key_store.get_identity_key() ?: return null
        if (!account_key_capabilities.format_writes()) return null
        val passphrase = session_key_store.get_passphrase() ?: return null
        val chars = org.astermail.android.util.passphrase_chars(passphrase)
        passphrase.fill(0)
        return Pair(identity_key, chars)
    }

    internal suspend fun encrypt_draft_envelope(json: String): Pair<String, String> {
        val key = account_data_writer.write_key(org.astermail.android.crypto.AccountDataWriter.DRAFT_CONTEXT)
            ?: return encrypt_envelope(json)
        try {
            val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val ciphertext = AesGcm.encrypt(key, nonce, json.toByteArray(Charsets.UTF_8))
            return Pair(
                android.util.Base64.encodeToString(ciphertext, android.util.Base64.NO_WRAP),
                android.util.Base64.encodeToString(nonce, android.util.Base64.NO_WRAP),
            )
        } finally {
            key.fill(0)
        }
    }

    internal fun mail_legacy_crypto(): MailLegacyCrypto = object : MailLegacyCrypto {

        private fun is_json_object(plaintext: ByteArray): Boolean = runCatching {
            Json.parseToJsonElement(String(plaintext, Charsets.UTF_8)) is kotlinx.serialization.json.JsonObject
        }.getOrDefault(false)

        private fun decode(value: String): ByteArray? =
            runCatching { android.util.Base64.decode(value, android.util.Base64.DEFAULT) }.getOrNull()

        private fun encode(value: ByteArray): String =
            android.util.Base64.encodeToString(value, android.util.Base64.NO_WRAP)

        private fun legacy_or_unreadable(plaintext: ByteArray?): StoredRecord {
            if (plaintext == null) return StoredRecord.Unreadable
            if (is_json_object(plaintext)) return StoredRecord.Legacy(plaintext)
            plaintext.fill(0)
            return StoredRecord.Unreadable
        }

        private fun is_password_marker(nonce: ByteArray): Boolean = nonce.size == 1 && nonce[0] == 1.toByte()

        private fun open_envelope_strict(encrypted: String, nonce: ByteArray): ByteArray? = runCatching {
            if (is_password_marker(nonce)) {
                decrypt_envelope_pbkdf2(encrypted, allow_legacy = false)
            } else {
                decrypt_envelope_current_keys(encrypted, nonce)
            }
        }.getOrNull()

        private fun open_envelope_lenient(encrypted: String, nonce: ByteArray): ByteArray? {
            if (is_password_marker(nonce)) {
                return runCatching { decrypt_envelope_pbkdf2(encrypted, allow_legacy = true) }.getOrNull()
            }
            return runCatching { decrypt_envelope_identity_key(encrypted, nonce, allow_legacy = true) }.getOrNull()
                ?: decrypt_envelope_legacy_key_material(encrypted, nonce)
        }

        override fun classify_server_seal(encrypted: String): StoredRecord {
            val raw = decode(encrypted) ?: return StoredRecord.Unreadable
            val text = String(raw, Charsets.UTF_8)
            if (!body_starts_with(text, PGP_ENCRYPTED_MESSAGE_HEADER)) return StoredRecord.Unreadable
            val result = try_pgp_decrypt_own_account_result(text) ?: return StoredRecord.Unreadable
            if (result.signature != org.astermail.android.crypto.PgpSignatureStatus.NONE) return StoredRecord.Unreadable
            val plaintext = result.plaintext?.toByteArray(Charsets.UTF_8) ?: return StoredRecord.Unreadable
            return try {
                legacy_or_unreadable(SentEncryptionEvidenceRules.mark_legacy_unverified(plaintext))
            } finally {
                plaintext.fill(0)
            }
        }

        override fun classify_envelope(encrypted: String, nonce: String): StoredRecord {
            val nonce_bytes = decode(nonce) ?: return StoredRecord.Unreadable
            open_envelope_strict(encrypted, nonce_bytes)?.let {
                it.fill(0)
                return StoredRecord.Current
            }
            open_envelope_lenient(encrypted, nonce_bytes)?.let { opened ->
                if (!is_login_salted_envelope(encrypted, nonce)) return legacy_or_unreadable(opened)
                return try {
                    legacy_or_unreadable(SentEncryptionEvidenceRules.mark_legacy_unverified(opened))
                } finally {
                    opened.fill(0)
                }
            }
            return legacy_or_unreadable(open_vault_vouched_login_salted(encrypted, nonce_bytes))
        }

        private fun open_vault_vouched_login_salted(encrypted: String, nonce: ByteArray): ByteArray? {
            if (!is_password_marker(nonce)) return null
            val data = decode(encrypted) ?: return null
            if (data.size <= 28) return null
            val salt = data.sliceArray(0 until 16)
            if (!session_key_store.is_login_salt(salt)) return null
            val passphrase = session_key_store.get_passphrase() ?: return null
            val key = try {
                derive_password_envelope_key(passphrase, salt)
            } finally {
                passphrase.fill(0)
            }
            try {
                if (!vault_holds_key(key)) return null
                val opened = runCatching {
                    aes_gcm_decrypt(data.sliceArray(28 until data.size), key, data.sliceArray(16 until 28))
                }.getOrNull() ?: return null
                return try {
                    SentEncryptionEvidenceRules.mark_legacy_unverified(opened)
                } finally {
                    opened.fill(0)
                }
            } finally {
                key.fill(0)
            }
        }

        private fun vault_holds_key(key: ByteArray): Boolean =
            session_key_store.get_legacy_keks().orEmpty().any { encoded ->
                val held = decode(encoded) ?: return@any false
                try {
                    held.size == key.size && MessageDigest.isEqual(held, key)
                } finally {
                    held.fill(0)
                }
            }

        override fun reseal_envelope(plaintext: ByteArray): SealedField? {
            val level2_key = LevelTwoEnvelope.write_key(session_key_store)
            if (level2_key != null) {
                try {
                    val sealed = LevelTwoEnvelope.seal_b64(plaintext, level2_key)
                    val reopened = LevelTwoEnvelope.open_b64(sealed, listOf(level2_key)) ?: return null
                    val same = reopened.contentEquals(plaintext)
                    reopened.fill(0)
                    return if (same) SealedField(sealed, LevelTwoEnvelope.marker_b64()) else null
                } finally {
                    level2_key.fill(0)
                }
            }
            val identity_key = session_key_store.get_identity_key()?.takeIf(::is_secret_identity_key) ?: return null
            val key = MessageDigest.getInstance("SHA-256")
                .digest((identity_key + "astermail-envelope-v1").toByteArray(Charsets.UTF_8))
            val nonce = ByteArray(LEGACY_KEY_MATERIAL_NONCE_LENGTH).also { SecureRandom().nextBytes(it) }
            val sealed = try {
                encode(AesGcm.encrypt(key, nonce, plaintext))
            } finally {
                key.fill(0)
            }
            val reopened = open_envelope_strict(sealed, nonce) ?: return null
            val same = reopened.contentEquals(plaintext)
            reopened.fill(0)
            return if (same) SealedField(sealed, encode(nonce)) else null
        }

        override fun classify_metadata(encrypted: String, nonce: String): StoredRecord {
            val set = metadata_key_set()
            val ciphertext = decode(encrypted) ?: return StoredRecord.Unreadable
            val nonce_bytes = decode(nonce) ?: return StoredRecord.Unreadable
            set.keys.forEachIndexed { index, key ->
                val plaintext = runCatching { aes_gcm_decrypt(ciphertext, key, nonce_bytes) }.getOrNull()
                    ?: return@forEachIndexed
                if (index == 0 && set.has_write_key) {
                    plaintext.fill(0)
                    return StoredRecord.Current
                }
                if (index in set.public_indices) {
                    plaintext.fill(0)
                    return StoredRecord.Unreadable
                }
                return legacy_or_unreadable(plaintext)
            }
            return StoredRecord.Unreadable
        }

        override fun reseal_metadata(plaintext: ByteArray): SealedField? {
            val key = metadata_write_key() ?: return null
            val sealed = encrypt_metadata_plaintext(String(plaintext, Charsets.UTF_8), key) ?: return null
            val ciphertext = decode(sealed.first) ?: return null
            val nonce = decode(sealed.second) ?: return null
            val reopened = runCatching { aes_gcm_decrypt(ciphertext, key, nonce) }.getOrNull() ?: return null
            val same = reopened.contentEquals(plaintext)
            reopened.fill(0)
            return if (same) SealedField(sealed.first, sealed.second) else null
        }

        override fun classify_attachment_meta(encrypted: String, nonce: String): StoredRecord {
            val nonce_bytes = decode(nonce) ?: return StoredRecord.Unreadable
            runCatching { decrypt_envelope_current_keys(encrypted, nonce_bytes) }.getOrNull()?.let {
                it.fill(0)
                return StoredRecord.Current
            }
            val opened = runCatching { decrypt_envelope_identity_key(encrypted, nonce_bytes, allow_legacy = true) }
                .recoverCatching { decrypt_envelope_v2(encrypted) ?: throw IllegalStateException() }
                .recoverCatching { decrypt_envelope_pbkdf2(encrypted, allow_legacy = true) }
                .recoverCatching {
                    open_level2_meta(encrypted, nonce_bytes) ?: throw IllegalStateException()
                }
                .getOrNull()
            return verified_meta_or_unreadable(opened)
        }

        private fun verified_meta_or_unreadable(plaintext: ByteArray?): StoredRecord {
            if (plaintext != null &&
                SentEncryptionEvidenceRules.is_legacy_unverified(String(plaintext, Charsets.UTF_8))
            ) {
                plaintext.fill(0)
                return StoredRecord.Unreadable
            }
            return legacy_or_unreadable(plaintext)
        }

        override fun reseal_attachment_meta(plaintext: ByteArray): SealedField? {
            val key = org.astermail.android.crypto.StorageWriteKey.write_key(session_key_store) ?: return null
            try {
                val nonce = ByteArray(LEGACY_KEY_MATERIAL_NONCE_LENGTH).also { SecureRandom().nextBytes(it) }
                val ciphertext = AesGcm.encrypt(key, nonce, plaintext)
                val reopened = runCatching { aes_gcm_decrypt(ciphertext, key, nonce) }.getOrNull() ?: return null
                val same = reopened.contentEquals(plaintext)
                reopened.fill(0)
                return if (same) SealedField(encode(ciphertext), encode(nonce)) else null
            } finally {
                key.fill(0)
            }
        }

        override fun stored_sha256_hex(encrypted: String): String? = LevelTwoEnvelope.stored_sha256_hex(encrypted)

        override fun is_login_salted_envelope(encrypted: String, nonce: String): Boolean {
            val nonce_bytes = decode(nonce) ?: return false
            if (!is_password_marker(nonce_bytes)) return false
            val data = decode(encrypted) ?: return false
            if (data.size < 28) return false
            return session_key_store.is_login_salt(data.sliceArray(0 until 16))
        }
    }

    private fun encrypt_envelope(json: String): Pair<String, String> {
        val level2_key = LevelTwoEnvelope.write_key(session_key_store)
        if (level2_key != null) {
            val plain = json.toByteArray(Charsets.UTF_8)
            try {
                return Pair(LevelTwoEnvelope.seal_b64(plain, level2_key), LevelTwoEnvelope.marker_b64())
            } finally {
                plain.fill(0)
                level2_key.fill(0)
            }
        }
        val passphrase = session_key_store.get_passphrase()
        if (passphrase != null) {
            try {
                val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
                val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
                val key_bytes = PasswordKdf.derive_aes_key(passphrase, salt, PBKDF2_ITERATIONS)
                val ciphertext = AesGcm.encrypt(key_bytes, nonce, json.toByteArray(Charsets.UTF_8))
                key_bytes.fill(0)
                val combined = salt + nonce + ciphertext
                return Pair(
                    android.util.Base64.encodeToString(combined, android.util.Base64.NO_WRAP),
                    android.util.Base64.encodeToString(byteArrayOf(1), android.util.Base64.NO_WRAP),
                )
            } finally {
                passphrase.fill(0)
            }
        }
        if (session_key_store.mail_legacy_retired()) throw IllegalStateException("no key material available")
        val identity_key = session_key_store.get_identity_key()?.takeIf(::is_secret_identity_key)
            ?: throw IllegalStateException("no key material available")
        val material = (identity_key + "astermail-envelope-v1").toByteArray(Charsets.UTF_8)
        val key = MessageDigest.getInstance("SHA-256").digest(material)
        try {
            val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val ciphertext = AesGcm.encrypt(key, nonce, json.toByteArray(Charsets.UTF_8))
            return Pair(
                android.util.Base64.encodeToString(ciphertext, android.util.Base64.NO_WRAP),
                android.util.Base64.encodeToString(nonce, android.util.Base64.NO_WRAP),
            )
        } finally {
            material.fill(0)
            key.fill(0)
        }
    }

    companion object {
        private const val PBKDF2_ITERATIONS = 310000
        private const val LEGACY_KEY_MATERIAL_NONCE_LENGTH = 12
        private const val LEGACY_KEY_MATERIAL_CACHE_PREFIX = "legacy_key_material_"
        private const val max_attachment_base64_chars = 300_000_000
        private val PLACEHOLDER_META_NONCE = ByteArray(12)
        private const val SENT_COPY_ATTACHMENT_MAX_ATTEMPTS = 3
        private const val SENT_DRAFT_SWEEP_KEY = "sent_draft_ids"
        private const val SENT_DRAFT_DELETE_MAX_ATTEMPTS = 3
        private const val SENT_DRAFT_DELETE_RETRY_DELAY_MS = 1_500L
        private const val SENT_COPY_ATTACHMENT_RETRY_DELAY_MS = 1_500L
        const val DEFAULT_ATTACHMENT_CONTENT_TYPE = "application/octet-stream"

        fun is_placeholder_meta_nonce(nonce: ByteArray): Boolean =
            nonce.size == 12 && nonce.all { it == 0.toByte() }

        fun is_sealed_meta_nonce(nonce: ByteArray?): Boolean {
            if (nonce == null || nonce.isEmpty()) return false
            return nonce.any { it != 0.toByte() }
        }

        fun decrypt_sealed_attachment_meta(
            encrypted_meta: String,
            nonce: ByteArray,
            session_key_b64: String?,
        ): AttachmentMeta? {
            if (session_key_b64.isNullOrBlank() || nonce.size != 12) return null
            var key: ByteArray? = null
            var plaintext: ByteArray? = null
            return try {
                key = android.util.Base64.decode(session_key_b64, android.util.Base64.DEFAULT)
                if (key.size != 32) return null
                val ciphertext = android.util.Base64.decode(
                    encrypted_meta,
                    android.util.Base64.DEFAULT,
                )
                plaintext = aes_gcm_decrypt_bytes(ciphertext, key, nonce)
                parse_attachment_meta_json(plaintext)
            } catch (_: Throwable) {
                null
            } finally {
                key?.fill(0)
                plaintext?.fill(0)
            }
        }

        fun envelope_attachment_key(envelope_json: String?, seq_num: Int): String? = runCatching {
            val entries = org.json.JSONObject(envelope_json.orEmpty()).optJSONArray("attachment_keys")
                ?: return null
            (0 until entries.length())
                .mapNotNull { entries.optJSONObject(it) }
                .firstOrNull { it.has("seq") && it.optInt("seq", -1) == seq_num }
                ?.optString("key", "")
                ?.takeIf { android.util.Base64.decode(it, android.util.Base64.DEFAULT).size == 32 }
        }.getOrNull()

        fun parse_attachment_meta_json(plaintext: ByteArray): AttachmentMeta? {
            return try {
                val json = org.json.JSONObject(String(plaintext, Charsets.UTF_8))
                val filename = json.optString("filename", "").ifBlank { null }
                val content_type = json.optString("content_type", "").ifBlank { null }
                val session_key = json.optString("session_key", "")
                if (filename == null && content_type == null && !json.has("session_key")) return null
                AttachmentMeta(
                    filename = filename.orEmpty(),
                    content_type = content_type ?: DEFAULT_ATTACHMENT_CONTENT_TYPE,
                    session_key = session_key,
                    content_id = json.optString("content_id", "").ifBlank { null },
                    is_unverified = json.has(SentEncryptionEvidenceRules.LEGACY_UNVERIFIED_FIELD),
                )
            } catch (_: Throwable) {
                null
            }
        }

        fun server_meta_nonce(envelope_nonce: String): String {
            if (LevelTwoEnvelope.is_marker_b64(envelope_nonce)) return LevelTwoEnvelope.meta_marker_b64()
            val decoded = runCatching {
                android.util.Base64.decode(envelope_nonce, android.util.Base64.DEFAULT)
            }.getOrNull()
            if (decoded != null && decoded.size == 12) return envelope_nonce
            return android.util.Base64.encodeToString(
                PLACEHOLDER_META_NONCE,
                android.util.Base64.NO_WRAP,
            )
        }
        private val ENVELOPE_VERSIONS = listOf(
            "astermail-envelope-v1",
            "astermail-import-v1",
            "astermail-draft-v2",
        )

        private const val SCHEDULED_KEY_VERSION = "astermail-scheduled-v1"

        private val OWN_AUTHORED_ITEM_TYPES = setOf("sent", "draft", "drafts", "scheduled")
        private const val OWN_AUTHORED_PREFS = "aster_own_authored"
        private const val OWN_AUTHORED_MAX_ENTRIES = 20000
        private const val OWN_AUTHORED_PRUNE_EVERY = 256
        private const val SEAL_MARK_PREFS = "aster_sealed_lists"
        private const val SEAL_MARK_MAX_ENTRIES = 50000
        private const val SEAL_MARK_PRUNED_KEY = "pruned_before"
        private const val SEAL_MARK_SINCE_KEY = "marks_since"


        private val ACTIVE_SCHEDULED_STATUSES = setOf("pending", "sending", "failed")
        private const val SCHEDULED_SNAPSHOT_MAX_PAGES = 50
        private const val SCHEDULED_SNAPSHOT_PAGE_SIZE = 100
        private const val SCHEDULED_VOUCHER_SWEEP_MAX_ITEMS = 600L
        private const val SCHEDULED_VOUCHER_SWEEP_MAX_PAGES = 6
        private const val SCHEDULED_VOUCHER_SWEEP_INTERVAL_MS = 30L * 60 * 1000

        fun aes_gcm_decrypt_bytes(
            ciphertext: ByteArray,
            key: ByteArray,
            iv: ByteArray,
            aad: ByteArray? = null,
        ): ByteArray {
            if (iv.size != 12) throw IllegalStateException("invalid gcm nonce length")
            if (key.size != 16 && key.size != 24 && key.size != 32) {
                throw IllegalStateException("invalid aes key length")
            }
            return AesGcm.decrypt(key, iv, ciphertext, aad)
        }

        fun attachment_data_aad(seq_num: Int): ByteArray =
            "aster-attachment-v2|att=$seq_num|part=data".toByteArray(Charsets.UTF_8)

        fun seal_attachment_bytes(
            raw: ByteArray,
            key: ByteArray,
            nonce: ByteArray,
            seq_num: Int,
        ): ByteArray = AesGcm.encrypt(key, nonce, raw, attachment_data_aad(seq_num))

        fun open_attachment_ciphertext(
            ciphertext: ByteArray,
            key: ByteArray,
            nonce: ByteArray,
            seq_num: Int?,
        ): ByteArray {
            if (seq_num != null) return aes_gcm_decrypt_bytes(ciphertext, key, nonce, attachment_data_aad(seq_num))
            return aes_gcm_decrypt_bytes(ciphertext, key, nonce)
        }

        fun decrypt_attachment_bytes(
            encrypted_data_b64: String,
            data_nonce_b64: String,
            session_key_b64: String,
            mail_item_id: String? = null,
            seq_num: Int? = null,
        ): ByteArray {
            if (encrypted_data_b64.length > max_attachment_base64_chars) {
                throw IllegalStateException("attachment payload exceeds the supported size")
            }
            if (mail_item_id != null && seq_num == null) throw AttachmentKeyUnavailableException()
            if (mail_item_id != null && seq_num != null && InboundAttachmentKeyStore.is_sealed(mail_item_id)) {
                val sealed_entry = InboundAttachmentKeyStore.entry(mail_item_id, seq_num)
                    ?: throw AttachmentKeyUnavailableException()
                return decrypt_sealed_attachment_bytes(encrypted_data_b64, data_nonce_b64, sealed_entry, seq_num)
            }
            if (session_key_b64.startsWith(ROW_KEY_MARK)) {
                if (InboundAttachmentKeyStore.is_opened_without_entries(mail_item_id)) {
                    return decrypt_keyed_row_bytes(encrypted_data_b64, data_nonce_b64, session_key_b64, seq_num)
                }
                if (InboundAttachmentKeyStore.key(mail_item_id, seq_num).isNullOrBlank()) {
                    throw AttachmentKeyUnavailableException()
                }
                return decrypt_attachment_bytes(encrypted_data_b64, data_nonce_b64, "", mail_item_id, seq_num)
            }
            val envelope_key_b64 = InboundAttachmentKeyStore.key(mail_item_id, seq_num).orEmpty()
            val resolved_key_b64 = session_key_b64.ifBlank { envelope_key_b64 }
            val key = if (resolved_key_b64.isBlank()) {
                ByteArray(0)
            } else {
                runCatching {
                    android.util.Base64.decode(resolved_key_b64, android.util.Base64.DEFAULT)
                }.getOrDefault(ByteArray(0))
            }
            val stored_unkeyed = is_unencrypted_stored_attachment(data_nonce_b64)
            if (resolved_key_b64.isBlank() && stored_unkeyed &&
                InboundAttachmentKeyStore.is_opened_without_entries(mail_item_id)
            ) {
                val stored = android.util.Base64.decode(encrypted_data_b64, android.util.Base64.DEFAULT)
                if (stored.isNotEmpty()) return stored
            }
            if (key.isEmpty()) throw AttachmentKeyUnavailableException()
            try {
                val ciphertext = android.util.Base64.decode(encrypted_data_b64, android.util.Base64.DEFAULT)
                val nonce = android.util.Base64.decode(data_nonce_b64, android.util.Base64.DEFAULT)
                return try {
                    try {
                        open_attachment_ciphertext(ciphertext, key, nonce, seq_num)
                    } catch (failure: javax.crypto.AEADBadTagException) {
                        if (seq_num == null) throw failure
                        aes_gcm_decrypt_bytes(ciphertext, key, nonce)
                    }
                } catch (failure: java.security.GeneralSecurityException) {
                    val size = InboundAttachmentKeyStore.entry(mail_item_id, seq_num)?.size
                    if (!stored_unkeyed || !is_imported_file(ciphertext, envelope_key_b64, resolved_key_b64, size)) {
                        throw failure
                    }
                    if (!InboundAttachmentKeyStore.is_opened_without_list(mail_item_id)) {
                        throw AttachmentKeyUnavailableException()
                    }
                    ciphertext
                }
            } finally {
                key.fill(0)
            }
        }

        fun sender_may_sign_outbound(from: String, primary_email: String?): Boolean =
            ExternalPgpKeyCodec.is_primary_sender(from, primary_email)

        fun sends_as_primary_for_alias_policy(from: String, primary_email: String?): Boolean {
            val primary = primary_email?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
            val address = from.substringAfterLast('<', from).substringBefore('>').trim().lowercase(java.util.Locale.ROOT)
            if (primary.isEmpty() || address.isEmpty()) return false
            return without_local_dots(address) == without_local_dots(primary)
        }

        private fun without_local_dots(address: String): String {
            val at = address.lastIndexOf('@')
            return if (at < 0) address else address.substring(0, at).replace(".", "") + address.substring(at)
        }

        fun copy_may_carry_signature(from: String, primary_email: String?): Boolean =
            sends_as_primary_for_alias_policy(from, primary_email)

        private fun decrypt_sealed_attachment_bytes(
            encrypted_data_b64: String,
            data_nonce_b64: String,
            entry: InboundAttachmentEntry,
            seq_num: Int,
        ): ByteArray {
            val key = runCatching {
                android.util.Base64.decode(entry.key, android.util.Base64.DEFAULT)
            }.getOrNull() ?: throw AttachmentIntegrityException()
            val plaintext = try {
                val ciphertext = android.util.Base64.decode(encrypted_data_b64, android.util.Base64.DEFAULT)
                val nonce = android.util.Base64.decode(data_nonce_b64, android.util.Base64.DEFAULT)
                try {
                    open_attachment_ciphertext(ciphertext, key, nonce, seq_num)
                } catch (failure: javax.crypto.AEADBadTagException) {
                    if (!entry.sealed || !entry.manifest_verified || entry.sha256?.length != 64 || key.size != 32) {
                        throw failure
                    }
                    aes_gcm_decrypt_bytes(ciphertext, key, nonce)
                }
            } catch (_: Exception) {
                throw AttachmentIntegrityException()
            } finally {
                key.fill(0)
            }
            if (entry.size != null && plaintext.size.toLong() != entry.size) {
                plaintext.fill(0)
                throw AttachmentIntegrityException()
            }
            val expected_digest = entry.sha256
            if (expected_digest != null) {
                val digest = MessageDigest.getInstance("SHA-256").digest(plaintext)
                    .joinToString("") { "%02x".format(it.toInt() and 0xff) }
                if (digest != expected_digest) {
                    plaintext.fill(0)
                    throw AttachmentIntegrityException()
                }
            }
            return plaintext
        }

        private fun decrypt_keyed_row_bytes(
            encrypted_data_b64: String,
            data_nonce_b64: String,
            marked_key: String,
            seq_num: Int?,
        ): ByteArray {
            if (seq_num == null) throw AttachmentKeyUnavailableException()
            val key = runCatching {
                android.util.Base64.decode(marked_key.removePrefix(ROW_KEY_MARK), android.util.Base64.DEFAULT)
            }.getOrNull() ?: throw AttachmentKeyUnavailableException()
            try {
                if (key.size != 32) throw AttachmentKeyUnavailableException()
                val ciphertext = android.util.Base64.decode(encrypted_data_b64, android.util.Base64.DEFAULT)
                val nonce = android.util.Base64.decode(data_nonce_b64, android.util.Base64.DEFAULT)
                val plaintext = try {
                    open_attachment_ciphertext(ciphertext, key, nonce, seq_num)
                } catch (_: javax.crypto.AEADBadTagException) {
                    aes_gcm_decrypt_bytes(ciphertext, key, nonce)
                }
                if (plaintext.isEmpty()) throw AttachmentIntegrityException()
                return plaintext
            } finally {
                key.fill(0)
            }
        }

        private const val ROW_KEY_MARK = "row:"

        fun read_keyed_row_meta(encrypted_meta: String): AttachmentMeta? = runCatching {
            val raw = android.util.Base64.decode(encrypted_meta, android.util.Base64.DEFAULT)
            val json = org.json.JSONObject(String(raw, Charsets.UTF_8))
            val row_key = json.opt("session_key") as? String
            if (row_key.isNullOrBlank() || json.opt("filename") !is String || json.opt("content_type") !is String) {
                return null
            }
            parse_attachment_meta_json(raw)?.copy(
                session_key = ROW_KEY_MARK + row_key,
                is_unverified = true,
                is_plain_details = true,
            )
        }.getOrNull()

        fun read_imported_attachment_meta(encrypted_meta: String): AttachmentMeta? = runCatching {
            val raw = android.util.Base64.decode(encrypted_meta, android.util.Base64.DEFAULT)
            val json = org.json.JSONObject(String(raw, Charsets.UTF_8))
            if (json.opt("session_key") != "" || json.opt("filename") !is String || json.opt("content_type") !is String) {
                return null
            }
            parse_attachment_meta_json(raw)?.copy(is_unverified = true, is_plain_details = true)
        }.getOrNull()

        private fun is_imported_file(stored: ByteArray, envelope_key: String, used_key: String, size: Long?): Boolean =
            stored.isNotEmpty() && envelope_key.isNotBlank() && used_key == envelope_key &&
                (size == null || size == stored.size.toLong())

        fun is_unencrypted_stored_attachment(data_nonce_b64: String): Boolean {
            if (data_nonce_b64.isBlank()) return false
            val nonce = runCatching {
                android.util.Base64.decode(data_nonce_b64, android.util.Base64.DEFAULT)
            }.getOrNull() ?: return false
            return is_placeholder_meta_nonce(nonce)
        }
    }
}

class AttachmentKeyUnavailableException : Exception("attachment key unavailable")

class AttachmentIntegrityException : Exception("attachment differs from the sealed message")

private const val OFFLINE_PREFETCH_LIMIT = 25
private const val OFFLINE_PREFETCH_CONCURRENCY = 2
private const val OFFLINE_PREFETCH_TIMEOUT_MS = 20_000L
internal const val OFFLINE_PREFETCH_SETTLED_MS = 30L * 60 * 1000

internal fun offline_prefetch_key(item: InboxItem): String = "${item.thread_token}:${item.id}"

internal fun offline_prefetch_targets(
    items: List<InboxItem>,
    settled: Map<String, Long>,
    now_ms: Long,
    limit: Int,
    settled_ms: Long = OFFLINE_PREFETCH_SETTLED_MS,
): List<InboxItem> = items.asSequence()
    .filterNot { it.is_undecryptable || it.is_envelope_missing }
    .filter { !it.thread_token.isNullOrBlank() }
    .distinctBy { it.thread_token }
    .take(limit)
    .filterNot { item -> settled[offline_prefetch_key(item)]?.let { now_ms - it < settled_ms } == true }
    .toList()

data class ScopeIds(
    val ids: List<String>,
    val capped: Boolean,
)

data class InboxPage(
    val items: List<InboxItem>,
    val has_more: Boolean,
    val next_cursor: String?,
    val total: Int?,
    val raw_ids: Set<String> = emptySet(),
    val drop_unverified: Boolean = false,
)

class OutboxPayloadException(message: String, cause: Throwable? = null) : Exception(message, cause)

internal fun is_permanent_attachment_failure_cause(err: Throwable?): Boolean {
    var cause = err
    var depth = 0
    while (cause != null && depth < 8) {
        if (cause is java.io.FileNotFoundException) return true
        if (cause is kotlinx.serialization.SerializationException) return true
        if (cause is OutboxPayloadException) return true
        cause = cause.cause
        depth++
    }
    return false
}

internal fun ensure_external_thread_token(existing: String?): String {
    val trimmed = existing?.trim().orEmpty()
    if (trimmed.isNotEmpty()) return trimmed
    val random_bytes = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
    return java.util.Base64.getEncoder().encodeToString(random_bytes)
}

internal fun decode_outbox_recipients(
    json: kotlinx.serialization.json.Json,
    raw: String,
    field: String,
): List<String> =
    try {
        json.decodeFromString<List<String>>(raw)
    } catch (err: Exception) {
        throw OutboxPayloadException("outbox $field unreadable", err)
    }

internal fun is_transient_send_cause(err: Throwable?): Boolean {
    var cause = err
    var depth = 0
    while (cause != null && depth < 8) {
        if (cause is java.io.IOException) return true
        if (cause is kotlinx.coroutines.TimeoutCancellationException) return true
        if (cause is java.util.concurrent.CancellationException) return true
        val message = cause.message.orEmpty()
        if (message.contains("timeout", ignoreCase = true)) return true
        if (message.contains("timed out", ignoreCase = true)) return true
        cause = cause.cause
        depth++
    }
    return false
}

internal fun has_retryable_api_cause(err: Throwable?): Boolean {
    var cause = err
    var depth = 0
    while (cause != null && depth < 8) {
        if (cause is org.astermail.android.api.ApiError.NetworkError) return true
        if (cause is org.astermail.android.api.ApiError.ServerError) return true
        if (cause is org.astermail.android.api.ApiError.RateLimited) return true
        if (cause is org.astermail.android.api.ApiError.UnauthorizedError) return true
        if (cause is org.astermail.android.api.ApiError.UnknownError) return true
        cause = cause.cause
        depth++
    }
    return false
}

private val retryable_forbidden_codes = setOf("CSRF_INVALID", "ORIGIN_NOT_ALLOWED")

internal fun is_server_rejection(err: Throwable): Boolean = when (err) {
    is org.astermail.android.api.ApiError.ValidationError -> true
    is org.astermail.android.api.ApiError.AttachmentTooLarge -> true
    is org.astermail.android.api.ApiError.PlanLimitExceeded -> true
    is org.astermail.android.api.ApiError.PaymentRequired -> true
    is org.astermail.android.api.ApiError.SendQuotaReached -> true
    is org.astermail.android.api.ApiError.StorageQuotaExceeded -> true
    is org.astermail.android.api.ApiError.ForbiddenError -> err.code !in retryable_forbidden_codes
    is MixedRecipientsPasswordException -> true
    is QueuedSendFailedException -> true
    else -> false
}

private const val SENDER_NOT_AUTHORIZED_CODE = "SENDER_NOT_AUTHORIZED"
internal const val ALIAS_SENDING_DISABLED_CODE = "ALIAS_SENDING_DISABLED"

internal fun is_alias_sending_disabled(err: Throwable): Boolean =
    err is org.astermail.android.api.ApiError.ForbiddenError && err.code == ALIAS_SENDING_DISABLED_CODE
private const val GENERIC_FORBIDDEN_CODE = "FORBIDDEN"

private val legacy_sender_refusal_details = setOf(
    "this address is disabled",
    "address hash required for non-primary sender",
    "sending from this domain is not permitted",
    "sender address domain mismatch",
    "alias is disabled",
    "sender address not authorized",
    "domain address is disabled",
)

internal fun is_sender_refusal(err: Throwable): Boolean {
    if (err !is org.astermail.android.api.ApiError.ForbiddenError) return false
    if (err.code == SENDER_NOT_AUTHORIZED_CODE) return true
    return err.code == GENERIC_FORBIDDEN_CODE && err.detail.trim().lowercase() in legacy_sender_refusal_details
}

internal fun server_rejection_cause(err: Throwable?): Throwable? {
    var cause = err
    var depth = 0
    while (cause != null && depth < 8) {
        if (is_server_rejection(cause)) return cause
        cause = cause.cause
        depth++
    }
    return null
}

enum class SendFailureReason(val code: String) {
    POST_QUANTUM("post_quantum"),
    POST_QUANTUM_UNVERIFIED("post_quantum_unverified"),
    IDENTITY_CHANGED("identity_changed"),
    KEY_CHANGED("key_changed"),
    WEAK_PASSWORD("weak_password"),
    ENCRYPTION("encryption"),
    SENDER_REFUSED("sender_refused"),
    SENDING_DISABLED("sending_disabled"),
    SENDING_LIMITED("sending_limited"),
    REJECTED("rejected"),
    CONNECTION("connection"),
    ATTACHMENT("attachment"),
    RECIPIENT_NOT_FOUND("recipient_not_found"),
    ROUTE_CHANGED("route_changed"),
    KEY_UNCONFIRMED("key_unconfirmed"),
    KEY_MISSING("key_missing"),
    KEY_REVIEW("key_review"),
    COMPARISON_REQUIRED("comparison_required"),
    OTHER("other"),
    ;

    companion object {
        fun from_code(code: String?): SendFailureReason = entries.firstOrNull { it.code == code } ?: OTHER
    }
}

data class FailedSendNotice(
    val id: String,
    val subject: String,
    val recipients: List<String>,
    val reason: SendFailureReason,
    val more_count: Int,
    val held_recipients: List<String> = emptyList(),
    val review_fingerprint: String? = null,
    val account: String? = null,
    val review_kind: org.astermail.android.mail.ratchet.AccountKeyReviewKind =
        org.astermail.android.mail.ratchet.AccountKeyReviewKind.UNCONFIRMED,
)

private inline fun has_cause(err: Throwable?, predicate: (Throwable) -> Boolean): Boolean {
    var cause = err
    var depth = 0
    while (cause != null && depth < 8) {
        if (predicate(cause)) return true
        cause = cause.cause
        depth++
    }
    return false
}

internal fun comparison_contact_of(err: Throwable?): String? = generateSequence(err) { it.cause }
    .take(8)
    .filterIsInstance<org.astermail.android.mail.ratchet.RecipientComparisonRequiredException>()
    .firstOrNull()
    ?.recipient

internal fun key_review_of(err: Throwable?): org.astermail.android.mail.ratchet.AccountKeyReviewException? =
    generateSequence(err) { it.cause }
        .take(8)
        .filterIsInstance<org.astermail.android.mail.ratchet.AccountKeyReviewException>()
        .firstOrNull()

internal fun send_failure_reason_for(err: Throwable?): SendFailureReason = when {
    key_review_of(err) != null -> SendFailureReason.KEY_REVIEW
    has_cause(err) { it is RecipientNotOnAsterException } -> SendFailureReason.RECIPIENT_NOT_FOUND
    has_cause(err) { it is org.astermail.android.mail.ratchet.RecipientRouteUnconfirmedException } ->
        SendFailureReason.ROUTE_CHANGED
    has_cause(err) { it is org.astermail.android.mail.ratchet.RecipientKeyUnconfirmedException } ->
        SendFailureReason.KEY_UNCONFIRMED
    has_cause(err) { it is org.astermail.android.mail.ratchet.RecipientKeyMissingException } ->
        SendFailureReason.KEY_MISSING
    has_cause(err) { it is org.astermail.android.mail.ratchet.RecipientComparisonRequiredException } ->
        SendFailureReason.COMPARISON_REQUIRED
    has_cause(err) { it is WeakMessagePasswordException } -> SendFailureReason.WEAK_PASSWORD
    has_cause(err) { it is ExternalKeyChangedException } -> SendFailureReason.KEY_CHANGED
    has_cause(err) { it is ExternalKeyPinUnavailableException } -> SendFailureReason.ENCRYPTION
    has_cause(err) { it is EncryptionRequiredException } -> SendFailureReason.ENCRYPTION
    has_cause(err) {
        it is org.astermail.android.mail.ratchet.PostQuantumUnavailableException &&
            (it.unverified.isNotEmpty() || it.downgraded.isNotEmpty())
    } -> SendFailureReason.POST_QUANTUM_UNVERIFIED
    has_cause(err) { it is org.astermail.android.mail.ratchet.PostQuantumUnavailableException } ->
        SendFailureReason.POST_QUANTUM
    has_cause(err) { it is org.astermail.android.mail.ratchet.RatchetIdentityPinException } ->
        SendFailureReason.IDENTITY_CHANGED
    org.astermail.android.is_sending_limited(err) -> SendFailureReason.SENDING_LIMITED
    has_cause(err) { is_alias_sending_disabled(it) } -> SendFailureReason.SENDING_DISABLED
    has_cause(err) { is_sender_refusal(it) } -> SendFailureReason.SENDER_REFUSED
    server_rejection_cause(err) != null -> SendFailureReason.REJECTED
    is_transient_send_cause(err) || has_retryable_api_cause(err) -> SendFailureReason.CONNECTION
    has_cause(err) { it is AttachmentPrepareException } -> SendFailureReason.ATTACHMENT
    has_cause(err) {
        it is E2eEncryptionException || it is org.astermail.android.mail.ratchet.RatchetEncryptionException
    } -> SendFailureReason.ENCRYPTION
    else -> SendFailureReason.OTHER
}

private val client_send_id_pattern =
    Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

internal fun pending_ack_scope(pending_id: String): String = "pending:$pending_id"

internal fun client_send_id_for(pending_id: String): String? =
    pending_id.takeIf { client_send_id_pattern.matches(it) }

internal fun is_permanent_send_failure_cause(err: Throwable?): Boolean {
    if (has_cause(err) { it is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException }) return false
    if (has_cause(err) { it is ExternalKeyPinUnavailableException }) return false
    if (has_cause(err) { it is org.astermail.android.mail.ratchet.RecipientLookupUnavailableException }) return false
    if (has_cause(err) { it is ExternalKeyChangedException }) return true
    if (has_cause(err) { it is org.astermail.android.mail.ratchet.RecipientRouteUnconfirmedException }) return true
    if (has_cause(err) { it is WeakMessagePasswordException || it is EncryptionRequiredException }) return true
    if (server_rejection_cause(err) != null) return true
    if (is_transient_send_cause(err)) return false
    var cause = err
    var depth = 0
    while (cause != null && depth < 8) {
        if (cause is E2eEncryptionException || cause is AttachmentPrepareException) {
            return !has_retryable_api_cause(err)
        }
        if (cause is org.astermail.android.mail.ratchet.RatchetEncryptionException) return true
        if (cause is org.astermail.android.mail.ratchet.PostQuantumUnavailableException) return true
        if (cause is OutOfMemoryError) return true
        if (cause is org.astermail.android.api.ApiError.ValidationError) return true
        if (cause is org.astermail.android.api.ApiError.AttachmentTooLarge) return true
        if (cause is org.astermail.android.api.ApiError.PlanLimitExceeded) return true
        cause = cause.cause
        depth++
    }
    return false
}
