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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.TablerIcons
import compose.icons.tablericons.AlertTriangle
import compose.icons.tablericons.CreditCard
import org.astermail.android.R
import org.astermail.android.api.billing.YearlySwitchOffer
import org.astermail.android.billing.card_decline_notice_res
import org.astermail.android.billing.format_money
import org.astermail.android.billing.yearly_per_month_cents
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterCard

@Composable
internal fun card_decline_notice(reason: String?) {
    org.astermail.android.ui.common.billing_alert(
        icon = TablerIcons.AlertTriangle,
        accent = AsterMaterial.colors.danger,
        title = stringResource(R.string.card_declined_title),
        body = stringResource(card_decline_notice_res(reason)),
        action_label = null,
        on_action = null,
    )
}

@Composable
internal fun yearly_switch_card(
    offer: YearlySwitchOffer,
    currency: String?,
    enabled: Boolean,
    on_switch: () -> Unit,
) {
    val colors = AsterMaterial.colors
    AsterCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(AsterSpacing.md)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = TablerIcons.CreditCard,
                    contentDescription = null,
                    tint = colors.accent_blue,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(
                        R.string.yearly_switch_title,
                        format_money(offer.saving_cents.toLong(), currency),
                    ),
                    color = colors.text_primary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 20.sp,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(
                    R.string.yearly_switch_body,
                    format_money(offer.monthly_price_cents.toLong(), currency),
                    format_money(yearly_per_month_cents(offer.yearly_price_cents).toLong(), currency),
                ),
                color = colors.text_secondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
            Spacer(Modifier.height(AsterSpacing.sm))
            AsterButton(
                label = stringResource(R.string.yearly_switch_action),
                onClick = on_switch,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
