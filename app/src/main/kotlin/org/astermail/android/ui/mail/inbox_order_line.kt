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

import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.ensureActive
import org.astermail.android.ui.search.search_preview_text
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.TablerIcons
import compose.icons.tablericons.Receipt
import compose.icons.tablericons.Truck
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.mail.extraction.ShippingStatus
import org.astermail.android.mail.extraction.detect_shipping_status
import org.astermail.android.mail.extraction.extract_estimated_delivery
import org.astermail.android.mail.extraction.is_purchase_email
import org.astermail.android.mail.extraction.is_shipping_email
import org.astermail.android.mail.extraction.own_preview_text
import org.astermail.android.util.clip_units

internal class inbox_order_hint(
    val is_shipping: Boolean,
    val status: ShippingStatus,
    val estimated_delivery: String?,
)

private const val inbox_order_cache_limit = 2048
internal const val inbox_order_subject_chars = 512
internal const val inbox_order_preview_chars = 4096
private var inbox_order_generation = 0

private class inbox_order_cache_entry(val subject: String, val preview: String, val hint: inbox_order_hint?)

private val inbox_order_cache = object : LinkedHashMap<String, inbox_order_cache_entry>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, inbox_order_cache_entry>?): Boolean =
        size > inbox_order_cache_limit
}

internal val inbox_order_hint_version = mutableIntStateOf(0)

internal const val inbox_preview_display_chars = 400

internal fun inbox_preview_display(text: String): String =
    if (text.length <= inbox_preview_display_chars) text else text.take(inbox_preview_display_chars)

internal class inbox_order_lookup(val known: Boolean, val hint: inbox_order_hint?)

private val inbox_order_unknown = inbox_order_lookup(known = false, hint = null)

private val inbox_order_none = inbox_order_lookup(known = true, hint = null)

internal fun warm_inbox_order_patterns() {
    detect_inbox_order_hint(
        "Your order has shipped",
        "Order #123-4567890-1234567 shipped, arriving Monday. Track your package.",
    )
    detect_inbox_order_hint(
        "Your receipt",
        "Thank you for your purchase. Order total: \$10.00, subtotal \$9.00, tax \$1.00",
    )
}

internal fun detect_inbox_order_hint(full_subject: String, full_preview: String): inbox_order_hint? {
    val subject = full_subject.clip_units(inbox_order_subject_chars)
    val bounded_preview = full_preview.clip_units(inbox_order_preview_chars)
    if (subject.isBlank() && bounded_preview.isBlank()) return null
    val preview = own_preview_text(subject, bounded_preview)
    val shipping = is_shipping_email(subject, preview)
    val purchase = !shipping && is_purchase_email(subject, preview)
    if (!shipping && !purchase) return null
    val status = if (shipping) detect_shipping_status(subject, preview) else ShippingStatus.unknown
    val estimated = if (shipping) extract_estimated_delivery(subject + "\n" + preview) else null
    return inbox_order_hint(shipping, status, estimated)
}

internal fun peek_inbox_order_hint(id: String, subject: String, preview: String): inbox_order_lookup {
    if (subject.isBlank() && preview.isBlank()) return inbox_order_none
    synchronized(inbox_order_cache) {
        val cached = inbox_order_cache[id] ?: return inbox_order_unknown
        if (cached.subject != subject || cached.preview != preview) return inbox_order_unknown
        return if (cached.hint == null) inbox_order_none else inbox_order_lookup(known = true, hint = cached.hint)
    }
}

internal fun cached_inbox_order_hint(id: String, subject: String, preview: String): inbox_order_hint? {
    val generation = synchronized(inbox_order_cache) {
        val cached = inbox_order_cache[id]
        if (cached != null && cached.subject == subject && cached.preview == preview) return cached.hint
        inbox_order_generation
    }
    val hint = detect_inbox_order_hint(subject, preview)
    synchronized(inbox_order_cache) {
        if (generation == inbox_order_generation) {
            inbox_order_cache[id] = inbox_order_cache_entry(subject, preview, hint)
        }
    }
    return hint
}

internal suspend fun precompute_inbox_order_hints(by_id: Map<String, ThreadRow>, visible_keys: List<String>): Boolean {
    var added = false
    for (key in visible_keys) {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val email = by_id[key]?.newest ?: continue
        if (peek_inbox_order_hint(email.id, email.subject, email.preview).known) continue
        cached_inbox_order_hint(email.id, email.subject, email.preview)
        added = true
    }
    return added
}

internal fun clear_inbox_order_hints() {
    synchronized(inbox_order_cache) {
        inbox_order_generation += 1
        inbox_order_cache.clear()
    }
}

@Composable
internal fun inbox_preview_or_order_line(
    email: Email,
    full_preview_text: String,
    preview_color: Color,
    modifier: Modifier = Modifier,
) {
    val preview_text = remember(full_preview_text) { inbox_preview_display(full_preview_text) }
    val first_lookup = remember(email.id, email.subject, email.preview) {
        peek_inbox_order_hint(email.id, email.subject, email.preview)
    }
    val hint = if (first_lookup.known) {
        first_lookup.hint
    } else {
        val version = inbox_order_hint_version.intValue
        remember(email.id, email.subject, email.preview, version) {
            peek_inbox_order_hint(email.id, email.subject, email.preview).hint
        }
    }
    if (hint == null) {
        val highlighted = search_preview_text(preview_text)
        Text(
            text = highlighted ?: AnnotatedString(preview_text),
            style = inbox_preview_text_style(),
            color = preview_color,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier,
        )
        return
    }
    val colors = AsterMaterial.colors
    val pill_label = stringResource(
        if (hint.is_shipping) R.string.order_card_track_package else R.string.order_card_view_order,
    )
    val status_text = when {
        !hint.is_shipping -> preview_text
        hint.status == ShippingStatus.delivered -> shipping_status_text(hint.status)
        hint.status == ShippingStatus.out_for_delivery -> shipping_status_text(hint.status)
        hint.estimated_delivery != null -> stringResource(R.string.inbox_arrives_on, hint.estimated_delivery)
        hint.status != ShippingStatus.unknown -> shipping_status_text(hint.status)
        else -> preview_text
    }
    Row(
        modifier = modifier.testTag("inbox_order_line"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tag_color = colors.text_primary.copy(alpha = 0.8f)
        val tag_shape = RoundedCornerShape(6.dp)
        Row(
            modifier = Modifier
                .clip(tag_shape)
                .border(1.dp, colors.text_primary.copy(alpha = 0.16f), tag_shape)
                .padding(start = 5.dp, end = 7.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (hint.is_shipping) TablerIcons.Truck else TablerIcons.Receipt,
                contentDescription = null,
                tint = tag_color,
                modifier = Modifier.size(12.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = pill_label,
                color = tag_color,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = status_text,
            style = MaterialTheme.typography.bodySmall,
            color = preview_color,
            fontSize = 14.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}
