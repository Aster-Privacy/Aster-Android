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

import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.astermail.android.api.send.ExternalAttachmentPayload
import org.astermail.android.crypto.PgpSignatureStatus
import org.json.JSONArray
import org.json.JSONObject

internal data class SealedAddress(val name: String, val email: String)

internal data class SealedMessageDetails(
    val from_name: String,
    val to: List<SealedAddress>,
    val cc: List<SealedAddress>,
    val sent_at: String,
)

internal const val SEALED_DETAILS_VERSION = 1

private const val MAX_SEALED_NAME_LENGTH = 256
private const val MAX_SEALED_EMAIL_LENGTH = 320
private const val MAX_SEALED_ADDRESSES = 1000

private val SEALED_CONTROL_CHARACTERS = Regex("[\u0000-\u001f\u007f]")
private val SEALED_WRAPPING_QUOTES = Regex("^\"(.*)\"$")
private const val SEALED_PATTERN_SPACE = " \t\n\u000B\u000C\r"
private const val SEALED_LINE_ENDS = "\n\r\u0085\u2028\u2029"

private val SEALED_INSTANT_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).withZone(ZoneOffset.UTC)

private fun clean_sealed_name(value: String): String {
    val unquoted = SEALED_CONTROL_CHARACTERS.replace(value, " ").trim()
        .replace(SEALED_WRAPPING_QUOTES, "$1")
        .trim()
    return unquoted.take(MAX_SEALED_NAME_LENGTH)
}

private fun split_angle_address(entry: String): Pair<String, String>? {
    val body = if (entry.isNotEmpty() && entry.last() in "\u0085\u2028\u2029") entry.dropLast(1) else entry
    val close = body.indexOfLast { it !in SEALED_PATTERN_SPACE }
    if (close < 0 || body[close] != '>') return null
    val open = body.lastIndexOf('<', close - 1)
    if (open < 0) return null
    val address = body.substring(open + 1, close)
    if (address.isEmpty() || address.indexOf('>') >= 0) return null
    val name = body.substring(0, open).trim { it in SEALED_PATTERN_SPACE }
    if (name.any { it in SEALED_LINE_ENDS }) return null
    return name to address
}

private fun to_sealed_address(entry: String): SealedAddress? {
    val angled = split_angle_address(entry)
    val email = (angled?.second ?: entry).trim()
    if (email.isEmpty() || email.length > MAX_SEALED_EMAIL_LENGTH) return null
    return SealedAddress(angled?.let { clean_sealed_name(it.first) }.orEmpty(), email)
}

private fun to_sealed_addresses(entries: List<String>): List<SealedAddress> =
    entries.mapNotNull { to_sealed_address(it) }.take(MAX_SEALED_ADDRESSES)

