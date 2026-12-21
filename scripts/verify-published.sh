#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
python3 "$root/scripts/versioning.py" check
version="$(python3 "$root/scripts/versioning.py" get --expect-version "${MAX_CMP_VERSION:-}")"
group="dev.garbage.max.cmp"
verification="$(mktemp -d "${TMPDIR:-/tmp}/max-cmp-verification.XXXXXXXX")"
trap 'rm -rf -- "$verification"' EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM
repo="$verification/repository"
consumer="$verification/consumer"
mkdir -p "$repo"
export MAX_CMP_VERIFY_MAVEN="$repo"

"$root/gradlew" -p "$root" --console=plain "-PverificationRepository=$repo" \
    :max-cmp-core:publishAllPublicationsToVerificationRepository \
    :max-cmp-compose:publishAllPublicationsToVerificationRepository

namespace_path="$(printf '%s' "$group" | tr . /)"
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

metadata="$repo/$namespace_path/max-cmp-core/$version/max-cmp-core-$version-swiftpm-metadata.json"
require_file "$metadata"

# Start with the application sources, without generated packages or local settings.
mkdir -p "$consumer/gradle"
cp -R "$root/gradle/wrapper" "$root/gradle/gradle-daemon-jvm.properties" "$consumer/gradle/"
# The consumer must get native ad dependencies and versions from the SDK.
sed -E '/^(max|ump)-(android|ios)[[:space:]]*=/d' "$root/gradle/libs.versions.toml" > "$consumer/gradle/libs.versions.toml"
cp "$root/gradlew" "$consumer/"
for module in shared androidApp; do
    mkdir -p "$consumer/$module"
    cp -R "$root/$module/src" "$root/$module/build.gradle.kts" "$consumer/$module/"
done

# Only the isolated Maven consumer needs to probe native classes at runtime.
mkdir -p "$consumer/shared/src/iosTest/kotlin"
cat > "$consumer/shared/src/iosTest/kotlin/LinkageTest.kt" <<'KOTLIN'
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

import kotlin.test.Test
import kotlin.test.assertNotNull
import platform.Foundation.NSClassFromString

class LinkageTest {
    @Test
    fun nativeDependenciesAreLinked() {
        assertNotNull(NSClassFromString("ALSdk"))
        assertNotNull(NSClassFromString("UMPConsentForm"))
    }
}
KOTLIN

