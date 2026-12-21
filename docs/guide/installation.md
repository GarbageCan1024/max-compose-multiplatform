# Installation {#installation}

Add the repositories and dependency to your KMP project:

```kotlin
// settings.gradle.kts
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
```

```kotlin
// Your shared module's build.gradle.kts
kotlin {
    sourceSets.commonMain.dependencies {
        implementation("dev.garbage.max.cmp:max-cmp-compose:{{ sdkVersion }}")
    }
}
```

`max-cmp-compose` includes `max-cmp-core`. A KMP project that does not use Compose can depend on `dev.garbage.max.cmp:max-cmp-core:{{ sdkVersion }}` in `commonMain` instead.

**First iOS build** — For an existing static framework with direct Xcode integration, run this once from your project root. Replace the project path and shared module name.

```sh
XCODEPROJ_PATH="$PWD/iosApp/YourApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

Kotlin generates `KotlinMultiplatformLinkedPackage/` and updates the Xcode project. Commit both along with the SwiftPM lock files. The app and Kotlin/Native tests inherit the SDK's pinned MAX and UMP versions automatically. Finish [iOS host setup](./ios), including the UMP app ID and your choice of mediation adapters.

Source-build requirements and PR checks are in [Contributing](https://github.com/GarbageCan1024/max-compose-multiplatform/blob/master/CONTRIBUTING.md).
