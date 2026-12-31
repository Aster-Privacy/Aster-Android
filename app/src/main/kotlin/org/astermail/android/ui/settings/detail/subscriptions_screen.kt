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

package org.astermail.android.ui.settings.detail

import compose.icons.TablerIcons
import compose.icons.tablericons.*

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.material3.AlertDialog as M3AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.astermail.android.R
import org.astermail.android.billing.BillingViewModel
import org.astermail.android.billing.CancelStep
import org.astermail.android.billing.is_resumable_crypto_invoice
import org.astermail.android.billing.subscription_payment_source
import org.astermail.android.billing.subscription_status_kind
import org.astermail.android.billing.to_subscription_info
import java.util.Locale
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.tonal_surface_color
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterActionRow
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterCard
import org.astermail.android.ui.common.open_external_url
import org.astermail.android.design.components.AsterSecondaryButton
import org.astermail.android.design.components.AsterTextField
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.launch
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.settings.shared_settings_view_model
import org.astermail.android.design.mirror_in_rtl
import org.astermail.android.ui.settings.join_launched

private val LOCALE_CURRENCY_MAP = mapOf(
    "en_us" to "usd", "en_gb" to "gbp", "en_au" to "aud", "en_ca" to "cad", "en_in" to "inr",
    "fr" to "eur", "de" to "eur", "es" to "eur", "it" to "eur", "nl" to "eur",
    "pt_br" to "brl", "pt" to "eur", "ja" to "jpy", "sv" to "sek",
    "nb" to "nok", "nn" to "nok", "da" to "dkk", "pl" to "pln",
    "es_mx" to "mxn", "hi" to "inr", "zh" to "cny", "ko" to "krw",
)

private val SUPPORTED_CURRENCIES = setOf(
    "usd", "eur", "gbp", "cad", "aud", "jpy", "chf", "sek", "nok", "dkk", "pln", "brl", "mxn", "inr", "cny", "krw",
)

private fun detect_currency(): String {
    val locale = Locale.getDefault()
    val tag = "${locale.language}_${locale.country}".lowercase()
    val short = locale.language.lowercase()
    return LOCALE_CURRENCY_MAP[tag] ?: LOCALE_CURRENCY_MAP[short] ?: run {
        try {
            val jcur = java.util.Currency.getInstance(locale).currencyCode.lowercase()
            if (jcur in SUPPORTED_CURRENCIES) jcur else "usd"
        } catch (_: Throwable) { "usd" }
    }
}

private fun format_price(cents: Int, currency: String): String =
    org.astermail.android.billing.format_money(cents.toLong(), currency)

private const val SECONDARY_LOAD_DELAY_MS = 350L

private fun billing_usage_items(
    limits: Map<String, org.astermail.android.api.billing.LimitInfo>?,
    aliases_label: String,
    domains_label: String,
    rules_label: String,
): List<billing_usage_item> {
    if (limits == null) return emptyList()
    return listOf(
        "max_email_aliases" to aliases_label,
        "max_custom_domains" to domains_label,
        "max_custom_filters" to rules_label,
    ).mapNotNull { (key, label) ->
        val info = limits[key] ?: return@mapNotNull null
        if (info.limit == 0 && info.current == 0) return@mapNotNull null
        billing_usage_item(
            label = label,
            current = info.current.coerceAtLeast(0),
            limit = info.limit.takeIf { it > 0 },
            loaded = true,
        )
    }
}

private data class plan_tier(
    val code: String,
    @StringRes val name_res: Int,
    @StringRes val tagline_res: Int,
    @StringRes val lead_res: Int?,
    val features: List<Int>,
)

private val free_features = listOf(
    R.string.settings_plan_bullet_free_storage,
    R.string.settings_plan_bullet_free_aliases,
    R.string.settings_plan_bullet_e2ee,
    R.string.settings_plan_bullet_zero_knowledge,
)

private val duo_features = listOf(
    R.string.settings_plan_bullet_duo_storage,
    R.string.settings_plan_bullet_duo_members,
    R.string.settings_plan_bullet_unlimited_aliases,
    R.string.settings_plan_bullet_shared_aliases,
    R.string.settings_plan_bullet_nova_domains,
    R.string.settings_plan_bullet_e2ee,
    R.string.settings_plan_bullet_zero_knowledge,
    R.string.settings_plan_bullet_priority_support,
)

private val family_features = listOf(
    R.string.settings_plan_bullet_family_storage,
    R.string.settings_plan_bullet_family_members,
    R.string.settings_plan_bullet_unlimited_aliases,
    R.string.settings_plan_bullet_shared_aliases,
    R.string.settings_plan_bullet_unlimited_domains,
    R.string.settings_plan_bullet_e2ee,
    R.string.settings_plan_bullet_zero_knowledge,
    R.string.settings_plan_bullet_priority_support,
)

private val plan_tiers = listOf(
    plan_tier(
        code = "star",
        name_res = R.string.plan_name_star,
        tagline_res = R.string.settings_plan_star_tagline,
        lead_res = null,
        features = listOf(
            R.string.settings_plan_bullet_star_storage,
            R.string.settings_plan_bullet_star_attachments,
            R.string.settings_plan_bullet_star_aliases,
            R.string.settings_plan_bullet_star_domains,
            R.string.settings_plan_bullet_daily_send_limits,
            R.string.settings_plan_bullet_star_templates,
            R.string.settings_plan_bullet_vacation_reply,
            R.string.settings_plan_bullet_catch_all,
            R.string.settings_plan_bullet_auto_forwarding,
            R.string.settings_plan_bullet_quiet_hours,
            R.string.settings_plan_bullet_custom_avatars,
            R.string.settings_plan_bullet_external_accounts,
            R.string.settings_plan_bullet_bridge_access,
            R.string.settings_plan_bullet_priority_support,
        ),
    ),
    plan_tier(
        code = "nova",
        name_res = R.string.plan_name_nova,
        tagline_res = R.string.settings_plan_nova_tagline,
        lead_res = R.string.settings_plan_lead_star,
        features = listOf(
            R.string.settings_plan_bullet_nova_storage,
            R.string.settings_plan_bullet_nova_attachments,
            R.string.settings_plan_bullet_unlimited_aliases,
            R.string.settings_plan_bullet_nova_domains,
            R.string.settings_plan_bullet_daily_send_limits,
            R.string.settings_plan_bullet_unlimited_templates,
            R.string.settings_plan_bullet_unlimited_signatures,
            R.string.settings_plan_bullet_carddav_import,
            R.string.settings_plan_bullet_contact_merge,
            R.string.settings_plan_bullet_encrypted_export,
            R.string.settings_plan_bullet_protected_folders,
            R.string.settings_plan_bullet_external_accounts,
            R.string.settings_plan_bullet_bridge_access,
        ),
    ),
    plan_tier(
        code = "supernova",
        name_res = R.string.plan_name_supernova,
        tagline_res = R.string.settings_plan_supernova_tagline,
        lead_res = R.string.settings_plan_lead_nova,
        features = listOf(
            R.string.settings_plan_bullet_supernova_storage,
            R.string.settings_plan_bullet_supernova_attachments,
            R.string.settings_plan_bullet_unlimited_aliases,
            R.string.settings_plan_bullet_unlimited_domains,
            R.string.settings_plan_bullet_daily_send_limits,
            R.string.settings_plan_bullet_receipt_tracking,
            R.string.settings_plan_bullet_external_accounts,
            R.string.settings_plan_bullet_bridge_access,
            R.string.settings_plan_bullet_dedicated_support,
            R.string.settings_plan_bullet_early_access,
        ),
    ),
    plan_tier(
        code = "duo",
        name_res = R.string.plan_name_duo,
        tagline_res = R.string.settings_plan_duo_tagline,
        lead_res = null,
        features = duo_features,
    ),
    plan_tier(
        code = "family",
        name_res = R.string.plan_name_family,
        tagline_res = R.string.settings_plan_family_tagline,
        lead_res = null,
        features = family_features,
    ),
)

private val FAMILY_PLAN_CODES = setOf("duo", "family")

private val SUPERNOVA_NUDGE_PLAN_CODES = setOf("free", "star", "nova")

private fun tier_rank(code: String): Int = org.astermail.android.billing.plan_tier_rank(code)

private fun is_lower_tier(code: String?, current_code: String?): Boolean =
    tier_rank(code.orEmpty()) < tier_rank(current_code.orEmpty())

private fun plan_code_of(plan_name: String?): String = org.astermail.android.billing.plan_code_from_name(plan_name)


