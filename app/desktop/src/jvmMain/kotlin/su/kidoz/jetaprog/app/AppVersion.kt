package su.kidoz.jetaprog.app

/** Product version shared by the UI and integrations, sourced from the build. */
public object AppVersion {
    /** The running JetaProg version in `YY.m.build` format, or `dev` if the resource is missing. */
    public val current: String =
        AppVersion::class.java
            .getResourceAsStream("/jetaprog-version.txt")
            ?.bufferedReader()
            ?.use { it.readText().trim() }
            ?.takeIf { it.isNotEmpty() }
            ?: "dev"
}
