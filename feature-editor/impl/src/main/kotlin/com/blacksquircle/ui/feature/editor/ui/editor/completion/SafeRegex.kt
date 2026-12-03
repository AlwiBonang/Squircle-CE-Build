/*
 * Copyright Squircle CE contributors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.blacksquircle.ui.feature.editor.ui.editor.completion

/** Receives the pattern and the error when a regex can't be compiled (wired to the logger on Android). */
@Volatile
internal var regexErrorSink: (pattern: String, error: Throwable) -> Unit = { _, _ -> }

private val NEVER_MATCHES = Regex("\\b\\B")

/**
 * Compiles [pattern], and never throws.
 *
 * Android's regex engine (ICU) is stricter than the JVM one. A pattern it refuses to compile must not
 * take the whole editor down: such a pattern simply never matches, and the error goes to [regexErrorSink].
 */
internal fun safeRegex(pattern: String, vararg options: RegexOption): Regex {
    return try {
        Regex(pattern, options.toSet())
    } catch (t: Throwable) {
        regexErrorSink(pattern, t)
        NEVER_MATCHES
    }
}
