# Run through :app:desktop:packageSignedReleaseMsi so the JDK and app image match the Gradle build.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Image,
    [Parameter(Mandatory)][string]$JPackage,
    [Parameter(Mandatory)][string]$Version,
    [Parameter(Mandatory)][string]$OutputDirectory
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$thumbprint = $env:JETAPROG_SIGNING_THUMBPRINT
if ($thumbprint -notmatch '^[0-9A-Fa-f]{40}$') {
    throw 'Set JETAPROG_SIGNING_THUMBPRINT to the publisher certificate thumbprint in CurrentUser\My.'
}
$certificate = Get-ChildItem Cert:\CurrentUser\My -CodeSigningCert |
    Where-Object { $_.Thumbprint -eq $thumbprint -and $_.HasPrivateKey }
if (!$certificate -or !$certificate.Verify()) {
    throw 'The requested code-signing certificate is missing, untrusted, expired, or has no private key.'
}
$timestamp = $env:JETAPROG_TIMESTAMP_URL
if ($timestamp -notmatch '^https?://' -or ![Uri]::IsWellFormedUriString($timestamp, [UriKind]::Absolute)) {
    throw 'Set JETAPROG_TIMESTAMP_URL to the RFC 3161 endpoint provided by your certificate authority.'
}
$signTool = Get-ChildItem -Path "${env:ProgramFiles(x86)}\Windows Kits\10\bin\*\x64\signtool.exe" |
    Sort-Object { [version]$_.Directory.Parent.Name } -Descending | Select-Object -First 1
if (!$signTool) { throw 'Install Windows SDK SignTool.' }

function Set-JetaProgReleaseSignature([string]$Path) {
    # Compose marks the launcher read-only. Only the staged copy is writable.
    (Get-Item -LiteralPath $Path).IsReadOnly = $false
    & $signTool.FullName sign /sha1 $thumbprint /fd SHA256 /tr $timestamp /td SHA256 $Path
    if ($LASTEXITCODE -ne 0) { throw "Signing failed for $Path" }
    & $signTool.FullName verify /pa /all /tw $Path
    if ($LASTEXITCODE -ne 0) { throw "Signature verification failed for $Path" }
    $signature = Get-AuthenticodeSignature -LiteralPath $Path
    if ($signature.Status -ne 'Valid' -or $signature.SignerCertificate.Thumbprint -ne $thumbprint -or
        !$signature.TimeStamperCertificate) {
        throw "Unexpected publisher or missing timestamp for $Path"
    }
}

$repository = (Resolve-Path -LiteralPath "$PSScriptRoot\..\..").Path
# Compose unpacks WiX here for Windows distribution tasks.
$wix = Join-Path $repository 'build\wix311'
if (Test-Path -LiteralPath "$wix\candle.exe") { $env:Path = "$wix;$env:Path" }
$work = Join-Path $OutputDirectory ('.staging-' + [guid]::NewGuid())
$destination = Join-Path $OutputDirectory "$Version-$([guid]::NewGuid())"
$null = New-Item -ItemType Directory -Path $work
$stagedImage = Join-Path $work 'JetaProg'
Copy-Item -LiteralPath $Image -Destination $stagedImage -Recurse
Set-JetaProgReleaseSignature "$stagedImage\JetaProg.exe"

$arguments = @(
    '--app-image', $stagedImage, '--type', 'msi', '--dest', $work,
    '--name', 'JetaProg', '--app-version', $Version, '--vendor', 'Aleksandr Pavlov',
    '--description', 'JetaProg IDE - Modern Cross-Platform IDE',
    '--icon', "$repository\app\desktop\src\jvmMain\resources\icon.ico",
    '--license-file', "$repository\LICENSE", '--win-dir-chooser', '--win-menu', '--win-menu-group', 'JetaProg'
)
& $JPackage @arguments
if ($LASTEXITCODE -ne 0) { throw 'jpackage failed.' }
Set-JetaProgReleaseSignature "$work\JetaProg-$Version.msi"
$resolvedOutput = (Resolve-Path -LiteralPath $OutputDirectory).Path
$resolvedWork = (Resolve-Path -LiteralPath $work).Path
if ((Split-Path -Parent $resolvedWork) -ne $resolvedOutput) { throw 'Unexpected staging path.' }
Rename-Item -LiteralPath $resolvedWork -NewName (Split-Path -Leaf $destination)
Write-Output "Verified signed app image and MSI in $destination"
