#requires -Version 5.1
<#
.SYNOPSIS
    One-script build of the HoloGram Android 4.1+ (API 16) APK for ARMv7 and ARMv8.

.DESCRIPTION
    Sets up everything needed for a reproducible local Windows build:
      * Eclipse Temurin JDK 17 (downloaded into .hologram-toolchain if missing)
      * Gradle 7.6.4 through the included Gradle wrapper
      * Android SDK command-line tools, platform 30, build-tools 30.0.3,
        NDK r21e (21.4.7075529) and CMake 3.18.1
      * Pinned, SHA-256-verified TDLib 1.8.72 libraries for armeabi-v7a and arm64-v8a
      * Debug signing keystore and local.properties
      * Native build of libtdjni.so and libwarp_jni.so, plus the universal APK

    Output:
      dist\HoloGram-universal-release.apk  (or -debug)

.PARAMETER Debug
    Build the debug variant instead of release.

.PARAMETER Clean
    Run :app:clean before assembling.

.PARAMETER Offline
    Pass --offline to Gradle (requires an existing Gradle dependency cache).

.PARAMETER ApiId
    Telegram API ID from https://my.telegram.org (optional).

.PARAMETER ApiHash
    Telegram API hash from https://my.telegram.org (optional).

.PARAMETER AndroidSdk
    Use a specific Android SDK directory (default: existing SDK or .hologram-toolchain\android-sdk).

.PARAMETER JdkDir
    Use a specific JDK 17 directory (default: existing JDK 17 or .hologram-toolchain\jdk-17).

.PARAMETER TdlibDir
    Optional directory containing <abi>\libtdjson.so files to copy if app\libs is empty.

.EXAMPLE
    .\build.ps1

.EXAMPLE
    .\build.ps1 -ApiId 123456 -ApiHash 0123456789abcdef0123456789abcdef

.EXAMPLE
    .\build.ps1 -Debug -Clean
