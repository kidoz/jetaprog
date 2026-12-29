package su.kidoz.jetaprog.platform

import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SystemPowerTest {
    @Test
    fun linuxDetectsOnlyDischargingBatteries() {
        val root = createTempDirectory().toFile()
        try {
            assertFalse(linuxBattery(root))
            val supply = root.resolve("BAT0").apply { mkdir() }
            val status = supply.resolve("status")
            val type = supply.resolve("type")
            status.writeText("Discharging\n")
            type.writeText("Mains\n")
            assertFalse(linuxBattery(root))
            type.writeText("Battery\n")
            assertTrue(linuxBattery(root))
            status.writeText("Charging\n")
            assertFalse(linuxBattery(root))
        } finally {
            root.deleteRecursively()
        }
    }
}
