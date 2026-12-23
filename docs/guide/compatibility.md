# Compatibility

| MAX CMP | Kotlin | Compose Multiplatform | Android minimum | iOS minimum |
| --- | --- | --- | --- | --- |
| {{ sdkVersion }} | 2.5.0 | 1.12.0 | API 26 | 15.0 |

- Use the Kotlin version above for the Kotlin and Compose Compiler Gradle plugins. The SDK uses kotlinx.coroutines `1.11.0`. Compose Multiplatform is required for `max-cmp`.
- The **[Android](./android.md)** modules in this repository build with JDK 21 and target JVM 17 for both Java and Kotlin.
- **[iOS](./ios.md)** supports `iosArm64` and `iosSimulatorArm64`. Choose Xcode using the [Kotlin compatibility guide](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html) and install its iOS platform components.

## Native dependencies

Both modules resolve these libraries automatically. Choose [mediation adapters](./mediation.md) that support these versions.

| Platform | AppLovin MAX | Google UMP | Dependency source |
| --- | --- | --- | --- |
| Android | 13.7.1 | 4.0.0 | Gradle dependencies of `max-cmp-core` |
| iOS | 13.7.0 | 3.1.0 | Kotlin SwiftPM Import via `max-cmp-core` |

The minimum OS versions above apply to the SDK. Your app must also meet the minimums of the networks you enable.
