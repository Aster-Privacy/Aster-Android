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

package org.astermail.android.ui.upgrade

import org.astermail.android.api.billing.AvailablePlan
import org.astermail.android.ui.common.vertical_scroll_with_indicator
import compose.icons.TablerIcons
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import compose.icons.tablericons.ChevronDown
import compose.icons.tablericons.InfoCircle
import compose.icons.tablericons.AlertCircle
import compose.icons.tablericons.CircleCheck
import compose.icons.tablericons.X

import android.content.Context
import androidx.activity.compose.BackHandler
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.astermail.android.R
import org.astermail.android.billing.BillingUiState
import org.astermail.android.billing.BillingViewModel
import org.astermail.android.billing.play_offer_for
import org.astermail.android.billing.plan_display_name
import org.astermail.android.billing.PlayOffer
import org.astermail.android.billing.play_price_cents
import org.astermail.android.billing.api_plan_price_cents
import org.astermail.android.billing.billing_interval_per_label
import org.astermail.android.billing.format_money
import org.astermail.android.design.AsterEasing
import org.astermail.android.design.AsterExpandVisibility
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterMotionSpec
import org.astermail.android.design.AsterSpring
import org.astermail.android.design.aster_fade_through
import org.astermail.android.design.aster_reduce_motion
import org.astermail.android.design.components.AsterPlanTag
import org.astermail.android.design.SquircleShape
import org.astermail.android.design.acrylic
import org.astermail.android.ui.settings.detail.aster_segmented
import org.astermail.android.ui.settings.detail.crypto_term_dialog
import org.astermail.android.ui.settings.detail.switcher_option
import org.astermail.android.ui.settings.detail.payment_method_crypto
import org.astermail.android.ui.settings.detail.payment_review_dialog
import org.astermail.android.ui.settings.detail.review_offer_price
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.astermail.android.SITE_TERMS_URL

private val link_padding = PaddingValues(vertical = 8.dp)

private const val SPECIAL_OFFER_INTERVAL = "month"
private const val SPECIAL_OFFER_YEARLY_INTERVAL = "year"
private const val SPECIAL_OFFER_PLAY_RETRY_ATTEMPTS = 5
private const val SPECIAL_OFFER_PLAY_RETRY_MS = 10_000L
private const val HERO_ASPECT_RATIO = 2.4f
private const val HERO_ASPECT_RATIO_COMPACT = 3.2f
private val COMPACT_HEIGHT = 780.dp

internal val SPECIAL_OFFER_CARD_SHAPE = SquircleShape(24.dp)
private val ERROR_SHAPE = SquircleShape(12.dp)
internal val SPECIAL_OFFER_CARD_MAX_WIDTH = 420.dp
private val CARD_PADDING = 20.dp
private val CTA_HEIGHT = 52.dp
private val CTA_LIP = 2.dp
private val CTA_SHAPE = SquircleShape(999.dp)
private val SCRIM_COLOR = Color(0xE6000000)
private val CLOSE_BUTTON_SIZE = 34.dp
private const val HERO_FADE_START = 0.58f
private val DIVIDER_THICKNESS = 1.5.dp
private val CLOSE_TOUCH_TARGET = 48.dp
private val BENEFIT_CHECK_SIZE = 20.dp
private const val CLOSE_MS = 200
private const val SCRIM_LEAD = 1.6f
private const val APPEAR_START_SCALE = 0.94f
private val APPEAR_LIFT = 18.dp

internal fun special_offer_price_pair(
    list_cents: Long,
    percent_off: Int,
    currency: String,
    badge: String,
): review_offer_price = review_offer_price(
    original = format_money(list_cents, currency),
    discounted = format_money(special_offer_price_cents(list_cents, percent_off), currency),
    badge = badge,
)

internal data class special_offer_labels(val original: String, val discounted: String)

internal fun special_offer_play_labels(play_offer: PlayOffer?, percent_off: Int): special_offer_labels? {
    if (play_offer == null) return null
    val list_cents = play_price_cents(play_offer.price_micros).toLong()
    val original = play_offer.formatted_price.takeIf { it.isNotBlank() }
        ?: format_money(list_cents, play_offer.currency_code)
    val discounted = play_offer.intro_formatted_price?.takeIf { it.isNotBlank() }
        ?: play_offer.intro_price_micros?.let { format_money(play_price_cents(it).toLong(), play_offer.currency_code) }
        ?: format_money(special_offer_price_cents(list_cents, percent_off), play_offer.currency_code)
    return special_offer_labels(original = original, discounted = discounted)
}

internal fun special_offer_term_prices(
    offer: SpecialOfferState,
    plan_code: String?,
    monthly_cents: Long?,
    yearly_cents: Long?,
    badge: String,
): Map<Int, review_offer_price> =
    SPECIAL_OFFER_CRYPTO_TERMS
        .filter { offer.applies_to_crypto_term(plan_code, it) }
        .mapNotNull { term ->
            special_offer_crypto_term_cents(monthly_cents, yearly_cents, term)?.let { total ->
                term to special_offer_price_pair(total, offer.effective_percent_off, SPECIAL_OFFER_CURRENCY, badge)
            }
        }
        .toMap()

private fun Context.find_offer_activity(): ComponentActivity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is ComponentActivity) return current
        current = current.baseContext
    }
    return null
}

@Composable
fun special_offer_view_model(): SpecialOfferViewModel {
    val context = LocalContext.current
    val activity = remember(context) { context.find_offer_activity() }
    return if (activity != null) hiltViewModel(activity) else hiltViewModel()
}

private const val SYNCED_PREFERENCES_WAIT_MS = 8_000L

private val deferred_domain_offers = mutableSetOf<String>()

