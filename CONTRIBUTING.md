# Contributing

To use the SDK in your own app, start with the [English README](README.md) or [中文接入说明](README.zh-CN.md). For SDK changes, see the [module boundaries and conventions](AGENTS.md).

## Report a problem or suggest a feature

Use the [bug report](https://github.com/GarbageCan1024/max-compose-multiplatform/issues/new?template=bug_report.yml) or [feature request](https://github.com/GarbageCan1024/max-compose-multiplatform/issues/new?template=feature_request.yml) form. English and Chinese are welcome. Remove credentials, real ad and device IDs, and personal data from examples and attachments.

## Run the project

Run the Gradle wrapper from the repository root. Set `JAVA_HOME` and the IDE Gradle JVM to JDK 21. The Android modules target JVM 17.

- **Android** requires SDK Platform 37 and Build Tools 37.0.0. Run `androidApp` in Android Studio.
- **iOS** requires macOS and Xcode. Run the `MaxCmp` scheme on a device or Apple Silicon simulator with iOS 27.3 or later. This deployment target applies to the repository app. See [SDK compatibility](docs/guide/compatibility.md) for consuming apps.

For offline previews, test ads and UMP settings, see [Run the included apps](docs/guide/run-apps.md) or [运行仓库内应用](docs/zh/guide/run-apps.md).

## Check a change

Run the relevant checks from [CI](.github/workflows/verify.yml).

### Android

```sh
./gradlew :androidApp:assembleDebug :androidApp:assembleRelease :androidApp:lintRelease \
  :max-cmp-core:testAndroidHostTest :max-cmp-compose:testAndroidHostTest :shared:testAndroidHostTest
```

### iOS

```sh
./gradlew :max-cmp-core:iosSimulatorArm64Test :max-cmp-compose:iosSimulatorArm64Test :shared:iosSimulatorArm64Test
```

### Public APIs

```sh
./gradlew :max-cmp-core:checkKotlinAbi :max-cmp-compose:checkKotlinAbi
```

For intentional API changes, run `updateKotlinAbi` on each affected module, review the baseline diff and describe compatibility impact in the PR.

Document public APIs in KDoc. The [API reference](https://garbagecan1024.github.io/max-compose-multiplatform/api/) combines both modules. Each Maven Javadoc JAR links to the latest reference for its module and the source for that release.

### Native dependencies and packaging

- Maintain MAX and UMP versions in the [version catalog](gradle/libs.versions.toml). Keep the compatibility tables in both READMEs and guides in sync.
- Ship unobfuscated AARs with each module’s `consumer-rules.pro`. The Android host applies R8.
- Keep [LICENSE](LICENSE) and [NOTICE](NOTICE) with the SDK archives. Review third-party notices when changing native dependencies.
- After changing iOS dependencies, close Xcode and regenerate the linkage package.

```sh
XCODEPROJ_PATH="$PWD/iosApp/MaxCmpApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

Resolve packages in Xcode. Include the updated project, `iosApp/KotlinMultiplatformLinkedPackage/`, the workspace’s `Package.resolved` and `.swiftpm-locks/default/swiftImport/Package.resolved` in the PR.

After dependency or packaging changes, run `./scripts/verify-published.sh --maven-local` on macOS. It checks the artifacts in a temporary Maven repository and builds a separate KMP app for Android and iOS.

### Use a local SDK build in another app

Run `./gradlew publishLocalM2` or select **Tasks → closed publish → publishLocalM2** in Android Studio. This writes both SDK modules to the local Maven repository, normally `~/.m2/repository`.

In the consuming app’s `settings.gradle.kts`, add this repository before `mavenCentral()` in `dependencyResolutionManagement.repositories`.

```kotlin
mavenLocal {
    content { includeModuleByRegex("io[.]github[.]garbagecan1024", "max-cmp(-.*)?") }
}
```

Follow the [installation guide](docs/guide/installation.md) with the version in `gradle.properties`. Rerun `publishLocalM2` after changing the SDK. Remove the local repository when switching to Maven Central.

### Documentation

Keep the English and Chinese READMEs and guides in sync. Describe how to use the current SDK and its limits. Put change history and test results in the PR. Use literal SDK versions in Markdown so dependency examples work when copied from GitHub.

Preview the site with Node.js 24 and Python 3.

```sh
npm ci --ignore-scripts
npm run docs:dev
```

**API reference** opens the online docs unless a local copy exists. To preview KDoc changes, run `npm run docs:api` on macOS with the Android and iOS build tools above before starting the dev server.

Run `npm run docs:build` on macOS after documentation or version changes. It generates the Dokka reference, builds both languages and checks the rendered links.

### SDK version

Edit `VERSION_NAME` in [gradle.properties](gradle.properties). Android `versionCode` and iOS `CURRENT_PROJECT_VERSION` are independent build numbers.

```sh
./gradlew syncVersion
./gradlew checkVersionConsistency testVersionManagement
```

Commit the updated READMEs, English and Chinese documentation, and `iosApp/Version.xcconfig` together. Keep the current compatibility table between the `sdk-version-current` markers so version sync preserves historical entries.

## Submit a pull request

Use the [PR template](.github/pull_request_template.md) to describe the change, its compatibility impact and how to test it. Include regression tests for behavior changes. Note anything that still requires a device or a live ad network.

Maven Central releases are managed exclusively by the repository owner.
