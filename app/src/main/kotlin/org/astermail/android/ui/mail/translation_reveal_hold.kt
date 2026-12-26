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

internal const val TRANSLATION_HOLD_LIMIT_MS = 4000L

internal val local_body_reveal_hold =
    androidx.compose.runtime.staticCompositionLocalOf<((Boolean) -> Unit)?> { null }

internal fun translation_reveal_pending(
    enabled: Boolean,
    detection_done: Boolean,
    translating: Boolean,
    awaiting_translated_paint: Boolean,
    expired: Boolean,
): Boolean = enabled && !expired && (!detection_done || translating || awaiting_translated_paint)