@Composable
internal fun domain_announcement_host(
    owner: String?,
    inbox: Boolean,
    settings: org.astermail.android.settings.SettingsViewModel,
    on_plans: () -> Unit,
) {
    if (owner.isNullOrBlank()) return
    domain_announcement(
        owner = owner,
        inbox = inbox,
        settings = settings,
        vm = hiltViewModel(key = "domain_notice_$owner"),
        offer_vm = special_offer_view_model(),
        on_plans = on_plans,
        offer_host = { SpecialOfferHost() },
    )
}

internal fun open_announcement_terms(context: Context, open: (String) -> Unit) {
    if (org.astermail.android.ui.mail.keep_web_link_closed(context, SITE_TERMS_URL)) return
    open(SITE_TERMS_URL)
}

@Composable
internal fun domain_announcement(
    owner: String,
    inbox: Boolean,
    settings: org.astermail.android.settings.SettingsViewModel,
    vm: org.astermail.android.settings.PrimaryAddressViewModel,
    offer_vm: SpecialOfferViewModel,
    on_plans: () -> Unit,
    offer_host: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("domain_announcement", Context.MODE_PRIVATE) }
    val offer by offer_vm.state.collectAsStateWithLifecycle()
    val raw_profile by settings.state.collectAsStateWithLifecycle()
    val profile = org.astermail.android.ui.common.settings_for_current_account(raw_profile, owner)
    var checked by remember(owner) { mutableStateOf(prefs.getBoolean(owner, false)) }
    var result by remember(owner) {
        mutableStateOf<org.astermail.android.api.account.PrimaryAddressEligibilityResponse?>(null)
    }
    var changing by remember(owner) { mutableStateOf(false) }
    LaunchedEffect(owner, inbox, offer.is_open) {
        if (!inbox || offer.is_open) {
            result = null
            return@LaunchedEffect
        }
        if (checked) return@LaunchedEffect
        delay(1500)
        val synced = kotlinx.coroutines.withTimeoutOrNull(SYNCED_PREFERENCES_WAIT_MS) {
            settings.state.first { it.preferences_authoritative && it.preferences != null }.preferences
        }
        if (synced?.new_domain_announcement_seen == true) {
            prefs.edit().putBoolean(owner, true).apply()
            checked = true
            return@LaunchedEffect
        }
        result = vm.domain_notice(owner)
        checked = true
    }
    if (changing && inbox) {
        val signature_multi by settings.signature_multi.collectAsStateWithLifecycle()
        LaunchedEffect(Unit) { settings.load_signature() }
        org.astermail.android.ui.settings.detail.change_primary_address_dialog(
            current_address = profile.user?.email.orEmpty(),
            display_name = profile.user?.display_name.orEmpty(),
            alias_addresses = profile.aliases.filter {
                it.is_enabled && !it.decryption_failed && !it.is_retained_primary
            }.map { it.address },
            on_dismiss = { changing = false; vm.reset() },
            on_changed = {
                settings.load_profile(force = true)
                settings.load_aliases(force = true)
                settings.load_signature()
                vm.load_eligibility()
            },
            keeps_signatures = signature_multi,
            vm = vm,
        )
        return
    }
    val notice = result
    if (notice != null && inbox && !offer.is_open) {
        val colors = AsterMaterial.colors
        val uri = androidx.compose.ui.platform.LocalUriHandler.current
        val paid = profile.subscription?.plan?.code?.lowercase() !in listOf(null, "", "free")
        androidx.compose.ui.window.Dialog(onDismissRequest = { result = null }) {
            LaunchedEffect(owner) {
                prefs.edit().putBoolean(owner, true).apply()
                deferred_domain_offers.add(owner)
                org.astermail.android.ui.onboarding.TwoFactorBannerSession.dismiss()
                val synced = settings.state.value
                val current = synced.preferences
                if (synced.preferences_authoritative && current != null && !current.new_domain_announcement_seen) {
                    settings.save_preferences(current.copy(new_domain_announcement_seen = true))
                }
            }
            Column(
                Modifier.fillMaxWidth().clip(SPECIAL_OFFER_CARD_SHAPE)
                    .acrylic(colors, SPECIAL_OFFER_CARD_SHAPE, colors.bg_card)
                    .verticalScroll(rememberScrollState()),
            ) {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr,
                ) {
                    Row(
                        Modifier.fillMaxWidth().background(
                            Brush.verticalGradient(listOf(colors.accent_blue.copy(alpha = 0.18f), Color.Transparent)),
                        ).padding(vertical = 28.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Image(painterResource(R.drawable.aster_wordmark), "Aster", Modifier.width(124.dp))
                        Text(".me", fontSize = 38.sp, fontWeight = FontWeight.Bold, color = colors.accent_blue)
                    }
                }
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.announcement_new_domain_title), color = colors.text_primary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.announcement_new_domain_intro), color = colors.text_secondary)
                    domain_point(R.string.announcement_new_domain_keep_title, stringResource(R.string.announcement_new_domain_keep_body, notice.current_address))
                    notice.new_domain_move?.let { move ->
                        domain_point(R.string.announcement_new_domain_move_title, if (move.own_name_available)
                            stringResource(R.string.announcement_new_domain_move_body, move.suggested_address)
                        else stringResource(R.string.announcement_new_domain_move_body_any))
                        androidx.compose.material3.TextButton(contentPadding = link_padding, onClick = {
                            vm.reset()
                            vm.load_eligibility()
                            changing = true
                            result = null
                        }) { Text(stringResource(R.string.announcement_new_domain_move_action), color = colors.accent_blue) }
                    }
                    domain_point(R.string.announcement_new_domain_cx_title, stringResource(R.string.announcement_new_domain_cx_body))
                    domain_point(R.string.announcement_new_domain_terms_title, stringResource(R.string.announcement_new_domain_terms_body))
                    androidx.compose.material3.TextButton(contentPadding = link_padding, onClick = { open_announcement_terms(context, uri::openUri) }) {
                        Text(stringResource(R.string.announcement_new_domain_terms_action), color = colors.accent_blue)
                    }
                    domain_point(R.string.announcement_new_domain_support_title, stringResource(
                        if (paid) R.string.announcement_new_domain_support_paid else R.string.announcement_new_domain_support_body,
                        "\$15,000",
                    ))
                    if (!paid) {
                        androidx.compose.material3.Button(modifier = Modifier.fillMaxWidth(), onClick = { result = null; on_plans() }) {
                            Text(stringResource(R.string.upgrade_view_plans))
                        }
                    }
                    androidx.compose.material3.TextButton(modifier = Modifier.fillMaxWidth(), onClick = { result = null }) {
                        Text(stringResource(if (paid) R.string.done else R.string.upgrade_not_now), color = colors.accent_blue)
                    }
                }
            }
        }
    } else if (org.astermail.android.BuildConfig.SPECIAL_OFFER && (offer.is_open || (checked && owner !in deferred_domain_offers))) {
        offer_host()
    }
}

