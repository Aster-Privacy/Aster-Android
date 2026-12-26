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

package org.astermail.android.api.family

import io.ktor.client.call.body
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import org.astermail.android.api.ApiClient
import org.astermail.android.api.ApiError

@Serializable
data class ReservedAddress(
    val id: String,
    val username: String,
    val email_domain: String,
    val label: String? = null,
    val allocated_storage_bytes: Long,
    val status: String,
    val is_minor: Boolean,
    val claim_url: String? = null,
    val claimed_user_id: String? = null,
    val claimed_at: String? = null,
    val created_at: String,
)

@Serializable
data class FamilySeatBreakdown(
    val active_members: Int = 0,
    val pending_invites: Int = 0,
    val reserved_addresses: Int = 0,
)

@Serializable
data class ListReservationsResponse(
    val reservations: List<ReservedAddress>,
    val max_members: Int,
    val seats_used: Int,
    val seats: FamilySeatBreakdown? = null,
)

@Serializable
data class RegenerateClaimLinkResponse(
    val claim_url: String,
)

@Serializable
data class SharedMailboxMyGrant(
    val wrapped_grant: String,
    val credential_epoch: Int = 0,
    val granted_by: String = "",
    val granted_by_username: String = "",
    val granted_by_email_domain: String = "",
)

@Serializable
data class SharedMailboxInfo(
    val id: String,
    val mailbox_user_id: String,
    val username: String,
    val email_domain: String,
    val status: String = "active",
    val credential_epoch: Int = 0,
    val rotation_required: Boolean = false,
    val allocated_storage_bytes: Long = 0,
    val storage_used_bytes: Long = 0,
    val my_grant: SharedMailboxMyGrant? = null,
)

@Serializable
data class ListSharedMailboxesResponse(
    val mailboxes: List<SharedMailboxInfo> = emptyList(),
    val max_shared_mailboxes: Int = 0,
    val viewer_is_owner: Boolean = false,
)

const val FAMILY_INVITE_GONE_CODE = "FAMILY_INVITE_GONE"
const val FAMILY_INVITE_OTHER_ACCOUNT_CODE = "FAMILY_INVITE_OTHER_ACCOUNT"
const val FAMILY_ACCOUNT_NOT_ELIGIBLE_CODE = "FAMILY_ACCOUNT_NOT_ELIGIBLE"
const val FAMILY_ALREADY_MEMBER_CODE = "FAMILY_ALREADY_MEMBER"
const val FAMILY_OTHER_FAMILY_CODE = "FAMILY_OTHER_FAMILY"
const val FAMILY_FULL_CODE = "FAMILY_FULL"
const val FAMILY_UNAVAILABLE_CODE = "FAMILY_UNAVAILABLE"
const val FAMILY_CONFIRMATION_REQUIRED_CODE = "FAMILY_CONFIRMATION_REQUIRED"
const val FAMILY_RULE_CHANGED_CODE = "FAMILY_RULE_CHANGED"
const val FAMILY_CONSENT_CHANGED_CODE = "FAMILY_CONSENT_CHANGED"
const val FAMILY_CONSENT_CANCELLED_CODE = "FAMILY_CONSENT_CANCELLED"
const val FAMILY_POLICY_CHANGED_CODE = "FAMILY_POLICY_CHANGED"

class FamilyAccountChanged : IllegalStateException("account changed")

@Serializable
data class FamilyReplacedPlan(
    val name: String = "",
    val billing: String = "",
)

@Serializable
data class FamilyRetentionRule(
    val version: Long,
    val trash_days: Int? = null,
    val spam_days: Int? = null,
)

@Serializable
data class FamilyPlanFilter(
    val id: String,
    val name: String = "",
    val description: String? = null,
    val filter_type: String = "",
    val field: String = "",
    val operator: String = "",
    val value: String = "",
    val action: String = "",
    val applies_to: String = "",
    val priority: Int = 0,
)

