package su.kidoz.jetaprog.build.dotnet

import java.io.File

/** The console logger may omit coordinates or (in SDK 11) put the project after the message. */
public object MsBuildDiagnostics {
    private const val MESSAGE = """(?<severity>error|warning) (?<code>\w+):\s*(?<message>.+?)"""
    private val located =
        Regex(
            """^(?<path>.+?\.(?:\w+proj|props|targets|slnx?|slnf))""" +
                """(?:\((?<row>\d+)(?:,(?<column>\d+))?[^)]*\))?\s*:\s*(?:Solution file )?$MESSAGE$""",
            RegexOption.IGNORE_CASE,
        )
    private val unlocated = Regex("""^MSBUILD\s*:\s*$MESSAGE\s{2,}(?<path>.+)$""", RegexOption.IGNORE_CASE)

    public fun parse(
        line: String,
        directory: String,
    ): MsBuildDiagnostic? {
        val content = line.removePrefix("[stderr] ").trim()
        val match = located.matchEntire(content)
        val fields = match?.groups ?: unlocated.matchEntire(content)?.groups ?: return null
        return MsBuildDiagnostic(
            File(directory).resolve(requireNotNull(fields["path"]).value).normalize().path,
            match
                ?.groups
                ?.get("row")
                ?.value
                ?.toIntOrNull(),
            match
                ?.groups
                ?.get("column")
                ?.value
                ?.toIntOrNull(),
            fields["severity"]?.value.equals("warning", true),
            "${fields["code"]?.value}: ${fields["message"]?.value}",
        )
    }
}
