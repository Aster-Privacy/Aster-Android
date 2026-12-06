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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.TablerIcons
import compose.icons.tablericons.Gift
import java.time.Instant
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import org.astermail.android.R
import org.astermail.android.api.billing.AvailablePlan
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.SquircleShape
import org.astermail.android.design.aster_reduce_motion
import org.astermail.android.design.field_surface_color
import org.astermail.android.ui.common.vertical_scroll_with_indicator
import org.astermail.android.ui.settings.detail.aster_segmented
import org.astermail.android.ui.settings.detail.switcher_option

internal const val HOLIDAY_MONTHLY = "month"
internal const val HOLIDAY_YEARLY = "year"

private const val HOLIDAY_PHOTO_RATIO = 1.9f
private const val HOLIDAY_LOCKUP_MAX_FONT_SCALE = 1.15f
private const val SNOW_LOOP_SECONDS = 16f
private const val SNOW_STILL_SECONDS = 5.2f
private const val SNOW_FLAKES = 64
private const val SNOW_TEXT_EDGE = 0.4f
private val HOLIDAY_PADDING = 20.dp
private val LIST_SHAPE = SquircleShape(18.dp)
private val ROW_MIN_HEIGHT = 56.dp
private val RADIO_SIZE = 22.dp
private val RADIO_GAP = 14.dp
private val ROW_PADDING = 16.dp

internal data class holiday_plan_row(
    val code: String,
    val name: String,
    val list_label: String,
    val offer_label: String,
    val enabled: Boolean,
    val uncovered: Boolean = false,
)

internal data class holiday_include(val value: String, val label: String)

internal data class holiday_offer_ui(
    val plan_code: String,
    val plan_name: String,
    val percent_off: Int,
    val months: Int,
    val interval: String,
    val rows: List<holiday_plan_row>,
    val includes: List<holiday_include>,
    val ends_at: Instant?,
    val expired: Boolean = false,
    val is_loading: Boolean = false,
    val cta_enabled: Boolean = true,
) {
    val selected_row: holiday_plan_row? get() = rows.firstOrNull { it.code == plan_code }
}

internal fun holiday_default_plan(
    plan_codes: List<String>,
    selected: String?,
    covers: (String) -> Boolean,
): String? {
    if (selected != null && selected in plan_codes && covers(selected)) return selected
    return plan_codes.firstOrNull { it == "nova" && covers(it) }
        ?: plan_codes.firstOrNull(covers)
        ?: selected?.takeIf { it in plan_codes }
        ?: plan_codes.firstOrNull()
}

internal fun bold_part(full: String, part: String, bold: SpanStyle): AnnotatedString = buildAnnotatedString {
    val at = if (part.isEmpty()) -1 else full.indexOf(part)
    if (at < 0) {
        append(full)
        return@buildAnnotatedString
    }
    append(full.substring(0, at))
    withStyle(bold) { append(part) }
    append(full.substring(at + part.length))
}

@Composable
internal fun holiday_includes_for(plan_code: String, plan: AvailablePlan?): List<holiday_include> {
    val benefits = special_offer_benefits_for(plan_code, plan)
    val unlimited = stringResource(R.string.usage_unlimited)
    val storage = benefits.filterIsInstance<special_offer_benefit.storage>().firstOrNull()?.let {
        holiday_include(it.label, stringResource(R.string.special_offer_include_storage))
    }
    val aliases = benefits.firstNotNullOfOrNull {
        when (it) {
            special_offer_benefit.unlimited_aliases -> unlimited
            is special_offer_benefit.aliases -> it.count.toString()
            else -> null
        }
    }?.let { holiday_include(it, stringResource(R.string.special_offer_include_aliases)) }
    val domains = benefits.firstNotNullOfOrNull {
        when (it) {
            special_offer_benefit.unlimited_domains -> unlimited
            is special_offer_benefit.domains -> it.count.toString()
            else -> null
        }
    }?.let { holiday_include(it, stringResource(R.string.special_offer_include_domains)) }
    return listOfNotNull(storage, aliases, domains)
}

@Composable
internal fun holiday_per_period(price: String, interval: String): String = stringResource(
    if (interval == HOLIDAY_YEARLY) R.string.special_offer_price_per_year else R.string.special_offer_price_per_month,
    price,
)