@Serializable
data class FamilySecurityPolicy(
    val require_2fa: Boolean = false,
    val require_2fa_grace_days: Int = default_grace_days,
    val allow_imap_smtp: Boolean = true,
    val max_sessions_per_member: Int? = null,
    val session_timeout_hours: Int? = null,
    val block_external_forwarding: Boolean = false,
) {
    companion object {
        const val default_grace_days = 7
    }
}

@Serializable
data class FamilyPlanPolicy(
    val filters: List<FamilyPlanFilter> = emptyList(),
    val security: FamilySecurityPolicy = FamilySecurityPolicy(),
    val payload_hash: String = "",
) {
    val is_empty: Boolean
        get() = filters.isEmpty() &&
            security.copy(require_2fa_grace_days = FamilySecurityPolicy.default_grace_days) == FamilySecurityPolicy()
}

@Serializable
data class FamilyMemberPlanPolicy(
    val current: FamilyPlanPolicy = FamilyPlanPolicy(),
    val payload_hash: String = "",
    val state: String? = null,
    val needs_answer: Boolean = false,
    val applied: FamilyPlanPolicy? = null,
)

@Serializable
data class FamilyInvitation(
    val state: String,
    val id: String? = null,
    val owner_name: String? = null,
    val plan_name: String? = null,
    val allocated_storage_bytes: Long? = null,
    val require_two_factor: Boolean = false,
    val created_at: String? = null,
    val expires_at: String? = null,
    val account_address: String = "",
    val needs_confirmation: Boolean = false,
    val open_link: Boolean = false,
    val shares_main_address: Boolean = false,
    val replaces_plan: FamilyReplacedPlan? = null,
    val current_owner_name: String? = null,
    val retention_rule: FamilyRetentionRule? = null,
    val ending_plans_key: String? = null,
    val plan_policy: FamilyPlanPolicy? = null,
)

@Serializable
data class ListFamilyInvitationsResponse(
    val invitations: List<FamilyInvitation> = emptyList(),
)

@Serializable
data class FamilyJoined(
    val family_group_id: String,
    val plan_code: String,
    val allocated_storage_bytes: Long = 0,
)

@Serializable
data class FamilyInvitePreview(
    val plan_name: String? = null,
    val allocated_storage_bytes: Long? = null,
    val require_2fa: Boolean = false,
    val inviter_name: String? = null,
)

@Serializable
data class FamilyMemberRetention(
    val trash_retention_days: Int? = null,
    val spam_retention_days: Int? = null,
    val sent_retention_days: Int? = null,
    val all_mail_retention_days: Int? = null,
    val enforce_on_members: Boolean = false,
    val plan_rule: FamilyRetentionRule? = null,
    val state: String? = null,
    val needs_answer: Boolean = false,
    val limit_starts_at: String? = null,
)

@Serializable
data class FamilyConsentRequest(
    val id: String,
    val kind: String = "",
    val description: String? = null,
    val admin_username: String? = null,
    val created_at: String? = null,
    val expires_at: String? = null,
    val responded: Boolean = false,
    val accepted: Boolean? = null,
    val change: JsonElement? = null,
    val payload_hash: String? = null,
    val status: String = "pending",
)

@Serializable
data class FamilyConsentAnswered(
    val status: String = "",
)

@Serializable
internal class FamilyRuleAnswerRequest(val version: Long, val accepted: Boolean)

@Serializable
internal class FamilyPlanAnswerRequest(val payload_hash: String, val accepted: Boolean)

@Serializable
internal class FamilyConsentAnswerRequest(val accepted: Boolean, val payload_hash: String? = null)

@Serializable
internal class FamilyLinkStatusRequest(val token: String)

@Serializable
internal class FamilyJoinRequest(
    val token: String,
    val confirmed: Boolean? = null,
    val accepted_rule_version: Long? = null,
    val ending_plans_key: String? = null,
    val accepted_policy_hash: String? = null,
)

@Serializable
internal class FamilyAcceptRequest(
    val confirmed: Boolean,
    val accepted_rule_version: Long? = null,
    val ending_plans_key: String? = null,
    val accepted_policy_hash: String? = null,
)

