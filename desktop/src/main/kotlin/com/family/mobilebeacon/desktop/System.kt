package com.family.mobilebeacon.desktop

import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileLock
import java.util.concurrent.TimeUnit

/** Only one copy may run: two would fight over the beacon port. */
object SingleInstance {
    private var lock: FileLock? = null

    fun acquire(): Boolean {
        val dir = File(System.getProperty("user.home"), ".layte-beacon").apply { mkdirs() }
        return try {
            val channel = RandomAccessFile(File(dir, "instance.lock"), "rw").channel
            lock = channel.tryLock()
            lock != null
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * Windows Firewall. Without an inbound rule, phones' searches and low-battery alerts never
 * reach this PC (Windows often doesn't even ask for UDP). The rule allows only UDP 45454,
 * only for this program, and only on Private/Domain networks.
 */
object Firewall {
    /** The running executable: "Layte Beacon.exe" when installed, java.exe when run from source. */
    private val program: String? = ProcessHandle.current().info().command().orElse(null)
    private val ruleName = if (System.getProperty("jpackage.app-path") != null) "Layte Beacon" else "Layte Beacon (dev)"

    val supported: Boolean
        get() = program != null && System.getProperty("os.name").orEmpty().startsWith("Windows")

    /** True if a rule with our name exists and covers this exact program (or if we can't tell). */
    fun isAllowed(): Boolean {
        if (!supported) return true
        val (code, output) = runCapture("netsh", "advfirewall", "firewall", "show", "rule", "name=$ruleName", "verbose")
        return code == 0 && output.contains(program!!, ignoreCase = true)
    }

    /** Asks for admin rights (UAC prompt) and adds the rule. Returns when the prompt is done. */
    fun requestAllow() {
        if (!supported) return
        fun ps(value: String) = "'" + value.replace("'", "''") + "'"
        // One elevated cmd (one UAC prompt): drop any stale rule of ours (e.g. the app moved), add the new one.
        val netsh = "netsh advfirewall firewall delete rule name=\"$ruleName\" >nul & " +
            "netsh advfirewall firewall add rule name=\"$ruleName\" dir=in action=allow protocol=UDP " +
            "localport=45454 profile=private,domain program=\"$program\""
        val script = "Start-Process -FilePath cmd.exe -Verb RunAs -Wait -WindowStyle Hidden " +
            "-ArgumentList ${ps("/c $netsh")}"
        val encoded = java.util.Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
        runCapture("powershell", "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded, timeoutSec = 120)
    }
}

internal fun runCapture(vararg command: String, timeoutSec: Long = 10): Pair<Int, String> = try {
    val process = ProcessBuilder(*command).redirectErrorStream(true).start()
    val output = process.inputStream.bufferedReader().readText()
    if (process.waitFor(timeoutSec, TimeUnit.SECONDS)) process.exitValue() to output else -1 to output
} catch (_: Exception) {
    -1 to ""
}

/**
 * "Start with Windows": a value under HKCU\...\CurrentVersion\Run that launches the installed
 * app minimised to the tray. Only available in the installed app, not when run from Gradle.
 */
object Autostart {
    private const val RUN_KEY = """HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Run"""
    private const val VALUE = "LayteBeacon"

    /** Path of the installed launcher (set by jpackage), or null when running from source. */
    private val exePath: String? = System.getProperty("jpackage.app-path")

    val supported: Boolean
        get() = exePath != null && System.getProperty("os.name").orEmpty().startsWith("Windows")

    fun isEnabled(): Boolean = supported && run("reg", "query", RUN_KEY, "/v", VALUE) == 0

    fun setEnabled(enabled: Boolean): Boolean {
        if (!supported) return false
        return if (enabled) {
            // Write through a .reg file: it has well-defined escaping for the quoted path.
            val command = "\"$exePath\" --minimized"
            val regFile = File.createTempFile("layte-beacon", ".reg")
            try {
                val text = "Windows Registry Editor Version 5.00\r\n\r\n[$RUN_KEY]\r\n" +
                    "\"$VALUE\"=\"${command.replace("\\", "\\\\").replace("\"", "\\\"")}\"\r\n"
                // reg import expects UTF-16 little-endian with a byte-order mark.
                regFile.writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE))
                run("reg", "import", regFile.absolutePath) == 0
            } finally {
                regFile.delete()
            }
        } else {
            run("reg", "delete", RUN_KEY, "/v", VALUE, "/f") == 0 || !isEnabled()
        }
    }

    private fun run(vararg command: String): Int = try {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        process.inputStream.readAllBytes()
        if (process.waitFor(10, TimeUnit.SECONDS)) process.exitValue() else -1
    } catch (_: Exception) {
        -1
    }
}