@Composable
fun SubscriptionsScreen(
    on_back: () -> Unit,
    on_open: (id: String) -> Unit = {},
    scroll_to_addons: Boolean = false,
    on_open_crypto_invoice: (id: String) -> Unit = {},
) {
    val vm: SettingsViewModel = shared_settings_view_model()
    val billing_vm: BillingViewModel = org.astermail.android.billing.billing_view_model()
    val state by vm.state.collectAsStateWithLifecycle()
    val billing_state by billing_vm.state.collectAsStateWithLifecycle()
    val offer_vm = org.astermail.android.ui.upgrade.special_offer_view_model()
    val offer_state by offer_vm.state.collectAsStateWithLifecycle()
    val colors = AsterMaterial.colors
    val context = LocalContext.current
    val play_install = org.astermail.android.billing.remember_play_install()
    val play_mode = play_install && billing_state.play_enabled
    val comparison_feed by org.astermail.android.billing.plan_comparison_store.feed.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        org.astermail.android.billing.plan_comparison_store.load(context.applicationContext)
    }

    LaunchedEffect(Unit) {
        vm.load_subscription(force = false)
        billing_vm.load_subscription()
        vm.load_storage()
        billing_vm.load_limits()
        kotlinx.coroutines.delay(SECONDARY_LOAD_DELAY_MS)
        billing_vm.load_plans()
        billing_vm.load_history()
        billing_vm.load_storage_addons()
        billing_vm.load_pending_crypto_invoices()
        billing_vm.load_credits_and_discounts()
        billing_vm.load_credit_packages()
        billing_vm.load_crypto_native_coins()
    }

    LaunchedEffect(billing_state.created_crypto_invoice_id) {
        val id = billing_state.created_crypto_invoice_id ?: return@LaunchedEffect
        billing_vm.consume_created_crypto_invoice()
        on_open_crypto_invoice(id)
    }

    LaunchedEffect(billing_state.info) {
        val info = billing_state.info ?: return@LaunchedEffect
        org.astermail.android.ui.common.app_toast.show(info.toString())
        billing_vm.clear_messages()
        vm.load_subscription()
    }

    LaunchedEffect(billing_state.checkout_url) {
        val url = billing_state.checkout_url ?: return@LaunchedEffect
        org.astermail.android.billing.open_billing_tab(context, url)
        billing_vm.consume_checkout_url()
    }

    LaunchedEffect(billing_state.portal_url) {
        val url = billing_state.portal_url ?: return@LaunchedEffect
        org.astermail.android.billing.open_billing_tab(context, url)
        billing_vm.consume_portal_url()
    }

    val lifecycle_owner = LocalLifecycleOwner.current
    DisposableEffect(lifecycle_owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                billing_vm.on_resume()
                billing_vm.load_pending_crypto_invoices()
            }
        }
        lifecycle_owner.lifecycle.addObserver(observer)
        onDispose { lifecycle_owner.lifecycle.removeObserver(observer) }
    }

    val scroll_state = rememberScrollState()
    var addons_section_offset by remember { mutableStateOf(0f) }
    LaunchedEffect(scroll_to_addons, addons_section_offset) {
        if (scroll_to_addons && addons_section_offset > 0f) {
            kotlinx.coroutines.delay(300)
            scroll_state.animateScrollTo(addons_section_offset.toInt().coerceAtLeast(0))
        }
    }

    var pending_plan_code by remember { mutableStateOf<String?>(null) }
    var pending_addon_id by remember { mutableStateOf<String?>(null) }
    var show_payment_picker by remember { mutableStateOf(false) }
    var show_crypto_terms by remember { mutableStateOf(false) }
    var show_cancel_flow by remember { mutableStateOf(false) }
    var show_crypto_coins by remember { mutableStateOf(false) }
    var pending_term_months by remember { mutableStateOf(1) }
    var picker_method by remember { mutableStateOf(payment_method_card) }
    var show_switch_yearly by remember { mutableStateOf(false) }
    var show_credits by remember { mutableStateOf(false) }
    var show_academic by remember { mutableStateOf(false) }
    var compare_code by remember { mutableStateOf<String?>(null) }
    var resume_cancel_flow by remember { mutableStateOf(false) }

    LaunchedEffect(billing_state.error, show_cancel_flow) {
        val err = billing_state.error ?: return@LaunchedEffect
        if (show_cancel_flow) return@LaunchedEffect
        org.astermail.android.ui.common.app_toast.show(org.astermail.android.ui.common.TopToastState(message = err.toString(), duration_ms = org.astermail.android.ui.common.toast_action_duration_ms))
        billing_vm.clear_messages()
    }
    LaunchedEffect(show_cancel_flow) {
        if (show_cancel_flow) billing_vm.clear_messages()
    }
    var pending_downgrade_code by remember { mutableStateOf<String?>(null) }

    val billing_sub = billing_state.subscription
    val billing_sub_info = remember(billing_sub) { billing_sub?.to_subscription_info() }
    val sub = state.subscription?.takeUnless { state.subscription_cached && billing_sub_info != null }
        ?: billing_sub_info
        ?: state.subscription
    val showing_stale_plan = sub != null && sub === state.subscription && state.subscription_cached
    val detected_currency = billing_state.play_currency?.takeIf { play_mode }
        ?: sub?.currency?.takeIf { it.isNotBlank() }
        ?: billing_sub?.currency?.takeIf { it.isNotBlank() }
        ?: "usd"
    val is_crypto_sub = org.astermail.android.billing.is_crypto_provider(sub?.payment_provider ?: billing_sub?.payment_provider)
    val is_play_sub = org.astermail.android.billing.is_google_play_provider(sub?.payment_provider ?: billing_sub?.payment_provider)
    val crypto_renewal_days = org.astermail.android.billing.crypto_renewal_due(
        payment_provider = sub?.payment_provider ?: billing_sub?.payment_provider,
        paid_until = billing_sub?.paid_until ?: sub?.current_period_end,
        status = sub?.status ?: billing_sub?.status,
        today = java.time.LocalDate.now().toString(),
    )
    val current_code = sub?.plan?.code ?: plan_code_of(sub?.effective_plan_name)
    val is_lifetime_plan = current_code != "free" && (sub?.is_lifetime == true || billing_sub?.is_lifetime == true)
    LaunchedEffect(current_code) {
        offer_vm.on_plan_code(current_code)
    }
    val storage_overview = state.storage
    val recommendation = compute_plan_recommendation(
        current_plan_code = current_code,
        storage_used_bytes = storage_overview?.used_bytes ?: 0L,
        storage_limit_bytes = storage_overview?.total_bytes ?: 0L,
    )
    val current_plan_name = sub?.effective_plan_name
        ?: plan_tiers.firstOrNull { it.code == current_code }?.let { stringResource(it.name_res) }
    val recommended_tier_name = plan_tiers
        .firstOrNull { it.code == recommendation.recommended_plan_code }
        ?.let { stringResource(it.name_res) }

    val default_interval = stringResource(R.string.settings_interval_default)
    val plan_free_label = stringResource(R.string.plan_name_free)
    var billing_interval by remember { mutableStateOf("year") }
    var resumed_checkout_plan by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(billing_state.checkout_abandoned_plan, billing_state.checking_payment) {
        val resume_plan = billing_state.checkout_abandoned_plan
        if (resume_plan == null) {
            resumed_checkout_plan = null
            return@LaunchedEffect
        }
        if (billing_state.checking_payment) return@LaunchedEffect
        if (is_lifetime_plan) return@LaunchedEffect
        if (resumed_checkout_plan == resume_plan) return@LaunchedEffect
        resumed_checkout_plan = resume_plan
        if (plan_tiers.none { it.code == resume_plan }) return@LaunchedEffect
        billing_interval = billing_state.checkout_abandoned_interval ?: billing_interval
        pending_plan_code = resume_plan
        pending_addon_id = null
        show_payment_picker = true
    }

    val current_interval = org.astermail.android.billing.normalize_billing_interval(sub?.effective_interval)
    val api_monthly_cents = org.astermail.android.billing.api_plan_price_cents(billing_state.available_plans, current_code, "month")
    val api_yearly_cents = org.astermail.android.billing.api_plan_price_cents(billing_state.available_plans, current_code, "year")
    val yearly_savings = org.astermail.android.billing.yearly_savings_percent(api_monthly_cents, api_yearly_cents)
    val plan_alternatives_allowed = sub != null && !is_lifetime_plan && org.astermail.android.billing.can_offer_plan_alternatives(
        plan_code = current_code,
        status = sub.status,
        payment_failed_at = sub.payment_failed_at,
        grace_period_end = sub.grace_period_end,
        cancel_at_period_end = sub.cancel_at_period_end,
        payment_provider = sub.payment_provider,
        has_stripe_subscription = sub.has_stripe_subscription,
    )
    val offer_yearly_switch = plan_alternatives_allowed &&
        (!play_install || is_play_sub) &&
        current_interval == "month" &&
        yearly_savings != null &&
        api_yearly_cents != null
    val cancel_offer_code = if (plan_alternatives_allowed) {
        org.astermail.android.billing.cheaper_plan_code(current_code)
    } else {
        null
    }
    val cancel_offer_label = cancel_offer_code
        ?.let { code -> plan_tiers.firstOrNull { it.code == code } }
        ?.let { tier ->
            val cents = org.astermail.android.billing.api_plan_price_cents(
                billing_state.available_plans,
                tier.code,
                current_interval,
            )
            cents?.let {
                context.getString(
                    R.string.cancel_offer_switch_plan,
                    context.getString(tier.name_res),
                    format_price(it, detected_currency) + " " +
                        org.astermail.android.billing.billing_interval_per_label(context, current_interval),
                )
            }
        }
    val lapsed = if (sub != null) {
        org.astermail.android.billing.lapsed_paid_plan(
            current_plan_code = current_code,
            history = billing_state.history,
            today = java.time.LocalDate.now().toString(),
        )?.takeIf { plan_tiers.any { tier -> tier.code == plan_code_of(it.plan_name) } }
    } else {
        null
    }
    var lapsed_dismissed by remember(lapsed) {
        mutableStateOf(
            lapsed?.let {
                org.astermail.android.billing.PaymentFailedNotifier.is_lapse_dismissed(
                    context,
                    org.astermail.android.billing.lapse_dismissal_key(it),
                )
            } ?: false,
        )
    }
    val payment_failed_due = sub?.let {
        org.astermail.android.billing.payment_failed_due_date(
            status = it.status,
            payment_failed_at = it.payment_failed_at,
            grace_period_end = it.grace_period_end,
            current_period_end = it.current_period_end,
            cancel_at_period_end = it.cancel_at_period_end,
            pay_url = it.pay_url ?: billing_sub?.pay_url,
        )
    }
    val pay_now_url = org.astermail.android.billing.overdue_invoice_pay_url(
        payment_failed_due,
        sub?.pay_url ?: billing_sub?.pay_url,
    )?.takeUnless { play_install || is_crypto_sub }
    val open_pay_now = org.astermail.android.ui.common.remember_pay_now_opener {
        vm.load_subscription(force = true)
        billing_vm.load_subscription()
    }

    var plans_section_offset by remember { mutableStateOf(0f) }
    var selected_addon_id by remember { mutableStateOf<String?>(null) }
    var addon_interval by remember { mutableStateOf<String?>(null) }
    var plan_type by remember(current_code) {
        mutableStateOf(if (current_code in FAMILY_PLAN_CODES) "family" else "individual")
    }
    val coroutine_scope = rememberCoroutineScope()
    val select_addon_first = stringResource(R.string.billing_storage_select_option_first)
    val storage_used_bytes = storage_overview?.used_bytes ?: 0L
    val storage_limit_bytes = storage_overview?.total_bytes ?: 0L
    val storage_over_limit = storage_overview?.is_over_limit == true ||
        (storage_limit_bytes > 0 && storage_used_bytes > storage_limit_bytes)
    val addon_quotes = if (play_install) {
        org.astermail.android.billing.play_storage_addon_quotes(
            billing_state.storage_addons?.available_addons.orEmpty(),
            billing_state.play_offers,
            billing_state.play_addon_products,
        )
    } else {
        org.astermail.android.billing.card_storage_addon_quotes(billing_state.storage_addons?.available_addons.orEmpty())
    }
    val effective_addon_interval = org.astermail.android.billing.effective_storage_addon_interval(addon_interval, addon_quotes)
    val effective_addon_id = selected_addon_id ?: org.astermail.android.billing.featured_storage_addon_id(addon_quotes)
    val storage_needs_space = org.astermail.android.billing.shows_storage_usage_nudge(storage_used_bytes, storage_limit_bytes)
    val is_paid_plan = sub != null && current_code != "free"
    val current_tier = plan_tiers.firstOrNull { it.code == current_code }
    val can_cancel = sub != null &&
        !is_lifetime_plan &&
        !sub.cancel_at_period_end &&
        sub.status in setOf("active", "trialing", "past_due") &&
        !is_crypto_sub &&
        (sub.has_stripe_subscription != false || is_play_sub)
    val ends_at_period_end = sub?.cancel_at_period_end == true && !is_lifetime_plan
    val free_teaser_tier = plan_tiers.firstOrNull { it.code == recommendation.recommended_plan_code }
        ?: plan_tiers.first { it.code == "nova" }
    val lowest_monthly_cents = plan_tiers
        .filter { it.code !in FAMILY_PLAN_CODES }
        .mapNotNull { org.astermail.android.billing.api_plan_price_cents(billing_state.available_plans, it.code, "month") }
        .minOrNull()
    val yearly_badge_percent = org.astermail.android.billing.yearly_savings_percent(
        org.astermail.android.billing.api_plan_price_cents(billing_state.available_plans, "nova", "month"),
        org.astermail.android.billing.api_plan_price_cents(billing_state.available_plans, "nova", "year"),
    )

    detail_scaffold(
        title = stringResource(R.string.plan_billing),
        on_back = on_back,
        scroll_state = scroll_state,
        on_refresh = {
            kotlinx.coroutines.coroutineScope {
                launch {
                    billing_vm.join_launched {
                        billing_vm.load_subscription()
                        billing_vm.load_plans()
                        billing_vm.load_history()
                        billing_vm.load_storage_addons()
                        billing_vm.load_crypto_native_coins()
                        billing_vm.load_pending_crypto_invoices()
                        billing_vm.load_credits_and_discounts()
                        billing_vm.load_limits()
                        billing_vm.load_credit_packages()
                    }
                }
                launch {
                    vm.join_launched {
                        vm.load_subscription(force = true)
                        vm.load_storage(force = true)
                    }
                }
            }
        },
        refresh_enabled = !billing_state.is_acting,
    ) {
        if (sub == null && state.subscription_load_failed && !state.subscription_loading) {
            load_failed_card(
                state.subscription_error ?: stringResource(R.string.subscription_load_failed_body),
            ) {
                vm.load_subscription(force = true)
                billing_vm.load_subscription()
                billing_vm.load_limits()
            }
            return@detail_scaffold
        }
        if (payment_failed_due != null) {
            org.astermail.android.ui.common.payment_failed_banner(
                plan_name = sub?.effective_plan_name ?: plan_free_label,
                due_date = payment_failed_due,
                is_loading = billing_state.is_acting && billing_state.acting_action == "portal",
                on_update_card = if (play_install && !is_play_sub) {
                    null
                } else {
                    {
                        if (is_crypto_sub && !play_install) {
                            pending_plan_code = current_code
                            pending_addon_id = null
                            show_crypto_terms = true
                        } else if (!billing_state.is_acting) {
                            billing_vm.open_portal()
                        }
                    }
                },
                days_left = org.astermail.android.billing.payment_failed_days_left(
                    payment_failed_due,
                    java.time.LocalDate.now().toString(),
                ),
                on_pay_now = pay_now_url?.let { url -> { open_pay_now(url) } },
            )
            v_gap(AsterSpacing.md)
        }
        val approval_url = org.astermail.android.billing.payment_approval_url(billing_sub, payment_failed_due != null)
        if (approval_url != null) {
            org.astermail.android.ui.common.renewal_approval_banner(
                on_approve = { org.astermail.android.billing.open_billing_tab(context, approval_url) },
            )
            v_gap(AsterSpacing.md)
        }
        val card_decline = billing_sub?.last_card_decline
        if (payment_failed_due != null && card_decline != null && !is_play_sub && !is_crypto_sub && !play_install) {
            card_decline_notice(card_decline.reason)
            v_gap(AsterSpacing.md)
        }
        val refresh_error = when {
            sub == null -> null
            showing_stale_plan -> state.subscription_error ?: billing_state.subscription_error
            else -> null
        }
        if (refresh_error != null) {
            notice_row(
                text = refresh_error,
                accent = colors.text_tertiary,
                action_label = stringResource(R.string.retry),
                on_action = { billing_vm.load_subscription(); vm.load_subscription(force = true) },
                on_dismiss = {
                    billing_vm.clear_subscription_error()
                    vm.clear_subscription_error()
                },
            )
            v_gap(AsterSpacing.md)
        }
        if (billing_state.checking_payment) {
            notice_row(
                text = stringResource(R.string.confirming_payment),
                accent = colors.accent_blue,
                loading = true,
            )
            v_gap(AsterSpacing.md)
        }
        val abandoned_plan = billing_state.checkout_abandoned_plan
        if (abandoned_plan != null && !billing_state.checking_payment && !is_lifetime_plan) {
            val abandoned_name = org.astermail.android.billing.plan_display_name(billing_state.available_plans, abandoned_plan)
                ?: plan_tiers.firstOrNull { it.code == abandoned_plan }?.let { stringResource(it.name_res) }
                ?: abandoned_plan
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(AsterSpacing.lg)) {
                    Text(
                        text = stringResource(R.string.finish_plan_setup_title, abandoned_name),
                        color = colors.text_primary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(AsterSpacing.xs))
                    Text(
                        text = stringResource(R.string.finish_plan_setup_message),
                        color = colors.text_tertiary,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(AsterSpacing.md))
                    AsterActionRow(modifier = Modifier.fillMaxWidth(), spacing = AsterSpacing.sm) {
                        Box(modifier = Modifier.weight(1f)) {
                            AsterButton(
                                label = stringResource(R.string.finish_plan_setup_action),
                                onClick = {
                                    billing_interval = billing_state.checkout_abandoned_interval ?: billing_interval
                                    billing_vm.clear_checkout_abandoned()
                                    pending_plan_code = abandoned_plan
                                    pending_addon_id = null
                                    show_payment_picker = true
                                },
                                enabled = !billing_state.is_acting,
                            )
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            AsterSecondaryButton(
                                label = stringResource(R.string.upgrade_not_now),
                                onClick = { billing_vm.clear_checkout_abandoned() },
                            )
                        }
                    }
                }
            }
            v_gap(AsterSpacing.md)
        }
        if (crypto_renewal_days != null && !play_install && !is_lifetime_plan) {
            val renewal_end = (billing_sub?.paid_until ?: sub?.current_period_end).orEmpty().take(10)
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(AsterSpacing.lg)) {
                    Text(
                        text = stringResource(R.string.crypto_renewal_title),
                        color = colors.text_primary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(AsterSpacing.xs))
                    Text(
                        text = if (crypto_renewal_days == 0) {
                            stringResource(R.string.crypto_renewal_today, renewal_end)
                        } else {
                            pluralStringResource(
                                R.plurals.crypto_renewal_days,
                                crypto_renewal_days,
                                crypto_renewal_days,
                                renewal_end,
                            )
                        },
                        color = colors.text_tertiary,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(AsterSpacing.md))
                    AsterButton(
                        label = stringResource(R.string.crypto_renew_now),
                        onClick = {
                            if (!billing_state.is_acting) {
                                pending_plan_code = current_code
                                pending_addon_id = null
                                show_crypto_terms = true
                            }
                        },
                        enabled = !billing_state.is_acting,
                    )
                }
            }
            v_gap(AsterSpacing.md)
        }
        if (storage_over_limit && sub != null) {
            storage_limit_notice()
            v_gap(AsterSpacing.md)
        }
        val history_count = billing_state.history.size
        val addons = billing_state.storage_addons
        val active_addons = addons?.active_addons.orEmpty()
        val has_addons = (!play_install || play_mode) && (addon_quotes.isNotEmpty() || active_addons.isNotEmpty())
        val play_active_addon_ids = billing_state.play_active_addons.map { it.product_id }.toSet()
        val play_yearly_addon_ids = billing_state.play_active_addons.filter { it.term_months == 12 }.map { it.product_id }.toSet()
        val addons_sell_yearly = org.astermail.android.billing.storage_addons_sell_yearly(addon_quotes)
        val addon_yearly_badge = if (addons_sell_yearly) {
            org.astermail.android.billing.storage_addons_badge_percent(addon_quotes)?.let { stringResource(R.string.save_percent, it) }
        } else {
            null
        }
        var show_plans by remember(is_paid_plan) { mutableStateOf(!is_paid_plan) }
        var show_addons by remember(scroll_to_addons, storage_needs_space) {
            mutableStateOf(scroll_to_addons || (storage_needs_space && is_paid_plan))
        }
        var show_history by remember { mutableStateOf(false) }
        val member_since_text = state.user?.created_at
            ?.let { absolute_date_label(it) }
            ?.takeIf { it.isNotBlank() }
            ?.let { stringResource(R.string.billing_member_since_date, it) }
        val period_end_label = absolute_date_label(billing_sub?.paid_until ?: sub?.current_period_end)
        val price_text = if (sub != null && sub.effective_price_cents > 0 && !is_lifetime_plan) {
            format_price(sub.effective_price_cents, detected_currency)
        } else {
            null
        }
        val status_kind = org.astermail.android.billing.subscription_status_kind_of(
            status = sub?.status,
            is_paid_plan = is_paid_plan,
            is_lifetime = is_lifetime_plan,
            cancel_at_period_end = ends_at_period_end,
            payment_failed = payment_failed_due != null,
        )
        val hero_status = when (status_kind) {
            subscription_status_kind.free -> billing_hero_status.free
            subscription_status_kind.past_due, subscription_status_kind.expired -> billing_hero_status.attention
            subscription_status_kind.canceling -> billing_hero_status.ending
            else -> billing_hero_status.active
        }
        val payment_source = org.astermail.android.billing.subscription_payment_source_of(
            payment_provider = sub?.payment_provider ?: billing_sub?.payment_provider,
            has_stripe_subscription = sub?.has_stripe_subscription,
            is_paid_plan = is_paid_plan && !is_lifetime_plan,
        )
        val payment_source_text = when (payment_source) {
            subscription_payment_source.play -> stringResource(R.string.billing_source_play)
            subscription_payment_source.card -> stringResource(R.string.billing_source_card)
            subscription_payment_source.crypto -> stringResource(R.string.billing_source_crypto)
            subscription_payment_source.none -> null
        }
        val payment_source_icon = when (payment_source) {
            subscription_payment_source.play -> TablerIcons.BrandGooglePlay
            subscription_payment_source.card -> TablerIcons.CreditCard
            subscription_payment_source.crypto -> TablerIcons.CurrencyBitcoin
            subscription_payment_source.none -> null
        }
        val top_tier_plan = is_paid_plan && org.astermail.android.billing.is_top_tier_plan(current_code)
        val schedule_text = when {
            is_paid_plan && is_lifetime_plan -> stringResource(R.string.billing_lifetime_note)
            !is_paid_plan || period_end_label.isBlank() -> null
            status_kind == subscription_status_kind.expired -> stringResource(R.string.ends_date, period_end_label)
            is_crypto_sub && !play_install -> stringResource(R.string.billing_crypto_paid_until, period_end_label)
            ends_at_period_end -> stringResource(R.string.ends_date, period_end_label)
            else -> stringResource(R.string.renews_format, period_end_label)
        }
        val hero_plan_name = sub?.effective_plan_name?.takeIf { it.isNotBlank() }
            ?: current_plan_name
            ?: plan_free_label
        val reactivating = billing_state.is_acting && billing_state.acting_action == "reactivate"
        val yearly_monthly_equivalent = api_yearly_cents?.let { format_price(it / 12, detected_currency) }
        val yearly_saved_cents = if (api_monthly_cents != null && api_yearly_cents != null) {
            api_monthly_cents * 12 - api_yearly_cents
        } else {
            null
        }
        val show_yearly_switch = offer_yearly_switch && !ends_at_period_end && yearly_monthly_equivalent != null &&
            api_yearly_cents != null && api_monthly_cents != null && yearly_saved_cents != null && yearly_saved_cents > 0
        val open_plan_picker = {
            show_plans = true
            coroutine_scope.launch {
                kotlinx.coroutines.delay(150)
                scroll_state.animateScrollTo(plans_section_offset.toInt().coerceAtLeast(0))
            }
            Unit
        }
        val hero_actions = buildList {
            if (is_paid_plan && !is_lifetime_plan) {
                add(
                    billing_hero_action(
                        label = stringResource(R.string.checkout_change_plan),
                        icon = TablerIcons.LayoutGrid,
                        on_click = open_plan_picker,
                    ),
                )
            }
            if (show_yearly_switch && api_yearly_cents != null && yearly_monthly_equivalent != null && yearly_saved_cents != null) {
                add(
                    billing_hero_action(
                        label = stringResource(R.string.switch_to_yearly),
                        subtitle = stringResource(
                            R.string.billing_yearly_save_both,
                            format_price(yearly_saved_cents, detected_currency),
                            yearly_savings ?: 0,
                        ),
                        icon = billing_icon_yearly,
                        enabled = !billing_state.is_acting,
                        on_click = {
                            if (is_play_sub) {
                                if (!billing_state.is_acting) billing_vm.switch_billing("year")
                            } else {
                                show_switch_yearly = true
                            }
                        },
                    ),
                )
            }
            if (is_paid_plan && !ends_at_period_end) {
                if (is_crypto_sub && !play_install && !is_lifetime_plan) {
                    add(
                        billing_hero_action(
                            label = stringResource(R.string.billing_crypto_renew_link),
                            icon = billing_icon_renew,
                            enabled = !billing_state.is_acting,
                            on_click = {
                                pending_plan_code = current_code
                                pending_addon_id = null
                                show_crypto_terms = true
                            },
                        ),
                    )
                }
                if (current_code in FAMILY_PLAN_CODES && !play_install) {
                    add(
                        billing_hero_action(
                            label = stringResource(R.string.manage_family),
                            subtitle = stringResource(R.string.family_manage_web),
                            icon = billing_icon_family,
                            on_click = {
                                org.astermail.android.billing.open_billing_tab(context, org.astermail.android.billing.FAMILY_MANAGE_URL)
                            },
                        ),
                    )
                }
                if (!is_crypto_sub && (!play_install || is_play_sub)) {
                    add(
                        billing_hero_action(
                            label = stringResource(R.string.billing_manage_payment),
                            icon = billing_icon_payment,
                            loading = billing_state.is_acting && billing_state.acting_action == "portal",
                            enabled = !billing_state.is_acting,
                            on_click = { billing_vm.open_portal() },
                        ),
                    )
                }
            }
        }
        if (sub == null) {
            skeleton_hero_card(lines = 4)
            v_gap(AsterSpacing.lg)
            skeleton_section_label()
            skeleton_card_list(rows = 3, trailing_width = 64.dp)
            v_gap(AsterSpacing.md)
            skeleton_card_list(rows = 4, trailing_width = 48.dp)
            v_gap(AsterSpacing.lg)
            skeleton_section_label()
            skeleton_card_list(rows = 2, trailing_width = 64.dp)
            return@detail_scaffold
        } else {
            billing_hero_card(
                plan_name = hero_plan_name,
                status = hero_status,
                status_text = when (status_kind) {
                    subscription_status_kind.free -> stringResource(R.string.free)
                    subscription_status_kind.lifetime -> stringResource(R.string.billing_status_lifetime)
                    subscription_status_kind.trialing -> stringResource(R.string.billing_status_trial)
                    subscription_status_kind.canceling -> stringResource(R.string.billing_status_ending)
                    subscription_status_kind.past_due -> stringResource(R.string.billing_status_payment_needed)
                    subscription_status_kind.expired -> stringResource(R.string.expired)
                    subscription_status_kind.active -> stringResource(R.string.active)
                },
                member_since = member_since_text,
                thanks_title = stringResource(if (is_paid_plan) R.string.billing_thanks_title else R.string.billing_thanks_free_title),
                thanks_body = stringResource(if (is_paid_plan) R.string.billing_thanks_body else R.string.billing_thanks_free_body),
                price_text = price_text,
                interval_short = if (price_text == null) {
                    null
                } else if (current_interval == "year") {
                    stringResource(R.string.fix_billing_per_year_short)
                } else {
                    stringResource(R.string.fix_billing_per_month_short)
                },
                schedule_text = schedule_text,
                discount = billing_sub?.active_discount_description?.takeIf { is_paid_plan && it.isNotBlank() },
                storage_used_bytes = storage_used_bytes,
                storage_limit_bytes = storage_limit_bytes,
                storage_over_limit = storage_over_limit,
                storage_action_label = if (has_addons && is_paid_plan) stringResource(R.string.billing_add_storage_link) else null,
                on_storage_action = {
                    show_addons = true
                    coroutine_scope.launch {
                        kotlinx.coroutines.delay(150)
                        scroll_state.animateScrollTo(addons_section_offset.toInt().coerceAtLeast(0))
                    }
                },
                usage = billing_usage_items(
                    limits = billing_state.limits?.limits,
                    aliases_label = stringResource(R.string.aliases),
                    domains_label = stringResource(R.string.custom_domains),
                    rules_label = stringResource(R.string.mail_rules_title),
                ),
                on_usage_upgrade = if (is_paid_plan) {
                    null
                } else {
                    {
                        show_plans = true
                        coroutine_scope.launch {
                            kotlinx.coroutines.delay(150)
                            scroll_state.animateScrollTo(plans_section_offset.toInt().coerceAtLeast(0))
                        }
                    }
                },
                keep_title = if (ends_at_period_end && is_paid_plan) {
                    stringResource(R.string.billing_keep_title, hero_plan_name, period_end_label)
                } else {
                    null
                },
                keep_body = stringResource(R.string.billing_keep_body),
                keep_action = stringResource(R.string.billing_keep_action, hero_plan_name),
                keep_loading = reactivating,
                on_keep = {
                    if (!billing_state.is_acting) {
                        if (is_play_sub) billing_vm.open_portal() else billing_vm.reactivate_subscription()
                    }
                },
                primary_action = if (is_paid_plan) null else stringResource(R.string.upgrade_view_plans),
                primary_note = lowest_monthly_cents?.let {
                    stringResource(R.string.billing_free_upgrade_price_note, format_price(it, detected_currency))
                },
                on_primary = {
                    show_plans = true
                    coroutine_scope.launch {
                        kotlinx.coroutines.delay(150)
                        scroll_state.animateScrollTo(plans_section_offset.toInt().coerceAtLeast(0))
                    }
                },
                actions = hero_actions,
                payment_source_text = payment_source_text,
                payment_source_icon = payment_source_icon,
                danger_action = if (can_cancel && !ends_at_period_end) {
                    billing_hero_action(
                        label = stringResource(R.string.billing_cancel_plan),
                        icon = TablerIcons.CircleX,
                        color = colors.danger,
                        on_click = {
                            if (is_play_sub) {
                                if (!billing_state.is_acting) billing_vm.open_portal()
                            } else {
                                show_cancel_flow = true
                            }
                        },
                    )
                } else {
                    null
                },
            )
        }
        val yearly_offer = org.astermail.android.billing.yearly_switch_offer_for(billing_sub, is_play_sub)
        if (yearly_offer != null && !play_install) {
            v_gap(AsterSpacing.md)
            yearly_switch_card(
                offer = yearly_offer,
                currency = billing_sub?.currency ?: detected_currency,
                enabled = !billing_state.is_acting,
                on_switch = { show_switch_yearly = true },
            )
        }
        if (billing_state.limits == null && billing_state.limits_failed) {
            v_gap(AsterSpacing.md)
            notice_row(
                text = stringResource(R.string.billing_section_load_failed),
                accent = colors.text_tertiary,
                action_label = stringResource(R.string.retry),
                on_action = { billing_vm.load_limits() },
            )
        }
        if (lapsed != null && !lapsed_dismissed && !is_lifetime_plan) {
            v_gap(AsterSpacing.md)
            AsterCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(AsterSpacing.lg)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.plan_ended_on, lapsed.plan_name, lapsed.ended_on),
                            color = colors.text_primary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) {
                                    org.astermail.android.billing.PaymentFailedNotifier.dismiss_lapse(
                                        context,
                                        org.astermail.android.billing.lapse_dismissal_key(lapsed),
                                    )
                                    lapsed_dismissed = true
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = TablerIcons.X,
                                contentDescription = stringResource(R.string.dismiss),
                                tint = colors.text_muted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(AsterSpacing.xs))
                    Text(
                        text = stringResource(R.string.plan_ended_resubscribe_note),
                        color = colors.text_tertiary,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(AsterSpacing.md))
                    AsterButton(
                        label = stringResource(R.string.resubscribe),
                        onClick = {
                            if (!billing_state.is_acting) {
                                pending_plan_code = plan_code_of(lapsed.plan_name)
                                pending_addon_id = null
                                show_payment_picker = true
                            }
                        },
                        enabled = !billing_state.is_acting,
                    )
                }
            }
        }
        val pending_invoice = billing_state.pending_crypto_invoices.firstOrNull {
            is_resumable_crypto_invoice(it, System.currentTimeMillis())
        }
        if (pending_invoice != null && !play_install && !is_lifetime_plan) {
            v_gap(AsterSpacing.md)
            crypto_resume_card(
                invoice = pending_invoice,
                on_resume = { on_open_crypto_invoice(pending_invoice.id) },
            )
        }
        if (!is_paid_plan && org.astermail.android.ui.upgrade.special_offer_entry_visible(offer_state)) {
            v_gap(AsterSpacing.md)
            billing_special_offer_card(
                percent_off = offer_state.effective_percent_off,
                months = offer_state.effective_duration_months,
                theme = offer_state.visual_theme,
                on_open = { offer_vm.reopen() },
            )
        }
        val advantages_tier = if (is_paid_plan) current_tier?.takeIf { it.code !in FAMILY_PLAN_CODES } else free_teaser_tier
        if (advantages_tier != null) {
            v_gap(AsterSpacing.md)
            billing_advantages_card(
                title = if (top_tier_plan) {
                    stringResource(R.string.billing_top_plan_title)
                } else if (is_paid_plan) {
                    stringResource(R.string.billing_advantages_title_paid)
                } else {
                    stringResource(R.string.billing_advantages_title_free, stringResource(advantages_tier.name_res))
                },
                rows = billing_advantage_rows(advantages_tier.code, comparison_feed),
                more_label = if (is_lifetime_plan) {
                    null
                } else {
                    stringResource(R.string.billing_see_all_features, stringResource(advantages_tier.name_res))
                },
                show_free_values = !is_paid_plan,
                on_more = if (is_lifetime_plan) {
                    null
                } else {
                    {
                        show_plans = true
                        plan_type = "individual"
                        compare_code = advantages_tier.code
                    }
                },
            )
        }

        if (!is_lifetime_plan && (!top_tier_plan || show_plans)) {
            v_gap(AsterSpacing.lg)
            Box(
                modifier = Modifier.onGloballyPositioned { coords ->
                    plans_section_offset = coords.positionInParent().y
                },
            ) { section_label(stringResource(R.string.fix_billing_available_plans)) }
            if (!show_plans) {
                AsterCard(modifier = Modifier.fillMaxWidth()) {
                    billing_expander_row(
                        title = stringResource(R.string.billing_compare_all_plans),
                        subtitle = stringResource(R.string.billing_compare_all_plans_subtitle),
                        icon = TablerIcons.LayoutGrid,
                        expanded = false,
                        on_toggle = { show_plans = true },
                    )
                }
            } else {
                if (!play_install || play_mode) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        aster_segmented(
                            value = plan_type,
                            options = listOf(
                                switcher_option(id = "individual", label = stringResource(R.string.billing_plan_type_individual)),
                                switcher_option(id = "family", label = stringResource(R.string.billing_plan_type_family)),
                            ),
                            on_change = { plan_type = it },
                        )
                    }
                    v_gap(AsterSpacing.md)
                }
                plan_recommendation_banner(
                    recommendation = recommendation,
                    current_plan_name = current_plan_name,
                    recommended_tier_name = recommended_tier_name,
                )
                val current_rank = tier_rank(current_code)
                val paid_stripe_current = current_rank >= 0 && (sub?.effective_price_cents ?: 0) > 0
                val all_plan_options = plan_tiers.map { tier ->
                    val is_interval_switch = tier.code == current_code && offer_yearly_switch && billing_interval == "year"
                    billing_plan_option(
                        code = tier.code,
                        name = stringResource(tier.name_res),
                        tagline = stringResource(tier.tagline_res),
                        monthly_cents = org.astermail.android.billing.api_plan_price_cents(billing_state.available_plans, tier.code, "month"),
                        yearly_cents = org.astermail.android.billing.api_plan_price_cents(billing_state.available_plans, tier.code, "year"),
                        is_current = tier.code == current_code && !is_interval_switch,
                        is_recommended = recommendation.recommended_plan_code == tier.code,
                        is_downgrade = paid_stripe_current && !play_install && tier_rank(tier.code) < current_rank,
                        is_interval_switch = is_interval_switch,
                    )
                }
                val individual_plan_options = all_plan_options.filter { it.code !in FAMILY_PLAN_CODES }
                val family_plan_options = all_plan_options.filter { it.code in FAMILY_PLAN_CODES }
                val effective_plan_type = if (play_install && !play_mode) "individual" else plan_type
                val plan_options = if (effective_plan_type == "family") family_plan_options else individual_plan_options
                var selected_plan_code by remember(effective_plan_type) {
                    mutableStateOf(
                        plan_options.firstOrNull { it.is_recommended && !it.is_current }?.code
                            ?: plan_options.firstOrNull { !it.is_current }?.code,
                    )
                }
                val see_pricing: () -> Unit = {
                    if (play_install) {
                        billing_vm.load_plans()
                    } else {
                        org.astermail.android.billing.open_billing_tab(context, org.astermail.android.billing.PRICING_URL)
                    }
                }
                val choose_plan: (billing_plan_option) -> Unit = { option ->
                    if (option.is_interval_switch && is_play_sub) {
                        if (!billing_state.is_acting) billing_vm.switch_billing("year")
                    } else if (option.is_interval_switch) {
                        show_switch_yearly = true
                    } else if (option.is_downgrade) {
                        pending_downgrade_code = option.code
                    } else {
                        pending_plan_code = option.code
                        pending_addon_id = null
                        show_payment_picker = true
                    }
                }
                billing_plan_picker(
                    options = plan_options,
                    billing_interval = billing_interval,
                    on_interval_change = { billing_interval = it },
                    currency = detected_currency,
                    selected_code = selected_plan_code,
                    on_select = { selected_plan_code = it },
                    busy = billing_state.is_acting,
                    plans_failed = billing_state.plans_failed,
                    on_choose = choose_plan,
                    on_see_pricing = see_pricing,
                    on_compare = { compare_code = it },
                    compare_label = comparison_feed?.let { feed ->
                        pluralStringResource(R.plurals.billing_compare_all_features, feed.row_count, feed.row_count)
                    } ?: stringResource(R.string.billing_compare_title),
                )
                v_gap(AsterSpacing.sm)
                Text(
                    text = if (detected_currency.equals("usd", ignoreCase = true)) {
                        stringResource(R.string.settings_prices_usd_note)
                    } else {
                        stringResource(R.string.settings_prices_currency_note, detected_currency.uppercase())
                    },
                    color = colors.text_tertiary,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                compare_code?.let { code ->
                    billing_compare_view(
                        feed = comparison_feed,
                        individual_options = individual_plan_options,
                        family_options = family_plan_options,
                        initial_code = code,
                        current_code = if (sub != null) current_code else null,
                        currency = detected_currency,
                        billing_interval = billing_interval,
                        on_interval_change = { billing_interval = it },
                        busy = billing_state.is_acting,
                        on_choose = { option ->
                            compare_code = null
                            choose_plan(option)
                        },
                        on_see_pricing = see_pricing,
                        on_dismiss = { compare_code = null },
                    )
                }
            }
        }

        v_gap(AsterSpacing.lg)
        Box(
            modifier = Modifier.onGloballyPositioned { coords ->
                addons_section_offset = coords.positionInParent().y
            },
        ) { section_label(stringResource(R.string.billing_more_title)) }
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            if (has_addons) {
                billing_expander_row(
                    title = stringResource(R.string.billing_add_storage_link),
                    subtitle = stringResource(R.string.billing_addons_subtitle),
                    icon = billing_icon_storage,
                    expanded = show_addons,
                    on_toggle = { show_addons = !show_addons },
                )
                if (show_addons) {
                    Column(modifier = Modifier.padding(bottom = AsterSpacing.xs)) {
                        billing_addons_panel(
                            quotes = addon_quotes,
                            active = active_addons,
                            selected_id = effective_addon_id,
                            currency = detected_currency,
                            is_acting = billing_state.is_acting,
                            is_buying = billing_state.is_acting && billing_state.acting_action?.startsWith("addon_") == true,
                            interval = effective_addon_interval,
                            yearly_badge = addon_yearly_badge,
                            on_interval = if (addons_sell_yearly) {
                                { next -> addon_interval = next }
                            } else {
                                null
                            },
                            storage_used_bytes = storage_used_bytes,
                            storage_limit_bytes = storage_limit_bytes,
                            storage_over_limit = storage_over_limit,
                            show_supernova_nudge = current_code in SUPERNOVA_NUDGE_PLAN_CODES,
                            on_supernova = {
                                plan_type = "individual"
                                show_plans = true
                                coroutine_scope.launch {
                                    kotlinx.coroutines.delay(150)
                                    scroll_state.animateScrollTo(plans_section_offset.toInt().coerceAtLeast(0))
                                }
                            },
                            price_label_for = { bytes, interval ->
                                if (play_install) {
                                    org.astermail.android.billing.play_addon_price_label(
                                        billing_state.play_offers,
                                        billing_state.play_addon_products,
                                        bytes,
                                        interval,
                                    )
                                } else {
                                    null
                                }
                            },
                            active_interval_for = { bytes ->
                                if (play_install) {
                                    val product_id = org.astermail.android.billing.play_addon_product_for(
                                        billing_state.play_addon_products,
                                        bytes,
                                    )?.product_id
                                    if (product_id != null && product_id in play_yearly_addon_ids) "year" else "month"
                                } else {
                                    active_addons.firstOrNull { it.size_bytes == bytes }?.billing_period
                                        ?.takeIf { it == "year" } ?: "month"
                                }
                            },
                            play_product_for = { bytes ->
                                if (play_install) {
                                    org.astermail.android.billing.play_addon_product_for(billing_state.play_addon_products, bytes)
                                        ?.product_id
                                        ?.takeIf { it in play_active_addon_ids }
                                } else {
                                    null
                                }
                            },
                            on_manage_play = { product_id -> billing_vm.manage_play_addon(product_id) },
                            on_select = { id -> selected_addon_id = id },
                            on_buy = {
                                val id = effective_addon_id
                                if (id == null) {
                                    org.astermail.android.ui.common.app_toast.show(select_addon_first.toString())
                                } else if (!billing_state.is_acting) {
                                    pending_addon_id = id
                                    pending_plan_code = null
                                    show_payment_picker = true
                                }
                            },
                        )
                    }
                }
                settings_row_gap()
            }
            val history_unavailable = history_count == 0 && billing_state.history_failed
            billing_expander_row(
                title = stringResource(R.string.billing_history),
                subtitle = when {
                    history_unavailable -> stringResource(R.string.billing_section_load_failed)
                    history_count > 0 -> pluralStringResource(R.plurals.billing_invoice_count, history_count, history_count)
                    billing_state.history_loaded -> stringResource(R.string.fix_billing_history_empty)
                    else -> null
                },
                icon = TablerIcons.Receipt,
                expanded = show_history && !history_unavailable,
                on_toggle = {
                    if (history_unavailable) billing_vm.load_history() else show_history = !show_history
                },
            )
            if (show_history && !history_unavailable) {
                Column(modifier = Modifier.padding(bottom = AsterSpacing.xs)) {
                    billing_history_list(
                        history = billing_state.history,
                        on_open_pdf = { open_external_url(context, it) },
                    )
                }
            }
            if (play_install) {
                settings_row_gap()
                detail_row(
                    title = stringResource(R.string.billing_play_restore_purchases),
                    icon = billing_icon_renew,
                    on_click = { if (!billing_state.is_acting) billing_vm.restore_play_purchases() },
                )
            }
            if (!play_install) {
            settings_row_gap()
            detail_row(
                title = stringResource(R.string.credits_balance_label),
                subtitle = stringResource(R.string.billing_credits_subtitle),
                icon = TablerIcons.Coin,
                value = billing_state.credits?.let { format_price(it.balance_cents.toInt(), detected_currency) }
                    ?: unloaded_billing_value(billing_state.credits_load_failed),
                on_click = { show_credits = true },
            )
            settings_row_gap()
            detail_row(
                title = stringResource(R.string.academic_discount_label),
                subtitle = stringResource(R.string.billing_academic_subtitle),
                icon = TablerIcons.School,
                value = when (billing_state.academic?.status) {
                    "verified" -> stringResource(R.string.academic_status_verified)
                    "pending" -> stringResource(R.string.academic_status_pending)
                    null -> unloaded_billing_value(billing_state.academic_load_failed)
                    else -> stringResource(R.string.academic_status_none)
                },
                on_click = { show_academic = true },
            )
            }
            settings_row_gap()
            detail_row(
                title = stringResource(R.string.contact_support),
                subtitle = stringResource(R.string.billing_support_subtitle),
                icon = TablerIcons.Messages,
                on_click = { on_open("feedback") },
            )
        }
        v_gap(AsterSpacing.xxl)
    }

    if (show_credits) {
        billing_credits_sheet(
            balance_cents = billing_state.credits?.balance_cents,
            balance_failed = billing_state.credits_load_failed,
            currency = detected_currency,
            use_for_renewals = billing_state.credits?.use_credits_for_renewals == true,
            settings_saving = billing_state.credit_settings_saving,
            packages = billing_state.credit_packages,
            busy = billing_state.is_acting,
            acting_action = billing_state.acting_action,
            on_toggle_renewals = { billing_vm.set_use_credits_for_renewals(it) },
            on_buy = { package_id, crypto -> billing_vm.purchase_credits(package_id, detected_currency, crypto) },
            on_dismiss = { show_credits = false },
        )
    }

    if (show_academic) {
        billing_academic_dialog(
            status = billing_state.academic?.status,
            promo_code = billing_state.academic?.promo_code,
            code_expires_at = billing_state.academic?.code_expires_at,
            submitting = billing_state.academic_submitting,
            sent = billing_state.academic_sent,
            error = billing_state.academic_error,
            on_send = { email, token -> billing_vm.request_academic_discount(email, token) },
            on_resend = { token -> billing_vm.resend_academic_verification(token) },
            on_dismiss = {
                show_academic = false
                billing_vm.reset_academic_form()
            },
        )
    }

    LaunchedEffect(show_payment_picker, play_install) {
        if (!show_payment_picker || !play_install) return@LaunchedEffect
        show_payment_picker = false
        val plan_code = pending_plan_code
        val addon_id = pending_addon_id
        pending_addon_id = null
        if (billing_state.is_acting) return@LaunchedEffect
        if (addon_id != null) {
            billing_vm.purchase_storage_addon(addon_id, effective_addon_interval)
        } else if (plan_code != null) {
            billing_vm.start_checkout(plan_code, billing_interval, detected_currency)
        }
    }

    if (show_payment_picker && !play_install) {
        val picker_tier = pending_plan_code?.let { code -> plan_tiers.firstOrNull { it.code == code } }
        val picker_addon = pending_addon_id?.let { id ->
            billing_state.storage_addons?.available_addons?.firstOrNull { it.id == id }
        }
        val picker_monthly = pending_plan_code?.let {
            org.astermail.android.billing.api_plan_price_cents(billing_state.available_plans, it, "month")
        }
        val picker_yearly = pending_plan_code?.let {
            org.astermail.android.billing.api_plan_price_cents(billing_state.available_plans, it, "year")
        }
        val picker_yearly_selected = billing_interval == "year"
        val picker_addon_interval = if (
            picker_addon != null && effective_addon_interval == "year" && (picker_addon.yearly_price_cents ?: 0) > 0
        ) {
            "year"
        } else {
            "month"
        }
        val picker_amount_cents = picker_addon?.let { addon ->
            if (picker_addon_interval == "year") addon.yearly_price_cents else addon.price_cents
        } ?: if (picker_yearly_selected) picker_yearly else picker_monthly
        val picker_save_cents = if (
            picker_addon == null && picker_yearly_selected && picker_monthly != null && picker_yearly != null
        ) {
            (picker_monthly * 12 - picker_yearly).coerceAtLeast(0).takeIf { it > 0 }
        } else {
            null
        }
        payment_review_dialog(
            title = stringResource(R.string.checkout_review_title),
            plan_name = picker_tier?.let { stringResource(it.name_res) }
                ?: picker_addon?.name
                ?: stringResource(R.string.storage_addons_title),
            interval_label = picker_addon?.let {
                org.astermail.android.billing.billing_interval_per_label(context, picker_addon_interval)
            } ?: picker_tier?.let {
                org.astermail.android.billing.billing_interval_per_label(context, billing_interval)
            },
            amount_text = picker_amount_cents?.let { format_price(it, detected_currency) }
                ?: stringResource(R.string.see_pricing),
            subtotal_text = picker_save_cents?.let { format_price((picker_monthly ?: 0) * 12, detected_currency) },
            save_text = picker_save_cents?.let { format_price(it, detected_currency) },
            is_best_value = picker_tier != null && recommendation.recommended_plan_code == picker_tier.code,
            features = picker_tier?.features.orEmpty(),
            is_busy = billing_state.is_acting,
            initial_method = picker_method,
            on_dismiss = {
                show_payment_picker = false
                picker_method = payment_method_card
            },
            on_confirm = { chosen ->
                picker_method = chosen
                show_payment_picker = false
                if (chosen == payment_method_crypto) {
                    show_crypto_terms = true
                } else {
                    pending_plan_code?.let { billing_vm.start_checkout(it, billing_interval, detected_currency) }
                        ?: pending_addon_id?.let { billing_vm.purchase_storage_addon(it, effective_addon_interval) }
                }
            },
        )
    }

    val downgrade_tier = pending_downgrade_code?.let { code -> plan_tiers.firstOrNull { it.code == code } }
    if (downgrade_tier != null) {
        val downgrade_name = stringResource(downgrade_tier.name_res)
        var downgrade_interval by remember(downgrade_tier.code) { mutableStateOf(current_interval) }
        val downgrade_cents = org.astermail.android.billing.api_plan_price_cents(billing_state.available_plans, downgrade_tier.code, downgrade_interval)
        val interval_label = org.astermail.android.billing.billing_interval_per_label(context, downgrade_interval)
        val downgrade_price_text = downgrade_cents?.let { format_price(it, detected_currency) + " " + interval_label }
            ?: stringResource(R.string.see_pricing)
        LaunchedEffect(downgrade_tier.code, downgrade_interval) {
            billing_vm.load_plan_change_preview(downgrade_tier.code, downgrade_interval)
        }
        DisposableEffect(Unit) { onDispose { billing_vm.clear_plan_change_preview() } }
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = {
                pending_downgrade_code = null
                if (resume_cancel_flow) {
                    resume_cancel_flow = false
                    show_cancel_flow = true
                }
            },
            title = stringResource(R.string.downgrade_to, downgrade_name),
            message = stringResource(
                R.string.downgrade_confirm_message,
                downgrade_name,
                downgrade_price_text,
            ),
            body = {
                Column(verticalArrangement = Arrangement.spacedBy(AsterSpacing.sm)) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        aster_segmented(
                            value = downgrade_interval,
                            options = listOf(
                                switcher_option(id = "month", label = stringResource(R.string.settings_billing_monthly)),
                                switcher_option(id = "year", label = stringResource(R.string.settings_billing_yearly)),
                            ),
                            on_change = { downgrade_interval = it },
                        )
                    }
                    plan_change_preview_text(billing_state)
                }
            },
            footer = {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = stringResource(R.string.cancel),
                    onClick = {
                        pending_downgrade_code = null
                        if (resume_cancel_flow) {
                            resume_cancel_flow = false
                            show_cancel_flow = true
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
                org.astermail.android.design.components.AsterDialogPrimaryButton(
                    label = stringResource(R.string.downgrade),
                    onClick = {
                        pending_downgrade_code = null
                        resume_cancel_flow = false
                        billing_vm.change_plan(downgrade_tier.code, downgrade_interval)
                    },
                    enabled = !billing_state.plan_change_preview_loading,
                    modifier = Modifier.weight(1f),
                )
            },
        )
    }

    if (show_cancel_flow) {
        LaunchedEffect(Unit) {
            billing_vm.load_cancel_impact()
            if (!play_install) billing_vm.load_save_offer()
        }
        cancel_subscription_flow(
            billing_state = billing_state,
            plan_name = current_plan_name.orEmpty(),
            yearly_savings = if (offer_yearly_switch) yearly_savings else null,
            downgrade_offer_label = cancel_offer_label.takeIf { !play_install },
            on_switch_plan = {
                show_cancel_flow = false
                resume_cancel_flow = true
                pending_downgrade_code = cancel_offer_code
            },
            on_switch_yearly = {
                show_cancel_flow = false
                resume_cancel_flow = true
                show_switch_yearly = true
            },
            on_contact_support = {
                show_cancel_flow = false
                resume_cancel_flow = false
                billing_vm.clear_messages()
                on_open("feedback")
            },
            on_dismiss = {
                show_cancel_flow = false
                resume_cancel_flow = false
                billing_vm.clear_messages()
            },
            on_accept_save_offer = { reason -> billing_vm.accept_save_offer(reason) },
            on_decline_save_offer = { billing_vm.clear_messages() },
            on_confirm = { reason, reason_text -> billing_vm.cancel_subscription(reason, reason_text) },
        )
    }

    if (show_switch_yearly) {
        val yearly_price = format_price(
            api_yearly_cents ?: billing_sub?.yearly_switch_offer?.yearly_price_cents?.takeIf { it > 0 } ?: 0,
            detected_currency,
        )
        LaunchedEffect(current_code) { billing_vm.load_plan_change_preview(current_code, "year") }
        DisposableEffect(Unit) { onDispose { billing_vm.clear_plan_change_preview() } }
        val preview = billing_state.plan_change_preview
        val close_switch_yearly = {
            show_switch_yearly = false
            if (resume_cancel_flow) {
                resume_cancel_flow = false
                show_cancel_flow = true
            }
        }
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = close_switch_yearly,
            title = stringResource(R.string.switch_yearly_title),
            message = if (preview != null) {
                stringResource(
                    R.string.switch_yearly_due_today,
                    format_price(preview.amount_due_cents.toInt(), preview.currency),
                    yearly_price,
                    yearly_savings ?: 0,
                )
            } else {
                stringResource(R.string.switch_yearly_message, yearly_price, yearly_savings ?: 0)
            },
            body = when {
                preview == null -> {
                    { plan_change_preview_text(billing_state) }
                }
                preview.current_discount_ends -> {
                    {
                        Text(
                            text = stringResource(R.string.switch_yearly_discount_ends),
                            color = AsterMaterial.colors.text_secondary,
                            fontSize = 13.sp,
                        )
                    }
                }
                else -> null
            },
            footer = {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = stringResource(R.string.cancel),
                    onClick = close_switch_yearly,
                    modifier = Modifier.weight(1f),
                )
                org.astermail.android.design.components.AsterDialogPrimaryButton(
                    label = stringResource(R.string.switch_yearly_confirm),
                    onClick = {
                        show_switch_yearly = false
                        resume_cancel_flow = false
                        billing_vm.switch_billing("year")
                    },
                    enabled = !billing_state.plan_change_preview_loading,
                    modifier = Modifier.weight(1f),
                )
            },
        )
    }

    if (show_crypto_terms && !play_install) {
        crypto_term_dialog(
            on_dismiss = {
                show_crypto_terms = false
                show_payment_picker = true
            },
            on_confirm = { term ->
                show_crypto_terms = false
                pending_term_months = term
                val plan_code = pending_plan_code
                val use_native = plan_code != null &&
                    billing_state.crypto_native_enabled &&
                    billing_state.crypto_native_coins.isNotEmpty()
                when {
                    use_native -> show_crypto_coins = true
                    plan_code != null -> billing_vm.start_crypto_checkout(plan_code, term)
                    else -> pending_addon_id?.let { billing_vm.purchase_addon_crypto(it, term) }
                }
            },
        )
    }

    if (show_crypto_coins && !play_install) {
        crypto_coin_dialog(
            coins = billing_state.crypto_native_coins,
            on_dismiss = {
                show_crypto_coins = false
                show_crypto_terms = true
            },
            on_select = { coin ->
                show_crypto_coins = false
                pending_plan_code?.let {
                    billing_vm.create_crypto_native_invoice(it, pending_term_months, coin.currency, coin.chain)
                }
            },
        )
    }
}

