# Duress Privacy v2 — Android App

An Android privacy vault written in Kotlin with dual PINs (normal and duress), AES-256-GCM encryption backed by Android Keystore, a test-first one-shot emergency SOS screen, and optional Device Owner full-device wipe.

## Features
- **Dual numeric PINs (6–32 digits)** — separate normal unlock PIN and emergency duress PIN.
- **Hardened PIN storage** — salted `PBKDF2-HMAC-SHA256` hashes (310,000 iterations, 16-byte random salt, constant-time `MessageDigest.isEqual` verification). Both verifiers are always evaluated on unlock to avoid timing differences between normal and duress entry.
- **Masked PIN inputs & off-main-thread crypto** — autofill and personalized keyboard learning are disabled; PIN hashing and file encryption run on a background worker thread with inline progress indicators.
- **Private file import & atomic encryption** — imports via Android's document picker (`ACTION_OPEN_DOCUMENT`), streams through `AES/GCM/NoPadding` into a temporary file, syncs to disk, verifies minimum output size, and atomically renames to `.vault`.
- **Android Keystore key protection** — non-exportable 256-bit AES key (`duress_vault_aes_key`) with randomized IVs.
- **Vault management** — displays sanitized filenames, plaintext file sizes, import dates, total encrypted footprint, and per-item deletion with confirmation.
- **Dedicated Change PINs screen** — validates current normal PIN and confirmations for both new PINs inline without dismissing on error.
- **Privacy hardening** — `FLAG_SECURE` blocks screenshots/recents thumbnails, auto-locks when backgrounded, zero network permissions, and disabled backups (`allowBackup="false"`, `fullBackupContent="false"`, Android 12+ `dataExtractionRules`).
- **Duress response** — deletes the vault directory, app cache, Keystore AES key, and all preferences (including PIN verifiers and filenames), then shows a neutral decoy state.
- **Emergency SOS (v2.1)** — one trusted SMS contact and a custom message are encrypted with an Android Keystore AES-256-GCM key. Test mode is enabled by default and only previews the message. Live mode requires an explicit confirmation and Android SMS permission; it can attach the last-known location, timestamp, and battery level.\n- **Optional full-device wipe (OFF by default)** — only invoked if the app is provisioned as Device Owner.

## Build & Test
Requires JDK 17+ and Android SDK 35 (the included Gradle wrapper fetches Gradle 8.10.2).

```bash
# Run unit tests
./gradlew testDebugUnitTest

# Run Android Lint checks
./gradlew lintDebug

# Build debug APK
./gradlew assembleDebug
```

Output APK: `app/build/outputs/apk/debug/app-debug.apk`

- **Application ID**: `com.example.duressprivacy`
- **Version**: `2.1.0` (`versionCode = 4`)
- **Minimum Android**: 8.0 (API 26)
- **Target SDK**: 35 (Android 15 edge-to-edge insets handled)

## Project Structure
- `app/src/main/java/com/example/duressprivacy/VaultCrypto.kt` — pure JVM PBKDF2 derivation, verification, PIN validation, filename sanitization, and byte formatting.
- `app/src/main/java/com/example/duressprivacy/VaultStore.kt` — Android Keystore key lifecycle, atomic AES-256-GCM encryption, vault listing/deletion, and wipe logic.\n- `app/src/main/java/com/example/duressprivacy/EmergencySosStore.kt` — encrypted trusted-contact and SOS preference storage.\n- `app/src/main/java/com/example/duressprivacy/EmergencySosActivity.kt` — test-first SOS configuration, preview, permission-gated one-shot SMS.
- `app/src/main/java/com/example/duressprivacy/UiComponents.kt` — dark slate design system, `dp` scaling, masked PIN inputs, ripple buttons, badges, cards, and edge-to-edge window inset handling.
- `app/src/main/java/com/example/duressprivacy/MainActivity.kt` — Setup, Login, Vault, Settings, Change PINs, and neutral Decoy screens with `FLAG_SECURE` and auto-lock.
- `app/src/main/java/com/example/duressprivacy/DuressAdminReceiver.kt` — `DeviceAdminReceiver` for optional owner-authorized wipe.
- `app/src/test/java/com/example/duressprivacy/VaultCryptoTest.kt` — JUnit tests for cryptographic, validation, and formatting helpers.

## Device Owner and Full-Device Wipe
Enabling the full-wipe preference does NOT grant Device Owner privileges. Device Owner is normally provisioned during initial setup on a factory-reset test device via ADB:

```bash
adb shell dpm set-device-owner com.example.duressprivacy/.DuressAdminReceiver
```

This can fail if the device is already provisioned, has accounts, or is otherwise ineligible. Do not experiment on your everyday phone. Full-device wipe is irreversible — back up first and test only on a spare device you own.

On Android 14+ (API 34+), the app calls `DevicePolicyManager.wipeDevice(0)` when it is Device Owner. On earlier supported Android versions it calls `wipeData(0)` as Device Owner. If Android rejects the operation, it falls back to deleting its own vault data and Keystore key.

## Important Limitations and Security Notes
- This is a prototype, not a production-audited security product.
- The app cannot replace, intercept, or change the Android lock-screen PIN. Its PIN screen protects only this app.
- The vault is app-private. File preview/export is intentionally not included in this version.
- Deleting the Keystore key makes encrypted vault files unreadable, then the app deletes those files. Flash storage wear-leveling means forensic erasure guarantees cannot be promised.
- This app does not erase original files from Downloads, Gallery, SD cards, other apps, cloud backups, or synced services.
- If the phone is already unlocked, a person with access to the app process or a compromised/rooted device may bypass app-level controls. Use Android's strong screen lock and device encryption too.
- Emergency SOS is user-triggered from inside the app only. It does not monitor the Android lock screen or automatically trigger when the duress PIN is entered.\n- Location is the best available last-known Android location; it may be missing or stale. This version does not guarantee a fresh GPS fix or five-minute background updates.\n- SMS delivery is not guaranteed and may incur carrier charges. Android may restrict SMS permissions for Play-distributed apps. No email sending is included in v2.1.\n- A normal app can be force-stopped or uninstalled. Device Owner mode changes management privileges and is a major device-management commitment.
- Conduct independent security review and device testing before storing sensitive material.
