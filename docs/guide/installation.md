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

Apply the matching iOS Gradle plugin to shared modules that link standalone Kotlin/Native executables, including iOS tests:

```kotlin
plugins {
    id("dev.garbage.max.cmp.max-cmp-ios") version "{{ sdkVersion }}"
}
```

The plugin supplies checksum-verified MAX and UMP frameworks for those executable links. The Xcode app still links the Swift packages in the [iOS setup guide](./ios). Keep the SDK and plugin versions equal.

Source-build requirements and PR checks are in [Contributing](https://github.com/GarbageCan1024/max-compose-multiplatform/blob/master/CONTRIBUTING.md).