@StringRes
private fun cancel_reason_label(reason: String): Int = when (reason) {
    "too_expensive" -> R.string.cancel_reason_too_expensive
    "not_using" -> R.string.cancel_reason_not_using
    "missing_feature" -> R.string.cancel_reason_missing_feature
    "switched_provider" -> R.string.cancel_reason_switched_provider
    "bugs" -> R.string.cancel_reason_bugs
    "delivery_problems" -> R.string.cancel_reason_delivery_problems
    "privacy_trust" -> R.string.cancel_reason_privacy_trust
    "payment_issue" -> R.string.cancel_reason_payment_issue
    "no_auto_renew" -> R.string.cancel_reason_no_auto_renew
    "duplicate_account" -> R.string.cancel_reason_duplicate_account
    "just_testing" -> R.string.cancel_reason_just_testing
    else -> R.string.cancel_reason_other
}

@StringRes
private fun cancel_reason_prompt(reason: String?): Int = when (reason) {
    "too_expensive" -> R.string.cancel_reason_prompt_too_expensive
    "not_using" -> R.string.cancel_reason_prompt_not_using
    "missing_feature" -> R.string.cancel_reason_prompt_missing_feature
    "switched_provider" -> R.string.cancel_reason_prompt_switched_provider
    "bugs" -> R.string.cancel_reason_prompt_bugs
    "delivery_problems" -> R.string.cancel_reason_prompt_delivery_problems
    "privacy_trust" -> R.string.cancel_reason_prompt_privacy_trust
    "payment_issue" -> R.string.cancel_reason_prompt_payment_issue
    "no_auto_renew" -> R.string.cancel_reason_prompt_no_auto_renew
    "duplicate_account" -> R.string.cancel_reason_prompt_duplicate_account
    "just_testing" -> R.string.cancel_reason_prompt_just_testing
    "other" -> R.string.cancel_reason_prompt_other
    else -> R.string.cancel_reason_text_placeholder
}

