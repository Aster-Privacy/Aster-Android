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

import org.astermail.android.storage.search.FolderRowEntity

val legacy_placeholder_subjects: List<String> = listOf(
    "Encrypted message",
    "رسالة مشفرة",
    "Verschlüsselte Nachricht",
    "Mensaje cifrado",
    "Message chiffré",
    "एन्क्रिप्टेड संदेश",
    "Messaggio crittografato",
    "暗号化されたメッセージ",
    "암호화된 메시지",
    "Versleuteld bericht",
    "Wiadomość zaszyfrowana",
    "Mensagem criptografada",
    "Mensagem encriptada",
    "Зашифрованное сообщение",
    "Şifreli mesaj",
    "加密邮件",
)

fun is_legacy_placeholder_row(row: FolderRowEntity): Boolean =
    row.sender_email.isBlank() && row.sender_name.isBlank() && row.subject in legacy_placeholder_subjects
