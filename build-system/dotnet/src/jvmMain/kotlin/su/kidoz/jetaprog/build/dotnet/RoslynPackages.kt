package su.kidoz.jetaprog.build.dotnet

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat

internal const val ROSLYN_PACKAGE = "roslyn-language-server"

// SHA-256 of the Microsoft-signed packages from NuGet.org. Update the version and all pins together.
// Verify each archive with dotnet nuget verify --all and check the author before changing these values.
internal val roslynPins =
    mapOf(
        "" to "F6D95B966AD7C94D8D6D9FF87217E73885D9852E926C97AC13B65E14664A531D",
        "win-x64" to "84422D583F0D5F6524C4758617042662DD30D3F600238546CFE937705D71D366",
        "win-arm64" to "CA9C05D86CDF92863C0C4678C86CC04A75C0522304157440160DCE355B57D302",
        "linux-x64" to "F8F880A763AF02082EA07BD70923EACE61BC2C5D03ED762FA5B2DB95877CCF14",
        "linux-arm64" to "7358CAA7B7BF678E9B6F952AFEAA95D4F5E899926B99EDF82852F57B382D3A1A",
        "linux-musl-x64" to "AF572AF5D7F7D7905590B54F2F8FA322A160F02CE3EA17009D3A1F67BD95B43D",
        "linux-musl-arm64" to "1B433A509190C601F838B28DA7ABCA71837D25E8C34782F2D9BC4E31249F5A9B",
        "osx-x64" to "3062334ACFFC69CDEEDA606455E48A1F6E41714C5F93AD76E92BE6F3D65CCBFF",
        "osx-arm64" to "2F90BA6F8CC80462D8DC166E910D40301F912EAF5202CDED7DE8511AC5E13304",
    )

internal fun downloadRoslynPackage(
    client: HttpClient,
    id: String,
    destination: File,
) {
    val version = DotNetToolBootstrap.ROSLYN_VERSION
    val uri = URI.create("https://api.nuget.org/v3-flatcontainer/$id/$version/$id.$version.nupkg")
    val request =
        HttpRequest
            .newBuilder(uri)
            .timeout(Duration.ofMinutes(3))
            .GET()
            .build()
    val response = client.send(request, HttpResponse.BodyHandlers.ofFile(destination.toPath()))
    check(response.statusCode() == 200) { "NuGet.org returned HTTP ${response.statusCode()} for $id" }
}

internal fun InputStream.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    DigestInputStream(this, digest).use { it.transferTo(OutputStream.nullOutputStream()) }
    return HexFormat.of().withUpperCase().formatHex(digest.digest())
}