@Composable
private fun domain_point(title: Int, body: String) {
    val colors = AsterMaterial.colors
    Text(stringResource(title), color = colors.text_primary, fontWeight = FontWeight.SemiBold)
    Text(body, color = colors.text_secondary)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpecialOfferHost() {
    val play_install = org.astermail.android.billing.remember_play_install()
    val offer_vm = special_offer_view_model()
    val offer_state by offer_vm.state.collectAsStateWithLifecycle()
    val billing_vm: BillingViewModel = org.astermail.android.billing.billing_view_model()
    val billing_state by billing_vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycle_owner = LocalLifecycleOwner.current

    LaunchedEffect(Unit) { offer_vm.retry_load() }

    DisposableEffect(lifecycle_owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event != Lifecycle.Event.ON_RESUME) return@LifecycleEventObserver
            offer_vm.retry_load()
            if (play_install && offer_vm.state.value.auto_show && !special_offer_play_ready(billing_vm.state.value, offer_vm.state.value.play_offer_ids)) {
                billing_vm.refresh_play_special_offer()
            }
        }
        lifecycle_owner.lifecycle.addObserver(observer)
        onDispose { lifecycle_owner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(play_install) {
        if (play_install) billing_vm.load_play_offers()
    }

    val all_plan_codes = special_offer_plan_codes(offer_state.eligible_terms).ifEmpty { listOfNotNull(offer_state.plan_code) }
    val plan_codes = offer_selectable_plan_codes(offer_state, billing_state, play_install, all_plan_codes)
        .ifEmpty { all_plan_codes }
    var selected_plan_code by rememberSaveable { mutableStateOf("") }
    var interval by rememberSaveable { mutableStateOf(SPECIAL_OFFER_YEARLY_INTERVAL) }
    val is_holiday = offer_state.visual_theme == special_offer_theme.holiday
    val checkout_interval = interval
    val plan_code = (
        if (is_holiday) {
            holiday_default_plan(plan_codes, selected_plan_code.takeIf { it.isNotEmpty() }) {
                offer_state.covers(it, checkout_interval)
            }
        } else {
            selected_plan_code.takeIf { it in plan_codes }
                ?: plan_codes.firstOrNull { it == "nova" }
                ?: plan_codes.firstOrNull()
        }
        ) ?: SPECIAL_OFFER_DEFAULT_PLAN_CODE
    val is_yearly = checkout_interval == SPECIAL_OFFER_YEARLY_INTERVAL
    val covered = offer_state.covers(plan_code, checkout_interval)
    val play_target = if (play_install) {
        play_special_target_for(
            offer_play_config(billing_state),
            billing_state.play_offers,
            billing_state.play_products,
            plan_code,
            checkout_interval,
            offer_state.play_offer_ids,
        )
    } else {
        null
    }
    val play_offer = if (covered) play_target?.offer else null
    val route = offer_checkout_route(offer_state, billing_state, plan_code, checkout_interval, play_install)
    val yearly_route = offer_checkout_route(offer_state, billing_state, plan_code, SPECIAL_OFFER_YEARLY_INTERVAL, play_install)
    val can_switch_to_yearly = !is_yearly && yearly_route != OfferRoute.None
    val list_cents = special_offer_list_cents(
        plan_code,
        checkout_interval,
        play_install,
        billing_state.play_offers,
        billing_state.play_products,
        billing_state.available_plans,
    )
    val prices_pending = list_cents == null
    val play_ready = special_offer_play_ready(billing_state, offer_state.play_offer_ids)

    LaunchedEffect(offer_state.auto_show, play_install, play_ready) {
        if (!offer_state.auto_show) return@LaunchedEffect
        if (!play_install || play_ready) {
            offer_vm.claim_and_open()
            return@LaunchedEffect
        }
        repeat(SPECIAL_OFFER_PLAY_RETRY_ATTEMPTS) { attempt ->
            delay(SPECIAL_OFFER_PLAY_RETRY_MS * (attempt + 1))
            billing_vm.refresh_play_special_offer()
        }
    }

    LaunchedEffect(billing_state.subscription?.plan?.code) {
        offer_vm.on_plan_code(billing_state.subscription?.plan?.code)
    }

    var play_cta_pressed by remember { mutableStateOf(false) }
    var offer_success by remember { mutableStateOf(false) }
    var purchased_plan_code by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(billing_state.play_confirmed_product, billing_state.play_confirmed_special_offer) {
        if (billing_state.play_confirmed_product == null) return@LaunchedEffect
        val special_offer = billing_state.play_confirmed_special_offer
        billing_vm.consume_play_confirmation()
        if (!special_offer) return@LaunchedEffect
        offer_vm.mark_redeemed()
        if (offer_state.is_open && play_cta_pressed) offer_success = true
        play_cta_pressed = false
    }
    LaunchedEffect(
        offer_state.is_open,
        billing_state.is_acting,
        billing_state.play_purchase_request,
        billing_state.play_confirmed_product,
        billing_state.error,
        billing_state.info,
    ) {
        if (!offer_state.is_open) {
            play_cta_pressed = false
            return@LaunchedEffect
        }
        if (!play_install || !play_cta_pressed || billing_state.is_acting) return@LaunchedEffect
        if (billing_state.play_purchase_request != null || billing_state.play_confirmed_product != null) return@LaunchedEffect
        if (billing_state.error.isNullOrBlank() && billing_state.info.isNullOrBlank()) play_cta_pressed = false
    }

    var offer_checkout_pending by remember { mutableStateOf(false) }
    LaunchedEffect(offer_state.owns_checkout, billing_state.is_acting, billing_state.checkout_url) {
        if (offer_state.owns_checkout) {
            offer_checkout_pending = true
            return@LaunchedEffect
        }
        if (!offer_checkout_pending || billing_state.is_acting) return@LaunchedEffect
        offer_checkout_pending = false
        if (billing_state.checkout_url != null) billing_vm.discard_checkout_url()
    }

    LaunchedEffect(billing_state.checkout_url, offer_state.is_open, offer_state.owns_checkout) {
        if (!offer_state.is_open || !offer_state.owns_checkout) return@LaunchedEffect
        val url = billing_state.checkout_url ?: return@LaunchedEffect
        org.astermail.android.billing.open_billing_tab(context, url)
        billing_vm.consume_checkout_url()
        offer_vm.close()
    }

    val reduce_motion = aster_reduce_motion()
    val appear = remember { Animatable(0f) }
    var mounted by remember { mutableStateOf(false) }
    LaunchedEffect(offer_state.is_open) {
        if (offer_state.is_open) {
            mounted = true
            appear.animateTo(1f, AsterSpring.spatial())
        } else if (mounted) {
            appear.animateTo(0f, tween(durationMillis = CLOSE_MS, easing = AsterEasing.emphasized_accelerate))
            mounted = false
            offer_success = false
            purchased_plan_code = ""
        }
    }

    if (!mounted && !offer_state.is_open) return

    LaunchedEffect(Unit) {
        if (billing_state.available_plans.isEmpty()) billing_vm.load_plans()
    }

    val play_special = play_target?.special
    val percent_off = play_special?.percent_off?.takeIf { it > 0 } ?: offer_state.effective_percent_off
    val months = play_special?.duration_months?.takeIf { it > 0 } ?: offer_state.effective_duration_months
    val monthly_cents = special_offer_list_cents(plan_code, SPECIAL_OFFER_INTERVAL, false, emptyList(), emptyList(), billing_state.available_plans)
    val yearly_cents = special_offer_list_cents(plan_code, SPECIAL_OFFER_YEARLY_INTERVAL, false, emptyList(), emptyList(), billing_state.available_plans)
    val card_price = offer_card_price_for(offer_state, plan_code, checkout_interval, list_cents)
    val is_discounted = card_price != null && route != OfferRoute.None
    val play_list_offer = if (play_install) {
        play_offer_for(billing_state.play_offers, billing_state.play_products, plan_code, checkout_interval)
    } else {
        null
    }
    val play_labels = special_offer_play_labels(play_offer, percent_off)
    val list_label = if (play_install) {
        play_list_offer?.formatted_price?.takeIf { it.isNotBlank() }
            ?: list_cents?.let { format_money(it, play_list_offer?.currency_code ?: SPECIAL_OFFER_CURRENCY) }.orEmpty()
    } else {
        list_cents?.let { format_money(it, SPECIAL_OFFER_CURRENCY) }.orEmpty()
    }
    val offer_label = when {
        !is_discounted -> list_label
        play_install -> play_labels?.discounted.orEmpty()
        else -> format_money(card_price!!.offer_cents, SPECIAL_OFFER_CURRENCY)
    }
    val plan_label = plan_display_name(billing_state.available_plans, plan_code)
        ?: plan_code.replaceFirstChar { it.uppercase() }
    val save_badge = stringResource(R.string.save_percent, percent_off)
    val term_prices = special_offer_term_prices(offer_state, plan_code, monthly_cents, yearly_cents, save_badge)
    val is_busy = offer_state.is_accepting || billing_state.is_acting || billing_state.play_purchase_request != null
    val checkout_error = billing_state.error?.takeIf { (offer_state.owns_checkout || play_cta_pressed) && it.isNotBlank() }
    val error_text = when {
        offer_state.offer_expired -> stringResource(R.string.special_offer_unavailable)
        offer_state.accept_failed -> stringResource(R.string.could_not_start_checkout)
        else -> checkout_error
    }
    val info_text = billing_state.info
        ?.takeIf { error_text == null && play_cta_pressed && !billing_state.is_acting && it.isNotBlank() }
    var held_error_text by remember { mutableStateOf(error_text) }
    var held_info_text by remember { mutableStateOf(info_text) }
    LaunchedEffect(error_text) { error_text?.let { held_error_text = it } }
    LaunchedEffect(info_text) { info_text?.let { held_info_text = it } }
    val price_alpha by animateFloatAsState(
        targetValue = if (prices_pending) 0f else 1f,
        animationSpec = tween(durationMillis = AsterMotionSpec.color_ms, easing = AsterEasing.standard),
        label = "offer_price_alpha",
    )
    val price_note_alpha by animateFloatAsState(
        targetValue = if (prices_pending || !is_discounted) 0f else 1f,
        animationSpec = tween(durationMillis = AsterMotionSpec.color_ms, easing = AsterEasing.standard),
        label = "offer_price_note_alpha",
    )

    val benefits = special_offer_benefit_rows(plan_code, billing_state.available_plans)
    val success_plan_code = purchased_plan_code.ifEmpty { plan_code }
    val success_plan_label = plan_display_name(billing_state.available_plans, success_plan_code)
        ?: success_plan_code.replaceFirstChar { it.uppercase() }
    val success_benefits = special_offer_benefit_rows(success_plan_code, billing_state.available_plans)

    val interactive = offer_state.is_open
    val close_offer = {
        if (offer_state.is_open) {
            billing_vm.cancel_play_special_offer()
            offer_vm.close()
        }
    }

    BackHandler(enabled = interactive, onBack = close_offer)

    val claim_offer: () -> Unit = {
        if (offer_state.offer_expired) {
            offer_vm.close()
        } else if (!is_discounted) {
            if (can_switch_to_yearly) interval = SPECIAL_OFFER_YEARLY_INTERVAL
        } else if (route is OfferRoute.Play) {
            billing_vm.clear_messages()
            play_cta_pressed = true
            purchased_plan_code = plan_code
            billing_vm.start_play_special_offer(route.product_id, route.base_plan_id, route.offer_id)
        } else {
            billing_vm.clear_messages()
            offer_vm.release_checkout()
            offer_vm.accept()
        }
    }

    val holiday_rows = if (is_holiday) {
        plan_codes.map { code ->
            holiday_row_for(
                code = code,
                interval = checkout_interval,
                offer_state = offer_state,
                billing_state = billing_state,
                play_install = play_install,
                percent_off = percent_off,
            )
        }
    } else {
        emptyList()
    }

    val colors = AsterMaterial.colors
    val lift_px = with(LocalDensity.current) { APPEAR_LIFT.toPx() }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                val lead = if (offer_state.is_open) SCRIM_LEAD else 1f
                drawRect(SCRIM_COLOR, alpha = (appear.value * lead).coerceIn(0f, 1f))
            }
            .pointerInput(Unit) { detectTapGestures { } }
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        val height_budget = maxHeight / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val compact = height_budget < COMPACT_HEIGHT
        val gap = if (compact) 10.dp else 14.dp
        Box(
            modifier = Modifier
                .widthIn(max = SPECIAL_OFFER_CARD_MAX_WIDTH)
                .fillMaxWidth()
                .graphicsLayer {
                    val scale = APPEAR_START_SCALE + (1f - APPEAR_START_SCALE) * appear.value
                    alpha = appear.value.coerceIn(0f, 1f)
                    scaleX = scale
                    scaleY = scale
                    translationY = (1f - appear.value) * lift_px
                    transformOrigin = TransformOrigin(0.5f, 0.6f)
                }
                .shadow(elevation = 28.dp, shape = SPECIAL_OFFER_CARD_SHAPE)
                .clip(SPECIAL_OFFER_CARD_SHAPE)
                .acrylic(colors, SPECIAL_OFFER_CARD_SHAPE, colors.bg_card),
        ) {
            AnimatedContent(
                targetState = offer_success,
                transitionSpec = { aster_fade_through(reduce_motion) },
                label = "special_offer_success",
            ) { show_success ->
                if (show_success) {
                    SpecialOfferSuccess(plan_label = success_plan_label, benefits = success_benefits, onDone = { offer_vm.close() })
                } else if (is_holiday) {
                    HolidayOfferContent(
                        ui = holiday_offer_ui(
                            plan_code = plan_code,
                            plan_name = plan_label,
                            percent_off = percent_off,
                            months = months,
                            interval = checkout_interval,
                            rows = holiday_rows,
                            includes = holiday_includes_for(
                                plan_code,
                                billing_state.available_plans.firstOrNull { it.code.equals(plan_code, ignoreCase = true) },
                            ),
                            ends_at = parse_offer_end(offer_state.ends_at),
                            expired = offer_state.offer_expired,
                            is_loading = is_busy || (play_install && !play_ready && !offer_state.offer_expired),
                            cta_enabled = offer_state.offer_expired || is_discounted,
                        ),
                        on_select_plan = { next -> if (!is_busy) selected_plan_code = next },
                        on_select_interval = { next -> if (!is_busy) interval = next },
                        on_claim = claim_offer,
                        on_dismiss = {
                            billing_vm.cancel_play_special_offer()
                            offer_vm.dismiss_forever()
                        },
                        interactive = interactive,
                        messages = {
                            SpecialOfferMessages(error_text, held_error_text, info_text, held_info_text)
                        },
                    )
                } else Column {
                    Column(modifier = Modifier.weight(1f, fill = false).vertical_scroll_with_indicator()) {
                        SpecialOfferHero(aspect_ratio = if (compact) HERO_ASPECT_RATIO_COMPACT else HERO_ASPECT_RATIO)

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = CARD_PADDING,
                                    top = 6.dp,
                                    end = CARD_PADDING,
                                    bottom = 8.dp,
                                ),
                        ) {
                            SpecialOfferBadge()

                            Spacer(Modifier.height(10.dp))

                            Text(
                                text = special_offer_headline(offer_state.visual_theme, percent_off, months).resolve(),
                                color = colors.text_primary,
                                fontSize = 22.sp,
                                lineHeight = 27.sp,
                                letterSpacing = (-0.3).sp,
                                fontWeight = FontWeight.SemiBold,
                            )

                            if (offer_state.visual_theme == special_offer_theme.black_friday) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = stringResource(R.string.special_offer_black_friday_body, percent_off, months),
                                    color = colors.text_secondary,
                                    fontSize = 14.sp,
                                    lineHeight = 19.sp,
                                )
                                parse_offer_end(offer_state.ends_at)?.let { ends ->
                                    Spacer(Modifier.height(6.dp))
                                    offer_countdown(ends_at = ends)
                                }
                            }

                            if (!offer_state.offer_expired) {
                                Spacer(Modifier.height(12.dp))

                                if (plan_codes.size > 1) {
                                    aster_segmented(
                                        value = plan_code,
                                        options = plan_codes.map { code ->
                                            switcher_option(
                                                code,
                                                plan_display_name(billing_state.available_plans, code)
                                                    ?: code.replaceFirstChar { it.uppercase() },
                                            )
                                        },
                                        on_change = { next -> if (!is_busy) selected_plan_code = next },
                                    )
                                    Spacer(Modifier.height(8.dp))
                                }

                                aster_segmented(
                                    value = checkout_interval,
                                    options = listOf(
                                        switcher_option(SPECIAL_OFFER_INTERVAL, stringResource(R.string.settings_billing_monthly)),
                                        switcher_option(SPECIAL_OFFER_YEARLY_INTERVAL, stringResource(R.string.settings_billing_yearly)),
                                    ),
                                    on_change = { next -> if (!is_busy) interval = next },
                                )

                                Spacer(Modifier.height(10.dp))
                            } else {
                                Spacer(Modifier.height(6.dp))
                            }

                            FlowRow(
                                modifier = Modifier.graphicsLayer { alpha = price_alpha },
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = offer_label,
                                    color = colors.text_primary,
                                    fontSize = 38.sp,
                                    lineHeight = 42.sp,
                                    letterSpacing = (-1).sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.alignByBaseline(),
                                )
                                Text(
                                    text = stringResource(
                                        if (is_yearly) R.string.special_offer_price_period_year else R.string.special_offer_price_period,
                                    ),
                                    color = colors.text_secondary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.alignByBaseline(),
                                )
                                if (is_discounted) {
                                    Text(
                                        text = list_label,
                                        color = colors.text_tertiary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        textDecoration = TextDecoration.LineThrough,
                                        modifier = Modifier.alignByBaseline(),
                                    )
                                }
                            }

                            if (!covered && !prices_pending) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = stringResource(R.string.special_offer_not_on_star_monthly),
                                    color = colors.text_secondary,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                )
                            }

                            Spacer(Modifier.height(gap + 4.dp))

                            SpecialOfferDivider()

                            Spacer(Modifier.height(gap + 4.dp))

                            SpecialOfferBenefits(benefits = benefits, show_details = !compact)

                            Spacer(Modifier.height(gap))

                            SpecialOfferWhy()
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = CARD_PADDING, top = gap, end = CARD_PADDING, bottom = 2.dp),
                    ) {
                        SpecialOfferMessages(error_text, held_error_text, info_text, held_info_text)

                        SpecialOfferDepthButton(
                            label = if (offer_state.offer_expired) {
                                stringResource(R.string.close)
                            } else if (!is_discounted) {
                                stringResource(R.string.special_offer_switch_to_yearly)
                            } else {
                                stringResource(R.string.special_offer_cta_claim, percent_off)
                            },
                            is_loading = is_busy || (play_install && !play_ready && !offer_state.offer_expired),
                            enabled = offer_state.offer_expired || is_discounted || can_switch_to_yearly,
                            onClick = claim_offer,
                        )

                        Spacer(Modifier.height(10.dp))

                        Text(
                            text = if (is_yearly) {
                                stringResource(R.string.special_offer_fine_print_year, offer_label, list_label)
                            } else {
                                pluralStringResource(
                                    R.plurals.special_offer_fine_print,
                                    months,
                                    offer_label,
                                    months,
                                    list_label,
                                )
                            },
                            color = colors.text_tertiary,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = price_note_alpha },
                        )

                        if (is_discounted && !is_yearly) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.special_offer_renews_at, list_label, months),
                                color = colors.text_tertiary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    Text(
                        text = stringResource(R.string.special_offer_dismiss),
                        color = colors.text_secondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = CARD_PADDING, end = CARD_PADDING, bottom = 8.dp)
                            .clip(CircleShape)
                            .clickable(enabled = interactive, role = Role.Button) {
                                billing_vm.cancel_play_special_offer()
                                offer_vm.dismiss_forever()
                            }
                            .padding(vertical = 10.dp),
                    )
                }
            }

            SpecialOfferCloseButton(
                enabled = interactive,
                onClick = close_offer,
                modifier = Modifier.align(Alignment.TopEnd),
                over_photo = is_holiday,
            )
        }
    }

    when (offer_state.step) {
        SpecialOfferStep.payment_method -> payment_review_dialog(
            title = stringResource(R.string.checkout_review_title),
            plan_name = plan_label,
            interval_label = billing_interval_per_label(context, checkout_interval),
            amount_text = offer_label,
            subtotal_text = null,
            save_text = null,
            is_best_value = false,
            features = emptyList(),
            is_busy = is_busy,
            offer = if (is_discounted) review_offer_price(original = list_label, discounted = offer_label, badge = save_badge) else null,
            on_dismiss = { offer_vm.show_step(SpecialOfferStep.offer) },
            on_confirm = { method ->
                if (method == payment_method_crypto) {
                    offer_vm.show_step(SpecialOfferStep.crypto_term)
                } else {
                    billing_vm.clear_messages()
                    offer_vm.begin_checkout()
                    billing_vm.start_checkout(plan_code, checkout_interval, SPECIAL_OFFER_CURRENCY, special_offer = true)
                }
            },
        )
        SpecialOfferStep.crypto_term -> crypto_term_dialog(
            on_dismiss = { offer_vm.show_step(SpecialOfferStep.payment_method) },
            on_confirm = { term ->
                billing_vm.clear_messages()
                offer_vm.begin_checkout()
                billing_vm.start_crypto_checkout(plan_code, term, special_offer = true)
            },
            offer_prices = term_prices,
            initial_term = if (is_yearly) 12 else 1,
            offer_percent = percent_off,
        )
        SpecialOfferStep.offer -> Unit
    }
}

