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

package org.astermail.android.auth

import java.text.Normalizer
import org.astermail.android.api.ApiError
import org.astermail.android.api.CAPTCHA_FAILED_CODE

object PasswordForms {
    fun of(typed: String): List<String> =
        listOf(
            typed,
            Normalizer.normalize(typed, Normalizer.Form.NFC),
            Normalizer.normalize(typed, Normalizer.Form.NFD),
        ).distinct()

    suspend fun <T> first_accepted(typed: String, attempt: suspend (String) -> Result<T>): Result<T> =
        first_accepted(typed, null, null) { form, _ -> attempt(form) }

    suspend fun <T> first_accepted(
        typed: String,
        captcha_token: String?,
        fresh_captcha: (suspend () -> String?)?,
        attempt: suspend (String, String?) -> Result<T>,
    ): Result<T> {
        val forms = of(typed)
        val first = attempt(forms.first(), captcha_token)
        if (first.exceptionOrNull() !is ApiError.InvalidCredentials) return first
        for (form in forms.drop(1)) {
            val token = if (captcha_token == null) {
                null
            } else {
                fresh_captcha?.invoke()?.takeIf { it.isNotBlank() } ?: return first
            }
            val next = attempt(form, token)
            val cause = next.exceptionOrNull() ?: return next
            if (cause is ApiError.ForbiddenError && cause.code == CAPTCHA_FAILED_CODE) return first
            if (cause !is ApiError.InvalidCredentials) return next
        }
        return first
    }
}
