# Myna

## Never change the Android app id

The installed id (`applicationId` in `android/app/build.gradle.kts`) is `agha.yehoei.myna`, for good. Android treats another id as a different app: people would lose their pairing, permissions and Myna's data, and get no updates.

- Don't change it, add an `applicationIdSuffix`, or edit `AppIdTest` to let another id pass. If a task seems to need that, stop and ask Matthew.
- These name the id and must match it: `CallAudioHelper.kt`, `Calls.kt`, `mac/Sources/CallAudio.swift`, `README.md`, `docs/PROTOCOL.md`. `AppIdTest` checks them (`./gradlew testDebugUnitTest` in `android/`).
- The Kotlin package and Gradle `namespace` are `com.truthofmatthew.myna`. That is not the installed id; leave it as it is.
