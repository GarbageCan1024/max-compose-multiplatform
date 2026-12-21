# Compatibility

| MAX CMP | Kotlin | Compose Multiplatform | Android minimum | iOS minimum |
| --- | --- | --- | --- | --- |
| {{ sdkVersion }} | 2.5.0 | 1.12.0 | API 26 | 15.0 |

- Use the Kotlin version above for the Kotlin and Compose Compiler Gradle plugins. The SDK uses kotlinx.coroutines `1.11.0`. Compose Multiplatform is required for `max-cmp-compose`.
- **[Android](./android.md)** requires JDK 17 with Java and Kotlin targets set to 17.
- **[iOS](./ios.md)** supports `iosArm64` and `iosSimulatorArm64`. Choose Xcode using the [Kotlin compatibility guide](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html) and install its iOS platform components.

## Native dependencies

MAX CMP {{ sdkVersion }} uses the following native SDKs.

| Platform | AppLovin MAX | Google UMP | Dependency source |
| --- | --- | --- | --- |
| Android | 13.6.4 | 4.0.0 | Gradle dependencies of `max-cmp-core` |
| iOS | 13.7.0 | 3.1.0 | Kotlin SwiftPM Import via `max-cmp-core` |

Keep Gradle Module Metadata enabled for Kotlin SwiftPM Import. When choosing [mediation adapters](./mediation.md), check their MAX version ranges and minimum OS requirements. Use the highest minimum required by the SDK and your selected networks.