private enum class CancelOffer { price, unused, missing, none }

private fun cancel_offer_for(reason: String?): CancelOffer = when (reason) {
    "too_expensive" -> CancelOffer.price
    "not_using" -> CancelOffer.unused
    "missing_feature", "bugs" -> CancelOffer.missing
    else -> CancelOffer.none
}

@Composable
private fun cancel_offer_row(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, on_click: () -> Unit) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(AsterShapes.control)
            .clickable(role = Role.Button, onClick = on_click)
            .padding(horizontal = AsterSpacing.sm, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.accent_blue,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(AsterSpacing.sm))
        Text(
            text = label,
            color = colors.accent_blue,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = TablerIcons.ChevronRight,
            contentDescription = null,
            tint = colors.accent_blue,
            modifier = Modifier.size(16.dp).mirror_in_rtl(),
        )
    }
}

@Composable
private fun cancel_impact_lines(impact: org.astermail.android.api.billing.CancelImpactResponse?): List<String> {
    val context = LocalContext.current
    return buildList {
        if (impact != null) {
            if (impact.aliases_to_disable > 0) add(pluralStringResource(R.plurals.cancel_impact_aliases, impact.aliases_to_disable, impact.aliases_to_disable))
            if (impact.domains_to_suspend > 0) add(pluralStringResource(R.plurals.cancel_impact_domains, impact.domains_to_suspend, impact.domains_to_suspend))
            if (impact.storage_over_limit) {
                add(
                    stringResource(
                        R.string.cancel_impact_storage,
                        android.text.format.Formatter.formatShortFileSize(context, impact.storage_used_bytes),
                        android.text.format.Formatter.formatShortFileSize(context, impact.storage_limit_after_bytes),
                    ),
                )
            }
            if (impact.templates_to_disable > 0) add(pluralStringResource(R.plurals.cancel_impact_templates, impact.templates_to_disable, impact.templates_to_disable))
            if (impact.signatures_to_disable > 0) add(pluralStringResource(R.plurals.cancel_impact_signatures, impact.signatures_to_disable, impact.signatures_to_disable))
            if (impact.catch_all_to_revoke > 0) add(stringResource(R.string.cancel_impact_catch_all))
            if (impact.family_members_affected > 0) add(pluralStringResource(R.plurals.cancel_impact_family, impact.family_members_affected, impact.family_members_affected))
        }
    }
}

