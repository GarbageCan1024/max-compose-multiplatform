#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
python3 "$root/scripts/versioning.py" check
version="$(python3 "$root/scripts/versioning.py" get --expect-version "${MAX_CMP_VERSION:-}")"
group="io.github.garbagecan1024"
verification="$(mktemp -d "${TMPDIR:-/tmp}/max-cmp-verification.XXXXXXXX")"
trap 'rm -rf -- "$verification"' EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM
repo="$verification/repository"
consumer="$verification/consumer"
mkdir -p "$repo"
export MAX_CMP_VERIFY_MAVEN="$repo"
skip_xcode=false
maven_local=false
for option in "$@"; do
    case "$option" in
        --skip-xcode) skip_xcode=true ;;
        --maven-local) maven_local=true ;;
        *) echo "Unknown option: $option" >&2; exit 2 ;;
    esac
done
if $maven_local; then
    "$root/gradlew" -p "$root" --console=plain "-Dmaven.repo.local=$repo" publishLocalM2
else
    "$root/gradlew" -p "$root" --console=plain "-PverificationRepository=$repo" \
        :max-cmp-core:publishAllPublicationsToVerificationRepository \
        :max-cmp-compose:publishAllPublicationsToVerificationRepository
fi

namespace_path="$(printf '%s' "$group" | tr . /)"
require_file() {
    if ! compgen -G "$1" >/dev/null; then
        printf 'Missing published artifact matching %s\n' "$1" >&2
        exit 1
    fi
}
for artifact in max-cmp-core max-cmp-core-android max-cmp-core-iosarm64 max-cmp-core-iossimulatorarm64 \
    max-cmp max-cmp-android max-cmp-iosarm64 max-cmp-iossimulatorarm64; do
    require_file "$repo/$namespace_path/$artifact/$version/$artifact-*.module"
    require_file "$repo/$namespace_path/$artifact/$version/$artifact-*.pom"
done

metadata="$repo/$namespace_path/max-cmp-core/$version/max-cmp-core-$version-swiftpm-metadata.json"
require_file "$metadata"
python3 -B "$root/scripts/check_klib.py" "$repo/$namespace_path" "$version" "$group"

python3 - "$root" "$repo/$namespace_path" "$version" <<'PY'
import io, json, pathlib, sys, zipfile
import xml.etree.ElementTree as ET
from html.parser import HTMLParser


class ApiIndex(HTMLParser):
    def __init__(self, html):
        super().__init__()
        self.links = set()
        self.text = []
        self.feed(html)
        self.close()

    def handle_starttag(self, tag, attrs):
        if tag == "a":
            self.links.add(dict(attrs).get("href"))

    def handle_data(self, text):
        self.text.append(text)


