# Local Call

Voice calls between phones on the same Wi-Fi or hotspot. No internet, no accounts, no servers.

Plain Java and the Android framework only: no Kotlin, no Compose, no AndroidX. That keeps the APK
tiny and lets it install on Android 4.0 and newer.

## How it works

| Layer | Package | Job |
|---|---|---|
| Network | `network/` | UDP broadcast discovery (`PeerDiscovery`) and call signaling (`ControlChannel`, port 47474) |
| Audio | `audio/` | Mic capture with echo cancellation, playback, UDP voice stream (port 47475), speaker routing |
| Call | `call/` | `CallEngine` state machine: ring, accept, reject, hang up, connection watchdog |
| Service | `service/` | Foreground service so a call keeps running in the background |
| UI | `ui/` | `MainActivity` with XML layouts: peers list, call screen (mute, speaker, timer) |

Audio is 16 kHz mono 16-bit PCM in 20 ms frames (about 256 kbit/s, uncompressed).

## Features

- Automatic peer discovery on Wi-Fi or when one phone is the hotspot host
- Ringtone and vibration on incoming calls, with accept and decline
- Mute, speaker toggle, call timer, end call
- Echo cancellation and noise suppression where the device supports them (Android 4.1+)
- Editable display name
- Detects dropped connections and busy peers

## Requirements and limits

- **minSdk 14 (Android 4.0).**
- Incoming calls are received while the app is open or a call is in progress. Discovery stops when the app is in the background and idle.
- Calls are unencrypted and unauthenticated, so use it on networks you trust.
- Some routers enable "client isolation" (AP isolation), which blocks phone-to-phone traffic. Discovery will find nothing there.
- Release builds use R8 (shrinking, optimization, obfuscation) and resource shrinking.
- Every push to main publishes a GitHub release (`v2.0.<run number>`) with the APK. Add the four signing secrets (see below) so each release is signed with the same key and installs over the previous one.

## Build

Push to `main` or `master`, or run the workflow manually, and download the `local-call-apk` artifact from the Actions run.

Locally: `gradle assembleRelease` (latest Gradle, JDK 17).

## Signing secrets (one time)

Settings → Secrets and variables → Actions → New repository secret:

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | the keystore file, base64-encoded (single line) |
| `KEYSTORE_PASSWORD` | keystore password |
| `KEY_ALIAS` | key alias |
| `KEY_PASSWORD` | key password |

Without them the build still works but signs with a throwaway debug key, so updates will not install
over older builds. Back up the keystore: if you lose it you can never update installed copies.

Make your own with: `keytool -genkeypair -v -keystore release.jks -alias localcall -keyalg RSA -keysize 2048 -validity 10000`
then `base64 -w0 release.jks`.
