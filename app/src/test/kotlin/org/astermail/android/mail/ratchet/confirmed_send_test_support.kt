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

import kotlinx.coroutines.withContext

suspend fun RatchetEncryptor.encrypt_confirmed(
    sender_email: String,
    recipients: List<String>,
    body: String,
    allow_non_post_quantum: Boolean = false,
    without_one_time: Boolean = false,
    granted_identities: Map<String, String>? = null,
): String? {
    if (!allow_non_post_quantum) {
        return encrypt_envelope(sender_email, recipients, body, false, without_one_time)
    }
    val consent = PostQuantumConsent(
        granted_identities ?: run {
            check_post_quantum_coverage(sender_email, recipients)
            post_quantum_consent_for(sender_email, recipients)
        },
    )
    return withContext(consent) {
        encrypt_envelope(sender_email, recipients, body, true, without_one_time)
    }
}
