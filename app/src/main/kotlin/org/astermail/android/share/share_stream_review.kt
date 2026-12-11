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

package org.astermail.android.share

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class share_stream_verdict { allowed, refused, needs_owner_check }

fun share_stream_verdict_for(
    scheme: String?,
    authority: String?,
    caller: ShareCallerContext,
    caller_access: ShareCallerAccess,
): share_stream_verdict {
    val allowed_for = { owned: Boolean -> is_share_stream_allowed(scheme, authority, caller, caller_access, owned) }
    return when {
        allowed_for(true) -> share_stream_verdict.allowed
        !allowed_for(false) -> share_stream_verdict.refused
        else -> share_stream_verdict.needs_owner_check
    }
}

suspend fun drop_owned_streams(
    payload: SharePayload,
    unresolved: Set<Uri>,
    owns_row: (Uri) -> Boolean,
): SharePayload? {
    val kept = withContext(Dispatchers.IO) {
        payload.stream_uris.filterNot { it in unresolved && owns_row(it) }
    }
    return payload.copy(stream_uris = kept).takeIf { !it.is_empty }
}