interface FamilyApi {
    suspend fun list_shared_mailboxes(): ListSharedMailboxesResponse = ListSharedMailboxesResponse()
    suspend fun list_reservations(): ListReservationsResponse
    suspend fun release_reservation(id: String)
    suspend fun regenerate_claim_link(id: String): RegenerateClaimLinkResponse
    suspend fun list_invitations(): ListFamilyInvitationsResponse = ListFamilyInvitationsResponse()
    suspend fun invitation_status(link_token: String): FamilyInvitation = throw ApiError.NotFoundError
    suspend fun preview_invitation(link_token: String): FamilyInvitePreview = throw ApiError.NotFoundError
    suspend fun join_with_link(
        link_token: String,
        confirmed: Boolean?,
        accepted_rule_version: Long? = null,
        ending_plans_key: String? = null,
        accepted_policy_hash: String? = null,
        still_current: () -> Boolean,
    ): FamilyJoined = throw ApiError.NotFoundError
    suspend fun accept_invitation(
        id: String,
        confirmed: Boolean,
        accepted_rule_version: Long? = null,
        ending_plans_key: String? = null,
        accepted_policy_hash: String? = null,
        still_current: () -> Boolean,
    ): FamilyJoined = throw ApiError.NotFoundError
    suspend fun decline_invitation(id: String, still_current: () -> Boolean) {
        throw ApiError.NotFoundError
    }
    suspend fun member_retention(): FamilyMemberRetention = throw ApiError.NotFoundError
    suspend fun answer_retention(
        version: Long,
        accepted: Boolean,
        still_current: () -> Boolean,
    ): FamilyMemberRetention = throw ApiError.NotFoundError
    suspend fun member_plan_policy(): FamilyMemberPlanPolicy = throw ApiError.NotFoundError
    suspend fun answer_plan_policy(
        payload_hash: String,
        accepted: Boolean,
        still_current: () -> Boolean,
    ): FamilyMemberPlanPolicy = throw ApiError.NotFoundError
    suspend fun list_consent_requests(): List<FamilyConsentRequest> = emptyList()
    suspend fun answer_consent_request(
        id: String,
        accepted: Boolean,
        payload_hash: String?,
        still_current: () -> Boolean,
    ): FamilyConsentAnswered = throw ApiError.NotFoundError
}

class FamilyApiImpl(private val client: ApiClient) : FamilyApi {
    private val base = "/api/payments/v1/family"

    override suspend fun list_reservations(): ListReservationsResponse =
        decode_or_throw(client.http.get("${client.base_url}$base/reservations"))

    override suspend fun list_shared_mailboxes(): ListSharedMailboxesResponse =
        decode_or_throw(client.http.get("${client.base_url}$base/shared-mailboxes"))

    override suspend fun release_reservation(id: String) {
        client.fetch_csrf_if_needed()
        val response = client.http.delete("${client.base_url}$base/reservations/$id") {
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
        }
        if (response.status.value !in 200..299) {
            val body = try { response.body<String>() } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
    }

    override suspend fun regenerate_claim_link(id: String): RegenerateClaimLinkResponse {
        client.fetch_csrf_if_needed()
        val response = client.http.post("${client.base_url}$base/reservations/$id/claim-link") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
        }
        return decode_or_throw(response)
    }

    override suspend fun list_invitations(): ListFamilyInvitationsResponse =
        decode_or_throw(client.http.get("${client.base_url}$base/invitations"))

    override suspend fun invitation_status(link_token: String): FamilyInvitation =
        decode_invitation(post_invitation("/invitations/status", FamilyLinkStatusRequest(link_token)) { true })

    override suspend fun preview_invitation(link_token: String): FamilyInvitePreview =
        decode_invitation(client.http.get("${client.base_url}$base/invites/$link_token/preview"))

    override suspend fun join_with_link(
        link_token: String,
        confirmed: Boolean?,
        accepted_rule_version: Long?,
        ending_plans_key: String?,
        accepted_policy_hash: String?,
        still_current: () -> Boolean,
    ): FamilyJoined =
        decode_invitation(
            post_invitation(
                "/join",
                FamilyJoinRequest(
                    link_token,
                    confirmed,
                    accepted_rule_version,
                    ending_plans_key,
                    accepted_policy_hash,
                ),
                still_current,
            ),
        )