cat > "$consumer/settings.gradle.kts" <<'GRADLE'
pluginManagement {
    repositories {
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
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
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
}
rootProject.name = "max-cmp-publication-consumer"
include(":shared", ":androidApp")
GRADLE
cat > "$consumer/build.gradle.kts" <<'GRADLE'
plugins {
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
consumer_gradle=("$consumer/gradlew" -p "$consumer" --console=plain)
"${consumer_gradle[@]}" :androidApp:assembleDebug :shared:iosSimulatorArm64Test :shared:linkDebugTestIosArm64

if [[ "${1:-}" != --skip-xcode ]]; then
    app="$consumer/iosApp"
    project="$app/MaxCmpApp.xcodeproj"
    mkdir -p "$project"
    cp -R "$root/iosApp/MaxCmpApp.xcodeproj/xcshareddata" "$project/"
    cp -R "$root/iosApp/App" "$root/iosApp/AdConfiguration.xcconfig" "$root/iosApp/Version.xcconfig" "$app/"
    # Exercise first-time integration without the source project's local package.
    plutil -convert xml1 -o "$project/project.pbxproj" "$root/iosApp/MaxCmpApp.xcodeproj/project.pbxproj"
    python3 - "$project/project.pbxproj" <<'PY'
from pathlib import Path
import plistlib, sys

path = Path(sys.argv[1])
project = plistlib.loads(path.read_bytes())
objects = project["objects"]
linkage = "KotlinMultiplatformLinkedPackage"
removed = {key for key, obj in objects.items() if linkage in (obj.get("relativePath"), obj.get("productName"))}
removed.update(key for key, obj in objects.items() if obj.get("productRef") in removed)
if len(removed) != 3 or any(obj["isa"] == "XCRemoteSwiftPackageReference" for obj in objects.values()):
    raise SystemExit("Expected only the local Kotlin linkage package, product and build file")
for key in removed:
    del objects[key]
for obj in objects.values():
    for field in ("files", "packageReferences", "packageProductDependencies"):
        if field in obj:
            obj[field] = [ref for ref in obj[field] if ref not in removed]
path.write_bytes(plistlib.dumps(project))
PY
    XCODEPROJ_PATH="$project" "${consumer_gradle[@]}" :shared:integrateLinkagePackage
    grep -q 'KotlinMultiplatformLinkedPackage' "$project/project.pbxproj"
    if grep -q 'XCRemoteSwiftPackageReference' "$project/project.pbxproj"; then
        echo 'Consumer unexpectedly links a remote package directly' >&2
        exit 1
    fi
    python3 - "$root" "$app" "$metadata" <<'PY'
from pathlib import Path
import json, re, sys

root, app, metadata = map(Path, sys.argv[1:])
catalog = (root / "gradle/libs.versions.toml").read_text()
versions = dict(re.findall(r'^([a-z]+)-ios\s*=\s*"([^"]+)"', catalog, re.MULTILINE))
expected = {"AppLovinSDK": versions["max"], "GoogleUserMessagingPlatform": versions["ump"]}
deps = json.loads(metadata.read_text())["dependencies"]
published = {p["name"]: d["version"]["value"] for d in deps if d["version"]["type"].endswith(".Exact")
             for p in d["products"]}
if published != expected:
    raise SystemExit(f"Expected exact SwiftPM dependencies {expected}, got {published}")
for directory in (app, root / "iosApp"):
    manifest, = (directory / "KotlinMultiplatformLinkedPackage/subpackages").glob("*/Package.swift")
    text = manifest.read_text()
    for dep in deps:
        url, version = dep["repository"]["value"], dep["version"]["value"]
        if not re.search(r'url:\s*"' + re.escape(url) + r'",\s*exact:\s*"' + re.escape(version) + '"', text):
            raise SystemExit(f"Missing {url} at {version} in {manifest}")
        for product in dep["products"]:
            if f'name: "{product["name"]}"' not in text:
                raise SystemExit(f"Missing {product['name']} in {manifest}")
print(f"Verified transitive SwiftPM products {published}")
PY

    for platform in Simulator Device; do
        if [[ "$platform" == Simulator ]]; then
            sdk=iphonesimulator
            destination="${MAX_CMP_SIMULATOR_DESTINATION:-generic/platform=iOS Simulator}"
        else
            sdk=iphoneos
            destination="${MAX_CMP_DEVICE_DESTINATION:-generic/platform=iOS}"
        fi
        xcodebuild -project "$project" -scheme MaxCmp -configuration Debug \
            -destination "$destination" ARCHS=arm64 CODE_SIGNING_ALLOWED=NO \
            -derivedDataPath "$consumer/xcode-$sdk" -clonedSourcePackagesDirPath "$consumer/swift-packages" -quiet build
        product="$consumer/xcode-$sdk/Build/Products/Debug-$sdk/MaxCmp.app"
        require_file "$product/Frameworks/AppLovinSDK.framework/AppLovinSDK"
        binary="$product/MaxCmp"
        if [[ -f "$product/MaxCmp.debug.dylib" ]]; then
            binary="$product/MaxCmp.debug.dylib"
        fi
        xcrun otool -L "$binary" | grep 'AppLovinSDK.framework/AppLovinSDK'
        xcrun nm -g "$binary" | grep 'OBJC_CLASS_\$_UMPConsentForm$'
    done
fi

printf 'Verified Maven consumer for %s:max-cmp-compose:%s\n' "$group" "$version"
