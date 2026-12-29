package su.kidoz.jetaprog.platform

import com.sun.jna.Native
import com.sun.jna.win32.StdCallLibrary
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Blocking, best-effort power probe. Unknown power sources leave the normal policy in effect. */
public fun runningOnBattery(): Boolean =
    try {
        when (currentPlatform().type) {
            PlatformType.MACOS -> {
                macBattery()
            }

            PlatformType.LINUX -> {
                linuxBattery(File("/sys/class/power_supply"))
            }

            PlatformType.WINDOWS -> {
                // SYSTEM_POWER_STATUS has four bytes followed by two DWORDs. ACLineStatus is first.
                val status = ByteArray(12)
                val kernel = Native.load("kernel32", PowerApi::class.java)
                kernel.GetSystemPowerStatus(status) != 0 && status[0].toInt() == 0
            }

            PlatformType.UNKNOWN -> {
                false
            }
        }
    } catch (_: IOException) {
        false
    } catch (_: SecurityException) {
        false
    } catch (_: LinkageError) {
        false
    }

private interface PowerApi : StdCallLibrary {
    @Suppress("FunctionName")
    fun GetSystemPowerStatus(status: ByteArray): Int
}

internal fun linuxBattery(root: File): Boolean =
    root.listFiles().orEmpty().any { supply ->
        supply
            .resolve("status")
            .takeIf { it.isFile }
            ?.readText()
            ?.trim() == "Discharging" &&
            supply.resolve("type").readText().trim() == "Battery"
    }

private fun macBattery(): Boolean {
    val process = ProcessBuilder("/usr/bin/pmset", "-g", "batt").redirectError(ProcessBuilder.Redirect.DISCARD).start()
    try {
        if (!process.waitFor(500, TimeUnit.MILLISECONDS) || process.exitValue() != 0) return false
        return process.inputStream.bufferedReader().use { it.readLine()?.contains("'Battery Power'") == true }
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        return false
    } finally {
        if (process.isAlive) process.destroyForcibly()
    }
}
