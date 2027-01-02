# CloseTalker

CloseTalker is an offline-first, single-hop local radio messaging foundation built with a shared **Kotlin Multiplatform (`shared`)** core and thin native UI shells for **Android (`androidApp`, Jetpack Compose)** and **iOS (`iosApp`, SwiftUI)**.

## Architecture & Guardrails

- **Shared Core (`shared`)**: Pure Kotlin Multiplatform module targeting Android and iOS (`Shared.xcframework`, static). Defines platform-neutral interfaces for:
  - Local identity storage (`com.closetalker.core.identity.LocalIdentityStore`)
  - Direct peer discovery (`com.closetalker.core.discovery.PeerDiscoveryService`)
  - Single-hop session state machine (`com.closetalker.core.session.SessionStateMachine`)
  - Native radio transport adapters (`com.closetalker.core.transport.RadioTransportAdapter`)
  - Runtime readiness & portable contract verifier (`com.closetalker.core.runtime.CloseTalkerRuntime`, `CoreContractVerifier`)
- **Android Shell (`androidApp`)**: Jetpack Compose application packaged as a self-contained universal APK (no ABI/density splits, no Google Play dependency metadata). Core messaging and first-launch onboarding run 100% offline over Bluetooth LE. Wi-Fi Direct and Wi-Fi Aware drivers exist but aren't used yet, so the app only asks for Bluetooth access (Location on Android 11 and older). Chat needs Android 10 or newer; `android.permission.INTERNET` and `android.permission.REQUEST_INSTALL_PACKAGES` are declared strictly for optional, HTTPS-only in-app GitHub Releases APK update checks with SHA-256 verification.
- **iOS Shell (`iosApp`)**: SwiftUI Xcode project linking the static `Shared.xcframework` with all runtime dependencies bundled locally inside the app archive. Declares stubbed Bluetooth (`NSBluetoothAlwaysUsageDescription`) and local Wi-Fi (`NSLocalNetworkUsageDescription`, `_closetalker._tcp`) keys + `scenePhase` lifecycle hooks.
- **Strict Non-Goals / Guardrails**:
  - 100% offline-capable core messaging and first launch — zero remote accounts, zero external messaging servers, zero telemetry, and zero cloud push notifications. Optional GitHub Releases update checks fail silently when offline.
  - Strictly single-hop direct peer communication (`hopCount == 1`, `maxHops == 1`); multi-hop mesh relaying is rejected by core contract.

---

## Using the Android app

1. Enter a name and allow Bluetooth. If a permission or setting is missing, the app says which one and offers a button to fix it.
2. Open CloseTalker on both phones. Each appears under **Nearby**; tap a name to chat.
3. To be sure who you're talking to, open **My code** on one phone and **Scan code** on the other. This opens the chat and marks that person as **Verified**. Each person scans the other to verify both ways.

The code is a `closetalker://v1/peer` link, so a phone's camera app can open it too if it supports app links. Some camera apps show it as plain text; the scanner in the app always works. Messages to someone who's out of range are sent when they're nearby again with the app open, or with background mode on.

**To get messages with the screen off**, turn on **Settings > Stay reachable in the background** on both phones. It keeps a small ongoing notification, uses more battery, and keeps the phone visible to others nearby. After a restart or force stop, open the app once to start it again.

**If phones don't find each other**, check **Settings > Diagnostics** on both. "Visible to others" and "Looking for others" should say Yes.

### How a message gets through

`AndroidBleDriver` finds phones and opens Bluetooth connections. `TransportCoordinator` tracks those connections, `DirectChatLinkBridge` connects them to the chat, and `DirectChatEngine` handles encryption, storage and delivery. `DirectChatController` creates all four.

### Interface styles

Colors, type, spacing, shapes and sizes live in `androidApp/src/main/kotlin/com/closetalker/android/ui/theme/DesignTokens.kt`. Screens use those names instead of their own values.

---

## Prerequisites

### Android (Linux / macOS / Windows)
- JDK 17 or 21 (`JAVA_HOME` set)
- Android SDK (`ANDROID_HOME` set) with Platform `android-37.2` and Build-Tools `35.0.0`

### iOS (macOS only)
- Xcode 15+ with iOS 16+ SDK
- JDK 17 or 21 (for Gradle KMP XCFramework compilation)
- Apple Configurator or Xcode for local device provisioning

