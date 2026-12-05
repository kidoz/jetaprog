package su.kidoz.jetaprog.plugins.just

/** The system this JVM runs on, read from its `os.name`. Android reports itself as Linux. */
internal fun currentPlatform(): JustPlatform {
    val name = System.getProperty("os.name").lowercase()
    return when {
        name.contains("mac") || name.contains("darwin") -> JustPlatform.MACOS
        name.contains("dragonfly") -> JustPlatform.DRAGONFLY
        name.contains("freebsd") -> JustPlatform.FREEBSD
        name.contains("openbsd") -> JustPlatform.OPENBSD
        name.contains("netbsd") -> JustPlatform.NETBSD
        name.contains("linux") -> JustPlatform.LINUX
        name.contains("win") -> JustPlatform.WINDOWS
        else -> JustPlatform.UNKNOWN
    }
}