#>
param(
    [switch]$Debug,
    [switch]$Clean,
    [switch]$Offline,
    [string]$ApiId = "",
    [string]$ApiHash = "",
    [string]$AndroidSdk = "",
    [string]$JdkDir = "",
    [string]$TdlibDir = ""
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

# Keep the window usable on older Windows PowerShell hosts.
try { [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12 } catch {}

$script:Root = Split-Path -Parent $MyInvocation.MyCommand.Path
if (-not $script:Root) { $script:Root = (Get-Location).Path }
$script:ToolsDir = Join-Path $script:Root ".hologram-toolchain"

# Versions pinned in app/build.gradle and gradle-wrapper.properties.
$script:JdkMajor = 17
$script:CompileSdk = "30"
$script:BuildTools = "30.0.3"
$script:NdkVersion = "21.4.7075529"
$script:CmakeVersion = "3.18.1"
$script:GradleVersion = "7.6.4"
$script:Abis = @("armeabi-v7a", "arm64-v8a")

$script:TdlibRevision = "13dc0eb1222c037858df722cb0141ec436bb23b2-cf3098950cb4d853ad95c0841f1f9c6d3dc102dccfcacd521d93925208b76ac8-r21e-16k"
$script:TdlibUrls = @{
    "armeabi-v7a" = "https://github.com/mostly-jd/HoloGram-legacy/releases/download/native-deps/libtdjson-armeabi-v7a.so"
    "arm64-v8a"   = "https://github.com/mostly-jd/HoloGram-legacy/releases/download/native-deps/libtdjson-arm64-v8a.so"
}
$script:TdlibSha256 = @{
    "armeabi-v7a" = "035e1995fd01f565dfc081e492f8f951a077e2e070623f3bc9ffec58945abd72"
    "arm64-v8a"   = "227c582d4407e2eaf29944d06313b7ab001844eb799fc183bb8f3407d1dcbb11"
}
$script:JdkUrl = "https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse?project=jdk"
$script:CmdlineToolsUrl = "https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip"

function Write-Step {
    param([string]$Message)
    Write-Host "`n==> $Message" -ForegroundColor Cyan
}

function Write-Warn {
    param([string]$Message)
    Write-Host "WARNING: $Message" -ForegroundColor Yellow
}

function Fail {
    param([string]$Message)
    Write-Host "`nERROR: $Message" -ForegroundColor Red
    exit 1
}

function Add-PathEntry {
    param([string]$PathEntry)
    if (-not $PathEntry) { return }
    $parts = @($env:Path -split ';')
    if ($parts -notcontains $PathEntry) {
        $env:Path = "$PathEntry;$env:Path"
    }
}

function Get-RemoteFile {
    param(
        [string]$Uri,
        [string]$Destination,
        [string]$Sha256 = ""
    )
    $dir = Split-Path -Parent $Destination
    if (-not (Test-Path -LiteralPath $dir)) {
        New-Item -ItemType Directory -Force -Path $dir | Out-Null
    }
    if (Test-Path -LiteralPath $Destination -PathType Leaf) {
        if (-not $Sha256) { return }
        $existingHash = (Get-FileHash -LiteralPath $Destination -Algorithm SHA256).Hash.ToLowerInvariant()
        if ($existingHash -eq $Sha256.ToLowerInvariant()) { return }
    }

    $tempFile = "$Destination.download"
    if (Test-Path -LiteralPath $tempFile) { Remove-Item -LiteralPath $tempFile -Force }
    $oldProgress = $ProgressPreference
    $ProgressPreference = "SilentlyContinue"
    try {
        $downloaded = $false
        for ($attempt = 1; $attempt -le 3; $attempt++) {
            try {
                Write-Host "  Downloading: $Uri"
                Invoke-WebRequest -Uri $Uri -OutFile $tempFile -UseBasicParsing `
                    -Headers @{ "User-Agent" = "HoloGram-build" } -ErrorAction Stop
                $downloaded = $true
                break
            } catch {
                if ($attempt -eq 3) { throw }
                Write-Warn "Download attempt $attempt/3 failed: $($_.Exception.Message)"
                Start-Sleep -Seconds 2
            }
        }
        if (-not $downloaded) { Fail "Could not download $Uri" }
    } finally {
        $ProgressPreference = $oldProgress
    }

    if ($Sha256) {
        $actual = (Get-FileHash -LiteralPath $tempFile -Algorithm SHA256).Hash.ToLowerInvariant()
        if ($actual -ne $Sha256.ToLowerInvariant()) {
            Remove-Item -LiteralPath $tempFile -Force -ErrorAction SilentlyContinue
            Fail "SHA-256 mismatch for $Uri (expected $Sha256, got $actual)."
        }
    }
    Move-Item -LiteralPath $tempFile -Destination $Destination -Force
}

function Expand-ZipArchive {
    param(
        [string]$ZipPath,
        [string]$Destination
    )
    if (Test-Path -LiteralPath $Destination) {
        Remove-Item -LiteralPath $Destination -Recurse -Force
    }
    New-Item -ItemType Directory -Force -Path $Destination | Out-Null
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    [IO.Compression.ZipFile]::ExtractToDirectory($ZipPath, $Destination)
}

function Get-JavaMajorVersion {
    param([string]$JavaExe)
    $oldEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $lines = @(& $JavaExe -version 2>&1 | ForEach-Object { $_.ToString() })
    } catch {
        return $null
    } finally {
        $ErrorActionPreference = $oldEap
    }
    $line = $lines | Where-Object { $_ -match 'version' } | Select-Object -First 1
    if (-not $line) { $line = $lines | Select-Object -First 1 }
    if ($line -and $line -match 'version "(\d+)(?:\.(\d+))?') {
        if ($Matches[1] -eq "1") { return [int]$Matches[2] }
        return [int]$Matches[1]
    }
    return $null
}

function Resolve-Jdk {
    param([string]$Preferred = "")
    $candidates = New-Object System.Collections.Generic.List[string]
    if ($Preferred) { $candidates.Add($Preferred) }
    if ($env:JAVA_HOME) { $candidates.Add($env:JAVA_HOME) }
    $candidates.Add((Join-Path $script:ToolsDir "jdk-17"))
    foreach ($pattern in @(
        "C:\Program Files\Eclipse Adoptium\jdk-17*",
        "C:\Program Files\Java\jdk-17*",
        "C:\Program Files\Microsoft\jdk-17*",
        "C:\Program Files\Zulu\zulu-17*"
    )) {
        foreach ($d in @(Get-ChildItem -Path $pattern -ErrorAction SilentlyContinue | Where-Object { $_.PSIsContainer })) {
            $candidates.Add($d.FullName)
        }
    }
    $javacCmd = Get-Command javac.exe -ErrorAction SilentlyContinue
    if ($javacCmd) {
        $candidates.Add((Split-Path -Parent (Split-Path -Parent $javacCmd.Source)))
    }

    foreach ($candidate in $candidates) {
        if (-not $candidate) { continue }
        $path = [Environment]::ExpandEnvironmentVariables($candidate.Trim().Trim('"'))
        $javaExe = Join-Path $path "bin\java.exe"
        $javacExe = Join-Path $path "bin\javac.exe"
        if ((Test-Path -LiteralPath $javaExe -PathType Leaf) -and (Test-Path -LiteralPath $javacExe -PathType Leaf)) {
            $major = Get-JavaMajorVersion $javaExe
            if ($major -eq $script:JdkMajor) { return $path }
        }
    }
    return $null
}

function Ensure-Jdk {
    Write-Step "Setting up Java $($script:JdkMajor)"
    $jdk = Resolve-Jdk $JdkDir
    if (-not $jdk) {
        $localJdk = Join-Path $script:ToolsDir "jdk-17"
        $jdk = Resolve-Jdk $localJdk
        if (-not $jdk) {
            Write-Host "  JDK $($script:JdkMajor) not found; downloading Eclipse Temurin $($script:JdkMajor)..."
            $zip = Join-Path $script:ToolsDir "jdk-17.zip"
            Get-RemoteFile -Uri $script:JdkUrl -Destination $zip
            $unpack = Join-Path $script:ToolsDir "jdk-17-unpack"
            Expand-ZipArchive -ZipPath $zip -Destination $unpack
            $inner = @(Get-ChildItem -LiteralPath $unpack -ErrorAction SilentlyContinue | Where-Object { $_.PSIsContainer } | Select-Object -First 1)
            if ($inner.Count -eq 0) { Fail "Unexpected JDK archive layout." }
            if (Test-Path -LiteralPath $localJdk) { Remove-Item -LiteralPath $localJdk -Recurse -Force }
            Move-Item -LiteralPath $inner[0].FullName -Destination $localJdk
            Remove-Item -LiteralPath $unpack -Recurse -Force -ErrorAction SilentlyContinue
            Remove-Item -LiteralPath $zip -Force -ErrorAction SilentlyContinue
            $jdk = Resolve-Jdk $localJdk
        }
        if (-not $jdk) { Fail "Could not set up JDK $($script:JdkMajor)." }
    }

    $env:JAVA_HOME = $jdk
    $jdkBin = Join-Path $jdk "bin"
    Add-PathEntry $jdkBin
    $javaExe = Join-Path $jdkBin "java.exe"
    $oldEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    $versionLine = @(& $javaExe -version 2>&1 | ForEach-Object { $_.ToString() } | Where-Object { $_ -match '\S' } | Select-Object -First 1)
    $ErrorActionPreference = $oldEap
    Write-Host "  JAVA_HOME=$jdk"
    if ($versionLine.Count -gt 0) { Write-Host "  $($versionLine[0])" }
}

function Resolve-AndroidSdk {
    param([string]$Preferred = "")
    if ($Preferred) {
        return [Environment]::ExpandEnvironmentVariables($Preferred.Trim().Trim('"'))
    }
    $candidates = @()
    if ($env:ANDROID_HOME) { $candidates += $env:ANDROID_HOME }
    if ($env:ANDROID_SDK_ROOT) { $candidates += $env:ANDROID_SDK_ROOT }
    $candidates += @(
        "C:\Android",
        (Join-Path $env:LOCALAPPDATA "Android\Sdk"),
        (Join-Path $env:USERPROFILE "AppData\Local\Android\Sdk")
    )
    foreach ($candidate in $candidates) {
        if (-not $candidate) { continue }
        $path = [Environment]::ExpandEnvironmentVariables($candidate.Trim().Trim('"'))
        if (Test-Path -LiteralPath $path -PathType Container) {
            if ((Test-Path -LiteralPath (Join-Path $path "platforms")) -or
                (Test-Path -LiteralPath (Join-Path $path "cmdline-tools")) -or
                (Test-Path -LiteralPath (Join-Path $path "build-tools"))) {
                return $path
            }
        }
    }
    return (Join-Path $script:ToolsDir "android-sdk")
}

function Find-SdkManager {
    param([string]$Sdk)
    foreach ($relative in @("cmdline-tools\latest\bin\sdkmanager.bat", "tools\bin\sdkmanager.bat")) {
        $candidate = Join-Path $Sdk $relative
        if (Test-Path -LiteralPath $candidate -PathType Leaf) { return $candidate }
    }
    $cmdlineRoot = Join-Path $Sdk "cmdline-tools"
    if (Test-Path -LiteralPath $cmdlineRoot) {
        $found = Get-ChildItem -LiteralPath $cmdlineRoot -Recurse -Filter "sdkmanager.bat" -ErrorAction SilentlyContinue |
            Where-Object { (-not $_.PSIsContainer) -and ($_.Directory.Name -eq "bin") } | Select-Object -First 1
        if ($found) { return $found.FullName }
    }
    return $null
}

function Invoke-SdkManager {
    param(
        [string]$SdkManager,
        [string]$Sdk,
        [string[]]$SdkArgs = @()
    )
    $allArgs = @("--sdk_root=$Sdk") + $SdkArgs
    $oldEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        & $SdkManager @allArgs
        return $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $oldEap
    }
}

function Ensure-AndroidSdk {
    Write-Step "Setting up Android SDK"
    $sdk = Resolve-AndroidSdk $AndroidSdk
    if (-not (Test-Path -LiteralPath $sdk)) {
        New-Item -ItemType Directory -Force -Path $sdk | Out-Null
    }
    $env:ANDROID_HOME = $sdk
    $env:ANDROID_SDK_ROOT = $sdk
    Write-Host "  ANDROID_HOME=$sdk"

    $sdkManager = Find-SdkManager $sdk
    if (-not $sdkManager) {
        Write-Host "  Android command-line tools not found; downloading..."
        $zip = Join-Path $script:ToolsDir "commandlinetools-win.zip"
        Get-RemoteFile -Uri $script:CmdlineToolsUrl -Destination $zip
        $unpack = Join-Path $script:ToolsDir "commandlinetools-unpack"
        Expand-ZipArchive -ZipPath $zip -Destination $unpack
        $inner = Join-Path $unpack "cmdline-tools"
        if (-not (Test-Path -LiteralPath $inner -PathType Container)) {
            $innerDir = @(Get-ChildItem -LiteralPath $unpack -ErrorAction SilentlyContinue | Where-Object { $_.PSIsContainer } | Select-Object -First 1)
            if ($innerDir.Count -eq 0) { Fail "Unexpected Android command-line tools archive layout." }
            $inner = $innerDir[0].FullName
        }
        $target = Join-Path $sdk "cmdline-tools\latest"
        if (Test-Path -LiteralPath $target) { Remove-Item -LiteralPath $target -Recurse -Force }
        New-Item -ItemType Directory -Force -Path (Split-Path -Parent $target) | Out-Null
        Move-Item -LiteralPath $inner -Destination $target
        Remove-Item -LiteralPath $unpack -Recurse -Force -ErrorAction SilentlyContinue
        Remove-Item -LiteralPath $zip -Force -ErrorAction SilentlyContinue
        $sdkManager = Join-Path $target "bin\sdkmanager.bat"
        if (-not (Test-Path -LiteralPath $sdkManager)) { Fail "sdkmanager.bat was not installed correctly." }
    }
    Add-PathEntry (Split-Path -Parent $sdkManager)

    $required = @(
        @{ Path = "platforms\android-$($script:CompileSdk)"; Id = "platforms;android-$($script:CompileSdk)" },
        @{ Path = "build-tools\$($script:BuildTools)"; Id = "build-tools;$($script:BuildTools)" },
        @{ Path = "ndk\$($script:NdkVersion)"; Id = "ndk;$($script:NdkVersion)" },
        @{ Path = "cmake\$($script:CmakeVersion)"; Id = "cmake;$($script:CmakeVersion)" }
    )
    $missing = @($required | Where-Object { -not (Test-Path -LiteralPath (Join-Path $sdk $_.Path)) })

    if ($missing.Count -gt 0) {
        $licenseFile = Join-Path $script:ToolsDir "android-licenses.txt"
        New-Item -ItemType Directory -Force -Path $script:ToolsDir | Out-Null
        $yes = (1..100 | ForEach-Object { "y" }) -join "`n"
        Set-Content -LiteralPath $licenseFile -Value ($yes + "`n") -Encoding ASCII -NoNewline
        $oldEap = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        & cmd.exe /c "`"$sdkManager`" --sdk_root=`"$sdk`" --licenses < `"$licenseFile`"" | Out-Null
        $ErrorActionPreference = $oldEap
        Remove-Item -LiteralPath $licenseFile -Force -ErrorAction SilentlyContinue

        $ids = @($missing | ForEach-Object { $_.Id })
        Write-Host "  Installing: $($ids -join ', ')"
        $code = Invoke-SdkManager -SdkManager $sdkManager -Sdk $sdk -SdkArgs $ids
        if ($code -ne 0) { Fail "sdkmanager failed with exit code $code." }
        foreach ($item in $missing) {
            if (-not (Test-Path -LiteralPath (Join-Path $sdk $item.Path))) {
                Fail "Android SDK component is still missing: $($item.Id)"
            }
        }
    }

    $platformTools = Join-Path $sdk "platform-tools"
    if (Test-Path -LiteralPath $platformTools) { Add-PathEntry $platformTools }
    foreach ($item in $required) {
        Write-Host "  $($item.Id): OK"
    }
}

function Update-LocalProperties {
    param(
        [string]$Sdk,
        [string]$LocalPropsPath
    )
    $sdkLine = "sdk.dir=" + ($Sdk -replace '\\', '\\')
    $lines = @()
    if (Test-Path -LiteralPath $LocalPropsPath) {
        $lines = @(Get-Content -LiteralPath $LocalPropsPath -ErrorAction SilentlyContinue)
    }
    $found = $false
    $out = @()
    foreach ($line in $lines) {
        if ($line -match '^\s*sdk\.dir\s*=') {
            if (-not $found) {
                $found = $true
                $out += $sdkLine
            }
        } else {
            $out += $line
        }
    }
    if (-not $found) { $out += $sdkLine }
    Set-Content -LiteralPath $LocalPropsPath -Encoding ASCII -Value $out
}

function Resolve-TelegramCredentials {
    param([string]$LocalPropsPath)
    Write-Step "Checking Telegram API credentials"
    $id = ""
    $hash = ""
    if ($ApiId) { $id = $ApiId } elseif ($env:TG_API_ID) { $id = $env:TG_API_ID }
    if ($ApiHash) { $hash = $ApiHash } elseif ($env:TG_API_HASH) { $hash = $env:TG_API_HASH }

    if ((-not $id -or -not $hash) -and (Test-Path -LiteralPath $LocalPropsPath)) {
        if (-not $id) {
            $m = Select-String -LiteralPath $LocalPropsPath -Pattern '^\s*TG_API_ID\s*=\s*(.+?)\s*$' | Select-Object -First 1
            if ($m) { $id = $m.Matches[0].Groups[1].Value.Trim() }
        }
        if (-not $hash) {
            $m = Select-String -LiteralPath $LocalPropsPath -Pattern '^\s*TG_API_HASH\s*=\s*(.+?)\s*$' | Select-Object -First 1
            if ($m) { $hash = $m.Matches[0].Groups[1].Value.Trim() }
        }
    }

    $id = "$id".Trim()
    $hash = "$hash".Trim()
    if ($id -and $id -ne "0" -and $hash) {
        if ($id -notmatch '^\d{1,10}$') { Fail "TG_API_ID must be a numeric ID from my.telegram.org." }
        if ($hash -notmatch '^[0-9a-fA-F]{32}$') { Fail "TG_API_HASH must be a 32-character hexadecimal hash from my.telegram.org." }
        $env:TG_API_ID = $id
        $env:TG_API_HASH = $hash
        Write-Host "  TG_API_ID / TG_API_HASH: provided"
    } else {
        $env:TG_API_ID = "0"
        $env:TG_API_HASH = ""
        Write-Warn "TG_API_ID / TG_API_HASH are not set; the APK will build, but Telegram login will fail."
        Write-Warn "Pass -ApiId <id> -ApiHash <hash>, set the environment variables, or add them to local.properties."
    }
}

function Get-ElfMachine {
    param(
        [string]$ReadElf,
        [string]$File
    )
    $oldEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $output = @(& $ReadElf -h $File 2>&1 | ForEach-Object { $_.ToString() })
        $code = $LASTEXITCODE
    } catch {
        return $null
    } finally {
        $ErrorActionPreference = $oldEap
    }
    if ($code -ne 0) { return $null }
    foreach ($line in $output) {
        if ($line -match '^\s*Machine:\s*(.+?)\s*$') { return $Matches[1] }
    }
    return $null
}

function Ensure-Tdlib {
    Write-Step "Checking TDLib native libraries"
    $readElf = Join-Path $env:ANDROID_HOME "ndk\$($script:NdkVersion)\toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-readelf.exe"
    if (-not (Test-Path -LiteralPath $readElf -PathType Leaf)) {
        Fail "llvm-readelf.exe not found at $readElf"
    }

    foreach ($abi in $script:Abis) {
        $targetDir = Join-Path $script:Root "app\libs\$abi"
        $target = Join-Path $targetDir "libtdjson.so"
        $expectedMachine = if ($abi -eq "arm64-v8a") { "AArch64" } else { "ARM" }
        $valid = $false

        if (Test-Path -LiteralPath $target -PathType Leaf) {
            $machine = Get-ElfMachine -ReadElf $readElf -File $target
            if ($machine -eq $expectedMachine) {
                $valid = $true
            } else {
                Write-Warn "Ignoring invalid app\libs\$abi\libtdjson.so (ELF machine: $machine)."
            }
        }

        if (-not $valid -and $TdlibDir) {
            $candidate = Join-Path $TdlibDir "$abi\libtdjson.so"
            if (Test-Path -LiteralPath $candidate -PathType Leaf) {
                New-Item -ItemType Directory -Force -Path $targetDir | Out-Null
                Copy-Item -LiteralPath $candidate -Destination $target -Force
                if ((Get-ElfMachine -ReadElf $readElf -File $target) -eq $expectedMachine) { $valid = $true }
            }
        }

        if (-not $valid) {
            Write-Host "  Downloading pinned TDLib 1.8.72 for $abi..."
            Get-RemoteFile -Uri $script:TdlibUrls[$abi] -Destination $target -Sha256 $script:TdlibSha256[$abi]
            $machine = Get-ElfMachine -ReadElf $readElf -File $target
            if ($machine -ne $expectedMachine) {
                Remove-Item -LiteralPath $target -Force -ErrorAction SilentlyContinue
                Fail "Downloaded libtdjson.so for $abi is not for $expectedMachine (machine: $machine)."
            }
        }

        if (-not (Test-Path -LiteralPath $targetDir)) {
            New-Item -ItemType Directory -Force -Path $targetDir | Out-Null
        }
        Set-Content -LiteralPath (Join-Path $targetDir "tdlib.revision") -Encoding ASCII -Value $script:TdlibRevision
        Write-Host "  $abi : $((Get-Item -LiteralPath $target).Length) bytes (TDLib 1.8.72)"
    }
}

function Ensure-DebugKeystore {
    Write-Step "Checking debug signing keystore"
    $keystoreDir = Join-Path $env:USERPROFILE ".android"
    $keystore = Join-Path $keystoreDir "debug.keystore"
    if (-not (Test-Path -LiteralPath $keystore -PathType Leaf)) {
        New-Item -ItemType Directory -Force -Path $keystoreDir | Out-Null
        $keytool = Join-Path $env:JAVA_HOME "bin\keytool.exe"
        $keyArgs = @(
            "-genkeypair", "-v", "-keystore", $keystore,
            "-storepass", "android", "-alias", "androiddebugkey",
            "-keypass", "android", "-keyalg", "RSA", "-keysize", "2048",
            "-validity", "10000", "-dname", "CN=Android Debug,O=Android,C=US"
        )
        $oldEap = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        & $keytool @keyArgs
        $code = $LASTEXITCODE
        $ErrorActionPreference = $oldEap
        if ($code -ne 0) { Fail "keytool failed to create the debug keystore." }
        Write-Host "  Generated $keystore"
    } else {
        Write-Host "  Using existing $keystore"
    }
}

function Test-ApkOutput {
    param(
        [string]$Apk,
        [string]$Sdk
    )
    Write-Step "Verifying universal APK"
    if (-not (Test-Path -LiteralPath $Apk -PathType Leaf)) {
        Fail "Expected APK not found: $Apk"
    }

    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $archive = [IO.Compression.ZipFile]::OpenRead($Apk)
    try {
        $packagedAbis = @($archive.Entries | ForEach-Object {
            if ($_.FullName -match '^lib/([^/]+)/[^/]+\.so$') { $Matches[1] }
        } | Sort-Object -Unique)
        $expectedAbis = @($script:Abis | Sort-Object)
        if (($packagedAbis -join ",") -ne ($expectedAbis -join ",")) {
            throw "Expected ABIs $($expectedAbis -join ', '); APK contains $($packagedAbis -join ', ')."
        }
        foreach ($abi in $script:Abis) {
            foreach ($name in @("libtdjson.so", "libtdjni.so", "libwarp_jni.so")) {
                $entry = $archive.GetEntry("lib/$abi/$name")
                if (-not $entry -or $entry.Length -eq 0) {
                    throw "APK is missing lib/$abi/$name."
                }
            }
        }
    } finally {
        $archive.Dispose()
    }
    Write-Host "  ABIs: $($script:Abis -join ', ') (tdjson, tdjni, warp_jni)"

    $aapt = Join-Path $Sdk "build-tools\$($script:BuildTools)\aapt.exe"
    $oldEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    $badging = @(& $aapt dump badging $Apk 2>&1 | ForEach-Object { $_.ToString() })
    $ErrorActionPreference = $oldEap
    $minSdkLine = $badging | Where-Object { $_ -match "^sdkVersion:" } | Select-Object -First 1
    if (-not $minSdkLine -or $minSdkLine -notmatch "sdkVersion:'16'") {
        Fail "APK is not targeting Android 4.1+ (API 16) minimum SDK."
    }
    Write-Host "  $minSdkLine"

    $apksigner = Join-Path $Sdk "build-tools\$($script:BuildTools)\apksigner.bat"
    $oldEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    $signature = @(& $apksigner verify --verbose --min-sdk-version 16 $Apk 2>&1 | ForEach-Object { $_.ToString() })
    $code = $LASTEXITCODE
    $ErrorActionPreference = $oldEap
    if ($code -ne 0) { Fail "APK signature verification failed." }
    $signature | ForEach-Object { Write-Host "  $_" }
}

# ---------------------------------------------------------------------------
# Main
# ---------------------------------------------------------------------------
try {
    Set-Location -LiteralPath $script:Root
    Write-Host "HoloGram legacy build - Android 4.1+ (API 16), ARMv7 + ARMv8" -ForegroundColor Green
    Write-Host "Project: $script:Root"

    Ensure-Jdk
    Ensure-AndroidSdk

    $localProps = Join-Path $script:Root "local.properties"
    Update-LocalProperties -Sdk $env:ANDROID_HOME -LocalPropsPath $localProps
    Resolve-TelegramCredentials -LocalPropsPath $localProps

    # Validate Gradle wrapper and pinned Gradle version.
    $wrapperProps = Join-Path $script:Root "gradle\wrapper\gradle-wrapper.properties"
    $wrapperJar = Join-Path $script:Root "gradle\wrapper\gradle-wrapper.jar"
    $gradlew = Join-Path $script:Root "gradlew.bat"
    if (-not (Test-Path -LiteralPath $wrapperProps) -or
        -not (Test-Path -LiteralPath $wrapperJar) -or
        -not (Test-Path -LiteralPath $gradlew)) {
        Fail "Gradle wrapper files are missing (gradlew.bat, gradle\wrapper\gradle-wrapper.jar/properties)."
    }
    $wrapperText = Get-Content -LiteralPath $wrapperProps -Raw
    if ($wrapperText -notmatch "gradle-$($script:GradleVersion)-bin\.zip") {
        Fail "gradle-wrapper.properties is not pinned to Gradle $($script:GradleVersion)-bin.zip."
    }

    Ensure-DebugKeystore
    Ensure-Tdlib

    $variant = if ($Debug) { "Debug" } else { "Release" }
    $variantDir = $variant.ToLowerInvariant()
    $task = ":app:assemble$variant"
    $gradleArgs = @()
    if ($Clean) { $gradleArgs += ":app:clean" }
    $gradleArgs += $task
    $gradleArgs += "-PholoAbis=$($script:Abis -join ',')"
    $gradleArgs += "--no-daemon"
    $gradleArgs += "--stacktrace"
    if ($Offline) { $gradleArgs += "--offline" }

    Write-Step "Building with Gradle $($script:GradleVersion) ($task)"
    Write-Host "  ABIs: $($script:Abis -join ', ')"
    $oldEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    & $gradlew @gradleArgs
    $gradleCode = $LASTEXITCODE
    $ErrorActionPreference = $oldEap
    if ($gradleCode -ne 0) { Fail "Gradle build failed (exit code $gradleCode)." }

    $apk = Join-Path $script:Root "app\build\outputs\apk\$variantDir\app-$variantDir.apk"
    Test-ApkOutput -Apk $apk -Sdk $env:ANDROID_HOME

    $dist = Join-Path $script:Root "dist"
    if (-not (Test-Path -LiteralPath $dist)) {
        New-Item -ItemType Directory -Force -Path $dist | Out-Null
    }
    $output = Join-Path $dist "HoloGram-universal-$variantDir.apk"
    Copy-Item -LiteralPath $apk -Destination $output -Force

    Write-Host "`nBUILD SUCCESS" -ForegroundColor Green
    Write-Host "APK: $output"
    Write-Host "Verified ABIs: $($script:Abis -join ', ')"
    Write-Host "Min Android: 4.1 (API 16) | Native libs: TDLib 1.8.72, rlottie, Opus, lwIP/WireGuard"
    exit 0
} catch {
    Write-Host "`nBUILD FAILED: $($_.Exception.Message)" -ForegroundColor Red
    if ($_.InvocationInfo) {
        Write-Host $_.InvocationInfo.PositionMessage -ForegroundColor DarkGray
    }
    exit 1
}
