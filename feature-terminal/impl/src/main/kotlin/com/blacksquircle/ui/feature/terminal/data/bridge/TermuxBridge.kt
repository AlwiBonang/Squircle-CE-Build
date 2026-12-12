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

package com.blacksquircle.ui.feature.terminal.data.bridge

import android.content.Context
import android.content.Intent
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.blacksquircle.ui.core.extensions.isPermissionGranted
import com.blacksquircle.ui.feature.terminal.domain.runtime.SessionBridge
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Session
import com.termux.shared.termux.TermuxConstants.*
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.*
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.RUN_COMMAND_SERVICE.*
import com.termux.terminal.TerminalSession
import org.bouncycastle.jce.provider.BouncyCastleProvider
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.Security
import java.util.UUID

/**
 * Menyambungkan pty lokal milik [TerminalSession] ke shell Termux lewat SSH (127.0.0.1:8022).
 *
 * Kenapa begini: aplikasi Android tidak bisa menjalankan binary di dalam data Termux
 * (sandbox UID berbeda), jadi satu-satunya jalur yang aman adalah IPC. Alurnya:
 *
 *  1. Squircle membuat key ECDSA sendiri (private key hanya ada di storage privat Squircle).
 *  2. Lewat RUN_COMMAND (mode background, tanpa membuka UI Termux) Squircle memasang openssh,
 *     mendaftarkan public key ke ~/.ssh/authorized_keys, dan menyalakan sshd.
 *  3. Squircle login ke sshd dengan key tersebut (JSch) dan membuka channel shell + PTY.
 *  4. Data dijembatani ke pty lokal lewat dua FIFO di cache privat Squircle:
 *       tombol -> pty -> "cat > in.fifo" -> JSch -> sshd
 *       sshd -> JSch -> out.fifo -> "cat out.fifo" -> pty -> emulator
 *
 * Tidak ada port yang terbuka tanpa autentikasi: sshd hanya menerima key milik Squircle,
 * dan fingerprint host dipin pada koneksi pertama.
 */