@Composable
private fun SpecialOfferHero(aspect_ratio: Float) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspect_ratio),
    ) {
        Image(
            painter = painterResource(R.drawable.special_offer_hero),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to Color.Black,
                            HERO_FADE_START to Color.Black,
                            1f to Color.Transparent,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                },
        )
    }
}

@Composable
private fun SpecialOfferDivider() {
    val edge = AsterMaterial.colors.border_secondary
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(DIVIDER_THICKNESS)
            .clip(CircleShape)
            .background(
                Brush.horizontalGradient(
                    0f to edge.copy(alpha = 0f),
                    0.2f to edge,
                    0.8f to edge,
                    1f to edge.copy(alpha = 0f),
                ),
            ),
    )
}

@Composable
private fun SpecialOfferWhy() {
    val colors = AsterMaterial.colors
    var expanded by rememberSaveable { mutableStateOf(false) }
    val chevron by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(durationMillis = AsterMotionSpec.icon_ms, easing = AsterEasing.emphasized),
        label = "offer_why_chevron",
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .clickable(role = Role.Button) { expanded = !expanded }
                .padding(vertical = 6.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = TablerIcons.InfoCircle,
                contentDescription = null,
                tint = colors.text_tertiary,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.special_offer_why_label),
                color = colors.text_secondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.width(2.dp))
            Icon(
                imageVector = TablerIcons.ChevronDown,
                contentDescription = null,
                tint = colors.text_tertiary,
                modifier = Modifier
                    .size(14.dp)
                    .graphicsLayer { rotationZ = chevron },
            )
        }
        AsterExpandVisibility(
            visible = expanded,
        ) {
            Text(
                text = stringResource(R.string.special_offer_why_body),
                color = colors.text_secondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(start = 23.dp, top = 2.dp, bottom = 4.dp),
            )
        }
    }
}

