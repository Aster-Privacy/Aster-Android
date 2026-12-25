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

package org.astermail.android.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import compose.icons.TablerIcons
import compose.icons.tablericons.Key
import compose.icons.tablericons.Lock
import compose.icons.tablericons.MailOpened
import compose.icons.tablericons.Star
import org.astermail.android.R
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.acrylic
import org.astermail.android.design.aster_collapse_out
import org.astermail.android.design.aster_expand_in
import org.astermail.android.design.aster_reduce_motion
import org.astermail.android.design.components.AsterActionRow
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.aster_menu_border_color
import org.astermail.android.design.components.aster_menu_surface_color
import org.astermail.android.design.components.AsterSecondaryButton
import org.astermail.android.ui.common.page_surface

const val first_run_recovery_delay_ms = 24L * 60L * 60L * 1000L
const val first_run_plan_delay_ms = 72L * 60L * 60L * 1000L
const val first_run_recovery_snooze_ms = 3L * 24L * 60L * 60L * 1000L
const val phrase_prompt_snooze_ms = 7L * 24L * 60L * 60L * 1000L
const val codes_refresh_snooze_ms = 7L * 24L * 60L * 60L * 1000L

fun should_show_codes_refresh(
    outdated: Boolean,
    setup_pending: Boolean,
    dismissed: Boolean,
    now_ms: Long,
    snooze_until_ms: Long,
): Boolean = outdated && !setup_pending && !dismissed && now_ms >= snooze_until_ms