---

## 1. Dependency Caching (One-Time Online Prep)

Before disconnecting from the network, warm the local Gradle cache so all subsequent builds and tests run deterministically with `--offline`:

```bash
./gradlew \
  :shared:testDebugUnitTest \
  :androidApp:testDebugUnitTest \
  :androidApp:assembleDebug \
  :androidApp:assembleRelease
```

On macOS, also warm the Kotlin/Native iOS XCFramework cache:

```bash
./gradlew :shared:assembleSharedDebugXCFramework :shared:assembleSharedReleaseXCFramework
```

To use a portable offline Gradle cache directory (e.g., for air-gapped build machines), set `GRADLE_USER_HOME` before warming the cache:

```bash
export GRADLE_USER_HOME="$PWD/.gradle-offline-cache"
./gradlew :shared:testDebugUnitTest :androidApp:testDebugUnitTest :androidApp:assembleDebug :androidApp:assembleRelease
```

### Refreshing Gradle Dependency Verification Checksums

CloseTalker pins the Gradle wrapper digest in `gradle/wrapper/gradle-wrapper.properties` (`distributionSha256Sum`) and verifies SHA-256 checksums for all plugins, libraries, and transitive dependencies against `gradle/verification-metadata.xml`.

When intentionally upgrading dependencies (for example, when updating `gradle/libs.versions.toml` or reviewing a Dependabot pull request), regenerate the checksum metadata while online, inspect the diff in `gradle/verification-metadata.xml`, and commit only verified updates:

```bash
./gradlew --write-verification-metadata sha256 \
  :shared:testDebugUnitTest \
  :androidApp:testDebugUnitTest \
  :androidApp:assembleDebug \
  :androidApp:assembleRelease
```

On macOS, include the Kotlin/Native iOS XCFramework tasks when refreshing checksums:

```bash
./gradlew --write-verification-metadata sha256 \
  :shared:assembleSharedDebugXCFramework \
  :shared:assembleSharedReleaseXCFramework
```

---

## 2. Offline Android Build, Signing & Checksum Verification

### Local Release Signing (No Cloud Services)

Generate a local signing keystore offline:

```bash
keytool -genkeypair -v \
  -keystore closetalker-release.jks \
  -alias closetalker \
  -keyalg RSA -keysize 4096 -validity 10000
```

Create `keystore.properties` in the repository root (gitignored) or export environment variables:

```properties
storeFile=closetalker-release.jks
storePassword=<your-store-password>
keyAlias=closetalker
keyPassword=<your-key-password>
```

*(Alternatively set `CLOSETALKER_KEYSTORE_PATH`, `CLOSETALKER_KEYSTORE_PASSWORD`, `CLOSETALKER_KEY_ALIAS`, and `CLOSETALKER_KEY_PASSWORD`.)*

Release packaging tasks (`:androidApp:assembleRelease`, `:androidApp:bundleRelease`) fail closed if any of the four signing properties are missing or if `storeFile` does not exist on disk. Debug builds (`:androidApp:assembleDebug`) and unit tests (`:shared:testDebugUnitTest`, `:androidApp:testDebugUnitTest`) do not require release signing credentials.

For local unsigned release testing only, explicitly opt in with `-PallowUnsignedRelease=true` or `CLOSETALKER_ALLOW_UNSIGNED_RELEASE=true`:

```bash
./gradlew --offline -PallowUnsignedRelease=true :androidApp:assembleRelease
```

### Deterministic Offline Build & Verification

Run the offline verification script (builds universal APKs with `--offline`, runs `shared` and `androidApp` unit tests, cleans stale `dist/*.apk` and `dist/SHA256SUMS`, inspects APK permissions via `aapt2` to reject cloud push/ad-tracking permissions, verifies APK signatures via `apksigner verify`, and writes `dist/SHA256SUMS` for the staged APKs):

```bash
./scripts/verify-offline-build.sh
```

Both `aapt2` and `apksigner` are required (resolved from `ANDROID_HOME`, `ANDROID_SDK_ROOT`, or `PATH`); the script exits non-zero if either tool is missing or if `androidApp-release-unsigned.apk` is produced without explicit opt-in (`-PallowUnsignedRelease=true` or `CLOSETALKER_ALLOW_UNSIGNED_RELEASE=true`).

