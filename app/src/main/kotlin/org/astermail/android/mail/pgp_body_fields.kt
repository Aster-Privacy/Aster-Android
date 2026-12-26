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

import org.astermail.android.crypto.PgpDecryptionResult
import org.astermail.android.crypto.PgpSignatureStatus
import org.astermail.android.mail.ratchet.RatchetIdentityPinRules
import org.astermail.android.mail.ratchet.SavedKeyCheck

data class PgpBodyFields(
    val body_text: String,
    val body_html: String?,
    val pgp_encrypted: Boolean,
    val pgp_signature: PgpSignatureStatus,
    val text_signature: PgpSignatureStatus? = null,
    val signed_mime: Boolean = false,
    val sender_email: String? = null,
    val subject: String? = null,
    val signed_sender_name: String? = null,
    val separate_signed_html: Boolean = false,
)

private const val PGP_ARMOR_PREFIX = "-----BEGIN PGP"

private enum class ShownParts { TEXT, HTML, BOTH }

private fun carries_subject_bundle(text: String): Boolean = extract_subject_bundle(text).body != text

private fun choose_shown_parts(
    text: String,
    text_signature: PgpSignatureStatus,
    html: String,
    html_signature: PgpSignatureStatus,
): ShownParts {
    val text_verified = text_signature == PgpSignatureStatus.VALID
    val html_verified = html_signature == PgpSignatureStatus.VALID
    return when {
        text_verified && !html_verified -> ShownParts.TEXT
        html_verified && !text_verified -> ShownParts.HTML
        !text_verified || text == html -> ShownParts.BOTH
        carries_subject_bundle(text) -> ShownParts.TEXT
        carries_subject_bundle(html) -> ShownParts.HTML
        else -> ShownParts.BOTH
    }
}

private fun shown_signature(
    parts: List<PgpSignatureStatus>,
    shown: List<PgpSignatureStatus>,
    envelope_signature: PgpSignatureStatus,
): PgpSignatureStatus = when {
    shown.isEmpty() -> envelope_signature
    PgpSignatureStatus.INVALID in parts || envelope_signature == PgpSignatureStatus.INVALID -> PgpSignatureStatus.INVALID
    else -> shown.reduce(::merge_pgp_signature)
}

fun settle_sender_signature(
    result: PgpDecryptionResult?,
    saved_key_check: () -> SavedKeyCheck?,
    is_own_signature: () -> Boolean,
): PgpDecryptionResult? {
    if (result == null || result.signature != PgpSignatureStatus.VALID) return result
    if (RatchetIdentityPinRules.signature_trusted(saved_key_check())) return result
    if (is_own_signature()) return result
    return result.copy(signature = PgpSignatureStatus.UNVERIFIED)
}