@Composable
private fun cancel_subscription_flow(
    billing_state: org.astermail.android.billing.BillingUiState,
    plan_name: String,
    yearly_savings: Int?,
    downgrade_offer_label: String?,
    on_switch_plan: () -> Unit,
    on_switch_yearly: () -> Unit,
    on_contact_support: () -> Unit,
    on_dismiss: () -> Unit,
    on_accept_save_offer: (reason: String?) -> Boolean,
    on_decline_save_offer: () -> Unit,
    on_confirm: (reason: String?, reason_text: String?) -> Boolean,
) {
    val colors = AsterMaterial.colors
    var reason by remember { mutableStateOf<String?>(null) }
    var reason_text by remember { mutableStateOf("") }
    var step by remember { mutableStateOf(CancelStep.reason) }
    var confirm_came_from by remember { mutableStateOf(CancelStep.reason) }
    var submitted by remember { mutableStateOf(false) }
    var save_terms by remember { mutableStateOf<org.astermail.android.billing.SaveOfferTerms?>(null) }
    var save_submitted by remember { mutableStateOf(false) }
    val cancelling = billing_state.is_acting && billing_state.acting_action == "cancel"
    val saving = billing_state.is_acting && billing_state.acting_action == "save_offer"
    LaunchedEffect(cancelling, billing_state.error) {
        if (submitted && !cancelling) {
            if (billing_state.error == null) on_dismiss() else submitted = false
        }
    }
    LaunchedEffect(saving, billing_state.error) {
        if (save_submitted && !saving) {
            if (billing_state.error == null) on_dismiss() else save_submitted = false
        }
    }
    val impact = billing_state.cancel_impact
    val lines = cancel_impact_lines(impact)
    val offer = cancel_offer_for(reason)
    val offer_available = when (offer) {
        CancelOffer.price -> downgrade_offer_label != null || yearly_savings != null
        CancelOffer.unused -> lines.isNotEmpty()
        CancelOffer.missing -> true
        CancelOffer.none -> false
    }
    val cancel_now_label = stringResource(R.string.billing_cancel_now)
    val has_save_offer = org.astermail.android.billing.save_offer_for(reason, billing_state.save_offer) != null
    val retention_step = org.astermail.android.billing.retention_step_for(has_save_offer, offer_available)
    val open_step = { target: CancelStep ->
        if (target == CancelStep.save) {
            save_terms = org.astermail.android.billing.save_offer_for(reason, billing_state.save_offer)
        }
        on_decline_save_offer()
        step = target
    }
    val go_to_confirm = { from: CancelStep ->
        on_decline_save_offer()
        confirm_came_from = from
        step = CancelStep.confirm
    }
    val terms = save_terms
    if (step == CancelStep.save && terms != null) {
        val failure = if (save_submitted) null else billing_state.error
        val still_eligible = has_save_offer
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = { if (!saving) on_dismiss() },
            title = stringResource(R.string.save_offer_title),
            message = pluralStringResource(R.plurals.save_offer_body, terms.months, plan_name, terms.percent_off, terms.months),
            body = {
                Column(verticalArrangement = Arrangement.spacedBy(AsterSpacing.sm)) {
                    Text(text = stringResource(R.string.save_offer_hint), color = colors.text_secondary, fontSize = 13.sp)
                    if (failure != null) {
                        Text(text = failure, color = colors.danger, fontSize = 13.sp)
                    }
                }
            },
            footer = {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = cancel_now_label,
                    onClick = { go_to_confirm(CancelStep.save) },
                    enabled = !saving,
                    modifier = Modifier.weight(1f),
                )
                org.astermail.android.design.components.AsterDialogPrimaryButton(
                    label = stringResource(R.string.save_offer_action, terms.percent_off),
                    onClick = { save_submitted = on_accept_save_offer(reason) },
                    enabled = !saving && still_eligible,
                    is_loading = saving,
                    modifier = Modifier.weight(1f),
                )
            },
        )
    } else if (step == CancelStep.offer) {
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = on_dismiss,
            title = when (offer) {
                CancelOffer.price -> stringResource(R.string.billing_cancel_offer_title_price)
                CancelOffer.unused -> stringResource(R.string.billing_cancel_offer_title_unused)
                else -> stringResource(R.string.billing_cancel_offer_title_missing)
            },
            message = when (offer) {
                CancelOffer.price -> stringResource(R.string.billing_cancel_offer_body_price)
                CancelOffer.unused -> stringResource(R.string.billing_cancel_offer_body_unused)
                else -> stringResource(R.string.billing_cancel_offer_body_missing)
            },
            body = {
                Column(verticalArrangement = Arrangement.spacedBy(AsterSpacing.sm)) {
                    when (offer) {
                        CancelOffer.price -> {
                            if (downgrade_offer_label != null) {
                                cancel_offer_row(downgrade_offer_label, TablerIcons.ArrowDown, on_switch_plan)
                            }
                            if (yearly_savings != null) {
                                cancel_offer_row(stringResource(R.string.switch_yearly_save, yearly_savings), TablerIcons.Calendar, on_switch_yearly)
                            }
                        }
                        CancelOffer.unused -> {
                            lines.forEach { line ->
                                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(AsterSpacing.sm)) {
                                    Icon(
                                        imageVector = TablerIcons.Check,
                                        contentDescription = null,
                                        tint = colors.success,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(text = line, color = colors.text_primary, fontSize = 13.sp)
                                }
                            }
                        }
                        else -> {
                            cancel_offer_row(stringResource(R.string.contact_support), TablerIcons.Messages, on_contact_support)
                        }
                    }
                }
            },
            footer = {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = cancel_now_label,
                    onClick = { go_to_confirm(CancelStep.offer) },
                    modifier = Modifier.weight(1f),
                )
                org.astermail.android.design.components.AsterDialogPrimaryButton(
                    label = stringResource(R.string.keep_plan),
                    onClick = on_dismiss,
                    modifier = Modifier.weight(1f),
                )
            },
        )
    } else if (step == CancelStep.confirm) {
        val failure = if (submitted) null else billing_state.error
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = { if (!cancelling) on_dismiss() },
            title = stringResource(R.string.cancel_impact_title),
            message = when {
                billing_state.cancel_impact_loading -> stringResource(R.string.loading)
                impact == null -> stringResource(R.string.cancel_impact_unavailable)
                lines.isEmpty() -> stringResource(R.string.cancel_impact_none)
                else -> stringResource(R.string.cancel_impact_intro)
            },
            body = if (lines.isEmpty() && failure == null) {
                null
            } else {
                {
                    Column(verticalArrangement = Arrangement.spacedBy(AsterSpacing.xs)) {
                        if (failure != null) {
                            Text(text = failure, color = colors.danger, fontSize = 13.sp)
                        }
                        lines.forEach { line ->
                            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(AsterSpacing.sm)) {
                                Icon(
                                    imageVector = TablerIcons.AlertTriangle,
                                    contentDescription = null,
                                    tint = colors.danger,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(text = line, color = colors.text_primary, fontSize = 13.sp)
                            }
                        }
                    }
                }
            },
            footer = {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = stringResource(R.string.back),
                    onClick = {
                        open_step(
                            org.astermail.android.billing.step_before_confirm(confirm_came_from, has_save_offer, offer_available),
                        )
                    },
                    enabled = !cancelling,
                    modifier = Modifier.weight(1f),
                )
                org.astermail.android.design.components.AsterDialogDestructiveButton(
                    label = stringResource(R.string.cancel_subscription),
                    onClick = { submitted = on_confirm(reason, reason_text) },
                    enabled = !cancelling && !billing_state.cancel_impact_loading,
                    is_loading = cancelling,
                    modifier = Modifier.weight(1f),
                )
            },
        )
    } else if (step == CancelStep.reason) {
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = on_dismiss,
            title = stringResource(R.string.cancel_reason_title),
            message = stringResource(R.string.cancel_reason_description),
            body = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.selectableGroup(),
                ) {
                    org.astermail.android.billing.CANCEL_REASONS.forEach { option ->
                        val active = reason == option
                        billing_option_row(
                            title = stringResource(cancel_reason_label(option)),
                            selected = active,
                            on_click = { reason = if (active) null else option },
                            modifier = Modifier.clip(billing_control_shape),
                        )
                    }
                    Spacer(Modifier.height(AsterSpacing.xs))
                    AsterTextField(
                        value = reason_text,
                        onValueChange = { reason_text = it.take(org.astermail.android.billing.MAX_CANCEL_REASON_TEXT) },
                        placeholder = stringResource(cancel_reason_prompt(reason)),
                        singleLine = false,
                        min_lines = 2,
                        max_lines = 4,
                    )
                    if (retention_step != null) {
                        Spacer(Modifier.height(AsterSpacing.xs))
                        cancel_offer_row(
                            stringResource(R.string.billing_cancel_see_options),
                            TablerIcons.Heart,
                        ) { open_step(retention_step) }
                    }
                }
            },
            footer = {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = stringResource(R.string.keep_plan),
                    onClick = on_dismiss,
                    modifier = Modifier.weight(1f),
                )
                org.astermail.android.design.components.AsterDialogPrimaryButton(
                    label = cancel_now_label,
                    onClick = { go_to_confirm(CancelStep.reason) },
                    modifier = Modifier.weight(1f),
                )
            },
        )
    }
}