root, repo, version = sys.argv[1:]
notices = {name: pathlib.Path(root, name).read_bytes() for name in ("LICENSE", "NOTICE")}
for path in pathlib.Path(repo).glob(f"max-cmp*/{version}/*.pom"):
    publication = ET.parse(path)
    for field in (
        "name", "description", "url", "licenses/license/name", "licenses/license/url",
        "licenses/license/distribution", "developers/developer/id", "developers/developer/name",
        "developers/developer/url", "scm/url", "scm/connection", "scm/developerConnection",
        "issueManagement/system", "issueManagement/url",
    ):
        values = publication.findall("{*}" + field.replace("/", "/{*}"))
        if len(values) != 1 or not (values[0].text or "").strip():
            raise SystemExit(f"Expected one non-empty {field} in {path.name}")

    for artifact in path.parent.iterdir():
        if artifact.suffix not in {".aar", ".jar", ".klib"}:
            continue
        prefix = "default/resources/META-INF" if artifact.suffix == ".klib" else "META-INF"
        with zipfile.ZipFile(artifact) as archive:
            for name, contents in notices.items():
                entry = f"{prefix}/{name}"
                if archive.namelist().count(entry) != 1 or archive.read(entry) != contents:
                    raise SystemExit(f"Missing, duplicate or stale {entry} in {artifact.name}")

    artifact_id = path.parent.parent.name
    module_id = "max-cmp-core" if artifact_id.startswith("max-cmp-core") else "max-cmp"
    javadoc = path.with_name(f"{path.stem}-javadoc.jar")
    with zipfile.ZipFile(javadoc) as archive:
        entries = [n for n in archive.namelist() if not n.startswith("META-INF/")]
        if entries != ["index.html"] or javadoc.stat().st_size > 32 * 1024:
            raise SystemExit(f"Expected a lightweight API index in {javadoc.name}")
        index = ApiIndex(archive.read("index.html").decode())
        url = f"https://garbagecan1024.github.io/max-compose-multiplatform/api/{module_id}/index.html"
        if url not in index.links or f"io.github.garbagecan1024:{module_id}:{version}" not in "".join(index.text):
            raise SystemExit(f"Incorrect API link or coordinates in {javadoc.name}")

    sources = path.with_name(f"{path.stem}-sources.jar")
    metadata = json.loads(path.with_suffix(".module").read_text())
    # Gradle's logical file name can retain the project name. Consumers fetch the published URL.
    if not any(f["url"] == sources.name for v in metadata["variants"]
               if v.get("attributes", {}).get("org.gradle.docstype") == "sources"
               for f in v.get("files", [])):
        raise SystemExit(f"Missing source variant for {artifact_id}")
    project = pathlib.Path(root, "max-cmp-compose" if module_id == "max-cmp" else module_id)
    # The KMP metadata publication also includes the shared iOS source set.
    platform = "androidMain" if artifact_id.endswith("-android") else "iosMain"
    with zipfile.ZipFile(sources) as archive:
        for source_set in ("commonMain", platform):
            base = project / "src" / source_set / "kotlin"
            for source in base.rglob("*.kt"):
                entry = f"{source_set}/{source.relative_to(base)}"
                if archive.namelist().count(entry) != 1 or archive.read(entry) != source.read_bytes():
                    raise SystemExit(f"Missing, duplicate or stale {entry} in {sources.name}")
    print(f"Verified POM, API index, sources and notices for {path.stem}")

pom = ET.parse(pathlib.Path(repo, "max-cmp", version, f"max-cmp-{version}.pom"))
compile_deps = {
    (dep.findtext("{*}groupId"), dep.findtext("{*}artifactId"))
    for dep in pom.findall(".//{*}dependency") if dep.findtext("{*}scope", "compile") == "compile"
}
if (repo_group := pom.findtext("{*}groupId")) != "io.github.garbagecan1024" or pom.findtext("{*}artifactId") != "max-cmp":
    raise SystemExit("Wrong MAX entry point coordinates")
if (repo_group, "max-cmp-core") not in compile_deps:
    raise SystemExit("Missing public dependency on max-cmp-core")
for name in ("runtime", "ui", "foundation"):
    if (f"org.jetbrains.compose.{name}", name) not in compile_deps:
        raise SystemExit(f"Missing compile dependency for Compose {name} in the root POM")

for module in ("max-cmp-core", "max-cmp-compose"):
    artifact = "max-cmp-core-android" if module == "max-cmp-core" else "max-cmp-android"
    folder = pathlib.Path(repo, artifact, version)
    aar = folder / f"{artifact}-{version}.aar"
    project = pathlib.Path(root, module)
    with zipfile.ZipFile(aar) as archive:
        rules = archive.read("proguard.txt").decode()
        expected = (project / "consumer-rules.pro").read_text().splitlines()
        if not any(line.startswith("-keep,") for line in expected) or any(
            line not in rules for line in expected if line.startswith("-")
        ):
            raise SystemExit(f"Missing consumer rules in {aar.name}")
        with zipfile.ZipFile(io.BytesIO(archive.read("classes.jar"))) as classes:
            entries = set(classes.namelist())
            if not any(e.endswith(".kotlin_module") for e in entries):
                raise SystemExit(f"Missing Kotlin metadata in {aar.name}")
            implementation = "MaxEngine" if module == "max-cmp-core" else "compose/AndroidViewBinding"
            if f"dev/garbage/max/cmp/{implementation}.class" not in entries:
                raise SystemExit(f"Expected original implementation class names in {aar.name}")
            for line in (project / "api/android" / f"{module}.api").read_text().splitlines():
                if line.startswith("public ") and line.endswith(" {"):
                    name = line.split(" class ", 1)[1].split()[0]
                    if f"{name}.class" not in entries:
                        raise SystemExit(f"Missing public type {name} in {aar.name}")
    print(f"Verified {aar.name} and consumer rules")
