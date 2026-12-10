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

import org.astermail.android.security.SenderTrust

internal const val SENDER_LOGO_MIN_PX = 16
internal const val SENDER_LOGO_CACHE_VERSION = 3
internal const val sender_logo_padding_ratio = 0.14f

private val personal_mail_domains = setOf(
    "gmail.com", "googlemail.com", "outlook.com", "msn.com", "windowslive.com", "passport.com",
    "ymail.com", "rocketmail.com", "aol.com", "aim.com", "icloud.com", "me.com", "mac.com",
    "proton.me", "protonmail.com", "protonmail.ch", "pm.me",
    "tutanota.com", "tutanota.de", "tutamail.com", "tuta.io", "tuta.com", "keemail.me",
    "web.de", "mail.com", "email.com", "zoho.com", "zohomail.com", "zohomail.eu",
    "ya.ru", "mail.ru", "inbox.ru", "bk.ru", "list.ru",
    "qq.com", "163.com", "126.com", "yeah.net", "sina.com",
    "naver.com", "daum.net", "hanmail.net",
    "fastmail.com", "fastmail.fm", "hey.com", "posteo.de", "posteo.net", "mailbox.org",
    "mailfence.com", "startmail.com", "disroot.org", "riseup.net",
    "comcast.net", "verizon.net", "att.net", "sbcglobal.net", "bellsouth.net", "cox.net",
    "charter.net", "earthlink.net", "optonline.net",
    "orange.fr", "wanadoo.fr", "free.fr", "laposte.net", "sfr.fr",
    "libero.it", "virgilio.it", "tiscali.it", "alice.it",
    "t-online.de", "freenet.de", "seznam.cz", "wp.pl", "o2.pl", "interia.pl", "onet.pl",
    "rediffmail.com", "btinternet.com", "sky.com", "virginmedia.com", "ntlworld.com",
    "bigpond.com", "shaw.ca", "rogers.com", "sympatico.ca",
    "uol.com.br", "bol.com.br", "terra.com.br",
)

private val personal_mail_any_suffix_labels = setOf("outlook", "hotmail", "live", "yahoo", "gmx", "yandex")

private val generic_public_suffixes = setOf("com", "net", "org", "info", "biz")

private val public_suffix_second_levels = setOf(
    "co", "com", "net", "org", "gov", "edu", "ac", "or", "ne", "go", "gob", "mil", "sch", "web", "my", "nom", "ltd", "plc",
)

private val domain_label_pattern = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?$")

private fun is_public_suffix(labels: List<String>): Boolean {
    if (labels.isEmpty() || labels.any { !domain_label_pattern.matches(it) }) return false
    val country = labels.last()
    return when (labels.size) {
        1 -> country in generic_public_suffixes || (country.length == 2 && country.all { it in 'a'..'z' })
        2 -> country.length == 2 && labels[0] in public_suffix_second_levels
        else -> false
    }
}

internal fun is_personal_mail_domain(domain: String): Boolean {
    val host = domain.trim().trimEnd('.').lowercase()
    if (host.isEmpty() || !host.contains('.')) return false
    val labels = host.split(".")
    if (labels.any { it.isEmpty() }) return false
    for (start in labels.indices) {
        val candidate = labels.subList(start, labels.size)
        if (candidate.size < 2) break
        if (candidate.joinToString(".") in personal_mail_domains) return true
        if (candidate[0] in personal_mail_any_suffix_labels && is_public_suffix(candidate.drop(1))) return true
    }
    return false
}

internal fun sender_logo_large_enough(width: Int, height: Int): Boolean =
    width >= SENDER_LOGO_MIN_PX && height >= SENDER_LOGO_MIN_PX

internal fun crisp_logo_scale(width: Int, height: Int, box_px: Float): Int? {
    if (width <= 0 || height <= 0 || !(box_px > 0f)) return null
    val longest = maxOf(width, height)
    if (longest >= box_px) return null
    return maxOf(1, kotlin.math.floor(box_px / longest).toInt())
}

internal fun sender_logo_disk_key(root_domain: String): String =
    "favicon:v$SENDER_LOGO_CACHE_VERSION:$root_domain"

internal fun trust_allows_sender_logo(trust: SenderTrust?): Boolean =
    trust == null || (trust.show_identity_marks && trust.warning == null)

internal fun sender_logo_drawable_size(drawable: android.graphics.drawable.Drawable?): Pair<Int, Int>? {
    val bitmap = (drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return null
    return bitmap.width to bitmap.height
}

internal fun sender_logo_plate(tone: LogoTone?): androidx.compose.ui.graphics.Color =
    if (tone == LogoTone.light) logo_dark_backdrop else androidx.compose.ui.graphics.Color.White
