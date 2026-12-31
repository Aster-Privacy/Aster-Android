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

package org.astermail.android.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OnboardingRecognitionTest {
    @Test
    fun matches_providers_and_fixes_typos() {
        assertEquals(mail_provider.gmail, recognize_provider(" Lucas@GMial.com "))
        assertEquals(mail_provider.outlook, recognize_provider("a@hotmail.co.uk"))
        assertEquals(mail_provider.other, recognize_provider("a@example.org"))
        assertNull(recognize_provider("a@gmail"))
    }

    @Test
    fun alias_candidates_come_from_the_name() {
        assertEquals(
            listOf("lucas.shop", "lucas.news", "lucas.signup"),
            alias_candidates("Lucas Findley").map { it.first() },
        )
        assertEquals(
            listOf("lucas.shop", "lucasf.shop", "lucas.findley.shop"),
            alias_candidates("Lucas Findley").first(),
        )
        assertEquals(listOf("lucas.shop", "my.lucas.shop"), alias_candidates("Lucas").first())
    }
}