PY

# Start with the application sources, without generated packages or local settings.
mkdir -p "$consumer/gradle"
# Android Studio can provide the SDK path solely through local.properties.
if [[ -z "${ANDROID_HOME:-}" && -z "${ANDROID_SDK_ROOT:-}" && -f "$root/local.properties" ]]; then
    sed -n '/^sdk\.dir=/p' "$root/local.properties" > "$consumer/local.properties"
fi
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
            forRepository {
                if (providers.gradleProperty("verifyMavenLocal").orNull == "true") mavenLocal()
                else maven(checkNotNull(System.getenv("MAX_CMP_VERIFY_MAVEN")))
            }
            filter { includeGroup("io.github.garbagecan1024") }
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
maxCmpAppCoordinates=$group:max-cmp:$version
EOF_PROPERTIES
consumer_gradle=("$consumer/gradlew" -p "$consumer" --console=plain)
if $maven_local; then
    # Apply to Xcode's nested Gradle invocation as well.
    printf 'verifyMavenLocal=true\nsystemProp.maven.repo.local=%s\n' "$repo" >> "$consumer/gradle.properties"
fi
"${consumer_gradle[@]}" :androidApp:assembleDebug :androidApp:assembleRelease :shared:iosSimulatorArm64Test :shared:linkDebugTestIosArm64
require_file "$consumer/build/androidApp/outputs/apk/release/*.apk"
test -s "$consumer/build/androidApp/outputs/mapping/release/mapping.txt"
for type in MaxAdEvent MaxLoadState; do
    grep -Fq "dev.garbage.max.cmp.$type" "$consumer/build/androidApp/outputs/mapping/release/configuration.txt"
done

if ! $skip_xcode; then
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

    for platform in Simulator Device DeviceRelease; do
        configuration=Debug
        if [[ "$platform" == DeviceRelease ]]; then configuration=Release; fi
        if [[ "$platform" == Simulator ]]; then
            sdk=iphonesimulator
            destination="${MAX_CMP_SIMULATOR_DESTINATION:-generic/platform=iOS Simulator}"
        else
            sdk=iphoneos
            destination="${MAX_CMP_DEVICE_DESTINATION:-generic/platform=iOS}"
        fi
        echo "Building $configuration for $sdk"
        xcodebuild -project "$project" -scheme MaxCmp -configuration "$configuration" \
            -destination "$destination" ARCHS=arm64 CODE_SIGNING_ALLOWED=NO \
            -derivedDataPath "$consumer/xcode-$sdk" -clonedSourcePackagesDirPath "$consumer/swift-packages" -quiet build
        product="$consumer/xcode-$sdk/Build/Products/$configuration-$sdk/MaxCmp.app"
        require_file "$product/Frameworks/AppLovinSDK.framework/AppLovinSDK"
        binary="$product/MaxCmp"
        if [[ -f "$product/MaxCmp.debug.dylib" ]]; then
            binary="$product/MaxCmp.debug.dylib"
        fi
        xcrun otool -L "$binary" | grep 'AppLovinSDK.framework/AppLovinSDK'
        symbols="$binary"
        if [[ "$configuration" == Release ]]; then
            # Release keeps debug symbols in a separate dSYM. Check the class in the shipped binary.
            symbols="$product.dSYM/Contents/Resources/DWARF/MaxCmp"
            require_file "$symbols"
            xcrun otool -v -s __TEXT __objc_classname "$binary" | grep -E '[[:space:]]UMPConsentForm$'
            python3 - "$binary" "$root" "$verification" <<'PY'
from pathlib import Path
import sys

binary = Path(sys.argv[1]).read_bytes()
for directory in (Path.home(), Path(sys.argv[2]), Path(sys.argv[3])):
    if directory.parent != directory and (str(directory) + "/").encode() in binary:
        raise SystemExit("Local build path in the iOS Release executable")
print("Verified iOS Release executable has no local build paths")
PY
        fi
        xcrun nm -g "$symbols" | grep 'OBJC_CLASS_\$_UMPConsentForm$'
    done
fi

printf 'Verified Maven consumer for %s:max-cmp:%s\n' "$group" "$version"
