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

package org.astermail.android.ui.mail

import org.astermail.android.api.preferences.UserPreferences
import org.astermail.android.security.PhishingLevel
import org.astermail.android.security.SenderTrust
import org.astermail.android.security.SenderTrustMessage
import org.astermail.android.security.sender_organization_domain

internal const val MAX_TRUSTED_IMAGE_DOMAINS = 500

internal data class ImageDomainDecision(
    val domain: String? = null,
    val loads_images: Boolean = false,
)

internal fun image_domain_of(address: String?): String? =
    sender_organization_domain(address)?.takeUnless { is_personal_mail_domain(it) }

internal fun sanitize_trusted_image_domains(domains: List<String>): List<String> =
    domains.asSequence()
        .mapNotNull { image_domain_of("a@$it") }
        .distinct()
        .take(MAX_TRUSTED_IMAGE_DOMAINS)
        .toList()

internal fun usable_trusted_image_domains(
    preferences: UserPreferences?,
    lockdown: Boolean,
    low_network: Boolean,
    is_spam: Boolean,
): List<String>? {
    if (preferences == null || lockdown || low_network || is_spam) return null
    if (effective_remote_image_mode(preferences) != REMOTE_IMAGES_ASK) return null
    return sanitize_trusted_image_domains(preferences.trusted_image_domains)
}

private fun is_authenticated(message: SenderTrustMessage): Boolean {
    if (message.is_external == false) return message.sender_verification != "invalid"
    return message.dmarc_result?.trim().equals("pass", ignoreCase = true) && message.sender_aligned == true
}

private fun shows_actual_sender(message: SenderTrustMessage): Boolean {
    val shown = message.display_sender_email ?: message.sender_email
    return shown?.trim().equals(message.sender_email?.trim(), ignoreCase = true)
}

private fun has_no_warning(trust: SenderTrust): Boolean =
    trust.warning == null && trust.contact_notice == null && trust.reply_to == null

internal fun decide_image_domain(
    message: SenderTrustMessage?,
    trust: SenderTrust?,
    contacts_ready: Boolean,
    has_other_warning: Boolean,
    content_level: PhishingLevel?,
    trusted_domains: List<String>?,
): ImageDomainDecision {
    if (message == null || trust == null || trusted_domains == null) return ImageDomainDecision()
    val is_clear = contacts_ready &&
        !has_other_warning &&
        content_level == PhishingLevel.safe &&
        has_no_warning(trust) &&
        shows_actual_sender(message) &&
        is_authenticated(message)
    val domain = if (is_clear) image_domain_of(message.sender_email) else null
    return ImageDomainDecision(domain, domain != null && domain in trusted_domains)
}
