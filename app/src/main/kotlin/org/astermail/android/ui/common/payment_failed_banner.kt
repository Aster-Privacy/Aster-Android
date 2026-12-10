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

package org.astermail.android.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.TablerIcons
import compose.icons.tablericons.AlertTriangle
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterSecondaryButton
import org.astermail.android.design.tonal_surface_color

@Composable
fun payment_failed_banner(
    plan_name: String,
    due_date: String,
    is_loading: Boolean,
    on_update_card: (() -> Unit)?,
    modifier: Modifier = Modifier,
    days_left: Int? = null,
    on_pay_now: (() -> Unit)? = null,
) {
    val colors = AsterMaterial.colors
    val message = if (on_pay_now != null) {
        stringResource(R.string.payment_failed_banner_pay_now, plan_name)
    } else if (days_left != null && due_date.isNotBlank()) {
        stringResource(R.string.payment_failed_banner_message, due_date, plan_name)
    } else {
        stringResource(R.string.payment_failed_banner_overdue, plan_name)
    }
    val days_text = when {
        days_left == null -> null
        days_left == 1 -> stringResource(R.string.payment_failed_one_day_left)
        else -> pluralStringResource(R.plurals.payment_failed_days_left, days_left, days_left)
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(AsterShapes.island)
            .background(tonal_surface_color(colors, colors.danger))
            .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = TablerIcons.AlertTriangle,
                contentDescription = null,
                tint = colors.danger,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                color = colors.text_primary,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                modifier = Modifier.weight(1f),
            )
        }
        if (days_text != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = days_text,
                color = colors.danger,
                fontSize = 12.sp,
                modifier = Modifier.padding(start = 28.dp),
            )
        }
        if (on_pay_now != null) {
            Spacer(Modifier.height(AsterSpacing.xs))
            AsterButton(
                label = stringResource(R.string.billing_pay_now),
                onClick = on_pay_now,
            )
        }
        if (on_update_card != null) {
            Spacer(Modifier.height(AsterSpacing.xs))
            AsterSecondaryButton(
                label = when {
                    is_loading -> stringResource(R.string.loading)
                    on_pay_now != null -> stringResource(R.string.billing_update_payment_method)
                    else -> stringResource(R.string.payment_failed_update_card)
                },
                onClick = on_update_card,
                enabled = !is_loading,
            )
        }
    }
}

@Composable
fun remember_pay_now_opener(on_return: () -> Unit): (String) -> Unit {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycle_owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val latest_on_return = androidx.compose.runtime.rememberUpdatedState(on_return)
    val awaiting = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(lifecycle_owner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && awaiting.value) {
                awaiting.value = false
                latest_on_return.value()
            }
        }
        lifecycle_owner.lifecycle.addObserver(observer)
        onDispose { lifecycle_owner.lifecycle.removeObserver(observer) }
    }
    return androidx.compose.runtime.remember(context) {
        { url: String ->
            if (org.astermail.android.billing.open_billing_tab(context, url)) awaiting.value = true
        }
    }
}
