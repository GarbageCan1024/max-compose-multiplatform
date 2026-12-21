# Compatibility {#compatibility}

Use the following compiler and library versions when integrating this release:

| MAX CMP | Kotlin | Compose Multiplatform | Android minimum | iOS minimum |
| --- | --- | --- | --- | --- |
| {{ sdkVersion }} | 2.5.0 | 1.12.0 | API 26 | 15.0 |

- The iOS artifacts contain Kotlin/Native and cinterop klibs. Use the Kotlin version in the table for both the Kotlin and Compose Compiler Gradle plugins. `max-cmp-compose` requires Compose Multiplatform. You can use `max-cmp-core` on its own.
- The SDK uses coroutines **1.11.0**. Android compilation requires JDK **17** from any compatible vendor and Java/Kotlin targets set to **17**.
- Supported iOS targets are `iosArm64` and `iosSimulatorArm64`. The included app requires **iOS 27.3** or later. Mediation adapters may impose additional requirements.
- The [Kotlin compatibility guide](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html) lists Xcode **27.0** for the Kotlin version above. We built the included app with Xcode **27.3** and launched it on an **iOS 27.3** simulator.

Native SDK versions used by MAX CMP {{ sdkVersion }}:

| Platform | AppLovin MAX | Google UMP | Supplied by |
| --- | --- | --- | --- |
| Android | 13.6.4 | 4.0.0 | Gradle dependencies of `max-cmp-core` |
| iOS | 13.7.0 | 3.1.0 | Kotlin SwiftPM Import via `max-cmp-core` |

Gradle Module Metadata carries the native iOS dependencies. Keep Gradle's default metadata resolution enabled. [SwiftPM Import](https://kotlinlang.org/docs/whatsnew25.html#swiftpm-import-is-now-in-beta) is in Beta in this Kotlin release.