@Composable
private fun SpecialOfferBadge() {
    AsterPlanTag(
        text = stringResource(R.string.special_offer_entry),
        font_size = 12.sp,
        horizontal_padding = 9.dp,
        vertical_padding = 3.dp,
    )
}

@Composable
private fun special_offer_benefit_rows(plan_code: String, plans: List<AvailablePlan>): List<Pair<String, String>> {
    val plan = plans.firstOrNull { it.code.equals(plan_code, ignoreCase = true) }
    return special_offer_benefits_for(plan_code, plan).map { benefit ->
        when (benefit) {
            special_offer_benefit.unlimited_aliases ->
                stringResource(R.string.special_offer_benefit_aliases_title) to stringResource(R.string.special_offer_benefit_aliases_body)
            is special_offer_benefit.aliases ->
                pluralStringResource(R.plurals.aliases_count_plural, benefit.count, benefit.count) to
                    stringResource(R.string.special_offer_benefit_aliases_body)
            is special_offer_benefit.storage ->
                stringResource(R.string.special_offer_benefit_storage_amount_title, benefit.label) to
                    stringResource(R.string.special_offer_benefit_storage_body)
            special_offer_benefit.unlimited_domains ->
                stringResource(R.string.unlimited_domains) to stringResource(R.string.special_offer_benefit_domains_body)
            is special_offer_benefit.domains ->
                stringResource(R.string.special_offer_benefit_domains_count_title, benefit.count) to
                    stringResource(R.string.special_offer_benefit_domains_body)
            special_offer_benefit.vanguard ->
                stringResource(R.string.special_offer_benefit_vanguard_title) to stringResource(R.string.special_offer_benefit_vanguard_body)
        }
    }
}