    override suspend fun accept_invitation(
        id: String,
        confirmed: Boolean,
        accepted_rule_version: Long?,
        ending_plans_key: String?,
        accepted_policy_hash: String?,
        still_current: () -> Boolean,
    ): FamilyJoined =
        decode_invitation(
            post_invitation(
                "/invitations/$id/accept",
                FamilyAcceptRequest(confirmed, accepted_rule_version, ending_plans_key, accepted_policy_hash),
                still_current,
            ),
        )

    override suspend fun decline_invitation(id: String, still_current: () -> Boolean) {
        val response = post_invitation<FamilyAcceptRequest>("/invitations/$id/decline", null, still_current)
        if (response.status.value !in 200..299) throw invitation_error(response)
    }

    override suspend fun member_retention(): FamilyMemberRetention =
        decode_or_throw(client.http.get("${client.base_url}$base/member/retention-policy"))

    override suspend fun answer_retention(
        version: Long,
        accepted: Boolean,
        still_current: () -> Boolean,
    ): FamilyMemberRetention =
        decode_or_throw(
            post_invitation(
                "/member/retention-policy/answer",
                FamilyRuleAnswerRequest(version, accepted),
                still_current,
            ),
        )

    override suspend fun member_plan_policy(): FamilyMemberPlanPolicy =
        decode_or_throw(client.http.get("${client.base_url}$base/member/plan-policy"))

    override suspend fun answer_plan_policy(
        payload_hash: String,
        accepted: Boolean,
        still_current: () -> Boolean,
    ): FamilyMemberPlanPolicy =
        decode_or_throw(
            post_invitation(
                "/member/plan-policy/answer",
                FamilyPlanAnswerRequest(payload_hash, accepted),
                still_current,
            ),
        )

    override suspend fun list_consent_requests(): List<FamilyConsentRequest> =
        decode_or_throw(client.http.get("${client.base_url}$base/member/consent-requests?include_cancelled=true"))

    override suspend fun answer_consent_request(
        id: String,
        accepted: Boolean,
        payload_hash: String?,
        still_current: () -> Boolean,
    ): FamilyConsentAnswered =
        decode_or_throw(
            post_invitation(
                "/member/consent-requests/$id/respond",
                FamilyConsentAnswerRequest(accepted, payload_hash),
                still_current,
            ),
        )

    private suspend inline fun <reified B : Any> post_invitation(
        path: String,
        payload: B?,
        still_current: () -> Boolean,
    ): HttpResponse {
        client.fetch_csrf_if_needed()
        if (!still_current()) throw FamilyAccountChanged()
        return client.http.post("${client.base_url}$base$path") {
            contentType(ContentType.Application.Json)
            client.get_csrf()?.let { header("X-CSRF-Token", it) }
            if (payload != null) setBody(payload)
        }
    }

    private suspend inline fun <reified T> decode_invitation(response: HttpResponse): T {
        if (response.status.value !in 200..299) throw invitation_error(response)
        return decode_or_throw(response)
    }

    private suspend fun invitation_error(response: HttpResponse): ApiError {
        val body = try {
            response.body<String>()
        } catch (t: kotlin.coroutines.cancellation.CancellationException) {
            throw t
        } catch (_: Throwable) {
            ""
        }
        if (response.status.value == 410) return ApiError.Conflict("gone", FAMILY_INVITE_GONE_CODE)
        return client.map_http_status(response.status.value, body)
    }

    private suspend inline fun <reified T> decode_or_throw(response: HttpResponse): T {
        if (response.status.value !in 200..299) {
            val body = try { response.body<String>() } catch (_: Throwable) { "" }
            throw client.map_http_status(response.status.value, body)
        }
        return try {
            response.body()
        } catch (t: kotlin.coroutines.cancellation.CancellationException) {
            throw t
        } catch (t: Throwable) {
            throw ApiError.UnknownError(t.message ?: "decode failed")
        }
    }
}
