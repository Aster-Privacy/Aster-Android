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

const val NEW_SIGNUP_DOMAIN = "aster.me"

val CURRENT_SIGNUP_DOMAINS = listOf("astermail.org", "aster.cx")

private val NEW_SIGNUP_DOMAINS = listOf(NEW_SIGNUP_DOMAIN, "astermail.org")

fun signup_domains_for(new_domain_live: Boolean): List<String> =
    if (new_domain_live) NEW_SIGNUP_DOMAINS else CURRENT_SIGNUP_DOMAINS

fun signup_domain_selection(current: String, chosen: Boolean, offered: List<String>): String =
    if (chosen && current in offered) current else offered.first()
