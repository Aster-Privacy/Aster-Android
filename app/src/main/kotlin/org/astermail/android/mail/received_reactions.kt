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

package org.astermail.android.mail

import org.astermail.android.api.mail.ReactionSummary

private const val INTERNAL_REACTION_SOURCE = "internal"

fun received_reactions(reactions: List<ReactionSummary>?): List<ReactionSummary>? =
    reactions?.map { received_reaction(it) }

fun received_reaction(reaction: ReactionSummary): ReactionSummary = when {
    reaction.is_own -> reaction
    reaction.source == INTERNAL_REACTION_SOURCE -> reaction.copy(emoji = null, reactor_email = null)
    is_aster_domain_sender(reaction.reactor_email.orEmpty()) -> reaction.copy(reactor_email = null)
    else -> reaction
}

fun opened_reaction_sender(
    ratchet_verified: Boolean,
    from_email: String,
    item_type: String?,
    own_email: String?,
): String = when {
    ratchet_verified -> from_email
    item_type == "sent" -> own_email.orEmpty()
    else -> ""
}
