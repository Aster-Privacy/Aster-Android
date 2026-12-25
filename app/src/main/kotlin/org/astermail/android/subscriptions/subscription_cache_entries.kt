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

package org.astermail.android.subscriptions

import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import org.astermail.android.api.subscriptions.MailingListStats
import org.astermail.android.api.subscriptions.MailingListSubscription

internal const val SUBSCRIPTION_CACHE_MAX_PLAINTEXT_BYTES = 640 * 1024
internal const val MAX_SUBSCRIPTION_FIELD_LENGTH = 2048
private const val MAX_SUBSCRIPTION_RECIPIENTS = 20
private const val STATUS_ACTIVE = "active"
private const val STATUS_UNSUBSCRIBED = "unsubscribed"
private const val UNKNOWN_CATEGORY = "unknown"

data class CachedSubscriptionEntry(
    val sender_email: String,
    val sender_name: String,
    val domain: String,
    val email_count: Int,
    val last_received: String,
    val unsubscribe_link: String?,
    val list_unsubscribe_header: String?,
    val list_unsubscribe_post: String?,
    val category: String,
    val is_unsubscribed: Boolean,
)

data class UnsubscribedSenderDetails(
    val sender_name: String,
    val unsubscribe_link: String?,
    val list_unsubscribe_header: String?,
)

