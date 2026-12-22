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

package org.astermail.android.api.preferences

internal const val TRUSTED_IMAGE_DOMAINS_KEY = "trusted_image_domains"

fun rebase_trusted_image_domains(
    server: List<String>,
    baseline: List<String>?,
    local: List<String>,
): List<String> {
    if (baseline == null) return server.distinct()
    val before = baseline.toSet()
    val now = local.toSet()
    return (server.filter { it in now || it !in before } + local.filter { it !in before }).distinct()
}