@Composable
private fun plan_change_preview_text(billing_state: org.astermail.android.billing.BillingUiState) {
    val colors = AsterMaterial.colors
    val preview = billing_state.plan_change_preview
    val text = when {
        billing_state.plan_change_preview_loading -> stringResource(R.string.plan_change_preview_loading)
        preview != null -> stringResource(
            R.string.plan_change_due_today,
            format_price(preview.amount_due_cents.toInt(), preview.currency),
        )
        billing_state.plan_change_preview_failed -> stringResource(R.string.plan_change_preview_failed)
        else -> return
    }
    Text(
        text = text,
        color = if (preview != null) colors.text_primary else colors.text_tertiary,
        fontSize = 13.sp,
        fontWeight = if (preview != null) FontWeight.SemiBold else FontWeight.Normal,
    )
}

@Composable
private fun crypto_resume_card(
    invoice: org.astermail.android.api.billing.CryptoNativePendingInvoice,
    on_resume: () -> Unit,
) {
    val coin_label = invoice.display_name.ifBlank { invoice.currency.uppercase() }
    val expires = invoice.expires_at.takeIf { it.isNotBlank() }?.let { absolute_date_label(it) }
    val pay_with = stringResource(R.string.crypto_native_invoice_title, coin_label)
    AsterCard(modifier = Modifier.fillMaxWidth()) {
        detail_row(
            title = stringResource(R.string.billing_crypto_resume_title),
            subtitle = if (expires == null) pay_with else pay_with + ", " + stringResource(R.string.billing_crypto_resume_expires, expires),
            icon = TablerIcons.Clock,
            on_click = on_resume,
            trailing = {
                billing_action_text(
                    label = stringResource(R.string.crypto_native_pending_banner_action),
                    on_click = on_resume,
                )
            },
        )
    }
}

