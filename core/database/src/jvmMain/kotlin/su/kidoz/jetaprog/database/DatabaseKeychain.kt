package su.kidoz.jetaprog.database

import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.platform.mac.CoreFoundation
import com.sun.jna.platform.mac.CoreFoundation.CFDataRef
import com.sun.jna.platform.mac.CoreFoundation.CFIndex
import com.sun.jna.platform.mac.CoreFoundation.CFMutableDictionaryRef
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef
import com.sun.jna.platform.mac.CoreFoundation.CFTypeRef
import com.sun.jna.ptr.PointerByReference

/** Local macOS generic passwords for explicitly saved MCP grants. Call from an IO dispatcher. */
public object DatabaseKeychain {
    /** Whether this OS supports the Keychain option. No native library is loaded by this check. */
    public val supported: Boolean get() = System.getProperty("os.name") == "Mac OS X"

    /** Add a new opaque account. Never overwrite another grant's password. */
    public fun add(
        account: String,
        credential: DatabaseCredential,
    ): Boolean =
        credential.hasPassword && query(account) {
            val bytes = credential.value.encodeToByteArray()
            try {
                Memory(bytes.size.toLong()).use { buffer ->
                    buffer.write(0, bytes, 0, bytes.size)
                    try {
                        val data = CoreFoundation.INSTANCE.CFDataCreate(null, buffer, CFIndex(buffer.size()))
                        try {
                            setValue(security.constant("kSecValueData"), data)
                            security.getFunction("SecItemAdd").invokeInt(arrayOf(this, null)) == 0
                        } finally {
                            data.release()
                        }
                    } finally {
                        buffer.clear()
                    }
                }
            } finally {
                bytes.fill(0)
            }
        } == true

    /** Missing, locked or denied items keep sharing paused. */
    public fun read(account: String): DatabaseCredential? =
        query(account) {
            setValue(security.constant("kSecReturnData"), foundation.constant("kCFBooleanTrue"))
            val result = PointerByReference()
            if (security.getFunction("SecItemCopyMatching").invokeInt(arrayOf(this, result)) != 0) return@query null
            val data = CFDataRef(result.value)
            try {
                val bytes = data.bytePtr.getByteArray(0, data.length)
                try {
                    DatabaseCredential
                        .fromPassword(bytes.decodeToString(throwOnInvalidSequence = true))
                        .takeIf { it.hasPassword }
                } finally {
                    bytes.fill(0)
                }
            } finally {
                data.release()
            }
        }

    /** Delete only this grant's item. A previously removed item counts as success. */
    public fun remove(account: String): Boolean =
        query(account) {
            val status = security.getFunction("SecItemDelete").invokeInt(arrayOf(this))
            status == 0 || status == ITEM_NOT_FOUND
        } == true

    private const val ITEM_NOT_FOUND = -25300
    private val security by lazy { NativeLibrary.getInstance("/System/Library/Frameworks/Security.framework/Security") }
    private val foundation by lazy {
        NativeLibrary.getInstance("/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation")
    }

    private fun NativeLibrary.constant(name: String): CFTypeRef =
        CFTypeRef(getGlobalVariableAddress(name).getPointer(0))

    private fun <T> query(
        account: String,
        action: CFMutableDictionaryRef.() -> T,
    ): T? {
        if (!supported || !account.matches(Regex("[0-9a-f]{64}"))) return null
        return try {
            // The dictionary borrows its values. Keep them alive until the synchronous SecItem call returns.
            val query = CoreFoundation.INSTANCE.CFDictionaryCreateMutable(null, CFIndex(0), null, null)
            val service = CFStringRef.createCFString("su.kidoz.jetaprog.mcp.database")
            val key = CFStringRef.createCFString(account)
            try {
                query.setValue(security.constant("kSecClass"), security.constant("kSecClassGenericPassword"))
                query.setValue(security.constant("kSecAttrService"), service)
                query.setValue(security.constant("kSecAttrAccount"), key)
                query.action()
            } finally {
                query.release()
                key.release()
                service.release()
            }
        } catch (_: LinkageError) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }
}
