# Contributing

For SDK integration in another KMP project, use the [English README](README.md) or [中文接入说明](README.zh-CN.md). This guide covers working on the SDK and its host apps.

## Build and run from source

Use the Gradle wrapper from the repository root. Set `JAVA_HOME` and the IDE Gradle JVM to the same JDK 17 installation. Use Python 3 for the version checks.

| Target | Requirements | Run |
| --- | --- | --- |
| Android | Android SDK Platform 37 and Build Tools 37.0.0 | Sync Gradle in Android Studio and run `androidApp`. |
| iOS | macOS with Xcode, iOS platform support and a device or Apple Silicon simulator running iOS 27.3 or later | Open `iosApp/MaxCmpApp.xcodeproj` and select the `MaxCmp` scheme. |

The host apps share the Compose UI in `shared`. Follow [Run the included apps](docs/guide/run-apps.md) or [运行仓库内应用](docs/zh/guide/run-apps.md) for ad units, test devices and UMP settings. Native layout preview works without credentials.

## Check a change

Run the checks for the affected modules. The [verification workflow](.github/workflows/verify.yml) defines the CI jobs.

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

### Native dependencies and Maven integration

Manage MAX and UMP versions in the [version catalog](gradle/libs.versions.toml). After changing iOS dependencies, close Xcode and regenerate the app’s linkage package.

```sh
XCODEPROJ_PATH="$PWD/iosApp/MaxCmpApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

Resolve packages in Xcode and build the app. Include changes to the Xcode project, `iosApp/KotlinMultiplatformLinkedPackage/`, the Xcode workspace’s `Package.resolved` and `.swiftpm-locks/default/swiftImport/Package.resolved`.

After dependency or publishing changes, run `./scripts/verify-published.sh --maven-local` on macOS. It directs `publishLocalM2` into a temporary repository and builds an independent KMP app. The check covers source archives, AAR consumer rules, Android Debug and R8 Release, Kotlin/Native tests, Xcode simulator and unsigned device builds including Release. Omit the flag to test the file-based verification repository.

Keep both SDK AARs unobfuscated. The host applies R8 to the final app. Maintain targeted rules in each module’s `consumer-rules.pro` and verify them without host-specific keep rules.

### Closed testing with Maven Local

After syncing Gradle in Android Studio, double-click **Gradle → MaxCMP (root) → Tasks → closed publish → publishLocalM2** or run `./gradlew publishLocalM2`. This task runs `publishToMavenLocal` for both SDK modules and writes their artifacts to the local Maven repository (by default `~/.m2/repository`).

In the consuming app, place the following block before `mavenCentral()` in `dependencyResolutionManagement.repositories`.

```kotlin
mavenLocal {
    content { includeGroupAndSubgroups("dev.garbage.max.cmp") }
}
```

Follow the [installation guide](docs/guide/installation.md) using the version from `gradle.properties`. After SDK changes, rerun `publishLocalM2` and rebuild the app. Remove this local repository when switching back to Maven Central.

### Documentation

Keep both READMEs focused on setup and a first ad. Update matching pages in `docs/guide` and `docs/zh/guide`. Use `{{ sdkVersion }}` in site Markdown, including dependency examples. Use Node.js 24, npm and Python 3.

```sh
npm ci --ignore-scripts
npm run docs:dev
```

Run the following checks before submitting changes to the guides or version references.

```sh
npm run docs:build
python3 -B -m unittest discover -s scripts/tests -p 'test_*.py'
```

## Submit a pull request

- Keep each PR focused. Describe the behavior and how to reproduce a bug or exercise a new API.
- Add regression tests for affected behavior and update examples in both languages.
- List the checks you ran and any scenarios that require a device or live ad network.
- Follow the [repository conventions](AGENTS.md). Use placeholders for credentials and device identifiers.

## Maintainers

### SDK version

Edit `VERSION_NAME` in the root [gradle.properties](gradle.properties). Both Maven modules and Android `versionName` read it directly. Synchronize the READMEs and `iosApp/Version.xcconfig`, then commit those changes with `gradle.properties`.

```sh
./gradlew syncVersion
./gradlew checkVersionConsistency testVersionManagement
npm run docs:build
```

Maintain Android `versionCode` and iOS `CURRENT_PROJECT_VERSION` independently.

### Documentation and releases

- **GitHub Pages** uses the [Documentation workflow](.github/workflows/docs.yml). Set the Pages source to **GitHub Actions**. Changes matching its path filters on `master` deploy automatically. Pull requests only build and check the site.
- **Maven Central** requires manual action by the repository owner. Keep Central credentials and signing keys in the protected `release` environment. After the SDK, device and Maven integration checks pass, run [Stage Maven Central release](.github/workflows/release.yml) on the default branch. Review and publish the staged deployment in Central Portal, then create the GitHub tag and release once the artifacts resolve.
