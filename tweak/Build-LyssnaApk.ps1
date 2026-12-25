[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [string]$SpotifyInput,
    [string]$SdkRoot = $env:ANDROID_HOME,
    [string]$DesktopSource,
    [string]$TtmlSource,
    # A release keystore. Without one the APK gets the Android debug key and never updates itself.
    [string]$Keystore = $env:LYSSNA_KEYSTORE,
    [string]$KeyAlias = 'lyssna',
    # Where updates come from and the key they are signed with. Only tests change these.
    [string]$UpdateBase,
    [string]$UpdateKey
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$inputPath = (Resolve-Path -LiteralPath $SpotifyInput).Path
if (!$DesktopSource) { $DesktopSource = Join-Path (Split-Path -Parent $root) 'Lyssna' }
if (!$TtmlSource) { $TtmlSource = Join-Path (Split-Path -Parent $root) 'lyssna-lyrics' }
if ($Keystore) {
    $Keystore = (Resolve-Path -LiteralPath $Keystore).Path
    if (!$env:LYSSNA_KEYSTORE_PASSWORD) { throw 'Set LYSSNA_KEYSTORE_PASSWORD to the release keystore password' }
    if (!$UpdateBase) { $UpdateBase = 'https://updates.lyssna.org' }
}
if (!$UpdateKey) { $UpdateKey = Get-Content -LiteralPath (Join-Path $DesktopSource 'config\update-public-key.base64') -Raw }
if (!$SdkRoot) { $SdkRoot = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$androidJar = Join-Path $SdkRoot 'platforms\android-36\android.jar'
$buildTools = Join-Path $SdkRoot 'build-tools\36.0.0'
$work = Join-Path $root 'build\tweak'
$editor = Join-Path $work 'APKEditor-1.4.9.jar'
$editorHash = 'a9cd40df818845456be6d696de6110c89edf4b0a0580cb83438ed6b25a366e67'
$merged = Join-Path $work 'spotify-merged.apk'
$unsigned = Join-Path $work 'lyssna-unsigned.apk'
$aligned = Join-Path $work 'lyssna-aligned.apk'
$version = (Get-Content -LiteralPath (Join-Path $root 'VERSION') -Raw).Trim()
if ($version -notmatch '^\d+\.\d+\.\d+$') { throw 'VERSION must be MAJOR.MINOR.PATCH' }
$output = Join-Path $work "Lyssna-$version.apk"
$staging = Join-Path $work ([guid]::NewGuid().ToString('N'))

function Invoke-BuildTool {
    param([string]$Tool, [string[]]$Arguments)
    & $Tool @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Tool exited with code $LASTEXITCODE" }
}

New-Item -ItemType Directory -Force -Path $staging | Out-Null
if (!(Test-Path -LiteralPath $editor)) {
    Invoke-BuildTool curl.exe @(
        '-fsSL', '-o', $editor,
        'https://github.com/REAndroid/APKEditor/releases/download/V1.4.9/APKEditor-1.4.9.jar'
    )
}
if ((Get-FileHash -LiteralPath $editor -Algorithm SHA256).Hash -ne $editorHash) {
    throw "APKEditor checksum mismatch at $editor"
}

Push-Location -LiteralPath $root
try {
    Invoke-BuildTool '.\gradlew.bat' @(':lyrics:assembleRelease')
    if (!(Test-Path -LiteralPath (Join-Path $PSScriptRoot 'web\node_modules'))) {
        Invoke-BuildTool npm @('ci', '--ignore-scripts', '--no-audit', '--no-fund', '--prefix', (Join-Path $PSScriptRoot 'web'))
    }
    $web = Join-Path $staging 'web'
    Invoke-BuildTool node @((Join-Path $PSScriptRoot 'web\build.mjs'), $DesktopSource, $TtmlSource, $web)
    if (Test-Path -LiteralPath $inputPath -PathType Leaf) {
        $merged = $inputPath
    } else {
        Invoke-BuildTool java @('-jar', $editor, 'm', '-i', $inputPath, '-o', $merged, '-validate-modules', '-f')
    }

    $resourceSource = Join-Path $staging 'R.java'
    $dex = Join-Path $staging 'classes.dex'
    $packager = Join-Path $PSScriptRoot 'PackageLyssna.java'
    $brand = Join-Path $root 'lyrics\src\main\res'
    $packageArgs = @(
        '-Xmx3g', '-cp', $editor, $packager, $merged, $unsigned,
        (Join-Path $brand 'drawable-nodpi\lyssna_mark.png'),
        (Join-Path $brand 'raw\lyssna_icon_license.txt'), $resourceSource, $dex, $web
    )
    Invoke-BuildTool java $packageArgs

    $aar = [IO.Compression.ZipFile]::OpenRead((Join-Path $root 'lyrics\build\outputs\aar\lyrics-release.aar'))
    try {
        $lyricsJar = Join-Path $staging 'lyrics.jar'
        [IO.Compression.ZipFileExtensions]::ExtractToFile($aar.GetEntry('classes.jar'), $lyricsJar)
    } finally {
        $aar.Dispose()
    }
    $classes = Join-Path $staging 'classes'
    New-Item -ItemType Directory -Path $classes | Out-Null
    $lyssnaKey = $env:LYSSNA_KEY
    $localProps = Join-Path $root 'local.properties'
    if (!$lyssnaKey -and (Test-Path -LiteralPath $localProps)) {
        $match = Select-String -LiteralPath $localProps -Pattern '^\s*lyssna\.key\s*=\s*(.+)$' | Select-Object -First 1
        if ($match) { $lyssnaKey = $match.Matches[0].Groups[1].Value.Trim() }
    }
    $escapedKey = if ($lyssnaKey) { $lyssnaKey.Replace('\', '\\').Replace('"', '\"') } else { '' }
    $configSource = Join-Path $staging 'LyssnaConfig.java'
    [IO.File]::WriteAllText($configSource, @"
package org.lyssna.android.lyrics;

final class LyssnaConfig {
    static final String API_KEY = "$escapedKey";
    static final String VERSION = "$version";
    static final String SPOTIFY = "9.2.4.2659";
    static final String UPDATES = "$UpdateBase";
    static final String UPDATE_KEY = "$($UpdateKey.Trim())";
}
"@, [Text.UTF8Encoding]::new($false))
    $sources = Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'src\org\lyssna\android\lyrics') -Filter '*.java'
    Invoke-BuildTool javac (@('--release', '17', '-cp', "$androidJar;$lyricsJar", '-d', $classes, $resourceSource, $configSource) + $sources.FullName)
    $addonJar = Join-Path $staging 'addon.jar'
    Invoke-BuildTool jar @('cf', $addonJar, '-C', $classes, '.')
    Invoke-BuildTool (Join-Path $buildTools 'd8.bat') @(
        '--release', '--min-api', '30', '--lib', $androidJar, '--output', $staging, $lyricsJar, $addonJar
    )
    Invoke-BuildTool java $packageArgs
    Invoke-BuildTool (Join-Path $buildTools 'zipalign.exe') @('-P', '16', '-f', '4', $unsigned, $aligned)

    if ($Keystore) {
        $signing = @('--ks', $Keystore, '--ks-key-alias', $KeyAlias, '--ks-pass', 'env:LYSSNA_KEYSTORE_PASSWORD')
    } else {
        $debugKey = Join-Path $env:USERPROFILE '.android\debug.keystore'
        if (!(Test-Path -LiteralPath $debugKey)) {
            New-Item -ItemType Directory -Force -Path (Split-Path -Parent $debugKey) | Out-Null
            Invoke-BuildTool keytool @(
                '-genkeypair', '-keystore', $debugKey, '-storepass', 'android', '-keypass', 'android',
                '-alias', 'androiddebugkey', '-dname', 'CN=Android Debug,O=Android,C=US',
                '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10950'
            )
        }
        $signing = @('--ks', $debugKey, '--ks-key-alias', 'androiddebugkey', '--ks-pass', 'pass:android', '--key-pass', 'pass:android')
    }
    Invoke-BuildTool (Join-Path $buildTools 'apksigner.bat') (@('sign') + $signing + @('--out', $output, $aligned))
    Invoke-BuildTool (Join-Path $buildTools 'apksigner.bat') @('verify', '--verbose', $output)
    Invoke-BuildTool (Join-Path $buildTools 'zipalign.exe') @('-c', '-P', '16', '4', $output)
    Get-Item -LiteralPath $output
} finally {
    Pop-Location
}