fun resolve_pgp_body_fields(
    fields: PgpBodyFields,
    decrypt: (String) -> PgpDecryptionResult?,
): PgpBodyFields {
    var body_text = fields.body_text
    var body_html = fields.body_html
    var pgp_encrypted = fields.pgp_encrypted
    var text_signature: PgpSignatureStatus? = null
    var html_signature: PgpSignatureStatus? = null

    var text_pgp_decrypted = false
    if (body_starts_with(body_text, PGP_ARMOR_PREFIX)) {
        val result = decrypt(body_text)
        val plaintext = result?.plaintext
        if (result != null && plaintext != null) {
            body_text = plaintext
            pgp_encrypted = true
            text_signature = result.signature
            text_pgp_decrypted = true
        }
    }
    val html_armor = body_html
        ?.takeIf { !body_starts_with(it, PGP_ARMOR_PREFIX) }
        ?.takeIf { text_pgp_decrypted || !is_quoted_inline_pgp(body_text, it) }
        ?.let { inline_pgp_html_armor(it) }
    if (html_armor != null) {
        if (text_pgp_decrypted) {
            body_html = null
        } else {
            val result = decrypt(html_armor)
            val plaintext = result?.plaintext
            if (result != null && plaintext != null) {
                body_text = plaintext
                body_html = null
                pgp_encrypted = true
                text_signature = result.signature
            }
        }
    }
    var html_pgp_decrypted = false
    val armored_html = body_html
    if (armored_html != null && body_starts_with(armored_html, PGP_ARMOR_PREFIX)) {
        val result = decrypt(armored_html)
        val plaintext = result?.plaintext
        if (result != null && plaintext != null) {
            body_html = plaintext
            pgp_encrypted = true
            html_signature = result.signature
            html_pgp_decrypted = true
        }
    }
    val part_signatures = listOfNotNull(text_signature, html_signature)
    val opened_text_signature = text_signature
    val opened_html_signature = html_signature
    val opened_html = body_html
    if (opened_text_signature != null && opened_html_signature != null && opened_html != null) {
        when (choose_shown_parts(body_text, opened_text_signature, opened_html, opened_html_signature)) {
            ShownParts.TEXT -> {
                html_signature = null
                html_pgp_decrypted = false
            }
            ShownParts.HTML -> {
                text_signature = null
                text_pgp_decrypted = false
            }
            ShownParts.BOTH -> Unit
        }
    }
    var pgp_signature = shown_signature(
        part_signatures,
        listOfNotNull(text_signature, html_signature),
        fields.pgp_signature,
    )
    if (text_pgp_decrypted && !html_pgp_decrypted) {
        body_html = null
    }
    val decrypted_html = body_html
    if (html_pgp_decrypted && !text_pgp_decrypted && decrypted_html != null) {
        if (MimeParser.looks_like_mime(decrypted_html)) {
            body_text = decrypted_html
            body_html = null
            text_signature = html_signature
        } else if (carries_subject_bundle(decrypted_html)) {
            body_text = decrypted_html
            text_signature = html_signature
        } else {
            body_text = html_to_plain_text(decrypted_html)
        }
    }
    val text_verified = text_signature == PgpSignatureStatus.VALID
    val signed_mime = text_verified && MimeParser.looks_like_mime(body_text)
    if (text_verified && fields.sender_email != null && signed_from_differs(body_text, fields.sender_email)) {
        text_signature = PgpSignatureStatus.UNVERIFIED
        if (pgp_signature == PgpSignatureStatus.VALID) pgp_signature = PgpSignatureStatus.UNVERIFIED
    }
    val separate_signed_html = text_pgp_decrypted && html_pgp_decrypted && body_html != body_text
    val covered_name = if (signed_mime && text_signature == PgpSignatureStatus.VALID) {
        signed_headers_cover(body_text, fields.sender_email, fields.subject)
    } else {
        null
    }
    return PgpBodyFields(
        body_text,
        body_html,
        pgp_encrypted,
        pgp_signature,
        text_signature,
        signed_mime,
        signed_sender_name = covered_name,
        separate_signed_html = separate_signed_html,
    )
}

fun is_body_still_encrypted(body_text: String, body_html: String?): Boolean {
    if (body_starts_with(body_text, PGP_ENCRYPTED_MESSAGE_HEADER)) return true
    if (is_encrypted_mime(body_text)) return true
    if (body_html == null) return false
    if (body_starts_with(body_html, PGP_ENCRYPTED_MESSAGE_HEADER) || is_encrypted_mime(body_html)) return true
    return !is_quoted_inline_pgp(body_text, body_html) && inline_pgp_html_armor(body_html) != null
}

private fun is_encrypted_mime(body: String): Boolean =
    MimeParser.looks_like_mime(body) && body.contains("multipart/encrypted", ignoreCase = true)

fun pgp_placeholder_envelope_of(
    subject: String,
    body_text: String,
    is_encrypted_armor: Boolean,
): DecryptedEnvelope = DecryptedEnvelope(
    subject = subject,
    body_text = body_text,
    body_html = null,
    from_name = "",
    from_email = "",
    to = emptyList(),
    cc = emptyList(),
    sent_at = null,
    pgp_encrypted = false,
    is_pgp_placeholder = is_encrypted_armor,
)
