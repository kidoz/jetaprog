package su.kidoz.jetaprog.app

/** Product version shared by the UI and integrations, sourced from the build. */
public object AppVersion {
    /** The running JetaProg version, for example `2026.12.1`. */
    public val current: String =
        AppVersion::class.java
            .getResourceAsStream("/jetaprog-version.txt")
            ?.bufferedReader()
            ?.use { it.readText().trim() }
            ?.takeIf { it.isNotEmpty() }
            ?: "dev"
}
