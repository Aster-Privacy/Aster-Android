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

import org.astermail.android.crypto.PgpSignatureStatus

enum class MessageEncryptionDisplay { END_TO_END_PGP, END_TO_END, UNSIGNED_INTERNAL, IN_TRANSIT }

fun is_internal_received(is_external: Boolean, item_type: String): Boolean =
    !is_external && item_type == "received"

fun pgp_body_end_to_end(
    decrypted: Boolean,
    signature: PgpSignatureStatus,
    is_external: Boolean,
    item_type: String,
): Boolean = decrypted && (signature == PgpSignatureStatus.VALID || !is_internal_received(is_external, item_type))

val ThreadMessage.is_unsigned_internal: Boolean
    get() = is_internal_received(is_external, item_type) &&
        pgp_encrypted &&
        pgp_signature != PgpSignatureStatus.VALID &&
        !is_e2e_encrypted

val ThreadMessage.encryption_display: MessageEncryptionDisplay
    get() = when {
        is_e2e_encrypted && shows_pgp_label -> MessageEncryptionDisplay.END_TO_END_PGP
        is_e2e_encrypted -> MessageEncryptionDisplay.END_TO_END
        is_unsigned_internal -> MessageEncryptionDisplay.UNSIGNED_INTERNAL
        else -> MessageEncryptionDisplay.IN_TRANSIT
    }