@Composable
internal fun crypto_term_dialog(
    on_dismiss: () -> Unit,
    on_confirm: (Int) -> Unit,
    offer_prices: Map<Int, review_offer_price> = emptyMap(),
    initial_term: Int = 1,
    offer_percent: Int? = null,
) {
    val colors = AsterMaterial.colors
    var selected_term by remember { mutableStateOf(initial_term) }
    val terms = listOf(
        1 to stringResource(R.string.crypto_term_1_month),
        3 to stringResource(R.string.crypto_term_3_months),
        6 to stringResource(R.string.crypto_term_6_months),
        12 to stringResource(R.string.crypto_term_12_months),
        24 to stringResource(R.string.crypto_term_24_months),
    )

    org.astermail.android.design.components.AsterDialog(
        on_dismiss = on_dismiss,
        title = stringResource(R.string.crypto_term_title),
        body = {
            Column(verticalArrangement = Arrangement.spacedBy(AsterSpacing.sm)) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.selectableGroup(),
                ) {
                    terms.forEach { (months, label) ->
                        val term_active = selected_term == months
                        billing_option_row(
                            title = label,
                            selected = term_active,
                            on_click = { selected_term = months },
                            modifier = Modifier.clip(billing_control_shape),
                            below = offer_prices[months]?.let { term_offer -> { offer_price_line(term_offer) } },
                        )
                    }
                }
                if (offer_percent != null && selected_term < 12 && offer_prices.containsKey(selected_term)) {
                    Text(
                        text = stringResource(R.string.special_offer_crypto_one_payment, offer_percent),
                        color = colors.text_secondary,
                        fontSize = 13.sp,
                    )
                }
            }
        },
        footer = {
            org.astermail.android.design.components.AsterDialogOutlineButton(
                label = stringResource(R.string.back),
                onClick = on_dismiss,
            )
            org.astermail.android.design.components.AsterDialogPrimaryButton(
                label = stringResource(R.string.action_continue),
                onClick = { on_confirm(selected_term) },
            )
        },
    )
}