@Composable
internal fun HolidayOfferContent(
    ui: holiday_offer_ui,
    on_select_plan: (String) -> Unit,
    on_select_interval: (String) -> Unit,
    on_claim: () -> Unit,
    on_dismiss: () -> Unit,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    scroll_state: ScrollState = rememberScrollState(),
    messages: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = AsterMaterial.colors
    Column(modifier = modifier) {
        Column(modifier = Modifier.weight(1f, fill = false).vertical_scroll_with_indicator(scroll_state)) {
            HolidayHeader(plan_name = ui.plan_name, percent_off = ui.percent_off, months = ui.months)
            Spacer(Modifier.height(6.dp))
            Column(modifier = Modifier.fillMaxWidth().padding(start = HOLIDAY_PADDING, end = HOLIDAY_PADDING, bottom = 8.dp)) {
                Text(
                    text = stringResource(R.string.special_offer_holiday_title, ui.percent_off, ui.months),
                    color = colors.text_primary,
                    fontSize = 20.sp,
                    lineHeight = 26.sp,
                    letterSpacing = (-0.2).sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.special_offer_holiday_body, ui.percent_off, ui.months),
                    color = colors.text_secondary,
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                )
                ui.ends_at?.let { ends ->
                    Spacer(Modifier.height(8.dp))
                    offer_countdown(ends_at = ends)
                }
                if (!ui.expired) {
                    Spacer(Modifier.height(18.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.choose_your_plan),
                            color = colors.text_secondary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        aster_segmented(
                            value = ui.interval,
                            options = listOf(
                                switcher_option(HOLIDAY_MONTHLY, stringResource(R.string.settings_billing_monthly)),
                                switcher_option(HOLIDAY_YEARLY, stringResource(R.string.settings_billing_yearly)),
                            ),
                            on_change = { if (interactive) on_select_interval(it) },
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    HolidayPlanList(
                        rows = ui.rows,
                        selected = ui.plan_code,
                        interval = ui.interval,
                        on_select = { if (interactive) on_select_plan(it) },
                    )
                }
                if (ui.includes.isNotEmpty()) {
                    Spacer(Modifier.height(18.dp))
                    Text(
                        text = stringResource(R.string.special_offer_plan_includes, ui.plan_name),
                        color = colors.text_secondary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(10.dp))
                    HolidayIncludes(ui.includes)
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = HOLIDAY_PADDING, top = 12.dp, end = HOLIDAY_PADDING, bottom = 2.dp),
        ) {
            messages()
            val selected = ui.selected_row
            SpecialOfferDepthButton(
                label = if (ui.expired) {
                    stringResource(R.string.close)
                } else {
                    stringResource(R.string.special_offer_cta_claim, ui.percent_off)
                },
                is_loading = ui.is_loading,
                enabled = ui.cta_enabled,
                icon = if (ui.expired) null else TablerIcons.Gift,
                onClick = on_claim,
            )
            if (!ui.expired && selected != null && selected.enabled && selected.offer_label.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                val offer_part = holiday_per_period(selected.offer_label, ui.interval)
                val list_part = holiday_per_period(selected.list_label, ui.interval)
                Text(
                    text = bold_part(
                        stringResource(R.string.special_offer_holiday_price_line, offer_part, ui.months, list_part),
                        offer_part,
                        SpanStyle(color = colors.text_primary, fontWeight = FontWeight.SemiBold),
                    ),
                    color = colors.text_secondary,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Text(
            text = stringResource(R.string.special_offer_dismiss),
            color = colors.text_secondary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = HOLIDAY_PADDING, end = HOLIDAY_PADDING, bottom = 8.dp)
                .clip(CircleShape)
                .clickable(enabled = interactive, role = Role.Button, onClick = on_dismiss)
                .padding(vertical = 12.dp),
        )
    }
}

@Composable
private fun HolidayHeader(plan_name: String, percent_off: Int, months: Int) {
    val colors = AsterMaterial.colors
    val dark = colors.is_dark
    val surface = colors.bg_card.copy(alpha = 1f)
    val ink = if (dark) Color.White else colors.accent_blue
    Box(modifier = Modifier.fillMaxWidth().aspectRatio(HOLIDAY_PHOTO_RATIO)) {
        Image(
            painter = painterResource(if (dark) R.drawable.special_offer_holiday_dark else R.drawable.special_offer_holiday_light),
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
                            0.6f to Color.Black,
                            0.7f to Color.Black.copy(alpha = 0.92f),
                            0.79f to Color.Black.copy(alpha = 0.74f),
                            0.87f to Color.Black.copy(alpha = 0.48f),
                            0.94f to Color.Black.copy(alpha = 0.2f),
                            1f to Color.Transparent,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                },
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0f to surface.copy(alpha = if (dark) 0.36f else 0.62f),
                        0.3f to surface.copy(alpha = if (dark) 0.2f else 0.42f),
                        0.5f to surface.copy(alpha = 0f),
                    ),
                ),
        )
        HolidaySnow(modifier = Modifier.fillMaxSize())
        val density = LocalDensity.current
        val lockup_description = stringResource(R.string.app_name) + " " + plan_name + ". " +
            stringResource(R.string.special_offer_holiday_title, percent_off, months)
        CompositionLocalProvider(
            LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(HOLIDAY_LOCKUP_MAX_FONT_SCALE)),
        ) {
            Column(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = HOLIDAY_PADDING, top = 8.dp, end = 96.dp)
                    .clearAndSetSemantics { contentDescription = lockup_description },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(if (dark) R.drawable.special_offer_wordmark_white else R.drawable.aster_wordmark),
                        contentDescription = stringResource(R.string.app_name),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.height(21.dp),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = plan_name,
                        color = if (dark) Color.White else colors.text_primary,
                        fontSize = 22.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row {
                    Text(
                        text = percent_off.toString(),
                        color = ink,
                        fontSize = 72.sp,
                        lineHeight = 72.sp,
                        letterSpacing = (-1.5).sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier.alignBy(LastBaseline),
                    )
                    Spacer(Modifier.width(6.dp))
                    val off_label = stringResource(R.string.special_offer_holiday_off)
                    Column(modifier = Modifier.alignBy(LastBaseline)) {
                        HolidayLockupText("%", ink, 34.sp, FontWeight.Medium)
                        HolidayLockupText(off_label, ink, if (off_label.length > 7) 16.sp else 24.sp, FontWeight.Medium)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.special_offer_holiday_first_months, months),
                    color = if (dark) Color.White else colors.text_primary,
                    fontSize = 15.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun HolidayLockupText(text: String, color: Color, size: TextUnit, weight: FontWeight) {
    Text(
        text = text,
        color = color,
        fontSize = size,
        lineHeight = size,
        fontWeight = weight,
        maxLines = 1,
    )
}

private class snow_flake(val x: Float, val phase: Float, val radius: Float, val speed: Float, val sway: Float, val alpha: Float, val soft: Boolean)

private val SNOW: List<snow_flake> = Random(2026).let { random ->
    List(SNOW_FLAKES) {
        val soft = random.nextFloat() < 0.16f
        snow_flake(
            x = random.nextFloat(),
            phase = random.nextFloat(),
            radius = if (soft) 1.4f + random.nextFloat() * 1.0f else 0.35f + random.nextFloat() * random.nextFloat() * 0.95f,
            speed = 1f + random.nextInt(2).toFloat(),
            sway = 4f + random.nextFloat() * 10f,
            alpha = if (soft) 0.1f + random.nextFloat() * 0.1f else 0.22f + random.nextFloat() * 0.4f,
            soft = soft,
        )
    }
}

private fun snow_text_mask(x_fraction: Float): Float = when {
    x_fraction < SNOW_TEXT_EDGE -> 0.3f
    x_fraction < SNOW_TEXT_EDGE + 0.12f -> 0.3f + (x_fraction - SNOW_TEXT_EDGE) / 0.12f * 0.7f
    else -> 1f
}

@Composable
private fun HolidaySnow(modifier: Modifier) {
    val reduce_motion = aster_reduce_motion()
    var seconds by remember { mutableFloatStateOf(SNOW_STILL_SECONDS) }
    LaunchedEffect(reduce_motion) {
        if (reduce_motion) {
            seconds = SNOW_STILL_SECONDS
            return@LaunchedEffect
        }
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                seconds = (SNOW_STILL_SECONDS + (now - start) / 1_000_000_000f) % SNOW_LOOP_SECONDS
            }
        }
    }
    Canvas(modifier = modifier) {
        val t = seconds / SNOW_LOOP_SECONDS
        SNOW.forEach { flake ->
            val progress = (flake.phase + t * flake.speed) % 1f
            val y = -4f + progress * (size.height + 8f)
            val x = flake.x * size.width + sin((progress * 2f + flake.phase) * PI.toFloat() * 2f) * flake.sway.dp.toPx()
            val fade = (1f - progress).coerceIn(0f, 1f).let { if (it < 0.25f) it / 0.25f else 1f }
            val mask = snow_text_mask(x / size.width)
            val over_text = mask < 1f
            if (flake.soft && over_text) return@forEach
            val radius = (if (over_text) flake.radius.coerceAtMost(0.7f) else flake.radius).dp.toPx()
            val alpha = flake.alpha * fade * mask
            val center = Offset(x, y)
            if (flake.soft) {
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to Color.White.copy(alpha = alpha),
                        0.55f to Color.White.copy(alpha = alpha * 0.5f),
                        1f to Color.White.copy(alpha = 0f),
                        center = center,
                        radius = radius,
                    ),
                    radius = radius,
                    center = center,
                )
            } else {
                drawCircle(color = Color.White.copy(alpha = alpha * 0.35f), radius = radius * 1.8f, center = center)
                drawCircle(color = Color.White.copy(alpha = alpha), radius = radius, center = center)
            }
        }
    }
}

