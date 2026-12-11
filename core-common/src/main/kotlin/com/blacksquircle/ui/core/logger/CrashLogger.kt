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

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.util.Log
import com.blacksquircle.ui.core.files.Directories
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.exitProcess

/**
 * Catches uncaught exceptions, saves them (with the latest app log) to a file and opens
 * the crash screen. Also records sudden process deaths that don't go through the JVM
 * (native crash, ANR, low memory kill) on the next launch, using [ApplicationExitInfo].
 */
object CrashLogger {

    const val EXTRA_REPORT_PATH = "com.blacksquircle.ui.EXTRA_CRASH_REPORT"
    const val EXTRA_FROM_CRASH = "com.blacksquircle.ui.EXTRA_FROM_CRASH"
    const val CRASH_ACTIVITY = "com.blacksquircle.ui.application.CrashActivity"

    private const val CRASH_PROCESS_SUFFIX = ":crash"
    private const val MAX_REPORTS = 30
    private const val MAX_TRACE_CHARS = 30_000
    private const val PREFS_NAME = "crash_logger"
    private const val KEY_LAST_EXIT = "last_exit_timestamp"

    private const val TYPE_JAVA = "Crash"
    private const val TYPE_EXIT = "Process exit"

    @Volatile
    private var handling = false

    data class ReportInfo(
        val file: File,
        val type: String,
        val time: String,
        val summary: String,
    )

    fun install(application: Application) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (handling) {
                previous?.uncaughtException(thread, throwable)
                return@setDefaultUncaughtExceptionHandler
            }
            handling = true
            var opened = false
            try {
                val report = writeCrashReport(application, thread, throwable)
                if (report != null && !isCrashProcess(application)) {
                    opened = openCrashScreen(application, report)
                }
            } catch (_: Throwable) {
                // never let the crash handler crash
            }
            if (opened) {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            } else {
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    fun isCrashProcess(context: Context): Boolean {
        return processName(context)?.endsWith(CRASH_PROCESS_SUFFIX) == true
    }

    fun isMainProcess(context: Context): Boolean {
        return processName(context) == context.packageName
    }

    fun reports(context: Context): List<File> {
        return Directories.crashLogsDir(context)
            .listFiles { file -> file.isFile && file.extension == "txt" }
            .orEmpty()
            .sortedByDescending { it.lastModified() }
    }

    fun info(file: File): ReportInfo {
        var type = ""
        var time = ""
        var summary = ""
        try {
            file.bufferedReader().useLines { lines ->
                for (line in lines.take(12)) {
                    when {
                        line.startsWith("Type: ") -> type = line.removePrefix("Type: ")
                        line.startsWith("Time: ") -> time = line.removePrefix("Time: ")
                        line.startsWith("Summary: ") -> summary = line.removePrefix("Summary: ")
                    }
                }
            }
        } catch (_: Exception) {
        }
        return ReportInfo(file, type.ifEmpty { TYPE_JAVA }, time.ifEmpty { file.name }, summary)
    }

    fun read(file: File): String {
        return try {
            file.readText()
        } catch (e: Exception) {
            Log.getStackTraceString(e)
        }
    }

    fun delete(file: File) {
        file.delete()
    }

    fun clear(context: Context) {
        reports(context).forEach(File::delete)
    }

    /** Records process deaths that happened without a Java exception (API 30+). */
    fun recordPreviousExits(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val last = prefs.getLong(KEY_LAST_EXIT, 0L)
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val exits = manager.getHistoricalProcessExitReasons(context.packageName, 0, 10)
            if (exits.isEmpty()) return

            exits.filter { it.timestamp > last && it.reason in RECORDED_REASONS }
                .sortedBy { it.timestamp }
                .forEach { writeExitReport(context, it) }

            prefs.edit().putLong(KEY_LAST_EXIT, maxOf(last, exits.maxOf { it.timestamp })).apply()
        } catch (_: Throwable) {
            // best effort
        }
    }

    // region WRITE

