# HoloGram Legacy — Native Android 4.1+ Telegram Client (ARMv7 + ARMv8)

HoloGram is a lean, Holo-themed Telegram client for old Android devices. It uses only the Android framework (no AppCompat, AndroidX, or Kotlin runtime), ships as a single DEX, and supports Android 4.1+ (API 16).

## Features

- **Pure Android 4.1+ Holo UI**: No AppCompat, AndroidX, or Kotlin runtime; single DEX.
- **Holo Dark (True `#000000` AMOLED)** & **Holo White** theme toggle, plus Late Holo (KitKat) and gradient options.
- **Snapdragon S3 / ARMv7-A**: NEON-compiled native libraries, bounded message and bitmap caches, and thumbnails loaded as needed.
- **Native ABIs**: `armeabi-v7a` on Android 4.1+, plus `arm64-v8a` on Android 5.0+, including 16 KB page-size alignment for the 64-bit libraries.
- **Multi-photo albums**: Incoming albums display as a grouped grid; tap any photo to open the album viewer with prev/next navigation, captions, downloads and saving. Attach → **Photos (select one or more)** opens a custom in-app multi-select gallery picker that works on Android 4.1+ and sends up to 10 photos as one Telegram album.
- **Clickable spoilers**: `||spoiler||` text is masked until tapped, in messages, captions and rich posts; spoilers can be composed from the `Aa` formatting bar or by typing `||...||`.
- **Polls**: Regular polls, quizzes, multiple-choice voting, live results, retract/close; poll cards use a readable screen-aware width so questions, options and results are always visible.
- **Bot keyboards**: Inline bot buttons stay attached to the message bubble and follow its width when a bot edits the message.
- **Telegram-style settings**: Account, Privacy & Security (server privacy rules, blocked users, active sessions, local app passcode, protected-content bypass), Notifications & Sounds, Data & Storage (auto-download presets, TDLib storage stats/optimizer, photo cache and RAM limits), Chat Settings (text size, Enter-to-send, gallery saving), Devices, Stickers & Emoji, Language, Telegram Premium status/client-side feature pack, Advanced & About.
- **Telegram Premium**: Shows the account's real Premium status from Telegram and includes a client-side HoloGram feature pack (spoilers, albums, custom gallery picker, premium emoji/sticker rendering when files are available, protected-content bypass, view-once preservation, app passcode, extended settings). Server-enforced Premium limits (larger uploads, faster downloads, subscriber-only sending) still require an official Telegram Premium subscription.
- **Chat folders, Music player, Profiles, Telescope round video, Polls/Quizzes, Rich HTML posts, Downloads, Avatars/Stickers, Memory settings, In-App Authorization, WARP/SOCKS5/MTProto, Standalone notifications**.

## Build the APK on Windows with one script

Requirements:

- Windows 10/11 x64
- Windows PowerShell 5.1+ (or PowerShell 7)
- Internet connection for the first build
- About 5 GB of free disk space

From the repository folder, run:

```powershell
.\build.ps1
```

If PowerShell blocks local scripts, run:

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

`build.ps1` sets up the complete build environment automatically and reproduces the same toolchain every time:

