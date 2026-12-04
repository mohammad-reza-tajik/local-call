# Local Call

Voice calls between phones on the same Wi-Fi or hotspot. No internet, no accounts, no servers.

Plain Kotlin and the Android framework only: no Compose, no AndroidX, no third-party libraries. That
keeps the APK small and lets it install on Android 4.0 and newer. Kotlin itself costs very little
once R8 has shrunk it; the large size of the earlier Compose version came from Compose and AndroidX.

## How it works

| Layer | Package | Job |
|---|---|---|
| Network | `network/` | UDP broadcast discovery (`PeerDiscovery`) and call signaling (`ControlChannel`, port 47474) |
| Audio | `audio/` | Mic capture with echo cancellation, playback, UDP voice stream (port 47475), speaker routing |
| Call | `call/` | `CallEngine` state machine: ring, accept, reject, hang up, connection watchdog |
| Chat | `chat/` | `ChatSession`: text and file transfer over TCP (port 47476), acknowledgements, automatic reconnect (no Android dependencies) |
| Files | `files/` | File picking, a read-only provider so received files can be opened, saving a copy |
| Service | `service/` | Foreground service so a call keeps running in the background |
| UI | `ui/` | `MainActivity` with XML layouts: peers list, call screen (mute, speaker, timer) |

Audio is 16 kHz mono 16-bit PCM in 20 ms frames (about 256 kbit/s, uncompressed).

## Features

- Automatic peer discovery on Wi-Fi or when one phone is the hotspot host
- Ringtone and vibration on incoming calls, with accept and decline
- Mute, speaker toggle, call timer, end call
- Echo cancellation and noise suppression where the device supports them (Android 4.1+)
- Chat with the person you are calling: text messages and files of any type (up to 2 GB), with progress, cancel, and Open or Save as for received files
- Editable display name
- Detects dropped connections and busy peers

## Requirements and limits

- **minSdk 14 (Android 4.0).**
- Incoming calls are received while the app is open or a call is in progress. Discovery stops when the app is in the background and idle.
- Chat history is kept only for the current call. Received files sit in the app's private storage until the next call starts, so use Open or Save as during the call. Messages arrive only while the app or a call is running (no background message notifications).
- Calls and chat are unencrypted and unauthenticated, so use it on networks you trust.
- Some routers enable "client isolation" (AP isolation), which blocks phone-to-phone traffic. Discovery will find nothing there.
- Release builds use R8 (shrinking, optimization, obfuscation) and resource shrinking.
- Every push to main publishes a GitHub release (`v2.0.<run number>`) with the APK.

## Build

Push to `main` or `master`, or run the workflow manually, and download the `local-call-apk` artifact from the Actions run.

Locally: `gradle assembleRelease` (latest Gradle, JDK 17).

## Signing

`app/release.jks` is the signing key and it is committed on purpose, so every build is signed the same
way and installs over the previous one. Keep a backup of it: if it changes, installed copies can no
longer be updated and must be uninstalled first. Because the key and its password are in the repo,
anyone who can read the repo could sign an APK as you; for a public project, move the key to GitHub
secrets instead.
