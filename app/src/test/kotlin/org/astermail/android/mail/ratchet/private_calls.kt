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

package org.astermail.android.mail.ratchet

import java.lang.reflect.InvocationTargetException
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

internal suspend fun call_private_suspend(target: Any, name: String, vararg args: Any?): Any? {
    val method = target.javaClass.declaredMethods.single {
        it.name == name && it.parameterTypes.lastOrNull() == Continuation::class.java
    }
    method.isAccessible = true
    return try {
        suspendCoroutineUninterceptedOrReturn<Any?> { continuation -> method.invoke(target, *args, continuation) }
    } catch (failure: InvocationTargetException) {
        throw failure.targetException
    }
}