@Composable
private fun HolidayPlanList(
    rows: List<holiday_plan_row>,
    selected: String,
    interval: String,
    on_select: (String) -> Unit,
) {
    val colors = AsterMaterial.colors
    val highlight = colors.accent_blue.copy(alpha = if (colors.is_dark) 0.12f else 0.08f)
    val divider = colors.text_primary.copy(alpha = if (colors.is_dark) 0.1f else 0.08f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(LIST_SHAPE)
            .background(field_surface_color(colors)),
    ) {
        rows.forEachIndexed { index, row ->
            val is_selected = row.code == selected && row.enabled
            val next_selected = rows.getOrNull(index + 1)?.let { it.code == selected && it.enabled } == true
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (is_selected) highlight else Color.Transparent)
                    .selectable(
                        selected = is_selected,
                        enabled = row.enabled,
                        role = Role.RadioButton,
                        onClick = { on_select(row.code) },
                    ),
            ) {
                HolidayPlanRow(row = row, selected = is_selected, interval = interval)
                if (index < rows.lastIndex && !is_selected && !next_selected) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = ROW_PADDING + RADIO_SIZE + RADIO_GAP)
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(divider),
                    )
                }
            }
        }
    }
}

@Composable
private fun HolidayPlanRow(row: holiday_plan_row, selected: Boolean, interval: String) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = ROW_MIN_HEIGHT)
            .alpha(if (row.enabled) 1f else 0.5f)
            .padding(horizontal = ROW_PADDING, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HolidayRadio(selected = selected, size = RADIO_SIZE)
        Spacer(Modifier.width(RADIO_GAP))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = row.name,
                color = colors.text_primary,
                fontSize = 16.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!row.enabled && row.uncovered && interval == HOLIDAY_MONTHLY) {
                Text(
                    text = stringResource(R.string.special_offer_not_on_monthly),
                    color = colors.text_secondary,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        if (row.enabled && row.offer_label.isNotBlank() && row.list_label.isNotBlank() && row.offer_label != row.list_label) {
            Text(
                text = row.list_label,
                color = colors.text_tertiary,
                fontSize = 13.sp,
                textDecoration = TextDecoration.LineThrough,
                maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
        }
        val price = if (row.enabled) row.offer_label.ifBlank { row.list_label } else row.list_label
        if (price.isNotBlank()) {
            val full = holiday_per_period(price, interval)
            Text(
                text = bold_part(full, price, SpanStyle(color = colors.text_primary, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)),
                color = colors.text_secondary,
                fontSize = 13.sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun HolidayRadio(selected: Boolean, size: Dp) {
    val colors = AsterMaterial.colors
    Box(
        modifier = Modifier
            .size(size)
            .border(
                width = if (selected) 2.dp else 1.5.dp,
                color = if (selected) colors.accent_blue else colors.text_tertiary.copy(alpha = 0.6f),
                shape = CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(Modifier.size(size / 2).clip(CircleShape).background(colors.accent_blue))
        }
    }
}

@Composable
private fun HolidayIncludes(includes: List<holiday_include>) {
    val colors = AsterMaterial.colors
    val divider = colors.text_primary.copy(alpha = if (colors.is_dark) 0.12f else 0.1f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(LIST_SHAPE)
            .background(field_surface_color(colors))
            .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        includes.forEachIndexed { index, item ->
            if (index > 0) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .padding(vertical = 2.dp)
                        .background(divider),
                )
            }
            Column(
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = item.value,
                    color = colors.text_primary,
                    fontSize = 16.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = item.label,
                    color = colors.text_secondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
