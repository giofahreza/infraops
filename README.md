# InfraOps

InfraOps is a Kotlin Multiplatform client for managing infrastructure directly from Android and iOS. The behavioral source of truth is in [`docs/`](docs/common.md).

## Project layout

- `shared/` contains common domain, persistence boundaries, networking, and provider integrations.
- `composeApp/` contains the shared Compose UI with Android and iOS entry points.
- `docs/unipanel/` is the UniPanel reference project; it is not part of the InfraOps build.

## Build setup

The project targets Android (minimum API 24) and iOS arm64 devices and simulators. Use JDK 17 or newer and Android SDK 36 for Android builds. Open `composeApp/` as the iOS framework source from Xcode after generating the Gradle wrapper.
