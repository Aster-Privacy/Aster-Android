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

package org.astermail.android.ui.upgrade

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.astermail.android.R

internal const val SPECIAL_OFFER_COPY_DEFAULT_PERCENT_OFF = 50
internal const val SPECIAL_OFFER_COPY_DEFAULT_DURATION_MONTHS = 12

internal data class special_offer_text(
    @StringRes val res: Int,
    val args: List<Int> = emptyList(),
)

internal fun special_offer_headline(
    theme: special_offer_theme,
    percent_off: Int,
    months: Int,
): special_offer_text = when (theme) {
    special_offer_theme.black_friday ->
        special_offer_text(R.string.special_offer_black_friday_title, listOf(percent_off, months))
    special_offer_theme.holiday ->
        special_offer_text(R.string.special_offer_holiday_title, listOf(percent_off, months))
    special_offer_theme.legacy ->
        if (percent_off == SPECIAL_OFFER_COPY_DEFAULT_PERCENT_OFF && months == SPECIAL_OFFER_COPY_DEFAULT_DURATION_MONTHS) {
            special_offer_text(R.string.special_offer_title)
        } else {
            special_offer_text(R.string.special_offer_terms, listOf(percent_off, months))
        }
}

@Composable
internal fun special_offer_text.resolve(): String =
    if (args.isEmpty()) stringResource(res) else stringResource(res, *args.toTypedArray())
