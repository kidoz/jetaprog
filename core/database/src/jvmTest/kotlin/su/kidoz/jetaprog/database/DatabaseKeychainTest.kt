package su.kidoz.jetaprog.database

import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class DatabaseKeychainTest {
    @Test
    fun keychainRoundTrip() {
        val account = SecureRandom().generateSeed(32).toHexString()
        val credential = DatabaseCredential.fromPassword("fixture 🔐\n'\u0000")
        assertFalse(DatabaseKeychain.add("", credential))
        assertFalse(DatabaseKeychain.add(account, DatabaseCredential.Empty))
        if (System.getenv("JETAPROG_TEST_KEYCHAIN") != "1") return
        assertTrue(DatabaseKeychain.supported)
        assertNull(DatabaseKeychain.read(account))
        assertTrue(DatabaseKeychain.add(account, credential))
        try {
            assertFalse(DatabaseKeychain.add(account, DatabaseCredential.fromPassword("duplicate")))
            assertEquals(credential.value, DatabaseKeychain.read(account)?.value)
        } finally {
            assertTrue(DatabaseKeychain.remove(account))
        }
        assertNull(DatabaseKeychain.read(account))
        assertTrue(DatabaseKeychain.remove(account))
    }
}