internal class TermuxBridge(
    private val context: Context,
    private val workingDir: String?,
) : SessionBridge {

    private val keyDir = File(context.filesDir, "termux_bridge").apply { mkdirs() }
    private val privateKey = File(keyDir, "id_ecdsa")
    private val publicKey = File(keyDir, "id_ecdsa.pub")
    private val hostPin = File(keyDir, "host_fingerprint")

    private val id = UUID.randomUUID().toString().take(8)
    private val inFifo = File(context.cacheDir, "tb_$id.in")
    private val outFifo = File(context.cacheDir, "tb_$id.out")

    private val inFd = openFifo(inFifo)
    private val outFd = openFifo(outFifo)

    @Volatile private var closed = false
    @Volatile private var started = false
    @Volatile private var ssh: Session? = null
    @Volatile private var wakeLockHeld = false

    override val shellArgs: Array<String> = arrayOf(
        "sh",
        "-c",
        "stty raw -echo 2>/dev/null; cat '${outFifo.absolutePath}' & exec cat > '${inFifo.absolutePath}'"
    )

    override fun start(session: TerminalSession) {
        if (started) return
        started = true
        Thread({ run(session) }, "termux-bridge-$id").apply {
            isDaemon = true
            start()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { ssh?.disconnect() }
        if (started) {
            // bangunkan thread pembaca yang sedang blocking di FIFO; thread itu menutup fd sendiri
            runCatching { Os.write(inFd, byteArrayOf(0), 0, 1) }
        } else {
            closeFds()
        }
        inFifo.delete()
        outFifo.delete()
    }

    // region Main flow

    private fun run(session: TerminalSession) {
        try {
            // Emulator baru ada setelah TerminalView ter-attach dan pty berjalan.
            while (!closed && session.emulator == null) Thread.sleep(50)
            if (closed) return
            Thread.sleep(300) // beri waktu "stty raw" selesai

            say("Menghubungkan ke Termux...")
            val connection = connect() ?: return
            acquireWakeLock()

            val emulator = session.emulator
            val channel = connection.openChannel("shell") as ChannelShell
            channel.setPtyType("xterm-256color", emulator.mColumns, emulator.mRows, 0, 0)
            channel.setPty(true)
            val remoteIn = channel.inputStream
            val remoteOut = channel.outputStream
            channel.connect(10_000)

            workingDir?.let { remoteOut.write("cd ${quote(it)} && clear\n".toByteArray()) }
            remoteOut.flush()

            Thread({ pumpInput(remoteOut) }, "termux-bridge-in-$id").apply { isDaemon = true; start() }
            Thread({ watchSize(session, channel) }, "termux-bridge-size-$id").apply { isDaemon = true; start() }

            val buffer = ByteArray(8192)
            while (!closed) {
                val read = remoteIn.read(buffer)
                if (read < 0) break
                writeToTerminal(buffer, read)
            }
            if (!closed) {
                say("\r\n[Sesi Termux berakhir]")
                Thread.sleep(300)
                session.finishIfRunning()
            }
        } catch (e: InterruptedException) {
            // ditutup
        } catch (e: Exception) {
            Timber.e(e)
            if (!closed) say("\r\n[Bridge error: ${e.message}]")
        } finally {
            runCatching { ssh?.disconnect() }
            releaseWakeLock()
            closeFds()
        }
    }

    @Synchronized
    private fun acquireWakeLock() {
        if (wakeLockHeld) return
        wakeLockHeld = true
        if (activeBridges.incrementAndGet() == 1) {
            setWakeLock(true)
        }
    }

    @Synchronized
    private fun releaseWakeLock() {
        if (!wakeLockHeld) return
        wakeLockHeld = false
        if (activeBridges.decrementAndGet() == 0) {
            setWakeLock(false)
        }
    }

    /** Terminal -> SSH. */
    private fun pumpInput(remote: OutputStream) {
        val buffer = ByteArray(4096)
        while (!closed) {
            val read = try {
                Os.read(inFd, buffer, 0, buffer.size)
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EINTR) continue else break
            } catch (e: IOException) {
                // close() on another thread interrupts the blocking read (InterruptedIOException): normal shutdown.
                break
            }
            if (read <= 0 || closed) break
            try {
                remote.write(buffer, 0, read)
                remote.flush()
            } catch (e: IOException) {
                break
            }
        }
    }

    private fun watchSize(session: TerminalSession, channel: ChannelShell) {
        var cols = -1
        var rows = -1
        while (!closed && channel.isConnected) {
            val emulator = session.emulator
            if (emulator != null && (emulator.mColumns != cols || emulator.mRows != rows)) {
                cols = emulator.mColumns
                rows = emulator.mRows
                runCatching { channel.setPtySize(cols, rows, 0, 0) }
            }
            Thread.sleep(300)
        }
    }

    // endregion

    // region Connection & setup

    private class HostKeyMismatch : Exception()

    private fun connect(): Session? {
        ensureKeys()

        var failure = tryConnect()
        if (failure == null) return ssh
        if (failure is HostKeyMismatch) return hostKeyMismatch()

        if (!isTermuxInstalled()) {
            say("Termux belum terpasang.")
            return null
        }
        if (!context.isPermissionGranted(PERMISSION_RUN_COMMAND)) {
            say("Izin 'Run commands in Termux environment' belum diberikan.")
            say("Buka Pengaturan > Terminal untuk memberikannya.")
            return null
        }

        say("Menyiapkan Termux (openssh, kunci, sshd). Pertama kali bisa beberapa menit...")
        runSetup()

        val deadline = System.currentTimeMillis() + SETUP_TIMEOUT_MS
        while (!closed && System.currentTimeMillis() < deadline) {
            Thread.sleep(RETRY_DELAY_MS)
            failure = tryConnect()
            if (failure == null) return ssh
            if (failure is HostKeyMismatch) return hostKeyMismatch()
        }
        if (!closed) {
            say("Gagal terhubung: ${failure?.message}")
            say("Pastikan di Termux ada ~/.termux/termux.properties berisi allow-external-apps=true,")
            say("lalu tutup paksa Termux dan coba lagi. Cek juga koneksi internet (pkg install openssh).")
        }
        return null
    }

    private fun hostKeyMismatch(): Session? {
        say("Sidik jari host Termux berubah (Termux dipasang ulang atau ada pihak lain di port 8022).")
        say("Sesi dihentikan demi keamanan. Hapus data aplikasi Squircle atau reset kunci Termux bridge.")
        return null
    }

    /** @return null jika berhasil ([ssh] terisi), selain itu penyebab kegagalan. */
    private fun tryConnect(): Exception? {
        return try {
            val jsch = JSch()
            jsch.addIdentity(privateKey.absolutePath)
            val session = jsch.getSession(SSH_USER, SSH_HOST, SSH_PORT)
            // Host key dicek manual di bawah (pin fingerprint), bukan lewat known_hosts JSch.
            session.setConfig("StrictHostKeyChecking", "no")
            session.setConfig("PreferredAuthentications", "publickey")
            session.serverAliveInterval = 15_000
            session.connect(5_000)

            val hostKey = session.hostKey
            val fingerprint = hostKey.type + " " + hostKey.getFingerPrint(jsch)
            val pinned = hostPin.takeIf { it.exists() }?.readText()?.trim()
            when {
                pinned == null -> hostPin.writeText(fingerprint)
                pinned != fingerprint -> {
                    session.disconnect()
                    return HostKeyMismatch()
                }
            }
            ssh = session
            null
        } catch (e: JSchException) {
            Timber.d(e, "Termux SSH belum siap")
            e
        }
    }

    private fun ensureKeys() {
        if (privateKey.exists() && publicKey.exists()) return
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) !is BouncyCastleProvider) {
            Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
            Security.insertProviderAt(BouncyCastleProvider(), 1)
        }
        val pair = KeyPair.genKeyPair(JSch(), KeyPair.ECDSA, 256)
        pair.writePrivateKey(privateKey.absolutePath)
        pair.writePublicKey(publicKey.absolutePath, "squircle-termux-bridge")
        pair.dispose()
    }

    private fun isTermuxInstalled(): Boolean {
        return context.packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE_NAME) != null
    }

    /** Mengirim skrip setup ke Termux dalam mode background: UI Termux TIDAK dibuka. */
    private fun runSetup() {
        val pub = publicKey.readText().trim()
        val script = listOf(
            "export DEBIAN_FRONTEND=noninteractive",
            "PUB='$pub'",
            "command -v sshd >/dev/null 2>&1 || pkg install -y openssh",
            "[ -f \"\$PREFIX/etc/ssh/ssh_host_ecdsa_key\" ] || ssh-keygen -A",
            "mkdir -p \"\$HOME/.ssh\" && chmod 700 \"\$HOME/.ssh\"",
            "touch \"\$HOME/.ssh/authorized_keys\" && chmod 600 \"\$HOME/.ssh/authorized_keys\"",
            "grep -qxF \"\$PUB\" \"\$HOME/.ssh/authorized_keys\" || printf '%s\\n' \"\$PUB\" >> \"\$HOME/.ssh/authorized_keys\"",
            "(echo > /dev/tcp/$SSH_HOST/$SSH_PORT) 2>/dev/null || sshd",
            "true",
        ).joinToString("\n")
        sendToTermux(script)
    }

    /**
     * Wake lock Termux dipegang hanya selama ada sesi Termux di Squircle, supaya sshd tidak mati
     * saat layar padam. Lock dilepas otomatis ketika sesi terakhir ditutup, sehingga notifikasi
     * Termux ikut hilang (kalau tidak ada sesi Termux lain).
     */
    private fun setWakeLock(enabled: Boolean) {
        val command = if (enabled) "termux-wake-lock" else "termux-wake-unlock"
        sendToTermux("command -v $command >/dev/null 2>&1 && $command\ntrue")
    }

    private fun sendToTermux(script: String) {
        runCatching {
            val intent = Intent(ACTION_RUN_COMMAND).apply {
                setClassName(TERMUX_PACKAGE_NAME, RUN_COMMAND_SERVICE_NAME)
                putExtra(EXTRA_COMMAND_PATH, "$TERMUX_PREFIX_DIR_PATH/bin/bash")
                putExtra(EXTRA_ARGUMENTS, arrayOf("-c", script))
                putExtra(EXTRA_BACKGROUND, true)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }.onFailure(Timber::e)
    }

    // endregion

    // region FIFO helpers

    private fun openFifo(file: File): java.io.FileDescriptor {
        file.delete()
        Os.mkfifo(file.absolutePath, FIFO_MODE)
        // O_RDWR pada FIFO tidak pernah memblokir saat open() dan menjaga FIFO tetap hidup.
        return Os.open(file.absolutePath, OsConstants.O_RDWR, 0)
    }

    private fun closeFds() {
        runCatching { Os.close(inFd) }
        runCatching { Os.close(outFd) }
    }

    private fun writeToTerminal(data: ByteArray, length: Int) {
        var offset = 0
        while (offset < length && !closed) {
            try {
                offset += Os.write(outFd, data, offset, length - offset)
            } catch (e: ErrnoException) {
                if (e.errno != OsConstants.EINTR) return
            } catch (e: IOException) {
                return
            }
        }
    }

    private fun say(message: String) {
        val bytes = (message + "\r\n").toByteArray()
        writeToTerminal(bytes, bytes.size)
    }

    private fun quote(value: String): String {
        return "'" + value.replace("'", "'\\''") + "'"
    }

    // endregion

    companion object {
        /** Jumlah bridge yang sedang tersambung; wake lock dilepas saat kembali ke 0. */
        private val activeBridges = java.util.concurrent.atomic.AtomicInteger(0)

        private const val SSH_USER = "termux" // sshd Termux mengabaikan nama user
        private const val SSH_HOST = "127.0.0.1"
        private const val SSH_PORT = 8022
        private const val SETUP_TIMEOUT_MS = 240_000L
        private const val RETRY_DELAY_MS = 2_000L
        private const val FIFO_MODE = 384 // 0600
    }
}
