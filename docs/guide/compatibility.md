# Compatibility {#compatibility}

Use the following compiler and library versions when integrating this release:

| MAX CMP / iOS Gradle plugin | Kotlin | Compose Multiplatform | Android minimum | iOS minimum |
| --- | --- | --- | --- | --- |
| {{ sdkVersion }} | 2.4.20 | 1.12.0 | API 26 | 15.0 |

- The iOS artifacts contain Kotlin/Native and cinterop klibs. Start with Kotlin **2.4.20**; compatibility with arbitrary Kotlin compiler versions is not guaranteed. Use the same version for the Kotlin and Compose Compiler Gradle plugins. Compose Multiplatform is required by `max-cmp-compose`; `max-cmp-core` has no Compose dependency.
- The SDK uses coroutines **1.11.0**. Android compilation requires JDK **17** from any compatible vendor and Java/Kotlin targets set to **17**.
- iOS targets are `iosArm64` and `iosSimulatorArm64`. The included Xcode app deploys to **iOS 18.1**. This is an OS deployment target, not an Xcode version. Select Xcode according to the [Kotlin compatibility guide](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html), which lists Xcode **26.4** for Kotlin 2.4.20. Adapters may impose additional requirements.

Native SDK versions used by MAX CMP {{ sdkVersion }}:

| Platform | AppLovin MAX | Google UMP | Supplied by |
| --- | --- | --- | --- |
| Android | 13.6.4 | 4.0.0 | Gradle dependencies of `max-cmp-core` |
| iOS | 13.7.0 | 3.1.0 | Swift packages linked by the consuming Xcode app |

Keep the iOS packages at these exact versions. Maven artifacts provide the Kotlin wrapper and bindings; the app supplies the native binaries. The iOS Gradle plugin provides the same versions for standalone native tests and does not install mediation adapters into the app. When upgrading, update the wrapper, plugin and host packages as a compatible set.
