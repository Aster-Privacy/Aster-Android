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

package org.astermail.android.family

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.astermail.android.api.ApiError
import org.astermail.android.api.api_error_code
import org.astermail.android.api.family.FAMILY_ACCOUNT_NOT_ELIGIBLE_CODE
import org.astermail.android.api.family.FAMILY_ALREADY_MEMBER_CODE
import org.astermail.android.api.family.FAMILY_CONFIRMATION_REQUIRED_CODE
import org.astermail.android.api.family.FAMILY_FULL_CODE
import org.astermail.android.api.family.FAMILY_INVITE_GONE_CODE
import org.astermail.android.api.family.FAMILY_INVITE_OTHER_ACCOUNT_CODE
import org.astermail.android.api.family.FAMILY_OTHER_FAMILY_CODE
import org.astermail.android.api.family.FAMILY_POLICY_CHANGED_CODE
import org.astermail.android.api.family.FAMILY_RULE_CHANGED_CODE
import org.astermail.android.api.family.FAMILY_UNAVAILABLE_CODE
import org.astermail.android.api.family.FamilyApi
import org.astermail.android.api.family.FamilyInvitation
import org.astermail.android.api.family.FamilyInvitePreview
import org.astermail.android.auth.same_account
import org.astermail.android.storage.PendingFamilyInvite

object family_invite_states {
    const val ready = "ready"
    const val other_family = "other_family"
    const val full = "full"
    const val unavailable = "unavailable"
    const val other_account = "other_account"
    const val already_member = "already_member"
    const val not_eligible = "not_eligible"
    const val gone = "gone"
}

enum class family_invite_failure { offline, server, rate_limited }

enum class family_invite_step { open_link, accept, decline }

sealed interface family_invite_prompt {
    data object checking : family_invite_prompt
    data class confirm(val invitation: FamilyInvitation, val from_link: Boolean) : family_invite_prompt
    data class confirm_decline(val invitation: FamilyInvitation) : family_invite_prompt
    data class working(val step: family_invite_step) : family_invite_prompt
    data class joined(val invitation: FamilyInvitation?) : family_invite_prompt
    data class blocked(val invitation: FamilyInvitation, val from_link: Boolean) : family_invite_prompt
    data class retry(
        val failure: family_invite_failure,
        val step: family_invite_step,
        val invitation: FamilyInvitation?,
    ) : family_invite_prompt
    data class sign_in_needed(val preview: FamilyInvitePreview?) : family_invite_prompt
}

data class family_invites_state(
    val account_id: String? = null,
    val invitations: List<FamilyInvitation> = emptyList(),
    val is_loading: Boolean = false,
    val load_failed: Boolean = false,
    val busy_id: String? = null,
    val prompt: family_invite_prompt? = null,
    val link_serial: Int = 0,
    val joined_serial: Int = 0,
) {
    fun visible_to(active_account_id: String?): List<FamilyInvitation> =
        if (active_account_id != null && active_account_id == account_id) invitations else emptyList()

    fun ready_for(active_account_id: String?): FamilyInvitation? =
        visible_to(active_account_id).firstOrNull { it.state == family_invite_states.ready }
}

