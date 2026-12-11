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

package com.blacksquircle.ui.core.logger

import android.util.Log
import timber.log.Timber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps the most recent log lines in memory so they can be attached to a crash report.
 */
class LogBufferTree(private val maxLines: Int = MAX_LINES) : Timber.Tree() {

    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        val level = when (priority) {
            Log.VERBOSE -> 'V'
            Log.DEBUG -> 'D'
            Log.INFO -> 'I'
            Log.WARN -> 'W'
            Log.ERROR -> 'E'
            else -> 'A'
        }
        val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val line = buildString {
            append(time).append(' ').append(level).append('/').append(tag ?: "-").append(": ").append(message)
            if (t != null && !message.contains(t.javaClass.name)) {
                append('\n').append(Log.getStackTraceString(t).trimEnd())
            }
        }
        synchronized(buffer) {
            buffer.addLast(line)
            while (buffer.size > maxLines) {
                buffer.removeFirst()
            }
        }
    }

    companion object {

        private const val MAX_LINES = 300
        private val buffer = ArrayDeque<String>()

        fun snapshot(): List<String> {
            return synchronized(buffer) { buffer.toList() }
        }
    }
}
