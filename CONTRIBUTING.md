# Contributing

Thank you for contributing to MAX Compose Multiplatform. Use issues for reproducible bugs or API proposals, and keep pull requests focused on one behavior. For SDK integration, read the [English README](README.md) or [简体中文说明](README.zh-CN.md).

## Build from source

Use an existing compatible JDK 17 from any vendor. Set `JAVA_HOME` and the IDE Gradle JVM to the same installation. Use the checked-in Gradle wrapper; dependency versions live in [libs.versions.toml](gradle/libs.versions.toml). Install the Android SDK matching the version catalog. iOS builds require macOS, Xcode and the Apple Silicon simulator/device SDKs.

The Android targets in both SDK modules and `shared`, along with the Android app, target JVM 17. Keep Java source/target compatibility and Kotlin `jvmTarget` aligned when modifying build configuration; the build JDK and output bytecode target are separate settings.

```sh
./gradlew check :androidApp:assembleDebug
./gradlew :max-cmp-core:iosSimulatorArm64Test :max-cmp-compose:iosSimulatorArm64Test :shared:iosSimulatorArm64Test
```

Open `iosApp/MaxCmpApp.xcodeproj`, select scheme `MaxCmp`, and build for an iOS simulator. Device runs require your own signing Team and Bundle Identifier. App settings and test-device configuration are described in the [English app guide](docs/guide/run-apps.md) and [中文运行指南](docs/zh/guide/run-apps.md). Keep local iOS settings in `iosApp/Local.xcconfig` and Android `MAX_APP_*` settings in the root `local.properties`, preserving its `sdk.dir` entry. Android builds read that file directly, so normal Android Studio Sync/Run needs no ad environment variables. Both local files are ignored by Git.

### iOS dependency ownership

`max-cmp-core` declares the two Swift packages with the exact versions from `gradle/libs.versions.toml`. Kotlin generates the Objective-C bindings and publishes SwiftPM metadata for consumers. The included app tracks Kotlin's local linkage package, the Xcode project and both SwiftPM locks. After changing native dependencies, regenerate the linkage from the repository root, resolve packages in Xcode, build the app and review the generated files.

```sh
XCODEPROJ_PATH="$PWD/iosApp/MaxCmpApp.xcodeproj" ./gradlew :shared:integrateLinkagePackage
```

Keep `iosApp/KotlinMultiplatformLinkedPackage/` (including its empty source stubs), the Xcode workspace's `Package.resolved` and `.swiftpm-locks/default/swiftImport/Package.resolved` in version control. Keep downloaded packages and binary artifacts out of commits. The SDK and included app use Kotlin's built-in SwiftPM Import.

After changing publication or dependency settings, verify that an independent KMP app can use the SDK from a local Maven repository.

```sh
./scripts/verify-published.sh
```

The script creates a private Maven repository and a fresh KMP consumer in a system temporary directory. It removes both on exit, including when a check fails. It uses no Central credentials and uploads nothing. The consumer resolves the SDK from that repository and inherits both native packages through Kotlin SwiftPM Import. The checks cover Android assembly, Kotlin/Native simulator tests, device test linkage, first-time Xcode integration, Maven metadata, package versions and unsigned simulator/device builds. Use `--skip-xcode` to skip the app builds and linkage-package check. SwiftPM Import itself requires Xcode.

Install the iOS platform support for your Xcode version and a compatible simulator runtime in **Xcode → Settings → Components**. Check available destinations with `xcodebuild -project iosApp/MaxCmpApp.xcodeproj -scheme MaxCmp -showdestinations`. The verification script uses the generic iOS Simulator and iOS destinations by default. Set `MAX_CMP_SIMULATOR_DESTINATION` or `MAX_CMP_DEVICE_DESTINATION` to select a specific available destination.

### Publish to Maven Local for closed testing

After syncing Gradle in Android Studio, open **Gradle > MaxCMP (root) > Tasks > publishing** and double-click **publishLocal**. The equivalent terminal command is:

```sh
./gradlew publishLocal
```

Run this task on macOS to publish both Android and iOS variants of `max-cmp-core` and `max-cmp-compose`. It retains the normal publication version checks and reads the SDK version from root `VERSION_NAME`. The destination is the local Maven repository, normally `~/.m2/repository`, or the location selected by your Maven configuration. It does not upload to Maven Central and requires no Central credentials or release signing configuration.