@Composable
fun FirstRunSetupSheet(
    email: String,
    on_import: () -> Unit,
    on_dismiss: () -> Unit,
) {
    val colors = AsterMaterial.colors

    BackHandler { on_dismiss() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .page_surface(colors)
            .systemBarsPadding()
            .padding(horizontal = AsterSpacing.xl),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = AsterSpacing.xl),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = TablerIcons.MailOpened,
                contentDescription = null,
                tint = colors.accent_blue,
                modifier = Modifier.size(40.dp),
            )

            Spacer(Modifier.height(AsterSpacing.xl))

            Text(
                text = stringResource(R.string.first_run_title),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.text_primary,
                textAlign = TextAlign.Center,
            )

            if (email.isNotBlank()) {
                Spacer(Modifier.height(AsterSpacing.xs))
                Text(
                    text = email,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.accent_blue,
                    textAlign = TextAlign.Center,
                )
            }

            Spacer(Modifier.height(AsterSpacing.md))

            Text(
                text = stringResource(R.string.first_run_subtitle),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.text_secondary,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(AsterSpacing.xxl))

            AsterButton(
                label = stringResource(R.string.first_run_import),
                onClick = on_import,
            )

            Spacer(Modifier.height(AsterSpacing.md))

            AsterSecondaryButton(
                label = stringResource(R.string.first_run_skip),
                onClick = on_dismiss,
            )

            Spacer(Modifier.height(AsterSpacing.xl))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = TablerIcons.Lock,
                    contentDescription = null,
                    tint = colors.text_muted,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(AsterSpacing.xs))
                Text(
                    text = stringResource(R.string.first_run_privacy_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.text_muted,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private val prompt_card_elevation = 3.dp

@Composable
fun FirstRunPromptCard(
    visible: Boolean,
    title: String,
    body: String,
    action_label: String,
    dismiss_label: String?,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    on_action: () -> Unit,
    on_dismiss: () -> Unit,
    modifier: Modifier = Modifier,
    secondary_dismiss_label: String? = null,
    on_secondary_dismiss: () -> Unit = {},
) {
    val colors = AsterMaterial.colors
    val reduce_motion = aster_reduce_motion()

    AnimatedVisibility(
        visible = visible,
        enter = aster_expand_in(reduce_motion),
        exit = aster_collapse_out(reduce_motion),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(prompt_card_elevation, AsterShapes.island, clip = false)
                .clip(AsterShapes.island)
                .acrylic(colors, AsterShapes.island, aster_menu_surface_color())
                .border(1.dp, aster_menu_border_color(), AsterShapes.island),
        ) {
            Column(modifier = Modifier.padding(AsterSpacing.lg)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = colors.accent_blue,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(AsterSpacing.sm))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.text_primary,
                    )
                }

                Spacer(Modifier.height(AsterSpacing.sm))

                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.text_secondary,
                )

                Spacer(Modifier.height(AsterSpacing.md))

                AsterActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    spacing = AsterSpacing.xs,
                ) {
                    if (secondary_dismiss_label != null) {
                        TextButton(onClick = on_secondary_dismiss) {
                            Text(
                                text = secondary_dismiss_label,
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.text_secondary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (dismiss_label != null) {
                        TextButton(onClick = on_dismiss) {
                            Text(
                                text = dismiss_label,
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.text_secondary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    TextButton(onClick = on_action) {
                        Text(
                            text = action_label,
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.accent_blue,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun RecoveryReminderCard(
    visible: Boolean,
    on_add_recovery: () -> Unit,
    on_later: () -> Unit,
    on_dont_show_again: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FirstRunPromptCard(
        visible = visible,
        title = stringResource(R.string.recovery_reminder_title),
        body = stringResource(R.string.recovery_reminder_body),
        action_label = stringResource(R.string.recovery_reminder_action),
        dismiss_label = stringResource(R.string.recovery_reminder_later),
        icon = TablerIcons.Lock,
        on_action = on_add_recovery,
        on_dismiss = on_later,
        modifier = modifier,
        secondary_dismiss_label = stringResource(R.string.recovery_reminder_dont_show_again),
        on_secondary_dismiss = on_dont_show_again,
    )
}

@Composable
fun RecoveryCodesReminderCard(
    visible: Boolean,
    on_get_codes: () -> Unit,
    on_later: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FirstRunPromptCard(
        visible = visible,
        title = stringResource(R.string.recovery_codes_reminder_title),
        body = stringResource(R.string.recovery_codes_reminder_body),
        action_label = stringResource(R.string.recovery_codes_reminder_action),
        dismiss_label = stringResource(R.string.recovery_reminder_later),
        icon = TablerIcons.Key,
        on_action = on_get_codes,
        on_dismiss = on_later,
        modifier = modifier,
    )
}

@Composable
fun RecoveryCodesRefreshCard(
    visible: Boolean,
    on_get_codes: () -> Unit,
    on_later: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FirstRunPromptCard(
        visible = visible,
        title = stringResource(R.string.recovery_codes_refresh_title),
        body = stringResource(R.string.recovery_codes_refresh_body),
        action_label = stringResource(R.string.recovery_codes_refresh_action),
        dismiss_label = stringResource(R.string.recovery_reminder_later),
        icon = TablerIcons.Key,
        on_action = on_get_codes,
        on_dismiss = on_later,
        modifier = modifier,
    )
}

@Composable
fun PhraseMigrationCard(
    visible: Boolean,
    on_get_codes: () -> Unit,
    on_later: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FirstRunPromptCard(
        visible = visible,
        title = stringResource(R.string.recovery_phrase_migrate_title),
        body = stringResource(R.string.recovery_phrase_migrate_body),
        action_label = stringResource(R.string.recovery_phrase_migrate_action),
        dismiss_label = stringResource(R.string.plan_prompt_dismiss),
        icon = TablerIcons.Key,
        on_action = on_get_codes,
        on_dismiss = on_later,
        modifier = modifier,
    )
}

@Composable
fun PlanPromptCard(
    visible: Boolean,
    on_see_plans: () -> Unit,
    on_dismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FirstRunPromptCard(
        visible = visible,
        title = stringResource(R.string.plan_prompt_title),
        body = stringResource(R.string.plan_prompt_body),
        action_label = stringResource(R.string.plan_prompt_action),
        dismiss_label = stringResource(R.string.plan_prompt_dismiss),
        icon = TablerIcons.Star,
        on_action = on_see_plans,
        on_dismiss = on_dismiss,
        modifier = modifier,
    )
}
