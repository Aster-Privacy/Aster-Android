// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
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

package org.astermail.android.ui.mail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import org.astermail.android.mail.MailViewModel
import org.astermail.android.ui.common.TopToastState
import org.astermail.android.ui.common.app_toast

@Composable
fun mail_toast_events(mail_vm: MailViewModel) {
    LaunchedEffect(mail_vm) {
        mail_vm.toast_events.collect { evt ->
            app_toast.show(
                TopToastState(
                    message = evt.message,
                    undo_label = evt.undo_label,
                    on_undo = evt.on_undo,
                    duration_ms = evt.duration_ms,
                    on_timeout = evt.on_timeout,
                    key = evt.id,
                ),
            )
        }
    }
}
