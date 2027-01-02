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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineStart
import org.astermail.android.BuildConfig
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.astermail.android.R
import org.astermail.android.api.mail.MailUserStatsResponse
import org.astermail.android.api.mail.ReactionSummary
import org.astermail.android.labels.as_conversation_member
import org.astermail.android.mail.ratchet.PostQuantumCoverage
import org.astermail.android.notifications.MailPollingWorker
import org.astermail.android.api.send.ExternalAttachmentPayload
import org.astermail.android.ui.compose.would_drop_saved_file
import org.astermail.android.ui.mail.MessageAttachment

private const val INBOX_FETCH_BACKSTOP_MS = 50_000L
internal const val WARM_CACHE_READ_TIMEOUT_MS = 4_000L
private const val REACTION_WARM_TIMEOUT_MS = 1_500L
private const val RESOLVED_REACTION_CACHE_SIZE = 512
private const val PULL_REFRESH_BACKSTOP_MS = 20_000L
private const val PENDING_DRAIN_BEFORE_REFRESH_MS = 8_000L
private const val LIVE_SYNC_DEBOUNCE_MS = 600L
private const val LIVE_SYNC_PENDING_WAIT_MS = 30_000L
private const val DRAFT_DISCARD_MAX_WAIT_MS = 10_000L
private const val DRAFT_DISCARD_PENDING = 0
private const val DRAFT_DISCARD_UNDONE = 1
private const val DRAFT_DISCARD_STARTED = 2
private const val LIVE_SYNC_FALLBACK_MAX_AGE_MS = 15 * 60_000L
private const val WARM_CACHE_MIN_ITEMS = 8
private const val WARM_CACHE_WINDOW = 200
private const val WARM_CACHE_MAX_AGE_MS = 300_000L
private const val WARM_CACHE_STALE_MAX_AGE_MS = 86_400_000L
private const val RESTORE_PROTECTION_MS = 15_000L
private const val REMOVAL_PROTECTION_MS = 15_000L
private const val STATS_TTL_MS = 30_000L
private const val RESUME_FRESH_MS = 20_000L
private const val RESUME_RETRY_MS = 5_000L
private const val STATS_DEBOUNCE_MS = 400L
private const val EMPTIED_FOLDER_HOLD_MS = 120_000L
internal const val RESUME_REFRESH_AFTER_MS = 30_000L
private const val STATS_DIRTY_MS = 1_200L
private const val STATS_DELTA_PENDING_MAX_MS = 60_000L
private const val OVERRIDE_TTL_MS = 30_000L
private const val REACTION_SEEN_OVERRIDE_MS = 30_000L
private const val READ_OVERRIDE_TTL_MS = 10 * 60_000L
private const val READ_CONFIRM_GRACE_MS = 15_000L
private const val TAG_OVERRIDE_TTL_MS = 5 * 60_000L
private const val TAG_CONFIRM_GRACE_MS = 15_000L
private const val DECRYPT_RETRY_TIMEOUT_MS = 20_000L
private const val SEND_GUARD_WINDOW_MS = 30_000L
private const val OFFLINE_PREFETCH_DELAY_MS = 3_000L
private const val OFFLINE_WARM_FOLDER_TIMEOUT_MS = 20_000L
private const val OFFLINE_WARM_FOLDER_FRESH_MS = 10L * 60 * 1000
private const val OFFLINE_WARM_THREAD_LIMIT = 10
private const val THREAD_OPEN_TIMEOUT_MS = 30_000L
private const val SLOW_LINK_THREAD_OPEN_TIMEOUT_MS = 60_000L

private fun thread_open_timeout_ms(): Long =
    if (org.astermail.android.api.network.low_network_state.extend_timeouts()) SLOW_LINK_THREAD_OPEN_TIMEOUT_MS else THREAD_OPEN_TIMEOUT_MS

private val OFFLINE_WARM_FOLDERS = listOf("sent", "drafts", "starred", "archive", "spam", "trash")
private const val LOAD_MORE_FAILURE_LIMIT = 3
private const val LOAD_MORE_RETRY_COOLDOWN_MS = 30_000L
private const val LOAD_ALL_MAX_PAGES = 5_000
private const val LOAD_ALL_MAX_ITEMS = 50_000
private const val LOAD_ALL_PAGE_WAIT_TICKS = 4_800
private const val LOAD_ALL_MAX_STALLS = 3

data class BatchActionState(
    val action_key: String,
    val count: Int,
    val message: String,
    val undo_label: String,
    val on_undo: () -> Unit,
    val started_at_ms: Long,
)

data class InboxUiState(
    val items: List<InboxItem> = emptyList(),
    val is_loading: Boolean = false,
    val initial: Boolean = true,
    val is_loading_more: Boolean = false,
    val error: String? = null,
    val has_more: Boolean = false,
    val next_cursor: String? = null,
    val total: Int = 0,
    val current_folder: String = "inbox",
    val stats: MailUserStatsResponse? = null,
    val is_refreshing: Boolean = false,
    val list_loaded_at: Long = 0L,
    val stats_loaded_at: Long = 0L,
    val stats_refreshing: Boolean = false,
    val list_stale_since: Long = 0L,
    val cache_pending: Boolean = false,
    val read_filter: ListReadFilter = ListReadFilter.all,
)

data class ThreadUiState(
    val messages: List<ThreadMessageDecrypted> = emptyList(),
    val is_loading: Boolean = false,
    val error: String? = null,
    val item: InboxItem? = null,
    val attachments: Map<String, List<MessageAttachment>> = emptyMap(),
    val attachments_failed: Boolean = false,
    val draft_source: ThreadMessageDecrypted? = null,
    val draft_source_unreadable: Boolean = false,
    val draft_source_forward: Boolean = false,
    val attachments_loading: Set<String> = emptySet(),
    val attachments_settled: Set<String> = emptySet(),
    val offline: Boolean = false,
    val server_unreachable: Boolean = false,
    val requested_id: String? = null,
    val requested_thread_token: String? = null,
    val has_more_messages: Boolean = false,
    val more_loads_newer: Boolean = false,
    val is_loading_more: Boolean = false,
    val paged_ids: Set<String> = emptySet(),
    val is_partial: Boolean = false,
    val pending_message_count: Int = 0,
)

data class SearchUiState(
    val all_items: List<InboxItem> = emptyList(),
    val is_indexing: Boolean = false,
    val is_indexed: Boolean = false,
    val is_partial: Boolean = false,
    val error: String? = null,
)

internal fun search_state_after_index_failure(state: SearchUiState, message: String): SearchUiState {
    val has_items = state.all_items.isNotEmpty()
    return state.copy(
        is_indexing = false,
        is_indexed = state.is_indexed || has_items,
        is_partial = has_items,
        error = if (has_items) null else message,
    )
}

data class ListScrollAnchor(val key: String, val offset: Int)

@HiltViewModel
class MailViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: MailRepository,
    private val search_index_manager: SearchIndexManager,
    private val folder_cache_store: FolderCacheStore,
    private val identity_pins: org.astermail.android.mail.ratchet.RatchetIdentityPinStore,
    private val sent_mail_reseal_finisher: SentMailResealFinisher,
    private val account_data_conversion: AccountDataConversion,
    private val device_recovery: org.astermail.android.auth.DeviceRecovery,
    ratchet_plaintext_cache: org.astermail.android.mail.ratchet.RatchetPlaintextCache,
) : ViewModel(), live_sync_listener {

    private val detail_actions = detail_action_gate()

    fun begin_detail_action(): Boolean = detail_actions.try_begin()

    val unauthenticated_message_ids: StateFlow<Set<String>> = ratchet_plaintext_cache.unauthenticated_ids

    val identity_changes: StateFlow<List<org.astermail.android.mail.ratchet.IdentityChange>> =
        identity_pins.unacknowledged_changes

    fun acknowledge_identity_change(sender_email: String) {
        release_acknowledged(identity_pins.acknowledge_sender(sender_email))
    }

    private fun release_acknowledged(changes: List<org.astermail.android.mail.ratchet.IdentityChange>) {
        if (changes.isEmpty()) return
        viewModelScope.launch { runCatching { repository.release_acknowledged_identity(changes) } }
    }

    val sender_alias_backfill_status: StateFlow<MailRepository.SenderAliasBackfillStatus> =
        repository.sender_alias_backfill_status

    fun start_sender_alias_backfill(hash_by_address: Map<String, String>) {
        viewModelScope.launch { repository.backfill_sender_alias(hash_by_address) }
    }

    private val _inbox_state = MutableStateFlow(InboxUiState(stats = cached_stats_for_account(), cache_pending = true))
    val inbox_state: StateFlow<InboxUiState> = _inbox_state.asStateFlow()

    private val _thread_state = MutableStateFlow(ThreadUiState())
    val thread_state: StateFlow<ThreadUiState> = _thread_state.asStateFlow()
    private val _thread_locked_away = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val thread_locked_away: SharedFlow<Unit> = _thread_locked_away.asSharedFlow()

    val thread_optimistic_messages: StateFlow<List<ThreadMessageDecrypted>> =
        combine(_thread_state, repository.optimistic_sends) { state, sends ->
            val target = thread_optimistic_target(state)
            optimistic_sends_for_thread(
                sends = sends,
                account_id = repository.current_account_id(),
                thread_token = target.thread_token,
                item_id = target.item_id,
                server_messages = state.messages,
                conversation_grouping = repository.is_conversation_grouping_enabled,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val thread_send_aliases: StateFlow<Map<String, String>> =
        combine(_thread_state, repository.optimistic_sends) { state, sends ->
            optimistic_send_aliases(
                sends = sends,
                account_id = repository.current_account_id(),
                server_messages = state.messages,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val visible_order: StateFlow<List<String>> = repository.visible_order

    fun set_visible_order(ids: List<String>) {
        repository.set_visible_order(ids)
    }

    fun set_custom_categories(
        rules: List<org.astermail.android.api.preferences.CustomCategoryRule>,
    ) {
        apply_category_signature(repository.set_custom_categories(rules))
    }

    fun set_category_preferences(
        rules: List<org.astermail.android.api.preferences.CustomCategoryRule>,
        learn_enabled: Boolean,
        learned: List<org.astermail.android.api.preferences.LearnedCategorySender>,
    ) {
        val rules_changed = repository.set_custom_categories(rules)
        val learned_changed = repository.set_learned_categories(learn_enabled, learned)
        apply_category_signature(
            changed = rules_changed || learned_changed,
            keep_position = learned_changed && !rules_changed,
        )
    }

    private val _learned_category_edits =
        kotlinx.coroutines.channels.Channel<LearnedCategoryEdit>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    val learned_category_edits: kotlinx.coroutines.flow.Flow<LearnedCategoryEdit> =
        _learned_category_edits.receiveAsFlow()

    private fun learn_category_move(category: String, items: Collection<InboxItem>): LearnedCategoryEdit? {
        val move = learn_from_category_move(
            current = repository.learned_category_senders,
            learning_enabled = repository.is_learning_from_category_moves,
            sources = items.map { learned_move_source(it) },
            category = category,
            now_seconds = System.currentTimeMillis() / 1000L,
        ) ?: return null
        publish_learned_category_edit(move.apply)
        return move.undo
    }

    private fun publish_learned_category_edit(edit: LearnedCategoryEdit) {
        if (edit.is_empty()) return
        _learned_category_edits.trySend(edit)
    }

    private fun apply_category_signature(changed: Boolean, keep_position: Boolean = false) {
        val signature = repository.custom_categories_fingerprint.toString(16)
        when (category_signature_action(folder_cache_store.categories_signature(), signature, changed)) {
            CategorySignatureAction.keep -> return
            CategorySignatureAction.reload -> {
                folder_cache.clear()
                folder_cache_time.clear()
                reload_keeping_items(
                    replace_items = _inbox_state.value.list_loaded_at > 0L,
                    keep_inflight_load = true,
                )
                return
            }
            CategorySignatureAction.reset -> Unit
        }
        folder_cache_store.set_categories_signature(signature)
        search_index_manager.expire_inbox_sync()
        if (!keep_position) list_scroll_anchors.clear()
        folder_cache.clear()
        folder_cache_time.clear()
        clear_folder_cache_store()
        folder_cache_store.set_layout_signature(list_layout_signature())
        replace_on_revalidate = true
        replace_keeps_depth = keep_position
        refresh_job?.cancel()
        if (_inbox_state.value.items.isEmpty()) {
            refresh()
            return
        }
        inbox_load_job?.cancel()
        _inbox_state.update {
            it.copy(is_loading = false, initial = false, is_refreshing = false, cache_pending = false)
        }
        silent_revalidate(_inbox_state.value.current_folder)
    }

    val is_conversation_grouping_enabled: Boolean
        get() = repository.is_conversation_grouping_enabled

    fun set_conversation_grouping(enabled: Boolean) {
        if (!repository.set_conversation_grouping(enabled)) return
        on_list_layout_changed { refresh() }
    }

    private val _search_state = MutableStateFlow(SearchUiState())
    val search_state: StateFlow<SearchUiState> = _search_state.asStateFlow()

    private val _inbox_attachment_ids = MutableStateFlow<Set<String>>(emptySet())
    val inbox_attachment_ids: StateFlow<Set<String>> = _inbox_attachment_ids.asStateFlow()

    private val inbox_attachment_probed = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<String, Boolean>(),
    )
    private val inbox_attachment_seeded = java.util.concurrent.atomic.AtomicBoolean(false)
    private val inbox_attachment_probe_retries = 4

    private val _message_reactions = MutableStateFlow<Map<String, List<DecryptedReaction>>>(emptyMap())
    val message_reactions: StateFlow<Map<String, List<DecryptedReaction>>> = _message_reactions.asStateFlow()

    private val _reaction_placeholders = MutableStateFlow<Map<String, Int>>(emptyMap())
    val reaction_placeholders: StateFlow<Map<String, Int>> = _reaction_placeholders.asStateFlow()

    private val resolved_reaction_cache = LinkedHashMap<String, DecryptedReaction>(64, 0.75f, true)

    private val reaction_resolve_inflight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<DecryptedReaction?>>()

    private fun cached_reaction(reaction_id: String): DecryptedReaction? =
        synchronized(resolved_reaction_cache) { resolved_reaction_cache[reaction_id] }

    private fun remember_reaction(reaction: DecryptedReaction) {
        if (reaction.reaction_mail_item_id.startsWith(PENDING_REACTION_PREFIX)) return
        if (reaction.reactor_email.isBlank()) return
        synchronized(resolved_reaction_cache) {
            resolved_reaction_cache[reaction.reaction_mail_item_id] = reaction
            while (resolved_reaction_cache.size > RESOLVED_REACTION_CACHE_SIZE) {
                resolved_reaction_cache.remove(resolved_reaction_cache.keys.first())
            }
        }
    }

    private suspend fun resolve_reaction_cached(reaction_id: String): DecryptedReaction? {
        cached_reaction(reaction_id)?.let { return it }
        val generation = account_generation
        val job = reaction_resolve_inflight.computeIfAbsent(reaction_id) {
            viewModelScope.async(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
                repository.resolve_reaction(reaction_id)
            }
        }
        val result = try {
            job.await()
        } finally {
            reaction_resolve_inflight.remove(reaction_id, job)
        }
        if (result != null && generation == account_generation) remember_reaction(result)
        return result
    }

    private suspend fun warm_reactions(messages: List<ThreadMessageDecrypted>) {
        if (!reactions_enabled) return
        val ids = messages.flatMap { msg ->
            received_reactions(msg.raw_item.reactions).orEmpty().filter { it.emoji.isNullOrBlank() }.map { it.reaction_mail_item_id }
        }.filter { cached_reaction(it) == null }
        if (ids.isEmpty()) return
        kotlinx.coroutines.coroutineScope { ids.map { id -> async { resolve_reaction_cached(id) } }.awaitAll() }
    }

    private var reactions_enabled = true

    private val PENDING_REACTION_PREFIX = "pending_"

    private val late_undo_reaction_ids = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private val unsettled_reaction_ids = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun set_reactions_enabled(enabled: Boolean) {
        if (reactions_enabled == enabled) return
        reactions_enabled = enabled
        if (!enabled) _message_reactions.value = emptyMap()
    }

    private fun load_reactions(messages: List<ThreadMessageDecrypted>) {
        if (!reactions_enabled) {
            _message_reactions.value = emptyMap()
            _reaction_placeholders.value = emptyMap()
            return
        }
        val current = _message_reactions.value
        val direct = LinkedHashMap<String, MutableList<DecryptedReaction>>()
        val unresolved = ArrayList<Triple<String, String, ReactionSummary>>()
        val known_resolved = HashMap<String, DecryptedReaction>()
        current.forEach { (message_id, list) ->
            list.forEach { known_resolved["$message_id\u0000${it.reaction_mail_item_id}"] = it }
        }
        for (msg in messages) {
            val summaries = received_reactions(msg.raw_item.reactions)
            if (summaries == null) {
                current[msg.id]?.let { kept -> direct[msg.id] = kept.toMutableList() }
                continue
            }
            for (summary in summaries) {
                val emoji = summary.emoji
                if (!emoji.isNullOrBlank()) {
                    val reaction = DecryptedReaction(
                        reaction_mail_item_id = summary.reaction_mail_item_id,
                        emoji = emoji,
                        reactor_email = summary.reactor_email.orEmpty(),
                        is_own = summary.is_own,
                        is_unseen = summary.is_unseen,
                    )
                    remember_reaction(reaction)
                    direct.getOrPut(msg.id) { ArrayList() }.add(reaction)
                } else {
                    val known = known_resolved["${msg.id}\u0000${summary.reaction_mail_item_id}"]
                        ?: cached_reaction(summary.reaction_mail_item_id)
                    if (known != null) {
                        direct.getOrPut(msg.id) { ArrayList() }.add(
                            known.copy(is_own = summary.is_own, is_unseen = summary.is_unseen),
                        )
                    } else {
                        unresolved.add(
                            Triple(msg.id, summary.reaction_mail_item_id, summary),
                        )
                    }
                }
            }
        }
        val pending_by_message = current.mapValues { (_, list) ->
            list.filter { it.reaction_mail_item_id.startsWith(PENDING_REACTION_PREFIX) }
        }.filterValues { it.isNotEmpty() }
        for ((message_id, pending) in pending_by_message) {
            if (messages.none { it.id == message_id }) continue
            val bucket = direct.getOrPut(message_id) { ArrayList() }
            for (reaction in pending) {
                if (bucket.none { it.emoji == reaction.emoji && it.is_own }) bucket.add(reaction)
            }
        }
        _message_reactions.value = direct.mapValues { it.value.toList() }
        _reaction_placeholders.value = unresolved.groupingBy { it.first }.eachCount()
        if (unresolved.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val resolved = unresolved.map { (message_id, reaction_id, summary) ->
                async {
                    val reaction = resolve_reaction_cached(reaction_id)
                        ?.copy(is_own = summary.is_own, is_unseen = summary.is_unseen)
                    Triple(message_id, reaction_id, reaction)
                }
            }.awaitAll()
            val merged = LinkedHashMap<String, MutableList<DecryptedReaction>>()
            _message_reactions.value.forEach { (k, v) -> merged[k] = v.toMutableList() }
            for ((message_id, _, reaction) in resolved) {
                if (reaction == null) continue
                val bucket = merged.getOrPut(message_id) { ArrayList() }
                if (bucket.none { it.reaction_mail_item_id == reaction.reaction_mail_item_id }) {
                    bucket.add(reaction)
                }
            }
            _message_reactions.value = merged.mapValues { it.value.toList() }
            val settled = resolved.map { it.second }.toSet()
            _reaction_placeholders.update { placeholders ->
                val remaining = unresolved.filter { it.second !in settled }.groupingBy { it.first }.eachCount()
                placeholders.filterKeys { key -> unresolved.none { it.first == key } } + remaining
            }
        }
    }

    fun send_reaction(
        message_id: String,
        emoji: String,
        sender_email: String? = null,
        sender_alias_hash: String? = null,
        own_addresses: Set<String> = emptySet(),
        sender_resolved: Boolean = false,
        hold_seconds: Int = 0,
        require_encryption: Boolean = false,
        allow_non_post_quantum: Boolean = false,
        post_quantum_consent: Map<String, String> = emptyMap(),
        on_post_quantum_missing: ((org.astermail.android.mail.ratchet.PostQuantumCoverage) -> Unit)? = null,
        on_held: ((HeldReaction) -> Unit)? = null,
        on_comparison_required: ((String) -> Unit)? = null,
        on_result: (String?) -> Unit,
    ) {
        if (!reactions_enabled) return
        val state = _thread_state.value
        val message = state.messages.find { it.id == message_id } ?: return
        val our_email = repository.get_user_email().orEmpty()
        val from_email = sender_email?.takeIf { it.isNotBlank() }
        val is_own_address = reaction_own_address_check(own_addresses, from_email)
        val restriction = reaction_restriction(
            item_type = message.raw_item.item_type ?: "received",
            sender_email = message.sender_email,
            to_addresses = message.to_addresses,
            cc_addresses = message.cc_addresses,
            raw_headers = message.raw_headers,
            reactions = _message_reactions.value[message_id].orEmpty(),
            user_email = our_email,
            is_spam = state.item?.is_spam == true,
            is_trashed = state.item?.is_trashed == true,
            reactions_enabled = true,
            is_own_address = is_own_address,
            sender_resolved = sender_resolved,
            require_encryption = require_encryption,
        )
        if (restriction != null) {
            on_result(context.getString(reaction_restriction_string(restriction)))
            return
        }
        if (from_email == null) {
            on_result(context.getString(R.string.cannot_react_bcc))
            return
        }
        val recipient = reaction_recipient(
            sender_email = message.sender_email,
            to_addresses = message.to_addresses,
            user_email = our_email,
            is_own_address = is_own_address,
        )
        if (recipient.isNullOrBlank()) {
            on_result(context.getString(R.string.reaction_failed))
            return
        }
        if (org.astermail.android.api.SendingLimitBus.block_send()) {
            on_result(null)
            return
        }
        val optimistic = DecryptedReaction(
            reaction_mail_item_id = "$PENDING_REACTION_PREFIX${message_id}_$emoji",
            emoji = emoji,
            reactor_email = from_email,
            is_own = true,
        )
        val existing = _message_reactions.value[message_id].orEmpty()
        if (existing.any { it.emoji == emoji && is_self_reaction(it, our_email) }) {
            on_result(null)
            return
        }
        _message_reactions.update { current ->
            current + (message_id to (current[message_id].orEmpty() + optimistic))
        }
        val in_reply_to = message.raw_headers
            .firstOrNull { it.first.equals("message-id", ignoreCase = true) }
            ?.second
        val drop_optimistic = {
            _message_reactions.update { current ->
                val bucket = current[message_id].orEmpty()
                    .filter { it.reaction_mail_item_id != optimistic.reaction_mail_item_id }
                current + (message_id to bucket)
            }
        }
        val deliver = { text: String? ->
            viewModelScope.launch(Dispatchers.Main) { on_result(text) }
            Unit
        }
        unsettled_reaction_ids.add(optimistic.reaction_mail_item_id)
        val held = repository.reaction_holds.hold(
            id = optimistic.reaction_mail_item_id,
            delay_ms = hold_seconds.coerceAtLeast(0) * 1000L,
            send = {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    repository.send_reaction(
                        target_message_id = message_id,
                        message_group_id = message.raw_item.message_group_id,
                        thread_token = state.item?.thread_token,
                        recipient = recipient,
                        emoji = emoji,
                        sender_email = from_email.ifBlank { null },
                        sender_alias_hash = sender_alias_hash,
                        reply_subject = message.subject.takeUnless { arrived_encrypted(message) },
                        in_reply_to = in_reply_to,
                        allow_non_post_quantum = allow_non_post_quantum,
                        post_quantum_consent = post_quantum_consent,
                    )
                }
            },
        ) { outcome ->
            when (outcome) {
                is ReactionHoldOutcome.Sent -> {
                    val confirmed_id = outcome.confirmed_id
                    if (confirmed_id != null) {
                        _message_reactions.update { current ->
                            val bucket = current[message_id].orEmpty()
                            if (bucket.any { it.reaction_mail_item_id == confirmed_id }) {
                                current + (message_id to bucket.filter { it.reaction_mail_item_id != optimistic.reaction_mail_item_id })
                            } else {
                                current + (
                                    message_id to bucket.map {
                                        if (it.reaction_mail_item_id == optimistic.reaction_mail_item_id) {
                                            it.copy(reaction_mail_item_id = confirmed_id)
                                        } else {
                                            it
                                        }
                                    }
                                )
                            }
                        }
                    }
                    deliver(null)
                    unsettled_reaction_ids.remove(optimistic.reaction_mail_item_id)
                    if (late_undo_reaction_ids.remove(optimistic.reaction_mail_item_id)) {
                        viewModelScope.launch(Dispatchers.Main) {
                            if (confirmed_id == null) {
                                on_result(context.getString(R.string.reaction_remove_failed))
                            } else {
                                remove_reaction(message_id = message_id, emoji = emoji, on_result = on_result)
                            }
                        }
                    }
                }
                is ReactionHoldOutcome.Failed -> {
                    unsettled_reaction_ids.remove(optimistic.reaction_mail_item_id)
                    late_undo_reaction_ids.remove(optimistic.reaction_mail_item_id)
                    drop_optimistic()
                    val missing_pq = outcome.error as? org.astermail.android.mail.ratchet.PostQuantumUnavailableException
                    if (missing_pq != null && on_post_quantum_missing != null) {
                        viewModelScope.launch {
                            val coverage = runCatching {
                                repository.check_post_quantum_coverage(listOf(recipient), from_email.ifBlank { null })
                            }.getOrNull()
                                ?.takeIf { it.missing.isNotEmpty() }
                                ?: missing_pq.coverage()
                            val refusal = reaction_refusal_message(missing_pq, coverage)
                            kotlinx.coroutines.withContext(Dispatchers.Main) {
                                if (refusal != null) on_result(context.getString(refusal)) else on_post_quantum_missing(coverage)
                            }
                        }
                    } else {
                        val contact = comparison_contact_of(outcome.error)
                        if (contact != null && on_comparison_required != null) {
                            viewModelScope.launch(Dispatchers.Main) { on_comparison_required(contact) }
                            deliver(null)
                        } else {
                            deliver(reaction_error_text(outcome.error, R.string.reaction_failed))
                        }
                    }
                }
                ReactionHoldOutcome.Canceled, ReactionHoldOutcome.AccountChanged -> {
                    unsettled_reaction_ids.remove(optimistic.reaction_mail_item_id)
                    late_undo_reaction_ids.remove(optimistic.reaction_mail_item_id)
                    drop_optimistic()
                    deliver(null)
                }
            }
        }
        on_held?.invoke(held)
    }

    fun undo_reaction(
        held: HeldReaction,
        message_id: String,
        emoji: String,
        on_result: (String?) -> Unit,
    ) {
        if (held.undo()) return
        late_undo_reaction_ids.add(held.id)
        if (held.id in unsettled_reaction_ids) return
        if (late_undo_reaction_ids.remove(held.id)) {
            remove_reaction(message_id = message_id, emoji = emoji, on_result = on_result)
        }
    }

    fun remove_reaction(
        message_id: String,
        emoji: String,
        on_result: (String?) -> Unit,
    ) {
        val target = _message_reactions.value[message_id].orEmpty()
            .firstOrNull { it.emoji == emoji && it.is_own } ?: return
        if (target.reaction_mail_item_id.startsWith(PENDING_REACTION_PREFIX)) {
            repository.reaction_holds.undo(target.reaction_mail_item_id)
            return
        }
        val my_email = target.reactor_email
        val removed = _message_reactions.value[message_id].orEmpty().filter {
            it.emoji == emoji &&
                (it.is_own || (my_email.isNotBlank() && it.reactor_email.equals(my_email, ignoreCase = true)))
        }
        val removed_ids = removed.map { it.reaction_mail_item_id }.toSet()
        _message_reactions.update { current ->
            current + (
                message_id to current[message_id].orEmpty()
                    .filter { it.reaction_mail_item_id !in removed_ids }
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val error = repository.remove_reaction(target.reaction_mail_item_id).exceptionOrNull()
            if (error != null) {
                _message_reactions.update { current ->
                    val bucket = current[message_id].orEmpty()
                    val present = bucket.map { it.reaction_mail_item_id }.toSet()
                    current + (message_id to (bucket + removed.filter { it.reaction_mail_item_id !in present }))
                }
            }
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                on_result(error?.let { reaction_error_text(it, R.string.reaction_remove_failed) })
            }
        }
    }

    private fun reaction_error_text(error: Throwable, fallback: Int): String? = when {
        error is kotlinx.coroutines.CancellationException -> throw error
        org.astermail.android.is_sending_limited(error) -> null
        is_handshake_floor_refusal(error) -> context.getString(R.string.e2e_handshake_floor_refused)
        is_reaction_limit_error(error) -> context.getString(R.string.cannot_react_limit)
        org.astermail.android.recipient_route_error_text(context, error) != null ->
            org.astermail.android.recipient_route_error_text(context, error)
        error is org.astermail.android.api.ApiError.RateLimited &&
            error.detail.isNotBlank() && error.detail != "rate limited" -> error.detail
        (
            error is IllegalStateException || error is E2eEncryptionException ||
                error is EncryptionRequiredException || error is ExternalKeyChangedException ||
                error is ExternalKeyPinUnavailableException
            ) && !error.message.isNullOrBlank() -> error.message.orEmpty()
        else -> org.astermail.android.localized_api_error(context, error, context.getString(fallback))
    }

    private val _thread_count_corrections =
        MutableStateFlow<Map<String, org.astermail.android.ui.mail.ThreadCountCorrection>>(emptyMap())
    val thread_count_corrections: StateFlow<Map<String, org.astermail.android.ui.mail.ThreadCountCorrection>> =
        _thread_count_corrections.asStateFlow()

    private fun record_thread_count(thread_token: String?, claimed: Int, loaded: List<ThreadMessageDecrypted>) {
        if (thread_token.isNullOrBlank()) return
        val limit = thread_page_limit(
            org.astermail.android.api.network.thread_message_load_limit(
                org.astermail.android.api.network.low_network_state.active(),
            ),
        )
        val correction = org.astermail.android.ui.mail.thread_count_correction_for(claimed, loaded.map { it.id }, limit) ?: return
        _thread_count_corrections.update {
            if (it[thread_token] == correction) it else it + (thread_token to correction)
        }
    }

    private var sent_conversations_job: kotlinx.coroutines.Job? = null

    private fun watch_sent_conversations() {
        viewModelScope.launch {
            _inbox_state
                .map {
                    if (it.current_folder == "sent") {
                        org.astermail.android.ui.mail.sent_conversation_targets(it.items)
                    } else {
                        emptyList()
                    }
                }
                .distinctUntilChanged()
                .collect(::resolve_sent_conversations)
        }
    }

    private fun resolve_sent_conversations(targets: List<org.astermail.android.ui.mail.sent_conversation_target>) {
        if (targets.isEmpty()) return
        sent_conversations_job?.cancel()
        sent_conversations_job = viewModelScope.launch {
            org.astermail.android.ui.mail.sent_conversations.resolve(
                targets = targets,
                cached = { token -> repository.cached_thread_messages(token)?.let(::conversation_of) },
                fetched = { token ->
                    if (org.astermail.android.api.network.low_network_state.extend_timeouts()) {
                        null
                    } else {
                        repository.fetch_thread(token).getOrNull()?.let(::conversation_of)
                    }
                },
            )
        }
    }

    private fun conversation_of(
        messages: List<ThreadMessageDecrypted>,
    ): org.astermail.android.ui.mail.conversation_snapshot = org.astermail.android.ui.mail.conversation_snapshot(
        message_total = messages.size,
        senders = messages
            .filterNot { it.raw_item.item_type in setOf("draft", "drafts", "scheduled") }
            .mapNotNull { message ->
                val address = org.astermail.android.ui.mail.displayed_sender_email(
                    message.display_sender_email,
                    message.sender_email,
                )
                val name = org.astermail.android.ui.mail.displayed_sender_name(
                    message.display_sender_name,
                    message.sender_name,
                )
                if (address.isBlank() && name.isBlank()) return@mapNotNull null
                org.astermail.android.ui.mail.conversation_sender(
                    name = org.astermail.android.security.safe_sender_name(name, address),
                    address = address,
                    is_own = message.raw_item.item_type == "sent" ||
                        repository.is_own_address(message.sender_email, null),
                    message = org.astermail.android.ui.mail.thread_message_trust_message(message),
                )
            },
    )

    private val folder_cache = java.util.concurrent.ConcurrentHashMap<String, InboxUiState>()
    private val reaction_seen_overrides = java.util.concurrent.ConcurrentHashMap<String, Long>()
    val list_scroll_anchors = java.util.concurrent.ConcurrentHashMap<String, ListScrollAnchor>()
    var consumed_scroll_top_token: Int = 0
    var last_list_scope_key: String = ""
    private val folder_cache_time = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val disk_rows = java.util.concurrent.ConcurrentHashMap<String, List<InboxItem>>()
    private val envelope_refill_round = MutableStateFlow(0L)

    private val envelope_refill_wake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    @Volatile
    private var visible_row_ids: List<String> = emptyList()
    private val disk_probed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val disk_probe_jobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private val item_last_confirmed = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val pending_removed_ids = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val restore_protected_until = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val removed_protected_until = java.util.concurrent.ConcurrentHashMap<Pair<String, String>, Long>()
    private var list_order: String? = null
    private var page_size: Int = 50
    private var configured_page_size: Int = 50
    private var inbox_load_job: Job? = null
    private var last_stats_load_ms = 0L
    @Volatile private var stats_seed_blocked_account: String? = null
    @Volatile private var stats_owner_account: String? = current_account_id_or_null()
    private var stats_job: Job? = null
    @Volatile private var stats_priority = false
    @Volatile private var backgrounded_at_ms = 0L
    @Volatile private var foreground_refresh_at_ms = 0L
    private val _emptying_spam = MutableStateFlow(false)
    val emptying_spam_state: StateFlow<Boolean> = _emptying_spam.asStateFlow()
    private val _emptying_trash = MutableStateFlow(false)
    val emptying_trash_state: StateFlow<Boolean> = _emptying_trash.asStateFlow()
    private var silent_revalidate_job: Job? = null
    @Volatile private var silent_revalidate_started_at = 0L
    @Volatile private var last_inbox_count_signal: InboxCountSignal? = null
    private var count_follow_job: Job? = null
    private var load_more_job: Job? = null
    private var load_more_generation = 0
    private var inbox_load_generation = 0
    private var load_more_failures = 0
    private var load_more_retry_at = 0L
    internal var load_more_clock_ms: () -> Long = { System.currentTimeMillis() }
    private var refresh_job: Job? = null
    private var refresh_generation = 0
    private var load_all_remaining_job: Job? = null
    @Volatile private var filtered_list_time = 0L
    @Volatile
    private var account_generation = 0
    private val stuck_row_deadlines = StuckRowDeadlines()
    private val stuck_row_clock = DelayAwareClock()
    private val star_overrides = TimedOverrides(OVERRIDE_TTL_MS)
    private val pin_overrides = TimedOverrides(OVERRIDE_TTL_MS)
    private val category_overrides = java.util.concurrent.ConcurrentHashMap<String, CategoryOverride>()
    private val tag_overrides = TimedOverrides(TAG_OVERRIDE_TTL_MS)
    internal var override_clock_ms: () -> Long = { System.currentTimeMillis() }
    private val read_overrides = TimedOverrides(READ_OVERRIDE_TTL_MS) { override_clock_ms() }
    private val star_sequence = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val read_sequence = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val read_write_lock = kotlinx.coroutines.sync.Mutex()
    private var mutation_sequence = 0L
    @Volatile private var stats_dirty_until = 0L
    private val mark_read_jobs = java.util.concurrent.ConcurrentHashMap<String, Job>()

    private data class ReadFlip(
        val to_read: Boolean,
        val inbox_counted: Boolean,
        val folder_tokens: Set<String>,
        val confirmed_at: Long? = null,
        val stats_absorbed: Boolean = false,
        val labels_absorbed: Boolean = false,
    )

    private val read_flips = java.util.concurrent.ConcurrentHashMap<String, ReadFlip>()
    private val _label_unread_deltas = MutableStateFlow<Map<String, Int>>(emptyMap())
    val label_unread_deltas: StateFlow<Map<String, Int>> = _label_unread_deltas.asStateFlow()
    private val opened_mail_ids = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val opened_thread_ids = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()
    private val opened_synced_ids = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()
    private val notification_reads = java.util.concurrent.ConcurrentHashMap<String, LocalRead>()
    private val opened_unread_at_open = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val failed_open_ids = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val index_read_overlay: (String) -> Boolean? = { id -> read_overrides[id] }

    private fun current_account_id_or_null(): String? =
        runCatching { repository.current_account_id() }.getOrNull()

    private var list_owner_account: String? = null

    private fun list_owner(): String? =
        list_owner_account ?: current_account_id_or_null()?.takeIf { it.isNotBlank() }?.also { list_owner_account = it }

    private fun shown_rows_belong_to_live_account(): Boolean {
        val owner = list_owner_account ?: return true
        return org.astermail.android.auth.same_account(owner, current_account_id_or_null())
    }

    private fun save_folder_rows(folder: String, rows: List<InboxItem>) {
        val owner = list_owner() ?: return
        viewModelScope.launch {
            if (!org.astermail.android.auth.same_account(owner, current_account_id_or_null())) return@launch
            runCatching { folder_cache_store.save(folder, rows, System.currentTimeMillis(), owner) }
        }
    }

    fun lane_account(): String = current_account_id_or_null()?.trim().orEmpty()

    internal fun direct_send_owner_holds(send_owner: String): Boolean {
        val owner = send_owner.trim().takeIf { it.isNotEmpty() } ?: return false
        val live = lane_account().takeIf { it.isNotEmpty() } ?: return false
        return org.astermail.android.auth.same_account(owner, live)
    }

    private fun cached_stats_for_account(): MailUserStatsResponse? =
        runCatching { folder_cache_store.cached_stats(repository.current_account_id()) }.getOrNull()

    private fun seed_cached_stats() {
        val account_id = current_account_id_or_null()
        val owner = stats_owner_account
        val stale_owner = owner != null && account_id != null && owner != account_id
        if (_inbox_state.value.stats != null && !stale_owner) return
        if (stale_owner) {
            stats_owner_account = null
            _inbox_state.update { it.copy(stats = null, stats_loaded_at = 0L) }
        }
        if (account_id == null) return
        val blocked = stats_seed_blocked_account
        if (blocked != null) {
            if (account_id == blocked) return
            stats_seed_blocked_account = null
        }
        val cached = runCatching { folder_cache_store.cached_stats(account_id) }.getOrNull() ?: return
        stats_owner_account = account_id
        _inbox_state.update { if (it.stats == null) it.copy(stats = cached) else it }
    }

    init {
        val saved_layout = runCatching { folder_cache_store.layout_signature() }.getOrNull()
        folder_cache_layout_grouping(saved_layout)?.let { repository.set_conversation_grouping(it) }
        list_order = folder_cache_layout_order(saved_layout)
        runCatching { repository.ensure_custom_categories_loaded() }
        search_index_manager.add_read_overlay(index_read_overlay)
        prime_folder_cache(_inbox_state.value.current_folder)
        watch_identity_key_arrival()
        watch_key_changes_for_failed_rows()
        watch_folder_locks()
        watch_sent_conversations()
        viewModelScope.launch {
            _inbox_state
                .map { envelope_pending_ids(it.items) }
                .distinctUntilChanged()
                .collectLatest { ids -> if (ids.isNotEmpty()) settle_pending_rows() }
        }
        viewModelScope.launch {
            _inbox_state
                .map { state -> state.items.filter(::is_stuck_row).map { it.id to it.subject }.toSet() }
                .distinctUntilChanged()
                .collectLatest { stuck -> if (stuck.isNotEmpty()) settle_stuck_rows() }
        }
        viewModelScope.launch {
            _thread_state
                .map { state ->
                    if (state.is_loading) emptySet() else settleable_thread_messages(state.messages).map { it.id }.toSet()
                }
                .distinctUntilChanged()
                .collectLatest { ids -> if (ids.isNotEmpty()) settle_pending_thread() }
        }
        viewModelScope.launch {
            _thread_state
                .map { state -> unavailable_thread_row_ids(state) }
                .distinctUntilChanged()
                .collectLatest { ids -> if (ids.isNotEmpty()) retry_unavailable_open_thread() }
        }
        viewModelScope.launch {
            _inbox_state
                .map { state -> state.stats?.let { Triple(it, stats_owner_account, account_generation) } }
                .distinctUntilChanged()
                .debounce(folder_cache_persist_debounce_ms)
                .collect { snapshot ->
                    val owner = snapshot?.second
                    if (snapshot != null && owner != null && snapshot.third == account_generation) {
                        runCatching { folder_cache_store.save_stats(owner, snapshot.first) }
                    }
                }
        }
        viewModelScope.launch {
            combine(
                _inbox_state.map { envelope_missing_ids(it.items) }.distinctUntilChanged(),
                envelope_refill_round,
            ) { ids, round -> ids to round }
                .distinctUntilChanged()
                .collect { (ids, _) -> if (ids.isNotEmpty()) envelope_refill_wake.trySend(Unit) }
        }
        viewModelScope.launch {
            while (true) {
                envelope_refill_wake.receive()
                refill_missing_rows()
            }
        }
        viewModelScope.launch {
            _inbox_state
                .map {
                    folder_cache_persist_key(
                        it.current_folder,
                        it.items,
                        it.is_loading,
                        it.initial,
                        it.error != null,
                        it.read_filter,
                    )
                }
                .distinctUntilChanged()
                .debounce(folder_cache_persist_debounce_ms)
                .collect { key -> if (key != null) persist_folder_rows(key.first, key.second) }
        }
    }

    private fun watch_folder_locks() {
        org.astermail.android.folders.folder_lock_store.contents_purged_listener = {
            viewModelScope.launch { runCatching { repository.clear_cached_message_bodies() } }
        }
        viewModelScope.launch {
            var locked_before = org.astermail.android.folders.folder_lock_store.locked_folder_tokens()
            org.astermail.android.folders.folder_lock_store.revision.drop(1).collect {
                hide_locked_folder_content()
                val locked_now = org.astermail.android.folders.folder_lock_store.locked_folder_tokens()
                if (!locked_before.containsAll(locked_now)) runCatching { repository.clear_cached_message_bodies() }
                locked_before = locked_now
            }
        }
    }

    private fun hide_locked_folder_content() {
        _inbox_state.update { state ->
            val visible = org.astermail.android.folders.filter_locked_items(state.items)
            if (visible.size == state.items.size) state else state.copy(items = visible)
        }
        _search_state.update { state ->
            val visible = org.astermail.android.folders.filter_locked_items(state.all_items)
            if (visible.size == state.all_items.size) state else state.copy(all_items = visible)
        }
        val thread = _thread_state.value
        if (thread.item != null || thread.messages.isNotEmpty()) {
            val first_id = thread.item?.id ?: thread.messages.firstOrNull()?.id
            if (org.astermail.android.folders.is_thread_in_locked_folder(thread.item, first_id)) {
                _thread_state.value = ThreadUiState()
                _thread_locked_away.tryEmit(Unit)
            }
        }
    }

    private var envelopes_wanted = false
    private val envelope_asked_ids = HashSet<String>()

    private fun watch_identity_key_arrival() {
        val events = runCatching { repository.identity_key_events() }.getOrNull() ?: return
        var had_key = runCatching { repository.has_identity_key() }.getOrDefault(true)
        viewModelScope.launch {
            try {
                events.collect {
                    val has_key = runCatching { repository.has_identity_key() }.getOrDefault(false)
                    val arrived = has_key && !had_key
                    had_key = has_key
                    if (arrived) reload_after_key_arrival()
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
            }
        }
    }

    private fun watch_key_changes_for_failed_rows() {
        val events = runCatching { repository.key_readiness_events() }.getOrNull() ?: return
        viewModelScope.launch {
            try {
                events.distinctUntilChanged().drop(1).collectLatest {
                    delay(KEY_CHANGE_SETTLE_MS)
                    if (!shown_rows_belong_to_live_account()) return@collectLatest
                    if (_inbox_state.value.items.any { it.is_undecryptable || it.is_pgp_placeholder }) {
                        envelopes_wanted = true
                        envelope_asked_ids.clear()
                        reload_keeping_items(replace_items = false)
                    }
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
            }
        }
    }

    private fun reload_after_key_arrival() {
        val state = _inbox_state.value
        if (state.is_refreshing && refresh_job?.isActive == true) return
        load_stats()
        reload_keeping_items(replace_items = true)
    }

    private fun folder_cache_persist_key(
        folder: String,
        items: List<InboxItem>,
        is_loading: Boolean,
        initial: Boolean,
        has_error: Boolean,
        read_filter: ListReadFilter,
    ): Pair<String, List<InboxItem>>? {
        if (!read_filter_allows_cache_write(read_filter)) return null
        if (!folder_cache_should_persist(items.isEmpty(), is_loading, initial, has_error)) return null
        return folder to items.take(folder_cache_row_limit)
    }

    private fun can_settle_rows(): Boolean = repository.keys_settled() || repository.has_identity_key()

    private suspend fun with_key_changes(events: Flow<Long>, block: suspend (ReceiveChannel<Unit>) -> Unit) = coroutineScope {
        val changes = Channel<Unit>(Channel.CONFLATED)
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) { events.drop(1).collect { changes.trySend(Unit) } }
        try {
            block(changes)
        } finally {
            watcher.cancel()
        }
    }

    private suspend fun settle_pending_rows() {
        val events = runCatching { repository.key_readiness_events() }.getOrNull() ?: return
        with_key_changes(events) { changes -> settle_pending_rows(changes) }
    }

    private suspend fun settle_pending_rows(changes: ReceiveChannel<Unit>) {
        var attempt = 0
        while (true) {
            while (sync_paused()) changes.receive()
            val wait = envelope_refill_delay_ms(attempt, decrypt_settle_delays_ms)
            val keys_changed = withTimeoutOrNull(wait) { changes.receive() } != null
            if (!keys_changed) attempt++
            if (attempt > decrypt_settle_give_up_rounds) show_unavailable_rows(envelope_pending_ids(_inbox_state.value.items))
            if (!can_settle_rows()) continue
            val pending = _inbox_state.value.items.filter(::is_envelope_pending_row)
            if (pending.isEmpty()) return
            val from_index = indexed_rows_for(pending)
            val remaining = pending.filter { it.id !in from_index }
            val settled = from_index + if (remaining.isEmpty()) {
                emptyMap()
            } else {
                try {
                    repository.settle_pending_rows(remaining)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    emptyMap()
                }
            }
            if (settled.isNotEmpty()) {
                _inbox_state.update { it.copy(items = replace_settled_items(it.items, settled)) }
            }
            if (_inbox_state.value.items.none(::is_envelope_pending_row)) return
        }
    }

    private suspend fun settle_stuck_rows() {
        val sender_label = context.getString(R.string.encrypted)
        val subject_label = context.getString(R.string.message_unavailable)
        while (true) {
            val now = stuck_row_clock.now()
            _inbox_state.update { state ->
                val items = settle_stuck_row_labels(state.items, stuck_row_deadlines, now, sender_label, subject_label)
                if (items === state.items) state else state.copy(items = items)
            }
            val next = stuck_row_deadlines.next_deadline_in(_inbox_state.value.items, stuck_row_clock.now()) ?: return
            stuck_row_clock.sleep(next + 1)
        }
    }

    private suspend fun settle_pending_thread() {
        val events = runCatching { repository.key_readiness_events() }.getOrNull() ?: return
        with_key_changes(events) { changes -> settle_pending_thread(changes) }
    }

    private suspend fun settle_pending_thread(changes: ReceiveChannel<Unit>) {
        var attempt = 0
        while (attempt < decrypt_settle_delays_ms.size) {
            while (sync_paused()) changes.receive()
            val keys_changed = withTimeoutOrNull(decrypt_settle_delays_ms[attempt]) { changes.receive() } != null
            if (!keys_changed) attempt++
            if (!can_settle_rows()) continue
            val state = _thread_state.value
            val item_id = state.item?.id ?: return
            val pending = settleable_thread_messages(state.messages)
            if (pending.isEmpty() || state.is_loading) return
            val settled = pending.mapNotNull { message ->
                try {
                    repository.decrypt_single_thread_message(message.raw_item)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    null
                }
            }.filterNot { it.is_body_pending }.associateBy { it.id }
            if (settled.isNotEmpty()) {
                _thread_state.update { current ->
                    if (current.item?.id != item_id) {
                        current
                    } else {
                        current.copy(
                            messages = current.messages.map { message ->
                                if (message.is_body_pending) settled[message.id] ?: message else message
                            },
                            attachments = settled_attachments(current.attachments, settled.keys),
                        )
                    }
                }
            }
            if (settleable_thread_messages(_thread_state.value.messages).isEmpty()) return
        }
    }

    private fun settleable_thread_messages(messages: List<ThreadMessageDecrypted>): List<ThreadMessageDecrypted> =
        messages.filter { it.is_body_pending && !it.raw_item.encrypted_envelope.isNullOrBlank() }

    private suspend fun refill_missing_rows() {
        refill_until_settled(
            missing = { prioritize_missing_rows(_inbox_state.value.items, visible_row_ids) },
            refill = { rows ->
                val from_index = indexed_rows_for(rows)
                val remaining = rows.filter { it.id !in from_index }
                from_index + if (remaining.isEmpty()) {
                    emptyMap()
                } else {
                    try {
                        repository.refill_missing_envelopes(remaining)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Throwable) {
                        emptyMap()
                    }
                }
            },
            apply = { refilled ->
                _inbox_state.update { it.copy(items = replace_refilled_items(it.items, refilled)) }
            },
            wait = { ms -> withTimeoutOrNull(ms) { envelope_refill_wake.receive() } },
            give_up = { ids -> show_unavailable_rows(ids) },
        )
    }

    private fun show_unavailable_rows(ids: Set<String>) {
        if (ids.isEmpty()) return
        val sender_label = context.getString(R.string.encrypted)
        val subject_label = context.getString(R.string.message_unavailable)
        _inbox_state.update { it.copy(items = mark_rows_unavailable(it.items, ids, sender_label, subject_label)) }
    }

    private suspend fun indexed_rows_for(rows: List<InboxItem>): Map<String, InboxItem> {
        if (rows.isEmpty()) return emptyMap()
        val entities = try {
            search_index_manager.get_items_by_ids(rows.map { it.id })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            emptyList()
        }
        return index_rows_for_placeholders(rows, entities.associate { it.id to it.to_inbox_item() })
    }

    fun note_visible_rows(ids: List<String>) {
        visible_row_ids = ids
        if (ids.isEmpty()) return
        val shown = ids.toHashSet()
        if (_inbox_state.value.items.any { it.is_envelope_missing && it.id in shown }) {
            envelope_refill_wake.trySend(Unit)
        }
    }

    private fun wake_stuck_rows() {
        if (_inbox_state.value.items.any { it.is_envelope_missing }) envelope_refill_wake.trySend(Unit)
    }

    private fun adopt_opened_item(opened: InboxItem) {
        if (!inbox_row_is_settled(opened)) return
        _inbox_state.update { state ->
            val items = adopt_opened_row(state.items, opened)
            if (items === state.items) state else state.copy(items = items)
        }
        folder_cache.keys.toList().forEach { key ->
            val cached = folder_cache[key] ?: return@forEach
            val items = adopt_opened_row(cached.items, opened)
            if (items !== cached.items) folder_cache[key] = cached.copy(items = items)
        }
        _search_state.update { state ->
            val items = adopt_opened_row(state.all_items, opened)
            if (items === state.all_items) state else state.copy(all_items = items)
        }
        disk_rows.keys.toList().forEach { folder ->
            val rows = disk_rows[folder] ?: return@forEach
            val adopted = adopt_opened_row(rows, opened)
            if (adopted === rows) return@forEach
            disk_rows[folder] = adopted
            save_folder_rows(folder, adopted)
        }
    }

    private fun persist_folder_rows(folder: String, items: List<InboxItem>) {
        val snapshot = folder_cache_carry_decrypted(
            items.take(folder_cache_row_limit),
            disk_rows[folder].orEmpty(),
        )
        disk_rows[folder] = snapshot
        disk_probed.add(folder)
        save_folder_rows(folder, snapshot)
    }

    private fun prime_folder_cache(folder: String) {
        if (disk_probed.contains(folder)) return
        if (disk_probe_jobs[folder]?.isActive == true) return
        val owner = list_owner()
        val job = viewModelScope.launch {
            val rows = folder_cache_mark_placeholders(
                runCatching { folder_cache_store.rows(folder, owner) }.getOrNull().orEmpty(),
                context.getString(R.string.encrypted),
                context.getString(R.string.decrypt_failed_title),
                context.getString(R.string.loading),
            ).let { marked ->
                val from_index = indexed_rows_for(marked.filter(::is_placeholder_row))
                if (from_index.isEmpty()) marked else marked.map { from_index[it.id] ?: it }
            }
            disk_probed.add(folder)
            if (rows.isNotEmpty()) disk_rows[folder] = rows
            publish_disk_rows(folder, rows)
        }
        disk_probe_jobs[folder] = job
        job.invokeOnCompletion { disk_probe_jobs.remove(folder) }
    }

    private fun publish_disk_rows(folder: String, rows: List<InboxItem>) {
        val state = _inbox_state.value
        if (state.current_folder != folder) return
        if (state.items.isNotEmpty() || rows.isEmpty() || !read_filter_allows_cache_write(state.read_filter)) {
            if (state.cache_pending) _inbox_state.value = state.copy(cache_pending = false)
            return
        }
        val items = strip_removed(rows.filter { folder_matches(folder, it) }, folder)
        if (items.isEmpty()) {
            if (state.cache_pending) _inbox_state.value = state.copy(cache_pending = false)
            return
        }
        val warmed_at = System.currentTimeMillis()
        items.forEach { item_last_confirmed.putIfAbsent(it.id, warmed_at) }
        _inbox_state.value = state.copy(
            items = apply_demo_overlay(
                apply_tag_overrides(apply_category_overrides(apply_pin_overrides(apply_star_overrides(apply_read_and_reaction_overrides(items))))),
                folder,
            ),
            initial = false,
            cache_pending = false,
        )
    }

    private fun clear_folder_cache_store() {
        disk_rows.clear()
        disk_probed.clear()
        disk_probe_jobs.values.forEach { it.cancel() }
        disk_probe_jobs.clear()
        _inbox_state.update { if (it.cache_pending) it.copy(cache_pending = false) else it }
        viewModelScope.launch { runCatching { folder_cache_store.clear_all() } }
    }

    private fun list_layout_signature(): String = folder_cache_layout_signature(
        grouping = repository.is_conversation_grouping_enabled,
        list_order = list_order,
        custom_categories = repository.custom_categories_fingerprint,
    )

    private fun on_list_layout_changed(user_initiated_reload: () -> Unit) {
        list_scroll_anchors.clear()
        folder_cache.clear()
        folder_cache_time.clear()
        val signature = list_layout_signature()
        if (folder_cache_store.layout_signature() == signature) {
            reload_keeping_items(replace_items = _inbox_state.value.list_loaded_at > 0L)
            return
        }
        clear_folder_cache_store()
        folder_cache_store.set_layout_signature(signature)
        replace_on_revalidate = true
        replace_keeps_depth = false
        user_initiated_reload()
    }

    data class ToastEvent(
        val message: String,
        val undo_label: String? = null,
        val on_undo: (() -> Unit)? = null,
        val duration_ms: Long? = null,
        val on_timeout: (() -> Unit)? = null,
        val id: Long = org.astermail.android.ui.common.next_toast_key(),
    )

    private val _toast_events = MutableSharedFlow<ToastEvent>(extraBufferCapacity = 32)
    private val _reported_phishing_ids = MutableStateFlow<Set<String>>(emptySet())
    val reported_phishing_ids: StateFlow<Set<String>> = _reported_phishing_ids.asStateFlow()
    private val _trust_links_enabled_ids = MutableStateFlow<Set<String>>(emptySet())
    val trust_links_enabled_ids: StateFlow<Set<String>> = _trust_links_enabled_ids.asStateFlow()
    private val _trust_dismissed_ids = MutableStateFlow<Set<String>>(emptySet())
    val trust_dismissed_ids: StateFlow<Set<String>> = _trust_dismissed_ids.asStateFlow()
    val toast_events: SharedFlow<ToastEvent> = _toast_events.asSharedFlow()

    private val _scheduled_discard_ids = MutableStateFlow<Set<String>>(emptySet())
    val scheduled_discard_ids: kotlinx.coroutines.flow.StateFlow<Set<String>> = _scheduled_discard_ids

    private val _batch_action_state = kotlinx.coroutines.flow.MutableStateFlow<BatchActionState?>(null)
    val batch_action_state: kotlinx.coroutines.flow.StateFlow<BatchActionState?> = _batch_action_state.asStateFlow()

    fun clear_batch_action(key: String) {
        if (_batch_action_state.value?.action_key == key) _batch_action_state.value = null
    }

    private fun emit_toast(msg: String) {
        _toast_events.tryEmit(ToastEvent(msg))
    }

    private fun emit_toast_undo(msg: String, undo_label: String, on_undo: () -> Unit) {
        _toast_events.tryEmit(ToastEvent(msg, undo_label, on_undo))
    }

    private fun accumulate_batch_action(
        action_key: String,
        thread_count: Int,
        message_fn: (Int) -> String,
        undo_label: String,
        build_undo: (prev_undo: (() -> Unit)?) -> () -> Unit,
    ) {
        val now = System.currentTimeMillis()
        val existing = _batch_action_state.value
        val (new_count, combined_undo, started_ms) = if (
            existing != null && existing.action_key == action_key && (now - existing.started_at_ms) < 4500L
        ) {
            Triple(existing.count + thread_count, build_undo(existing.on_undo), existing.started_at_ms)
        } else {
            Triple(thread_count, build_undo(null), now)
        }
        _batch_action_state.value = BatchActionState(
            action_key = action_key,
            count = new_count,
            message = message_fn(new_count),
            undo_label = undo_label,
            on_undo = combined_undo,
            started_at_ms = started_ms,
        )
    }

    fun reset_for_account_switch() {
        account_generation++
        list_owner_account = null
        envelopes_wanted = false
        envelope_asked_ids.clear()
        synchronized(resolved_reaction_cache) { resolved_reaction_cache.clear() }
        reaction_resolve_inflight.clear()
        _message_reactions.value = emptyMap()
        _reaction_placeholders.value = emptyMap()
        stuck_row_deadlines.reset()
        org.astermail.android.ui.search.clear_search_screen_cache()
        list_scroll_anchors.clear()
        consumed_scroll_top_token = 0
        offline_prefetch_job?.cancel()
        offline_prefetch_job = null
        offline_warmed_at.clear()
        inbox_load_job?.cancel()
        silent_revalidate_job?.cancel()
        refresh_job?.cancel()
        thread_load_job?.cancel()
        thread_more_job?.cancel()
        thread_load_generation++
        folder_cache.clear()
        folder_cache_time.clear()
        clear_folder_cache_store()
        item_last_confirmed.clear()
        pending_removed_ids.clear()
        restore_protected_until.clear()
        removed_protected_until.clear()
        lists_missing_item.clear()
        last_stats_load_ms = 0L
        stats_job?.cancel()
        stats_priority = false
        foreground_refresh_at_ms = 0L
        _inbox_state.update { it.copy(stats_refreshing = false) }
        stats_seed_blocked_account = current_account_id_or_null()
        stats_owner_account = null
        last_inbox_count_signal = null
        count_follow_job?.cancel()
        star_overrides.clear()
        pin_overrides.clear()
        category_overrides.clear()
        tag_overrides.clear()
        read_overrides.clear()
        read_flips.clear()
        pending_stats_deltas.clear()
        _label_unread_deltas.value = emptyMap()
        mark_read_jobs.values.forEach { it.cancel() }
        mark_read_jobs.clear()
        opened_mail_ids.clear()
        opened_thread_ids.clear()
        opened_synced_ids.clear()
        notification_reads.clear()
        opened_unread_at_open.clear()
        failed_open_ids.clear()
        labels_token = null
        replace_on_revalidate = false
        replace_keeps_depth = false
        _inbox_state.value = InboxUiState()
        _thread_state.value = ThreadUiState()
        _search_state.value = SearchUiState()
        _search_walk_active.value = false
        _inbox_attachment_ids.value = emptySet()
        inbox_attachment_probed.clear()
        search_attachment_cache.clear()
        inbox_attachment_seeded.set(false)
        _thread_count_corrections.value = emptyMap()
        sent_conversations_job?.cancel()
        org.astermail.android.ui.mail.sent_conversations.clear()
        repository.clear_account_data()
        runCatching { AsterProfileResolverHolder.shared?.clear() }
        runCatching { OwnAddressAvatars.clear() }
        runCatching { org.astermail.android.security.SenderTrustStore.clear() }
        runCatching { org.astermail.android.contacts.ContactPhotoDirectory.clear() }
        runCatching { org.astermail.android.notifications.NotificationAvatars.clear() }
        viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            runCatching { search_index_manager.clear() }
        }
    }

    private val process_observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
        when (event) {
            androidx.lifecycle.Lifecycle.Event.ON_STOP -> on_process_background()
            androidx.lifecycle.Lifecycle.Event.ON_START -> on_process_foreground()
            else -> Unit
        }
    }

    private val process_observer_registered = runCatching {
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(process_observer)
    }.isSuccess

    fun on_process_background() {
        backgrounded_at_ms = override_clock_ms()
    }

    fun on_process_foreground() {
        val held = held_for_unlock()
        wake_stuck_rows()
        val since = backgrounded_at_ms
        backgrounded_at_ms = 0L
        if (since <= 0L) return
        val now = override_clock_ms()
        val long_away = resume_refresh_due(since, now)
        val s = _inbox_state.value
        val check_due = wake_sync_due(s.list_loaded_at, 0L, now)
        if (!long_away && !check_due && !resume_stale) return
        foreground_refresh_at_ms = now
        if (long_away) refresh_stats_after_return(stale = true) else refresh_stats_after_return()
        resume_open_thread()
        if (s.is_loading_more || s.is_refreshing) return
        if (held || !list_sync_due(s, now)) return
        resume_stale = false
        _inbox_state.update { it.copy(list_stale_since = now) }
        start_wake_sync(replace_stale = true)
    }

    private fun held_for_unlock(): Boolean {
        if (!sync_paused()) return false
        unlock_check_due = true
        return true
    }

    private fun list_sync_due(state: InboxUiState, now: Long, reconnect: Boolean = false): Boolean = open_sync_due(
        list_loaded_at = state.list_loaded_at,
        announced = resume_stale,
        has_items = state.items.isNotEmpty(),
        has_error = state.error != null,
        now = now,
        window_ms = open_sync_window_ms(reconnect, state.items.size),
    )

    private fun resume_open_thread() {
        val thread = _thread_state.value
        val item = thread.item ?: return
        val can_merge = repository.is_conversation_grouping_enabled && !item.thread_token.isNullOrBlank()
        when (resume_thread_action_for(thread.is_loading, thread.messages, can_merge)) {
            resume_thread_action.merge -> revalidate_open_thread()
            resume_thread_action.reload -> refresh_current_thread()
            resume_thread_action.keep -> Unit
        }
    }

    override fun on_network_regained() {
        viewModelScope.launch {
            if (!foreground_check() || sync_paused()) return@launch
            val s = _inbox_state.value
            if (s.is_loading_more || s.is_refreshing) return@launch
            if (!wake_sync_due(s.list_loaded_at, last_wake_sync_at, override_clock_ms())) return@launch
            if (start_wake_sync(replace_stale = true)) load_stats(force = true)
        }
    }

    @Volatile private var last_wake_sync_at = 0L
    private var wake_retry_job: Job? = null

    private fun start_wake_sync(replace_stale: Boolean): Boolean {
        val s = _inbox_state.value
        val folder = s.current_folder
        val loading = s.initial || s.is_loading || inbox_load_job?.isActive == true
        if (loading && !replace_stale) return false
        val started = override_clock_ms()
        last_wake_sync_at = started
        run_wake_sync(folder)
        schedule_sync_retries(folder, started)
        return true
    }

    private fun schedule_sync_retries(folder: String, started: Long) {
        wake_retry_job?.cancel()
        wake_retry_job = viewModelScope.launch {
            for (wait in WAKE_SYNC_RETRY_DELAYS_MS) {
                delay(wait)
                val now = _inbox_state.value
                if (now.current_folder != folder || now.list_loaded_at >= started) return@launch
                if (!foreground_check()) return@launch
                if (now.is_refreshing || now.is_loading_more) return@launch
                if (silent_revalidate_job?.isActive == true || inbox_load_job?.isActive == true) continue
                last_wake_sync_at = override_clock_ms()
                run_wake_sync(folder)
            }
        }
    }

    private fun ensure_first_sync(folder: String) {
        val started = override_clock_ms()
        val busy = inbox_load_job?.isActive == true || silent_revalidate_job?.isActive == true
        if (!busy) silent_revalidate(folder)
        if (wake_retry_job?.isActive != true) schedule_sync_retries(folder, started)
    }

    private fun run_wake_sync(folder: String) {
        val s = _inbox_state.value
        val loading = s.initial || s.is_loading || inbox_load_job?.isActive == true
        if (s.items.isEmpty() && (loading || s.list_loaded_at <= 0L)) {
            load_inbox(folder, force = true)
            return
        }
        if (inbox_load_job?.isActive == true) inbox_load_job?.cancel()
        silent_revalidate(folder)
    }

    private fun refresh_stats_after_return(
        stale: Boolean = stats_stale(_inbox_state.value.stats_loaded_at, override_clock_ms()),
    ) {
        follow_count_change = true
        if (!stale) {
            load_stats(force = true)
            return
        }
        if (stats_priority && stats_job?.isActive == true) return
        if (_inbox_state.value.stats != null) _inbox_state.update { it.copy(stats_refreshing = true) }
        start_stats_fetch(debounce = false)
    }

    @Volatile private var follow_count_change = false

    private fun foreground_refresh_recent(): Boolean =
        override_clock_ms() - foreground_refresh_at_ms in 0..RESUME_FRESH_MS

    override fun onCleared() {
        if (process_observer_registered) {
            runCatching { androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.removeObserver(process_observer) }
        }
        search_index_manager.remove_read_overlay(index_read_overlay)
        message_preloader.unbind_requester(preload_requester)
        message_preloader.unbind_visible_requester(visible_preload_requester)
        live_sync_hub.unregister(this)
        super.onCleared()
    }

    private fun apply_star_overrides(items: List<InboxItem>): List<InboxItem> {
        if (star_overrides.isEmpty()) return items
        return items.map { item ->
            val override = star_overrides[item.id]
            if (override == null || override == item.is_starred) item else item.copy(is_starred = override)
        }
    }

    private fun apply_read_overrides(items: List<InboxItem>): List<InboxItem> {
        if (read_overrides.isEmpty()) return items
        return items.map { item ->
            val override = read_overrides[item.id]
            if (override == null || override == item.is_read) item else item.copy(is_read = override)
        }
    }

    private fun apply_read_and_reaction_overrides(items: List<InboxItem>): List<InboxItem> =
        apply_reaction_seen_overrides(apply_read_overrides(items))

    private fun reaction_seen_keys(item: InboxItem): List<String> = listOfNotNull(
        item.thread_token?.takeIf { it.isNotBlank() }?.let { "thread:$it" },
        "item:${item.id}",
    )

    private fun without_unseen_reaction(item: InboxItem): InboxItem = item.copy(
        has_unseen_reaction = false,
        raw_item = item.raw_item.copy(has_unseen_reaction = null),
    )

    private fun apply_reaction_seen_overrides(items: List<InboxItem>): List<InboxItem> {
        if (reaction_seen_overrides.isEmpty()) return items
        val now = android.os.SystemClock.elapsedRealtime()
        reaction_seen_overrides.entries.removeIf { now - it.value > REACTION_SEEN_OVERRIDE_MS }
        if (reaction_seen_overrides.isEmpty()) return items
        return items.map { item ->
            if (item.has_unseen_reaction && reaction_seen_keys(item).any { reaction_seen_overrides.containsKey(it) }) {
                without_unseen_reaction(item)
            } else {
                item
            }
        }
    }

    private fun mark_reactions_seen(item: InboxItem) {
        val token = item.thread_token?.takeIf { it.isNotBlank() }
        val matches: (InboxItem) -> Boolean = { other ->
            other.id == item.id || (token != null && other.thread_token == token)
        }
        val is_flagged: (InboxItem) -> Boolean = { other -> other.has_unseen_reaction && matches(other) }
        if (!item.has_unseen_reaction && _inbox_state.value.items.none(is_flagged)) return
        val now = android.os.SystemClock.elapsedRealtime()
        val keys = reaction_seen_keys(item)
        val already_sent = keys.any { key ->
            reaction_seen_overrides[key]?.let { now - it <= REACTION_SEEN_OVERRIDE_MS } == true
        }
        keys.forEach { reaction_seen_overrides[it] = now }
        val clear: (InboxItem) -> InboxItem = { other ->
            if (is_flagged(other)) without_unseen_reaction(other) else other
        }
        _inbox_state.update { state ->
            if (state.items.any(is_flagged)) state.copy(items = state.items.map(clear)) else state
        }
        _thread_state.update { thread ->
            val current = thread.item
            if (current != null && is_flagged(current)) thread.copy(item = clear(current)) else thread
        }
        folder_cache.keys.toList().forEach { key ->
            val cached = folder_cache[key] ?: return@forEach
            if (cached.items.any(is_flagged)) {
                folder_cache[key] = cached.copy(items = cached.items.map(clear))
            }
        }
        if (already_sent) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                org.astermail.android.notifications.MailPollingWorker
                    .clear_reaction_notifications(context, token, listOf(item.id))
            }
            repository.mark_reactions_seen(token, item.id)
        }
    }

    private fun apply_thread_read_overrides(state: ThreadUiState): ThreadUiState {
        if (read_overrides.isEmpty()) return state
        val item = state.item?.let { current ->
            val override = read_overrides[current.id]
            if (override == null || override == current.is_read) current else current.copy(is_read = override)
        }
        val messages = state.messages.map { message ->
            val override = read_overrides[message.id]
            if (override == null || override == message.is_read) message else message.copy(is_read = override)
        }
        return state.copy(item = item, messages = messages)
    }

    private fun stamp_read_sequence(ids: Collection<String>): Long {
        val sequence = next_mutation_sequence()
        ids.forEach { read_sequence[it] = sequence }
        return sequence
    }

    private fun current_read_ids(ids: Collection<String>, sequence: Long): List<String> =
        ids.filter { read_sequence[it] == sequence }

    private fun tag_override_key(item_id: String, tag_token: String): String =
        "$item_id $tag_token"

    private fun set_tag_override(item_id: String, tag_token: String, applied: Boolean) {
        tag_overrides[tag_override_key(item_id, tag_token)] = applied
    }

    private fun confirm_tag_override(item_id: String, tag_token: String, applied: Boolean) {
        tag_overrides.confirm(tag_override_key(item_id, tag_token), applied, TAG_CONFIRM_GRACE_MS)
        TagCountEvents.notify_changed()
    }

    private fun clear_tag_override(item_id: String, tag_token: String) {
        tag_overrides.remove(tag_override_key(item_id, tag_token))
    }

    private fun pending_tag_overrides(): Map<String, Map<String, Boolean>> {
        val snapshot = tag_overrides.snapshot()
        if (snapshot.isEmpty()) return emptyMap()
        val grouped = HashMap<String, MutableMap<String, Boolean>>()
        snapshot.forEach { (key, applied) ->
            val separator = key.indexOf(' ')
            if (separator <= 0 || separator == key.lastIndex) return@forEach
            grouped.getOrPut(key.substring(0, separator)) { LinkedHashMap() }[key.substring(separator + 1)] = applied
        }
        return grouped
    }

    private fun apply_tag_overrides(items: List<InboxItem>): List<InboxItem> {
        val pending = pending_tag_overrides()
        if (pending.isEmpty()) return items
        return items.map { item ->
            val overrides = pending[item.id] ?: return@map item
            val merged = org.astermail.android.labels.merge_tag_tokens(item.tag_tokens, overrides)
            if (merged == item.tag_tokens) {
                item
            } else {
                item.copy(tag_tokens = merged, raw_item = item.raw_item.copy(tag_tokens = merged))
            }
        }
    }

    private fun apply_tag_override(item: InboxItem): InboxItem = apply_tag_overrides(listOf(item)).first()

    private fun next_mutation_sequence(): Long = ++mutation_sequence

    private fun apply_pin_overrides(items: List<InboxItem>): List<InboxItem> {
        if (pin_overrides.isEmpty()) return items
        return items.map { item ->
            val override = pin_overrides[item.id] ?: return@map item
            val current_pin = item.raw_item.metadata?.is_pinned ?: false
            if (override == current_pin) {
                item
            } else {
                val meta = (item.raw_item.metadata
                    ?: org.astermail.android.api.mail.MailItemMetadata()).copy(is_pinned = override)
                item.copy(raw_item = item.raw_item.copy(metadata = meta))
            }
        }
    }

    internal data class MergeResult(
        val items: List<InboxItem>,
        val carried_deeper: Boolean,
    )

    private fun merge_with_previous(
        page: InboxPage,
        previous_items: List<InboxItem>,
        folder: String,
    ): MergeResult {
        val now = System.currentTimeMillis()
        page.items.forEach { item_last_confirmed[it.id] = now }
        val live_items = if (pending_removed_ids.isEmpty() && removed_protected_until.isEmpty()) {
            page.items
        } else {
            page.items.filter { !removal_suppressed(it.id, folder, now) }
        }
        if (previous_items.isEmpty()) return MergeResult(live_items, false)
        val adjusted = folder_cache_carry_decrypted(live_items, previous_items)
        val page_ids = adjusted.mapTo(HashSet()) { it.id }
        val ascending = list_order != null
        val whole_scope = !page.has_more
        val boundary = revalidation_boundary_ms(live_items, ascending)
        var carried_deeper = false
        val carried = previous_items.filter { prev ->
            if (prev.id in page_ids || removal_suppressed(prev.id, folder, now)) return@filter false
            if (!folder_matches(folder, prev)) return@filter false
            if (restore_protected(prev.id, now)) return@filter true
            if (prev.id in page.raw_ids) return@filter true
            if (whole_scope || page.drop_unverified) return@filter false
            val deeper = is_beyond_boundary(prev, boundary, ascending)
            if (deeper) carried_deeper = true
            deeper
        }
        carried.forEach { item_last_confirmed[it.id] = now }
        return MergeResult(adjusted + carried, carried_deeper)
    }

    private val demo_dismissed_prefs by lazy {
        context.getSharedPreferences("aster_demo_phish", Context.MODE_PRIVATE)
    }

    private fun demo_dismissed(): Boolean =
        demo_dismissed_prefs.getBoolean("dismissed", false)

    private fun dismiss_demo() {
        demo_dismissed_prefs.edit().putBoolean("dismissed", true).apply()
    }

    private fun apply_demo_overlay(items: List<InboxItem>, folder: String): List<InboxItem> {
        return apply_pending_actions(
            folder,
            items.filter { it.id != DEMO_PHISH_ITEM_ID },
            repository.pending_actions_for_current_account(),
        )
    }

    private fun observe_pending_actions() {
        val actions_flow = repository.pending_actions ?: return
        viewModelScope.launch {
            var had_pending = false
            actions_flow
                .map { all ->
                    val account = repository.current_account_id()
                    all.filter { it.account_id == account }
                }
                .distinctUntilChanged()
                .collect { actions ->
                    if (actions.isNotEmpty()) {
                        _inbox_state.update { state ->
                            val patched = apply_pending_actions(state.current_folder, state.items, actions)
                            if (patched == state.items) state else state.copy(items = patched)
                        }
                    }
                    val drained = had_pending && actions.isEmpty()
                    had_pending = actions.isNotEmpty()
                    if (drained && foreground_check()) {
                        folder_cache_time.clear()
                        load_stats(force = true)
                        TagCountEvents.notify_changed()
                        val state = _inbox_state.value
                        if (!state.is_loading && !state.is_refreshing) silent_revalidate(state.current_folder)
                    }
                }
        }
        val online_flow = repository.network_online ?: return
        viewModelScope.launch {
            online_flow
                .drop(1)
                .distinctUntilChanged()
                .filter { it }
                .collect {
                    retry_offline_thread()
                    wake_stuck_rows()
                    runCatching { repository.drain_pending_actions_now() }
                }
        }
    }

    private var offline_retry_item_id: String? = null

    private var offline_prefetch_job: kotlinx.coroutines.Job? = null

    private val offline_warmed_at = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun retry_offline_thread() {
        val item_id = offline_retry_item_id ?: return
        offline_retry_item_id = null
        val state = _thread_state.value
        val showing_saved_copy = state.offline && state.item?.id == item_id
        if (!showing_saved_copy && (state.item != null || state.error == null)) return
        load_thread(item_id)
    }

    private fun schedule_offline_prefetch(items: List<InboxItem>) {
        if (offline_prefetch_job?.isActive == true) return
        val snapshot = items.toList()
        val gen = account_generation
        offline_prefetch_job = viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(OFFLINE_PREFETCH_DELAY_MS)
            if (gen != account_generation) return@launch
            runCatching { repository.prefetch_threads_for_offline(snapshot) }
            if (gen != account_generation) return@launch
            warm_folders_for_offline(gen)
        }
    }

    private suspend fun warm_folders_for_offline(gen: Int) {
        val now = System.currentTimeMillis()
        for (folder in OFFLINE_WARM_FOLDERS) {
            if (gen != account_generation) return
            if (org.astermail.android.api.network.low_network_state.extend_timeouts()) return
            if (!repository.is_network_available()) return
            if (_inbox_state.value.is_loading) return
            val last_warm = maxOf(folder_cache_time[folder] ?: 0L, offline_warmed_at[folder] ?: 0L)
            if (now - last_warm < OFFLINE_WARM_FOLDER_FRESH_MS) continue
            if (_inbox_state.value.current_folder == folder) continue
            val page = try {
                kotlinx.coroutines.withTimeoutOrNull(OFFLINE_WARM_FOLDER_TIMEOUT_MS) {
                    fetch_for_folder(folder).getOrNull()
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            } ?: return
            val items = page.items.filter { folder_matches(folder, it) }
            val persisted = kotlinx.coroutines.withContext(Dispatchers.Main.immediate) {
                if (gen != account_generation) return@withContext null
                if (_inbox_state.value.current_folder == folder) return@withContext false
                offline_warmed_at[folder] = System.currentTimeMillis()
                if (!folder_cache_should_warm(items.isEmpty(), whole_scope = !page.has_more)) return@withContext false
                persist_folder_rows(folder, items)
                items.isNotEmpty()
            } ?: return
            if (!persisted) continue
            if (folder != "drafts" && gen == account_generation) {
                runCatching { repository.prefetch_threads_for_offline(items, OFFLINE_WARM_THREAD_LIMIT) }
            }
        }
    }

    private suspend fun offline_message_from_seed(seed: InboxItem): ThreadMessageDecrypted? {
        val message = try {
            single_message_from_item(seed)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return null
        }
        if (message.is_undecryptable || message.is_body_pending) return null
        if (message.body_text.isBlank() && message.body_html.isNullOrBlank()) return null
        return message
    }

    private fun handle_demo_in(item_ids: List<String>): List<String> {
        if (DEMO_PHISH_ITEM_ID !in item_ids) return item_ids
        dismiss_demo()
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.filter { it.id != DEMO_PHISH_ITEM_ID },
        )
        folder_cache.keys.toList().forEach { k ->
            val s = folder_cache[k] ?: return@forEach
            folder_cache[k] = s.copy(items = s.items.filter { it.id != DEMO_PHISH_ITEM_ID })
        }
        return item_ids.filter { it != DEMO_PHISH_ITEM_ID }
    }

    fun set_list_order(order: String?) {
        if (list_order == order) return
        list_order = order
        on_list_layout_changed { reload_keeping_items(replace_items = true) }
    }

    @Volatile private var replace_on_revalidate = false

    @Volatile private var replace_keeps_depth = false

    private suspend fun verify_loaded_rows(
        first: InboxPage,
        folder: String,
        is_read: Boolean?,
        include_envelope: Boolean?,
        still_current: () -> Boolean,
    ): InboxPage {
        val state = _inbox_state.value
        val head = fill_new_rows(first, state.items)
        if (!revalidation_walks_shown_rows(replace_on_revalidate, replace_keeps_depth, state.current_folder == folder)) {
            return head
        }
        val now = System.currentTimeMillis()
        val shown = state.items.filter {
            folder_matches(folder, it) && !restore_protected(it.id, now) && !removal_suppressed(it.id, folder, now)
        }
        val ascending = list_order != null
        if (!has_unchecked_rows(head, shown, ascending)) return head
        if (!replace_on_revalidate && still_current()) show_first_page(head, folder)
        val walk_page_size = org.astermail.android.api.network.effective_inbox_page_size(
            configured_page_size = org.astermail.android.api.network.MAX_INBOX_PAGE_SIZE,
            low_network = org.astermail.android.api.network.low_network_state.active(),
        )
        val walked = collect_revalidation_pages(head, shown, ascending) { cursor ->
            fetch_for_folder(
                folder,
                cursor = cursor,
                limit = walk_page_size,
                is_read = is_read,
                has_attachments = list_attachment_filter_query(state.read_filter)
                    .takeIf { state.current_folder == folder },
                include_envelope = include_envelope,
            )
        }
        return fill_new_rows(walked, _inbox_state.value.items)
    }

    private fun show_first_page(page: InboxPage, folder: String) {
        val merge = merge_with_previous(page, _inbox_state.value.items, folder)
        val items = apply_demo_overlay(
            apply_tag_overrides(apply_category_overrides(apply_pin_overrides(apply_star_overrides(apply_read_and_reaction_overrides(merge.items))))),
            folder,
        )
        _inbox_state.update { it.copy(items = items) }
    }

    private fun merge_page(page: InboxPage, prior_items: List<InboxItem>, folder: String): MergeResult {
        if (!replace_on_revalidate) return merge_with_previous(page, prior_items, folder)
        replace_on_revalidate = false
        replace_keeps_depth = false
        val replaced = merge_with_previous(page, emptyList(), folder)
        return replaced.copy(items = folder_cache_carry_decrypted(replaced.items, prior_items))
    }

    private suspend fun fill_new_rows(page: InboxPage, shown: List<InboxItem>): InboxPage {
        if (shown.isEmpty()) return page
        val shown_ids = shown.mapTo(HashSet()) { it.id }
        val rows = page.items.filter { it.is_envelope_missing && it.id !in shown_ids }
        if (rows.isEmpty()) return page
        val filled = HashMap<String, InboxItem>()
        kotlinx.coroutines.withTimeoutOrNull(NEW_ROW_FILL_BUDGET_MS) {
            filled.putAll(indexed_rows_for(rows))
            val remaining = rows.filter { it.id !in filled }
            if (remaining.isEmpty()) return@withTimeoutOrNull
            try {
                filled.putAll(repository.refill_missing_envelopes(remaining, NEW_ROW_FILL_BUDGET_MS))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                return@withTimeoutOrNull
            }
        }
        return page.copy(items = replace_refilled_items(page.items, filled))
    }

    private fun reload_keeping_items(replace_items: Boolean, keep_inflight_load: Boolean = false) {
        val current = _inbox_state.value
        val folder = current.current_folder
        if (current.items.isEmpty()) {
            if (keep_inflight_load && inbox_load_job?.isActive == true && (current.is_loading || current.initial)) return
            inbox_load_job?.cancel()
            silent_revalidate_job?.cancel()
            folder_cache.remove(folder)
            folder_cache_time.remove(folder)
            load_inbox(folder, force = true)
            return
        }
        if (replace_items) {
            replace_on_revalidate = true
            replace_keeps_depth = false
        }
        inbox_load_job?.cancel()
        if (current.is_loading || current.initial) {
            _inbox_state.value = current.copy(is_loading = false, initial = false, cache_pending = false)
        }
        silent_revalidate(folder)
    }

    fun set_page_size(size: Int) {
        configured_page_size = size
        val clamped = org.astermail.android.api.network.effective_inbox_page_size(
            configured_page_size = size,
            low_network = org.astermail.android.api.network.low_network_state.active(),
        )
        if (page_size == clamped) return
        page_size = clamped
        reload_keeping_items(replace_items = false, keep_inflight_load = true)
    }

    fun load_inbox(folder: String = "inbox", force: Boolean = false) {
        list_owner()
        load_more_failures = 0
        load_more_retry_at = 0L
        val current = _inbox_state.value
        val current_filtered = !read_filter_allows_cache_write(current.read_filter)
        if (current_filtered && current.current_folder == folder) {
            reload_filtered_list(folder, current, force)
            return
        }
        if (!current_filtered && current.current_folder != folder && folder_cache_time.containsKey(current.current_folder)) {
            folder_cache[current.current_folder] = current
        }
        if (current_filtered) {
            load_more_job?.cancel()
            load_all_remaining_job?.cancel()
            filtered_list_time = 0L
        }
        if (!force && current.items.isNotEmpty() && current.current_folder == folder) {
            if (shown_list_needs_first_sync(
                    list_loaded_at = current.list_loaded_at,
                    is_refreshing = current.is_refreshing,
                    load_active = false,
                    revalidate_active = false,
                )
            ) {
                ensure_first_sync(folder)
            }
            return
        }
        if (force && current.items.isNotEmpty() && current.current_folder == folder && !folder_cache.containsKey(folder)) {
            folder_cache[folder] = current
        }
        val cached = folder_cache[folder]
        if (cached != null && cached.items.isNotEmpty()) {
            inbox_load_job?.cancel()
            silent_revalidate_job?.cancel()
            val warm = cached.copy(
                items = apply_demo_overlay(
                    apply_tag_overrides(
                        apply_category_overrides(
                            apply_pin_overrides(
                                apply_star_overrides(apply_read_and_reaction_overrides(strip_removed(cached.items, folder))),
                            ),
                        ),
                    ),
                    folder,
                ),
                is_loading = false,
                initial = false,
                is_refreshing = false,
                is_loading_more = false,
                error = null,
                current_folder = folder,
                stats = current.stats ?: cached.stats,
                cache_pending = false,
                read_filter = ListReadFilter.all,
            )
            _inbox_state.value = warm
            val age = System.currentTimeMillis() - (folder_cache_time[folder] ?: 0L)
            if (force || age > 30_000L) {
                silent_revalidate(folder)
            }
            return
        }
        inbox_load_job?.cancel()
        silent_revalidate_job?.cancel()
        offline_prefetch_job?.cancel()
        offline_prefetch_job = null
        val probed = disk_probed.contains(folder)
        val seeded = strip_removed(
            disk_rows[folder].orEmpty().filter { folder_matches(folder, it) },
            folder,
        )
        if (seeded.isNotEmpty()) {
            val warmed_at = System.currentTimeMillis()
            seeded.forEach { item_last_confirmed.putIfAbsent(it.id, warmed_at) }
        }
        _inbox_state.value = InboxUiState(
            items = if (seeded.isEmpty()) {
                emptyList()
            } else {
                apply_demo_overlay(
                    apply_tag_overrides(apply_category_overrides(apply_pin_overrides(apply_star_overrides(apply_read_and_reaction_overrides(seeded))))),
                    folder,
                )
            },
            is_loading = true,
            initial = seeded.isEmpty(),
            cache_pending = seeded.isEmpty() && !probed,
            current_folder = folder,
            stats = current.stats,
            stats_loaded_at = current.stats_loaded_at,
        )
        if (!probed) prime_folder_cache(folder)
        val load_gen = ++inbox_load_generation
        val include_envelope = list_refresh_include_envelope(seeded)
        inbox_load_job = viewModelScope.launch {
            val first_fetch = async {
                runCatching {
                    kotlinx.coroutines.withTimeout(INBOX_FETCH_BACKSTOP_MS) {
                        fetch_for_folder(folder, include_envelope = include_envelope).getOrThrow()
                    }
                }
            }
            if (_inbox_state.value.items.isEmpty()) {
                val warm_age = System.currentTimeMillis() - search_index_manager.last_inbox_sync_at()
                val warm_is_fresh = warm_age in 0..WARM_CACHE_MAX_AGE_MS
                val warm_is_usable = warm_age in 0..WARM_CACHE_STALE_MAX_AGE_MS
                val warm_window = if (warm_is_fresh) WARM_CACHE_WINDOW else page_size
                val persisted = if (list_order == null && folder == "inbox" && warm_is_usable) {
                    runCatching {
                        kotlinx.coroutines.withTimeoutOrNull(WARM_CACHE_READ_TIMEOUT_MS) {
                            search_index_manager.get_warm_items(warm_window)
                        }
                    }.getOrNull().orEmpty()
                } else {
                    emptyList()
                }
                if (persisted.size >= WARM_CACHE_MIN_ITEMS &&
                    _inbox_state.value.current_folder == folder &&
                    load_gen == inbox_load_generation &&
                    read_filter_allows_cache_write(_inbox_state.value.read_filter)
                ) {
                    run {
                        val items = strip_removed(
                            persisted.map { it.to_inbox_item() }.filter { folder_matches(folder, it) },
                            folder,
                        )
                        if (items.size >= WARM_CACHE_MIN_ITEMS) {
                            val warmed_at = System.currentTimeMillis()
                            items.forEach { item_last_confirmed.putIfAbsent(it.id, warmed_at) }
                            _inbox_state.value = _inbox_state.value.copy(
                                items = apply_demo_overlay(apply_tag_overrides(apply_category_overrides(apply_pin_overrides(apply_star_overrides(apply_read_and_reaction_overrides(items))))), folder),
                                initial = false,
                                cache_pending = false,
                            )
                        }
                    }
                }
            }
            var result = first_fetch.await()
            if (result.isFailure &&
                load_gen == inbox_load_generation &&
                _inbox_state.value.current_folder == folder &&
                !is_offline_failure(result.exceptionOrNull()) &&
                !is_cancellation(result.exceptionOrNull()) &&
                !is_permanent_load_failure(result.exceptionOrNull()) &&
                result.exceptionOrNull() !is org.astermail.android.api.ApiError.UnauthorizedError
            ) {
                kotlinx.coroutines.delay(500L)
                result = runCatching {
                    kotlinx.coroutines.withTimeout(INBOX_FETCH_BACKSTOP_MS) {
                        fetch_for_folder(folder, include_envelope = include_envelope).getOrThrow()
                    }
                }
            }
            if (load_gen != inbox_load_generation) return@launch
            result = result.map { page ->
                verify_loaded_rows(page, folder, is_read = null, include_envelope = include_envelope) {
                    load_gen == inbox_load_generation &&
                        _inbox_state.value.current_folder == folder &&
                        read_filter_allows_cache_write(_inbox_state.value.read_filter)
                }
            }
            if (_inbox_state.value.current_folder != folder) return@launch
            if (load_gen != inbox_load_generation) return@launch
            if (!read_filter_allows_cache_write(_inbox_state.value.read_filter)) return@launch
            if (is_cancellation(result.exceptionOrNull())) return@launch
            result.fold(
                onSuccess = { page ->
                    if (BuildConfig.DEBUG && (folder.startsWith("label:") || folder.startsWith("tag:"))) {
                        android.util.Log.d(
                            "MailVM",
                            "label_load folder=$folder api_items=${page.items.size} archived_in_api=${page.items.count { it.is_archived }} total=${page.total}",
                        )
                    }
                    val prior = _inbox_state.value
                    val merge = merge_page(page, prior.items, folder)
                    val merged_items = apply_demo_overlay(
                        apply_tag_overrides(apply_category_overrides(apply_pin_overrides(apply_star_overrides(apply_read_and_reaction_overrides(merge.items))))),
                        folder,
                    )
                    _inbox_state.value = prior.copy(
                        items = merged_items,
                        is_loading = false,
                        initial = false,
                        cache_pending = false,
                        list_loaded_at = override_clock_ms(),
                        has_more = if (merge.carried_deeper && prior.next_cursor != null) prior.has_more else page.has_more,
                        next_cursor = if (merge.carried_deeper && prior.next_cursor != null) prior.next_cursor else page.next_cursor,
                        total = page.total ?: prior.total,
                    )
                    folder_cache[folder] = _inbox_state.value
                    folder_cache_time[folder] = System.currentTimeMillis()
                    search_index_manager.on_items_loaded(apply_read_overrides(page.items))
                    if (folder == "inbox" && list_order == null) search_index_manager.mark_inbox_synced()
                    reconcile_cache_window(folder, page)
                    search_index_manager.ensure_index_built()
                },
                onFailure = { t ->
                    val keep_items = _inbox_state.value.items.isNotEmpty()
                    if (keep_items && wake_retry_job?.isActive != true) schedule_sync_retries(folder, override_clock_ms())
                    val known_empty = is_offline_failure(t) && folder_known_empty(folder, _inbox_state.value.stats)
                    _inbox_state.value = _inbox_state.value.copy(
                        is_loading = false,
                        initial = false,
                        cache_pending = false,
                        error = if (keep_items || known_empty) null else friendly_load_error(t),
                    )
                },
            )
        }
        inbox_load_job?.invokeOnCompletion {
            if (load_gen != inbox_load_generation) return@invokeOnCompletion
            val state = _inbox_state.value
            if (state.current_folder == folder && (state.is_loading || state.initial || state.cache_pending)) {
                _inbox_state.value = state.copy(is_loading = false, initial = false, cache_pending = false)
            }
        }
    }

    internal var foreground_check: () -> Boolean = {
        runCatching {
            androidx.lifecycle.ProcessLifecycleOwner.get()
                .lifecycle.currentState
                .isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        }.getOrDefault(true)
    }

    @Volatile private var resume_stale = false

    @Volatile private var unlock_check_due = false

    fun refresh_on_resume(folder: String) {
        val current = _inbox_state.value
        val same_folder = current.current_folder == folder
        if (foreground_refresh_recent() && same_folder && !resume_stale) return
        refresh_stats_after_return()
        if (same_folder && (held_for_unlock() || !list_sync_due(current, override_clock_ms()))) return
        resume_stale = false
        if (same_folder && current.list_loaded_at > 0L && current.items.isNotEmpty() && !current.is_loading) {
            silent_revalidate(folder)
        } else {
            load_inbox(folder, force = true)
        }
        retry_resume_revalidate(folder)
    }

    fun refresh_after_background() {
        if (foreground_refresh_recent() && !resume_stale) return
        refresh_stats_after_return()
        val s = _inbox_state.value
        if (!held_for_unlock() && !inbox_busy(s) && list_sync_due(s, override_clock_ms())) {
            resume_stale = false
            silent_revalidate(s.current_folder)
            retry_resume_revalidate(s.current_folder)
        }
        resume_open_thread()
    }

    private var resume_retry_job: Job? = null

    private fun retry_resume_revalidate(folder: String) {
        val started = System.currentTimeMillis()
        resume_retry_job?.cancel()
        resume_retry_job = viewModelScope.launch {
            delay(RESUME_RETRY_MS)
            if (!resume_retry_due(list_loaded_time(folder), started)) return@launch
            if (silent_revalidate_job?.isActive == true || !foreground_check()) return@launch
            val s = _inbox_state.value
            if (s.current_folder != folder || s.is_loading || s.is_loading_more || s.is_refreshing) return@launch
            silent_revalidate(folder)
        }
    }

    fun foreground_fallback_tick(live_sync_connected: Boolean) {
        if (!foreground_check()) return
        val s = _inbox_state.value
        if (s.is_loading || s.is_loading_more || s.is_refreshing) return
        if (!fallback_tick_due(live_sync_connected, s.list_loaded_at, last_live_event_at, override_clock_ms())) return
        silent_revalidate(s.current_folder)
    }

    private var live_sync_job: Job? = null

    @Volatile private var last_live_event_at = 0L

    @Volatile private var live_change_pending = false

    private fun sync_paused(): Boolean = runCatching { repository.session_locked() }.getOrDefault(false)

    private fun inbox_busy(s: InboxUiState): Boolean =
        s.initial || s.is_loading || s.is_loading_more || s.is_refreshing

    override fun on_live_sync_event(event: LiveSyncEvent) {
        last_live_event_at = override_clock_ms()
        if (sync_paused()) return
        if (event == LiveSyncEvent.connected) follow_count_change = true else live_change_pending = true
        live_sync_job?.cancel()
        live_sync_job = viewModelScope.launch {
            kotlinx.coroutines.delay(LIVE_SYNC_DEBOUNCE_MS)
            if (sync_paused()) return@launch
            revalidate_open_thread()
            load_stats(force = true)
            TagCountEvents.notify_changed()
            if (inbox_busy(_inbox_state.value)) {
                kotlinx.coroutines.withTimeoutOrNull(LIVE_SYNC_PENDING_WAIT_MS) {
                    _inbox_state.first { !inbox_busy(it) }
                } ?: return@launch
                if (sync_paused()) return@launch
            }
            val s = _inbox_state.value
            val unlocked = unlock_check_due
            unlock_check_due = false
            if (!live_change_pending &&
                (silent_revalidate_job?.isActive == true || !list_sync_due(s, override_clock_ms(), reconnect = !unlocked))
            ) {
                return@launch
            }
            live_change_pending = false
            silent_revalidate(s.current_folder)
            if (unlocked) retry_resume_revalidate(s.current_folder)
        }
    }

    override fun on_live_sync_poll() {
        if (sync_paused() || !foreground_check()) return
        revalidate_open_thread()
        val s = _inbox_state.value
        if (inbox_busy(s) || silent_revalidate_job?.isActive == true) return
        load_stats(force = true)
        silent_revalidate(s.current_folder)
    }

    override fun on_live_mail_mutation(action: String, item_ids: List<String>) {
        if (item_ids.isEmpty() || !is_remote_removal_action(action)) return
        val now = System.currentTimeMillis()
        val ids = item_ids.filter { !restore_protected(it, now) }.toSet()
        if (ids.isEmpty()) return
        val current = _inbox_state.value
        val kept = remove_remote_mutation_rows(current.current_folder, current.items, action, ids)
        if (kept.size != current.items.size) _inbox_state.value = current.copy(items = kept)
        folder_cache.keys.toList().forEach { folder ->
            val cached = folder_cache[folder] ?: return@forEach
            val rows = remove_remote_mutation_rows(folder, cached.items, action, ids)
            if (rows.size != cached.items.size) folder_cache[folder] = cached.copy(items = rows)
        }
        disk_rows.keys.toList().forEach { folder ->
            val rows = disk_rows[folder] ?: return@forEach
            val left = remove_remote_mutation_rows(folder, rows, action, ids)
            if (left.size != rows.size) disk_rows[folder] = left
        }
        if (action == "delete") {
            remove_search_items(ids.toList())
            viewModelScope.launch { runCatching { search_index_manager.remove_items(ids.toList()) } }
        }
    }

    private fun note_envelopes_fetched(page: InboxPage) {
        envelopes_wanted = false
        page.items.filter(::row_wants_envelope).forEach { envelope_asked_ids.add(it.id) }
    }

    private fun silent_revalidate(folder: String) {
        if (_inbox_state.value.is_refreshing) return
        silent_revalidate_job?.cancel()
        silent_revalidate_started_at = override_clock_ms()
        val gen = account_generation
        val load_gen = inbox_load_generation
        val refresh_gen = refresh_generation
        val read_filter = current_read_filter(folder)
        val include_envelope =
            if (envelopes_wanted) null else list_refresh_include_envelope(_inbox_state.value.items, envelope_asked_ids)
        silent_revalidate_job = viewModelScope.launch {
            val is_read = list_read_filter_query(read_filter)
            val result = runCatching {
                kotlinx.coroutines.withTimeout(INBOX_FETCH_BACKSTOP_MS) {
                    fetch_for_folder(folder, is_read = is_read, has_attachments = list_attachment_filter_query(read_filter), include_envelope = include_envelope).getOrThrow()
                }
            }.map { page ->
                verify_loaded_rows(page, folder, is_read, include_envelope) {
                    account_generation == gen &&
                        inbox_load_generation == load_gen &&
                        refresh_generation == refresh_gen &&
                        _inbox_state.value.current_folder == folder &&
                        _inbox_state.value.read_filter == read_filter
                }
            }
            if (account_generation != gen) return@launch
            if (inbox_load_generation != load_gen || refresh_generation != refresh_gen) return@launch
            if (_inbox_state.value.current_folder != folder) return@launch
            if (_inbox_state.value.read_filter != read_filter) return@launch
            if (_inbox_state.value.is_refreshing) return@launch
            result.onSuccess { page ->
                if (include_envelope == null) note_envelopes_fetched(page)
                val prior = _inbox_state.value
                val merge = merge_page(page, prior.items, folder)
                val merged_items = apply_demo_overlay(
                    apply_tag_overrides(apply_category_overrides(apply_pin_overrides(apply_star_overrides(apply_read_and_reaction_overrides(merge.items))))),
                    folder,
                )
                _inbox_state.value = prior.copy(
                    items = merged_items,
                    is_loading = false,
                    initial = false,
                    cache_pending = false,
                    error = null,
                    list_loaded_at = override_clock_ms(),
                    has_more = if (merge.carried_deeper && prior.next_cursor != null) prior.has_more else page.has_more,
                    next_cursor = if (merge.carried_deeper && prior.next_cursor != null) prior.next_cursor else page.next_cursor,
                    total = page.total ?: prior.total,
                )
                search_index_manager.on_items_loaded(apply_read_overrides(page.items))
                if (read_filter_allows_cache_write(read_filter)) {
                    folder_cache[folder] = _inbox_state.value
                    folder_cache_time[folder] = System.currentTimeMillis()
                    if (folder == "inbox" && list_order == null) search_index_manager.mark_inbox_synced()
                    reconcile_cache_window(folder, page)
                } else {
                    filtered_list_time = System.currentTimeMillis()
                }
                search_index_manager.ensure_index_built()
            }
            result.onFailure {
                if (coroutineContext[Job]?.isActive == false) return@onFailure
                _inbox_state.update { it.copy(list_stale_since = 0L) }
            }
        }
    }

    private fun current_read_filter(folder: String): ListReadFilter {
        val state = _inbox_state.value
        return if (state.current_folder == folder) state.read_filter else ListReadFilter.all
    }

    private fun list_loaded_time(folder: String): Long? =
        if (read_filter_allows_cache_write(current_read_filter(folder))) {
            folder_cache_time[folder]
        } else {
            filtered_list_time.takeIf { it > 0L }
        }

    private fun cancel_list_jobs() {
        inbox_load_job?.cancel()
        silent_revalidate_job?.cancel()
        load_more_job?.cancel()
        refresh_job?.cancel()
        load_all_remaining_job?.cancel()
        resume_retry_job?.cancel()
        inbox_load_generation++
        load_more_generation++
        refresh_generation++
        load_more_failures = 0
        load_more_retry_at = 0L
    }

    fun set_read_filter(filter: ListReadFilter) {
        val current = _inbox_state.value
        val folder = current.current_folder
        val wanted = effective_read_filter(folder, filter)
        if (current.read_filter == wanted) return
        cancel_list_jobs()
        filtered_list_time = 0L
        replace_on_revalidate = false
        replace_keeps_depth = false
        val filtered = !read_filter_allows_cache_write(wanted)
        val kept = items_matching_read_filter(current.items, wanted)
        _inbox_state.value = InboxUiState(
            items = kept,
            is_loading = filtered,
            initial = kept.isEmpty(),
            current_folder = folder,
            stats = current.stats,
            stats_loaded_at = current.stats_loaded_at,
            read_filter = wanted,
        )
        if (filtered) {
            load_filtered_first_page(folder, wanted)
        } else {
            load_inbox(folder, force = true)
        }
    }

    fun drop_read_filter() {
        val current = _inbox_state.value
        if (read_filter_allows_cache_write(current.read_filter)) return
        cancel_list_jobs()
        filtered_list_time = 0L
        _inbox_state.value = InboxUiState(
            current_folder = current.current_folder,
            stats = current.stats,
            stats_loaded_at = current.stats_loaded_at,
        )
    }

    private fun reload_filtered_list(folder: String, current: InboxUiState, force: Boolean) {
        if (current.items.isNotEmpty()) {
            if (force) silent_revalidate(folder)
            return
        }
        if (current.is_loading && inbox_load_job?.isActive == true) return
        if (!force && !current.initial && current.error == null) return
        inbox_load_job?.cancel()
        silent_revalidate_job?.cancel()
        _inbox_state.value = current.copy(is_loading = true, error = null, cache_pending = false)
        load_filtered_first_page(folder, current.read_filter)
    }

    private fun load_filtered_first_page(folder: String, read_filter: ListReadFilter) {
        val gen = account_generation
        val load_gen = ++inbox_load_generation
        val is_read = list_read_filter_query(read_filter)
        inbox_load_job = viewModelScope.launch {
            var result = runCatching {
                kotlinx.coroutines.withTimeout(INBOX_FETCH_BACKSTOP_MS) {
                    fetch_for_folder(folder, is_read = is_read, has_attachments = list_attachment_filter_query(read_filter)).getOrThrow()
                }
            }
            if (result.isFailure &&
                load_gen == inbox_load_generation &&
                !is_offline_failure(result.exceptionOrNull()) &&
                !is_cancellation(result.exceptionOrNull()) &&
                !is_permanent_load_failure(result.exceptionOrNull()) &&
                result.exceptionOrNull() !is org.astermail.android.api.ApiError.UnauthorizedError
            ) {
                kotlinx.coroutines.delay(500L)
                result = runCatching {
                    kotlinx.coroutines.withTimeout(INBOX_FETCH_BACKSTOP_MS) {
                        fetch_for_folder(folder, is_read = is_read, has_attachments = list_attachment_filter_query(read_filter)).getOrThrow()
                    }
                }
            }
            if (account_generation != gen || load_gen != inbox_load_generation) return@launch
            val prior = _inbox_state.value
            if (prior.current_folder != folder || prior.read_filter != read_filter) return@launch
            if (is_cancellation(result.exceptionOrNull())) return@launch
            result.fold(
                onSuccess = { page ->
                    val merge = merge_with_previous(page, emptyList(), folder)
                    _inbox_state.value = prior.copy(
                        items = apply_demo_overlay(
                            apply_tag_overrides(apply_category_overrides(apply_pin_overrides(apply_star_overrides(apply_read_overrides(merge.items))))),
                            folder,
                        ),
                        is_loading = false,
                        initial = false,
                        cache_pending = false,
                        error = null,
                        list_loaded_at = override_clock_ms(),
                        has_more = page.has_more,
                        next_cursor = page.next_cursor,
                        total = page.total ?: 0,
                    )
                    filtered_list_time = System.currentTimeMillis()
                    search_index_manager.on_items_loaded(apply_read_overrides(page.items))
                },
                onFailure = { t ->
                    _inbox_state.value = prior.copy(
                        is_loading = false,
                        initial = false,
                        cache_pending = false,
                        error = if (prior.items.isNotEmpty()) null else friendly_load_error(t),
                    )
                },
            )
        }
        inbox_load_job?.invokeOnCompletion {
            if (load_gen != inbox_load_generation) return@invokeOnCompletion
            val state = _inbox_state.value
            if (state.current_folder == folder && (state.is_loading || state.initial || state.cache_pending)) {
                _inbox_state.value = state.copy(is_loading = false, initial = false, cache_pending = false)
            }
        }
    }

    private suspend fun reconcile_cache_window(folder: String, page: InboxPage) {
        if (folder != "inbox") return
        if (page.items.isEmpty() && page.has_more) return
        if (page.items.isNotEmpty()) schedule_offline_prefetch(page.items)
        if (list_order != null) return
        val whole_scope = !page.has_more
        val min_timestamp = page.items.minOfOrNull { it.timestamp }.orEmpty()
        val returned_ids = page.items.mapTo(HashSet()) { it.id }
        returned_ids.addAll(page.raw_ids)
        val returned_thread_tokens = page.items.mapNotNullTo(HashSet()) { it.thread_token }
        val protected_ids = if (whole_scope) index_protected_ids() else emptySet()
        runCatching {
            search_index_manager.reconcile_inbox_window(
                returned_ids,
                returned_thread_tokens,
                min_timestamp,
                whole_scope = whole_scope,
                protected_ids = protected_ids,
            )
        }
    }

    private fun index_protected_ids(): Set<String> {
        val now = System.currentTimeMillis()
        val protected_ids = restore_protected_until.keys.filterTo(HashSet()) { restore_protected(it, now) }
        repository.pending_actions_for_current_account().forEach { protected_ids.addAll(it.id_set) }
        return protected_ids
    }

    private fun load_more_cooling_down(): Boolean =
        load_more_failures >= LOAD_MORE_FAILURE_LIMIT && load_more_clock_ms() < load_more_retry_at

    fun load_older_on_tap(tab_filter: ((InboxItem) -> Boolean)? = null) {
        if (load_more_cooling_down()) {
            emit_toast(context.getString(R.string.older_messages_failed))
        } else {
            load_more(tab_filter)
        }
    }

    fun load_more(tab_filter: ((InboxItem) -> Boolean)? = null) {
        val state = _inbox_state.value
        if (state.is_loading || !state.has_more) return
        if (state.is_loading_more && load_more_job?.isActive == true) return
        if (load_more_cooling_down()) return
        if (load_more_failures >= LOAD_MORE_FAILURE_LIMIT) {
            load_more_failures = 0
            load_more_retry_at = 0L
        }
        val started_folder = state.current_folder
        val started_filter = state.read_filter
        val is_read = list_read_filter_query(started_filter)
        var cursor = state.next_cursor?.let {
            if (folder_uses_offset_cursor(started_folder)) {
                rebase_offset_cursor(it, read_filter_offset_base(
                    state.items.map { item ->
                        if (started_filter == ListReadFilter.attachments) item.has_attachments else item.is_read
                    },
                    started_filter,
                ))
            } else {
                it
            }
        } ?: return
        _inbox_state.update { it.copy(is_loading_more = true) }
        val load_more_gen = ++load_more_generation
        val scan_limit = if (tab_filter != null) {
            org.astermail.android.api.network.effective_inbox_page_size(
                configured_page_size = org.astermail.android.api.network.MAX_INBOX_PAGE_SIZE,
                low_network = org.astermail.android.api.network.low_network_state.active(),
            )
        } else {
            page_size
        }
        load_more_job = viewModelScope.launch {
            var pages_scanned = 0
            var tab_rows_added = 0
            val scan_started_at = load_more_clock_ms()
            while (true) {
                var fetch_cancelled = false
                var auth_failed = false
                val page = try {
                    val result = fetch_for_folder(started_folder, cursor, limit = scan_limit, is_read = is_read, has_attachments = list_attachment_filter_query(started_filter))
                    if (result.exceptionOrNull() is kotlinx.coroutines.CancellationException) {
                        fetch_cancelled = true
                        null
                    } else {
                        auth_failed = result.exceptionOrNull() is org.astermail.android.api.ApiError.UnauthorizedError
                        result.getOrNull()
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: org.astermail.android.api.ApiError.UnauthorizedError) {
                    auth_failed = true
                    null
                } catch (e: Exception) {
                    null
                }
                if (fetch_cancelled) {
                    _inbox_state.update { it.copy(is_loading_more = false) }
                    return@launch
                }
                if (_inbox_state.value.current_folder != started_folder || _inbox_state.value.read_filter != started_filter) {
                    _inbox_state.value = _inbox_state.value.copy(is_loading_more = false)
                    return@launch
                }
                if (page == null) {
                    load_more_failures = if (auth_failed) LOAD_MORE_FAILURE_LIMIT else load_more_failures + 1
                    if (load_more_failures >= LOAD_MORE_FAILURE_LIMIT) {
                        load_more_retry_at =
                            load_more_clock_ms() + LOAD_MORE_RETRY_COOLDOWN_MS
                    }
                    if (pages_scanned > 0) {
                        _inbox_state.update { it.copy(is_loading_more = false, next_cursor = cursor) }
                    } else {
                        _inbox_state.update { it.copy(is_loading_more = false) }
                        if (!auth_failed) emit_toast(context.getString(R.string.older_messages_failed))
                    }
                    return@launch
                }
                load_more_failures = 0
                load_more_retry_at = 0L
                val confirmed_at = System.currentTimeMillis()
                page.items.forEach { item_last_confirmed[it.id] = confirmed_at }
                val existing = _inbox_state.value.items
                val existing_ids = existing.map { it.id }.toHashSet()
                val new_items = strip_removed(
                    page.items.filter { it.id !in existing_ids },
                    started_folder,
                )
                val cursor_advanced = page.next_cursor != null && page.next_cursor != cursor
                pages_scanned++
                if (new_items.isEmpty() && page.has_more && cursor_advanced && pages_scanned < 20) {
                    cursor = page.next_cursor!!
                    continue
                }
                val combined = apply_tag_overrides(
                    apply_category_overrides(
                        apply_pin_overrides(
                            apply_star_overrides(apply_read_and_reaction_overrides(existing + new_items)),
                        ),
                    ),
                )
                val effective_has_more = page.has_more && cursor_advanced
                if (tab_filter != null) tab_rows_added += tab_scan_rows_gained(new_items, tab_filter)
                val keep_scanning = tab_scan_continues(
                    tab_filter != null,
                    tab_rows_added,
                    pages_scanned,
                    effective_has_more,
                    load_more_clock_ms() - scan_started_at,
                )
                _inbox_state.value = _inbox_state.value.copy(
                    items = combined,
                    is_loading_more = keep_scanning,
                    has_more = effective_has_more,
                    next_cursor = if (effective_has_more) page.next_cursor else null,
                )
                if (read_filter_allows_cache_write(started_filter)) {
                    folder_cache[started_folder] = _inbox_state.value
                    folder_cache_time[started_folder] = System.currentTimeMillis()
                }
                search_index_manager.on_items_loaded(apply_read_overrides(page.items))
                if (keep_scanning) {
                    cursor = page.next_cursor!!
                    continue
                }
                return@launch
            }
        }
        load_more_job?.invokeOnCompletion {
            if (load_more_gen == load_more_generation && _inbox_state.value.is_loading_more) {
                _inbox_state.update { it.copy(is_loading_more = false) }
            }
        }
    }

    fun cancel_load_all_remaining() {
        load_all_remaining_job?.cancel()
        load_all_remaining_job = null
    }

    fun load_all_remaining(on_complete: (() -> Unit)? = null) {
        load_all_remaining_job?.cancel()
        load_all_remaining_job = viewModelScope.launch {
            val started_folder = _inbox_state.value.current_folder
            var pages = 0
            var stalls = 0
            while (pages < LOAD_ALL_MAX_PAGES) {
                val s = _inbox_state.value
                if (s.current_folder != started_folder) return@launch
                if (!s.has_more) break
                if (s.items.size >= LOAD_ALL_MAX_ITEMS) break
                if (s.is_loading || s.is_loading_more) {
                    kotlinx.coroutines.delay(50)
                    continue
                }
                val before_cursor = s.next_cursor
                val before_count = s.items.size
                load_more()
                var waited = 0
                while (_inbox_state.value.is_loading_more && waited < LOAD_ALL_PAGE_WAIT_TICKS) {
                    if (_inbox_state.value.current_folder != started_folder) return@launch
                    kotlinx.coroutines.delay(25)
                    waited++
                }
                val after = _inbox_state.value
                if (after.current_folder != started_folder) return@launch
                if (after.next_cursor == before_cursor && after.items.size == before_count) {
                    stalls++
                    if (stalls >= LOAD_ALL_MAX_STALLS) break
                    kotlinx.coroutines.delay(500)
                    continue
                }
                stalls = 0
                pages++
            }
        }
        load_all_remaining_job?.invokeOnCompletion {
            if (on_complete == null) return@invokeOnCompletion
            viewModelScope.launch(Dispatchers.Main.immediate) { on_complete.invoke() }
        }
    }

    fun get_user_email(): String? = repository.get_user_email()

    fun set_own_addresses(addresses: Collection<String>) = repository.set_own_addresses(addresses)

    fun load_stats(force: Boolean = true) {
        val now = System.currentTimeMillis()
        val stats_ttl = org.astermail.android.api.network.stats_ttl_ms(
            default_ttl_ms = STATS_TTL_MS,
            low_network = org.astermail.android.api.network.low_network_state.active(),
        )
        seed_cached_stats()
        if (!force && _inbox_state.value.stats != null && now - last_stats_load_ms < stats_ttl) return
        if (stats_priority && stats_job?.isActive == true) return
        start_stats_fetch(debounce = true)
    }

    private fun start_stats_fetch(debounce: Boolean) {
        stats_job?.cancel()
        stats_priority = !debounce
        val gen = account_generation
        val account_id = current_account_id_or_null()
        if (!debounce) last_stats_load_ms = System.currentTimeMillis()
        stats_job = viewModelScope.launch {
            if (debounce) delay(maxOf(STATS_DEBOUNCE_MS, stats_dirty_until - System.currentTimeMillis()))
            last_stats_load_ms = System.currentTimeMillis()
            val started = override_clock_ms()
            val result = repository.get_stats()
            if (gen == account_generation) {
                stats_priority = false
                if (result.isFailure) _inbox_state.update { it.copy(stats_refreshing = false) }
            }
            result.onSuccess { stats ->
                if (gen != account_generation || current_account_id_or_null() != account_id) return@onSuccess
                val pending = read_flips.values.sumOf { flip ->
                    val confirmed_at = flip.confirmed_at
                    val step: Int = when {
                        !flip.inbox_counted || (confirmed_at != null && confirmed_at <= started) -> 0
                        flip.to_read -> -1
                        else -> 1
                    }
                    step
                }
                read_flips.replaceAll { _, flip ->
                    val confirmed_at = flip.confirmed_at
                    if (confirmed_at != null && confirmed_at <= started) flip.copy(stats_absorbed = true) else flip
                }
                prune_read_flips()
                val overlay = pending_stats_overlay(started)
                val signal = inbox_count_signal(stats)
                val previous_signal = last_inbox_count_signal
                val moved = inbox_count_grew(previous_signal, signal) ||
                    (follow_count_change && previous_signal != null && previous_signal != signal)
                follow_count_change = false
                last_inbox_count_signal = signal
                if (previous_signal != null && previous_signal != signal) TagCountEvents.notify_changed()
                stats_owner_account = account_id
                if (account_id == stats_seed_blocked_account) stats_seed_blocked_account = null
                _inbox_state.update {
                    it.copy(
                        stats = apply_emptied_folder_holds(
                            apply_stats_delta(stats.copy(unread = (stats.unread + pending).coerceAtLeast(0)), overlay),
                        ),
                        stats_loaded_at = started,
                        stats_refreshing = false,
                    )
                }
                if (moved) follow_inbox_count_growth(started)
            }
        }
    }

    private fun follow_inbox_count_growth(stats_started_at: Long) {
        if (sync_paused() || !foreground_check()) {
            resume_stale = true
            return
        }
        if (silent_revalidate_job?.isActive == true && silent_revalidate_started_at >= stats_started_at) return
        val gen = account_generation
        count_follow_job?.cancel()
        count_follow_job = viewModelScope.launch {
            if (inbox_busy(_inbox_state.value)) {
                kotlinx.coroutines.withTimeoutOrNull(LIVE_SYNC_PENDING_WAIT_MS) {
                    _inbox_state.first { !inbox_busy(it) }
                } ?: return@launch
            }
            if (gen != account_generation || sync_paused()) return@launch
            silent_revalidate(_inbox_state.value.current_folder)
        }
    }

    fun note_draft_opened(draft_id: String) = repository.note_draft_opened(draft_id)

    fun take_draft_copy_notice(draft_id: String?): Boolean = repository.take_draft_copy_notice(draft_id)

    fun load_draft(draft_id: String) {
        _thread_state.value = ThreadUiState(is_loading = true)
        thread_load_job?.cancel()
        thread_more_job?.cancel()
        val thread_gen = ++thread_load_generation
        thread_load_job = viewModelScope.launch(Dispatchers.IO) {
            val draft_result = repository.fetch_draft_for_compose(draft_id)
            if (thread_gen != thread_load_generation) return@launch
            draft_result.fold(
                onSuccess = { (item, envelope) ->
                    val addresses = envelope?.let {
                        Triple(
                            it.to.map { a -> a.second }.filter { a -> a.isNotBlank() },
                            it.cc.map { a -> a.second }.filter { a -> a.isNotBlank() },
                            it.bcc.map { a -> a.second }.filter { a -> a.isNotBlank() },
                        )
                    }
                    val draft_files = runCatching {
                        materialize_draft_attachments(
                            draft_attachments_dir(context.cacheDir, item.id),
                            envelope?.draft_attachments.orEmpty(),
                            repository::seal_draft_file,
                        )
                    }.getOrElse {
                        _thread_state.value = ThreadUiState(error = context.getString(R.string.something_went_wrong))
                        return@launch
                    }
                    val msg = ThreadMessageDecrypted(
                        id = item.id,
                        sender_name = envelope?.from_name ?: item.sender_name,
                        sender_email = envelope?.from_email ?: item.sender_email,
                        to_label = "",
                        timestamp = item.timestamp,
                        body_text = envelope?.body_text ?: item.preview,
                        body_html = envelope?.body_html,
                        is_encrypted = true,
                        is_read = true,
                        raw_item = org.astermail.android.api.mail.ThreadMessageItem(
                            id = item.id,
                            item_type = "draft",
                        ),
                        own_sealed = envelope?.own_sealed == true,
                        signed_sender_name = envelope?.signed_sender_name,
                        to_addresses = addresses?.first ?: emptyList(),
                        cc_addresses = addresses?.second ?: emptyList(),
                        bcc_addresses = addresses?.third ?: emptyList(),
                        send_options = envelope?.send_options ?: DraftSendOptions(),
                        draft_attachments = draft_files,
                    )
                    val source_link = repository.fetch_draft_source_link(draft_id)
                    val source = source_link?.let { (source_id, _) ->
                        runCatching {
                            repository.decrypt_single_thread_message(
                                thread_item_from_mail_item(repository.fetch_source_item(source_id)),
                            )
                        }.getOrNull()
                    }
                    if (thread_gen != thread_load_generation) return@launch
                    _thread_state.value = ThreadUiState(
                        messages = listOf(msg),
                        item = item,
                        draft_source = source,
                        draft_source_unreadable = source_link != null && source == null,
                        draft_source_forward = source_link?.second == true,
                    )
                },
                onFailure = { t ->
                    _thread_state.value = ThreadUiState(
                        error = if (t is DraftDecryptionException) {
                            context.getString(R.string.decrypt_failed_title)
                        } else {
                            org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong))
                        },
                    )
                },
            )
        }
    }

    private val _decrypt_retry_active = MutableStateFlow(false)
    val decrypt_retry_active: StateFlow<Boolean> = _decrypt_retry_active

    fun retry_decrypt_thread() {
        val item_id = _thread_state.value.item?.id ?: return
        if (_decrypt_retry_active.value) return
        _decrypt_retry_active.value = true
        repository.begin_decrypt_retry()
        load_thread(item_id)
        viewModelScope.launch {
            val deadline = System.currentTimeMillis() + DECRYPT_RETRY_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline && _thread_state.value.is_loading) {
                kotlinx.coroutines.delay(120)
            }
            _decrypt_retry_active.value = false
            if (_thread_state.value.messages.any { it.is_undecryptable }) {
                emit_toast(context.getString(R.string.decrypt_retry_failed))
            }
        }
    }

    fun reload_after_key_recovery() {
        repository.begin_decrypt_retry()
        folder_cache.clear()
        folder_cache_time.clear()
        clear_folder_cache_store()
        reload_keeping_items(replace_items = true)
    }

    @Volatile
    private var send_guard_until = 0L

    fun refresh_current_thread() {
        _thread_state.value.item?.id?.let { load_thread(it) }
    }

    private fun refresh_thread_after_send() {
        send_guard_until = System.currentTimeMillis() + SEND_GUARD_WINDOW_MS
        if (!repository.is_conversation_grouping_enabled) return
        val target_id = _thread_state.value.item?.id ?: return
        viewModelScope.launch {
            val before_ids = _thread_state.value.messages.map { it.id }.toSet()
            revalidate_open_thread()
            repeat(3) { attempt ->
                kotlinx.coroutines.delay(if (attempt == 0) 1_500L else 4_000L)
                val cur = _thread_state.value
                if (cur.item == null || cur.item.id != target_id) return@launch
                if (cur.messages.any { it.id !in before_ids }) return@launch
                revalidate_open_thread()
            }
        }
    }

    private var thread_revalidate_job: Job? = null

    @Volatile private var thread_revalidate_again = false

    fun revalidate_open_thread() {
        if (sync_paused()) return
        val target = _thread_state.value.item ?: return
        if (target.id == DEMO_PHISH_ITEM_ID) return
        if (!repository.is_conversation_grouping_enabled) return
        if (target.thread_token.isNullOrBlank()) return
        if (thread_revalidate_job?.isActive == true) {
            thread_revalidate_again = true
            return
        }
        thread_revalidate_again = false
        val item_id = target.id
        val job = viewModelScope.launch {
            withTimeoutOrNull(THREAD_REVALIDATE_WAIT_MS) {
                _thread_state.first { it.item?.id != item_id || !it.is_loading }
            } ?: return@launch
            run_thread_revalidate(item_id)
        }
        thread_revalidate_job = job
        job.invokeOnCompletion { cause ->
            if (cause != null || !thread_revalidate_again) return@invokeOnCompletion
            viewModelScope.launch {
                if (thread_revalidate_job === job) revalidate_open_thread()
            }
        }
    }

    private suspend fun run_thread_revalidate(item_id: String) {
        val start = _thread_state.value
        val item = start.item?.takeIf { it.id == item_id } ?: return
        if (start.is_loading) return
        val token = item.thread_token?.takeIf { it.isNotBlank() } ?: return
        val gen = thread_load_generation
        val fetched = kotlinx.coroutines.withContext(Dispatchers.IO) {
            withTimeoutOrNull(thread_open_timeout_ms()) { repository.fetch_thread(token) }
        }
            ?.getOrNull()
            ?: return
        if (gen != thread_load_generation || fetched.isEmpty()) return
        val keep_unconfirmed = System.currentTimeMillis() < send_guard_until
        var merged: List<ThreadMessageDecrypted>? = null
        _thread_state.update { state ->
            if (state.item?.id != item_id || state.is_loading || gen != thread_load_generation) {
                merged = null
                return@update state
            }
            val next = merge_revalidated_thread(state.messages, fetched, item_id, keep_unconfirmed)
                ?.let { keep_paged_rows(state.messages, it, state.paged_ids, state.more_loads_newer) }
            merged = next
            if (next == null) {
                state
            } else {
                apply_thread_read_overrides(
                    with_thread_paging(state.copy(messages = next, error = null), token),
                )
            }
        }
        val applied = merged ?: return
        val before_ids = start.messages.map { it.id }.toSet()
        val added = applied.filter { it.id !in before_ids }
        record_thread_count(token, item.thread_message_count, fetched)
        if (added.isNotEmpty()) load_attachments_for_thread(added)
        load_reactions(applied)
    }

    private var thread_load_job: kotlinx.coroutines.Job? = null
    private var thread_load_generation = 0L

    private var thread_more_job: Job? = null

    private fun with_thread_paging(state: ThreadUiState, thread_token: String?): ThreadUiState {
        if (thread_token.isNullOrBlank()) return state.copy(has_more_messages = false, more_loads_newer = false)
        return state.copy(
            has_more_messages = repository.thread_has_more_messages(thread_token),
            more_loads_newer = repository.thread_loads_newer_messages(thread_token),
        )
    }

    fun load_more_thread_messages() {
        val start = _thread_state.value
        val item = start.item ?: return
        val token = item.thread_token?.takeIf { it.isNotBlank() } ?: return
        if (!start.has_more_messages || start.is_loading || start.is_loading_more) return
        if (thread_more_job?.isActive == true) return
        val gen = thread_load_generation
        _thread_state.update { if (it.item?.id == item.id) it.copy(is_loading_more = true) else it }
        thread_more_job = viewModelScope.launch(Dispatchers.IO) {
            val known = _thread_state.value.messages.mapTo(HashSet()) { it.id }
            val fresh = withTimeoutOrNull(thread_open_timeout_ms()) {
                repository.fetch_more_thread_messages(token, known)
            }?.getOrNull().orEmpty()
            if (gen != thread_load_generation) return@launch
            var added: List<ThreadMessageDecrypted> = emptyList()
            _thread_state.update { state ->
                if (state.item?.id != item.id) return@update state.copy(is_loading_more = false)
                val loads_newer = repository.thread_loads_newer_messages(token)
                val merged = merge_paged_messages(state.messages, fresh, loads_newer)
                val before_ids = state.messages.mapTo(HashSet()) { it.id }
                added = merged.filter { it.id !in before_ids }
                apply_thread_read_overrides(
                    state.copy(
                        messages = merged,
                        paged_ids = state.paged_ids + added.map { it.id },
                        has_more_messages = repository.thread_has_more_messages(token),
                        more_loads_newer = loads_newer,
                        is_loading_more = false,
                    ),
                )
            }
            if (added.isNotEmpty()) {
                load_attachments_for_thread(added)
                load_reactions(_thread_state.value.messages)
            }
        }
    }

    private var thread_open_started_at = 0L

    private val thread_open_painted = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private fun log_body_paint(source: String) {
        if (!BuildConfig.DEBUG || thread_open_started_at == 0L) return
        if (thread_open_painted.putIfAbsent(source, true) != null) return
        android.util.Log.d(
            "aster_perf",
            "thread_body_ms=" + (android.os.SystemClock.elapsedRealtime() - thread_open_started_at) + " source=" + source,
        )
    }

    private suspend fun paint_cached_thread(
        item_id: String,
        thread_token: String?,
        thread_gen: Long,
    ): Boolean {
        if (thread_token.isNullOrBlank()) return false
        val pending = _thread_state.value
        if (pending.item?.id != item_id || pending.messages.none { it.is_body_pending }) return false
        val cached = runCatching { repository.cached_thread_messages(thread_token) }.getOrNull()
        if (cached.isNullOrEmpty() || thread_gen != thread_load_generation) return false
        if (cached.none { it.id == item_id }) return false
        val cached_attachments = repository.cached_attachment_metas(cached.map { it.id })
        _thread_state.update { state ->
            if (state.item?.id != item_id) {
                state
            } else {
                apply_thread_read_overrides(
                    state.copy(messages = cached, attachments = listed_only(cached_attachments + state.attachments)),
                )
            }
        }
        log_body_paint("snapshot")
        return true
    }

    private suspend fun paint_cached_bodies(item_id: String, thread_gen: Long) {
        val pending = _thread_state.value
        if (pending.item?.id != item_id) return
        val ids = pending.messages.filter { it.is_body_pending }.map { it.id }
        if (ids.isEmpty()) return
        val cached = runCatching { repository.cached_message_bodies(ids) }.getOrNull().orEmpty()
        if (cached.isEmpty() || thread_gen != thread_load_generation) return
        _thread_state.update { state ->
            if (state.item?.id != item_id) {
                state
            } else {
                state.copy(
                    messages = state.messages.map { message ->
                        val body = cached[message.id]
                        if (body == null || !message.is_body_pending) {
                            message
                        } else {
                            message.copy(
                                body_text = body.first,
                                body_html = body.second,
                                is_body_pending = false,
                            )
                        }
                    },
                )
            }
        }
        log_body_paint("cache")
    }

    fun load_thread(item_id: String) {
        if (item_id == DEMO_PHISH_ITEM_ID) {
            val demo_item = build_demo_phishing_inbox_item()
            val demo_msg = build_demo_phishing_thread_message()
            _thread_state.value = ThreadUiState(
                messages = listOf(demo_msg),
                item = demo_item,
            )
            return
        }
        val cur_thread = _thread_state.value
        val seed = find_item(item_id)
        val preloaded = message_preloader.take(item_id)
            ?.takeIf { it.grouped == repository.is_conversation_grouping_enabled && it.messages.isNotEmpty() }
        if (close_if_locked(preloaded?.item ?: seed, item_id)) return
        if (preloaded != null) {
            thread_load_job?.cancel()
            thread_more_job?.cancel()
            offline_retry_item_id = null
            thread_open_started_at = android.os.SystemClock.elapsedRealtime()
            thread_open_painted.clear()
            ++thread_load_generation
            apply_preloaded_thread(item_id, preloaded, null)
            return
        }
        _thread_state.value = if (cur_thread.item?.id == item_id && cur_thread.messages.isNotEmpty()) {
            cur_thread.copy(is_loading = true, error = null)
        } else {
            if (seed != null) {
                ThreadUiState(
                    is_loading = true,
                    item = seed,
                    messages = listOf(seed_message_from_inbox_item(seed)),
                    attachments = listed_only(repository.cached_attachment_metas(listOf(item_id))),
                )
            } else {
                ThreadUiState(is_loading = true)
            }
        }
        seed?.let { mark_reactions_seen(it) }
        thread_load_job?.cancel()
        thread_more_job?.cancel()
        if (offline_retry_item_id != item_id) offline_retry_item_id = null
        thread_open_started_at = android.os.SystemClock.elapsedRealtime()
        thread_open_painted.clear()
        val thread_gen = ++thread_load_generation
        val grouping = repository.is_conversation_grouping_enabled
        thread_load_job = viewModelScope.launch(Dispatchers.IO + thread_load_failure_handler(thread_gen)) {
                val seed_token = (cur_thread.item?.takeIf { it.id == item_id } ?: seed)?.thread_token
                ?.takeIf { grouping && it.isNotBlank() }
            if (!paint_cached_thread(item_id, seed_token, thread_gen)) {
                paint_cached_bodies(item_id, thread_gen)
            }
            val in_flight = if (message_preloader.pending(item_id) != null) {
                withTimeoutOrNull(PRELOAD_JOIN_WAIT_MS) { message_preloader.await_and_take(item_id) }
                    ?.takeIf { it.grouped == grouping && it.messages.isNotEmpty() }
            } else {
                null
            }
            if (thread_gen != thread_load_generation) return@launch
            if (in_flight == null && on_metered_network(context)) message_preloader.cancel_if_running(item_id)
            if (in_flight != null) {
                if (close_if_locked(in_flight.item, item_id)) return@launch
                apply_preloaded_thread(item_id, in_flight, null)
                return@launch
            }
            val early_attachments = start_early_attachment_fetch(item_id)
            val show_partial: (ThreadDecryptProgress<ThreadMessageDecrypted>) -> Unit = { progress ->
                if (thread_gen == thread_load_generation) {
                    _thread_state.update { current ->
                        if (current.item?.id != item_id || !current.is_loading) return@update current
                        val partial = show_partial_thread(current.messages, progress)
                            ?: return@update current
                        current.copy(
                            messages = partial.messages,
                            is_partial = true,
                            pending_message_count = partial.pending,
                        )
                    }
                }
            }
            val early_thread = if (seed_token != null) {
                repository.reset_thread_paging(seed_token)
                async(Dispatchers.IO) {
                    withTimeoutOrNull(thread_open_timeout_ms()) {
                        repository.fetch_thread(seed_token, on_partial = show_partial)
                    }
                }
            } else {
                null
            }
            try {
            var item_result = fetch_opened_message(item_id)
            if (
                item_result.exceptionOrNull() is org.astermail.android.api.ApiError.NotFoundError &&
                thread_gen == thread_load_generation &&
                org.astermail.android.notifications.notification_open_marker.take(item_id)
            ) {
                sync_for_opened_notification()
                if (thread_gen == thread_load_generation) item_result = fetch_opened_message(item_id)
            }
            if (thread_gen != thread_load_generation) {
                early_thread?.cancel()
                return@launch
            }
            val item = item_result.getOrNull()?.let { apply_tag_override(it) }
            if (item != null && close_if_locked(item, item_id)) return@launch
            if (item != null) adopt_opened_item(item)
            if (item != null) resume_failed_open(item_id)
            if (item != null) mark_reactions_seen(item)
            val thread_token = item?.thread_token?.takeIf { grouping }
            if (thread_token != null) {
                val fallback = listOf(message_from_item_safe(item))
                show_opened_message(item, fallback.first(), thread_gen)
                if (cur_thread.item?.id != item_id) load_reactions(fallback)
                val reusable = if (seed_token == thread_token) {
                    early_thread?.await()?.takeIf { it.isSuccess }
                } else {
                    early_thread?.cancel()
                    null
                }
                if (reusable == null) repository.reset_thread_paging(thread_token)
                val result = reusable ?: withTimeoutOrNull(thread_open_timeout_ms()) {
                    repository.fetch_thread(thread_token, on_partial = show_partial)
                } ?: Result.failure(Exception(context.getString(R.string.something_went_wrong)))
                if (thread_gen != thread_load_generation) return@launch
                val previous = if (cur_thread.item?.id == item_id) cur_thread.messages else emptyList()
                result.fold(
                    onSuccess = { messages ->
                        val shown = shown_thread_rows(item_id)
                        val base = if (messages.isEmpty()) {
                            retain_loaded_rows(shown, previous.ifEmpty { fallback })
                        } else {
                            retain_loaded_rows(
                                shown,
                                include_opened_message(retain_loaded_rows(shown, messages), fallback.first()),
                            )
                        }
                        val resolved = if (
                            previous.isNotEmpty() &&
                            System.currentTimeMillis() < send_guard_until
                        ) {
                            val server_ids = base.map { it.id }.toSet()
                            base + previous.filter { it.id !in server_ids }
                        } else {
                            base
                        }
                        _thread_state.value = apply_thread_read_overrides(
                            with_thread_paging(
                                ThreadUiState(
                                    messages = resolved,
                                    item = retain_loaded_item(_thread_state.value.item, item),
                                    attachments = carried_attachments(item_id),
                                ),
                                thread_token,
                            ),
                        )
                        log_body_paint("network")
                        preload_neighbors_later(item_id)
                        if (messages.isNotEmpty()) {
                            record_thread_count(thread_token, item.thread_message_count, messages)
                        }
                        load_attachments_for_thread(resolved, early_attachments)
                        load_reactions(resolved)
                        if (resolved.any { message -> message.raw_item.reactions.orEmpty().any { it.is_unseen } }) {
                            runCatching {
                                org.astermail.android.notifications.MailPollingWorker
                                    .clear_reaction_notifications(context, thread_token, resolved.map { it.id })
                            }
                        }
                    },
                    onFailure = { t ->
                        val shown = shown_thread_rows(item_id)
                        val kept = previous.ifEmpty {
                            if (shown.any { !it.is_body_pending }) {
                                include_opened_message(shown, fallback.first())
                            } else {
                                retain_loaded_rows(shown, fallback)
                            }
                        }
                        _thread_state.value = apply_thread_read_overrides(
                            ThreadUiState(
                                messages = kept,
                                error = org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong)),
                                item = retain_loaded_item(_thread_state.value.item, item),
                                attachments = carried_attachments(item_id),
                            ),
                        )
                        load_attachments_for_thread(kept, early_attachments)
                    },
                )
            } else if (item != null) {
                val fetched = listOf(message_from_item_safe(item))
                val msgs = retain_loaded_rows(shown_thread_rows(item_id), fetched)
                _thread_state.value = apply_thread_read_overrides(
                    ThreadUiState(
                        messages = msgs,
                        item = retain_loaded_item(_thread_state.value.item, item),
                        attachments = carried_attachments(item_id),
                    ),
                )
                load_attachments_for_thread(msgs, early_attachments)
                load_reactions(msgs)
            } else {
                val keep = _thread_state.value
                val kept = keep.item?.id == item_id && keep.messages.any { !it.is_body_pending }
                val missing_on_server = item_result.exceptionOrNull() is org.astermail.android.api.ApiError.NotFoundError
                val offline_failure = !kept && !missing_on_server &&
                    is_transient_failure(item_result.exceptionOrNull())
                val offline_fallback = if (offline_failure && seed != null) offline_message_from_seed(seed) else null
                if (thread_gen != thread_load_generation) return@launch
                val transient = !missing_on_server && is_transient_failure(item_result.exceptionOrNull())
                val error_text = when {
                    missing_on_server -> context.getString(R.string.message_replaced_or_deleted)
                    offline_failure -> context.getString(open_failure_message(item_result.exceptionOrNull()))
                    else -> item_result.exceptionOrNull()
                        ?.takeUnless { is_cancellation(it) }
                        ?.let {
                            org.astermail.android.localized_api_error(
                                context,
                                it,
                                context.getString(R.string.something_went_wrong),
                            )
                        }
                        ?: context.getString(R.string.something_went_wrong)
                }
                val next = thread_state_after_open_failure(
                    item_id = item_id,
                    keep = keep,
                    seed = seed,
                    offline_fallback = offline_fallback,
                    missing_on_server = missing_on_server,
                    transient = transient,
                    error_text = error_text,
                    device_online = repository.is_network_available(),
                )
                if (!kept && next.error != null && item_result.exceptionOrNull()?.let { is_cancellation(it) } != true) {
                    undo_failed_open(item_id)
                }
                if (missing_on_server) forget_missing_search_item(item_id)
                offline_retry_item_id = if (next.offline) item_id else null
                _thread_state.value = if (next.error == null) apply_thread_read_overrides(next) else next
            }
            } finally {
                early_thread?.cancel()
                if (thread_gen == thread_load_generation) {
                    _thread_state.update {
                        if (it.is_loading || it.is_partial) {
                            it.copy(is_loading = false, is_partial = false, pending_message_count = 0)
                        } else {
                            it
                        }
                    }
                }
            }
        }
    }

    private suspend fun fetch_opened_message(item_id: String): Result<InboxItem> =
        withTimeoutOrNull(thread_open_timeout_ms()) {
            repository.fetch_single_message(item_id)
        } ?: Result.failure(java.net.SocketTimeoutException(context.getString(R.string.something_went_wrong)))

    private suspend fun sync_for_opened_notification() {
        withTimeoutOrNull(NOTIFICATION_SYNC_WAIT_MS) {
            val job = kotlinx.coroutines.withContext(Dispatchers.Main) {
                silent_revalidate(_inbox_state.value.current_folder)
                if (_inbox_state.value.is_refreshing) refresh_job else silent_revalidate_job
            }
            job?.join()
        }
    }

    private fun close_if_locked(item: InboxItem?, item_id: String): Boolean {
        if (!org.astermail.android.folders.is_thread_in_locked_folder(item, item_id)) return false
        ++thread_load_generation
        _thread_state.value = ThreadUiState()
        _thread_locked_away.tryEmit(Unit)
        return true
    }

    private fun shown_thread_rows(item_id: String): List<ThreadMessageDecrypted> =
        _thread_state.value.takeIf { it.item?.id == item_id }?.messages.orEmpty()

    private fun unavailable_thread_row_ids(state: ThreadUiState): Set<String> =
        if (state.is_loading) {
            emptySet()
        } else {
            state.messages.filter { it.is_content_unavailable() }.mapTo(HashSet()) { it.id }
        }

    private suspend fun retry_unavailable_open_thread() {
        retry_unavailable_thread_rows(
            pending = { unavailable_thread_row_ids(_thread_state.value) },
            attempt = { reload_unavailable_thread_rows() },
        )
    }

    private suspend fun reload_unavailable_thread_rows() {
        if (sync_paused()) return
        val state = _thread_state.value
        val item = state.item?.takeIf { it.id != DEMO_PHISH_ITEM_ID } ?: return
        if (repository.is_conversation_grouping_enabled && !item.thread_token.isNullOrBlank()) {
            run_thread_revalidate(item.id)
            return
        }
        val gen = thread_load_generation
        val fetched = kotlinx.coroutines.withContext(Dispatchers.IO) {
            withTimeoutOrNull(thread_open_timeout_ms()) { repository.fetch_single_message(item.id) }
        }
            ?.getOrNull()
            ?.let { apply_tag_override(it) }
            ?: return
        val message = message_from_item_safe(fetched)
        if (message.is_content_unavailable() || gen != thread_load_generation) return
        _thread_state.update { current ->
            if (current.item?.id != item.id || current.is_loading) return@update current
            apply_thread_read_overrides(
                current.copy(
                    messages = current.messages.map { if (it.id == message.id) message else it },
                    item = if (current.item.is_envelope_missing) fetched else current.item,
                    error = null,
                ),
            )
        }
        load_attachments_for_thread(listOf(message))
        load_reactions(listOf(message))
    }

    private fun apply_preloaded_thread(
        item_id: String,
        preloaded: preloaded_thread,
        early: EarlyAttachmentFetch?,
    ) {
        val item = retain_loaded_item(_thread_state.value.item, apply_tag_override(preloaded.item))
        val messages = retain_loaded_rows(shown_thread_rows(item_id), preloaded.messages)
        resume_failed_open(item_id)
        mark_reactions_seen(item)
        _thread_state.value = apply_thread_read_overrides(
            with_thread_paging(
                ThreadUiState(
                    messages = messages,
                    item = item,
                    attachments = carried_attachments(item_id),
                ),
                preloaded.thread_token,
            ),
        )
        log_body_paint("preload")
        preload_neighbors_later(item_id)
        val token = preloaded.thread_token
        if (token != null) {
            record_thread_count(token, item.thread_message_count, messages)
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { repository.persist_opened_thread(token, messages) }
            }
            if (messages.any { message -> message.raw_item.reactions.orEmpty().any { it.is_unseen } }) {
                runCatching {
                    org.astermail.android.notifications.MailPollingWorker
                        .clear_reaction_notifications(context, token, messages.map { it.id })
                }
            }
        }
        load_attachments_for_thread(messages, early)
        load_reactions(messages)
    }

    fun preload_message(item_id: String) {
        if (!wants_preload(item_id)) return
        viewModelScope.launch(Dispatchers.Default) { start_preload(item_id) }
    }

    private var visible_preload_job: Job? = null

    private fun preload_visible(item_ids: List<String>) {
        visible_preload_job?.cancel()
        visible_preload_job = viewModelScope.launch(Dispatchers.Default) {
            val gate = Semaphore(message_preload_parallelism)
            item_ids.forEach { item_id ->
                gate.acquire()
                launch {
                    try {
                        if (wants_preload(item_id)) start_preload(item_id)?.join()
                    } finally {
                        gate.release()
                    }
                }
            }
        }
    }

    private fun wants_preload(item_id: String): Boolean =
        item_id.isNotBlank() &&
            item_id != DEMO_PHISH_ITEM_ID &&
            _thread_state.value.item?.id != item_id &&
            !message_preloader.contains(item_id)

    private fun start_preload(item_id: String): Job? {
        if (!preload_allowed() || find_item(item_id) == null) return null
        val grouping = repository.is_conversation_grouping_enabled
        return message_preloader.prepare(item_id) {
            withTimeoutOrNull(thread_open_timeout_ms()) { build_preloaded_thread(item_id, grouping) }
        }
    }

    private fun preload_neighbors_of(item_id: String, ordered_ids: List<String>) {
        preload_neighbors(ordered_ids, item_id).forEach { preload_message(it) }
    }

    private var neighbor_preload_job: Job? = null

    private fun preload_neighbors_later(item_id: String) {
        neighbor_preload_job?.cancel()
        neighbor_preload_job = viewModelScope.launch {
            delay(message_preload_neighbor_delay_ms)
            if (_thread_state.value.item?.id != item_id) return@launch
            preload_neighbors_of(item_id, visible_order.value)
        }
    }

    private suspend fun build_preloaded_thread(item_id: String, grouping: Boolean): preloaded_thread? {
        val item = repository.fetch_single_message(item_id).getOrNull()?.let { apply_tag_override(it) }
            ?: return null
        val opened = message_from_item_safe(item)
        val token = item.thread_token?.takeIf { grouping && it.isNotBlank() }
        val messages = if (token != null) {
            repository.reset_thread_paging(token)
            val fetched = repository.fetch_thread(token, persist = false).getOrNull() ?: return null
            if (fetched.isEmpty()) listOf(opened) else include_opened_message(fetched, opened)
        } else {
            listOf(opened)
        }
        if (token != null) runCatching { repository.persist_opened_thread(token, messages) }
        if (!is_complete_thread_response(item, messages)) return null
        warm_preloaded_bodies(messages, item_id)
        withTimeoutOrNull(REACTION_WARM_TIMEOUT_MS) { warm_reactions(messages) }
        return preloaded_thread(item = item, messages = messages, thread_token = token, grouped = grouping)
    }

    private fun warm_preloaded_bodies(messages: List<ThreadMessageDecrypted>, opened_id: String) {
        val targets = listOfNotNull(messages.firstOrNull { it.id == opened_id }, messages.lastOrNull()).distinctBy { it.id }
        for (message in targets) {
            runCatching {
                org.astermail.android.ui.mail.sanitized_html_memo.warm(
                    org.astermail.android.ui.mail.select_display_html(message.body_text, message.body_html),
                )
            }
        }
    }

    private fun preload_allowed(): Boolean = message_preload_allowed(context)

    private fun forget_missing_search_item(item_id: String) {
        _search_state.update { state -> state.copy(all_items = state.all_items.filterNot { it.id == item_id }) }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { search_index_manager.remove_items(listOf(item_id)) }
        }
    }

    private fun thread_load_failure_handler(thread_gen: Long) = CoroutineExceptionHandler { _, error ->
        android.util.Log.w("MailViewModel", "thread load failed: ${error.javaClass.simpleName}")
        if (thread_gen != thread_load_generation) return@CoroutineExceptionHandler
        _thread_state.update { state ->
            if (state.messages.isNotEmpty()) {
                state.copy(is_loading = false)
            } else {
                state.copy(is_loading = false, error = context.getString(R.string.something_went_wrong))
            }
        }
    }

    private suspend fun single_message_from_item(item: InboxItem): ThreadMessageDecrypted {
        val source = repository.resolve_missing_envelope(item)
        val thread_item = thread_item_from_mail_item(source.raw_item)
        return repository.decrypt_single_thread_message(thread_item)
    }

    private fun show_opened_message(item: InboxItem, opened: ThreadMessageDecrypted, thread_gen: Long) {
        if (!opened.has_readable_body()) return
        _thread_state.update { current ->
            if (thread_gen != thread_load_generation || !current.is_loading) return@update current
            if (current.item != null && current.item.id != item.id) return@update current
            val shown = if (current.item == null) emptyList() else current.messages
            if (shown.any { it.id == opened.id && it.has_readable_body() }) return@update current
            val messages = include_opened_message(shown, opened)
            apply_thread_read_overrides(
                current.copy(
                    messages = messages,
                    item = retain_loaded_item(current.item, item),
                    is_partial = true,
                    pending_message_count = (item.thread_message_count - messages.size).coerceAtLeast(0),
                ),
            )
        }
    }

    private suspend fun message_from_item_safe(item: InboxItem): ThreadMessageDecrypted = try {
        single_message_from_item(item)
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        seed_message_from_inbox_item(item)
    }

    private fun seed_message_from_inbox_item(item: InboxItem): ThreadMessageDecrypted {
        val thread_item = thread_item_from_mail_item(item.raw_item)
        return ThreadMessageDecrypted(
            id = item.id,
            sender_name = item.sender_name,
            sender_email = item.sender_email,
            to_label = "",
            timestamp = item.timestamp,
            body_text = "",
            body_html = null,
            is_encrypted = item.is_encrypted,
            is_read = item.is_read,
            raw_item = thread_item,
            has_attachments = item.has_attachments,
            subject = item.subject,
            display_sender_name = item.display_sender_name,
            display_sender_email = item.display_sender_email,
            is_body_pending = true,
            is_trashed = item.is_trashed,
        )
    }

    private class EarlyAttachmentFetch(
        val ids: Set<String>,
        val rows: kotlinx.coroutines.Deferred<Result<Map<String, List<org.astermail.android.api.mail.AttachmentMetaItem>>>>,
    )

    private val early_attachment_rows =
        java.util.concurrent.atomic.AtomicReference<kotlinx.coroutines.Deferred<*>?>(null)

    private fun start_early_attachment_fetch(item_id: String): EarlyAttachmentFetch {
        val state = _thread_state.value
        val known = if (state.item?.id == item_id) state.messages.map { it.id } else emptyList()
        val ids = (listOf(item_id) + known).filter { it.isNotBlank() }.distinct()
        val rows = viewModelScope.async(Dispatchers.IO) { repository.fetch_raw_attachment_metas(ids) }
        early_attachment_rows.getAndSet(rows)?.cancel()
        return EarlyAttachmentFetch(ids = ids.toSet(), rows = rows)
    }

    private fun carried_attachments(item_id: String): Map<String, List<MessageAttachment>> {
        val state = _thread_state.value
        val current = if (state.item?.id == item_id) state.attachments else emptyMap()
        return listed_only(repository.cached_attachment_metas(listOf(item_id)) + current)
    }

    private fun listed_only(attachments: Map<String, List<MessageAttachment>>): Map<String, List<MessageAttachment>> =
        drop_unlisted_attachments(attachments, attachments.keys)

    private fun load_attachments_for_thread(
        messages: List<ThreadMessageDecrypted>,
        early: EarlyAttachmentFetch? = null,
    ) {
        val ids = messages.map { it.id }.filter { it.isNotBlank() }.distinct()
        if (ids.isEmpty()) return
        val expected_ids = ids.toSet()
        val loading_ids = messages.filter { it.has_attachments && it.id.isNotBlank() }.map { it.id }.toSet()
        _thread_state.update { state ->
            if (state.messages.none { it.id in expected_ids }) return@update state
            state.copy(attachments_loading = state.attachments_loading + loading_ids)
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val known = repository.cached_attachment_metas(ids) + repository.local_attachment_metas(ids)
                if (known.isNotEmpty()) {
                    _thread_state.update { state ->
                        if (state.messages.none { it.id in expected_ids }) return@update state
                        val missing = known.filterKeys { state.attachments[it].isNullOrEmpty() }
                        if (missing.isEmpty()) state else state.copy(attachments = listed_only(state.attachments + missing))
                    }
                }
                val early_rows = early?.let { fetch ->
                    try {
                        fetch.rows.await().getOrNull()
                    } catch (cancelled: CancellationException) {
                        if (!fetch.rows.isCancelled) throw cancelled
                        null
                    }
                }
                val covered = if (early_rows != null && early != null) early.ids else emptySet()
                val remaining = ids.filter { it !in covered }
                val rows = if (remaining.isEmpty()) {
                    Result.success(early_rows.orEmpty())
                } else {
                    retry_result(ATTACHMENT_META_RETRY_DELAYS_MS) {
                        repository.fetch_raw_attachment_metas(remaining)
                    }.map { early_rows.orEmpty() + it }
                }
                val metas = rows.mapCatching { repository.decrypt_attachment_metas(it, ids) }.getOrElse { error ->
                    if (error is CancellationException) throw error
                    _thread_state.update { state ->
                        if (state.messages.none { it.id in expected_ids }) return@update state
                        state.copy(attachments_failed = true)
                    }
                    return@launch
                }
                _thread_state.update { state ->
                    if (state.messages.none { it.id in expected_ids }) return@update state
                    val current = drop_unlisted_attachments(state.attachments, expected_ids)
                    val fresh = metas.filterKeys { k ->
                        current[k].orEmpty().none { a -> a.encrypted_data != null }
                    }
                    state.copy(
                        attachments = DecryptedMimeAttachments.reconcile(current + fresh, fresh.keys),
                        attachments_failed = false,
                        attachments_loading = state.attachments_loading - loading_ids,
                        attachments_settled = state.attachments_settled + expected_ids,
                    )
                }
                if (metas.isEmpty()) return@launch
                val results = prefetch_thread_attachments(
                    plan = plan_attachment_prefetch(metas),
                    metas = metas,
                    fetch_message = { id -> repository.fetch_attachments_for_message(id) },
                    fetch_attachment = { message_id, id ->
                        if (attachment_id_is_shared(_thread_state.value.attachments + metas, id)) {
                            Result.failure(IllegalStateException("attachment id is shared by more than one message"))
                        } else {
                            val seq_num = metas[message_id]?.firstOrNull { it.id == id }?.seq_num
                            repository.fetch_attachment(id, message_id, seq_num)
                        }
                    },
                )
                if (results.isEmpty()) return@launch
                _thread_state.update { state ->
                    if (state.messages.none { it.id in expected_ids }) return@update state
                    state.copy(attachments = drop_unlisted_attachments(state.attachments + results, results.keys))
                }
            } finally {
                _thread_state.update { state ->
                    if (state.attachments_loading.none { it in loading_ids }) {
                        state
                    } else {
                        state.copy(attachments_loading = state.attachments_loading - loading_ids)
                    }
                }
            }
        }
    }

    fun retry_thread_attachments() {
        val messages = _thread_state.value.messages
        if (messages.isEmpty()) return
        _thread_state.update { it.copy(attachments_failed = false) }
        load_attachments_for_thread(messages)
    }

    fun download_attachment(
        attachment: MessageAttachment,
        owner_id: String,
        on_result: (Result<Pair<MessageAttachment, ByteArray>>) -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val pending = parse_optimistic_attachment_id(attachment.id)
            if (pending != null) {
                val result = repository.pending_send_attachment_bytes(pending.first, pending.second)
                    .map { bytes -> attachment to bytes }
                kotlinx.coroutines.withContext(Dispatchers.Main) { on_result(result) }
                return@launch
            }
            if (attachment_id_is_shared(_thread_state.value.attachments, attachment.id)) {
                val refused = Result.failure<Pair<MessageAttachment, ByteArray>>(
                    IllegalStateException("attachment id is shared by more than one message"),
                )
                kotlinx.coroutines.withContext(Dispatchers.Main) { on_result(refused) }
                return@launch
            }
            val inline = if (!attachment.encrypted_data.isNullOrBlank() && !attachment.data_nonce.isNullOrBlank()) {
                runCatching {
                    val bytes = repository.decrypt_attachment_data(
                        attachment.encrypted_data,
                        attachment.data_nonce,
                        attachment.session_key ?: "",
                        owner_id,
                        attachment.seq_num,
                    )
                    Pair(attachment, bytes)
                }.onFailure { if (it is kotlin.coroutines.cancellation.CancellationException) throw it }
            } else {
                null
            }
            val result = inline?.takeIf { it.isSuccess }
                ?: repository.download_attachment(attachment.id, owner_id, attachment.seq_num)
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                on_result(result)
            }
        }
    }

    fun mark_read_delayed(item_id: String, delay_ms: Long) {
        if (item_id == DEMO_PHISH_ITEM_ID) return
        mark_read_jobs.remove(item_id)?.cancel()
        mark_read_jobs[item_id] = viewModelScope.launch {
            if (delay_ms > 0) kotlinx.coroutines.delay(delay_ms)
            mark_read(item_id)
            mark_read_jobs.remove(item_id)
        }
    }

    private fun sync_thread_read_state(item_id: String, is_read: Boolean) {
        _thread_state.update { thread_with_read(it, item_id, is_read) }
    }

    private data class LocalRead(val item: InboxItem?, val prior: Map<String, Boolean>, val sequence: Long)

    private fun apply_local_read(item_id: String, is_read: Boolean): LocalRead {
        if (is_read) MailPollingWorker.cancel_message_notification(context, item_id)
        val item = find_item(item_id)
        val sequence = next_mutation_sequence()
        read_sequence[item_id] = sequence
        val prior = prior_read_map(item_id, item)
        adjust_stats_unread(inbox_unread_delta(prior, is_read))
        note_read_flips(prior, is_read)
        read_overrides[item_id] = is_read
        sync_thread_read_state(item_id, is_read)
        patch_search_read(setOf(item_id), is_read)
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map {
                if (it.id == item_id) it.copy(is_read = is_read) else it
            },
        )
        folder_cache.replaceAll { _, cached ->
            cached.copy(items = cached.items.map {
                if (it.id == item_id) it.copy(is_read = is_read) else it
            })
        }
        invalidate_caches(listOf("starred"))
        return LocalRead(item, prior, sequence)
    }

    fun mark_read(item_id: String) {
        if (item_id == DEMO_PHISH_ITEM_ID) return
        sync_read(item_id, true, apply_local_read(item_id, true))
    }

    fun mark_copied_code_read(item_id: String) {
        if (item_id == DEMO_PHISH_ITEM_ID) return
        val thread = _thread_state.value
        val message = thread.messages.firstOrNull { it.id == item_id }
        if ((message?.is_read ?: find_item(item_id)?.is_read) == true) return
        val token = open_thread_key_of(item_id)?.removePrefix("thread:")
        if (message == null || token == null) {
            mark_read(item_id)
            return
        }
        val row = (_inbox_state.value.items + folder_cache.values.flatMap { it.items })
            .firstOrNull { it.thread_token == token }
        if (has_other_unread(thread, item_id, row)) {
            mark_message_only_read(message)
            return
        }
        val local = apply_local_read(item_id, true)
        sync_read(item_id, true, local, mark_thread_rows_read(item_id, token))
    }

    private fun mark_thread_rows_read(item_id: String, token: String): Set<String> {
        val rows = (_inbox_state.value.items + folder_cache.values.flatMap { it.items })
            .filter { it.id != item_id && it.thread_token == token && !it.is_read }
            .mapTo(HashSet()) { it.id }
        if (rows.isEmpty()) return rows
        val prior = rows.associateWith { false }
        adjust_stats_unread(inbox_unread_delta(prior, true))
        note_read_flips(prior, true)
        set_row_read(rows, true)
        rows.forEach {
            read_overrides[it] = true
            sync_thread_read_state(it, true)
        }
        return rows
    }

    private fun undo_thread_rows_read(rows: Set<String>) {
        rows.forEach { read_overrides.remove(it) }
        drop_read_flips(rows)
        adjust_stats_unread(inbox_unread_delta(rows.associateWith { true }, false))
    }

    private fun set_message_read(item_id: String, is_read: Boolean) {
        _thread_state.update { state ->
            state.copy(messages = state.messages.map { if (it.id == item_id) it.copy(is_read = is_read) else it })
        }
    }

    private fun mark_message_only_read(message: ThreadMessageDecrypted) {
        MailPollingWorker.cancel_message_notification(context, message.id)
        val gen = account_generation
        val sequence = next_mutation_sequence()
        read_sequence[message.id] = sequence
        set_message_read(message.id, true)
        viewModelScope.launch {
            val saved = read_write_lock.withLock {
                if (read_sequence[message.id] != sequence) return@launch
                repository.mark_thread_message_read(message.raw_item, true)
            }.isSuccess
            if (gen != account_generation || read_sequence[message.id] != sequence) return@launch
            if (saved) {
                TagCountEvents.notify_changed()
            } else {
                set_message_read(message.id, false)
                emit_toast(context.getString(R.string.failed_mark_read))
            }
        }
    }

    private fun sync_read(item_id: String, is_read: Boolean, local: LocalRead, thread_rows: Set<String> = emptySet()) {
        val gen = account_generation
        viewModelScope.launch {
            val result = read_write_lock.withLock {
                if (read_sequence[item_id] != local.sequence) return@launch
                runCatching { search_index_manager.update_read(item_id, is_read) }
                var attempt = repository.mark_read(item_id, is_read, local.item?.raw_item)
                if (attempt.isFailure && gen == account_generation && read_sequence[item_id] == local.sequence) {
                    kotlinx.coroutines.delay(1500L)
                    if (gen == account_generation && read_sequence[item_id] == local.sequence) {
                        attempt = repository.mark_read(item_id, is_read, local.item?.raw_item)
                    }
                }
                attempt
            }
            if (gen != account_generation) return@launch
            if (read_sequence[item_id] != local.sequence) return@launch
            if (result.isSuccess) {
                settle_read_flips(if (is_read) thread_rows + item_id else setOf(item_id), is_read)
                thread_rows.forEach { read_overrides.confirm(it, is_read, READ_CONFIRM_GRACE_MS) }
                runCatching {
                    search_index_manager.update_read(item_id, is_read)
                    if (is_read) thread_rows.forEach { search_index_manager.update_read(it, true) }
                }
            } else {
                if (thread_rows.isNotEmpty()) {
                    set_row_read(thread_rows, !is_read)
                    if (is_read) undo_thread_rows_read(thread_rows)
                }
                val flipped = local.prior[item_id]?.let { it != is_read } ?: false
                revert_read_state(item_id, local.item?.is_read ?: !is_read, flipped)
            }
        }
    }

    @Volatile private var last_mark_as_read: String? = null
    @Volatile private var labels_token: Int? = null

    fun on_user_opened_mail(item_id: String, mark_as_read: String?) {
        if (item_id == DEMO_PHISH_ITEM_ID) return
        if (mark_as_read != null) last_mark_as_read = mark_as_read
        val delay_ms = when (mark_as_read ?: last_mark_as_read ?: return) {
            "never" -> return
            "immediate" -> 0L
            "3_seconds" -> 3_000L
            else -> 1_000L
        }
        mark_read_jobs.remove(item_id)?.cancel()
        opened_mail_ids[item_id] = false
        failed_open_ids.remove(item_id)
        find_item(item_id)?.let { opened_unread_at_open[item_id] = !it.is_read }
        if (delay_ms == 0L) {
            mark_opened(item_id)
            return
        }
        mark_read_jobs[item_id] = viewModelScope.launch {
            kotlinx.coroutines.delay(delay_ms)
            mark_read_jobs.remove(item_id)
            mark_opened(item_id)
        }
    }

    fun on_opened_thread_known(item_id: String, message_ids: List<String>) {
        val ids = message_ids.toSet()
        opened_thread_ids[item_id] = ids
        if (opened_mail_ids[item_id] == true) mark_thread_siblings_read(item_id, ids)
    }

    fun cancel_opened_mail(item_id: String): Boolean {
        val pending_job = mark_read_jobs.remove(item_id)
        pending_job?.cancel()
        opened_mail_ids.remove(item_id)
        opened_thread_ids.remove(item_id)
        opened_synced_ids.remove(item_id)
        opened_unread_at_open.remove(item_id)
        return pending_job != null
    }

    private fun undo_failed_open(item_id: String) {
        val was_unread = opened_unread_at_open[item_id] ?: return
        cancel_opened_mail(item_id)
        if (!was_unread) return
        failed_open_ids[item_id] = true
        if (read_overrides[item_id] == true) mark_unread(item_id)
    }

    private fun resume_failed_open(item_id: String) {
        opened_unread_at_open.remove(item_id)
        if (failed_open_ids.remove(item_id) == null) return
        on_user_opened_mail(item_id, null)
    }

    private fun mark_opened(item_id: String) {
        if (!opened_mail_ids.containsKey(item_id)) return
        mark_read(item_id)
        opened_mail_ids[item_id] = true
        mark_thread_siblings_read(item_id, opened_thread_ids[item_id].orEmpty())
    }

    private fun mark_thread_siblings_read(item_id: String, message_ids: Set<String>) {
        if (!repository.is_conversation_grouping_enabled) return
        val synced = opened_synced_ids[item_id].orEmpty()
        val thread_token = find_item(item_id)?.thread_token?.takeIf { it.isNotBlank() }
        val thread_key = thread_token?.let { "thread:$it" }
        val siblings = if (thread_token == null) {
            emptyList()
        } else {
            (_inbox_state.value.items + folder_cache.values.flatMap { it.items } + _search_state.value.all_items)
                .filter { it.thread_token == thread_token && !it.is_read }
                .map { it.id }
        }
        val extra = (message_ids + siblings)
            .filter { it != item_id && it != DEMO_PHISH_ITEM_ID && it !in synced }
            .distinct()
        val thread = _thread_state.value
        val thread_is_opened = thread.item?.id == item_id || thread.messages.any { it.id == item_id }
        val metadata_unread = if (thread_is_opened) {
            thread.messages
                .filter { !it.is_read && it.id != item_id && it.id != DEMO_PHISH_ITEM_ID && it.id !in synced }
                .map { it.raw_item }
        } else {
            emptyList()
        }
        val sync_thread = thread_key != null && thread_key !in synced
        if (extra.isEmpty() && metadata_unread.isEmpty() && !sync_thread) return
        opened_synced_ids[item_id] = synced + extra + metadata_unread.map { it.id } +
            listOfNotNull(thread_key.takeIf { sync_thread })
        if (thread_is_opened && thread.messages.any { !it.is_read }) {
            _thread_state.value = thread.copy(
                messages = thread.messages.map { if (it.is_read) it else it.copy(is_read = true) },
            )
        }
        val prior = snapshot_read_states(extra)
        val sequence = next_mutation_sequence()
        val open_sequence = read_sequence[item_id]
        val gen = account_generation
        metadata_unread.forEach {
            read_sequence[it.id] = sequence
            read_overrides[it.id] = true
        }
        if (extra.isNotEmpty()) {
            val extra_set = extra.toSet()
            extra.forEach { read_sequence[it] = sequence }
            MailPollingWorker.cancel_message_notifications(context, extra)
            adjust_stats_unread(inbox_unread_delta(prior, true))
            note_read_flips(prior, true)
            extra.forEach { read_overrides[it] = true }
            _inbox_state.value = _inbox_state.value.copy(
                items = _inbox_state.value.items.map {
                    if (it.id in extra_set) it.copy(is_read = true) else it
                },
            )
            folder_cache.replaceAll { _, cached ->
                cached.copy(items = cached.items.map {
                    if (it.id in extra_set) it.copy(is_read = true) else it
                })
            }
            patch_search_read(extra_set, true)
        }
        viewModelScope.launch { read_write_lock.withLock {
            val failed = linkedSetOf<String>()
            metadata_unread.forEach { message ->
                if (read_sequence[message.id] != sequence) return@forEach
                if (repository.mark_thread_message_read(message, true).isFailure) failed.add(message.id)
            }
            val thread_current = read_sequence[item_id] == open_sequence &&
                metadata_unread.all { read_sequence[it.id] == sequence } &&
                extra.all { read_sequence[it] == sequence }
            if (sync_thread && thread_token != null && thread_current) {
                var result = repository.mark_thread_read_all(thread_token)
                if (result.isFailure) {
                    kotlinx.coroutines.delay(1500L)
                    result = repository.mark_thread_read_all(thread_token)
                }
                if (result.isFailure) failed.addAll(metadata_unread.map { it.id })
            }
            val live_extra = current_read_ids(extra, sequence)
            if (live_extra.isNotEmpty()) {
                runCatching { live_extra.forEach { search_index_manager.update_read(it, true) } }
                var result = repository.mark_read_bulk(live_extra)
                if (result.isFailure) {
                    kotlinx.coroutines.delay(1500L)
                    result = repository.mark_read_bulk(current_read_ids(live_extra, sequence))
                }
                val still_failing = if (result.isFailure) {
                    current_read_ids(live_extra, sequence).filter { repository.mark_read(it, true).isFailure }.toSet()
                } else {
                    emptySet()
                }
                if (gen != account_generation) return@launch
                failed.removeAll(extra.toSet() - still_failing)
                failed.addAll(still_failing)
                val confirmed = extra.filter { it !in still_failing && read_sequence[it] == sequence }
                settle_read_flips(confirmed, true)
                runCatching { confirmed.forEach { search_index_manager.update_read(it, true) } }
            }
            if (gen != account_generation) return@launch
            val revertable = failed.filter { read_sequence[it] == sequence }.toSet()
            if (revertable.isEmpty()) return@launch
            opened_synced_ids.computeIfPresent(item_id) { _, ids -> ids - revertable }
            revert_sibling_reads(revertable, prior)
        } }
    }

    private fun revert_sibling_reads(ids: Set<String>, prior: Map<String, Boolean>) {
        val list_prior = prior.filterKeys { it in ids }
        if (list_prior.isNotEmpty()) revert_read_override_batch(list_prior, true)
        (ids - list_prior.keys).forEach { read_overrides.remove(it) }
        val thread = _thread_state.value
        if (thread.messages.any { it.id in ids }) {
            _thread_state.value = thread.copy(
                messages = thread.messages.map {
                    if (it.id in ids) it.copy(is_read = list_prior[it.id] ?: false) else it
                },
            )
        }
        emit_toast(context.getString(R.string.failed_mark_read))
    }

    fun mark_unread(item_id: String) {
        if (item_id == DEMO_PHISH_ITEM_ID) return
        cancel_opened_mail(item_id)
        val thread_key = open_thread_key_of(item_id)
        opened_mail_ids.keys.forEach { opened_id ->
            opened_synced_ids[opened_id] = opened_synced_ids[opened_id].orEmpty() + item_id +
                listOfNotNull(thread_key?.takeIf { open_thread_contains(opened_id) })
        }
        val local = apply_local_read(item_id, false)
        sync_read(item_id, false, local, mark_thread_rows_unread(item_id, thread_key))
    }

    private fun open_thread_key_of(item_id: String): String? {
        if (!repository.is_conversation_grouping_enabled) return null
        val thread = _thread_state.value
        if (thread.messages.none { it.id == item_id }) return null
        return thread.item?.thread_token?.takeIf { it.isNotBlank() }?.let { "thread:$it" }
    }

    private fun open_thread_contains(item_id: String): Boolean {
        val thread = _thread_state.value
        return thread.item?.id == item_id || thread.messages.any { it.id == item_id }
    }

    private fun mark_thread_rows_unread(item_id: String, thread_key: String?): Set<String> {
        val token = thread_key?.removePrefix("thread:") ?: return emptySet()
        val rows = (_inbox_state.value.items + folder_cache.values.flatMap { it.items })
            .filter { it.id != item_id && it.thread_token == token && it.is_read }
            .mapTo(HashSet()) { it.id }
        if (rows.isNotEmpty()) set_row_read(rows, false)
        return rows
    }

    private fun set_row_read(rows: Set<String>, is_read: Boolean) {
        rows.forEach { if (is_read) read_overrides.remove(it) else read_overrides[it] = false }
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map { if (it.id in rows) it.copy(is_read = is_read) else it },
        )
        folder_cache.replaceAll { _, cached ->
            cached.copy(items = cached.items.map { if (it.id in rows) it.copy(is_read = is_read) else it })
        }
        patch_search_read(rows, is_read)
    }

    private suspend fun revert_read_state(item_id: String, previous_is_read: Boolean, flipped: Boolean) {
        read_overrides.remove(item_id)
        drop_read_flips(setOf(item_id))
        sync_thread_read_state(item_id, previous_is_read)
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map {
                if (it.id == item_id) it.copy(is_read = previous_is_read) else it
            },
        )
        folder_cache.replaceAll { _, cached ->
            cached.copy(items = cached.items.map {
                if (it.id == item_id) it.copy(is_read = previous_is_read) else it
            })
        }
        patch_search_read(setOf(item_id), previous_is_read)
        if (flipped) {
            adjust_stats_unread(inbox_unread_delta(mapOf(item_id to !previous_is_read), previous_is_read))
        }
        runCatching { search_index_manager.update_read(item_id, previous_is_read) }
        emit_toast(context.getString(R.string.failed_mark_read))
    }

    private fun patch_search_read(ids: Set<String>, is_read: Boolean) {
        val current = _search_state.value.all_items
        if (current.none { it.id in ids && it.is_read != is_read }) return
        _search_state.value = _search_state.value.copy(
            all_items = current.map { if (it.id in ids) it.copy(is_read = is_read) else it },
        )
    }

    private fun prior_read_map(item_id: String, item: InboxItem?): Map<String, Boolean> =
        if (item == null) emptyMap() else mapOf(item_id to item.is_read)

    private fun inbox_member_ids(): Set<String> {
        val items = if (_inbox_state.value.current_folder == "inbox") {
            _inbox_state.value.items
        } else {
            folder_cache["inbox"]?.items ?: emptyList()
        }
        return items.mapTo(HashSet()) { it.id }
    }

    private fun item_index(ids: Set<String>): Map<String, InboxItem> {
        if (ids.isEmpty()) return emptyMap()
        val index = HashMap<String, InboxItem>()
        val note = { item: InboxItem -> if (item.id in ids && item.id !in index) index[item.id] = item }
        _inbox_state.value.items.forEach(note)
        _thread_state.value.item?.let(note)
        folder_cache.values.forEach { cached -> cached.items.forEach(note) }
        _search_state.value.all_items.forEach(note)
        return index
    }

    private fun counts_toward_inbox(id: String, item: InboxItem?, inbox_ids: Set<String>): Boolean {
        if (id in inbox_ids) return true
        if (item == null) return false
        val item_type = item.raw_item.item_type
        if (item_type == "sent" || item_type == "draft" || item_type == "scheduled" || item_type == "outbox") {
            return false
        }
        return folder_matches_item("inbox", item)
    }

    private fun inbox_unread_delta(prior: Map<String, Boolean>, to_read: Boolean): Int {
        val changed = prior.filterValues { it != to_read }.keys
        if (changed.isEmpty()) return 0
        val inbox_ids = inbox_member_ids()
        val index = item_index(changed)
        val flipped = changed.count { id -> counts_toward_inbox(id, index[id], inbox_ids) }
        return if (to_read) -flipped else flipped
    }

    private fun note_read_flips(prior: Map<String, Boolean>, to_read: Boolean) {
        val changed = prior.filterValues { it != to_read }.keys
        if (changed.isEmpty()) return
        val inbox_ids = inbox_member_ids()
        val index = item_index(changed)
        changed.forEach { id ->
            val existing = read_flips[id]
            if (existing != null && existing.to_read != to_read && existing.confirmed_at == null) {
                read_flips.remove(id)
            } else {
                val item = index[id]
                read_flips[id] = ReadFlip(
                    to_read = to_read,
                    inbox_counted = counts_toward_inbox(id, item, inbox_ids),
                    folder_tokens = item?.let { org.astermail.android.folders.inbox_item_folder_tokens(it) }.orEmpty(),
                )
            }
        }
        publish_label_deltas()
    }

    private fun settle_read_flips(ids: Collection<String>, is_read: Boolean) {
        TagCountEvents.notify_changed()
        if (ids.isEmpty()) return
        val at = override_clock_ms()
        ids.forEach { id ->
            read_overrides.confirm(id, is_read, READ_CONFIRM_GRACE_MS)
            read_flips.computeIfPresent(id) { _, flip ->
                if (flip.to_read == is_read && flip.confirmed_at == null) flip.copy(confirmed_at = at) else flip
            }
        }
    }

    private fun drop_read_flips(ids: Collection<String>) {
        if (ids.isEmpty()) return
        var removed = false
        ids.forEach { if (read_flips.remove(it) != null) removed = true }
        if (removed) publish_label_deltas()
    }

    private fun prune_read_flips() {
        read_flips.entries.removeIf { (_, flip) ->
            flip.stats_absorbed && (flip.labels_absorbed || flip.folder_tokens.isEmpty())
        }
    }

    private fun publish_label_deltas() {
        val deltas = HashMap<String, Int>()
        read_flips.values.forEach { flip ->
            if (flip.labels_absorbed) return@forEach
            val step = if (flip.to_read) -1 else 1
            flip.folder_tokens.forEach { token -> deltas[token] = (deltas[token] ?: 0) + step }
        }
        pending_stats_deltas.values.forEach { entry ->
            if (entry.labels_absorbed) return@forEach
            entry.delta.label_unread.forEach { (token, step) -> deltas[token] = (deltas[token] ?: 0) + step }
        }
        _label_unread_deltas.value = deltas.filterValues { it != 0 }
    }

    fun on_labels_loaded(token: Int) {
        val previous = labels_token
        labels_token = token
        if (previous == null || previous == token) return
        if (read_flips.isEmpty() && pending_stats_deltas.isEmpty()) return
        read_flips.replaceAll { _, flip -> if (flip.confirmed_at != null) flip.copy(labels_absorbed = true) else flip }
        pending_stats_deltas.values.forEach { entry -> if (entry.confirmed_at != null) entry.labels_absorbed = true }
        prune_read_flips()
        prune_stats_deltas()
        publish_label_deltas()
    }

    private fun apply_notification_read(event: MailReadEvents.Event) {
        when (event) {
            is MailReadEvents.Event.Applied -> {
                val local = apply_local_read(event.item_id, true)
                notification_reads[event.item_id] = local
            }
            is MailReadEvents.Event.Confirmed -> {
                TagCountEvents.notify_changed()
                val local = notification_reads.remove(event.item_id) ?: return
                if (read_sequence[event.item_id] == local.sequence) settle_read_flips(listOf(event.item_id), true)
            }
            is MailReadEvents.Event.Failed -> {
                val local = notification_reads.remove(event.item_id) ?: return
                if (read_sequence[event.item_id] != local.sequence) return
                viewModelScope.launch {
                    val flipped = local.prior[event.item_id] == false
                    revert_read_state(event.item_id, local.item?.is_read ?: false, flipped)
                }
            }
        }
    }

    private fun clear_stats_unread() {
        stats_dirty_until = System.currentTimeMillis() + STATS_DIRTY_MS
        _inbox_state.update { s ->
            val stats = s.stats ?: return@update s
            if (stats.unread == 0) s else s.copy(stats = stats.copy(unread = 0))
        }
    }

    private fun adjust_stats_unread(delta: Int) {
        stats_dirty_until = System.currentTimeMillis() + STATS_DIRTY_MS
        if (delta == 0) return
        _inbox_state.update { s ->
            val stats = s.stats ?: return@update s
            s.copy(stats = stats.copy(unread = (stats.unread + delta).coerceAtLeast(0)))
        }
    }

    private data class StatsDelta(
        val unread: Int = 0,
        val drafts: Int = 0,
        val scheduled: Int = 0,
        val spam: Int = 0,
        val trash: Int = 0,
        val label_unread: Map<String, Int> = emptyMap(),
    ) {
        fun has_counts(): Boolean = unread != 0 || drafts != 0 || scheduled != 0 || spam != 0 || trash != 0

        fun is_empty(): Boolean = !has_counts() && label_unread.values.all { it == 0 }

        fun negated(): StatsDelta = StatsDelta(
            unread = -unread,
            drafts = -drafts,
            scheduled = -scheduled,
            spam = -spam,
            trash = -trash,
            label_unread = label_unread.mapValues { -it.value },
        )

        operator fun plus(other: StatsDelta): StatsDelta {
            val labels = HashMap(label_unread)
            other.label_unread.forEach { (token, step) -> labels[token] = (labels[token] ?: 0) + step }
            return StatsDelta(
                unread = unread + other.unread,
                drafts = drafts + other.drafts,
                scheduled = scheduled + other.scheduled,
                spam = spam + other.spam,
                trash = trash + other.trash,
                label_unread = labels.filterValues { it != 0 },
            )
        }
    }

    private class StatsChange(val key: Long, val delta: StatsDelta)

    private class PendingStatsDelta(val delta: StatsDelta, val created_at: Long) {
        @Volatile var confirmed_at: Long? = null
        @Volatile var stats_absorbed: Boolean = false
        @Volatile var labels_absorbed: Boolean = false
    }

    private val pending_stats_deltas = java.util.concurrent.ConcurrentHashMap<Long, PendingStatsDelta>()
    private val stats_delta_sequence = java.util.concurrent.atomic.AtomicLong(0L)

    private fun apply_stats_delta(stats: MailUserStatsResponse, delta: StatsDelta): MailUserStatsResponse {
        if (!delta.has_counts()) return stats
        return stats.copy(
            unread = (stats.unread + delta.unread).coerceAtLeast(0),
            drafts = (stats.drafts + delta.drafts).coerceAtLeast(0),
            scheduled = (stats.scheduled + delta.scheduled).coerceAtLeast(0),
            spam = (stats.spam + delta.spam).coerceAtLeast(0),
            trash = (stats.trash + delta.trash).coerceAtLeast(0),
        )
    }

    private fun apply_stats_delta_now(delta: StatsDelta) {
        if (!delta.has_counts()) return
        _inbox_state.update { s ->
            val stats = s.stats ?: return@update s
            s.copy(stats = apply_stats_delta(stats, delta))
        }
    }

    private fun begin_stats_delta(delta: StatsDelta): StatsChange? {
        if (delta.is_empty()) return null
        val key = stats_delta_sequence.incrementAndGet()
        pending_stats_deltas[key] = PendingStatsDelta(delta, override_clock_ms())
        stats_dirty_until = System.currentTimeMillis() + STATS_DIRTY_MS
        apply_stats_delta_now(delta)
        if (delta.label_unread.isNotEmpty()) publish_label_deltas()
        return StatsChange(key, delta)
    }

    private fun confirm_stats_delta(change: StatsChange?) {
        TagCountEvents.notify_changed()
        if (change == null) return
        pending_stats_deltas[change.key]?.confirmed_at = override_clock_ms()
    }

    private fun revert_stats_delta(change: StatsChange?) {
        if (change == null) return
        val entry = pending_stats_deltas.remove(change.key) ?: return
        if (!entry.stats_absorbed) apply_stats_delta_now(entry.delta.negated())
        if (entry.delta.label_unread.isNotEmpty()) publish_label_deltas()
    }

    private fun undo_stats_delta(change: StatsChange?): StatsChange? {
        if (change == null) return null
        return begin_stats_delta(change.delta.negated())
    }

    private fun pending_stats_overlay(started: Long): StatsDelta {
        val now = override_clock_ms()
        var labels_dropped = false
        pending_stats_deltas.entries.removeIf { (_, entry) ->
            val expired = entry.confirmed_at == null && now - entry.created_at > STATS_DELTA_PENDING_MAX_MS
            if (expired && entry.delta.label_unread.isNotEmpty()) labels_dropped = true
            expired
        }
        var overlay = StatsDelta()
        pending_stats_deltas.values.forEach { entry ->
            val confirmed_at = entry.confirmed_at
            if (confirmed_at != null && confirmed_at <= started) entry.stats_absorbed = true
            if (!entry.stats_absorbed) {
                overlay = overlay + entry.delta.copy(label_unread = emptyMap())
            }
        }
        prune_stats_deltas()
        if (labels_dropped) publish_label_deltas()
        return overlay
    }

    private fun prune_stats_deltas() {
        pending_stats_deltas.entries.removeIf { (_, entry) ->
            entry.stats_absorbed && (entry.labels_absorbed || entry.delta.label_unread.isEmpty())
        }
    }

    private fun inbox_unread_removed(removed_items: List<InboxItem>): Int {
        if (removed_items.isEmpty()) return 0
        val inbox_ids = inbox_member_ids()
        return removed_items.count { !it.is_read && counts_toward_inbox(it.id, it, inbox_ids) }
    }

    private fun label_unread_steps(items: List<InboxItem>, step: Int): Map<String, Int> {
        val deltas = HashMap<String, Int>()
        items.forEach { item ->
            if (item.is_read) return@forEach
            org.astermail.android.folders.inbox_item_folder_tokens(item).forEach { token ->
                deltas[token] = (deltas[token] ?: 0) + step
            }
        }
        return deltas.filterValues { it != 0 }
    }

    private fun message_units(items: List<InboxItem>, message_scope: Boolean): Int =
        if (message_scope) items.size else items.sumOf { maxOf(1, it.thread_message_count) }

    private fun inbox_unread_returning(items: List<InboxItem>): Int =
        items.count { item ->
            val item_type = item.raw_item.item_type
            !item.is_read &&
                item_type != "sent" && item_type != "draft" && item_type != "scheduled" && item_type != "outbox" &&
                folder_matches_item("inbox", item.copy(is_trashed = false, is_archived = false, is_spam = false))
        }

    private fun find_item(item_id: String): InboxItem? =
        _inbox_state.value.items.find { it.id == item_id }
            ?: _thread_state.value.item?.takeIf { it.id == item_id }
            ?: folder_cache.values.firstNotNullOfOrNull { cached ->
                cached.items.find { it.id == item_id }
            }
            ?: _search_state.value.all_items.find { it.id == item_id }

    fun toggle_star(item_id: String) {
        if (item_id == DEMO_PHISH_ITEM_ID) return
        val current = find_item(item_id) ?: return
        set_star(item_id, !current.is_starred)
    }

    private fun conversation_members(item_id: String): List<InboxItem> {
        val item = find_item(item_id) ?: return emptyList()
        val token = item.thread_token?.takeIf { it.isNotBlank() && repository.is_conversation_grouping_enabled }
            ?: return listOf(item)
        val known = _inbox_state.value.items +
            folder_cache.values.flatMap { it.items } +
            _search_state.value.all_items
        return (listOf(item) + known.filter { it.thread_token == token }).distinctBy { it.id }
    }

    fun item_starred(item_id: String): Boolean? = find_item(item_id)?.is_starred

    fun conversation_starred(item_id: String): Boolean = conversation_members(item_id).any { it.is_starred }

    fun toggle_conversation_star(item_id: String) {
        val starred = conversation_members(item_id).filter { it.is_starred }
        if (starred.isEmpty()) set_star(item_id, true) else starred.forEach { set_star(it.id, false) }
    }

    fun toggle_thread_star(message_ids: List<String>, target_state: Boolean) {
        message_ids.distinct().forEach { set_star(it, target_state) }
    }

    fun set_star(item_id: String, new_starred: Boolean) {
        if (item_id == DEMO_PHISH_ITEM_ID) return
        val current = find_item(item_id) ?: return
        if (current.is_starred == new_starred) return
        val previous_override = star_overrides[item_id]
        val previous_starred_cache = folder_cache["starred"]
        val sequence = next_mutation_sequence()
        star_sequence[item_id] = sequence
        star_overrides[item_id] = new_starred
        _search_state.value = _search_state.value.copy(
            all_items = _search_state.value.all_items.map {
                if (it.id == item_id) it.copy(is_starred = new_starred) else it
            },
        )
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map {
                if (it.id == item_id) it.copy(is_starred = new_starred) else it
            },
        )
        val current_folder = _inbox_state.value.current_folder
        val updated_cache = folder_cache.mapValues { (folder, cached) ->
            if (folder == current_folder) {
                cached
            } else if (folder == "starred") {
                if (new_starred) {
                    if (cached.items.any { it.id == item_id }) {
                        cached.copy(items = cached.items.map {
                            if (it.id == item_id) it.copy(is_starred = true) else it
                        })
                    } else {
                        cached
                    }
                } else {
                    cached.copy(items = cached.items.filter { it.id != item_id })
                }
            } else {
                cached.copy(items = cached.items.map {
                    if (it.id == item_id) it.copy(is_starred = new_starred) else it
                })
            }
        }
        folder_cache.putAll(updated_cache)
        val thread = _thread_state.value
        if (thread.item?.id == item_id) {
            _thread_state.value = thread.copy(item = thread.item.copy(is_starred = new_starred))
        }
        viewModelScope.launch {
            repository.toggle_star(item_id, new_starred, current.raw_item).onFailure { failure ->
                if (star_sequence[item_id] != sequence) return@onFailure
                if (previous_override == null) {
                    star_overrides.remove(item_id)
                } else {
                    star_overrides[item_id] = previous_override
                }
                _search_state.value = _search_state.value.copy(
                    all_items = _search_state.value.all_items.map {
                        if (it.id == item_id) it.copy(is_starred = !new_starred) else it
                    },
                )
                _inbox_state.value = _inbox_state.value.copy(
                    items = _inbox_state.value.items.map {
                        if (it.id == item_id) it.copy(is_starred = !new_starred) else it
                    },
                )
                val restored_cache = folder_cache.mapValues { (folder, cached) ->
                    if (folder == "starred") {
                        previous_starred_cache ?: cached
                    } else {
                        cached.copy(items = cached.items.map {
                            if (it.id == item_id) it.copy(is_starred = !new_starred) else it
                        })
                    }
                }
                folder_cache.putAll(restored_cache)
                val reverted_thread = _thread_state.value
                if (reverted_thread.item?.id == item_id) {
                    _thread_state.value = reverted_thread.copy(
                        item = reverted_thread.item.copy(is_starred = !new_starred),
                    )
                }
                emit_toast(
                    org.astermail.android.localized_api_error(
                        context,
                        failure,
                        context.getString(
                            if (new_starred) R.string.star_failed else R.string.unstar_failed,
                        ),
                    ),
                )
            }
        }
    }

    fun snooze_until(item_id: String, snoozed_until_iso: String, label: String) {
        if (item_id == DEMO_PHISH_ITEM_ID) {
            handle_demo_in(listOf(item_id))
            emit_toast(context.getString(R.string.snoozed_until, label))
            return
        }
        val item_ids = listOf(item_id)
        val keeps_row = snooze_keeps_row(_inbox_state.value.current_folder)
        val removed_items = if (keeps_row) emptyList() else _inbox_state.value.items.filter { it.id == item_id }
        if (!keeps_row) {
            _inbox_state.value = _inbox_state.value.copy(
                items = _inbox_state.value.items.filter { it.id != item_id },
            )
        }
        val stats_change = if (keeps_row) null else adjust_stats_for_removed(removed_items)
        if (!keeps_row) {
            pending_removed_ids.addAll(item_ids)
            protect_removed(item_ids)
        }
        viewModelScope.launch {
            try {
                repository.snooze(item_id, snoozed_until_iso).fold(
                    onSuccess = {
                        confirm_stats_delta(stats_change)
                        invalidate_caches(listOf("inbox", "snoozed"))
                        load_stats()
                        reload_open_snoozed_list()
                        emit_toast(context.getString(R.string.snoozed_until, label))
                    },
                    onFailure = { t ->
                        revert_stats_delta(stats_change)
                        undo_local_restore(removed_items)
                        emit_toast(org.astermail.android.localized_api_error(context, t, context.getString(R.string.couldnt_snooze)))
                    },
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                revert_stats_delta(stats_change)
                undo_local_restore(removed_items)
                emit_toast(context.getString(R.string.couldnt_snooze))
            } finally {
                pending_removed_ids.removeAll(item_ids.toSet())
            }
        }
    }

    fun toggle_pin(item_id: String) {
        if (item_id == DEMO_PHISH_ITEM_ID) return
        val current = _inbox_state.value.items.find { it.id == item_id }
            ?: _thread_state.value.item?.takeIf { it.id == item_id }
            ?: folder_cache.values.firstNotNullOfOrNull { cached ->
                cached.items.find { it.id == item_id }
            }
            ?: return
        val raw_meta = current.raw_item.metadata
        val was_pinned = raw_meta?.is_pinned ?: false
        val new_pinned = !was_pinned
        val had_override = pin_overrides.containsKey(item_id)
        val previous_override = pin_overrides[item_id]
        val apply_pinned: (Boolean) -> Unit = { pinned ->
            _inbox_state.value = _inbox_state.value.copy(
                items = _inbox_state.value.items.map {
                    if (it.id == item_id) {
                        val updated_meta = (it.raw_item.metadata
                            ?: org.astermail.android.api.mail.MailItemMetadata()).copy(is_pinned = pinned)
                        it.copy(raw_item = it.raw_item.copy(metadata = updated_meta))
                    } else it
                },
            )
            val thread = _thread_state.value
            if (thread.item?.id == item_id) {
                val updated_meta = (thread.item.raw_item.metadata
                    ?: org.astermail.android.api.mail.MailItemMetadata()).copy(is_pinned = pinned)
                _thread_state.value = thread.copy(
                    item = thread.item.copy(raw_item = thread.item.raw_item.copy(metadata = updated_meta)),
                )
            }
        }
        pin_overrides[item_id] = new_pinned
        apply_pinned(new_pinned)
        viewModelScope.launch {
            repository.toggle_pin(item_id, new_pinned, current.raw_item).fold(
                onSuccess = {
                    emit_toast(context.getString(if (new_pinned) R.string.pinned else R.string.unpinned))
                },
                onFailure = {
                    if (had_override && previous_override != null) {
                        pin_overrides[item_id] = previous_override
                    } else {
                        pin_overrides.remove(item_id)
                    }
                    apply_pinned(was_pinned)
                    emit_toast(context.getString(if (new_pinned) R.string.pin_failed else R.string.unpin_failed))
                },
            )
        }
    }

    private fun apply_category_overrides(items: List<InboxItem>): List<InboxItem> {
        if (category_overrides.isEmpty()) return items
        val now = override_clock_ms()
        return items.map { item ->
            val override = category_overrides[item.id] ?: return@map item
            if (now - override.at >= OVERRIDE_TTL_MS) {
                category_overrides.remove(item.id)
                return@map item
            }
            if (category_state_matches(item, override.display, override.category, override.pinned)) {
                item
            } else {
                with_category_state(item, override.display, override.category, override.pinned)
            }
        }
    }

    private fun find_category_item(item_id: String): InboxItem? =
        _inbox_state.value.items.find { it.id == item_id }
            ?: _thread_state.value.item?.takeIf { it.id == item_id }
            ?: folder_cache.values.firstNotNullOfOrNull { cached ->
                cached.items.find { it.id == item_id }
            }
            ?: _search_state.value.all_items.find { it.id == item_id }

    private fun replace_category_items(ids: Set<String>, transform: (InboxItem) -> InboxItem) {
        if (ids.isEmpty()) return
        _inbox_state.update { state ->
            state.copy(items = state.items.map { if (it.id in ids) transform(it) else it })
        }
        _search_state.update { state ->
            if (state.all_items.none { it.id in ids }) {
                state
            } else {
                state.copy(all_items = state.all_items.map { if (it.id in ids) transform(it) else it })
            }
        }
        _thread_state.update { thread ->
            val item = thread.item
            if (item != null && item.id in ids) thread.copy(item = transform(item)) else thread
        }
        folder_cache.keys.toList().forEach { key ->
            val cached = folder_cache[key] ?: return@forEach
            if (cached.items.any { it.id in ids }) {
                folder_cache[key] = cached.copy(items = cached.items.map { if (it.id in ids) transform(it) else it })
            }
        }
    }

    private fun restore_category_override(id: String, previous: CategoryOverride?) {
        if (previous != null) category_overrides[id] = previous else category_overrides.remove(id)
    }

    private fun category_failure_message(failures: Collection<Throwable>): String =
        if (failures.any { it is MetadataUndecryptableException }) {
            context.getString(R.string.metadata_undecryptable_change)
        } else {
            org.astermail.android.localized_api_error(
                context,
                failures.first(),
                context.getString(R.string.something_went_wrong),
            )
        }

    fun move_to_category(item_id: String, category: String) {
        move_to_category_bulk(listOf(item_id), category)
    }

    fun move_to_category_bulk(item_ids: List<String>, category: String) {
        val anchors = item_ids.distinct()
            .filter { it != DEMO_PHISH_ITEM_ID }
            .mapNotNull { find_category_item(it) }
            .filter { is_category_movable(it) }
        if (anchors.isEmpty()) return
        val anchor_ids = anchors.mapTo(HashSet()) { it.id }
        val thread_tokens = if (repository.is_conversation_grouping_enabled) {
            anchors.mapNotNullTo(LinkedHashSet()) { anchor ->
                anchor.thread_token?.takeIf { it.isNotBlank() }
            }
        } else {
            LinkedHashSet()
        }
        val mates = _inbox_state.value.items.filter { mate ->
            mate.id !in anchor_ids &&
                is_category_movable(mate) &&
                mate.thread_token?.takeIf { it.isNotBlank() } in thread_tokens
        }
        val local = LinkedHashMap<String, InboxItem>()
        (anchors + mates).forEach { local.putIfAbsent(it.id, it) }
        if (local.values.all { it.category == category }) return
        val previous_overrides = HashMap<String, CategoryOverride?>()
        val started = override_clock_ms()
        local.keys.forEach { id ->
            previous_overrides[id] = category_overrides[id]
            category_overrides[id] = CategoryOverride(category, category, true, started)
        }
        replace_category_items(local.keys) { with_category(it, category) }
        viewModelScope.launch {
            val targets = LinkedHashMap<String, org.astermail.android.api.mail.MailItem?>()
            local.values.forEach { targets[it.id] = it.raw_item }
            thread_tokens.forEach { token ->
                repository.category_thread_targets(token).getOrNull().orEmpty().forEach { remote ->
                    if (remote.id !in targets) targets[remote.id] = remote
                }
            }
            val written = LinkedHashMap<String, CategoryWrite>()
            val failed = LinkedHashMap<String, Throwable>()
            for ((id, raw) in targets) {
                repository.write_category(id, category, pinned = true, raw_item = raw).fold(
                    onSuccess = { written[id] = it },
                    onFailure = { failed[id] = it },
                )
            }
            written.forEach { (id, write) ->
                if (id !in local) {
                    previous_overrides[id] = category_overrides[id]
                    category_overrides[id] = CategoryOverride(category, category, true, override_clock_ms())
                }
                replace_category_items(setOf(id)) { item ->
                    with_category(
                        item,
                        category,
                        item.raw_item.copy(
                            encrypted_metadata = write.item.encrypted_metadata,
                            metadata_nonce = write.item.metadata_nonce,
                        ),
                    )
                }
            }
            val indexed = local.values.mapNotNull { before ->
                val write = written[before.id] ?: return@mapNotNull null
                with_category(
                    before,
                    category,
                    before.raw_item.copy(
                        encrypted_metadata = write.item.encrypted_metadata,
                        metadata_nonce = write.item.metadata_nonce,
                    ),
                )
            }
            if (indexed.isNotEmpty()) search_index_manager.on_items_loaded(indexed)
            failed.keys.forEach { id ->
                val before = local[id] ?: return@forEach
                restore_category_override(id, previous_overrides[id])
                replace_category_items(setOf(id)) { restore_category(it, before) }
            }
            if (written.isEmpty()) {
                emit_toast(category_failure_message(failed.values))
                return@launch
            }
            if (failed.isNotEmpty()) emit_toast(category_failure_message(failed.values))
            val learned_undo = learn_category_move(category, anchors.filter { it.id in written })
            emit_toast_undo(
                context.getString(R.string.moved_to_category),
                context.getString(R.string.undo),
            ) { undo_category_move(category, written, local, previous_overrides, learned_undo) }
        }
    }

    private fun undo_category_move(
        category: String,
        written: Map<String, CategoryWrite>,
        local: Map<String, InboxItem>,
        previous_overrides: Map<String, CategoryOverride?>,
        learned_undo: LearnedCategoryEdit? = null,
    ) {
        val started = override_clock_ms()
        written.forEach { (id, write) ->
            val before = local[id]
            if (before == null) {
                restore_category_override(id, previous_overrides[id])
                return@forEach
            }
            category_overrides[id] = CategoryOverride(before.category, write.prior_category, write.prior_pinned, started)
            replace_category_items(setOf(id)) {
                with_category_state(it, before.category, write.prior_category, write.prior_pinned)
            }
        }
        if (learned_undo != null) publish_learned_category_edit(learned_undo)
        viewModelScope.launch {
            val failed = ArrayList<Throwable>()
            for ((id, write) in written) {
                repository.write_category(id, write.prior_category, write.prior_pinned, write.item).fold(
                    onSuccess = { undone ->
                        restore_category_override(id, previous_overrides[id])
                        val before = local[id] ?: return@fold
                        replace_category_items(setOf(id)) { item ->
                            with_category_state(
                                item,
                                before.category,
                                write.prior_category,
                                write.prior_pinned,
                                item.raw_item.copy(
                                    encrypted_metadata = undone.item.encrypted_metadata,
                                    metadata_nonce = undone.item.metadata_nonce,
                                ),
                            )
                        }
                    },
                    onFailure = { failure ->
                        failed.add(failure)
                        category_overrides[id] = CategoryOverride(category, category, true, override_clock_ms())
                        replace_category_items(setOf(id)) { with_category(it, category) }
                    },
                )
            }
            if (failed.isNotEmpty()) emit_toast(category_failure_message(failed))
        }
    }

    fun apply_label(item_id: String, label_token: String, display_name: String) {
        if (item_id == DEMO_PHISH_ITEM_ID) return
        val prev_inbox_labels = _inbox_state.value.items.find { it.id == item_id }?.labels
        val prev_thread_labels = _thread_state.value.item?.takeIf { it.id == item_id }?.labels
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map {
                if (it.id == item_id) it.copy(labels = (it.labels + label_token).distinct()) else it
            },
        )
        val thread = _thread_state.value
        if (thread.item?.id == item_id) {
            _thread_state.value = thread.copy(
                item = thread.item.copy(labels = (thread.item.labels + label_token).distinct()),
            )
        }
        viewModelScope.launch {
            repository.add_label_to_item(item_id, label_token).fold(
                onSuccess = {
                    invalidate_caches(listOf("label:$label_token"))
                    emit_toast(context.getString(R.string.added_to_label, display_name))
                },
                onFailure = {
                    if (prev_inbox_labels != null) {
                        _inbox_state.value = _inbox_state.value.copy(
                            items = _inbox_state.value.items.map {
                                if (it.id == item_id) it.copy(labels = prev_inbox_labels) else it
                            },
                        )
                    }
                    val th = _thread_state.value
                    if (prev_thread_labels != null && th.item?.id == item_id) {
                        _thread_state.value = th.copy(item = th.item.copy(labels = prev_thread_labels))
                    }
                    emit_toast(org.astermail.android.localized_api_error(context, it, context.getString(R.string.couldnt_apply_label)))
                },
            )
        }
    }

    fun remove_label(item_id: String, label_token: String, display_name: String) {
        if (item_id == DEMO_PHISH_ITEM_ID) return
        val prev_inbox_labels = _inbox_state.value.items.find { it.id == item_id }?.labels
        val prev_thread_labels = _thread_state.value.item?.takeIf { it.id == item_id }?.labels
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map {
                if (it.id == item_id) it.copy(labels = it.labels - label_token) else it
            },
        )
        val thread = _thread_state.value
        if (thread.item?.id == item_id) {
            _thread_state.value = thread.copy(
                item = thread.item.copy(labels = thread.item.labels - label_token),
            )
        }
        viewModelScope.launch {
            repository.remove_label_from_item(item_id, label_token).fold(
                onSuccess = {
                    invalidate_caches(listOf("label:$label_token"))
                    emit_toast(context.getString(R.string.removed_from_label, display_name))
                },
                onFailure = {
                    if (prev_inbox_labels != null) {
                        _inbox_state.value = _inbox_state.value.copy(
                            items = _inbox_state.value.items.map {
                                if (it.id == item_id) it.copy(labels = prev_inbox_labels) else it
                            },
                        )
                    }
                    val th = _thread_state.value
                    if (prev_thread_labels != null && th.item?.id == item_id) {
                        _thread_state.value = th.copy(item = th.item.copy(labels = prev_thread_labels))
                    }
                    emit_toast(org.astermail.android.localized_api_error(context, it, context.getString(R.string.couldnt_remove_label)))
                },
            )
        }
    }

    fun apply_tag(item_id: String, tag_token: String, display_name: String) {
        if (item_id == DEMO_PHISH_ITEM_ID) return
        val prev_inbox_item = _inbox_state.value.items.find { it.id == item_id }
        val prev_thread_item = _thread_state.value.item?.takeIf { it.id == item_id }
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map {
                if (it.id == item_id) {
                    val new_tokens = (it.tag_tokens + tag_token).distinct()
                    it.copy(
                        tag_tokens = new_tokens,
                        raw_item = it.raw_item.copy(tag_tokens = new_tokens),
                    )
                } else it
            },
        )
        val thread = _thread_state.value
        if (thread.item?.id == item_id) {
            val new_tokens = (thread.item.tag_tokens + tag_token).distinct()
            _thread_state.value = thread.copy(
                item = thread.item.copy(
                    tag_tokens = new_tokens,
                    raw_item = thread.item.raw_item.copy(tag_tokens = new_tokens),
                ),
            )
        }
        patch_cached_tag_tokens(setOf(item_id), tag_token)
        val prev_search_tags = patch_search_tags(setOf(item_id), tag_token, add = true)
        set_tag_override(item_id, tag_token, true)
        viewModelScope.launch {
            repository.add_tag_to_item(item_id, tag_token).fold(
                onSuccess = {
                    confirm_tag_override(item_id, tag_token, true)
                    invalidate_caches(listOf("tag:$tag_token"))
                    emit_toast(context.getString(R.string.added_to_label, display_name))
                },
                onFailure = {
                    clear_tag_override(item_id, tag_token)
                    patch_cached_tag_tokens(setOf(item_id), tag_token, add = false)
                    restore_search_tags(prev_search_tags, listOf(item_id), tag_token)
                    if (prev_inbox_item != null) {
                        _inbox_state.value = _inbox_state.value.copy(
                            items = _inbox_state.value.items.map {
                                if (it.id == item_id) with_reverted_tag(it, prev_inbox_item, tag_token) else it
                            },
                        )
                    }
                    restore_thread_item_tags(prev_thread_item, setOf(item_id), tag_token)
                    emit_toast(org.astermail.android.localized_api_error(context, it, context.getString(R.string.couldnt_apply_label)))
                },
            )
        }
    }

    fun remove_tag(item_id: String, tag_token: String, display_name: String) {
        if (item_id == DEMO_PHISH_ITEM_ID) return
        val prev_inbox_item = _inbox_state.value.items.find { it.id == item_id }
        val prev_thread_item = _thread_state.value.item?.takeIf { it.id == item_id }
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map {
                if (it.id == item_id) {
                    val new_tokens = it.tag_tokens - tag_token
                    it.copy(
                        tag_tokens = new_tokens,
                        raw_item = it.raw_item.copy(tag_tokens = new_tokens),
                    )
                } else it
            },
        )
        val thread = _thread_state.value
        if (thread.item?.id == item_id) {
            val new_tokens = thread.item.tag_tokens - tag_token
            _thread_state.value = thread.copy(
                item = thread.item.copy(
                    tag_tokens = new_tokens,
                    raw_item = thread.item.raw_item.copy(tag_tokens = new_tokens),
                ),
            )
        }
        patch_cached_tag_tokens(setOf(item_id), tag_token, add = false)
        val prev_search_tags = patch_search_tags(setOf(item_id), tag_token, add = false)
        set_tag_override(item_id, tag_token, false)
        viewModelScope.launch {
            repository.remove_tag_from_item(item_id, tag_token).fold(
                onSuccess = {
                    confirm_tag_override(item_id, tag_token, false)
                    invalidate_caches(listOf("tag:$tag_token"))
                    emit_toast(context.getString(R.string.removed_from_label, display_name))
                },
                onFailure = {
                    clear_tag_override(item_id, tag_token)
                    patch_cached_tag_tokens(setOf(item_id), tag_token)
                    restore_search_tags(prev_search_tags, listOf(item_id), tag_token)
                    if (prev_inbox_item != null) {
                        _inbox_state.value = _inbox_state.value.copy(
                            items = _inbox_state.value.items.map {
                                if (it.id == item_id) with_reverted_tag(it, prev_inbox_item, tag_token) else it
                            },
                        )
                    }
                    restore_thread_item_tags(prev_thread_item, setOf(item_id), tag_token)
                    emit_toast(org.astermail.android.localized_api_error(context, it, context.getString(R.string.couldnt_remove_label)))
                },
            )
        }
    }

    fun apply_label_bulk(item_ids: List<String>, label_token: String, display_name: String) {
        val ids = item_ids.filter { it != DEMO_PHISH_ITEM_ID }
        if (ids.isEmpty()) return
        val id_set = ids.toSet()
        val prev_items = _inbox_state.value.items.filter { it.id in id_set }.associateBy { it.id }
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map {
                if (it.id in id_set) it.copy(labels = (it.labels + label_token).distinct()) else it
            },
        )
        viewModelScope.launch {
            val failed_ids = repository.add_label_bulk(ids, label_token)
            invalidate_caches(listOf("label:$label_token"))
            if (failed_ids.isEmpty()) {
                emit_toast(context.getString(R.string.added_to_label, display_name))
            } else {
                _inbox_state.value = _inbox_state.value.copy(
                    items = _inbox_state.value.items.map {
                        val prev = prev_items[it.id]
                        if (it.id in failed_ids && prev != null) it.copy(labels = prev.labels) else it
                    },
                )
                emit_toast(context.getString(R.string.couldnt_apply_label))
            }
        }
    }

    private fun apply_move_labels(id_set: Set<String>, folder_token: String, from_label: String?, moved_from_sent: Boolean?) {
        val next = { item: InboxItem ->
            val without = if (from_label != null && from_label != folder_token) item.labels - from_label else item.labels
            item.with_folder_membership((without + folder_token).distinct(), moved_from_sent)
        }
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map {
                if (it.id in id_set) next(it) else it
            },
        )
        val thread = _thread_state.value
        val thread_item = thread.item
        if (thread_item != null && thread_item.id in id_set) {
            _thread_state.value = thread.copy(item = next(thread_item))
        }
        patch_search_labels(
            _search_state.value.all_items.filter { it.id in id_set }.associate { it.id to next(it).labels },
        )
    }

    private fun patch_search_moved_from_sent(moved_by_id: Map<String, Boolean>) {
        val current = _search_state.value.all_items
        val next = current.map { item -> moved_by_id[item.id]?.let { item.with_moved_from_sent(it) } ?: item }
        if (next.indices.any { next[it] !== current[it] }) {
            _search_state.value = _search_state.value.copy(all_items = next)
        }
    }

    private fun revert_move_labels(items: List<InboxItem>) {
        if (items.isEmpty()) return
        val before = items.associateBy { it.id }
        val restore = { item: InboxItem ->
            before[item.id]?.let { previous ->
                item.copy(labels = previous.labels).with_moved_from_sent(previous.raw_item.moved_from_sent)
            } ?: item
        }
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map(restore),
        )
        val thread = _thread_state.value
        val thread_item = thread.item
        if (thread_item != null && thread_item.id in before) {
            _thread_state.value = thread.copy(item = restore(thread_item))
        }
        patch_search_labels(items.associate { it.id to it.labels })
    }

    fun move_to_folder_bulk(
        item_ids: List<String>,
        folder_token: String,
        display_name: String,
        with_undo: Boolean = false,
        from_sent_view: Boolean = _inbox_state.value.current_folder == "sent",
    ) {
        val ids = item_ids.filter { it != DEMO_PHISH_ITEM_ID }
        if (ids.isEmpty()) return
        val id_set = ids.toSet()
        val current_folder = _inbox_state.value.current_folder
        val tracks_sent_moves = repository.supports_sent_moves
        val moved_from_sent = if (tracks_sent_moves && from_sent_view) true else null
        val stays_visible = current_folder == "label:$folder_token" ||
            current_folder in all_mail_folder_ids ||
            (current_folder == "sent" && tracks_sent_moves && !from_sent_view)
        val previous = _inbox_state.value.items
        val removed_items = previous.filter { it.id in id_set }
        val search_before = _search_state.value.all_items.filter { it.id in id_set }
        val from_label = folder_label_token(current_folder)
        apply_move_labels(id_set, folder_token, from_label, moved_from_sent)
        if (moved_from_sent == true) {
            patch_search_moved_from_sent(
                search_before.filter { it.raw_item.item_type == "sent" }.associate { it.id to true },
            )
        }
        val move_steps = HashMap<String, Int>()
        removed_items.forEach { item ->
            if (item.is_read) return@forEach
            if (folder_token !in item.labels) move_steps[folder_token] = (move_steps[folder_token] ?: 0) + 1
            if (from_label != null && from_label != folder_token && from_label in item.labels) {
                move_steps[from_label] = (move_steps[from_label] ?: 0) - 1
            }
        }
        val stats_change = adjust_stats_for_removed(
            removed_items,
            StatsDelta(label_unread = move_steps.filterValues { it != 0 }),
        )
        if (!stays_visible) {
            _inbox_state.value = _inbox_state.value.copy(
                items = _inbox_state.value.items.filter { it.id !in id_set },
            )
            pending_removed_ids.addAll(ids)
            protect_removed(ids)
        }
        val affected_label_caches = removed_items.flatMap { it.labels }.map { "label:$it" }
        invalidate_caches_except_current(
            listOf("label:$folder_token", "inbox", current_folder) + affected_label_caches +
                listOfNotNull("sent".takeIf { tracks_sent_moves }),
        )
        viewModelScope.launch {
            try {
                val failed_ids = repository.move_to_folder_bulk(ids, folder_token, from_label, moved_from_sent)
                if (failed_ids.size < ids.size) confirm_stats_delta(stats_change) else revert_stats_delta(stats_change)
                if (failed_ids.isEmpty()) {
                    runCatching {
                        search_index_manager.add_label_token(ids, folder_token)
                        if (from_label != null && from_label != folder_token) {
                            search_index_manager.remove_label_token(ids, from_label)
                        }
                    }
                    val moved_message = context.getString(R.string.moved_to_folder, display_name)
                    if (with_undo) {
                        emit_toast_undo(moved_message, context.getString(R.string.undo)) {
                            undo_folder_move(
                                FolderMoveUndo(
                                    ids = ids,
                                    folder_token = folder_token,
                                    from_label = from_label,
                                    folder = current_folder,
                                    stays_visible = stays_visible,
                                    before = removed_items,
                                    search_before = search_before,
                                    stats_change = stats_change,
                                    from_sent_view = from_sent_view,
                                ),
                            )
                        }
                    } else {
                        emit_toast(moved_message)
                    }
                    load_stats(force = true)
                } else {
                    revert_move_labels(removed_items.filter { it.id in failed_ids })
                    patch_search_labels(
                        search_before.filter { it.id in failed_ids }.associate { it.id to it.labels },
                    )
                    if (!stays_visible) {
                        undo_local_restore(removed_items.filter { it.id in failed_ids })
                        patch_search_moved_from_sent(
                            search_before.filter { it.id in failed_ids }
                                .associate { it.id to it.raw_item.moved_from_sent },
                        )
                    }
                    if (failed_ids.size < ids.size) load_stats(force = true)
                    emit_toast(context.getString(R.string.failed_to_move_items))
                }
            } finally {
                pending_removed_ids.removeAll(id_set)
            }
        }
    }

    private data class FolderMoveUndo(
        val ids: List<String>,
        val folder_token: String,
        val from_label: String?,
        val folder: String,
        val stays_visible: Boolean,
        val before: List<InboxItem>,
        val search_before: List<InboxItem>,
        val stats_change: StatsChange? = null,
        val from_sent_view: Boolean = false,
    )

    private fun undo_folder_move(move: FolderMoveUndo) {
        val tracks_sent_moves = repository.supports_sent_moves
        val restores = folder_move_undo_restores(
            move.ids,
            move.search_before + move.before,
            move.from_label?.takeIf { it != move.folder_token },
            tracks_sent_moves,
            move.from_sent_view,
        )
        val strip_ids = folder_move_undo_strip_ids(
            move.ids,
            move.folder_token,
            (move.search_before + move.before).associate { it.id to it.labels },
        )
        val undo_change = undo_stats_delta(move.stats_change)
        revert_move_labels(move.before)
        patch_search_labels(move.search_before.associate { it.id to it.labels })
        if (!move.stays_visible) {
            undo_local_restore(move.before)
        }
        patch_search_moved_from_sent(move.search_before.associate { it.id to it.raw_item.moved_from_sent })
        protect_restored(move.ids)
        invalidate_caches_except_current(
            listOf("label:${move.folder_token}", "inbox", move.folder) +
                move.before.flatMap { it.labels }.map { "label:$it" } +
                listOfNotNull("sent".takeIf { tracks_sent_moves }),
        )
        viewModelScope.launch {
            val failed = mutableSetOf<String>()
            val strip: suspend () -> Unit = {
                if (strip_ids.isNotEmpty()) {
                    failed.addAll(repository.remove_label_bulk(strip_ids, move.folder_token))
                }
            }
            val restore: suspend () -> Unit = {
                folder_restore_steps(restores).forEach {
                    failed.addAll(repository.add_label_bulk(it.ids, it.label_token, it.moved_from_sent, it.include_thread))
                }
            }
            if (tracks_sent_moves) {
                restore()
                strip()
            } else {
                strip()
                restore()
            }
            runCatching {
                if (strip_ids.isNotEmpty()) search_index_manager.remove_label_token(strip_ids, move.folder_token)
                restores.forEach { search_index_manager.add_label_token(it.ids, it.label_token) }
            }
            if (failed.isNotEmpty()) emit_toast(context.getString(R.string.failed_to_move_items))
            confirm_stats_delta(undo_change)
            load_inbox(_inbox_state.value.current_folder, force = true)
            load_stats(force = true)

        }
    }

    fun remove_label_bulk(item_ids: List<String>, label_token: String, display_name: String) {
        val ids = item_ids.filter { it != DEMO_PHISH_ITEM_ID }
        if (ids.isEmpty()) return
        val id_set = ids.toSet()
        val prev_items = _inbox_state.value.items.filter { it.id in id_set }.associateBy { it.id }
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map {
                if (it.id in id_set) it.copy(labels = it.labels - label_token) else it
            },
        )
        viewModelScope.launch {
            val failed_ids = repository.remove_label_bulk(ids, label_token)
            invalidate_caches(listOf("label:$label_token"))
            if (failed_ids.isEmpty()) {
                emit_toast(context.getString(R.string.removed_from_label, display_name))
            } else {
                _inbox_state.value = _inbox_state.value.copy(
                    items = _inbox_state.value.items.map {
                        val prev = prev_items[it.id]
                        if (it.id in failed_ids && prev != null) it.copy(labels = prev.labels) else it
                    },
                )
                emit_toast(context.getString(R.string.couldnt_remove_label))
            }
        }
    }

    fun selection_toast_total(scope_selection: Boolean, folder: String): Int {
        if (!scope_selection) return 0
        val state = _inbox_state.value
        return scope_conversation_total(folder, state.current_folder, state.total, state.stats?.inbox ?: 0)
    }

    fun unsnooze_bulk(item_ids: List<String>, selection_total: Int = 0) {
        val ids = item_ids.filter { it != DEMO_PHISH_ITEM_ID }
        if (ids.isEmpty()) return
        viewModelScope.launch {
            val failed_ids = repository.unsnooze_bulk(ids).getOrElse { ids.toSet() }
            val ok_ids = ids.filter { it !in failed_ids }.toSet()
            if (ok_ids.isNotEmpty()) {
                if (snooze_keeps_row(_inbox_state.value.current_folder)) {
                    _inbox_state.value = _inbox_state.value.copy(
                        items = _inbox_state.value.items.filter { it.id !in ok_ids },
                    )
                }
                invalidate_caches(listOf("inbox", "snoozed"))
                load_stats(force = true)
            }
            if (failed_ids.isNotEmpty()) {
                refresh()
                emit_toast(context.getString(R.string.couldnt_unsnooze))
            } else {
                val count = scope_toast_count(ok_ids.size, selection_total)
                emit_toast(context.resources.getQuantityString(R.plurals.unsnoozed_count, count, count))
            }
        }
    }

    private fun reload_open_snoozed_list() {
        val folder = _inbox_state.value.current_folder
        if (snooze_keeps_row(folder)) load_inbox(folder, force = true)
    }

    private fun patch_thread_item_tag(ids: Set<String>, tag_token: String, add: Boolean): InboxItem? {
        val thread = _thread_state.value
        val item = thread.item?.takeIf { it.id in ids } ?: return null
        val new_tokens = if (add) (item.tag_tokens + tag_token).distinct() else item.tag_tokens - tag_token
        _thread_state.value = thread.copy(
            item = item.copy(
                tag_tokens = new_tokens,
                raw_item = item.raw_item.copy(tag_tokens = new_tokens),
            ),
        )
        return item
    }

    private fun with_reverted_tag(current: InboxItem, previous: InboxItem, tag_token: String): InboxItem {
        val tokens = org.astermail.android.labels.revert_tag_token(
            current.tag_tokens,
            previous.tag_tokens,
            tag_token,
        )
        return current.copy(
            tag_tokens = tokens,
            raw_item = current.raw_item.copy(tag_tokens = tokens),
        )
    }

    private fun restore_thread_item_tags(previous: InboxItem?, failed_ids: Set<String>, tag_token: String) {
        if (previous == null || previous.id !in failed_ids) return
        val thread = _thread_state.value
        val current = thread.item?.takeIf { it.id == previous.id } ?: return
        _thread_state.value = thread.copy(item = with_reverted_tag(current, previous, tag_token))
    }

    private fun conversation_ids_for(item_id: String): List<String> {
        val thread = _thread_state.value
        val loaded = _inbox_state.value.items
        val own = (thread.item?.takeIf { it.id == item_id } ?: loaded.find { it.id == item_id })
            ?: return listOf(item_id)
        val message_ids = if (thread.item?.id == item_id) thread.messages.map { it.id } else emptyList()
        return org.astermail.android.labels.conversation_item_ids(
            own = own.as_conversation_member(),
            loaded = loaded.map { it.as_conversation_member() },
            message_ids = message_ids,
        )
    }

    fun apply_tag_to_conversation(item_id: String, tag_token: String, display_name: String) {
        val ids = conversation_ids_for(item_id)
        if (ids.size <= 1) apply_tag(item_id, tag_token, display_name) else apply_tag_bulk(ids, tag_token, display_name)
    }

    fun remove_tag_from_conversation(item_id: String, tag_token: String, display_name: String) {
        val ids = conversation_ids_for(item_id)
        if (ids.size <= 1) remove_tag(item_id, tag_token, display_name) else remove_tag_bulk(ids, tag_token, display_name)
    }

    fun apply_tag_bulk(item_ids: List<String>, tag_token: String, display_name: String) {
        val ids = item_ids.filter { it != DEMO_PHISH_ITEM_ID }
        if (ids.isEmpty()) return
        val id_set = ids.toSet()
        val prev_items = _inbox_state.value.items.filter { it.id in id_set }.associateBy { it.id }
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map {
                if (it.id in id_set) {
                    val new_tokens = (it.tag_tokens + tag_token).distinct()
                    it.copy(
                        tag_tokens = new_tokens,
                        raw_item = it.raw_item.copy(tag_tokens = new_tokens),
                    )
                } else it
            },
        )
        val prev_thread_item = patch_thread_item_tag(id_set, tag_token, add = true)
        patch_cached_tag_tokens(id_set, tag_token)
        val prev_search_tags = patch_search_tags(id_set, tag_token, add = true)
        id_set.forEach { set_tag_override(it, tag_token, true) }
        viewModelScope.launch {
            val failed_ids = repository.add_tag_bulk(ids, tag_token)
            invalidate_caches(listOf("tag:$tag_token"))
            (id_set - failed_ids.toSet()).forEach { confirm_tag_override(it, tag_token, true) }
            if (failed_ids.isEmpty()) {
                emit_toast(context.getString(R.string.added_to_label, display_name))
            } else {
                failed_ids.forEach { clear_tag_override(it, tag_token) }
                restore_thread_item_tags(prev_thread_item, failed_ids, tag_token)
                patch_cached_tag_tokens(failed_ids.toSet(), tag_token, add = false)
                restore_search_tags(prev_search_tags, failed_ids, tag_token)
                _inbox_state.value = _inbox_state.value.copy(
                    items = _inbox_state.value.items.map {
                        val prev = prev_items[it.id]
                        if (it.id in failed_ids && prev != null) with_reverted_tag(it, prev, tag_token) else it
                    },
                )
                emit_toast(context.getString(R.string.couldnt_apply_label))
            }
        }
    }

    fun remove_tag_bulk(item_ids: List<String>, tag_token: String, display_name: String) {
        val ids = item_ids.filter { it != DEMO_PHISH_ITEM_ID }
        if (ids.isEmpty()) return
        val id_set = ids.toSet()
        val prev_items = _inbox_state.value.items.filter { it.id in id_set }.associateBy { it.id }
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map {
                if (it.id in id_set) {
                    val new_tokens = it.tag_tokens - tag_token
                    it.copy(
                        tag_tokens = new_tokens,
                        raw_item = it.raw_item.copy(tag_tokens = new_tokens),
                    )
                } else it
            },
        )
        val prev_thread_item = patch_thread_item_tag(id_set, tag_token, add = false)
        patch_cached_tag_tokens(id_set, tag_token, add = false)
        val prev_search_tags = patch_search_tags(id_set, tag_token, add = false)
        id_set.forEach { set_tag_override(it, tag_token, false) }
        viewModelScope.launch {
            val failed_ids = repository.remove_tag_bulk(ids, tag_token)
            invalidate_caches(listOf("tag:$tag_token"))
            (id_set - failed_ids.toSet()).forEach { confirm_tag_override(it, tag_token, false) }
            if (failed_ids.isEmpty()) {
                emit_toast(context.getString(R.string.removed_from_label, display_name))
            } else {
                failed_ids.forEach { clear_tag_override(it, tag_token) }
                restore_thread_item_tags(prev_thread_item, failed_ids, tag_token)
                patch_cached_tag_tokens(failed_ids.toSet(), tag_token)
                restore_search_tags(prev_search_tags, failed_ids, tag_token)
                _inbox_state.value = _inbox_state.value.copy(
                    items = _inbox_state.value.items.map {
                        val prev = prev_items[it.id]
                        if (it.id in failed_ids && prev != null) with_reverted_tag(it, prev, tag_token) else it
                    },
                )
                emit_toast(context.getString(R.string.couldnt_remove_label))
            }
        }
    }

    fun star_bulk(item_ids: List<String>, selection_total: Int = 0) {
        val ids = item_ids.filter { it != DEMO_PHISH_ITEM_ID }
        if (ids.isEmpty()) return
        val id_set = ids.toSet()
        val targets = (
            _inbox_state.value.items +
                _search_state.value.all_items +
                listOfNotNull(_thread_state.value.item)
            ).filter { it.id in id_set }.distinctBy { it.id }
        if (targets.isEmpty()) return
        val new_starred = targets.any { !it.is_starred }
        val previous_overrides = ids.associateWith { star_overrides[it] }
        val previous_starred_cache = folder_cache["starred"]
        ids.forEach { star_overrides[it] = new_starred }
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map {
                if (it.id in id_set) it.copy(is_starred = new_starred) else it
            },
        )
        _search_state.value = _search_state.value.copy(
            all_items = _search_state.value.all_items.map {
                if (it.id in id_set) it.copy(is_starred = new_starred) else it
            },
        )
        val starred_thread = _thread_state.value
        if (starred_thread.item != null && starred_thread.item.id in id_set) {
            _thread_state.value = starred_thread.copy(
                item = starred_thread.item.copy(is_starred = new_starred),
            )
        }
        val current_folder = _inbox_state.value.current_folder
        val updated_cache = folder_cache.mapValues { (folder, cached) ->
            when {
                folder == current_folder -> cached
                folder == "starred" && !new_starred ->
                    cached.copy(items = cached.items.filter { it.id !in id_set })
                else -> cached.copy(items = cached.items.map {
                    if (it.id in id_set) it.copy(is_starred = new_starred) else it
                })
            }
        }
        folder_cache.putAll(updated_cache)
        if (new_starred) invalidate_caches(listOf("starred"))
        val raw_by_id = targets.associate { it.id to it.raw_item }
        viewModelScope.launch {
            val failed = repository.star_bulk(ids, new_starred, ids.map { raw_by_id[it] }).isFailure
            if (failed) {
                previous_overrides.forEach { (id, previous) ->
                    if (previous == null) star_overrides.remove(id) else star_overrides[id] = previous
                }
                _inbox_state.value = _inbox_state.value.copy(
                    items = _inbox_state.value.items.map {
                        if (it.id in id_set) it.copy(is_starred = !new_starred) else it
                    },
                )
                _search_state.value = _search_state.value.copy(
                    all_items = _search_state.value.all_items.map {
                        if (it.id in id_set) it.copy(is_starred = !new_starred) else it
                    },
                )
                val restored_cache = folder_cache.mapValues { (folder, cached) ->
                    if (folder == "starred") {
                        previous_starred_cache ?: cached
                    } else {
                        cached.copy(items = cached.items.map {
                            if (it.id in id_set) it.copy(is_starred = !new_starred) else it
                        })
                    }
                }
                folder_cache.putAll(restored_cache)
                val reverted_thread = _thread_state.value
                if (reverted_thread.item != null && reverted_thread.item.id in id_set) {
                    _thread_state.value = reverted_thread.copy(
                        item = reverted_thread.item.copy(is_starred = !new_starred),
                    )
                }
                emit_toast(context.getString(R.string.failed_to_update_selection))
            } else {
                val count = scope_toast_count(ids.size, selection_total)
                emit_toast(
                    if (new_starred) context.resources.getQuantityString(R.plurals.starred_count, count, count)
                    else context.resources.getQuantityString(R.plurals.unstarred_count, count, count),
                )
            }
        }
    }

    fun snooze_bulk(item_ids: List<String>, snoozed_until_iso: String, label: String) {
        val ids = item_ids.filter { it != DEMO_PHISH_ITEM_ID }
        if (ids.isEmpty()) return
        val id_set = ids.toSet()
        val keeps_row = snooze_keeps_row(_inbox_state.value.current_folder)
        val removed_items = if (keeps_row) emptyList() else _inbox_state.value.items.filter { it.id in id_set }
        if (!keeps_row) {
            _inbox_state.value = _inbox_state.value.copy(
                items = _inbox_state.value.items.filter { it.id !in id_set },
            )
        }
        val stats_change = if (keeps_row) null else adjust_stats_for_removed(removed_items)
        if (!keeps_row) {
            pending_removed_ids.addAll(ids)
            protect_removed(ids)
        }
        viewModelScope.launch {
            var resync = false
            try {
                val outcome = repository.snooze_bulk(ids, snoozed_until_iso).getOrElse {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    MailRepository.SnoozeBulkOutcome(failed_ids = id_set)
                }
                val failed_set = outcome.failed_ids
                if (failed_set.size < ids.size) confirm_stats_delta(stats_change) else revert_stats_delta(stats_change)
                if (failed_set.size < ids.size) {
                    invalidate_caches(listOf("inbox", "snoozed"))
                    load_stats(force = true)
                }
                if (failed_set.isNotEmpty() || outcome.skipped > 0) {
                    undo_local_restore(removed_items.filter { it.id in failed_set })
                    resync = outcome.skipped > 0
                    emit_toast(context.getString(R.string.couldnt_snooze))
                } else {
                    reload_open_snoozed_list()
                    emit_toast(context.getString(R.string.snoozed_until, label))
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                revert_stats_delta(stats_change)
                undo_local_restore(removed_items)
                emit_toast(context.getString(R.string.couldnt_snooze))
            } finally {
                pending_removed_ids.removeAll(id_set)
            }

            if (resync) {
                clear_removal_protection(id_set)
                refresh()
            }
        }
    }

    fun mark_unread_bulk(item_ids: List<String>) {
        if (item_ids.isEmpty()) return
        item_ids.forEach { cancel_opened_mail(it) }
        val sequence = stamp_read_sequence(item_ids)
        val prior_reads = snapshot_read_states(item_ids)
        adjust_stats_unread(inbox_unread_delta(prior_reads, false))
        note_read_flips(prior_reads, false)
        item_ids.forEach { read_overrides[it] = false }
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map {
                if (it.id in item_ids) it.copy(is_read = false) else it
            },
        )
        folder_cache.replaceAll { _, cached ->
            cached.copy(items = cached.items.map {
                if (it.id in item_ids) it.copy(is_read = false) else it
            })
        }
        _search_state.value = _search_state.value.copy(
            all_items = _search_state.value.all_items.map {
                if (it.id in item_ids) it.copy(is_read = false) else it
            },
        )
        val thread = _thread_state.value
        if (thread.item != null && thread.item.id in item_ids) {
            _thread_state.value = thread.copy(item = thread.item.copy(is_read = false))
        }
        invalidate_caches(listOf("starred"))
        val gen = account_generation
        viewModelScope.launch {
            val result = read_write_lock.withLock {
                val live = current_read_ids(item_ids, sequence)
                if (live.isEmpty()) return@launch
                persist_read_state(live, false)
                repository.mark_unread_bulk(live)
            }
            if (gen != account_generation) return@launch
            val live = current_read_ids(item_ids, sequence)
            result.fold(
                onSuccess = {
                    settle_read_flips(live, false)
                    persist_read_state(live, false)
                    emit_toast(context.resources.getQuantityString(R.plurals.marked_unread_count, item_ids.size, item_ids.size))
                },
                onFailure = {
                    revert_read_override_batch(item_ids, prior_reads, sequence, false)
                    emit_toast(context.getString(R.string.failed_mark_read))
                },
            )
        }
    }

    private fun snapshot_read_states(item_ids: List<String>): Map<String, Boolean> {
        val id_set = item_ids.toHashSet()
        val prior = HashMap<String, Boolean>()
        _inbox_state.value.items.forEach { if (it.id in id_set && it.id !in prior) prior[it.id] = it.is_read }
        folder_cache.values.forEach { cached ->
            cached.items.forEach { if (it.id in id_set && it.id !in prior) prior[it.id] = it.is_read }
        }
        _search_state.value.all_items.forEach { if (it.id in id_set && it.id !in prior) prior[it.id] = it.is_read }
        return prior
    }

    private fun count_label(n: Int, singular: String, plural: String): String {
        return if (n == 1) singular else "$n $plural"
    }

    private fun adjust_stats_for_removed(removed_items: List<InboxItem>, extra: StatsDelta = StatsDelta()): StatsChange? {
        stats_dirty_until = System.currentTimeMillis() + STATS_DIRTY_MS
        return begin_stats_delta(StatsDelta(unread = -inbox_unread_removed(removed_items)) + extra)
    }


    private fun patch_search_tags(ids: Set<String>, tag_token: String, add: Boolean): Map<String, List<String>> {
        val current = _search_state.value.all_items
        val previous = current.filter { it.id in ids }.associate { it.id to it.tag_tokens }
        val next = with_tag_token(current, ids, tag_token, add)
        if (next !== current) _search_state.value = _search_state.value.copy(all_items = next)
        return previous
    }

    private fun restore_search_tags(
        previous: Map<String, List<String>>,
        ids: Collection<String>,
        tag_token: String,
    ) {
        val wanted = ids.toSet()
        val current = _search_state.value.all_items
        val reverted = current.filter { it.id in wanted }.mapNotNull { item ->
            previous[item.id]?.let { tokens ->
                item.id to org.astermail.android.labels.revert_tag_token(item.tag_tokens, tokens, tag_token)
            }
        }.toMap()
        val next = with_restored_tag_tokens(current, reverted)
        if (next !== current) _search_state.value = _search_state.value.copy(all_items = next)
    }

    private fun patch_search_labels(labels_by_id: Map<String, List<String>>) {
        val current = _search_state.value.all_items
        val next = with_folder_labels(current, labels_by_id)
        if (next !== current) _search_state.value = _search_state.value.copy(all_items = next)
    }

    private fun patch_cached_tag_tokens(ids: Set<String>, tag_token: String, add: Boolean = true) {
        if (ids.isNotEmpty()) {
            viewModelScope.launch {
                runCatching {
                    if (add) search_index_manager.add_tag_token(ids.toList(), tag_token)
                    else search_index_manager.remove_tag_token(ids.toList(), tag_token)
                }
            }
        }
        val current_folder = _inbox_state.value.current_folder
        val updated = folder_cache.mapValues { (folder, cached) ->
            if (folder == current_folder) cached
            else cached.copy(
                items = cached.items.map {
                    if (it.id !in ids) it
                    else {
                        val new_tokens =
                            if (add) (it.tag_tokens + tag_token).distinct()
                            else it.tag_tokens.filter { token -> token != tag_token }
                        it.copy(
                            tag_tokens = new_tokens,
                            raw_item = it.raw_item.copy(tag_tokens = new_tokens),
                        )
                    }
                },
            )
        }
        folder_cache.putAll(updated)
    }

    private fun invalidate_caches(folders: List<String>) {
        folders.forEach {
            folder_cache.remove(it)
            folder_cache_time.remove(it)
        }
    }

    private fun invalidate_caches_except_current(folders: List<String>) {
        val current = _inbox_state.value.current_folder
        invalidate_caches(folders.filter { it != current })
        if (folder_cache_time.containsKey(current) && read_filter_allows_cache_write(_inbox_state.value.read_filter)) {
            folder_cache[current] = _inbox_state.value
        }
    }

    private fun lookup_raw_items(item_ids: List<String>): List<org.astermail.android.api.mail.MailItem?> {
        val all_items = _inbox_state.value.items +
            folder_cache.values.flatMap { it.items }
        val thread_item = _thread_state.value.item
        return item_ids.map { id ->
            all_items.find { it.id == id }?.raw_item
                ?: thread_item?.takeIf { it.id == id }?.raw_item
        }
    }

    private fun archived_message(count: Int, message_scope: Boolean): String =
        archived_action_message(context, count, message_scope)

    private fun trashed_message(count: Int, message_scope: Boolean): String =
        trashed_action_message(context, count, message_scope)

    fun archive(
        item_ids: List<String>,
        thread_count: Int = 1,
        message_scope: Boolean = false,
        from_folder_view: Boolean = true,
    ) {
        val had_demo = DEMO_PHISH_ITEM_ID in item_ids
        @Suppress("NAME_SHADOWING") val item_ids = handle_demo_in(item_ids)
        if (item_ids.isEmpty()) {
            if (had_demo) emit_toast(archived_message(1, message_scope))
            return
        }
        val previous = _inbox_state.value.items
        val target_items = previous.filter_in_ids(item_ids)
        val source_label = if (from_folder_view) archive_source_label(previous, target_items) else null
        val keeps_archived = source_label == null && folder_keeps_archived(_inbox_state.value.current_folder)
        val removed_items = if (keeps_archived) emptyList() else target_items
        val raw_items = lookup_raw_items(item_ids)
        val thread_tokens = if (message_scope) emptyList() else conversation_thread_tokens(item_ids)
        if (keeps_archived) {
            set_archived_in_view(item_ids, true)
        } else {
            _inbox_state.value = _inbox_state.value.copy(
                items = previous.filter_not_in_ids(item_ids),
            )
        }
        val stats_change = adjust_stats_for_removed(target_items, label_unread_leaving(source_label, target_items))
        val search_removed = flag_search_items(item_ids) { it.copy(is_archived = true) }
        drop_from_other_lists("archive", item_ids)
        if (!keeps_archived) {
            pending_removed_ids.addAll(item_ids)
            protect_removed(item_ids)
        }
        val affected_label_caches = target_items.flatMap { it.labels }.map { "label:$it" }
        val affected_tag_caches = target_items.flatMap { it.tag_tokens }.map { "tag:$it" }
        invalidate_caches_except_current(listOf("archive", "inbox", "starred", "snoozed") + all_mail_folder_ids + affected_label_caches + affected_tag_caches)
        val archive_key = batch_action_key("archive", message_scope)
        var archive_job: kotlinx.coroutines.Job? = null
        accumulate_batch_action(
            action_key = archive_key,
            thread_count = thread_count,
            message_fn = { n -> archived_message(n, message_scope) },
            undo_label = context.getString(R.string.undo),
        ) { prev_undo ->
            {
                prev_undo?.invoke()
                if (keeps_archived) set_archived_in_view(item_ids, false)
                undo_restore(
                    removed_items = removed_items,
                    search_removed = search_removed,
                    item_ids = item_ids,
                    reindex = { search_index_manager.mark_unarchived(it) },
                    restore = { ids ->
                        repository.unarchive(ids, lookup_raw_items(ids), thread_tokens)
                        source_label?.let { return_to_archive_source(ids, it, message_scope, target_items) }
                    },
                    pending = archive_job,
                    stats_change = stats_change,
                )
            }
        }
        archive_job = viewModelScope.launch {
            try {
                repository.archive(item_ids, raw_items, thread_tokens).fold(
                    onSuccess = {
                        confirm_stats_delta(stats_change)
                        runCatching { search_index_manager.mark_archived(item_ids) }
                        val left_folder = source_label == null || leave_archive_source(item_ids, source_label, message_scope)
                        load_stats()
                        if (!left_folder) {
                            pending_removed_ids.removeAll(item_ids.toSet())
                            refresh()
                        }
                    },
                    onFailure = { t ->
                        if (BuildConfig.DEBUG) android.util.Log.w("MailVM", "archive failed", t)
                        revert_stats_delta(stats_change)
                        clear_batch_action(archive_key)
                        if (keeps_archived) set_archived_in_view(item_ids, false)
                        undo_local_restore(removed_items)
                        reload_lists_missing(item_ids)
                        undo_search_restore(search_removed)
                        emit_toast(context.getString(R.string.failed_to_archive))
                    },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                if (BuildConfig.DEBUG) android.util.Log.w("MailVM", "archive threw", t)
                revert_stats_delta(stats_change)
                clear_batch_action(archive_key)
                if (keeps_archived) set_archived_in_view(item_ids, false)
                undo_local_restore(removed_items)
                reload_lists_missing(item_ids)
                undo_search_restore(search_removed)
                emit_toast(context.getString(R.string.failed_to_archive))
            } finally {
                pending_removed_ids.removeAll(item_ids.toSet())
            }
        }
    }

    private fun archive_source_label(listed: List<InboxItem>, targets: List<InboxItem>): String? {
        val token = folder_label_token(_inbox_state.value.current_folder) ?: return null
        val open_id = _thread_state.value.item?.id
        return token.takeIf { targets.isNotEmpty() || (open_id != null && listed.any { it.id == open_id }) }
    }

    private fun label_unread_leaving(label_token: String?, items: List<InboxItem>): StatsDelta {
        val unread = items.count { !it.is_read }
        if (label_token == null || unread == 0) return StatsDelta()
        return StatsDelta(label_unread = mapOf(label_token to -unread))
    }

    private suspend fun leave_archive_source(ids: List<String>, label_token: String, message_scope: Boolean): Boolean {
        val left = if (message_scope) {
            ids.map { repository.remove_label_from_item(it, label_token).isSuccess }.all { it }
        } else {
            repository.remove_label_bulk(ids, label_token).isEmpty()
        }
        invalidate_caches(listOf("archive", "label:$label_token"))
        return left
    }

    private suspend fun return_to_archive_source(
        ids: List<String>,
        label_token: String,
        message_scope: Boolean,
        before: List<InboxItem>,
    ) {
        val tracks_sent_moves = repository.supports_sent_moves
        val moved_ids = if (tracks_sent_moves) {
            before.filter { it.is_moved_out_of_sent }.mapTo(HashSet()) { it.id }
        } else {
            emptySet<String>()
        }
        val restores = ids.groupBy { if (it in moved_ids) true else null }
            .map { (moved_from_sent, group) -> folder_restore(label_token, moved_from_sent, group) }
        if (message_scope) {
            restores.forEach { restore ->
                restore.ids.forEach { repository.add_label_to_item(it, label_token, restore.moved_from_sent) }
            }
        } else {
            folder_restore_steps(restores).forEach {
                repository.add_label_bulk(it.ids, label_token, it.moved_from_sent, it.include_thread)
            }
        }
        invalidate_caches(listOf("archive", "label:$label_token"))
    }

    private fun full_thread_targets(item_ids: Set<String>): Map<String, List<String>> {
        if (item_ids.isEmpty() || !repository.is_conversation_grouping_enabled) return emptyMap()
        val known = _inbox_state.value.items +
            folder_cache.values.flatMap { it.items } +
            _search_state.value.all_items
        val by_token = LinkedHashMap<String, LinkedHashMap<String, InboxItem>>()
        known.forEach { item ->
            val token = item.thread_token
            if (token.isNullOrBlank() || token == item.id) return@forEach
            by_token.getOrPut(token) { LinkedHashMap() }[item.id] = item
        }
        val targets = LinkedHashMap<String, List<String>>()
        by_token.forEach { (token, items) ->
            val ids = items.keys
            if (ids.none { it in item_ids }) return@forEach
            if (!item_ids.containsAll(ids)) return@forEach
            val claimed = items.values.maxOf { it.thread_message_count }
            if (claimed <= ids.size) return@forEach
            targets[token] = ids.toList()
        }
        return targets
    }

    data class BlockedSenderMatches(val ids: List<String>, val sender_emails: List<String>, val index_complete: Boolean)

    suspend fun find_blocked_sender_messages(
        target: org.astermail.android.settings.NormalizedSender,
    ): BlockedSenderMatches {
        val indexed = runCatching { search_index_manager.get_cached_items() }.getOrDefault(emptyList())
        val memory = _inbox_state.value.items +
            folder_cache.values.flatMap { it.items } +
            _search_state.value.all_items
        val candidates = indexed.map {
            org.astermail.android.settings.BlockTrashCandidate(it.id, it.sender_email, it.is_trashed)
        } + memory.map {
            org.astermail.android.settings.BlockTrashCandidate(it.id, it.sender_email, it.is_trashed)
        }
        val trashed_ids = candidates.filter { it.is_trashed }.map { it.id }.toHashSet()
        val ids = org.astermail.android.settings.select_block_trash_ids(candidates, target)
            .filter { it !in trashed_ids && it !in pending_removed_ids }
        val id_set = ids.toHashSet()
        val sender_emails = candidates.asSequence()
            .filter { it.id in id_set }
            .mapNotNull { org.astermail.android.settings.normalize_block_sender(it.sender_email)?.value }
            .distinct()
            .toList()
        return BlockedSenderMatches(ids, sender_emails, search_index_manager.is_index_complete())
    }

    fun apply_block_follow_up(
        target: org.astermail.android.settings.NormalizedSender,
        move_to_trash: Boolean,
        report_spam: Boolean,
    ) {
        if (!move_to_trash && !report_spam) return
        viewModelScope.launch {
            val matches = find_blocked_sender_messages(target)
            if (move_to_trash && matches.ids.isNotEmpty()) {
                trash_items(matches.ids, thread_count = matches.ids.size, message_scope = true)
            }
            if (report_spam) {
                val emails = if (target.is_domain) matches.sender_emails else listOf(target.value)
                if (emails.isNotEmpty()) repository.report_spam_senders(emails)
            }
        }
    }

    fun trash(all_item_ids: List<String>, thread_count: Int = 1, message_scope: Boolean = false) {
        val known = item_index(all_item_ids.toHashSet())
        val (draft_ids, other_ids) = all_item_ids.partition { id ->
            is_local_draft_id(id) || known[id]?.raw_item?.item_type == "draft"
        }
        delete_draft_items(draft_ids)
        trash_items(other_ids, (thread_count - draft_ids.size).coerceAtLeast(1), message_scope)
    }

    private fun trash_items(all_item_ids: List<String>, thread_count: Int, message_scope: Boolean) {
        val target_ids = all_item_ids
        val had_demo = DEMO_PHISH_ITEM_ID in target_ids
        val item_ids = handle_demo_in(target_ids)
        if (item_ids.isEmpty()) {
            if (had_demo) emit_toast(trashed_message(1, message_scope))
            return
        }
        val previous = _inbox_state.value.items
        val removed_items = previous.filter_in_ids(item_ids)
        val raw_items = lookup_raw_items(item_ids)
        val thread_targets = if (message_scope) emptyMap() else full_thread_targets(item_ids.toSet())
        val thread_tokens = thread_targets.keys.toList()
        val thread_covered_ids = thread_targets.values.flatten().toSet()
        _inbox_state.value = _inbox_state.value.copy(
            items = previous.filter_not_in_ids(item_ids),
        )
        val thread_before = take_messages_out_of_thread(item_ids, message_scope)
        val trashed_units = message_units(removed_items, message_scope)
        val stats_change = adjust_stats_for_removed(
            removed_items,
            StatsDelta(
                trash = trashed_units,
                spam = if (_inbox_state.value.current_folder == "spam") -trashed_units else 0,
                label_unread = label_unread_steps(removed_items, -1),
            ),
        )
        val search_removed = flag_search_items(item_ids) { it.copy(is_trashed = true) }
        drop_from_other_lists("trash", item_ids)
        pending_removed_ids.addAll(item_ids)
        protect_removed(item_ids)
        invalidate_caches_except_current(listOf("trash", "inbox"))
        val trash_key = batch_action_key("trash", message_scope)
        var trash_job: kotlinx.coroutines.Job? = null
        accumulate_batch_action(
            action_key = trash_key,
            thread_count = thread_count,
            message_fn = { n -> trashed_message(n, message_scope) },
            undo_label = context.getString(R.string.undo),
        ) { prev_undo ->
            {
                prev_undo?.invoke()
                put_messages_back_in_thread(thread_before, item_ids)
                undo_restore(
                    removed_items = removed_items,
                    search_removed = search_removed,
                    item_ids = item_ids,
                    reindex = { search_index_manager.mark_restored(it) },
                    restore = { repository.restore_trash(it) },
                    pending = trash_job,
                    stats_change = stats_change,
                )
            }
        }
        trash_job = viewModelScope.launch {
            try {
                repository.trash(item_ids, raw_items, thread_tokens, thread_covered_ids).fold(
                    onSuccess = {
                        confirm_stats_delta(stats_change)
                        runCatching { search_index_manager.mark_trashed(item_ids) }
                        load_stats()
                    },
                    onFailure = {
                        revert_stats_delta(stats_change)
                        clear_batch_action(trash_key)
                        undo_local_restore(removed_items)
                        reload_lists_missing(item_ids)
                        put_messages_back_in_thread(thread_before, item_ids)
                        undo_search_restore(search_removed)
                        emit_toast(context.getString(R.string.failed_to_trash))
                    },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                revert_stats_delta(stats_change)
                clear_batch_action(trash_key)
                undo_local_restore(removed_items)
                reload_lists_missing(item_ids)
                put_messages_back_in_thread(thread_before, item_ids)
                undo_search_restore(search_removed)
                emit_toast(context.getString(R.string.failed_to_trash))
            } finally {
                pending_removed_ids.removeAll(item_ids.toSet())
            }
        }
    }

    fun thread_token_for(email_id: String): String? = repository.thread_token_for(email_id)

    suspend fun load_thread_draft(thread_token: String): InboxItem? =
        repository.fetch_thread_draft(thread_token)

    val draft_changes: kotlinx.coroutines.flow.Flow<Any>
        get() = kotlinx.coroutines.flow.merge(repository.draft_changes, repository.send_result_events)

    fun end_draft_session(session_id: String) {
        repository.end_draft_session(session_id)
    }

    suspend fun claim_draft_session_for_send(session_id: String, fallback_draft_id: String): String? =
        repository.claim_draft_session_for_send(session_id, fallback_draft_id)

    fun reopen_draft_session(session_id: String, draft_id: String?) {
        repository.reopen_draft_session(session_id, draft_id)
    }

    fun discard_sent_draft(draft_id: String, session_id: String? = null) {
        val counted = repository.server_draft_id_for(draft_id, session_id) != null
        val stats_change = if (counted) begin_stats_delta(StatsDelta(drafts = -1)) else null
        val pending = repository.discard_sent_draft(draft_id, session_id)
        viewModelScope.launch {
            if (runCatching { pending.await() }.getOrDefault(false)) {
                confirm_stats_delta(stats_change)
                runCatching { invalidate_caches(listOf("drafts")) }
                runCatching { load_stats() }
            } else {
                revert_stats_delta(stats_change)
            }
        }
    }

    fun delete_thread_draft(draft_id: String, on_done: (Boolean) -> Unit) {
        val counted = repository.server_draft_id_for(draft_id) != null
        val stats_change = if (counted) begin_stats_delta(StatsDelta(drafts = -1)) else null
        viewModelScope.launch {
            val ok = repository.delete_draft(draft_id).isSuccess
            if (ok) {
                confirm_stats_delta(stats_change)
                load_stats()
                emit_toast(context.resources.getQuantityString(R.plurals.draft_deleted, 1, 1))
            } else {
                revert_stats_delta(stats_change)
                emit_toast(context.getString(R.string.failed_to_delete_draft))
            }
            on_done(ok)
        }
    }

    private fun delete_draft_items(item_ids: List<String>) {
        if (item_ids.isEmpty()) return
        val id_set = item_ids.toHashSet()
        val gen = account_generation
        val previous = _inbox_state.value.items
        val removed_items = previous.filter { it.id in id_set }
        _inbox_state.value = _inbox_state.value.copy(
            items = previous.filter { it.id !in id_set },
        )
        val counted_drafts = id_set.mapNotNullTo(HashSet()) { repository.server_draft_id_for(it) }.size
        val stats_change = begin_stats_delta(StatsDelta(drafts = -counted_drafts))
        pending_removed_ids.addAll(id_set)
        protect_removed(id_set, "drafts")
        val search_removed = remove_search_items(item_ids)
        fun restore_drafts() {
            revert_stats_delta(stats_change)
            pending_removed_ids.removeAll(id_set)
            clear_removal_protection(id_set)
            undo_local_restore(removed_items)
            undo_search_restore(search_removed)
        }

        val phase = java.util.concurrent.atomic.AtomicInteger(DRAFT_DISCARD_PENDING)
        val go = kotlinx.coroutines.CompletableDeferred<Unit>()
        val deletion = repository.durable_async {
            kotlinx.coroutines.withTimeoutOrNull(DRAFT_DISCARD_MAX_WAIT_MS) { go.await() }
            if (!phase.compareAndSet(DRAFT_DISCARD_PENDING, DRAFT_DISCARD_STARTED)) return@durable_async null
            item_ids.map { id ->
                if (gen != account_generation) return@durable_async null
                repository.delete_draft(id).isSuccess
            }.all { it }
        }
        _toast_events.tryEmit(
            ToastEvent(
                message = context.resources.getQuantityString(R.plurals.draft_deleted, item_ids.size, item_ids.size),
                undo_label = context.getString(R.string.undo),
                on_undo = {
                    if (gen == account_generation && phase.compareAndSet(DRAFT_DISCARD_PENDING, DRAFT_DISCARD_UNDONE)) {
                        go.complete(Unit)
                        restore_drafts()
                    }
                },
                on_timeout = { go.complete(Unit) },
            ),
        )
        viewModelScope.launch {
            try {
                val result = deletion.await()
                if (gen != account_generation) return@launch
                when (result) {
                    true -> {
                        confirm_stats_delta(stats_change)
                        load_stats()
                    }
                    false -> {
                        restore_drafts()
                        emit_toast(context.getString(R.string.failed_to_delete_draft))
                    }
                    null -> Unit
                }
            } finally {
                if (gen == account_generation) pending_removed_ids.removeAll(id_set)
            }
        }
    }

    private fun conversation_thread_tokens(item_ids: Collection<String>): List<String> {
        if (item_ids.isEmpty() || !repository.is_conversation_grouping_enabled) return emptyList()
        val ids = item_ids.toHashSet()
        val known = _inbox_state.value.items +
            folder_cache.values.flatMap { it.items } +
            _search_state.value.all_items +
            listOfNotNull(_thread_state.value.item)
        return known
            .filter { it.id in ids && it.thread_message_count > 1 }
            .mapNotNull { it.thread_token?.takeIf { token -> token.isNotBlank() } }
            .distinct()
    }

    fun mark_spam(
        item_ids: List<String>,
        thread_count: Int = 1,
        sender_emails_hint: List<String> = emptyList(),
        toast_res: Int = R.string.reported_as_spam,
        on_undo: () -> Unit = {},
        reported_count: Int? = null,
        message_scope: Boolean = false,
    ) {
        val had_demo = DEMO_PHISH_ITEM_ID in item_ids
        @Suppress("NAME_SHADOWING")
        val item_ids = without_system_ids(handle_demo_in(item_ids), known_system_ids(item_ids))
        if (item_ids.isEmpty()) {
            if (had_demo) emit_toast(context.getString(toast_res))
            return
        }
        val previous = _inbox_state.value.items
        val removed_items = previous.filter_in_ids(item_ids)
        val from_archive = _inbox_state.value.current_folder == "archive"
        val archived_ids = removed_items.filter { it.is_archived || from_archive }.map { it.id }
        val raw_items = lookup_raw_items(item_ids)
        val thread_tokens = if (message_scope) emptyList() else conversation_thread_tokens(item_ids)
        _inbox_state.value = _inbox_state.value.copy(
            items = previous.filter_not_in_ids(item_ids),
        )
        val thread_before = take_messages_out_of_thread(item_ids, message_scope)
        val stats_change = adjust_stats_for_removed(
            removed_items,
            StatsDelta(spam = if (_inbox_state.value.current_folder == "spam") 0 else message_units(removed_items, message_scope)),
        )
        val search_removed = flag_search_items(item_ids) { it.copy(is_spam = true) }
        drop_from_other_lists("mark_spam", item_ids)
        pending_removed_ids.addAll(item_ids)
        protect_removed(item_ids)
        invalidate_caches_except_current(listOf("spam", "inbox"))
        viewModelScope.launch {
            try {
                val sender_emails = (removed_items.map { it.sender_email } + sender_emails_hint)
                    .filter { it.isNotBlank() }
                    .distinct()
                repository.mark_spam(item_ids, raw_items, thread_tokens).fold(
                    onSuccess = {
                        confirm_stats_delta(stats_change)
                        runCatching { search_index_manager.mark_spam(item_ids) }
                        val report_job =
                            viewModelScope.launch { repository.report_spam_senders(sender_emails) }
                        emit_toast_undo(
                            report_toast_message(toast_res, reported_count),
                            context.getString(R.string.undo),
                        ) {
                            on_undo()
                            put_messages_back_in_thread(thread_before, item_ids)
                            undo_restore(
                                removed_items = removed_items,
                                search_removed = search_removed,
                                item_ids = item_ids,
                                reindex = { ids ->
                                    search_index_manager.mark_unspam(ids)
                                    val rearchive = ids.filter { it in archived_ids }
                                    if (rearchive.isNotEmpty()) search_index_manager.mark_archived(rearchive)
                                },
                                restore = { ids ->
                                    repository.unmark_spam(ids, thread_tokens)
                                    val rearchive = ids.filter { it in archived_ids }
                                    if (rearchive.isNotEmpty()) repository.archive(rearchive)
                                },
                                stats_change = stats_change,
                            )
                            viewModelScope.launch {
                                report_job.join()
                                repository.remove_spam_senders(sender_emails)
                            }
                        }
                        load_stats()
                    },
                    onFailure = {
                        revert_stats_delta(stats_change)
                        put_messages_back_in_thread(thread_before, item_ids)
                        undo_local_restore(removed_items)
                        reload_lists_missing(item_ids)
                        undo_search_restore(search_removed)
                        emit_toast(context.getString(R.string.failed_report_spam))
                    },
                )
            } finally {
                pending_removed_ids.removeAll(item_ids.toSet())
            }
        }
    }

    fun report_phishing(
        item_ids: List<String>,
        thread_count: Int = 1,
        sender_emails_hint: List<String> = emptyList(),
        in_spam: Boolean = _inbox_state.value.current_folder == "spam",
        reported_count: Int? = null,
    ) {
        @Suppress("NAME_SHADOWING")
        val item_ids = without_system_ids(item_ids, known_system_ids(item_ids))
        if (item_ids.isEmpty()) return
        val ids = item_ids.toSet()
        _reported_phishing_ids.update { it + ids }
        val retract = { _reported_phishing_ids.update { it - ids } }
        if (!in_spam) {
            mark_spam(item_ids, thread_count, sender_emails_hint, R.string.reported_as_phishing, retract, reported_count)
            return
        }
        val known = _inbox_state.value.items +
            _search_state.value.all_items +
            listOfNotNull(_thread_state.value.item)
        val sender_emails = (known.filter { it.id in ids }.map { it.sender_email } + sender_emails_hint)
            .filter { it.isNotBlank() }
            .distinct()
        val report_job = viewModelScope.launch { repository.report_spam_senders(sender_emails) }
        emit_toast_undo(
            report_toast_message(R.string.reported_as_phishing, reported_count),
            context.getString(R.string.undo),
        ) {
            retract()
            viewModelScope.launch {
                report_job.join()
                repository.remove_spam_senders(sender_emails)
            }
        }
    }

    private fun report_toast_message(toast_res: Int, reported_count: Int?): String {
        val message = report_toast_text(toast_res, reported_count)
        if (toast_res != R.string.reported_as_phishing) return message
        return "$message - ${context.getString(R.string.report_phishing_shares)}"
    }

    private fun not_spam_toast_message(): String =
        "${context.getString(R.string.moved_to_inbox)} - ${context.getString(R.string.not_spam_shares)}"

    private fun report_toast_text(toast_res: Int, reported_count: Int?): String {
        if (reported_count == null) return context.getString(toast_res)
        val plural_res = if (toast_res == R.string.reported_as_phishing) {
            R.plurals.reported_as_phishing_count
        } else {
            R.plurals.reported_as_spam_count
        }
        return context.resources.getQuantityString(plural_res, reported_count, reported_count)
    }

    fun known_selection_items(item_ids: Collection<String>): Map<String, InboxItem> {
        val wanted = item_ids.toSet()
        if (wanted.isEmpty()) return emptyMap()
        val found = LinkedHashMap<String, InboxItem>()
        val sources = sequenceOf(
            _inbox_state.value.items.asSequence(),
            folder_cache.values.asSequence().flatMap { it.items.asSequence() },
            _search_state.value.all_items.asSequence(),
            listOfNotNull(_thread_state.value.item).asSequence(),
        )
        sources.flatten().forEach { item ->
            if (item.id in wanted && item.id !in found) found[item.id] = item
        }
        return found
    }

    private fun known_system_ids(item_ids: Collection<String>): Set<String> {
        val wanted = item_ids.toSet()
        val listed = known_selection_items(wanted).values.filter { it.is_system_mail }.map { it.id }
        val opened = _thread_state.value.messages
            .filter {
                it.id in wanted && is_report_exempt(
                    it.raw_item.system_origin == true,
                    it.raw_item.is_external == true,
                    it.sender_email,
                    it.sender_verification,
                )
            }
            .map { it.id }
        return (listed + opened).toSet()
    }

    fun enable_trust_links(item_id: String) {
        _trust_links_enabled_ids.update { it + item_id }
    }

    fun mark_not_phishing(item_id: String, sender_email: String, body_html: String?, is_external: Boolean) {
        _trust_dismissed_ids.update { it + item_id }
        send_phishing_verdict("not_phishing", sender_email, body_html, is_external)
    }

    fun send_phishing_verdict(verdict: String, sender_email: String, body_html: String?, is_external: Boolean) {
        if (!is_external) return
        val hosts = phishing_report_hosts(body_html)
        viewModelScope.launch { repository.send_phishing_verdict(verdict, hosts, sender_email) }
    }

    fun unmark_spam(
        item_ids: List<String>,
        sender_emails_hint: List<String> = emptyList(),
        message_scope: Boolean = false,
    ) {
        if (item_ids.isEmpty()) return
        _reported_phishing_ids.update { it - item_ids.toSet() }
        val previous = _inbox_state.value.items
        val removed_items = previous.filter_in_ids(item_ids)
        val thread_tokens = if (message_scope) emptyList() else conversation_thread_tokens(item_ids)
        val system_ids = known_system_ids(item_ids)
        val known_items = known_selection_items(item_ids)
        _inbox_state.value = _inbox_state.value.copy(
            items = previous.filter_not_in_ids(item_ids),
        )
        val thread_before = take_messages_out_of_thread(item_ids, message_scope)
        val search_before = flag_search_items(item_ids) { it.copy(is_spam = false) }
        val stats_change = begin_stats_delta(
            StatsDelta(unread = inbox_unread_returning(removed_items), spam = -message_units(removed_items, message_scope)),
        )
        pending_removed_ids.addAll(item_ids)
        protect_removed(item_ids)
        invalidate_caches(listOf("spam", "inbox"))
        viewModelScope.launch {
            try {
                val sender_emails = (removed_items.map { it.sender_email } + sender_emails_hint)
                    .filter { it.isNotBlank() }
                    .distinct()
                repository.unmark_spam(item_ids, thread_tokens).fold(
                    onSuccess = {
                        confirm_stats_delta(stats_change)
                        runCatching { search_index_manager.mark_unspam(item_ids) }
                        val remove_job =
                            viewModelScope.launch { repository.remove_spam_senders(sender_emails) }
                        val respam = respam_plan(item_ids, system_ids, known_items, sender_emails)
                        if (respam.ids.isEmpty()) {
                            emit_toast(not_spam_toast_message())
                        } else {
                            emit_toast_undo(
                                not_spam_toast_message(),
                                context.getString(R.string.undo),
                            ) {
                                put_messages_back_in_thread(thread_before, respam.ids)
                                undo_restore(
                                    removed_items = removed_items.filter { it.id in respam.ids },
                                    search_removed = search_before.filter { it.id in respam.ids },
                                    item_ids = respam.ids,
                                    reindex = { search_index_manager.mark_spam(it) },
                                    restore = { repository.mark_spam(it, lookup_raw_items(it), thread_tokens) },
                                    stats_change = stats_change,
                                )
                                viewModelScope.launch {
                                    remove_job.join()
                                    repository.report_spam_senders(respam.sender_emails)
                                }
                            }
                        }
                        load_stats()
                    },
                    onFailure = {
                        revert_stats_delta(stats_change)
                        put_messages_back_in_thread(thread_before, item_ids)
                        undo_local_restore(removed_items)
                        undo_search_restore(search_before)
                        emit_toast(context.getString(R.string.failed_remove_spam))
                    },
                )
            } finally {
                pending_removed_ids.removeAll(item_ids.toSet())
            }
        }
    }

    private fun take_messages_out_of_thread(item_ids: Collection<String>, message_scope: Boolean): ThreadUiState? {
        if (!message_scope) return null
        val before = _thread_state.value
        val after = thread_without_messages(before, item_ids)
        if (after === before) return null
        _thread_state.value = after
        return before
    }

    private fun put_messages_back_in_thread(before: ThreadUiState?, item_ids: Collection<String>) {
        if (before == null) return
        _thread_state.update { thread_with_messages_restored(it, before, item_ids) }
    }

    private fun set_archived_in_view(item_ids: Collection<String>, archived: Boolean) {
        val ids = item_ids.toHashSet()
        _inbox_state.update { s ->
            s.copy(
                items = s.items.map {
                    if (it.id in ids && it.is_archived != archived) it.copy(is_archived = archived) else it
                },
            )
        }
    }

    private fun undo_local_restore(removed: List<InboxItem>) {
        if (removed.isEmpty()) return
        val removed_ids = removed.map { it.id }.toHashSet()
        val taken_from = removed_protected_until.keys.filter { it.second in removed_ids }
            .groupBy({ it.second }, { it.first })
        clear_removal_protection(removed_ids)
        load_stats(force = true)
        val current = _inbox_state.value.items
        val folder = _inbox_state.value.current_folder
        val current_ids = current.map { it.id }.toHashSet()
        val to_add = removed.filter { it.id !in current_ids && taken_from[it.id]?.contains(folder) != false }
        if (to_add.isNotEmpty()) {
            _inbox_state.value = _inbox_state.value.copy(
                items = (current + to_add).sortedByDescending { it.timestamp },
            )
        }
        invalidate_caches(listOf("inbox", "archive", "trash", "spam") + taken_from.values.flatten().filter { it != folder })
        if (to_add.isNotEmpty() && folder_cache.containsKey(folder)) {
            if (read_filter_allows_cache_write(_inbox_state.value.read_filter)) {
                folder_cache[folder] = _inbox_state.value
            } else {
                invalidate_caches(listOf(folder))
            }
        }
    }

    private val lists_missing_item = HashMap<String, MutableSet<String>>()

    private fun drop_from_other_lists(action: String, item_ids: Collection<String>) {
        val ids = item_ids.toSet()
        val current_folder = _inbox_state.value.current_folder
        val note_missing = { folder: String ->
            ids.forEach { lists_missing_item.getOrPut(it) { HashSet() }.add(folder) }
        }
        folder_cache.keys.filter { it != current_folder }.forEach { folder ->
            val cached = folder_cache[folder] ?: return@forEach
            val rows = remove_remote_mutation_rows(folder, cached.items, action, ids)
            if (rows.size != cached.items.size) {
                folder_cache[folder] = cached.copy(items = rows)
                note_missing(folder)
            }
        }
        disk_rows.keys.toList().forEach { folder ->
            val stored = disk_rows[folder] ?: return@forEach
            val rows = remove_remote_mutation_rows(folder, stored, action, ids)
            if (rows.size != stored.size) {
                disk_rows[folder] = rows
                note_missing(folder)
            }
        }
    }

    private fun reload_lists_missing(item_ids: Collection<String>) {
        val current_folder = _inbox_state.value.current_folder
        val folders = item_ids.flatMap { lists_missing_item.remove(it).orEmpty() }.toSet()
        invalidate_caches(folders.filter { it != current_folder })
        folders.forEach { disk_rows.remove(it) }
    }

    private fun remove_search_items(item_ids: List<String>): List<InboxItem> {
        val ids = item_ids.toHashSet()
        var removed: List<InboxItem> = emptyList()
        _search_state.update { state ->
            removed = state.all_items.filter { it.id in ids }
            if (removed.isEmpty()) state else state.copy(all_items = state.all_items.filter { it.id !in ids })
        }
        return removed
    }

    private fun flag_search_items(item_ids: List<String>, change: (InboxItem) -> InboxItem): List<InboxItem> {
        val ids = item_ids.toHashSet()
        var before: List<InboxItem> = emptyList()
        _search_state.update { state ->
            before = state.all_items.filter { it.id in ids }
            if (before.isEmpty()) state else state.copy(all_items = state.all_items.map { if (it.id in ids) change(it) else it })
        }
        return before
    }

    private fun undo_search_restore(removed: List<InboxItem>) {
        if (removed.isEmpty()) return
        val restored = removed.associateBy { it.id }
        _search_state.update { state ->
            val current_ids = state.all_items.map { it.id }.toHashSet()
            state.copy(
                all_items = state.all_items.map { restored[it.id] ?: it } + removed.filter { it.id !in current_ids },
            )
        }
    }

    private fun protect_restored(item_ids: List<String>) {
        val until = System.currentTimeMillis() + RESTORE_PROTECTION_MS
        item_ids.forEach { restore_protected_until[it] = until }
        clear_removal_protection(item_ids)
    }

    private fun protect_removed(item_ids: Collection<String>, folder: String = _inbox_state.value.current_folder) {
        val until = System.currentTimeMillis() + REMOVAL_PROTECTION_MS
        item_ids.forEach { removed_protected_until[folder to it] = until }
    }

    private fun clear_removal_protection(item_ids: Collection<String>) {
        if (removed_protected_until.isEmpty() || item_ids.isEmpty()) return
        val targets = item_ids.toHashSet()
        removed_protected_until.keys.removeAll { it.second in targets }
    }

    private fun removal_suppressed(item_id: String, folder: String, now: Long): Boolean {
        if (item_id in pending_removed_ids) return true
        val key = folder to item_id
        val until = removed_protected_until[key] ?: return false
        if (now > until) {
            removed_protected_until.remove(key)
            return false
        }
        return true
    }

    private fun strip_removed(items: List<InboxItem>, folder: String): List<InboxItem> {
        if (pending_removed_ids.isEmpty() && removed_protected_until.isEmpty()) return items
        val now = System.currentTimeMillis()
        return items.filter { !removal_suppressed(it.id, folder, now) }
    }

    private fun restore_protected(item_id: String, now: Long): Boolean {
        val until = restore_protected_until[item_id] ?: return false
        if (now > until) {
            restore_protected_until.remove(item_id)
            return false
        }
        return true
    }

    private fun undo_restore(
        removed_items: List<InboxItem>,
        search_removed: List<InboxItem>,
        item_ids: List<String>,
        reindex: suspend (List<String>) -> Unit,
        restore: suspend (List<String>) -> Unit,
        pending: kotlinx.coroutines.Job? = null,
        stats_change: StatsChange? = null,
    ) {
        val undo_change = undo_stats_delta(stats_change)
        undo_local_restore(removed_items)
        undo_search_restore(search_removed)
        reload_lists_missing(item_ids)
        if (item_ids.isEmpty()) {
            confirm_stats_delta(undo_change)
            return
        }
        protect_restored(item_ids)
        viewModelScope.launch {
            runCatching { pending?.join() }
            runCatching { restore(item_ids) }
            runCatching { reindex(item_ids) }
            confirm_stats_delta(undo_change)
            load_inbox(_inbox_state.value.current_folder, force = true)

            load_stats(force = true)
        }
    }

    fun move_to_inbox(item_ids: List<String>, from_folder: String) {
        if (item_ids.isEmpty()) return
        when {
            from_folder == "trash" -> restore_trash(item_ids)
            from_folder == "spam" -> unmark_spam(item_ids)
            folder_label_token(from_folder) != null ->
                move_label_items_to_inbox(item_ids, folder_label_token(from_folder)!!)
            else -> unarchive(item_ids)
        }
    }

    private fun move_label_items_to_inbox(item_ids: List<String>, label_token: String) {
        val previous = _inbox_state.value.items
        val removed_items = previous.filter_in_ids(item_ids)
        val raw_items = lookup_raw_items(item_ids)
        _inbox_state.value = _inbox_state.value.copy(
            items = previous.filter_not_in_ids(item_ids),
        )
        val label_unread_removed = removed_items.count { !it.is_read }
        val stats_change = begin_stats_delta(
            StatsDelta(
                unread = inbox_unread_returning(removed_items.map { it.copy(labels = it.labels - label_token) }),
                label_unread = if (label_unread_removed > 0) mapOf(label_token to -label_unread_removed) else emptyMap(),
            ),
        )
        pending_removed_ids.addAll(item_ids)
        if (repository.supports_sent_moves) clear_removal_protection(item_ids)
        protect_removed(item_ids)
        invalidate_caches(
            listOf("inbox", "archive", "label:$label_token") +
                listOfNotNull("sent".takeIf { repository.supports_sent_moves }),
        )
        viewModelScope.launch {
            try {
                val removed = repository.remove_label_bulk(item_ids, label_token).isEmpty()
                val restored = repository.unarchive(item_ids, raw_items, conversation_thread_tokens(item_ids)).isSuccess
                if (removed || restored) confirm_stats_delta(stats_change) else revert_stats_delta(stats_change)
                if (removed && restored) {
                    runCatching { search_index_manager.mark_unarchived(item_ids) }
                    emit_toast(context.getString(R.string.moved_to_inbox))
                    load_stats()
                } else {
                    undo_local_restore(removed_items)
                    emit_toast(context.getString(R.string.couldnt_move_to_inbox))
                    pending_removed_ids.removeAll(item_ids.toSet())
                    refresh()
                }
            } finally {
                pending_removed_ids.removeAll(item_ids.toSet())
            }
        }
    }

    fun unarchive(item_ids: List<String>) {
        if (item_ids.isEmpty()) return
        val previous = _inbox_state.value.items
        val keeps_unarchived = _inbox_state.value.current_folder != "archive" &&
            folder_keeps_archived(_inbox_state.value.current_folder)
        val removed_items = if (keeps_unarchived) emptyList() else previous.filter_in_ids(item_ids)
        val raw_items = lookup_raw_items(item_ids)
        val thread_tokens = conversation_thread_tokens(item_ids)
        val search_before = flag_search_items(item_ids) { it.copy(is_archived = false) }
        val stats_change = begin_stats_delta(
            StatsDelta(unread = inbox_unread_returning(previous.filter { it.id in item_ids && it.is_archived })),
        )
        if (keeps_unarchived) {
            set_archived_in_view(item_ids, false)
        } else {
            _inbox_state.value = _inbox_state.value.copy(
                items = previous.filter_not_in_ids(item_ids),
            )
            pending_removed_ids.addAll(item_ids)
            protect_removed(item_ids)
        }
        invalidate_caches(listOf("inbox", "archive"))
        invalidate_caches_except_current(listOf("starred", "snoozed"))
        viewModelScope.launch {
            try {
                repository.unarchive(item_ids, raw_items, thread_tokens).fold(
                    onSuccess = {
                        confirm_stats_delta(stats_change)
                        runCatching { search_index_manager.mark_unarchived(item_ids) }
                        emit_toast_undo(
                            context.getString(R.string.moved_to_inbox),
                            context.getString(R.string.undo),
                        ) {
                            if (keeps_unarchived) set_archived_in_view(item_ids, true)
                            undo_restore(
                                removed_items = removed_items,
                                search_removed = search_before,
                                item_ids = item_ids,
                                reindex = { search_index_manager.mark_archived(it) },
                                restore = { repository.archive(it, lookup_raw_items(it), thread_tokens) },
                                stats_change = stats_change,
                            )
                        }
                        load_stats()
                    },
                    onFailure = {
                        revert_stats_delta(stats_change)
                        if (keeps_unarchived) set_archived_in_view(item_ids, true)
                        undo_local_restore(removed_items)
                        undo_search_restore(search_before)
                        emit_toast(context.getString(R.string.failed_to_unarchive))
                    },
                )
            } finally {
                pending_removed_ids.removeAll(item_ids.toSet())
            }
        }
    }

    fun restore_trash(item_ids: List<String>) {
        if (item_ids.isEmpty()) return
        val previous = _inbox_state.value.items
        val removed_items = previous.filter_in_ids(item_ids)
        _inbox_state.value = _inbox_state.value.copy(
            items = previous.filter_not_in_ids(item_ids),
        )
        val search_before = flag_search_items(item_ids) { it.copy(is_trashed = false) }
        val stats_change = begin_stats_delta(
            StatsDelta(
                unread = inbox_unread_returning(removed_items),
                trash = -removed_items.size,
                label_unread = label_unread_steps(removed_items, 1),
            ),
        )
        pending_removed_ids.addAll(item_ids)
        protect_removed(item_ids)
        invalidate_caches(listOf("inbox", "trash"))
        viewModelScope.launch {
            try {
                repository.restore_trash(item_ids).fold(
                    onSuccess = {
                        confirm_stats_delta(stats_change)
                        runCatching { search_index_manager.mark_restored(item_ids) }
                        emit_toast_undo(
                            context.getString(R.string.restored_to_inbox),
                            context.getString(R.string.undo),
                        ) {
                            undo_restore(
                                removed_items = removed_items,
                                search_removed = search_before,
                                item_ids = item_ids,
                                reindex = { search_index_manager.mark_trashed(it) },
                                restore = { repository.trash(it, lookup_raw_items(it)) },
                                stats_change = stats_change,
                            )
                        }
                        load_stats()
                    },
                    onFailure = {
                        revert_stats_delta(stats_change)
                        undo_local_restore(removed_items)
                        undo_search_restore(search_before)
                        emit_toast(context.getString(R.string.failed_to_restore))

                    },
                )
            } finally {
                pending_removed_ids.removeAll(item_ids.toSet())
            }
        }
    }

    fun delete_permanent(item_id: String) {
        if (item_id == DEMO_PHISH_ITEM_ID) {
            handle_demo_in(listOf(item_id))
            emit_toast(context.getString(R.string.deleted_permanently))
            return
        }
        val previous = _inbox_state.value.items
        val removed_items = previous.filter { it.id == item_id }
        _inbox_state.value = _inbox_state.value.copy(
            items = previous.filter { it.id != item_id },
        )
        val stats_change = adjust_stats_for_removed(removed_items, permanent_delete_delta(removed_items))
        val search_removed = remove_search_items(listOf(item_id))
        pending_removed_ids.add(item_id)
        protect_removed(listOf(item_id))
        viewModelScope.launch {
            try {
                repository.delete_permanent(item_id).fold(
                    onSuccess = {
                        confirm_stats_delta(stats_change)
                        runCatching { search_index_manager.remove_items(listOf(item_id)) }
                        emit_toast(context.getString(R.string.deleted_permanently))
                        load_stats()
                    },
                    onFailure = {
                        revert_stats_delta(stats_change)
                        undo_local_restore(removed_items)
                        undo_search_restore(search_removed)
                        emit_toast(context.getString(R.string.failed_to_delete))
                    },
                )
            } finally {
                pending_removed_ids.remove(item_id)
            }
        }
    }

    private fun permanent_delete_delta(removed_items: List<InboxItem>): StatsDelta {
        if (removed_items.isEmpty()) return StatsDelta()
        return when (_inbox_state.value.current_folder) {
            "trash" -> StatsDelta(trash = -removed_items.size)
            "spam" -> StatsDelta(spam = -removed_items.size, label_unread = label_unread_steps(removed_items, -1))
            else -> StatsDelta(label_unread = label_unread_steps(removed_items, -1))
        }
    }

    fun delete_permanent_bulk(item_ids: List<String>) {

        if (item_ids.isEmpty()) return
        if (item_ids.size == 1) {
            delete_permanent(item_ids.first())
            return
        }
        val demo_ids = item_ids.filter { it == DEMO_PHISH_ITEM_ID }
        val real_ids = item_ids.filter { it != DEMO_PHISH_ITEM_ID }.distinct()
        if (demo_ids.isNotEmpty()) handle_demo_in(demo_ids)
        if (real_ids.isEmpty()) {
            emit_toast(context.getString(R.string.deleted_permanently))
            return
        }
        val previous = _inbox_state.value.items
        val removed_items = previous.filter { it.id in real_ids }
        _inbox_state.value = _inbox_state.value.copy(
            items = previous.filter { it.id !in real_ids },
        )
        val stats_change = adjust_stats_for_removed(removed_items, permanent_delete_delta(removed_items))
        val search_removed = remove_search_items(real_ids)
        pending_removed_ids.addAll(real_ids)
        protect_removed(real_ids)
        viewModelScope.launch {
            try {
                val failed = HashSet<String>()
                for (chunk in real_ids.chunked(PERMANENT_DELETE_BULK_LIMIT)) {
                    val outcome = repository.bulk_delete_permanent(chunk)
                    val error = outcome.exceptionOrNull()
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    if (error != null && error !is org.astermail.android.api.ApiError.NotFoundError) failed.addAll(chunk)
                }
                val deleted = real_ids.filter { it !in failed }
                if (deleted.isNotEmpty()) confirm_stats_delta(stats_change) else revert_stats_delta(stats_change)
                if (deleted.isNotEmpty()) {
                    runCatching { search_index_manager.remove_items(deleted) }
                }
                if (failed.isNotEmpty()) {
                    undo_local_restore(removed_items.filter { it.id in failed })
                    undo_search_restore(search_removed.filter { it.id in failed })
                    emit_toast(context.getString(R.string.failed_to_delete))
                } else {
                    emit_toast(context.getString(R.string.deleted_permanently))
                }
                load_stats()
            } finally {
                pending_removed_ids.removeAll(real_ids.toSet())
            }
        }
    }

    fun mark_read_bulk(item_ids: List<String>) {
        if (item_ids.isEmpty()) return
        MailPollingWorker.cancel_message_notifications(context, item_ids)
        val sequence = stamp_read_sequence(item_ids)
        val prior_reads = snapshot_read_states(item_ids)
        adjust_stats_unread(inbox_unread_delta(prior_reads, true))
        note_read_flips(prior_reads, true)
        item_ids.forEach { read_overrides[it] = true }
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map {
                if (it.id in item_ids) it.copy(is_read = true) else it
            },
        )
        folder_cache.replaceAll { _, cached ->
            cached.copy(items = cached.items.map {
                if (it.id in item_ids) it.copy(is_read = true) else it
            })
        }
        _search_state.value = _search_state.value.copy(
            all_items = _search_state.value.all_items.map {
                if (it.id in item_ids) it.copy(is_read = true) else it
            },
        )
        val thread = _thread_state.value
        if (thread.item != null && thread.item.id in item_ids) {
            _thread_state.value = thread.copy(item = thread.item.copy(is_read = true))
        }
        invalidate_caches(listOf("starred"))
        val gen = account_generation
        viewModelScope.launch {
            val result = read_write_lock.withLock {
                val live = current_read_ids(item_ids, sequence)
                if (live.isEmpty()) return@launch
                persist_read_state(live, true)
                repository.mark_read_bulk(live)
            }
            if (gen != account_generation) return@launch
            val live = current_read_ids(item_ids, sequence)
            result.fold(
                onSuccess = {
                    settle_read_flips(live, true)
                    persist_read_state(live, true)
                    emit_toast(context.resources.getQuantityString(R.plurals.marked_read_count, item_ids.size, item_ids.size))
                },
                onFailure = {
                    revert_read_override_batch(item_ids, prior_reads, sequence, true)
                    emit_toast(context.getString(R.string.failed_mark_read))
                },
            )
        }
    }

    private fun persist_read_state(item_ids: List<String>, is_read: Boolean) {
        viewModelScope.launch {
            item_ids.forEach { id ->
                runCatching { search_index_manager.update_read(id, is_read) }
            }
        }
    }

    private fun revert_read_override_batch(
        item_ids: List<String>,
        prior_reads: Map<String, Boolean>,
        sequence: Long,
        target_read: Boolean,
    ) {
        val live = current_read_ids(item_ids, sequence).toSet()
        live.filter { it !in prior_reads }.forEach { read_overrides.remove(it) }
        val live_prior = prior_reads.filterKeys { it in live }
        if (live_prior.isNotEmpty()) revert_read_override_batch(live_prior, target_read)
    }

    private fun revert_read_override_batch(prior: Map<String, Boolean>, target_read: Boolean) {
        prior.keys.forEach { read_overrides.remove(it) }
        val flipped = prior.filterValues { it != target_read }
        adjust_stats_unread(inbox_unread_delta(flipped.mapValues { target_read }, !target_read))
        drop_read_flips(flipped.keys)
        viewModelScope.launch {
            prior.forEach { (id, was_read) -> runCatching { search_index_manager.update_read(id, was_read) } }
        }
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map { item -> prior[item.id]?.let { item.copy(is_read = it) } ?: item },
        )
        folder_cache.replaceAll { _, cached ->
            cached.copy(items = cached.items.map { item -> prior[item.id]?.let { item.copy(is_read = it) } ?: item })
        }
        _search_state.value = _search_state.value.copy(
            all_items = _search_state.value.all_items.map { item -> prior[item.id]?.let { item.copy(is_read = it) } ?: item },
        )
        val thread = _thread_state.value
        val thread_prior = thread.item?.let { prior[it.id] }
        if (thread.item != null && thread_prior != null) {
            _thread_state.value = thread.copy(item = thread.item.copy(is_read = thread_prior))
        }
    }

    fun mark_all_read_scope(folder: String) {
        MailPollingWorker.clear_all_mail_notifications(context)
        val prior_reads = collect_read_states(folder)
        adjust_stats_unread(inbox_unread_delta(prior_reads, true))
        if (folder == "inbox" && repository.folder_supports_bulk_scope(folder)) clear_stats_unread()
        note_read_flips(prior_reads, true)
        prior_reads.keys.forEach { read_overrides[it] = true }
        val sequence = stamp_read_sequence(prior_reads.keys)
        apply_bulk_read(folder, true)
        val gen = account_generation
        viewModelScope.launch {
            val result = read_write_lock.withLock {
                if (repository.folder_supports_bulk_scope(folder)) {
                    repository.mark_all_read_scope(folder)
                } else {
                    val ids = scope_read_ids(folder, prior_reads.keys, sequence)
                        ?: return@withLock Result.failure<org.astermail.android.api.mail.BulkScopeResponse>(IllegalStateException("alias listing failed"))
                    if (ids.isEmpty()) return@launch else repository.mark_read_bulk(ids)
                }
            }
            if (gen != account_generation) return@launch
            val live = current_read_ids(prior_reads.keys, sequence)
            result.fold(
                onSuccess = {
                    settle_read_flips(live, true)
                    persist_read_state(live, true)
                    invalidate_caches(listOf(folder))
                    emit_toast(context.getString(R.string.all_marked_read))
                },
                onFailure = {
                    revert_bulk_read(folder, prior_reads.filterKeys { it in live }, true)
                    emit_toast(context.getString(R.string.failed_mark_all_read))
                },
            )
        }
    }

    fun mark_all_unread_scope(folder: String) {
        val prior_reads = collect_read_states(folder)
        prior_reads.keys.forEach { cancel_opened_mail(it) }
        adjust_stats_unread(inbox_unread_delta(prior_reads, false))
        note_read_flips(prior_reads, false)
        prior_reads.keys.forEach { read_overrides[it] = false }
        val sequence = stamp_read_sequence(prior_reads.keys)
        apply_bulk_read(folder, false)
        val gen = account_generation
        viewModelScope.launch {
            val result = read_write_lock.withLock {
                if (repository.folder_supports_bulk_scope(folder)) {
                    repository.mark_all_unread_scope(folder)
                } else {
                    val ids = scope_read_ids(folder, prior_reads.keys, sequence)
                        ?: return@withLock Result.failure<org.astermail.android.api.mail.BulkScopeResponse>(IllegalStateException("alias listing failed"))
                    if (ids.isEmpty()) return@launch else repository.mark_unread_bulk(ids)
                }
            }
            if (gen != account_generation) return@launch
            val live = current_read_ids(prior_reads.keys, sequence)
            result.fold(
                onSuccess = {
                    settle_read_flips(live, false)
                    persist_read_state(live, false)
                    invalidate_caches(listOf(folder))
                    emit_toast(context.getString(R.string.all_marked_unread))
                },
                onFailure = {
                    revert_bulk_read(folder, prior_reads.filterKeys { it in live }, false)
                    emit_toast(context.getString(R.string.failed_mark_all_unread))
                },
            )
        }
    }

    private suspend fun scope_read_ids(
        folder: String,
        loaded: Set<String>,
        sequence: Long,
    ): List<String>? {
        val live = current_read_ids(loaded, sequence)
        if (!folder.startsWith("routing:")) return live
        val routing_scope = parse_alias_routing_folder(folder)
            ?: alias_routing_scope(folder.removePrefix("routing:"), alias_direction_all)
        val collected = repository.collect_routing_ids(
            routing_scope.routing_token,
            alias_direction_query(routing_scope.direction),
        ).getOrNull() ?: return null
        return merge_scope_read_ids(live, loaded, collected.ids)
    }

    fun folder_supports_scope_selection(folder: String): Boolean =
        repository.folder_supports_bulk_scope(folder) || is_routing_scope_folder(folder)

    fun folder_uses_server_scope(folder: String): Boolean =
        repository.folder_supports_bulk_scope(folder)

    private fun is_routing_scope_folder(folder: String): Boolean =
        folder.startsWith("routing:") && folder.length > "routing:".length

    private suspend fun collect_folder_scope_ids(folder: String): Result<ScopeIds> {
        if (!is_routing_scope_folder(folder)) return repository.collect_scope_ids(folder)
        val routing_scope = parse_alias_routing_folder(folder)
            ?: alias_routing_scope(folder.removePrefix("routing:"), alias_direction_all)
        return repository.collect_routing_ids(
            routing_scope.routing_token,
            alias_direction_query(routing_scope.direction),
        )
    }

    fun action_supports_scope_selection(action: String): Boolean =
        repository.action_supports_bulk_scope(action)

    fun bulk_scope_action(folder: String, action: String, on_failure: (() -> Unit)? = null) {
        if (action == "mark_read" || action == "mark_unread") {
            bulk_scope_read(folder, action, action == "mark_read", on_failure)
            return
        }
        val prior = _inbox_state.value
        val snapshot = prior.items
        val removed_ids = snapshot.map { it.id }
        _inbox_state.update { it.copy(items = emptyList(), has_more = false, next_cursor = null) }
        val stats_change = adjust_stats_for_removed(snapshot)
        pending_removed_ids.addAll(removed_ids)
        protect_removed(removed_ids)
        val gen = account_generation
        viewModelScope.launch {
            val result = repository.bulk_scope_action(folder, action)
            if (gen != account_generation) return@launch
            result.fold(
                onSuccess = {
                    confirm_stats_delta(stats_change)
                    try {
                        runCatching { index_scope_removal(folder, action, removed_ids) }
                        invalidate_caches(listOf(folder))
                        load_stats(force = true)
                        refresh()
                        refresh_job?.join()
                    } finally {
                        pending_removed_ids.removeAll(removed_ids.toSet())
                    }
                },
                onFailure = {
                    revert_stats_delta(stats_change)
                    pending_removed_ids.removeAll(removed_ids.toSet())
                    clear_removal_protection(removed_ids)
                    _inbox_state.update {
                        it.copy(
                            items = snapshot,
                            has_more = prior.has_more,
                            next_cursor = prior.next_cursor,
                        )
                    }
                    load_stats(force = true)
                    if (on_failure != null) {
                        on_failure()
                    } else {
                        emit_toast(context.getString(R.string.action_failed))
                    }
                },
            )
        }
    }

    private fun bulk_scope_read(folder: String, action: String, read: Boolean, on_failure: (() -> Unit)?) {
        val prior_reads = collect_read_states(folder)
        if (read) {
            MailPollingWorker.cancel_message_notifications(context, prior_reads.keys.toList())
        } else {
            prior_reads.keys.forEach { cancel_opened_mail(it) }
        }
        adjust_stats_unread(inbox_unread_delta(prior_reads, read))
        note_read_flips(prior_reads, read)
        prior_reads.keys.forEach { read_overrides[it] = read }
        val sequence = stamp_read_sequence(prior_reads.keys)
        apply_bulk_read(folder, read)
        val gen = account_generation
        viewModelScope.launch {
            val result = read_write_lock.withLock { repository.bulk_scope_action(folder, action) }
            if (gen != account_generation) return@launch
            val live = current_read_ids(prior_reads.keys, sequence)
            result.fold(
                onSuccess = {
                    settle_read_flips(live, read)
                    persist_read_state(live, read)
                    invalidate_caches(listOf(folder))
                    load_stats(force = true)
                    refresh()
                },
                onFailure = {
                    revert_bulk_read(folder, prior_reads.filterKeys { it in live }, read)
                    load_stats(force = true)
                    if (on_failure != null) {
                        on_failure()
                    } else {
                        emit_toast(context.getString(R.string.action_failed))
                    }
                },
            )
        }
    }

    private suspend fun cached_scope_ids(folder: String): List<String> {
        val rows = runCatching { search_index_manager.get_cached_items() }.getOrNull() ?: return emptyList()
        return rows.filter { row ->
            when {
                folder == "inbox" -> !row.is_trashed && !row.is_archived && !row.is_spam
                folder == "trash" -> row.is_trashed
                folder == "spam" -> row.is_spam
                folder == "archive" -> row.is_archived
                folder.startsWith("label:") -> !row.is_trashed &&
                    row.labels.split(',').any { it == folder.removePrefix("label:") }
                else -> false
            }
        }.map { it.id }
    }

    private suspend fun index_scope_removal(folder: String, action: String, ids: List<String>) {
        val targets = (ids + cached_scope_ids(folder)).distinct()
        if (targets.isEmpty()) return
        when (action) {
            "trash" -> search_index_manager.mark_trashed(targets)
            "archive" -> search_index_manager.mark_archived(targets)
            "unarchive" -> search_index_manager.mark_unarchived(targets)
            "mark_spam" -> search_index_manager.mark_spam(targets)
            "unmark_spam" -> search_index_manager.mark_unspam(targets)
            "restore_trash" -> search_index_manager.mark_restored(targets)
            "delete_permanent" -> search_index_manager.remove_items(targets)
            "empty_trash" -> search_index_manager.remove_items(targets)
        }
    }

    fun notify_partial_scope_selection(applied: Int, total: Int) {
        emit_toast(context.getString(R.string.applied_to_loaded_only, applied, total))
    }

    fun collect_scope_selection_ids(folder: String, expected_total: Int, on_ready: (List<String>) -> Unit) {
        viewModelScope.launch {
            collect_folder_scope_ids(folder)
                .onSuccess { result ->
                    if (result.capped) {
                        emit_toast(context.getString(R.string.scope_applied_to_first, result.ids.size, maxOf(expected_total, result.ids.size)))
                    }
                    on_ready(result.ids)
                }
                .onFailure { error ->
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    emit_toast(context.getString(R.string.scope_collect_failed))
                }
        }
    }

    fun star_scope(folder: String, is_starred: Boolean, selection_total: Int = 0) {
        val prior = _inbox_state.value
        val snapshot = prior.items
        val removes = folder == "starred" && !is_starred
        val previous_overrides = snapshot.associate { it.id to star_overrides[it.id] }
        if (removes) {
            _inbox_state.update { it.copy(items = emptyList(), has_more = false, next_cursor = null) }
        } else {
            _inbox_state.update { s -> s.copy(items = s.items.map { it.copy(is_starred = is_starred) }) }
            snapshot.forEach { star_overrides[it.id] = is_starred }
        }
        viewModelScope.launch {
            repository.star_scope(folder, is_starred).fold(
                onSuccess = { response ->
                    invalidate_caches(listOf(folder, "starred"))
                    load_stats(force = true)
                    refresh()
                    val changed = if (response.batch_id == QUEUED_BATCH_ID) snapshot.size else response.affected_count
                    val count = scope_toast_count(changed, selection_total)
                    emit_toast(
                        if (is_starred) context.resources.getQuantityString(R.plurals.starred_count, count, count)
                        else context.resources.getQuantityString(R.plurals.unstarred_count, count, count),
                    )
                },
                onFailure = {
                    previous_overrides.forEach { (id, previous) ->
                        if (previous == null) star_overrides.remove(id) else star_overrides[id] = previous
                    }
                    _inbox_state.update {
                        it.copy(
                            items = snapshot,
                            has_more = prior.has_more,
                            next_cursor = prior.next_cursor,
                        )
                    }
                    emit_toast(context.getString(R.string.failed_to_update_selection))
                },
            )
        }
    }

    private fun collect_read_states(folder: String): Map<String, Boolean> {
        val states = LinkedHashMap<String, Boolean>()
        _inbox_state.value.items.forEach { states[it.id] = it.is_read }
        folder_cache[folder]?.items?.forEach { states.putIfAbsent(it.id, it.is_read) }
        return states
    }

    private fun apply_bulk_read(folder: String, target_read: Boolean) {
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map { it.copy(is_read = target_read) },
        )
        folder_cache[folder]?.let { cached ->
            folder_cache[folder] = cached.copy(items = cached.items.map { it.copy(is_read = target_read) })
        }
    }

    private fun revert_bulk_read(folder: String, prior: Map<String, Boolean>, target_read: Boolean) {
        if (prior.isEmpty()) return
        prior.keys.forEach { read_overrides.remove(it) }
        val flipped = prior.filterValues { it != target_read }
        adjust_stats_unread(inbox_unread_delta(flipped.mapValues { target_read }, !target_read))
        drop_read_flips(flipped.keys)
        _inbox_state.value = _inbox_state.value.copy(
            items = _inbox_state.value.items.map { item -> prior[item.id]?.let { item.copy(is_read = it) } ?: item },
        )
        folder_cache[folder]?.let { cached ->
            folder_cache[folder] = cached.copy(
                items = cached.items.map { item -> prior[item.id]?.let { item.copy(is_read = it) } ?: item },
            )
        }
    }

    private val emptied_folder_holds = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun hold_emptied_folder(folder: String) {
        emptied_folder_holds[folder] = System.currentTimeMillis() + EMPTIED_FOLDER_HOLD_MS
        _inbox_state.update { s ->
            val stats = s.stats ?: return@update s
            s.copy(stats = apply_emptied_folder_holds(stats))
        }
    }

    private fun apply_emptied_folder_holds(stats: MailUserStatsResponse): MailUserStatsResponse {
        if (emptied_folder_holds.isEmpty()) return stats
        val now = System.currentTimeMillis()
        emptied_folder_holds.entries.removeIf { it.value <= now }
        var next = stats
        if (emptied_folder_holds.containsKey("trash")) {
            if (next.trash <= 0) {
                emptied_folder_holds.remove("trash")
            } else {
                next = next.copy(total_items = (next.total_items - next.trash).coerceAtLeast(0), trash = 0)
            }
        }
        if (emptied_folder_holds.containsKey("spam")) {
            if (next.spam <= 0) {
                emptied_folder_holds.remove("spam")
            } else {
                next = next.copy(total_items = (next.total_items - next.spam).coerceAtLeast(0), spam = 0)
            }
        }
        return next
    }

    private fun release_emptied_folder_hold(folder: String, previous: MailUserStatsResponse?) {
        emptied_folder_holds.remove(folder)
        val prior = previous ?: return
        _inbox_state.update { s ->
            val stats = s.stats ?: return@update s
            val restored = if (folder == "trash") prior.trash else prior.spam
            val current = if (folder == "trash") stats.trash else stats.spam
            if (current >= restored) return@update s
            val total = stats.total_items + restored - current
            s.copy(
                stats = if (folder == "trash") {
                    stats.copy(trash = restored, total_items = total)
                } else {
                    stats.copy(spam = restored, total_items = total)
                },
            )
        }
    }

    private fun emptied_toast_text(plural_res: Int, fallback_res: Int, deleted: Int, shown_count: Int?): String {
        if (deleted == PENDING_UNKNOWN_COUNT) return context.getString(fallback_res)
        val count = maxOf(deleted, shown_count ?: 0)
        if (count <= 0) return context.getString(fallback_res)
        return context.resources.getQuantityString(plural_res, count, count)
    }

    fun empty_trash() {
        if (_emptying_trash.value) return
        val previous_state = _inbox_state.value
        val previous_cache = folder_cache["trash"]
        val previous_cache_time = folder_cache_time["trash"]
        val viewing_trash = previous_state.current_folder == "trash"
        val trash_count = previous_state.stats?.trash
        val known_empty = trash_count != null && trash_count <= 0
        val viewed_empty = viewing_trash &&
            previous_state.items.isEmpty() &&
            !previous_state.has_more &&
            !previous_state.is_loading
        if (known_empty || viewed_empty) {
            emit_toast(context.getString(R.string.trash_already_empty))
            return
        }
        if (viewing_trash) {
            _inbox_state.value = previous_state.copy(
                items = emptyList(),
                is_loading = false,
                is_loading_more = false,
                is_refreshing = false,
                initial = false,
                error = null,
                has_more = false,
                next_cursor = null,
                total = 0,
            )
        }
        folder_cache["trash"] = (previous_cache ?: InboxUiState(current_folder = "trash")).copy(
            items = emptyList(),
            is_loading = false,
            is_loading_more = false,
            is_refreshing = false,
            initial = false,
            error = null,
            has_more = false,
            next_cursor = null,
            total = 0,
        )
        folder_cache_time["trash"] = System.currentTimeMillis()
        _emptying_trash.value = true
        hold_emptied_folder("trash")
        viewModelScope.launch {
            repository.empty_trash().fold(
                onSuccess = { deleted ->
                    hold_emptied_folder("trash")
                    _emptying_trash.value = false
                    emit_toast(emptied_toast_text(R.plurals.trash_emptied_count, R.string.trash_emptied, deleted, trash_count))
                    load_stats()
                },
                onFailure = {
                    _emptying_trash.value = false
                    release_emptied_folder_hold("trash", previous_state.stats)
                    if (previous_cache != null) {
                        folder_cache["trash"] = previous_cache
                    } else {
                        folder_cache.remove("trash")
                    }
                    if (previous_cache_time != null) {
                        folder_cache_time["trash"] = previous_cache_time
                    } else {
                        folder_cache_time.remove("trash")
                    }
                    if (_inbox_state.value.current_folder == "trash") {
                        _inbox_state.value = previous_state
                    }
                    emit_toast(context.getString(R.string.failed_empty_trash))
                    load_stats(force = true)
                },
            )
        }
    }

    fun empty_spam() {
        if (_emptying_spam.value) return
        val previous_state = _inbox_state.value
        val spam_count = previous_state.stats?.spam
        if (spam_count != null && spam_count <= 0) {
            emit_toast(context.getString(R.string.spam_already_empty))
            return
        }
        _emptying_spam.value = true
        hold_emptied_folder("spam")
        viewModelScope.launch {
            repository.empty_spam().fold(
                onSuccess = { deleted ->
                    folder_cache.remove("spam")
                    folder_cache_time.remove("spam")
                    if (_inbox_state.value.current_folder == "spam") {
                        _inbox_state.value = _inbox_state.value.copy(
                            items = emptyList(),
                            is_loading = false,
                            is_loading_more = false,
                            is_refreshing = false,
                            initial = false,
                            error = null,
                            has_more = false,
                            next_cursor = null,
                            total = 0,
                        )
                    }
                    hold_emptied_folder("spam")
                    _emptying_spam.value = false
                    emit_toast(
                        if (deleted == 0 && (spam_count ?: 0) <= 0) context.getString(R.string.spam_already_empty)
                        else emptied_toast_text(R.plurals.spam_emptied_count, R.string.spam_emptied, deleted, spam_count),
                    )
                    load_stats()
                },
                onFailure = {
                    _emptying_spam.value = false
                    release_emptied_folder_hold("spam", previous_state.stats)
                    load_stats(force = true)
                    emit_toast(context.getString(R.string.failed_empty_spam))
                },
            )
        }
    }

    private val search_folders_loading = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private val search_attachment_cache =
        java.util.concurrent.ConcurrentHashMap<String, List<org.astermail.android.ui.search.SearchAttachment>>()

    internal suspend fun search_body_hits(terms: List<String>): Map<String, Set<String>> =
        search_index_manager.body_hits(terms)

    val body_index_progress get() = search_index_manager.body_index_progress

    internal suspend fun search_attachment_types(
        item_ids: List<String>,
    ): Map<String, List<org.astermail.android.ui.search.SearchAttachment>> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val missing = item_ids.filterNot { search_attachment_cache.containsKey(it) }
        if (missing.isNotEmpty()) {
            repository.fetch_attachment_metas_for_messages(missing).onSuccess { metas ->
                missing.forEach { id ->
                    search_attachment_cache[id] = metas[id].orEmpty().map {
                        org.astermail.android.ui.search.SearchAttachment(it.filename, it.content_type)
                    }
                }
            }
        }
        item_ids.mapNotNull { id -> search_attachment_cache[id]?.let { id to it } }.toMap()
    }

    fun load_search_folder(folder: String) {
        val item_type = search_folder_item_type(folder) ?: return
        val gen = account_generation
        if (!search_folders_loading.add(folder)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                repository.fetch_folder_for_search(folder).onSuccess { items ->
                    _search_state.update { state ->
                        if (gen != account_generation) return@update state
                        val visible = if (item_type == "draft") strip_removed(items, folder) else items
                        state.copy(all_items = replace_search_folder_items(state.all_items, item_type, visible))
                    }
                    if (item_type == "sent") search_index_manager.index_folder_bodies(items)
                }
            } finally {
                search_folders_loading.remove(folder)
            }
        }
    }

    private fun add_new_mail_to_search() {
        val gen = account_generation
        viewModelScope.launch(Dispatchers.IO) {
            val stored = runCatching { search_index_manager.get_cached_items() }.getOrNull().orEmpty()
            if (stored.isEmpty()) return@launch
            _search_state.update { state ->
                val known = state.all_items.mapTo(HashSet()) { it.id }
                val fresh = stored.filter { it.id !in known && it.id !in pending_removed_ids }
                if (gen != account_generation || fresh.isEmpty()) {
                    state
                } else {
                    state.copy(all_items = apply_read_overrides(fresh.map { it.to_inbox_item() }) + state.all_items)
                }
            }
        }
    }

    fun build_search_index(force: Boolean = false) {
        val current = _search_state.value
        if (current.is_indexing || _search_walk_active.value) return
        if (current.is_indexed && !force) {
            add_new_mail_to_search()
            return
        }
        _search_state.value = current.copy(is_indexing = true, error = null)
        val gen = account_generation
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cached = search_index_manager.get_cached_items()
                if (gen != account_generation) return@launch
                if (cached.isNotEmpty() && !force) {
                    val building = !search_index_manager.is_index_complete()
                    if (gen == account_generation) _search_walk_active.value = building
                    try {
                        _search_state.update { state ->
                            if (gen != account_generation) {
                                state
                            } else {
                                SearchUiState(
                                    all_items = carry_search_folder_items(
                                        apply_read_overrides(cached.map { it.to_inbox_item() }),
                                        state.all_items,
                                    ),
                                    is_indexed = true,
                                )
                            }
                        }
                        search_index_manager.refresh_index_and_wait()
                    } finally {
                        if (gen == account_generation) _search_walk_active.value = false
                    }
                    val refreshed = search_index_manager.get_cached_items()
                    _search_state.update { state ->
                        if (gen != account_generation) {
                            state
                        } else {
                            state.copy(
                                all_items = if (refreshed.isNotEmpty() && refreshed != cached) {
                                    carry_search_folder_items(
                                        apply_read_overrides(refreshed.map { it.to_inbox_item() }),
                                        state.all_items,
                                    )
                                } else {
                                    state.all_items
                                },
                            )
                        }
                    }
                } else {
                    search_index_manager.ensure_index_built()
                    val loaded = repository.fetch_all_for_search()
                    if (gen != account_generation) return@launch
                    loaded.fold(
                        onSuccess = { items ->
                            search_index_manager.on_items_loaded(apply_read_overrides(items))
                            _search_state.value = SearchUiState(
                                all_items = carry_search_folder_items(items, _search_state.value.all_items),
                                is_indexed = true,
                            )
                            val with_attachments = search_index_manager.resolve_attachment_ids(
                                items.filterNot { it.has_attachments }.map { it.id },
                            )
                            if (with_attachments.isNotEmpty()) {
                                _search_state.value = _search_state.value.copy(
                                    all_items = _search_state.value.all_items.map {
                                        if (it.id in with_attachments) it.copy(has_attachments = true) else it
                                    },
                                )
                            }
                        },
                        onFailure = { t ->
                            _search_state.value = search_state_after_index_failure(
                                _search_state.value,
                                org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong)),
                            )
                        },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                val message = org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong))
                _search_state.update { state ->
                    if (gen != account_generation) state else search_state_after_index_failure(state, message)
                }
            }
        }
    }

    fun seed_inbox_attachment_flags() {
        if (inbox_attachment_seeded.getAndSet(true)) return
        val gen = account_generation
        viewModelScope.launch(Dispatchers.IO) {
            val known = search_index_manager.known_attachment_ids()
            if (known == null) {
                inbox_attachment_seeded.set(false)
                return@launch
            }
            if (gen == account_generation && known.isNotEmpty()) {
                _inbox_attachment_ids.update { it + known }
            }
        }
    }

    fun resolve_inbox_attachment_flags(item_ids: List<String>) {
        if (item_ids.isEmpty()) return
        val gen = account_generation
        seed_inbox_attachment_flags()
        val to_probe = item_ids.filter { inbox_attachment_probed.add(it) }
        if (to_probe.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            var pending = to_probe
            var backoff_ms = 1_500L
            var attempt = 0
            while (pending.isNotEmpty() && attempt < inbox_attachment_probe_retries) {
                val result = try {
                    search_index_manager.probe_attachment_ids(pending)
                } catch (t: kotlin.coroutines.cancellation.CancellationException) {
                    throw t
                } catch (_: Throwable) {
                    SearchIndexManager.AttachmentProbeResult(emptySet(), pending)
                }
                if (gen != account_generation) return@launch
                if (result.found.isNotEmpty()) _inbox_attachment_ids.update { it + result.found }
                pending = result.failed
                if (pending.isEmpty()) return@launch
                attempt++
                delay(backoff_ms)
                backoff_ms *= 2
            }
            inbox_attachment_probed.removeAll(pending.toSet())
        }
    }

    private fun remove_scheduled_locally(id: String) {
        if (_inbox_state.value.current_folder == "scheduled") {
            _inbox_state.value = _inbox_state.value.copy(
                items = _inbox_state.value.items.filter { it.id != id },
            )
        }
        folder_cache["scheduled"]?.let { cached ->
            folder_cache["scheduled"] = cached.copy(items = cached.items.filter { it.id != id })
        }
    }

    private fun run_scheduled_action(
        id: String,
        success_message: Int,
        remove_locally: Boolean,
        scheduled_step: Int = 0,
        saved_message: Int? = null,
        action: suspend () -> Result<Any>,
    ) {
        viewModelScope.launch {
            val result = action()
            if (result.isSuccess) {
                confirm_stats_delta(begin_stats_delta(StatsDelta(scheduled = scheduled_step)))
                if (remove_locally) remove_scheduled_locally(id)
                val message = saved_message?.takeIf { result.getOrNull() == true } ?: success_message
                emit_toast(context.getString(message))
                load_stats()
                refresh()
            } else {
                val error = result.exceptionOrNull() ?: java.io.IOException()
                if (org.astermail.android.is_sending_limited(error)) return@launch
                if (error is ScheduledDraftCopyException) {
                    _scheduled_discard_ids.value = _scheduled_discard_ids.value + id
                    refresh()
                    return@launch
                }
                emit_toast(
                    if (error is org.astermail.android.api.ApiError.Conflict) {
                        context.getString(R.string.scheduled_already_sending)
                    } else {
                        org.astermail.android.localized_api_error(
                            context,
                            error,
                            context.getString(R.string.scheduled_action_failed),
                        )
                    },
                )
            }
        }
    }

    fun cancel_scheduled_without_copy() {
        val ids = _scheduled_discard_ids.value
        _scheduled_discard_ids.value = emptySet()
        ids.forEach { id ->
            run_scheduled_action(id, R.string.scheduled_cancelled, true, scheduled_step = -1) {
                repository.cancel_scheduled(id, without_copy = true)
            }
        }
    }

    fun keep_scheduled() {
        _scheduled_discard_ids.value = emptySet()
    }

    suspend fun fetch_scheduled_content(id: String): Result<ScheduledMessageContent?> =
        kotlinx.coroutines.withContext(Dispatchers.IO) { repository.fetch_scheduled_content(id) }

    fun delete_scheduled(id: String) =
        run_scheduled_action(
            id,
            R.string.scheduled_deleted,
            true,
            scheduled_step = -1,
            saved_message = R.string.scheduled_saved_to_drafts,
        ) { repository.cancel_scheduled(id) }

    fun cancel_scheduled(id: String) =
        run_scheduled_action(
            id,
            R.string.scheduled_cancelled,
            true,
            scheduled_step = -1,
            saved_message = R.string.scheduled_saved_to_drafts,
        ) { repository.cancel_scheduled(id) }


    fun send_scheduled_now(id: String) {
        if (org.astermail.android.api.SendingLimitBus.block_send()) return
        run_scheduled_action(id, R.string.scheduled_sending_now, true) { repository.send_scheduled_now(id) }
    }

    fun reschedule_scheduled(id: String, scheduled_at: String) {
        val scheduled_at_ms = runCatching { java.time.Instant.parse(scheduled_at).toEpochMilli() }.getOrNull()
        if (scheduled_at_ms != null && exceeds_sealed_schedule_window(scheduled_at_ms, System.currentTimeMillis())) {
            emit_toast(context.getString(R.string.scheduled_too_far_ahead))
            return
        }
        run_scheduled_action(id, R.string.scheduled_rescheduled, false) {
            repository.reschedule_scheduled(id, scheduled_at)
        }
    }

    fun refresh(announce_failure: Boolean = false) {
        val folder = _inbox_state.value.current_folder
        val read_filter = _inbox_state.value.read_filter
        if (_inbox_state.value.is_refreshing && refresh_job?.isActive == true) return
        val gen = account_generation
        load_more_failures = 0
        load_more_retry_at = 0L
        _inbox_state.update { it.copy(is_refreshing = true, is_loading_more = false) }
        repository.forget_decrypt_failures()
        envelope_refill_round.update { it + 1 }
        load_stats()
        val refresh_gen = ++refresh_generation
        inbox_load_generation++
        load_more_generation++
        inbox_load_job?.cancel()
        silent_revalidate_job?.cancel()
        load_more_job?.cancel()
        refresh_job?.cancel()
        refresh_job = viewModelScope.launch {
            kotlinx.coroutines.withTimeoutOrNull(PENDING_DRAIN_BEFORE_REFRESH_MS) {
                runCatching { repository.drain_pending_actions_now() }
            }
            TagCountEvents.notify_changed()
            val is_read = list_read_filter_query(read_filter)
            val include_envelope =
                if (envelopes_wanted) null else list_refresh_include_envelope(_inbox_state.value.items)
            val result = runCatching {
                kotlinx.coroutines.withTimeout(PULL_REFRESH_BACKSTOP_MS) {
                    fetch_for_folder(folder, is_read = is_read, has_attachments = list_attachment_filter_query(read_filter), include_envelope = include_envelope).getOrThrow()
                }
            }.map { page ->
                verify_loaded_rows(page, folder, is_read, include_envelope) {
                    account_generation == gen &&
                        refresh_generation == refresh_gen &&
                        _inbox_state.value.current_folder == folder &&
                        _inbox_state.value.read_filter == read_filter
                }
            }
            if (account_generation != gen) return@launch
            if (refresh_gen != refresh_generation) return@launch
            if (_inbox_state.value.current_folder != folder || _inbox_state.value.read_filter != read_filter) {
                _inbox_state.update { it.copy(is_refreshing = false) }
                return@launch
            }
            result.fold(
                onSuccess = { page ->
                    if (include_envelope == null) note_envelopes_fetched(page)
                    val prior = _inbox_state.value
                    val merge = merge_page(page, prior.items, folder)
                    val merged_items = apply_demo_overlay(
                        apply_tag_overrides(apply_category_overrides(apply_pin_overrides(apply_star_overrides(apply_read_and_reaction_overrides(merge.items))))),
                        folder,
                    )
                    _inbox_state.value = prior.copy(
                        items = merged_items,
                        is_loading = false,
                        is_refreshing = false,
                        list_loaded_at = override_clock_ms(),
                        initial = false,
                        cache_pending = false,
                        error = null,
                        has_more = if (merge.carried_deeper && prior.next_cursor != null) prior.has_more else page.has_more,
                        next_cursor = if (merge.carried_deeper && prior.next_cursor != null) prior.next_cursor else page.next_cursor,
                        total = page.total ?: prior.total,
                    )
                    if (read_filter_allows_cache_write(read_filter)) {
                        folder_cache[folder] = _inbox_state.value
                        folder_cache_time[folder] = System.currentTimeMillis()
                    } else {
                        filtered_list_time = System.currentTimeMillis()
                    }
                    search_index_manager.on_items_loaded(apply_read_overrides(page.items))
                    if (read_filter_allows_cache_write(read_filter)) reconcile_cache_window(folder, page)
                    search_index_manager.ensure_index_built()
                },
                onFailure = { t ->
                    val had_rows = _inbox_state.value.items.isNotEmpty()
                    _inbox_state.update {
                        it.copy(
                            is_refreshing = false,
                            is_loading = false,
                            initial = false,
                            cache_pending = false,
                            list_stale_since = 0L,
                            error = if (it.items.isEmpty() && !is_cancellation(t)) friendly_load_error(t) else null,
                        )
                    }
                    if (announce_failure && had_rows && !is_cancellation(t)) emit_toast(friendly_load_error(t))
                },
            )
        }
        refresh_job?.invokeOnCompletion {
            if (refresh_gen != refresh_generation) return@invokeOnCompletion
            val state = _inbox_state.value
            if (state.is_refreshing || state.is_loading || state.initial || state.cache_pending) {
                _inbox_state.value = state.copy(is_refreshing = false, is_loading = false, initial = false, cache_pending = false)
            }
        }
    }

    suspend fun get_or_create_thread_token(original_email_id: String, existing_thread_token: String?): String? =
        repository.get_or_create_thread_token(original_email_id, existing_thread_token)

    suspend fun check_post_quantum_coverage(
        recipients: List<String>,
        sender_email: String? = null,
    ): PostQuantumCoverage = repository.check_post_quantum_coverage(recipients, sender_email)

    suspend fun find_unregistered_aster_addresses(
        recipients: List<String>,
        sender_email: String? = null,
    ): List<String> = repository.find_unregistered_aster_addresses(recipients, sender_email)

    suspend fun require_encryption_setting(): Boolean? = repository.require_encryption_setting()

    suspend fun require_classified_recipients(recipients: List<String>): Result<Unit> =
        try {
            Result.success(repository.require_classified_recipients(recipients))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun accept_external_routes(recipients: List<String>): Boolean =
        repository.accept_external_routes(recipients)

    suspend fun verified_external_key_fingerprint_changes(
        recipients: List<String>,
        force_pgp: Boolean? = null,
        pgp_recipients: List<String> = emptyList(),
        ack_scope: String? = null,
    ): Result<List<RecipientKeyChange>> =
        repository.verified_external_key_fingerprint_changes(recipients, force_pgp, pgp_recipients, ack_scope)

    suspend fun recipient_lock_statuses(
        outside_recipients: List<String>,
    ): Map<String, org.astermail.android.crypto.RecipientLockStatus> =
        repository.recipient_lock_statuses(outside_recipients)

    fun open_draft_file(path: String?, stored: ByteArray): ByteArray = repository.open_draft_file(path, stored)

    fun prefetch_external_key_trust(recipients: List<String>) =
        repository.prefetch_external_key_trust(recipients)

    suspend fun acknowledge_external_key_fingerprint_change(
        change: RecipientKeyChange,
        ack_scope: String? = null,
    ): Boolean = repository.acknowledge_external_key_fingerprint_change(change, ack_scope)

    suspend fun send_email(
        to: List<String>,
        cc: List<String> = emptyList(),
        bcc: List<String> = emptyList(),
        subject: String,
        body_html: String,
        sender_email: String? = null,
        sender_display_name: String? = null,
        thread_token: String? = null,
        expires_at: String? = null,
        expiry_password: String? = null,
        attachments: List<ExternalAttachmentPayload> = emptyList(),
        sender_alias_hash: String? = null,
        suppress_branding: Boolean? = null,
        allow_non_post_quantum: Boolean = false,
        force_pgp: Boolean? = null,
        pgp_recipients: List<String> = emptyList(),
        ack_scope: String? = null,
        priority: String? = null,
        reply_to_id: String? = null,
        post_quantum_consent: Map<String, String> = emptyMap(),
        send_owner: String? = null,
        attach_public_key: Boolean = false,
    ): Result<org.astermail.android.api.send.SimpleSendResponse> = repository.durable_async {
        if (send_owner != null && !direct_send_owner_holds(send_owner)) {
            return@durable_async Result.failure(org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException(null))
        }
        val optimistic_id = repository.begin_direct_optimistic_send(
            thread_token = thread_token,
            reply_to_id = reply_to_id,
            sender_email = sender_email,
            sender_display_name = sender_display_name,
            to = to,
            cc = cc,
            bcc = bcc,
            subject = subject,
            body_html = body_html,
            has_attachments = attachments.isNotEmpty(),
            attachments = attachments,
        )
        var delivered = false
        var mail_item_id: String? = null
        try {
            val result = org.astermail.android.mail.ratchet.with_queued_send_owner(send_owner) {
                send_email_direct(
                    to, cc, bcc, subject, body_html, sender_email, sender_display_name, thread_token, expires_at,
                    expiry_password, attachments, sender_alias_hash, suppress_branding, allow_non_post_quantum,
                    force_pgp, pgp_recipients, ack_scope, priority, post_quantum_consent, attach_public_key,
                )
            }
            val response = result.getOrNull()
            delivered = result.isSuccess && response?.success == true
            mail_item_id = response?.mail_item_id
            result
        } finally {
            repository.finish_direct_optimistic_send(optimistic_id, delivered, mail_item_id)
        }
    }.await()

    private suspend fun send_email_direct(
        to: List<String>,
        cc: List<String>,
        bcc: List<String>,
        subject: String,
        body_html: String,
        sender_email: String?,
        sender_display_name: String?,
        thread_token: String?,
        expires_at: String?,
        expiry_password: String?,
        attachments: List<ExternalAttachmentPayload>,
        sender_alias_hash: String?,
        suppress_branding: Boolean?,
        allow_non_post_quantum: Boolean,
        force_pgp: Boolean?,
        pgp_recipients: List<String>,
        ack_scope: String?,
        priority: String?,
        post_quantum_consent: Map<String, String>,
        attach_public_key: Boolean,
    ): Result<org.astermail.android.api.send.SimpleSendResponse> {
        if (org.astermail.android.api.SendingLimitBus.block_send()) {
            return Result.failure(org.astermail.android.sending_limited_error())
        }
        val result = repository.send_email(
            to = to,
            cc = cc,
            bcc = bcc,
            subject = subject,
            body_html = body_html,
            sender_email = sender_email,
            sender_display_name = sender_display_name,
            thread_token = thread_token,
            expires_at = expires_at,
            expiry_password = expiry_password,
            attachments = attachments,
            sender_alias_hash = sender_alias_hash,
            suppress_branding = suppress_branding,
            allow_non_post_quantum = allow_non_post_quantum,
            force_pgp = force_pgp,
            pgp_recipients = pgp_recipients,
            ack_scope = ack_scope,
            priority = priority,
            post_quantum_consent = post_quantum_consent,
            attach_public_key = attach_public_key,
        )
        if (result.isSuccess && result.getOrNull()?.success == true) {
            invalidate_caches(listOf("sent", "drafts"))
            repository.notify_send_success(result.getOrNull()?.mail_item_id)
        }
        return result
    }

    val search_index_progress: StateFlow<IndexProgress?> = search_index_manager.index_progress

    val search_index_complete: StateFlow<Boolean> = search_index_manager.index_complete

    private val _search_walk_active = MutableStateFlow(false)
    val search_walk_active: StateFlow<Boolean> = _search_walk_active.asStateFlow()

    val search_body_index_complete: StateFlow<Boolean> = search_index_manager.body_index_complete
    val search_folder_bodies_revision: StateFlow<Int> = search_index_manager.folder_bodies_revision

    val search_index_paused: StateFlow<Boolean> = search_index_manager.index_paused

    fun pause_search_indexing() {
        search_index_manager.pause_indexing()
    }

    fun resume_search_indexing() {
        search_index_manager.resume_indexing()
    }

    val pending_undo_send: StateFlow<MailRepository.PendingUndoSend?> = repository.pending_undo_send

    val send_problem: StateFlow<Boolean> = repository.send_problem

    val failed_send_count: StateFlow<Int> = repository.failed_send_count

    fun dismiss_send_problem() {
        repository.clear_send_problem()
    }

    fun retry_failed_sends() {
        if (org.astermail.android.api.SendingLimitBus.block_send()) {
            repository.clear_send_problem()
            return
        }
        viewModelScope.launch { runCatching { repository.retry_failed_sends() } }
    }

    fun discard_failed_sends() {
        viewModelScope.launch { runCatching { repository.discard_failed_sends() } }
    }

    val failed_send_notice: StateFlow<FailedSendNotice?> = repository.failed_send_notice

    fun retry_failed_send(pending_id: String, allow_non_post_quantum: Boolean = false) {
        if (org.astermail.android.api.SendingLimitBus.block_send()) {
            dismiss_failed_send(pending_id)
            return
        }
        viewModelScope.launch { runCatching { repository.retry_failed_send(pending_id, allow_non_post_quantum) } }
    }

    fun retry_pending_send(message_id: String) {
        val pending_id = optimistic_send_pending_id(message_id) ?: return
        retry_failed_send(pending_id)
    }

    fun trust_new_keys_and_retry(pending_id: String, recipients: List<String>) {
        release_acknowledged(recipients.flatMap { identity_pins.acknowledge_sender(it) })
        retry_failed_send(pending_id)
    }

    suspend fun approve_account_key(account: String?, recipient: String, fingerprint: String): Boolean = try {
        repository.approve_account_key(account, recipient, fingerprint)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    fun approve_account_key_and_retry(pending_id: String, account: String?, recipient: String, fingerprint: String) {
        viewModelScope.launch {
            if (approve_account_key(account, recipient, fingerprint)) {
                retry_failed_send(pending_id)
            } else {
                emit_toast(context.getString(R.string.send_key_check_failed))
            }
        }
    }

    fun accept_external_routes_and_retry(pending_id: String, recipients: List<String>) {
        viewModelScope.launch {
            val accepted = try {
                repository.accept_external_routes(recipients)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (accepted) {
                retry_failed_send(pending_id)
            } else {
                emit_toast(context.getString(R.string.send_key_check_failed))
            }
        }
    }

    fun discard_failed_send(pending_id: String) {
        viewModelScope.launch { runCatching { repository.discard_failed_send(pending_id) } }
    }

    fun dismiss_failed_send(pending_id: String) {
        viewModelScope.launch { runCatching { repository.dismiss_failed_send(pending_id) } }
    }

    private val preload_requester: (String) -> Unit = { id ->
        if (!on_metered_network(context)) preload_message(id)
    }
    private val visible_preload_requester: (List<String>) -> Unit = { ids -> preload_visible(ids) }

    init {
        message_preloader.bind_requester(preload_requester)
        message_preloader.bind_visible_requester(visible_preload_requester)
        live_sync_hub.register(this)
        seed_inbox_attachment_flags()
        observe_pending_actions()
        viewModelScope.launch {
            MailReadEvents.events.collect { apply_notification_read(it) }
        }
        viewModelScope.launch {
            runCatching { sent_mail_reseal_finisher.finish_pending() }
        }
        runCatching { account_data_conversion.schedule() }
        runCatching { device_recovery.schedule() }
        viewModelScope.launch {
            org.astermail.android.api.network.low_network_state.is_active
                .drop(1)
                .distinctUntilChanged()
                .collect { set_page_size(configured_page_size) }
        }
        viewModelScope.launch {
            repository.new_mail_events.collect {
                if (foreground_check()) {
                    silent_revalidate(_inbox_state.value.current_folder)
                } else {
                    resume_stale = true
                }
            }
        }
        viewModelScope.launch {
            repository.send_result_events.collect { result ->
                val failure = result.exceptionOrNull()
                val delivered = result.isSuccess || failure is SentCopyAttachmentException
                if (delivered) {
                    invalidate_caches(listOf("sent", "drafts"))
                    load_stats(force = true)
                    viewModelScope.launch {
                        repeat(2) { attempt ->
                            kotlinx.coroutines.delay(if (attempt == 0) 1_200L else 5_000L)
                            invalidate_caches(listOf("sent", "drafts"))
                            load_stats(force = true)
                            val current = _inbox_state.value.current_folder
                            if (current == "sent" || current == "drafts") {
                                silent_revalidate(current)
                            }
                        }
                    }
                    refresh_thread_after_send()
                }
                if (failure != null && !org.astermail.android.is_sending_limited(failure)) {
                    emit_toast(send_result_message(failure))
                }
            }
        }
    }

    private fun send_result_message(error: Throwable): String {
        val message = send_result_message_for(error)
        if (message.res_id == R.string.send_problem_failed_message) {
            return org.astermail.android.localized_api_error(
                context,
                error,
                context.getString(R.string.send_problem_failed_message),
            )
        }
        return if (message.arg == null) {
            context.getString(message.res_id)
        } else {
            context.getString(message.res_id, message.arg)
        }
    }

    suspend fun schedule_send_with_undo(
        to: List<String>,
        cc: List<String>,
        bcc: List<String>,
        subject: String,
        body_html: String,
        sender_email: String?,
        sender_display_name: String?,
        thread_token: String? = null,
        expires_at: String? = null,
        expiry_password: String? = null,
        attachments: List<ExternalAttachmentPayload> = emptyList(),
        sender_alias_hash: String? = null,
        suppress_branding: Boolean? = null,
        undo_seconds: Int,
        draft_id: String? = null,
        allow_non_post_quantum: Boolean = false,
        reply_to_id: String? = null,
        force_pgp: Boolean? = null,
        pgp_recipients: List<String> = emptyList(),
        ack_scope: String? = null,
        priority: String? = null,
        post_quantum_consent: Map<String, String> = emptyMap(),
        send_owner: String? = null,
        forward_source_id: String? = null,
        attach_public_key: Boolean? = null,
    ): Result<String> {
        if (org.astermail.android.api.SendingLimitBus.block_send()) {
            return Result.failure(org.astermail.android.sending_limited_error())
        }
        if (send_owner != null && !direct_send_owner_holds(send_owner)) {
            return Result.failure(org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException(null))
        }
        return repository.schedule_send_with_undo(
            to = to,
            cc = cc,
            bcc = bcc,
            subject = subject,
            body_html = body_html,
            sender_email = sender_email,
            sender_display_name = sender_display_name,
            thread_token = thread_token,
            expires_at = expires_at,
            expiry_password = expiry_password,
            attachments = attachments,
            sender_alias_hash = sender_alias_hash,
            suppress_branding = suppress_branding,
            undo_seconds = undo_seconds,
            draft_id = draft_id,
            allow_non_post_quantum = allow_non_post_quantum,
            reply_to_id = reply_to_id,
            force_pgp = force_pgp,
            pgp_recipients = pgp_recipients,
            ack_scope = ack_scope,
            priority = priority,
            post_quantum_consent = post_quantum_consent,
            send_owner = send_owner,
            forward_source_id = forward_source_id,
            attach_public_key = attach_public_key,
        )
    }

    suspend fun public_key_export_for(sender_email: String?): org.astermail.android.crypto.PublicKeyExport? =
        repository.public_key_export_for(sender_email)

    suspend fun save_draft(
        subject: String,
        body_html: String,
        sender_email: String? = null,
        to: List<String> = emptyList(),
        cc: List<String> = emptyList(),
        bcc: List<String> = emptyList(),
        existing_draft_id: String? = null,
        draft_type: String = "new",
        reply_to_id: String? = null,
        thread_token: String? = null,
        session_id: String? = null,
        on_id_assigned: ((String) -> Unit)? = null,
        attachments: List<ExternalAttachmentPayload> = emptyList(),
        send_owner: String? = null,
        on_attachments_left_out: (() -> Unit)? = null,
        send_options: DraftSendOptions = DraftSendOptions(),
    ): Result<String> {
        val result = repository.save_draft(
            subject = subject,
            send_options = send_options,
            body_html = body_html,
            sender_email = sender_email,
            to = to,
            cc = cc,
            bcc = bcc,
            existing_draft_id = existing_draft_id,
            draft_type = draft_type,
            reply_to_id = reply_to_id,
            thread_token = thread_token,
            session_id = session_id,
            on_id_assigned = on_id_assigned,
            attachments = attachments,
            queue_offline = true,
            send_owner = send_owner,
            on_attachments_left_out = on_attachments_left_out,
        )
        if (result.isSuccess && repository.is_network_available()) invalidate_caches(listOf("drafts"))
        return result
    }

    fun save_draft_and_finish(
        subject: String,
        body_html: String,
        sender_email: String? = null,
        to: List<String> = emptyList(),
        cc: List<String> = emptyList(),
        bcc: List<String> = emptyList(),
        existing_draft_id: String? = null,
        draft_type: String = "new",
        reply_to_id: String? = null,
        thread_token: String? = null,
        session_id: String? = null,
        attachments_loader: (suspend () -> DraftAttachmentLoad)? = null,
        send_owner: String? = null,
        on_complete: (Boolean, DraftAttachmentProblem?) -> Unit,
        send_options: DraftSendOptions = DraftSendOptions(),
    ) {
        viewModelScope.launch {
            var attachment_problem: DraftAttachmentProblem? = null
            val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                val loaded = attachments_loader?.let { loader ->
                    try {
                        loader()
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (t: Throwable) {
                        DraftAttachmentLoad(problem = DraftAttachmentProblem.TooLarge)
                    }
                } ?: DraftAttachmentLoad()
                attachment_problem = loaded.problem
                if (loaded.would_drop_saved_file(existing_draft_id)) {
                    return@withContext Result.failure(IllegalStateException("attachment unreadable"))
                }
                repository.save_draft(
                    send_options = send_options,
                    subject = subject,
                    body_html = body_html,
                    sender_email = sender_email,
                    to = to,
                    cc = cc,
                    bcc = bcc,
                    existing_draft_id = existing_draft_id,
                    draft_type = draft_type,
                    reply_to_id = reply_to_id,
                    thread_token = thread_token,
                    session_id = session_id,
                    attachments = loaded.payloads,
                    queue_offline = true,
                    send_owner = send_owner,
                    on_attachments_left_out = { attachment_problem = DraftAttachmentProblem.TooLarge },
                )
            }
            if (result.isSuccess) {
                if (repository.is_network_available()) runCatching { invalidate_caches(listOf("drafts")) }
                if (repository.take_draft_copy_notice(result.getOrNull())) {
                    runCatching { emit_toast(context.getString(R.string.draft_saved_as_copy)) }
                } else if (attachment_problem == null) {
                    runCatching {
                        emit_toast(context.getString(R.string.email_saved_as_draft))
                    }
                }
            } else if (result.exceptionOrNull() !is DraftSessionClosedException) {
                runCatching {
                    emit_toast(context.getString(R.string.failed_to_save_draft))
                }
            }
            on_complete(result.isSuccess, attachment_problem)
        }
    }

    suspend fun schedule_email(
        to: List<String>,
        cc: List<String> = emptyList(),
        bcc: List<String> = emptyList(),
        subject: String,
        body_html: String,
        sender_email: String? = null,
        sender_display_name: String? = null,
        scheduled_at: String,
        sender_alias_hash: String? = null,
        allow_non_post_quantum: Boolean = false,
        post_quantum_consent: Map<String, String> = emptyMap(),
        send_owner: String? = null,
    ): Result<String> {
        if (org.astermail.android.api.SendingLimitBus.block_send()) {
            return Result.failure(org.astermail.android.sending_limited_error())
        }
        if (send_owner != null && !direct_send_owner_holds(send_owner)) {
            return Result.failure(org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException(null))
        }
        return repository.schedule_email(
            subject = subject,
            body_html = body_html,
            sender_email = sender_email,
            sender_display_name = sender_display_name,
            to = to,
            cc = cc,
            bcc = bcc,
            scheduled_at = scheduled_at,
            sender_alias_hash = sender_alias_hash,
            allow_non_post_quantum = allow_non_post_quantum,
            post_quantum_consent = post_quantum_consent,
            send_owner = send_owner,
        )
    }

    private fun thread_item_from_mail_item(
        raw: org.astermail.android.api.mail.MailItem,
    ): org.astermail.android.api.mail.ThreadMessageItem =
        org.astermail.android.api.mail.ThreadMessageItem(
            id = raw.id,
            item_type = raw.item_type,
            encrypted_envelope = raw.encrypted_envelope,
            envelope_nonce = raw.envelope_nonce,
            encrypted_metadata = raw.encrypted_metadata,
            metadata_nonce = raw.metadata_nonce,
            metadata_version = raw.metadata_version,
            is_external = raw.is_external,
            system_origin = raw.system_origin,
            has_recipient_key = raw.has_recipient_key,
            ephemeral_key = raw.ephemeral_key,
            ephemeral_pq_key = raw.ephemeral_pq_key,
            send_status = raw.send_status,
            send_error = raw.send_error,
            message_ts = raw.message_ts,
            created_at = raw.created_at,
            metadata = raw.metadata,
            is_trashed = raw.is_trashed,
            spf_result = raw.spf_result,
            dkim_result = raw.dkim_result,
            dmarc_result = raw.dmarc_result,
            sender_aligned = raw.sender_aligned,
            sender_verified = raw.sender_verified,
            sender_verified_domain = raw.sender_verified_domain,
            is_reaction = raw.is_reaction,
            message_group_id = raw.message_group_id,
            reactions = raw.reactions,
            routing_token = if (raw.item_type == "received") raw.routing_token else null,
        )

    private suspend fun item_to_single_message(source_item: InboxItem): ThreadMessageDecrypted {
        val item = repository.resolve_missing_envelope(source_item)
        val thread_item = thread_item_from_mail_item(item.raw_item)
        val decrypted = repository.decrypt_single_thread_message(thread_item)
        return if (decrypted.sender_name.isNotBlank() || decrypted.body_text.isNotBlank() || decrypted.body_html != null) {
            decrypted
        } else {
            decrypted.copy(
                sender_name = item.sender_name,
                sender_email = item.sender_email,
                body_text = item.preview,
                display_sender_name = item.display_sender_name,
                display_sender_email = item.display_sender_email,
            )
        }
    }

    private fun folder_matches(folder: String, item: InboxItem): Boolean =
        folder_matches_item(folder, item)

    private fun is_timeout_failure(t: Throwable?): Boolean = when (t) {
        null -> false
        is kotlinx.coroutines.TimeoutCancellationException -> true
        is io.ktor.client.plugins.HttpRequestTimeoutException -> true
        is io.ktor.client.network.sockets.ConnectTimeoutException -> true
        is java.net.SocketTimeoutException -> true
        else -> false
    }

    private fun is_cancellation(t: Throwable?): Boolean =
        t is kotlinx.coroutines.CancellationException && t !is kotlinx.coroutines.TimeoutCancellationException

    private fun is_offline_failure(t: Throwable?): Boolean = when (t) {
        null -> false
        is io.ktor.client.network.sockets.ConnectTimeoutException -> true
        is java.net.UnknownHostException -> true
        is java.net.ConnectException -> true
        else -> false
    }

    private fun open_failure_message(t: Throwable?): Int = when {
        !repository.is_network_available() -> R.string.message_unavailable_offline
        t != null && is_timeout_failure(t) -> R.string.error_timeout
        else -> R.string.error_server_unreachable
    }

    private fun friendly_load_error(t: Throwable): String {
        val res = when {
            is_timeout_failure(t) -> R.string.error_timeout
            t is org.astermail.android.api.ApiError.ServerError -> R.string.error_server
            t is org.astermail.android.api.ApiError.NetworkError ||
                t is java.net.UnknownHostException ||
                t is java.net.ConnectException ||
                t is java.io.IOException -> connection_failure_text(repository.is_network_available())
            else -> R.string.error_generic
        }
        return context.getString(res)
    }

    private suspend fun fetch_for_folder(
        folder: String,
        cursor: String? = null,
        limit: Int = page_size,
        is_read: Boolean? = null,
        has_attachments: Boolean? = null,
        include_envelope: Boolean? = null,
    ): Result<InboxPage> = when (folder) {
        "inbox" -> repository.fetch_inbox(limit = limit, cursor = cursor, order = list_order, is_read = is_read, has_attachments = has_attachments, include_envelope = include_envelope)
        "sent" -> repository.fetch_sent(limit = limit, cursor = cursor, order = list_order, is_read = is_read, has_attachments = has_attachments, include_envelope = include_envelope)
        "drafts" -> repository.fetch_drafts(limit = limit, cursor = cursor)
        "starred" -> repository.fetch_starred(limit = limit, cursor = cursor, order = list_order, is_read = is_read, has_attachments = has_attachments, include_envelope = include_envelope)
        "trash" -> repository.fetch_trash(limit = limit, cursor = cursor, order = list_order, is_read = is_read, has_attachments = has_attachments, include_envelope = include_envelope)
        "spam" -> repository.fetch_spam(limit = limit, cursor = cursor, order = list_order, is_read = is_read, has_attachments = has_attachments, include_envelope = include_envelope)
        "archive" -> repository.fetch_archive(limit = limit, cursor = cursor, order = list_order, is_read = is_read, has_attachments = has_attachments, include_envelope = include_envelope)
        "scheduled" -> repository.fetch_scheduled(limit = limit, cursor = cursor, order = list_order)
        "snoozed" -> repository.fetch_snoozed(limit = limit, cursor = cursor, order = list_order, is_read = is_read, has_attachments = has_attachments)
        else -> when {
            is_all_mail_folder(folder) -> repository.fetch_inbox(
                limit = limit,
                cursor = cursor,
                item_type = "all",
                order = list_order,
                include_spam = all_mail_includes_spam(folder),
                include_trash = all_mail_includes_trash(folder),
                is_read = is_read,
                has_attachments = has_attachments,
                include_envelope = include_envelope,
            )
            folder.startsWith("label:") -> {
                val label_token = folder.removePrefix("label:")
                repository.fetch_inbox(limit = limit, item_type = null, label_token = label_token, offset = cursor?.toIntOrNull(), order = list_order, is_read = is_read, has_attachments = has_attachments, include_envelope = include_envelope)
            }
            folder.startsWith("tag:") -> {
                val tag_token = folder.removePrefix("tag:")
                repository.fetch_inbox(limit = limit, item_type = null, tag_token = tag_token, offset = cursor?.toIntOrNull(), order = list_order, is_read = is_read, has_attachments = has_attachments, include_envelope = include_envelope)
            }
            folder.startsWith("routing:") -> {
                val routing_scope = parse_alias_routing_folder(folder)
                    ?: alias_routing_scope(folder.removePrefix("routing:"), alias_direction_all)
                repository.fetch_inbox(
                    limit = limit,
                    item_type = null,
                    routing_token = routing_scope.routing_token,
                    offset = cursor?.toIntOrNull(),
                    order = list_order,
                    direction = alias_direction_query(routing_scope.direction),
                    is_read = is_read,
                    has_attachments = has_attachments,
                    include_envelope = include_envelope,
                )
            }
            !is_folder_token(folder) -> Result.success(
                InboxPage(items = emptyList(), has_more = false, next_cursor = null, total = 0),
            )
            else -> repository.fetch_inbox(limit = limit, item_type = null, label_token = folder, offset = cursor?.toIntOrNull(), order = list_order, is_read = is_read, has_attachments = has_attachments, include_envelope = include_envelope)
        }
    }
}

internal data class CategoryOverride(
    val display: String,
    val category: String?,
    val pinned: Boolean,
    val at: Long,
)

internal fun is_category_movable(item: InboxItem): Boolean {
    if (item.is_trashed || item.is_spam || item.is_archived) return false
    if (is_primary_locked_item(item)) return false
    val item_type = item.raw_item.item_type
    return item_type == null || item_type == "received"
}

internal fun category_state_matches(item: InboxItem, display: String, category: String?, pinned: Boolean): Boolean {
    val meta = item.raw_item.metadata
    return item.category == display &&
        meta?.category == category &&
        (meta?.category_pinned == true) == (pinned && category != null)
}

internal fun with_category_state(
    item: InboxItem,
    display: String,
    category: String?,
    pinned: Boolean,
    raw: org.astermail.android.api.mail.MailItem = item.raw_item,
): InboxItem {
    val meta = (raw.metadata ?: org.astermail.android.api.mail.MailItemMetadata())
        .copy(category = category, category_pinned = pinned && category != null)
    return item.copy(category = display, raw_item = raw.copy(metadata = meta))
}

internal fun with_category(
    item: InboxItem,
    category: String,
    raw: org.astermail.android.api.mail.MailItem = item.raw_item,
): InboxItem = with_category_state(item, category, category, true, raw)

internal fun restore_category(item: InboxItem, before: InboxItem): InboxItem {
    val before_meta = before.raw_item.metadata
    val meta = item.raw_item.metadata?.copy(
        category = before_meta?.category,
        category_pinned = before_meta?.category_pinned ?: false,
    )
    return item.copy(
        category = before.category,
        raw_item = item.raw_item.copy(
            metadata = meta,
            encrypted_metadata = before.raw_item.encrypted_metadata,
            metadata_nonce = before.raw_item.metadata_nonce,
        ),
    )
}

fun org.astermail.android.storage.search.DecryptedMailEntity.to_inbox_item(): InboxItem = InboxItem(
    id = id,
    thread_token = thread_token,
    thread_message_count = thread_message_count,
    sender_name = sender_name,
    sender_email = sender_email,
    subject = subject,
    preview = preview,
    timestamp = timestamp,
    is_read = is_read,
    is_starred = is_starred,
    is_encrypted = is_encrypted,
    has_attachments = has_attachments,
    is_trashed = is_trashed,
    is_archived = is_archived,
    is_spam = is_spam,
    labels = if (labels.isBlank()) emptyList() else labels.split(","),
    tag_tokens = tag_tokens?.split(",")?.filter { it.isNotBlank() } ?: emptyList(),
    category = category,
    received_on = received_on,
    display_sender_name = display_sender_name,
    display_sender_email = display_sender_email,
    to_addresses = to_addresses?.split(",")?.filter { it.isNotBlank() } ?: emptyList(),
    routing_token = routing_token,
    sender_verification = sender_verification,
    raw_item = org.astermail.android.api.mail.MailItem(
        id = id,
        item_type = item_type,
        spf_result = spf_result,
        dkim_result = dkim_result,
        dmarc_result = dmarc_result,
        sender_aligned = sender_aligned,
        sender_verified = sender_verified,
        sender_verified_domain = sender_verified_domain,
        is_external = is_external,
        system_origin = system_origin,
        has_recipient_key = has_recipient_key,
        thread_token = thread_token,
        routing_token = routing_token,
        tag_tokens = tag_tokens?.split(",")?.filter { it.isNotBlank() } ?: emptyList(),
        metadata = if (is_pinned) {
            org.astermail.android.api.mail.MailItemMetadata(is_pinned = true)
        } else {
            null
        },
    ),
)

private val folders_keeping_archived = setOf("archive", "starred", "snoozed", "sent")

private val CURSOR_PAGED_FOLDERS = setOf("inbox", "sent", "drafts", "starred", "trash", "spam", "archive", "snoozed")

internal fun resume_retry_due(loaded_at: Long?, resumed_at: Long): Boolean =
    loaded_at == null || loaded_at < resumed_at

internal const val TAB_SCAN_MIN_ROWS = 10
internal const val TAB_SCAN_MAX_PAGES = 8

internal const val TAB_SCAN_BUDGET_MS = 3_000L

internal fun tab_scan_continues(
    tab_filtered: Boolean,
    tab_rows_added: Int,
    pages_scanned: Int,
    has_more: Boolean,
    elapsed_ms: Long = 0L,
): Boolean = tab_filtered &&
    has_more &&
    tab_rows_added < TAB_SCAN_MIN_ROWS &&
    pages_scanned < TAB_SCAN_MAX_PAGES &&
    elapsed_ms < TAB_SCAN_BUDGET_MS

internal fun tab_scan_rows_gained(rows: List<InboxItem>, tab_filter: (InboxItem) -> Boolean): Int =
    rows.count { it.is_envelope_missing || tab_filter(it) }

internal const val NEW_ROW_FILL_BUDGET_MS = 4_000L
internal const val PRELOAD_JOIN_WAIT_MS = 1_000L
internal const val NOTIFICATION_SYNC_WAIT_MS = 10_000L
internal const val KEY_CHANGE_SETTLE_MS = 300L

internal fun row_wants_envelope(item: InboxItem): Boolean =
    item.is_pgp_placeholder || (item.is_envelope_missing && item.is_decrypt_pending)

internal fun list_refresh_include_envelope(shown: List<InboxItem>, asked: Set<String> = emptySet()): Boolean? =
    if (shown.any(::inbox_row_is_settled) && shown.none { row_wants_envelope(it) && it.id !in asked }) false else null

internal fun shown_list_needs_first_sync(
    list_loaded_at: Long,
    is_refreshing: Boolean,
    load_active: Boolean,
    revalidate_active: Boolean,
): Boolean = list_loaded_at <= 0L && !is_refreshing && !load_active && !revalidate_active

internal fun stats_stale(stats_loaded_at: Long, now: Long): Boolean =
    stats_loaded_at <= 0L || now - stats_loaded_at >= STATS_TTL_MS

internal fun resume_refresh_due(backgrounded_at: Long, foregrounded_at: Long): Boolean =
    backgrounded_at > 0L && foregrounded_at - backgrounded_at >= RESUME_REFRESH_AFTER_MS

internal fun fallback_tick_due(
    live_sync_connected: Boolean,
    list_loaded_at: Long,
    last_live_event_at: Long,
    now: Long,
): Boolean =
    !live_sync_connected ||
        list_loaded_at <= 0L ||
        last_live_event_at > list_loaded_at ||
        now - list_loaded_at !in 0L until LIVE_SYNC_FALLBACK_MAX_AGE_MS

internal fun folder_uses_offset_cursor(folder: String): Boolean = when {
    folder == "scheduled" -> true
    folder in CURSOR_PAGED_FOLDERS || is_all_mail_folder(folder) -> false
    folder.startsWith("label:") || folder.startsWith("tag:") || folder.startsWith("routing:") -> true
    else -> is_folder_token(folder)
}

internal fun rebase_offset_cursor(cursor: String, loaded_count: Int): String {
    val offset = cursor.toIntOrNull() ?: return cursor
    return minOf(offset, maxOf(0, loaded_count)).toString()
}

internal fun scope_toast_count(changed_messages: Int, selection_total: Int): Int =
    if (selection_total > 0) minOf(changed_messages, selection_total) else changed_messages

internal fun scope_conversation_total(
    folder: String,
    listed_folder: String,
    listed_total: Int,
    inbox_count: Int,
): Int = when {
    listed_folder == folder && listed_total > 0 -> listed_total
    folder == "inbox" -> inbox_count
    else -> 0
}

internal fun merge_scope_read_ids(
    live: List<String>,
    loaded: Set<String>,
    collected: List<String>,
): List<String> = (live + collected.filter { it !in loaded }).distinct()

internal fun folder_keeps_archived(folder: String): Boolean =
    folder in folders_keeping_archived ||
        is_all_mail_folder(folder) ||
        folder.startsWith("label:") ||
        folder.startsWith("tag:") ||
        folder.startsWith("routing:")

internal fun folder_known_empty(folder: String, stats: MailUserStatsResponse?): Boolean {
    if (stats == null) return false
    val count = when (folder) {
        "drafts" -> stats.drafts
        "scheduled" -> stats.scheduled
        "snoozed" -> stats.snoozed
        "starred" -> stats.starred
        "archive" -> stats.archived
        "spam" -> stats.spam
        "trash" -> stats.trash
        else -> return false
    }
    return count == 0
}

internal fun folder_matches_item(folder: String, item: InboxItem): Boolean = when (folder) {
    "inbox" -> !item.is_trashed && !item.is_archived && !item.is_spam && item.labels.isEmpty()
    "starred" -> item.is_starred && !item.is_trashed && !item.is_spam
    "trash" -> item.is_trashed
    "spam" -> item.is_spam
    "archive" -> item.is_archived && !item.is_trashed && !item.is_spam
    "sent" -> item.raw_item.item_type == "sent" && !item.is_trashed && !item.is_spam && !item.is_moved_out_of_sent
    "drafts" -> item.raw_item.item_type == "draft" && !item.is_trashed
    "scheduled" -> item.raw_item.item_type == "scheduled" && !item.is_trashed
    "outbox" -> item.raw_item.item_type == "outbox" && !item.is_trashed
    "snoozed" -> !item.is_trashed && !item.is_spam
    else -> when {
        is_all_mail_folder(folder) ->
            (all_mail_includes_trash(folder) || !item.is_trashed) &&
                (all_mail_includes_spam(folder) || !item.is_spam)
        folder.startsWith("label:") -> {
            val token = folder.removePrefix("label:")
            item.labels.contains(token) && !item.is_trashed && !item.is_spam
        }
        folder.startsWith("tag:") -> {
            val token = folder.removePrefix("tag:")
            item.tag_tokens.contains(token) && !item.is_trashed && !item.is_spam
        }
        folder.startsWith("routing:") -> {
            val scope = parse_alias_routing_folder(folder)
            val matches_received = scope != null && item.routing_token == scope.routing_token
            !item.is_trashed && !item.is_spam &&
                (matches_received || scope?.direction != alias_direction_received)
        }
        else -> item.labels.contains(folder) && !item.is_trashed && !item.is_spam
    }
}

internal data class SendResultMessage(val res_id: Int, val arg: Int?)

internal fun send_result_message_for(error: Throwable): SendResultMessage = when (error) {
    is TransientSendException -> SendResultMessage(R.string.send_still_trying, null)
    is MixedRecipientsPasswordException -> SendResultMessage(R.string.password_needs_outside_recipients_only, null)
    is SentCopyAttachmentException ->
        SendResultMessage(R.string.sent_copy_attachments_missing, error.failed_count)
    else -> SendResultMessage(R.string.send_problem_failed_message, null)
}

internal fun list_count_refreshing(state: InboxUiState): Boolean =
    state.list_stale_since > 0L &&
        state.list_loaded_at < state.list_stale_since &&
        state.error == null
