# HoloGram Legacy — Native Android 4.1+ Telegram Client (ARMv7 + ARMv8)

HoloGram is a lean, Holo-themed Telegram client for old Android devices. It uses only the Android framework (no AppCompat, AndroidX, or Kotlin runtime), ships as a single DEX, and supports Android 4.1+ (API 16).

## Features

- **Pure Android 4.1+ Holo UI**: No AppCompat, AndroidX, or Kotlin runtime; single DEX.
- **Holo Dark (True `#000000` AMOLED)** & **Holo White** theme toggle.
- **Snapdragon S3 / ARMv7-A**: NEON-compiled native libraries, bounded message and bitmap caches, and thumbnails loaded as needed.
- **Native ABIs**: `armeabi-v7a` on Android 4.1+, plus `arm64-v8a` on Android 5.0+, including 16 KB page-size alignment for the 64-bit libraries.
- **Chat folders**: Tap a synced folder tab, or open **Chat folders** in the chats menu to create, edit, or delete a folder.
- **Music**: Use **Attach → Song** to send an audio track with its tags. Tap a song for artwork, a seek bar, a queue, previous/next, shuffle, and repeat. The player and playback notification control the same background session.
- **Profiles**: The Holo-blue overview gives you presence, bio, links, quick actions, pinned channels, profile songs, and tabs for shared media, files, links, and music. Open **Settings → My profile → Edit profile** to change your own details.
- **Telescope**: Open **Attach → Record Telescope** to switch cameras, record up to a minute, preview, and send a round video with sound. TDLib uploads the finalized recording as a video note. If an upload fails and Telegram allows a retry, long-press it and tap **Retry send**.
- **Polls and rich posts**: Use **Attach → Create poll** for a regular poll or quiz. Vote in the chat and see live results when Telegram makes them available. **Attach → Compose HTML post** converts headings, links, lists, quotes, code, tables, and collapsible sections into Telegram rich-message blocks. Tap **Read post** in a chat to open the full post.
- **Downloads and chat actions**: Use **Save to Downloads** to save originals in `Download/HoloGram`. Use **Send as…** in supported chats or long-press a message to edit its text or caption when Telegram permits it.
- **Avatar and sticker settings**: Chat rows fetch Telegram’s small avatar rendition; opening a profile fetches the large rendition. Open **Stickers & emoji** in a chat to use installed packs. **Settings** has separate animation switches for stickers and premium emoji. TGS animations use rlottie, and WebM playback depends on the device decoder.
- **Memory settings**: Enter photo cache and app RAM target values in MB. `0` disables photo caching or selects automatic RAM management. The RAM target trims reclaimable app data; Android sets the hard heap limit.
- **In-App Authorization**: Phone number, SMS/Telegram code, 2FA cloud password, and new user registration.
- **Built-in WARP Tunnel & SOCKS5 / MTProto**: Self-contained X25519 + Cloudflare WARP provisioner + local SOCKS5 bridge (`127.0.0.1:10808`) and `tg://proxy` / `tg://socks` support.
- **Standalone Notifications**: In-process background service with `AlarmManager` heartbeat (no Google Play Services required).

## Build the APK on Windows with one script

Requirements: Windows 10/11 x64, Windows PowerShell 5.1+ (or PowerShell 7), an internet connection, and about 5 GB of free disk space. Everything else is set up by `build.ps1`.

From the repository folder, run:

```powershell
.\build.ps1
```

If PowerShell blocks local scripts, run:

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

The script automatically provisions and verifies:

- **Java**: Eclipse Temurin JDK 17 (uses an existing JDK 17 or downloads a portable copy into `.hologram-toolchain\jdk-17`).
- **Gradle**: 7.6.4 through the included Gradle wrapper (downloaded on the first build).
- **Android SDK**: command-line tools, `platforms;android-30`, `build-tools;30.0.3`, `ndk;21.4.7075529` (r21e), and `cmake;3.18.1` (installed into an existing SDK or `.hologram-toolchain\android-sdk`).
- **TDLib 1.8.72**: pinned, SHA-256-verified `libtdjson.so` for `armeabi-v7a` and `arm64-v8a`, downloaded from the repository's `native-deps` release into `app\libs\`.
- **Signing**: creates `%USERPROFILE%\.android\debug.keystore` if it is missing and writes `sdk.dir` to the gitignored `local.properties`.
- **Native JNI libs**: compiles `libtdjni.so` and `libwarp_jni.so` for both ABIs with CMake/NDK. Pinned, SHA-256-verified Opus 1.5.2, rlottie, lwIP, and wireguard-lwip sources are fetched on the first build.
- **Verification**: checks that the APK contains exactly ARMv7 + ARMv8 libraries (`libtdjson.so`, `libtdjni.so`, `libwarp_jni.so`), has minimum SDK 16, and passes `apksigner` verification.

The finished universal APK is copied to:

```
dist\HoloGram-universal-release.apk
```

Useful options:

| Option | Effect |
| --- | --- |
| `-Debug` | Build the debug variant to `dist\HoloGram-universal-debug.apk`. |
| `-Clean` | Run `:app:clean` before assembling. |
| `-Offline` | Pass `--offline` to Gradle (uses the existing Gradle cache). |
| `-ApiId <id> -ApiHash <hash>` | Embed Telegram API credentials from <https://my.telegram.org>. |
| `-AndroidSdk <dir>` | Use a specific Android SDK location. |
| `-JdkDir <dir>` | Use a specific JDK 17 location. |
| `-TdlibDir <dir>` | Copy `<abi>\libtdjson.so` from a local directory instead of downloading. |

### Telegram API credentials

Building works without credentials, but Telegram sign-in will fail. Provide `TG_API_ID` and `TG_API_HASH` in one of these ways:

1. `.\build.ps1 -ApiId 123456 -ApiHash your_32_hex_hash`
2. Set the `TG_API_ID` and `TG_API_HASH` environment variables.
3. Add them to the gitignored `local.properties` file.

Never commit real credentials to the repository.

### Notes

- `.hologram-toolchain/`, `local.properties`, `app/libs/`, and build outputs are gitignored; delete `.hologram-toolchain/` to force a fresh toolchain setup.
- The first build downloads Gradle, Android SDK components, and pinned native source archives, so it takes longer than later runs.
- The build targets Android 4.1+ (API 16). `armeabi-v7a` runs on Android 4.1+, while `arm64-v8a` requires Android 5.0+.

## GitHub Actions and other platforms

The workflow in `.github/workflows/build-apk.yml` builds the TDLib libraries and the universal ARMv7 + ARMv8 APK on Ubuntu. It can also prepare only the native libraries for local use.

On Linux, macOS, or WSL, you can rebuild TDLib from source (OpenSSL 1.1.1w + TDLib 1.8.72) with `bash scripts/build-tdlib.sh armeabi-v7a arm64-v8a`. `scripts/package-apk.sh` is used by CI to compile, sign, and verify the APK from prebuilt native libraries.

Host protocol and MP4 tests can be run without an Android build: `bash tests/run-host.sh /path/to/android-json.jar` (for example, `com.vaadin.external.google:android-json:0.0.20131108.vaadin1`).
