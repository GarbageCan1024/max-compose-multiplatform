#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
python3 "$root/scripts/versioning.py" check
version="$(python3 "$root/scripts/versioning.py" get --expect-version "${MAX_CMP_VERSION:-}")"
group="dev.garbage.max.cmp"
verification="$root/build/publication-verification"
repo="$verification/repository"
consumer="$verification/consumer"
mkdir -p "$repo" "$consumer"
export MAX_CMP_CHECKOUT="$root" MAX_CMP_VERIFY_MAVEN="$repo" MAX_CMP_VERIFY_VERSION="$version"

"$root/gradlew" -p "$root" --console=plain "-PverificationRepository=$repo" \
    :max-cmp-core:publishAllPublicationsToVerificationRepository \
    :max-cmp-compose:publishAllPublicationsToVerificationRepository \
    :max-cmp-gradle-plugin:publishAllPublicationsToVerificationRepository

namespace_path="${group//./\/}"
require_file() {
    if ! compgen -G "$1" >/dev/null; then
        printf 'Missing published artifact matching %s\n' "$1" >&2
        exit 1
    fi
}
for artifact in max-cmp-core max-cmp-core-android max-cmp-core-iosarm64 max-cmp-core-iossimulatorarm64 \
    max-cmp-compose max-cmp-compose-android max-cmp-compose-iosarm64 max-cmp-compose-iossimulatorarm64; do
    require_file "$repo/$namespace_path/$artifact/$version/$artifact-*.module"
    require_file "$repo/$namespace_path/$artifact/$version/$artifact-*.pom"
done
require_file "$repo/$namespace_path/max-cmp-gradle-plugin/$version/max-cmp-gradle-plugin-*.module"
require_file "$repo/$namespace_path/max-cmp-ios/$group.max-cmp-ios.gradle.plugin/$version/$group.max-cmp-ios.gradle.plugin-*.pom"

cat > "$consumer/settings.gradle.kts" <<'GRADLE'
pluginManagement {
    val localRepository = checkNotNull(System.getenv("MAX_CMP_VERIFY_MAVEN"))
    repositories {
        maven(localRepository) {
            content { includeGroupAndSubgroups("dev.garbage.max.cmp") }
        }
        google {
            content {
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
                includeGroupAndSubgroups("androidx")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("dev.garbage.max.cmp.max-cmp-ios") version checkNotNull(System.getenv("MAX_CMP_VERIFY_VERSION"))
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
val checkout = file(checkNotNull(System.getenv("MAX_CMP_CHECKOUT")))
dependencyResolutionManagement {
    repositories {
        exclusiveContent {
            forRepository { maven(checkNotNull(System.getenv("MAX_CMP_VERIFY_MAVEN"))) }
            filter { includeGroupAndSubgroups("dev.garbage.max.cmp") }
        }
        google {
            content {
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
                includeGroupAndSubgroups("androidx")
            }
        }
        mavenCentral()
    }
    versionCatalogs { create("libs") { from(files(checkout.resolve("gradle/libs.versions.toml"))) } }
}
rootProject.name = "max-cmp-publication-consumer"
include(":shared", ":androidApp")
project(":shared").projectDir = checkout.resolve("shared")
project(":androidApp").projectDir = checkout.resolve("androidApp")
GRADLE
cat > "$consumer/build.gradle.kts" <<'GRADLE'
plugins {
    id("dev.garbage.max.cmp.max-cmp-ios") apply false
    alias(libs.plugins.android.app) apply false
    alias(libs.plugins.android.kmp) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
}
version = providers.gradleProperty("VERSION_NAME").get()
subprojects {
    version = rootProject.version
    layout.buildDirectory.set(rootProject.layout.buildDirectory.dir(project.name))
}
GRADLE
cat > "$consumer/gradle.properties" <<EOF_PROPERTIES
android.useAndroidX=true
kotlin.mpp.enableCInteropCommonization=true
org.gradle.jvmargs=-Xmx4096M -Dfile.encoding=UTF-8
kotlin.daemon.jvmargs=-Xmx3072M
VERSION_NAME=$version
maxCmpAppCoordinates=$group:max-cmp-compose:$version
EOF_PROPERTIES
mkdir -p "$consumer/gradle"
cp "$root/gradle/gradle-daemon-jvm.properties" "$consumer/gradle/"

"$root/gradlew" -p "$consumer" --console=plain \
    :androidApp:assembleDebug :shared:linkDebugTestIosSimulatorArm64 :shared:linkDebugTestIosArm64

if [[ "${1:-}" != --skip-xcode ]]; then
    export MAX_CMP_GRADLE_ROOT="$consumer"
    for platform in Simulator Device; do
        if [[ "$platform" == Simulator ]]; then
            sdk=iphonesimulator
            destination="${MAX_CMP_SIMULATOR_DESTINATION:-generic/platform=iOS Simulator}"
        else
            sdk=iphoneos
            destination="${MAX_CMP_DEVICE_DESTINATION:-generic/platform=iOS}"
        fi
        if [[ "${MAX_CMP_XCODE_USE_SDK:-0}" == 1 ]]; then
            xcodebuild -project "$root/iosApp/MaxCmpApp.xcodeproj" -target MaxCmp -configuration Debug \
                -sdk "$sdk" ARCHS=arm64 CODE_SIGNING_ALLOWED=NO MAX_CMP_GRADLE_ROOT="$consumer" SYMROOT="$verification/xcode-$sdk" \
                OBJROOT="$verification/xcode-$sdk-obj" -clonedSourcePackagesDirPath "$verification/swift-packages" -quiet build
        else
            xcodebuild -project "$root/iosApp/MaxCmpApp.xcodeproj" -scheme MaxCmp -configuration Debug \
                -destination "$destination" ARCHS=arm64 CODE_SIGNING_ALLOWED=NO MAX_CMP_GRADLE_ROOT="$consumer" \
                -derivedDataPath "$verification/xcode-$sdk" -clonedSourcePackagesDirPath "$verification/swift-packages" -quiet build
        fi
    done
fi

printf 'Verified Maven consumer for %s:max-cmp-compose:%s\n' "$group" "$version"