Or run the commands manually:

```bash
./gradlew --offline :shared:testDebugUnitTest :androidApp:testDebugUnitTest :androidApp:assembleDebug :androidApp:assembleRelease
sha256sum androidApp/build/outputs/apk/release/androidApp-release.apk > SHA256SUMS
```

### Offline APK Sideloading (Disconnected Android Device)

1. Verify the APK integrity before transfer:
   ```bash
   sha256sum -c dist/SHA256SUMS
   ```
2. Copy `androidApp-release.apk` (or `androidApp-debug.apk`) to the Android device via USB storage, SD card, or `adb`:
   ```bash
   adb install -r dist/androidApp-release.apk
   ```
   *(For direct file transfer without `adb`, copy the APK onto the phone, enable **Install unknown apps** for your file manager, and tap the APK to install.)*
3. Enable **Airplane Mode** and launch **CloseTalker**. The app opens locally with zero network requests and displays the offline runtime readiness status.

### Publishing Signed Android Releases (GitHub Releases)

`.github/workflows/release-apk.yml` builds, tests, signs, verifies, and publishes versioned release APKs (`CloseTalker-<version>.apk` + `SHA256SUMS`) to GitHub Releases.

#### 1. Configure Repository Signing Secrets (One-Time Maintainer Setup)

Base64-encode your local `.jks` / `.keystore` file **without line wraps**:

- **macOS:**
  ```bash
  base64 -i closetalker-release.jks | tr -d '\n'
  ```
- **Linux:**
  ```bash
  base64 -w 0 closetalker-release.jks
  ```

Add the following four Repository Secrets in GitHub (**Settings -> Secrets and variables -> Actions -> New repository secret**):

| Secret Name | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | Single-line base64 output from the command above |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore password (`storePassword`) |
| `ANDROID_KEY_ALIAS` | Signing key alias (`keyAlias`, e.g. `closetalker`) |
| `ANDROID_KEY_PASSWORD` | Signing key password (`keyPassword`; for PKCS12 keystores on modern JDKs, use the same value as `ANDROID_KEYSTORE_PASSWORD`) |

*(If any of these secrets are missing, the release workflow fails closed with an actionable error listing the missing secret names.)*

#### 2. Cut a Release

- **Option A — Push a semantic version tag (`vX.Y.Z` or `vX.Y.Z-rc.1`):**
  ```bash
  git tag v0.1.0
  git push origin v0.1.0
  ```
- **Option B — Manual workflow trigger:**
  Open **Actions -> Release Signed Android APK -> Run workflow**, enter a semantic version tag (e.g. `v0.1.0`), and start the run.

The workflow validates the version format, runs unit tests and `./scripts/check-offline-manifest.sh`, derives Android `versionCode` deterministically (`major * 10000 + minor * 100 + patch`), builds and signs `:androidApp:assembleRelease`, verifies APK permissions via `aapt2`, verifies the signature via `apksigner verify --verbose`, deletes the temporary keystore file, and publishes `CloseTalker-<version>.apk` and `SHA256SUMS` to GitHub Releases.

For local versioned builds, you can pass `-PversionName=0.1.0` (and optionally `-PversionCode=100`, or `CLOSETALKER_VERSION_NAME` / `CLOSETALKER_VERSION_CODE`) to `./gradlew`.

#### 3. Verify a Downloaded Release APK

Download both `CloseTalker-<version>.apk` and `SHA256SUMS` from the GitHub Release into the same directory, then verify integrity and signature before sideloading:

```bash
# Verify SHA-256 checksum (Linux):
sha256sum -c SHA256SUMS
# Or on macOS:
shasum -a 256 -c SHA256SUMS

# Verify APK signature and inspect signing certificate:
apksigner verify --verbose --print-certs CloseTalker-v0.1.0.apk
```

---

## 3. Local iOS Build & Provisioning (macOS)

All Kotlin Multiplatform runtime code is statically linked inside `Shared.xcframework`, so the resulting `.app` / `.xcarchive` requires zero dynamic remote downloads.

### Build the Static XCFramework

```bash
# Offline once cached:
./gradlew --offline :shared:assembleSharedDebugXCFramework :shared:assembleSharedReleaseXCFramework
```

### Run iOS Core Contract Tests (Simulator, Offline)