private fun parse_sealed_instant(value: String): Instant? {
    val text = value.trim()
    if (text.isEmpty()) return null
    return runCatching { Instant.parse(text) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()
}

private fun format_sealed_instant(instant: Instant): String = SEALED_INSTANT_FORMAT.format(instant)

internal fun sealed_sender_name(
    chosen_name: String?,
    sender_alias_hash: String?,
    account_name: String?,
): String {
    if (!chosen_name.isNullOrEmpty()) return chosen_name
    return if (sender_alias_hash.isNullOrEmpty()) account_name.orEmpty() else ""
}

internal fun build_sealed_details(
    from_name: String?,
    to: List<String>,
    cc: List<String>,
    sent_at: String? = null,
    now: Instant = Instant.now(),
): SealedMessageDetails = SealedMessageDetails(
    from_name = clean_sealed_name(from_name.orEmpty()),
    to = to_sealed_addresses(to),
    cc = to_sealed_addresses(cc),
    sent_at = format_sealed_instant(sent_at?.let { parse_sealed_instant(it) } ?: now),
)

private fun serialize_sealed_addresses(addresses: List<SealedAddress>): JSONArray {
    val result = JSONArray()
    for (address in addresses) {
        result.put(JSONObject().apply {
            put("name", address.name)
            put("email", address.email)
        })
    }
    return result
}

internal fun serialize_sealed_details(details: SealedMessageDetails): JSONObject = JSONObject().apply {
    put("v", SEALED_DETAILS_VERSION)
    put("from_name", details.from_name)
    put("to", serialize_sealed_addresses(details.to))
    put("cc", serialize_sealed_addresses(details.cc))
    put("sent_at", details.sent_at)
}

private fun parse_sealed_addresses(value: Any?): List<SealedAddress>? {
    if (value !is JSONArray || value.length() > MAX_SEALED_ADDRESSES) return null
    val addresses = ArrayList<SealedAddress>(value.length())
    for (index in 0 until value.length()) {
        val entry = value.opt(index) as? JSONObject ?: return null
        val email = entry.opt("email") as? String ?: return null
        if (email.isBlank() || email.length > MAX_SEALED_EMAIL_LENGTH) return null
        val name = when (val raw_name = entry.opt("name")) {
            null -> ""
            is String -> raw_name
            else -> return null
        }
        addresses.add(SealedAddress(clean_sealed_name(name), email.trim()))
    }
    return addresses
}

internal fun parse_sealed_details(value: Any?): SealedMessageDetails? {
    if (value !is JSONObject) return null
    val version = value.opt("v") as? Number ?: return null
    if (version.toDouble() != SEALED_DETAILS_VERSION.toDouble()) return null
    val from_name = value.opt("from_name") as? String ?: return null
    val sent_at = value.opt("sent_at") as? String ?: return null
    val instant = parse_sealed_instant(sent_at) ?: return null
    val to = parse_sealed_addresses(value.opt("to")) ?: return null
    val cc = parse_sealed_addresses(value.opt("cc")) ?: return null
    return SealedMessageDetails(
        from_name = clean_sealed_name(from_name),
        to = to,
        cc = cc,
        sent_at = format_sealed_instant(instant),
    )
}

internal fun build_subject_bundle_text(
    subject: String,
    body: String,
    details: SealedMessageDetails?,
    attachment_manifest: JSONArray? = null,
): String {
    val existing = extract_subject_bundle(body)
    return ASTER_SUBJECT_BUNDLE_PREFIX + JSONObject().apply {
        put("s", subject.ifBlank { existing.subject.orEmpty() })
        put("b", existing.body)
        put("attachment_manifest", attachment_manifest ?: JSONArray())
        if (details != null) put("details", serialize_sealed_details(details))
    }.toString()
}

internal const val SEALED_ATTACHMENT_DEFAULT_CONTENT_TYPE = "application/octet-stream"

internal class SealedAttachmentPlan(
    val session_keys: List<ByteArray>,
    val manifest: JSONArray,
) {
    fun key_for(seq: Int): ByteArray = session_keys[seq].copyOf()

    fun wipe() {
        for (key in session_keys) key.fill(0)
    }
}

private fun sealed_sha256_hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

private fun sent_file_key(seed: ByteArray, seq: Int, sha256: String): ByteArray =
    org.astermail.android.crypto.storage_rotation.hkdf_sha256(
        seed,
        ByteArray(0),
        "aster-sent-file-v1|att=$seq|sha256=$sha256".toByteArray(Charsets.UTF_8),
    )

internal fun plan_sealed_attachments(
    attachments: List<ExternalAttachmentPayload>,
    decode: (String) -> ByteArray,
    random: SecureRandom = SecureRandom(),
    sent_file_seed: ByteArray? = null,
): SealedAttachmentPlan? {
    if (attachments.isEmpty()) return null
    val session_keys = ArrayList<ByteArray>(attachments.size)
    val manifest = JSONArray()
    for ((seq, attachment) in attachments.withIndex()) {
        val raw = decode(attachment.data)
        val sha256 = sealed_sha256_hex(raw)
        val key = if (sent_file_seed != null) {
            sent_file_key(sent_file_seed, seq, sha256)
        } else {
            ByteArray(32).also { random.nextBytes(it) }
        }
        session_keys.add(key)
        manifest.put(JSONObject().apply {
            put("seq", seq)
            put("key", java.util.Base64.getEncoder().encodeToString(key))
            put("size", raw.size.toLong())
            put("sha256", sha256)
            put("filename", attachment.filename)
            put("content_type", attachment.content_type.ifBlank { SEALED_ATTACHMENT_DEFAULT_CONTENT_TYPE })
            attachment.content_id?.takeIf { it.isNotEmpty() }?.let { put("content_id", it) }
            put("is_inline", attachment.content_id != null)
        })
        raw.fill(0)
    }
    return SealedAttachmentPlan(session_keys, manifest)
}

internal fun carries_sealed_details(
    ratchet_decrypted: Boolean,
    is_unauthenticated: Boolean,
    is_unconfirmed_sender: Boolean,
): Boolean = ratchet_decrypted && !is_unauthenticated && !is_unconfirmed_sender

internal fun carries_signed_details(
    text_signature: PgpSignatureStatus?,
    is_unauthenticated: Boolean,
    is_unconfirmed_sender: Boolean,
): Boolean = text_signature == PgpSignatureStatus.VALID && !is_unauthenticated && !is_unconfirmed_sender

internal fun signed_details_left_out(
    text_signature: PgpSignatureStatus?,
    bundle: SubjectBundle,
    applied: SealedMessageDetails?,
): Boolean = text_signature == PgpSignatureStatus.VALID && applied == null &&
    (bundle.details != null || bundle.details_unusable)

internal fun DecryptedEnvelope.with_sealed_details(
    details: SealedMessageDetails?,
    sealed_subject: String? = null,
): DecryptedEnvelope {
    if (details == null) return this
    return copy(
        subject = sealed_subject ?: subject,
        raw_headers = raw_headers.filterNot { it.first.trim().equals("reply-to", ignoreCase = true) },
        from_name = details.from_name.ifBlank { from_email.substringBefore('@').ifBlank { from_email } },
        to = details.to.map { it.name to it.email },
        cc = details.cc.map { it.name to it.email },
        sent_at = details.sent_at,
        details_sealed = true,
    )
}