    private fun writeCrashReport(context: Context, thread: Thread, throwable: Throwable): File? {
        val now = System.currentTimeMillis()
        val trace = Log.getStackTraceString(throwable)
        val summary = throwable.javaClass.name + (throwable.message?.let { ": $it" } ?: "")
        val content = buildString {
            append(header(context, TYPE_JAVA, now, summary.lineSequence().first()))
            append("Thread: ").append(thread.name).append('\n')
            append('\n')
            append(trace.take(MAX_TRACE_CHARS))
            append('\n')
            append(logSection())
        }
        return saveReport(context, "crash", now, content)
    }

    @Suppress("NewApi")
    private fun writeExitReport(context: Context, info: ApplicationExitInfo) {
        val summary = exitReasonName(info.reason) + (info.description?.let { " ($it)" } ?: "")
        val content = buildString {
            append(header(context, TYPE_EXIT, info.timestamp, summary))
            append("Reason: ").append(exitReasonName(info.reason)).append('\n')
            append("Description: ").append(info.description ?: "-").append('\n')
            append("Status: ").append(info.status).append('\n')
            append("Importance: ").append(info.importance).append('\n')
            append("Process: ").append(info.processName).append('\n')
            append("PSS: ").append(info.pss).append(" kB, RSS: ").append(info.rss).append(" kB\n")
            if (info.reason == ApplicationExitInfo.REASON_ANR) {
                val trace = try {
                    info.traceInputStream?.bufferedReader()?.use { it.readText() }
                } catch (_: Exception) {
                    null
                }
                if (!trace.isNullOrBlank()) {
                    append("\n--- ANR trace ---\n")
                    append(trace.take(MAX_TRACE_CHARS))
                    append('\n')
                }
            }
        }
        saveReport(context, "exit", info.timestamp, content)
    }

    private fun header(context: Context, type: String, time: Long, summary: String): String {
        val version = try {
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            @Suppress("DEPRECATION")
            "${info.versionName} (${info.versionCode})"
        } catch (_: Exception) {
            "unknown"
        }
        return buildString {
            append("Squircle CE crash report\n")
            append("Type: ").append(type).append('\n')
            append("Time: ").append(formatTime(time)).append('\n')
            append("Summary: ").append(summary).append('\n')
            append("App: ").append(version).append('\n')
            append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
            append("Android: ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT)
            append(")\n")
            append("ABI: ").append(Build.SUPPORTED_ABIS.joinToString()).append('\n')
        }
    }

    private fun logSection(): String {
        val lines = LogBufferTree.snapshot()
        if (lines.isEmpty()) return ""
        return "--- Recent log (${lines.size} lines) ---\n" + lines.joinToString("\n") + "\n"
    }

    private fun saveReport(context: Context, prefix: String, time: Long, content: String): File? {
        return try {
            val dir = Directories.crashLogsDir(context)
            val name = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(time))
            val file = File(dir, "${prefix}_$name.txt")
            file.writeText(content)
            file.setLastModified(time)
            reports(context).drop(MAX_REPORTS).forEach(File::delete)
            file
        } catch (_: Throwable) {
            null
        }
    }

    private fun openCrashScreen(context: Context, report: File): Boolean {
        return try {
            val intent = Intent().apply {
                setClassName(context, CRASH_ACTIVITY)
                putExtra(EXTRA_REPORT_PATH, report.absolutePath)
                putExtra(EXTRA_FROM_CRASH, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    // endregion

    private fun formatTime(time: Long): String {
        return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(time))
    }

    private fun processName(context: Context): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            manager.runningAppProcesses?.firstOrNull { it.pid == Process.myPid() }?.processName
        }
    }

    private val RECORDED_REASONS: Set<Int> by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            setOf(
                ApplicationExitInfo.REASON_CRASH_NATIVE,
                ApplicationExitInfo.REASON_ANR,
                ApplicationExitInfo.REASON_LOW_MEMORY,
                ApplicationExitInfo.REASON_SIGNALED,
                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
                ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
                ApplicationExitInfo.REASON_DEPENDENCY_DIED,
            )
        } else {
            emptySet()
        }
    }

    @Suppress("NewApi")
    private fun exitReasonName(reason: Int): String {
        return when (reason) {
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
            ApplicationExitInfo.REASON_ANR -> "ANR (app not responding)"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "Killed: low memory"
            ApplicationExitInfo.REASON_SIGNALED -> "Killed by signal"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Killed: excessive resource usage"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Initialization failure"
            ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "Dependency died"
            else -> "Reason $reason"
        }
    }
}