```bash
CLOSETALKER_OFFLINE_BUILD=1 xcodebuild test \
  -project iosApp/iosApp.xcodeproj \
  -scheme iosApp \
  -destination 'platform=iOS Simulator,name=iPhone 16'
```

### Build a Local Signed Xcode Archive & Provision via Xcode or Apple Configurator

1. Open `iosApp/iosApp.xcodeproj` in Xcode.
2. Select the `iosApp` target -> **Signing & Capabilities**, select your local Apple Developer Team (or personal signing certificate), and ensure no Push Notifications or iCloud capabilities are enabled.
3. Build an archive locally without cloud build services:
   ```bash
   CLOSETALKER_OFFLINE_BUILD=1 xcodebuild archive \
     -project iosApp/iosApp.xcodeproj \
     -scheme iosApp \
     -configuration Release \
     -destination 'generic/platform=iOS' \
     -archivePath dist/CloseTalker.xcarchive
   ```
4. Export a locally signed `.ipa` via Xcode Organizer (Ad Hoc or Development distribution) and generate its SHA-256 checksum:
   ```bash
   shasum -a 256 dist/CloseTalker.ipa > dist/IOS_SHA256SUMS
   ```
5. Connect the compatible iOS device over USB and install via **Xcode -> Window -> Devices and Simulators** or **Apple Configurator** (drag and drop the `.ipa` onto the connected device).
6. Enable **Airplane Mode** on the iOS device and launch **CloseTalker**.

---

## 4. Adding a New Radio Transport Adapter

Developers integrating Bluetooth Low Energy, Wi-Fi Direct, or Wi-Fi Aware implement `com.closetalker.core.transport.RadioTransportAdapter` once per platform while sharing identity, discovery, and single-hop session logic:

- **Android (Kotlin)**: Implement `RadioTransportAdapter` (see `androidApp/src/main/kotlin/com/closetalker/android/AndroidStubTransportAdapter.kt`) and add it to the drivers in `DirectChatController.create`.
- **iOS (Swift)**: Conform to `Shared.RadioTransportAdapter` (see `iosApp/iosApp/RadioLifecycleManager.swift`) and pass it to `CloseTalkerRuntime` in `RadioLifecycleManager`.

---

## 5. Security, Pre-Commit Hooks & Repository Governance

CloseTalker enforces defense-in-depth checks both locally before commit creation and server-side in GitHub Actions (`.github/workflows/ci-security.yml`).

### Local Pre-Commit Setup (One-Time Online Install, Offline Thereafter)

1. Configure your GitHub noreply email locally so personal email PII never enters public git history (find your address at **GitHub -> Settings -> Emails**):
   ```bash
   git config --local user.email "<ID>+<username>@users.noreply.github.com"
   ```
2. Install [`pre-commit`](https://pre-commit.com/) and activate the repository hooks once while online:
   ```bash
   pre-commit install
   pre-commit run --all-files
   ```
3. Once installed, all hooks (`gitleaks`, `detect-private-key`, `check-merge-conflict`, `scripts/check-commit-email.sh`, and `scripts/check-offline-manifest.sh`) run completely offline on every `git commit`.

### Maintainer Setup: GitHub `main` Branch Ruleset & Auto-Merge

Because GitHub repository settings cannot be modified via pull request, maintainers must configure the following once in the GitHub UI (**Settings**):

1. **Create a `main` Branch Ruleset** (**Settings -> Rules -> Rulesets -> New branch ruleset**):
   - Target branch: `main` (Enforcement status: **Active**).
   - Enable **Restrict deletions** and **Block force pushes**.
   - Enable **Require a pull request before merging**.
   - Enable **Require status checks to pass** and add these exact required status checks from `.github/workflows/ci-security.yml`:
     - `Build & Test`
     - `Secret Scan (Gitleaks)`
     - `Commit Email Privacy`
     - `Offline Permission Guardrail`
2. **Confirm Auto-Merge & GitHub Actions Permissions**:
   - Under **Settings -> General -> Pull Requests**, ensure **Allow auto-merge** and **Allow squash merging** are enabled.
   - Under **Settings -> Actions -> General -> Workflow permissions**, ensure workflows can use scoped `contents: write` and `pull-requests: write` permissions so `.github/workflows/auto-merge.yml` can automatically enable squash auto-merge on eligible same-repository (non-fork, non-draft) pull requests.

