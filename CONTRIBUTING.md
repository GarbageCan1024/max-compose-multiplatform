# Contributing

To use the SDK in your own app, start with the [English README](README.md) or [中文接入说明](README.zh-CN.md). For SDK changes, see the [module boundaries and conventions](AGENTS.md).

## Report a problem or suggest a feature

Use the [bug report](https://github.com/GarbageCan1024/max-compose-multiplatform/issues/new?template=bug_report.yml) or [feature request](https://github.com/GarbageCan1024/max-compose-multiplatform/issues/new?template=feature_request.yml) form. English and Chinese are welcome. Remove credentials, real ad and device IDs, and personal data from examples and attachments.

## Run the project

Use the Gradle wrapper from the repository root. Set `JAVA_HOME` and the IDE Gradle JVM to JDK 21. The Android modules target JVM 17. The version checks require Python 3.

| Host | Requirements | Run |
| --- | --- | --- |
| Android | Android SDK Platform 37 and Build Tools 37.0.0 | Sync Gradle in Android Studio and run `androidApp`. |
| iOS | macOS, Xcode and an iOS 27.3 or later device or Apple Silicon simulator | Open `iosApp/MaxCmpApp.xcodeproj` and run the `MaxCmp` scheme. |

For test devices, ad units and UMP settings, see [Run the included apps](docs/guide/run-apps.md) or [运行仓库内应用](docs/zh/guide/run-apps.md).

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

Document public APIs in KDoc. To preview the HTML included in each module’s `javadoc.jar`, run
`./gradlew :max-cmp-core:dokkaGeneratePublicationHtml :max-cmp-compose:dokkaGeneratePublicationHtml`
and open the module’s `build/dokka/html/index.html`.

### Native dependencies and packaging

- Maintain MAX and UMP versions in the [version catalog](gradle/libs.versions.toml). Keep the compatibility tables in both READMEs and guides in sync.
- Ship unobfuscated AARs with each module’s `consumer-rules.pro`. The Android host applies R8.
- Keep [LICENSE](LICENSE) and [NOTICE](NOTICE) with the SDK archives. Review third-party notices when changing native dependencies.
- After changing iOS dependencies, close Xcode and regenerate the linkage package.

```sh
XCODEPROJ_PATH="$PWD/iosApp/MaxCmpApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

Resolve packages in Xcode. Include the updated project, `iosApp/KotlinMultiplatformLinkedPackage/`, the workspace’s `Package.resolved` and `.swiftpm-locks/default/swiftImport/Package.resolved` in the PR.

After dependency or packaging changes, run `./scripts/verify-published.sh --maven-local` on macOS. It checks the artifacts and builds an independent Android and iOS app using a temporary Maven repository.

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

Use Node.js 24 and Python 3. Keep the quick starts and matching guides in `docs/guide` and `docs/zh/guide` aligned. Use `{{ sdkVersion }}` in site Markdown.

```sh
npm ci --ignore-scripts
npm run docs:dev
```

Before submitting documentation or version changes, run both checks.

```sh
npm run docs:build
python3 -B -m unittest discover -s scripts/tests -p 'test_*.py'
```

## Submit a pull request

Keep the PR focused. Use the [PR template](.github/pull_request_template.md) to describe the behavior, how to exercise it, which checks passed and what still requires a device or a live ad network. Include regression tests and update the relevant examples in both languages.

## Maintainers

Maven Central releases are managed exclusively by the repository owner.

### Versions and documentation

Edit `VERSION_NAME` in [gradle.properties](gradle.properties). Run the following commands and commit the synchronized READMEs and `iosApp/Version.xcconfig` with the version change.

```sh
./gradlew syncVersion
./gradlew checkVersionConsistency testVersionManagement
npm run docs:build
```

Android `versionCode` and iOS `CURRENT_PROJECT_VERSION` are independent build numbers.

GitHub Pages uses the [Documentation workflow](.github/workflows/docs.yml). Select **GitHub Actions** as the Pages source. Matching changes on `master` deploy automatically.
