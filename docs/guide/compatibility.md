# Compatibility

<!-- sdk-version-current:start -->

| MAX CMP | Kotlin | Compose Multiplatform | Android minimum | iOS minimum |
| --- | --- | --- | --- | --- |
| 1.0.1 | 2.5.0 | 1.12.0 | API 26 | 15.0 |

<!-- sdk-version-current:end -->

- The SDK uses kotlinx.coroutines `1.11.0`. Only `max-cmp` depends on Compose. Match the Compose Compiler Gradle plugin version to Kotlin. [Android-only apps](./android.md#android-only-apps) can use Jetpack Compose without applying the Compose Multiplatform plugin.
- [Android](./android.md) targets JVM 17 for both Java and Kotlin.
- [iOS](./ios.md) supports `iosArm64` and `iosSimulatorArm64`. Choose Xcode using the [Kotlin compatibility guide](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html) and install its iOS platform components.

## Native dependencies

Both modules resolve these libraries automatically. Choose [mediation adapters](./mediation.md) compatible with these versions and meet each network’s minimum OS requirements.

| Platform | AppLovin MAX | Google UMP | Dependency source |
| --- | --- | --- | --- |
| Android | 13.7.1 | 4.0.0 | Gradle dependencies of `max-cmp-core` |
| iOS | 13.7.0 | 3.1.0 | Kotlin SwiftPM Import via `max-cmp-core` |