- **Java 17** — uses an existing Eclipse Temurin/Oracle/Microsoft/Zulu JDK 17 if present, otherwise downloads portable Eclipse Temurin 17 into `.hologram-toolchain\jdk-17`.
- **Gradle 7.6.4** — through the included Gradle wrapper (`gradlew.bat`, `gradle\wrapper\gradle-wrapper.jar`); the distribution is downloaded and cached on the first build.
- **Android SDK** — locates an existing SDK (`ANDROID_HOME`, `ANDROID_SDK_ROOT`, `C:\Android`, `%LOCALAPPDATA%\Android\Sdk`) or installs a portable one under `.hologram-toolchain\android-sdk`. Downloads Android command-line tools and installs `platforms;android-30`, `build-tools;30.0.3`, `ndk;21.4.7075529` (NDK r21e), and `cmake;3.18.1`.
- **TDLib 1.8.72** — unless valid libraries already exist in `app\libs\`, downloads pinned SHA-256-verified `libtdjson.so` files for `armeabi-v7a` and `arm64-v8a` from the repository's `native-deps` release.
- **Signing** — creates `%USERPROFILE%\.android\debug.keystore` if missing (v1 + v2 signing for Android 4.1 compatibility) and writes `sdk.dir` into the gitignored `local.properties`.
- **Native JNI libraries** — compiles `libtdjni.so` (TDLib JNI + Exteria auth + media) and `libwarp_jni.so` (WARP/WireGuard/lwIP) for both ABIs with CMake/NDK. Pinned, SHA-256-verified archives of Opus 1.5.2, rlottie, lwIP and wireguard-lwip are fetched on the first build.
- **Verification** — checks the APK contains exactly `armeabi-v7a` and `arm64-v8a` with `libtdjson.so`, `libtdjni.so` and `libwarp_jni.so`, verifies `minSdkVersion` 16 (Android 4.1), and runs `apksigner verify`.

Output:

```
dist\HoloGram-universal-release.apk
```

### Provide Telegram API credentials — main method: `local.properties`

The most convenient and recommended way to provide `TG_API_ID` and `TG_API_HASH` is a local `local.properties` file in the project root (next to `build.gradle` and `build.ps1`):

`C:\path\to\hologram-legacy\local.properties` (next to `build.gradle` and `build.ps1`)

```properties
TG_API_ID=1234567
TG_API_HASH=0123456789abcdef0123456789abcdef
```

Replace the example values with the `api_id` and `api_hash` from <https://my.telegram.org> → API development tools. Keep the numbers/letters exact: `TG_API_ID` is numeric and `TG_API_HASH` is a 32-character hexadecimal string.

- `local.properties` and `sdk.dir=...` are automatically **gitignored** and are never published.
- `build.ps1` preserves your `TG_API_ID` and `TG_API_HASH` lines while updating `sdk.dir` for your Android SDK path.
- `app/build.gradle` reads the credentials from `local.properties` automatically for every Gradle build, so you only enter them once.
- Never commit real API credentials to git or share the file.

The two alternatives also work if you prefer not to keep a file:

```powershell
# Command-line arguments
.\build.ps1 -ApiId 1234567 -ApiHash 0123456789abcdef0123456789abcdef