@Composable
private fun SpecialOfferBenefits(benefits: List<Pair<String, String>>, show_details: Boolean) {
    val colors = AsterMaterial.colors

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (show_details) 12.dp else 9.dp),
    ) {
        benefits.forEach { (title, body) ->
            Row(modifier = Modifier.fillMaxWidth()) {
                Icon(
                    imageVector = TablerIcons.CircleCheck,
                    contentDescription = null,
                    tint = colors.accent_blue,
                    modifier = Modifier.size(BENEFIT_CHECK_SIZE),
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = colors.text_primary,
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (show_details) {
                        Text(
                            text = body,
                            color = colors.text_secondary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpecialOfferSuccess(plan_label: String, benefits: List<Pair<String, String>>, onDone: () -> Unit) {
    val colors = AsterMaterial.colors
    val pop = remember { Animatable(0.8f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, AsterSpring.spatial()) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = CARD_PADDING, top = 36.dp, end = CARD_PADDING, bottom = CARD_PADDING),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = TablerIcons.CircleCheck,
            contentDescription = null,
            tint = colors.success,
            modifier = Modifier
                .size(48.dp)
                .graphicsLayer { scaleX = pop.value; scaleY = pop.value },
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.special_offer_success_title, plan_label),
            color = colors.text_primary,
            fontSize = 22.sp,
            lineHeight = 27.sp,
            letterSpacing = (-0.3).sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.special_offer_success_body),
            color = colors.text_secondary,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(22.dp))
        SpecialOfferDivider()
        Spacer(Modifier.height(18.dp))
        SpecialOfferBenefits(benefits = benefits, show_details = false)
        Spacer(Modifier.height(24.dp))
        SpecialOfferDepthButton(
            label = stringResource(R.string.done),
            is_loading = false,
            onClick = onDone,
        )
    }
}

@Composable
internal fun SpecialOfferCloseButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    over_photo: Boolean = false,
) {
    val colors = AsterMaterial.colors
    Box(
        modifier = modifier
            .padding(top = 6.dp, end = 6.dp)
            .size(CLOSE_TOUCH_TARGET)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val face = if (over_photo) {
            val fill = if (colors.is_dark) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.55f)
            val edge = if (colors.is_dark) Color.White.copy(alpha = 0.26f) else Color.Black.copy(alpha = 0.08f)
            Modifier
                .size(CLOSE_BUTTON_SIZE)
                .clip(CircleShape)
                .background(fill)
                .border(0.75.dp, edge, CircleShape)
        } else {
            Modifier
                .size(CLOSE_BUTTON_SIZE)
                .shadow(elevation = 4.dp, shape = CircleShape)
                .acrylic(colors, CircleShape, colors.bg_secondary)
        }
        Box(modifier = face, contentAlignment = Alignment.Center) {
            Icon(
                imageVector = TablerIcons.X,
                contentDescription = stringResource(R.string.close),
                tint = if (over_photo && colors.is_dark) Color.White else colors.text_primary,
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

@Composable
private fun SpecialOfferMessages(
    error_text: String?,
    held_error_text: String?,
    info_text: String?,
    held_info_text: String?,
) {
    val colors = AsterMaterial.colors
    Column {
        AsterExpandVisibility(visible = error_text != null) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ERROR_SHAPE)
                        .background(colors.danger.copy(alpha = 0.08f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = TablerIcons.AlertCircle,
                        contentDescription = null,
                        tint = colors.danger,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = error_text ?: held_error_text.orEmpty(),
                        color = colors.text_primary,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(12.dp))
            }
        }

        AsterExpandVisibility(visible = info_text != null) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(ERROR_SHAPE)
                        .background(colors.accent_blue.copy(alpha = 0.08f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = TablerIcons.InfoCircle,
                        contentDescription = null,
                        tint = colors.accent_blue,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = info_text ?: held_info_text.orEmpty(),
                        color = colors.text_primary,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
internal fun SpecialOfferDepthButton(
    label: String,
    is_loading: Boolean,
    enabled: Boolean = true,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit,
) {
    val accent = AsterMaterial.colors.accent_blue
    val ink = AsterMaterial.colors.on_accent
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !is_loading) 0.97f else 1f,
        animationSpec = tween(durationMillis = if (pressed) 90 else 160, easing = AsterEasing.standard),
        label = "offer_cta_scale",
    )
    val lip by animateDpAsState(
        targetValue = if (pressed && !is_loading) 1.dp else CTA_LIP,
        animationSpec = tween(durationMillis = if (pressed) 90 else 160, easing = AsterEasing.standard),
        label = "offer_cta_lip",
    )
    val shade = if (pressed) 0.08f else 0f
    val fill = Brush.verticalGradient(
        listOf(
            lerp(lerp(accent, Color.White, 0.14f), Color.Black, shade),
            lerp(accent, Color.Black, 0.08f + shade),
        ),
    )
    val base = lerp(accent, Color.Black, 0.38f)
    val highlight = lerp(accent, Color.White, 0.35f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .alpha(if (enabled) 1f else 0.5f)
            .clip(CTA_SHAPE)
            .background(base)
            .clickable(
                enabled = !is_loading && enabled,
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
    ) {
        Box(
            modifier = Modifier
                .graphicsLayer { translationY = (CTA_LIP - lip).toPx() }
                .padding(bottom = CTA_LIP)
                .fillMaxWidth()
                .heightIn(min = CTA_HEIGHT - CTA_LIP)
                .clip(CTA_SHAPE)
                .background(fill)
                .border(
                    1.dp,
                    Brush.verticalGradient(0f to highlight, 0.45f to accent, 1f to accent),
                    CTA_SHAPE,
                )
                .padding(horizontal = 20.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (is_loading) {
                org.astermail.android.design.components.aster_spinner(
                    modifier = Modifier.size(20.dp),
                    color = ink,
                    stroke_width = 2.dp,
                )
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = ink,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = label,
                    color = ink,
                    fontSize = 16.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    style = TextStyle(
                        shadow = Shadow(
                            color = base.copy(alpha = 0.6f),
                            offset = Offset(0f, 1.5f),
                            blurRadius = 1f,
                        ),
                    ),
                )
            }
        }
    }
}

internal fun holiday_row_for(
    code: String,
    interval: String,
    offer_state: SpecialOfferState,
    billing_state: BillingUiState,
    play_install: Boolean,
    percent_off: Int,
): holiday_plan_row {
    val name = plan_display_name(billing_state.available_plans, code) ?: code.replaceFirstChar { it.uppercase() }
    val list_cents = special_offer_list_cents(
        code,
        interval,
        play_install,
        billing_state.play_offers,
        billing_state.play_products,
        billing_state.available_plans,
    )
    val enabled = offer_state.covers(code, interval) &&
        (!play_install || offer_checkout_route(offer_state, billing_state, code, interval, true) != OfferRoute.None)
    if (!play_install) {
        val list_label = list_cents?.let { format_money(it, SPECIAL_OFFER_CURRENCY) }.orEmpty()
        val offer_label = if (enabled) {
            offer_card_price_for(offer_state, code, interval, list_cents)?.let { format_money(it.offer_cents, SPECIAL_OFFER_CURRENCY) }.orEmpty()
        } else {
            ""
        }
        return holiday_plan_row(code, name, list_label, offer_label, enabled, uncovered = !offer_state.covers(code, interval))
    }
    val list_offer = play_offer_for(billing_state.play_offers, billing_state.play_products, code, interval)
    val list_label = list_offer?.formatted_price?.takeIf { it.isNotBlank() }
        ?: list_cents?.let { format_money(it, list_offer?.currency_code ?: SPECIAL_OFFER_CURRENCY) }.orEmpty()
    val offer_label = if (enabled) {
        val target = play_special_target_for(
            offer_play_config(billing_state),
            billing_state.play_offers,
            billing_state.play_products,
            code,
            interval,
            offer_state.play_offer_ids,
        )
        special_offer_play_labels(target.offer, target.special?.percent_off?.takeIf { it > 0 } ?: percent_off)?.discounted.orEmpty()
    } else {
        ""
    }
    return holiday_plan_row(code, name, list_label, offer_label, enabled, uncovered = !offer_state.covers(code, interval))
}