class FamilyInvitesController(
    private val api: () -> FamilyApi,
    private val store: PendingFamilyInvite,
    private val current_account: () -> String?,
    private val scope: CoroutineScope,
    private val now_ms: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) },
) {
    private data class resume_key(val account_id: String?, val link_serial: Int)

    private val _state = MutableStateFlow(family_invites_state())
    val state: StateFlow<family_invites_state> = _state.asStateFlow()

    private val store_lock = Mutex()
    private val handled_ids = mutableSetOf<String>()
    private var link: family_invite_link? = null
    private var link_owner: String? = null
    private var keeps_link_for_switch = false
    private var last_resume: resume_key? = null
    private var seen_serial = 0
    private var list_job: Job? = null
    private var list_again = false
    private var last_list_ms: Long? = null
    private var step_job: Job? = null
    private var is_sending = false
    private var sent_link: String? = null
    private var approved: FamilyInvitation? = null

    fun open_link(opened: family_invite_link) {
        if (is_sending && link?.value == opened.value) return
        link = opened
        link_owner = null
        keeps_link_for_switch = false
        if (approved != null && !is_sending) approved = null
        scope.launch { store_lock.withLock { if (link?.value == opened.value) store.write(opened.value) } }
        _state.update { it.copy(link_serial = it.link_serial + 1) }
    }

    fun set_account(account_id: String?) {
        val previous_id = _state.value.account_id
        if (previous_id == account_id) return
        list_job?.cancel()
        list_job = null
        list_again = false
        last_list_ms = null
        step_job?.cancel()
        step_job = null
        is_sending = false
        approved = null
        sent_link = null
        handled_ids.clear()
        last_resume = null
        _state.update {
            family_invites_state(
                account_id = account_id,
                link_serial = it.link_serial,
                joined_serial = it.joined_serial,
            )
        }
        settle_link(previous_id, account_id)
    }

    suspend fun forget_link() {
        scope.launch {
            set_account(null)
            show(null)
            discard_link().join()
        }.join()
    }

    suspend fun end_session(account_id: String) {
        scope.launch {
            val current_id = _state.value.account_id
            when {
                same_account(current_id, account_id) -> set_account(null)
                current_id == null && !keeps_link_for_switch -> hold_link(account_id)
            }
        }.join()
    }

    fun is_session_ready(): Boolean {
        val account_id = _state.value.account_id ?: return true
        return current_account() == account_id
    }

    fun resume() {
        val account_id = _state.value.account_id
        if (account_id != null && current_account() != account_id) return
        if (is_sending) return
        val serial = _state.value.link_serial
        val key = resume_key(account_id, serial)
        if (last_resume == key) return
        last_resume = key
        val opened_now = serial != seen_serial
        seen_serial = serial
        if (account_id == null && !opened_now) return
        step_job?.cancel()
        step_job = scope.launch {
            val pending = store_lock.withLock { link ?: store.read()?.let { family_invite_link(it) } } ?: return@launch
            link = pending
            if (account_id == null) preview(pending) else check_link(pending, account_id, auto_join = true)
        }
    }

    fun refresh(force: Boolean = false) {
        val account_id = _state.value.account_id ?: return
        if (current_account() != account_id) return
        if (list_job?.isActive == true) {
            if (force) list_again = true
            return
        }
        val last = last_list_ms
        if (!force && last != null && now_ms() - last < min_list_gap_ms) return
        list_job = scope.launch {
            do {
                list_again = false
                load_list(account_id)
            } while (list_again && is_current(account_id))
        }
    }

    fun accept(id: String) {
        val invitation = usable_invitation(id) ?: return
        if (invitation.state != family_invite_states.ready) return
        if (needs_review(invitation)) {
            show(family_invite_prompt.confirm(invitation, from_link = false))
        } else {
            send_accept(invitation, confirmed = false)
        }
    }

    fun decline(id: String) {
        val invitation = usable_invitation(id) ?: return
        show(family_invite_prompt.confirm_decline(invitation))
    }

    fun confirm() {
        if (is_sending) return
        when (val prompt = _state.value.prompt) {
            is family_invite_prompt.confirm -> {
                approved = prompt.invitation
                if (prompt.from_link) send_join(prompt.invitation, confirmed = join_confirmation(prompt.invitation))
                else send_accept(prompt.invitation, confirmed = confirms(prompt.invitation))
            }
            is family_invite_prompt.confirm_decline -> send_decline(prompt.invitation)
            else -> Unit
        }
    }

    fun retry() {
        if (is_sending) return
        val prompt = _state.value.prompt as? family_invite_prompt.retry ?: return
        val account_id = _state.value.account_id ?: return
        when (prompt.step) {
            family_invite_step.open_link -> {
                val pending = link ?: return
                step_job?.cancel()
                step_job = scope.launch { check_link(pending, account_id, auto_join = true) }
            }
            family_invite_step.accept -> prompt.invitation?.let { retry_accept(it, account_id) }
            family_invite_step.decline -> prompt.invitation?.let { send_decline(it) }
        }
    }

    fun dismiss() {
        if (is_sending) return
        when (val prompt = _state.value.prompt) {
            is family_invite_prompt.confirm -> if (prompt.from_link) drop_link(link)
            is family_invite_prompt.blocked -> if (prompt.from_link) drop_link(link)
            family_invite_prompt.checking -> {
                step_job?.cancel()
                step_job = null
            }
            else -> Unit
        }
        approved = null
        show(null)
        if (last_resume?.link_serial != _state.value.link_serial) resume()
    }

    fun close_keeping_link() {
        if (is_sending) return
        step_job?.cancel()
        step_job = null
        if (_state.value.account_id != null) keeps_link_for_switch = true
        show(null)
    }

    private fun usable_invitation(id: String): FamilyInvitation? {
        val current = _state.value
        val account_id = current.account_id ?: return null
        if (is_sending || current_account() != account_id) return null
        if (current.prompt != null) return null
        return current.invitations.firstOrNull { it.id == id }
    }

    private suspend fun preview(pending: family_invite_link) {
        val prompt = try {
            family_invite_prompt.sign_in_needed(api().preview_invitation(pending.value))
        } catch (t: CancellationException) {
            throw t
        } catch (_: ApiError.NotFoundError) {
            drop_link(pending)
            family_invite_prompt.blocked(gone_invitation, from_link = true)
        } catch (_: Throwable) {
            family_invite_prompt.sign_in_needed(null)
        }
        if (_state.value.account_id == null) show(prompt)
    }

    private suspend fun check_link(
        pending: family_invite_link,
        account_id: String,
        auto_join: Boolean,
        refused: FamilyInvitation? = null,
    ) {
        show(family_invite_prompt.checking)
        val invitation = try {
            api().invitation_status(pending.value)
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            if (!is_current(account_id)) {
                abandon_check(account_id)
                return
            }
            if (is_gone(t)) {
                present_link(gone_invitation, pending, auto_join)
            } else {
                show(family_invite_prompt.retry(failure_of(t), family_invite_step.open_link, null))
            }
            return
        }
        if (!is_current(account_id)) {
            abandon_check(account_id)
        } else if (refused != null && asks_the_same(refused, invitation)) {
            show(family_invite_prompt.retry(family_invite_failure.server, family_invite_step.open_link, null))
        } else {
            present_link(invitation, pending, auto_join)
        }
    }

    private fun abandon_check(account_id: String) {
        if (_state.value.account_id != account_id) return
        last_resume = null
        show(null)
    }

    private fun present_link(invitation: FamilyInvitation, pending: family_invite_link, auto_join: Boolean) {
        when (invitation.state) {
            family_invite_states.ready -> when {
                is_approved(invitation) && auto_join -> send_join(invitation, confirmed = join_confirmation(invitation))
                else -> show(family_invite_prompt.confirm(invitation, from_link = true))
            }
            family_invite_states.already_member -> {
                val was_sent = sent_link == pending.value
                drop_link(pending)
                if (was_sent) {
                    finish_join(invitation)
                } else {
                    show(family_invite_prompt.blocked(invitation, from_link = true))
                }
            }
            family_invite_states.gone -> {
                drop_link(pending)
                invitation.id?.let(::forget)
                show(family_invite_prompt.blocked(invitation, from_link = true))
            }
            else -> show(family_invite_prompt.blocked(invitation, from_link = true))
        }
    }

    private fun retry_accept(invitation: FamilyInvitation, account_id: String) {
        val agreed = is_approved(invitation)
        if (agreed || !needs_review(invitation)) {
            send_accept(invitation, confirmed = agreed && confirms(invitation))
            return
        }
        send(family_invite_step.accept, invitation, account_id) {
            show_latest(invitation, FAMILY_RULE_CHANGED_CODE, account_id)
        }
    }

    private fun send_join(invitation: FamilyInvitation, confirmed: Boolean?) {
        val pending = link ?: return
        val account_id = _state.value.account_id ?: return
        val rule_version = agreed_rule_version(invitation)
        val policy_hash = agreed_policy_hash(invitation)
        send(family_invite_step.open_link, invitation, account_id) {
            sent_link = pending.value
            try {
                api().join_with_link(
                    pending.value,
                    confirmed,
                    rule_version,
                    invitation.ending_plans_key,
                    policy_hash,
                ) {
                    current_account() == account_id
                }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                if (!is_current(account_id)) return@send
                val code = api_error_code(t)
                if (code == FAMILY_ALREADY_MEMBER_CODE) {
                    drop_link(pending)
                    finish_join(invitation)
                } else if (code in settled_codes) {
                    approved = null
                    val refused = invitation.takeIf { code == FAMILY_CONFIRMATION_REQUIRED_CODE }
                    check_link(pending, account_id, auto_join = false, refused = refused)
                    refresh(force = true)
                } else {
                    show(family_invite_prompt.retry(failure_of(t), family_invite_step.open_link, null))
                }
                return@send
            }
            drop_link(pending)
            if (is_current(account_id)) finish_join(invitation)
        }
    }

    private fun send_accept(invitation: FamilyInvitation, confirmed: Boolean) {
        val id = invitation.id ?: return
        val account_id = _state.value.account_id ?: return
        val rule_version = agreed_rule_version(invitation)
        val policy_hash = agreed_policy_hash(invitation)
        send(family_invite_step.accept, invitation, account_id) {
            try {
                var is_confirmed = confirmed
                if (confirmed && invitation.replaces_plan == null) {
                    val latest = api().list_invitations().invitations.firstOrNull { it.id == id }
                    if (!is_current(account_id)) return@send
                    if (latest != null && !(latest.state == family_invite_states.ready && is_approved(latest))) {
                        approved = null
                        show_latest(invitation, FAMILY_CONFIRMATION_REQUIRED_CODE, account_id)
                        return@send
                    }
                    is_confirmed = latest != null
                }
                api().accept_invitation(id, is_confirmed, rule_version, invitation.ending_plans_key, policy_hash) {
                    current_account() == account_id
                }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                if (!is_current(account_id)) return@send
                val code = api_error_code(t)
                if (code == FAMILY_ALREADY_MEMBER_CODE) {
                    finish_join(invitation)
                } else if (code in settled_codes) {
                    approved = null
                    show_latest(invitation, code, account_id)
                } else {
                    show(family_invite_prompt.retry(failure_of(t), family_invite_step.accept, invitation))
                }
                return@send
            }
            if (is_current(account_id)) finish_join(invitation)
        }
    }

    private suspend fun show_latest(invitation: FamilyInvitation, code: String?, account_id: String) {
        list_job?.cancel()
        val reached = load_list(account_id)
        if (!is_current(account_id)) return
        val latest = _state.value.invitations.firstOrNull { it.id == invitation.id }
        val prompt = when {
            code == FAMILY_INVITE_GONE_CODE || (reached && latest == null && code != FAMILY_ACCOUNT_NOT_ELIGIBLE_CODE) -> {
                invitation.id?.let(::forget)
                family_invite_prompt.blocked(gone_invitation, from_link = false)
            }
            code == FAMILY_CONFIRMATION_REQUIRED_CODE && reached && latest != null && asks_the_same(invitation, latest) ->
                family_invite_prompt.retry(family_invite_failure.server, family_invite_step.accept, invitation)
            reached && latest != null && latest.state == family_invite_states.ready ->
                family_invite_prompt.confirm(latest, from_link = false)
            reached && latest != null -> family_invite_prompt.blocked(latest, from_link = false)
            code == FAMILY_CONFIRMATION_REQUIRED_CODE || code == FAMILY_RULE_CHANGED_CODE ||
                code == FAMILY_POLICY_CHANGED_CODE ->
                family_invite_prompt.retry(family_invite_failure.server, family_invite_step.accept, invitation)
            else -> family_invite_prompt.blocked(
                invitation.copy(state = state_for_code(code)),
                from_link = false,
            )
        }
        show(prompt)
    }

    private fun send_decline(invitation: FamilyInvitation) {
        val id = invitation.id ?: return
        val account_id = _state.value.account_id ?: return
        send(family_invite_step.decline, invitation, account_id) {
            try {
                api().decline_invitation(id) { current_account() == account_id }
            } catch (t: CancellationException) {
                throw t
            } catch (t: Throwable) {
                if (!is_current(account_id)) return@send
                if (is_gone(t)) {
                    forget(id)
                    show(null)
                } else if (api_error_code(t) in settled_codes || api_error_code(t) == FAMILY_ALREADY_MEMBER_CODE) {
                    show(null)
                    refresh(force = true)
                } else {
                    show(family_invite_prompt.retry(failure_of(t), family_invite_step.decline, invitation))
                }
                return@send
            }
            if (!is_current(account_id)) return@send
            forget(id)
            show(null)
        }
    }

    private fun send(
        step: family_invite_step,
        invitation: FamilyInvitation,
        account_id: String,
        block: suspend () -> Unit,
    ) {
        if (is_sending || current_account() != account_id) return
        is_sending = true
        _state.update { it.copy(busy_id = invitation.id, prompt = family_invite_prompt.working(step)) }
        step_job = scope.launch {
            try {
                block()
            } finally {
                if (_state.value.account_id == account_id) {
                    is_sending = false
                    _state.update {
                        it.copy(
                            busy_id = null,
                            prompt = it.prompt.takeUnless { shown -> shown is family_invite_prompt.working },
                        )
                    }
                }
            }
            if (is_current(account_id) && _state.value.prompt == null) resume()
        }
    }

    private fun finish_join(invitation: FamilyInvitation) {
        approved = null
        sent_link = null
        invitation.id?.let(::forget)
        _state.update {
            it.copy(
                prompt = family_invite_prompt.joined(invitation),
                joined_serial = it.joined_serial + 1,
            )
        }
        refresh(force = true)
    }

    private suspend fun load_list(account_id: String): Boolean {
        _state.update { it.copy(is_loading = true) }
        val loaded = try {
            api().list_invitations().invitations
        } catch (t: CancellationException) {
            if (_state.value.account_id == account_id) _state.update { it.copy(is_loading = false) }
            throw t
        } catch (t: Throwable) {
            if (is_current(account_id)) {
                _state.update { it.copy(is_loading = false, load_failed = t !is ApiError.NotFoundError) }
            }
            return false
        }
        if (!is_current(account_id)) return false
        last_list_ms = now_ms()
        val shown = loaded.filter { it.id != null && it.id !in handled_ids && it.state in listed_states }
        _state.update {
            it.copy(
                invitations = shown,
                is_loading = false,
                load_failed = false,
                prompt = recheck_prompt(it.prompt, shown),
            )
        }
        return true
    }

    private fun recheck_prompt(prompt: family_invite_prompt?, shown: List<FamilyInvitation>): family_invite_prompt? =
        when (prompt) {
            is family_invite_prompt.confirm -> {
                val id = prompt.invitation.id
                val latest = shown.firstOrNull { it.id == id }
                when {
                    id == null || (latest == null && prompt.from_link) -> prompt
                    latest == null -> family_invite_prompt.blocked(gone_invitation, prompt.from_link)
                    latest.state == family_invite_states.ready -> prompt.copy(invitation = latest)
                    else -> family_invite_prompt.blocked(latest, prompt.from_link)
                }
            }
            is family_invite_prompt.confirm_decline ->
                if (shown.none { it.id == prompt.invitation.id }) null else prompt
            else -> prompt
        }

    private fun forget(id: String) {
        handled_ids += id
        _state.update { current -> current.copy(invitations = current.invitations.filterNot { it.id == id }) }
    }

    private fun settle_link(previous_id: String?, account_id: String?) {
        if (previous_id != null && !keeps_link_for_switch) link_owner = previous_id
        val owner = link_owner
        when {
            account_id == null -> if (owner != null) hold_link(owner)
            owner != null && !same_account(owner, account_id) -> discard_link()
            else -> {
                link_owner = null
                keeps_link_for_switch = false
            }
        }
    }

    private fun hold_link(owner: String) {
        link_owner = owner
        scope.launch {
            store_lock.withLock {
                if (link_owner != owner) return@withLock
                val saved = store.read() ?: return@withLock
                if (link == null) link = family_invite_link(saved)
                store.clear(saved)
            }
        }
    }

    private fun discard_link(): Job {
        link = null
        link_owner = null
        keeps_link_for_switch = false
        return scope.launch { store_lock.withLock { if (link == null) store.read()?.let { store.clear(it) } } }
    }

    private fun drop_link(done: family_invite_link?) {
        if (done == null) return
        if (link?.value == done.value) link = null
        scope.launch { store_lock.withLock { store.clear(done.value) } }
    }

    private fun show(prompt: family_invite_prompt?) {
        _state.update { it.copy(prompt = prompt) }
    }

    private fun is_current(account_id: String): Boolean =
        _state.value.account_id == account_id && current_account() == account_id

    private fun needs_review(invitation: FamilyInvitation): Boolean =
        invitation.needs_confirmation || invitation.retention_rule != null || invitation.plan_policy != null

    private fun confirms(invitation: FamilyInvitation): Boolean =
        invitation.needs_confirmation

    private fun join_confirmation(invitation: FamilyInvitation): Boolean? = when {
        invitation.ending_plans_key != null -> true
        invitation.replaces_plan != null -> true
        invitation.needs_confirmation -> null
        else -> false
    }

    private fun agreed_rule_version(invitation: FamilyInvitation): Long? =
        invitation.retention_rule?.version?.takeIf { is_approved(invitation) }

    private fun agreed_policy_hash(invitation: FamilyInvitation): String? =
        invitation.plan_policy?.payload_hash?.takeIf { is_approved(invitation) }

    private fun is_approved(invitation: FamilyInvitation): Boolean {
        val agreed = approved ?: return false
        return asks_the_same(agreed, invitation)
    }

    private fun asks_the_same(shown: FamilyInvitation, latest: FamilyInvitation): Boolean =
        shown.state == latest.state &&
            shown.id == latest.id &&
            shown.owner_name == latest.owner_name &&
            shown.needs_confirmation == latest.needs_confirmation &&
            shown.replaces_plan == latest.replaces_plan &&
            shown.ending_plans_key == latest.ending_plans_key &&
            shown.retention_rule == latest.retention_rule &&
            shown.plan_policy == latest.plan_policy &&
            shown.shares_main_address == latest.shares_main_address &&
            shown.open_link == latest.open_link

    private fun is_gone(t: Throwable): Boolean = api_error_code(t) == FAMILY_INVITE_GONE_CODE

    private fun failure_of(t: Throwable): family_invite_failure = when (t) {
        is ApiError.NetworkError, is IOException -> family_invite_failure.offline
        is ApiError.RateLimited -> family_invite_failure.rate_limited
        else -> family_invite_failure.server
    }

    private fun state_for_code(code: String?): String = when (code) {
        FAMILY_FULL_CODE -> family_invite_states.full
        FAMILY_OTHER_FAMILY_CODE -> family_invite_states.other_family
        FAMILY_ACCOUNT_NOT_ELIGIBLE_CODE -> family_invite_states.not_eligible
        FAMILY_INVITE_OTHER_ACCOUNT_CODE -> family_invite_states.other_account
        else -> family_invite_states.unavailable
    }

    companion object {
        const val min_list_gap_ms = 5_000L
        private val gone_invitation = FamilyInvitation(state = family_invite_states.gone)
        private val listed_states = setOf(
            family_invite_states.ready,
            family_invite_states.other_family,
            family_invite_states.full,
            family_invite_states.unavailable,
        )
        private val settled_codes = setOf(
            FAMILY_INVITE_GONE_CODE,
            FAMILY_INVITE_OTHER_ACCOUNT_CODE,
            FAMILY_ACCOUNT_NOT_ELIGIBLE_CODE,
            FAMILY_OTHER_FAMILY_CODE,
            FAMILY_FULL_CODE,
            FAMILY_UNAVAILABLE_CODE,
            FAMILY_CONFIRMATION_REQUIRED_CODE,
            FAMILY_RULE_CHANGED_CODE,
            FAMILY_POLICY_CHANGED_CODE,
        )
    }
}
