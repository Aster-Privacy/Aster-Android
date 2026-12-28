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

package org.astermail.android.settings

import androidx.annotation.StringRes
import org.astermail.android.R

private const val ALIAS_MIN_LENGTH = 3
private const val ALIAS_MAX_LENGTH = 64

private val alias_local_part_pattern = Regex("^[a-z0-9]([a-z0-9._-]*[a-z0-9])?$")
private val digits_only_pattern = Regex("^[0-9]+$")

enum class AliasLocalPartError(@StringRes val message_res: Int) {
    too_short(R.string.create_alias_too_short),
    too_long(R.string.create_alias_too_long),
    invalid_chars(R.string.create_alias_invalid_chars),
    consecutive_dots(R.string.create_alias_consecutive_dots),
    numeric_only(R.string.create_alias_numeric_only),
}

fun alias_local_part_min_length(is_custom_domain: Boolean, short_aliases_allowed: Boolean): Int =
    if (is_custom_domain || short_aliases_allowed) 1 else ALIAS_MIN_LENGTH

fun alias_local_part_error(local_part: String, min_length: Int): AliasLocalPartError? = when {
    local_part.length < min_length -> AliasLocalPartError.too_short
    local_part.length > ALIAS_MAX_LENGTH -> AliasLocalPartError.too_long
    !local_part.matches(alias_local_part_pattern) -> AliasLocalPartError.invalid_chars
    local_part.contains("..") -> AliasLocalPartError.consecutive_dots
    local_part.matches(digits_only_pattern) -> AliasLocalPartError.numeric_only
    else -> null
}