# Or environment variables
$env:TG_API_ID = "1234567"
$env:TG_API_HASH = "0123456789abcdef0123456789abcdef"
.\build.ps1
```

Without credentials the APK still builds, but Telegram sign-in will fail. `build.ps1` prints a warning in that case.

### Options

| Option | Effect |
| --- | --- |
| `-Debug` | Build the debug variant to `dist\HoloGram-universal-debug.apk`. |
| `-Clean` | Run `:app:clean` before assembling. |
| `-Offline` | Pass `--offline` to Gradle (uses the existing Gradle cache). |
| `-ApiId <id> -ApiHash <hash>` | Provide Telegram API credentials without a file. |
| `-AndroidSdk <dir>` | Use a specific Android SDK location (created if needed). |
| `-JdkDir <dir>` | Use a specific JDK 17 location. |
| `-TdlibDir <dir>` | Copy `<abi>\libtdjson.so` from a local directory instead of downloading. |

`.hologram-toolchain/`, `local.properties`, `app/libs/`, `dist/`, and build outputs are gitignored. Delete `.hologram-toolchain/` to force a fresh toolchain setup.

## Choosing how to get TDLib (`libtdjson.so`)

HoloGram needs TDLib **1.8.72** prebuilt for `armeabi-v7a` and `arm64-v8a` before Gradle can compile the JNI libraries. There are two supported ways.

### Option A — use the prebuilt TDLib (default, automatic)

Do nothing extra. `build.ps1` checks `app\libs\<abi>\libtdjson.so`; if missing or invalid it downloads the pinned libraries from the [`native-deps` release](https://github.com/mostly-jd/HoloGram-legacy/releases/tag/native-deps):

| File | ABI | SHA-256 |
| --- | --- | --- |
| `libtdjson-armeabi-v7a.so` | `armeabi-v7a` (Android 4.1+) | `035e1995fd01f565dfc081e492f8f951a077e2e070623f3bc9ffec58945abd72` |
| `libtdjson-arm64-v8a.so` | `arm64-v8a` (Android 5.0+) | `227c582d4407e2eaf29944d06313b7ab001844eb799fc183bb8f3407d1dcbb11` |

The script verifies the ELF machine type and downloads into `app\libs\<abi>\libtdjson.so` with a matching `tdlib.revision` file. You can also download those two files manually and place them at:

```
app\libs\armeabi-v7a\libtdjson.so
app\libs\arm64-v8a\libtdjson.so
```

or copy the ABI folders from the `HoloGram-TDLib` GitHub Actions artifact / any directory and pass `.\build.ps1 -TdlibDir <directory-containing-abi-folders>`.

### Option B — build TDLib yourself from source

Use this if you want to audit or modify the OpenSSL/TDLib build. `scripts\build-tdlib.sh` cross-compiles **OpenSSL 1.1.1w + TDLib 1.8.72** (commit `13dc0eb1222c037858df722cb0141ec436bb23b2`) with the NDK r21e toolchain. It is a bash script and runs on **Linux, macOS, or WSL** (on Windows install WSL with `wsl --install` and run the commands inside Ubuntu).

1. Install WSL dependencies (Ubuntu example):

   ```bash
   sudo apt-get update
   sudo apt-get install -y git curl cmake ninja-build gperf make python3 unzip zip \
       libssl-dev zlib1g-dev openjdk-17-jdk
   ```

2. Install the Android SDK command-line tools and the exact NDK/CMake versions in WSL:

   ```bash
   export ANDROID_HOME="$HOME/android-sdk"
   mkdir -p "$ANDROID_HOME/cmdline-tools"
   curl -fsSL https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip -o /tmp/cmdline-tools.zip
   unzip -qo /tmp/cmdline-tools.zip -d /tmp/cmdline-unpack
   rm -rf "$ANDROID_HOME/cmdline-tools/latest"
   mv /tmp/cmdline-unpack/cmdline-tools "$ANDROID_HOME/cmdline-tools/latest"
   export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
   yes | sdkmanager --sdk_root="$ANDROID_HOME" --licenses > /dev/null 2>&1 || true
   sdkmanager --sdk_root="$ANDROID_HOME" "ndk;21.4.7075529" "cmake;3.18.1"
   export ANDROID_NDK_ROOT="$ANDROID_HOME/ndk/21.4.7075529"
   ```

3. From the **project directory** (in WSL your Windows folder is under `/mnt/c/...`), build both ARM ABIs:

   ```bash
   cd /mnt/c/path/to/hologram-legacy
   bash scripts/build-tdlib.sh armeabi-v7a arm64-v8a
   ```

   - The script downloads OpenSSL 1.1.1w (SHA-256 verified), fetches the pinned TDLib commit, runs TDLib's host `prepare_cross_compiling` step, then cross-compiles OpenSSL and TDLib for each ABI.
   - Outputs: `app/libs/armeabi-v7a/libtdjson.so`, `app/libs/arm64-v8a/libtdjson.so`, and `tdlib.revision` in each folder. The 64-bit library is linked with 16 KB page-size alignment.
   - Useful environment variables: `HOLO_NATIVE_JOBS=2` limits parallel compile jobs on low-RAM machines; `ANDROID_NDK_ROOT=/path/to/ndk/21.4.7075529` overrides SDK detection.
   - Rebuild from scratch with `bash scripts/build-tdlib.sh --force armeabi-v7a arm64-v8a` (pass `--force` first).
   - If scripts are on a Windows drive and lose executable bits, run `sed -i 's/\r$//' scripts/*.sh` (or `dos2unix scripts/*.sh`) first.

4. Back in Windows PowerShell, build the APK:

   ```powershell
   .\build.ps1
   ```

   Since valid TDLib libraries already exist in `app\libs\`, `build.ps1` skips the prebuilt download and uses the libraries you compiled (it still verifies the ELF machine type). If you keep the compiled libraries somewhere else, pass `.\build.ps1 -TdlibDir <dir>`.

> The `scripts/build-tdlib.sh` approach also works in GitHub Actions; `.github/workflows/build-apk.yml` uses it to build the native libraries and universal APK on Ubuntu.

## GitHub Actions and other platforms

The workflow in `.github/workflows/build-apk.yml` builds the TDLib libraries and the universal ARMv7 + ARMv8 APK on Ubuntu. It also exposes a workflow-dispatch input to prepare only the TDLib libraries (`HoloGram-TDLib` artifact).

For APK signing on CI, add `TG_API_ID` and `TG_API_HASH` as repository Actions secrets. For local Windows builds, prefer the `local.properties` method described above.

Host protocol and MP4 tests can be run without an Android build:

```bash
bash tests/run-host.sh /path/to/android-json.jar
```

For example, get the `android-json` JAR from `com.vaadin.external.google:android-json:0.0.20131108.vaadin1`.