@Composable
private fun crypto_coin_dialog(
    coins: List<org.astermail.android.api.billing.CryptoNativeCoin>,
    on_dismiss: () -> Unit,
    on_select: (org.astermail.android.api.billing.CryptoNativeCoin) -> Unit,
) {
    val colors = AsterMaterial.colors
    val ordered = remember(coins) { coins.sortedByDescending { it.recommended } }

    org.astermail.android.design.components.AsterDialog(
        on_dismiss = on_dismiss,
        title = stringResource(R.string.crypto_native_choose_coin),
        body = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ordered.forEach { coin ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 54.dp)
                            .clip(billing_control_shape)
                            .clickable(role = Role.Button) { on_select(coin) }
                            .padding(horizontal = AsterSpacing.sm, vertical = AsterSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(AsterSpacing.md),
                    ) {
                        coin_mark(
                            currency = coin.currency,
                            chain = coin.chain,
                            label = coin.display_name,
                            size = 26.dp,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                coin.display_name,
                                color = colors.text_primary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                stringResource(R.string.crypto_native_coin_on_chain, coin.chain),
                                color = colors.text_tertiary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (coin.recommended) {
                            Text(
                                stringResource(R.string.crypto_native_recommended),
                                color = colors.accent_blue,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        footer = {
            org.astermail.android.design.components.AsterDialogOutlineButton(
                label = stringResource(R.string.back),
                onClick = on_dismiss,
            )
        },
    )
}

@Composable
private fun storage_limit_notice() {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(tonal_surface_color(colors, colors.danger), AsterShapes.island)
            .padding(AsterSpacing.md),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = TablerIcons.AlertTriangle,
            contentDescription = null,
            tint = colors.danger,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(AsterSpacing.sm))
        Column {
            Text(
                text = stringResource(R.string.fix_billing_storage_limit_exceeded),
                color = colors.danger,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.billing_storage_limit_description),
                color = colors.text_secondary,
                fontSize = 13.sp,
            )
        }
    }
}

@Composable
internal fun plan_recommendation_banner(
    recommendation: plan_recommendation,
    current_plan_name: String?,
    recommended_tier_name: String?,
) {
    val colors = AsterMaterial.colors
    if (!recommendation.is_paid || current_plan_name.isNullOrBlank()) return

    val show_storage_tight =
        !recommendation.is_top_tier &&
            recommendation.storage_is_tight &&
            recommended_tier_name != null

    AsterCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(AsterSpacing.lg)) {
            Text(
                text = if (recommendation.is_top_tier) {
                    stringResource(R.string.settings_plan_top_tier_title)
                } else {
                    stringResource(R.string.settings_plan_current_title, current_plan_name)
                },
                color = colors.text_primary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(AsterSpacing.xs))
            Text(
                text = when {
                    recommendation.is_top_tier -> stringResource(
                        R.string.settings_plan_top_tier_note,
                        current_plan_name,
                    )
                    show_storage_tight -> stringResource(
                        R.string.settings_plan_storage_tight_note,
                        recommendation.storage_percent.toInt(),
                        recommended_tier_name.orEmpty(),
                    )
                    else -> stringResource(
                        R.string.settings_plan_current_note,
                        recommendation.storage_percent.toInt(),
                    )
                },
                color = colors.text_secondary,
                fontSize = 13.sp,
            )
        }
    }
    v_gap(AsterSpacing.md)
}


@Composable
private fun notice_row(
    text: String,
    accent: Color,
    loading: Boolean = false,
    action_label: String? = null,
    on_action: (() -> Unit)? = null,
    on_dismiss: (() -> Unit)? = null,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(tonal_surface_color(colors, accent), AsterShapes.island)
            .padding(horizontal = AsterSpacing.md, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
    ) {
        if (loading) {
            org.astermail.android.design.components.aster_spinner(
                color = accent,
                stroke_width = 2.dp,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = text,
            color = colors.text_secondary,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f),
        )
        if (action_label != null && on_action != null) {
            Text(
                text = action_label,
                color = colors.accent_blue,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(AsterShapes.control)
                    .clickable(role = Role.Button, onClick = on_action)
                    .padding(vertical = 14.dp),
            )
        }
        if (on_dismiss != null) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = on_dismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = TablerIcons.X,
                    contentDescription = stringResource(R.string.dismiss),
                    tint = colors.text_muted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