private fun text_field(entry: JsonObject, name: String): String? =
    (entry[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun count_field(entry: JsonObject): Int =
    (entry["email_count"] as? JsonPrimitive)?.intOrNull ?: 0

private fun entry_sender(element: JsonElement): String? =
    (element as? JsonObject)?.let { text_field(it, "sender_email") }
        ?.let(::normalize_sender_email)
        ?.takeIf { it.contains('@') }

private fun usable_field(value: String?): String? =
    value?.takeIf { it.isNotBlank() && it.length <= MAX_SUBSCRIPTION_FIELD_LENGTH }

private fun subscription_elements(cache: JsonObject?): List<JsonElement> =
    (cache?.get("subscriptions") as? JsonArray).orEmpty()

private fun with_subscriptions(cache: JsonObject?, subscriptions: Collection<JsonElement>): JsonObject {
    val base: Map<String, JsonElement> = cache ?: mapOf("last_scan_ts" to JsonPrimitive(""))
    return JsonObject(LinkedHashMap(base).apply { put("subscriptions", JsonArray(subscriptions.toList())) })
}

private fun is_later(candidate: String, current: String): Boolean {
    val candidate_time = parse_subscription_instant(candidate) ?: return false
    val current_time = parse_subscription_instant(current) ?: return true
    return candidate_time.isAfter(current_time)
}

private fun is_unsubscribed_entry(entry: JsonObject): Boolean =
    text_field(entry, "status") == STATUS_UNSUBSCRIBED

private fun with_status(entry: JsonObject, unsubscribed: Boolean, now: String): JsonObject {
    val fields = LinkedHashMap<String, JsonElement>(entry)
    fields["status"] = JsonPrimitive(if (unsubscribed) STATUS_UNSUBSCRIBED else STATUS_ACTIVE)
    if (unsubscribed) fields["unsubscribed_at"] = JsonPrimitive(now) else fields.remove("unsubscribed_at")
    return JsonObject(fields)
}

private fun new_entry(
    sender_email: String,
    sender_name: String,
    email_count: Int,
    last_received: String,
    unsubscribe_link: String?,
    list_unsubscribe_header: String?,
    list_unsubscribe_post: String?,
    has_one_click: Boolean,
    category: String,
): JsonObject = buildJsonObject {
    put("sender_email", sender_email)
    put("sender_name", sender_name.take(MAX_SUBSCRIPTION_FIELD_LENGTH))
    put("domain", sender_domain(sender_email))
    put("email_count", email_count)
    put("last_received", last_received)
    usable_field(unsubscribe_link)?.let { put("unsubscribe_link", it) }
    usable_field(list_unsubscribe_header)?.let { put("list_unsubscribe_header", it) }
    usable_field(list_unsubscribe_post)?.let { put("list_unsubscribe_post", it) }
    put("has_one_click", has_one_click)
    put("category", category.ifBlank { UNKNOWN_CATEGORY })
    put("status", STATUS_ACTIVE)
}

internal fun cache_entries(cache: JsonObject?): List<CachedSubscriptionEntry> =
    subscription_elements(cache).mapNotNull { element ->
        val sender = entry_sender(element) ?: return@mapNotNull null
        val entry = element as JsonObject
        CachedSubscriptionEntry(
            sender_email = sender,
            sender_name = text_field(entry, "sender_name").orEmpty(),
            domain = text_field(entry, "domain")?.ifBlank { null } ?: sender_domain(sender),
            email_count = count_field(entry),
            last_received = text_field(entry, "last_received").orEmpty(),
            unsubscribe_link = usable_field(text_field(entry, "unsubscribe_link")),
            list_unsubscribe_header = usable_field(text_field(entry, "list_unsubscribe_header")),
            list_unsubscribe_post = usable_field(text_field(entry, "list_unsubscribe_post")),
            category = text_field(entry, "category")?.ifBlank { null } ?: UNKNOWN_CATEGORY,
            is_unsubscribed = is_unsubscribed_entry(entry),
        )
    }.distinctBy { it.sender_email }

private fun scanned_entry(sender_email: String, sender: DiscoveredSubscription): JsonObject = new_entry(
    sender_email = sender_email,
    sender_name = sender.sender_name,
    email_count = sender.email_count,
    last_received = sender.last_received,
    unsubscribe_link = sender.unsubscribe_link,
    list_unsubscribe_header = sender.list_unsubscribe_header,
    list_unsubscribe_post = sender.list_unsubscribe_post,
    has_one_click = sender.unsubscribe_info?.method == "one-click",
    category = sender.category,
)

private fun merge_scanned_entry(
    existing: JsonObject,
    scanned: JsonObject,
    is_full_scan: Boolean,
): JsonObject {
    val fields = LinkedHashMap<String, JsonElement>(existing)
    val stored_count = count_field(existing)
    val scanned_count = count_field(scanned)
    val stored_received = text_field(existing, "last_received").orEmpty()
    val scanned_received = text_field(scanned, "last_received").orEmpty()
    val is_newer = is_later(scanned_received, stored_received)
    fields["email_count"] = JsonPrimitive(
        if (!is_full_scan && is_newer) stored_count + scanned_count else maxOf(stored_count, scanned_count),
    )
    if (is_newer) fields["last_received"] = JsonPrimitive(scanned_received)
    if (text_field(existing, "sender_name").isNullOrBlank()) {
        scanned["sender_name"]?.let { fields["sender_name"] = it }
    }
    if ((text_field(existing, "category") ?: UNKNOWN_CATEGORY) == UNKNOWN_CATEGORY) {
        scanned["category"]?.let { fields["category"] = it }
    }
    val scanned_link = scanned["unsubscribe_link"]
    if (scanned_link != null && (is_newer || text_field(existing, "unsubscribe_link").isNullOrBlank())) {
        fields["unsubscribe_link"] = scanned_link
    }
    val scanned_header = scanned["list_unsubscribe_header"]
    if (scanned_header != null && (is_newer || text_field(existing, "list_unsubscribe_header").isNullOrBlank())) {
        fields["list_unsubscribe_header"] = scanned_header
        fields.remove("list_unsubscribe_post")
        scanned["list_unsubscribe_post"]?.let { fields["list_unsubscribe_post"] = it }
        scanned["has_one_click"]?.let { fields["has_one_click"] = it }
    }
    return JsonObject(fields)
}

private class SubscriptionEdits(cache: JsonObject?) {
    val elements = subscription_elements(cache).toMutableList()
    private val positions = HashMap<String, Int>().apply {
        elements.forEachIndexed { index, element -> entry_sender(element)?.let { putIfAbsent(it, index) } }
    }

    fun find(sender_email: String): JsonObject? = positions[sender_email]?.let { elements[it] as JsonObject }

    fun put(sender_email: String, entry: JsonObject) {
        val position = positions[sender_email]
        if (position != null) {
            elements[position] = entry
        } else {
            positions[sender_email] = elements.size
            elements += entry
        }
    }
}

internal fun with_scanned_senders(
    cache: JsonObject?,
    found: List<DiscoveredSubscription>,
    is_full_scan: Boolean,
): JsonObject {
    val edits = SubscriptionEdits(cache)
    val tombstones = cache?.let(::cache_tombstones).orEmpty()
    for (sender in found) {
        val email = normalize_sender_email(sender.sender_email)
        if (!email.contains('@') || is_deleted_subscription(tombstones, email, sender.last_received)) continue
        val scanned = scanned_entry(email, sender)
        val existing = edits.find(email)
        edits.put(email, if (existing == null) scanned else merge_scanned_entry(existing, scanned, is_full_scan))
    }
    return with_subscriptions(cache, edits.elements)
}

internal fun with_sender_status(
    cache: JsonObject?,
    sender_email: String,
    unsubscribed: Boolean,
    details: UnsubscribedSenderDetails?,
    now: String = Instant.now().toString(),
): JsonObject? {
    val email = normalize_sender_email(sender_email)
    val edits = SubscriptionEdits(cache)
    val existing = edits.find(email)
    if (existing == null && !unsubscribed) return null
    if (existing != null && is_unsubscribed_entry(existing) == unsubscribed) return null
    val entry = existing ?: new_entry(
        sender_email = email,
        sender_name = details?.sender_name.orEmpty(),
        email_count = 1,
        last_received = now,
        unsubscribe_link = details?.unsubscribe_link,
        list_unsubscribe_header = details?.list_unsubscribe_header,
        list_unsubscribe_post = null,
        has_one_click = false,
        category = UNKNOWN_CATEGORY,
    )
    edits.put(email, with_status(entry, unsubscribed, now))
    return with_subscriptions(cache, edits.elements)
}

internal class MovedServerRecords(val cache: JsonObject?, val senders: Set<String>)

internal fun with_server_records(
    cache: JsonObject?,
    records: List<MailingListSubscription>,
    header_for: (String) -> String?,
    now: String = Instant.now().toString(),
): MovedServerRecords {
    val edits = SubscriptionEdits(cache)
    val tombstones = cache?.let(::cache_tombstones).orEmpty()
    val moved = LinkedHashSet<String>()
    var changed = false
    for (record in records) {
        val email = normalize_sender_email(record.sender_email)
        if (!email.contains('@')) continue
        if (is_deleted_subscription(tombstones, email, record.last_received)) {
            moved += email
            continue
        }
        val unsubscribed = record.status == STATUS_UNSUBSCRIBED
        val existing = edits.find(email)
        val header = usable_field(header_for(email))
        val settled = unsubscribed || (existing != null && is_unsubscribed_entry(existing))
        val keeps_route = !record.has_list_unsubscribe || header != null ||
            !existing?.let { text_field(it, "list_unsubscribe_header") }.isNullOrBlank()
        if (!settled && !keeps_route) continue
        moved += email
        if (existing != null) {
            if (unsubscribed && !is_unsubscribed_entry(existing)) {
                edits.put(email, with_status(existing, true, now))
                changed = true
            }
            continue
        }
        val entry = new_entry(
            sender_email = email,
            sender_name = record.sender_name,
            email_count = record.email_count,
            last_received = record.last_received.ifBlank { now },
            unsubscribe_link = record.unsubscribe_link,
            list_unsubscribe_header = header,
            list_unsubscribe_post = null,
            has_one_click = false,
            category = record.category,
        )
        edits.put(email, if (unsubscribed) with_status(entry, true, now) else entry)
        changed = true
    }
    return MovedServerRecords(if (changed) with_subscriptions(cache, edits.elements) else null, moved)
}

private fun entry_item(entry: CachedSubscriptionEntry): MailingListSubscription = MailingListSubscription(
    id = PROVISIONAL_PREFIX + entry.sender_email,
    sender_email = entry.sender_email,
    sender_name = entry.sender_name,
    domain = entry.domain,
    email_count = entry.email_count,
    last_received = entry.last_received,
    unsubscribe_link = entry.unsubscribe_link,
    has_list_unsubscribe = entry.list_unsubscribe_header != null,
    category = entry.category,
    status = if (entry.is_unsubscribed) STATUS_UNSUBSCRIBED else STATUS_ACTIVE,
)

internal fun merge_subscription_list(
    records: List<MailingListSubscription>,
    entries: List<CachedSubscriptionEntry>,
    tombstones: Map<String, String>,
): List<MailingListSubscription> {
    val stored = entries.associateBy { it.sender_email }
    val listed = HashSet<String>()
    val merged = records.distinctBy { it.id }.map { record ->
        val email = normalize_sender_email(record.sender_email)
        listed += email
        val entry = stored[email] ?: return@map record
        record.copy(
            sender_name = record.sender_name.ifBlank { entry.sender_name },
            email_count = maxOf(record.email_count, entry.email_count),
            last_received = if (is_later(entry.last_received, record.last_received)) {
                entry.last_received
            } else {
                record.last_received
            },
            unsubscribe_link = record.unsubscribe_link ?: entry.unsubscribe_link,
            has_list_unsubscribe = record.has_list_unsubscribe || entry.list_unsubscribe_header != null,
            category = if (record.category == UNKNOWN_CATEGORY) entry.category else record.category,
            status = if (entry.is_unsubscribed) STATUS_UNSUBSCRIBED else record.status,
        )
    }
    return (merged + entries.filter { it.sender_email !in listed }.map(::entry_item))
        .filterNot { is_deleted_subscription(tombstones, it.sender_email, it.last_received) }
}

internal fun subscription_list_stats(items: List<MailingListSubscription>): MailingListStats {
    val active = items.filter { it.status == STATUS_ACTIVE }
    return MailingListStats(
        total_subscriptions = items.size,
        active = active.size,
        unsubscribed = items.count { it.status == STATUS_UNSUBSCRIBED },
        newsletters = active.count { it.category == "newsletter" },
        marketing = active.count { it.category == "marketing" },
        social = active.count { it.category == "social" },
        total_emails_from_subscriptions = items.sumOf { it.email_count },
    )
}

private fun trimmed_entry(element: JsonElement): JsonElement {
    val entry = element as? JsonObject ?: return element
    val fields = LinkedHashMap<String, JsonElement>(entry)
    fields["sender_name"] = JsonPrimitive(text_field(entry, "sender_name").orEmpty().take(MAX_SUBSCRIPTION_FIELD_LENGTH))
    for (name in listOf("unsubscribe_link", "list_unsubscribe_header", "list_unsubscribe_post", "routing_token")) {
        val value = text_field(entry, name)
        if (value == null || value.length > MAX_SUBSCRIPTION_FIELD_LENGTH) fields.remove(name)
    }
    val recipients = fields["recipients"]
    val keeps_recipients = recipients is JsonArray && recipients.size <= MAX_SUBSCRIPTION_RECIPIENTS &&
        recipients.all { it is JsonPrimitive && it !is JsonNull && it.content.length <= MAX_SUBSCRIPTION_FIELD_LENGTH }
    if (!keeps_recipients) fields.remove("recipients")
    return JsonObject(fields)
}

internal fun compact_subscription_cache(
    cache: JsonObject,
    max_bytes: Int = SUBSCRIPTION_CACHE_MAX_PLAINTEXT_BYTES,
): JsonObject {
    fun fits(candidate: JsonObject) = candidate.toString().toByteArray(Charsets.UTF_8).size <= max_bytes
    if (fits(cache)) return cache
    val trimmed = subscription_elements(cache).map(::trimmed_entry)
    val whole = with_subscriptions(cache, trimmed)
    if (fits(whole)) return whole
    val ranked = trimmed.indices.sortedWith(
        compareByDescending<Int> { (trimmed[it] as? JsonObject)?.let(::is_unsubscribed_entry) == true }
            .thenByDescending { index ->
                (trimmed[index] as? JsonObject)
                    ?.let { text_field(it, "last_received") }
                    ?.let(::parse_subscription_instant)
                    ?.toEpochMilli() ?: 0L
            }
            .thenByDescending { (trimmed[it] as? JsonObject)?.let(::count_field) ?: 0 },
    )
    fun keeping(count: Int): JsonObject {
        val kept = ranked.take(count).toSet()
        return with_subscriptions(cache, trimmed.filterIndexed { index, _ -> index in kept })
    }
    var low = 0
    var high = ranked.size
    while (low < high) {
        val middle = (low + high + 1) / 2
        if (fits(keeping(middle))) low = middle else high = middle - 1
    }
    return keeping(low)
}
