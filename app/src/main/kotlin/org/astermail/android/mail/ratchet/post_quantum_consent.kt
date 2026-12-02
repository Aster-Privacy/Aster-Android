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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

class PostQuantumConsent(
    granted_identities: Map<String, String>,
) : AbstractCoroutineContextElement(PostQuantumConsent) {
    companion object Key : CoroutineContext.Key<PostQuantumConsent>

    val granted_identities: Map<String, String> = granted_identities.entries
        .filter { it.value.isNotBlank() }
        .associate { consent_recipient_key(it.key) to it.value }

    fun covers(recipient_email: String, identity_key: String?): Boolean =
        !identity_key.isNullOrBlank() && granted_identities[consent_recipient_key(recipient_email)] == identity_key

    fun grants(recipient_email: String): Boolean =
        granted_identities.containsKey(consent_recipient_key(recipient_email))
}

const val NO_BUNDLE_IDENTITY: String = "none"

internal fun consent_recipient_key(recipient_email: String): String =
    recipient_email.trim().lowercase(java.util.Locale.ROOT)

internal suspend fun current_post_quantum_consent(): PostQuantumConsent? =
    currentCoroutineContext()[PostQuantumConsent]

internal fun post_quantum_refusals(
    unsigned_identities: Map<String, String?>,
    allow_non_post_quantum: Boolean,
    consent: PostQuantumConsent?,
): List<String> {
    if (!allow_non_post_quantum) return unsigned_identities.keys.toList()
    if (consent == null) return unsigned_identities.keys.toList()
    return unsigned_identities.filterNot { (recipient, identity) -> consent.covers(recipient, identity) }.keys.toList()
}

private val consent_json = Json { ignoreUnknownKeys = true }

private val consent_serializer = MapSerializer(String.serializer(), String.serializer())

fun encode_post_quantum_consent(granted_identities: Map<String, String>): String =
    consent_json.encodeToString(consent_serializer, granted_identities)

fun post_quantum_consent_from_row(allow_non_post_quantum: Boolean, consent_json_value: String?): PostQuantumConsent? {
    if (!allow_non_post_quantum) return null
    val granted = consent_json_value?.let {
        runCatching { consent_json.decodeFromString(consent_serializer, it) }.getOrNull()
    }.orEmpty()
    return PostQuantumConsent(granted)
}