In the separate KMP testing app, add the following repository **before remote repositories** in `dependencyResolutionManagement.repositories` in `settings.gradle.kts`:

```kotlin
mavenLocal {
    content { includeGroupAndSubgroups("dev.garbage.max.cmp") }
}
```

Use the SDK's `VERSION_NAME` and follow the iOS linkage step in the README. After SDK changes, run **publishLocal** again, then sync and rebuild the testing app. Remove the testing app's local repository declarations when validating the actual Maven Central release, so local artifacts do not override the published version.

## Documentation

The VitePress site lives in this repository. English guides are in `docs/guide`, with matching Chinese routes in `docs/zh/guide`. The READMEs provide the overview and quick start. Keep language pairs aligned and retain configuration, ownership and native-provider limitations when editing examples.

Use Node.js 24 (see `.nvmrc`), npm and Python 3. From the repository root:

```sh
npm ci --ignore-scripts
npm run docs:dev
```

Before opening a documentation PR, run:

```sh
npm run docs:build
python3 -B -m unittest discover -s scripts/tests -p 'test_*.py'
```

The build runs SDK-version checks and documentation regression tests, then validates the generated HTML's links, assets, anchors and dependency examples. Use `npm run docs:preview` to preview the production site. Commit `package-lock.json` along with intentional documentation dependency changes.

Use `{{ sdkVersion }}` for SDK versions in site Markdown, including Kotlin code fences. The site reads root `gradle.properties` directly and replaces the token before rendering Markdown; navigation, searchable text and copyable snippets use the same version. Do not put a second SDK version in `package.json` or site configuration. Both READMEs remain synchronized by `./gradlew syncVersion`.

### GitHub Pages setup (repository owner)

1. In **Settings > Pages > Build and deployment**, choose **GitHub Actions** as the source. GitHub Free requires a public repository for Pages.
2. In **Settings > Actions > General**, allow the actions used by `.github/workflows/docs.yml`. The workflow requests deployment permissions only for the deploy job; no Central token or signing secret is needed.
3. If the `github-pages` environment has branch restrictions, allow `master`. Leave required reviewers disabled for automatic documentation deployment. Keep the separate Maven `release` environment's owner protections.
4. Push the documentation changes to `master`, or manually run **Documentation** from the Actions tab on that branch. PRs build and check the site without deploying it. If the default branch is renamed, update the workflow's push branch filter and the Pages environment rule.
5. After deployment succeeds, set **About > Website** to `https://garbagecan1024.github.io/max-compose-multiplatform/`. Chinese pages live under `/zh/`. A custom domain is optional.

Only documentation-related changes and `VERSION_NAME` changes trigger the automatic Pages build/deploy. The Pages workflow does not call Gradle publishing or the Maven release workflow. Maven Central staging remains a separate owner-triggered action.

[VitePress deployment](https://vuejs.github.io/vitepress/v1/guide/deploy) · [GitHub Pages workflows](https://docs.github.com/en/pages/getting-started-with-github-pages/using-custom-workflows-with-github-pages)

## Prepare a pull request

- Describe the trigger and resulting behavior, with reproduction steps for a bug.
- Include relevant common/platform regression tests. Validate lifecycle, cancellation and resource cleanup when changing ad flows.
- Run affected checks and state which platform/device/network checks you performed. Documentation-only changes need example and link checks.
- Run `./gradlew :max-cmp-core:checkKotlinAbi :max-cmp-compose:checkKotlinAbi` for public API work. For an intentional signature change, refresh the affected baselines using `updateKotlinAbi` and explain compatibility impact.
- Keep English and Chinese setup/API examples synchronized. Use placeholder values, and keep native SDK types out of common APIs.
- Do not include generated outputs, IDE state, credentials or unrelated formatting changes.

PR CI uses read-only repository permissions and does not receive release credentials. Maintainers review and merge contributions; publishing is a separate owner action.

## Public files and local files

Commit SDK/app sources, tests, ABI baselines, Gradle scripts and wrapper, version catalog, Xcode project/shared scheme/Package.resolved, CI workflows, documentation and license. Build and release scripts belong in the public repository so contributors can reproduce and review the process.

Keep SDK keys, actual device IDs, Central tokens, signing private keys/passwords, `.env` files, local machine configuration and generated artifacts out of Git. `.gitignore` excludes credential files such as `credentials.properties`, `maven-central.properties`, `signing.properties` and `*.local.properties`, plus private-key containers. These ignore rules do not load those files into Gradle. Keep the project's `gradle.properties` public; put private publishing values in GitHub environment secrets or your user-level Gradle configuration, never in the project file. Gitignore cannot hide individual property values or remove a file already tracked by Git.

## Release access (repository owner)

The release workflow is manually dispatched and accepts runs only when the original actor and re-run actor are the personal repository owner, on the default branch. Code pushes, tags, PRs and merges do not trigger a Central upload. Ordinary CI only builds/tests and verifies artifacts in a local repository. Both SDK modules disable automatic release. After a manual upload, the owner must publish the deployment in Central Portal. Forks and PR verification have no access to your publishing credentials. If the project moves to an organization, replace the personal-owner check with a reviewed maintainer allowlist before releasing.

After creating the GitHub repository, configure these settings yourself; workflow YAML does not create protection rules:

1. Protect the default branch with PR review and passing verification. Require your review for release workflows, Gradle publishing/build scripts and related changes; restrict direct pushes and additional administrators.
2. Create an environment named `release`. Allow deployments only from the default branch and add yourself as its sole required reviewer. If you are both initiator and reviewer, leave **Prevent self-review** disabled. Choose administrator-bypass settings according to your ownership policy.
3. Store `MAVEN_CENTRAL_USERNAME`, `MAVEN_CENTRAL_PASSWORD`, `MAVEN_SIGNING_KEY` and `MAVEN_SIGNING_PASSWORD` as **release environment secrets**, not repository-wide secrets. Store `MAVEN_DEVELOPER_ID` and `MAVEN_DEVELOPER_NAME` as release environment variables. These variable/secret names are public; their secret values are private.
4. Verify ownership of the `dev.garbage.max.cmp` namespace in Central Portal and use a token authorized for it. The workflow derives the SCM URL from the GitHub repository and injects publishing credentials only into the upload step.

The only SDK version source is `VERSION_NAME` in the root `gradle.properties`. Both Maven modules and the Android app's `versionName` read that value. Use Python 3 for the version tasks. After editing `VERSION_NAME`, run:

```sh
./gradlew syncVersion
./gradlew checkVersionConsistency testVersionManagement
```

`syncVersion` updates both README dependency examples, the marked current compatibility row, the native-SDK version heading and `iosApp/Version.xcconfig`. The iOS app inherits `MARKETING_VERSION` from that generated file. Review and commit those changes together with `gradle.properties`. Keep historical compatibility rows outside the current-row markers. CI, Gradle `check` and each module's Maven publication tasks detect stale generated versions without rewriting files. `testVersionManagement` exercises upgrades and failure cases in temporary fixtures. These tasks neither build nor upload Maven releases.

The documentation site does not need generated version stamps: its Markdown placeholders and navigation read the same file at build time. Include `npm run docs:build` when verifying a version change so the rendered English and Chinese examples are checked as well.

Application build numbers are independent: maintain Android `versionCode` in `androidApp/build.gradle.kts` and iOS `CURRENT_PROJECT_VERSION` in the Xcode project when distributing host apps. Version synchronization does not change them or any third-party dependency versions. Do not override `VERSION_NAME` through `-P` or environment variables; a different value is rejected. The publication verification script also rejects a `MAX_CMP_VERSION` that differs from the repository version.

Run the SDK tests, device ad checks and isolated consumer verification before manually starting **Stage Maven Central release**. Its optional version input is a confirmation and must match the repository version; leaving it empty uses the repository version. The workflow checks synchronization before validation/upload. Approve the `release` environment job, then review the staged deployment in Central Portal and manually publish it. Pushes, tags and PRs do not trigger this release workflow. Create the GitHub tag/release after the Maven coordinates resolve.

Publishing scripts are not an authorization mechanism by themselves: anyone can build a fork or publish under their own namespace, but publishing to this project's namespace requires your authorized Central credentials. Do not share those credentials with PR contributors.

[GitHub manual workflows](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/manually-run-a-workflow) · [GitHub environment protection](https://docs.github.com/en/actions/reference/workflows-and-actions/deployments-and-environments) · [Central publishing](https://central.sonatype.org/publish/publish-portal-gradle/)
