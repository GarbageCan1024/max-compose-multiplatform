package dev.garbage.max.cmp.gradle

import java.io.File
import java.util.Properties
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.TestExecutable
import org.jetbrains.kotlin.konan.target.KonanTarget

public class MaxCmpIosPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        project.pluginManager.withPlugin("org.jetbrains.kotlin.multiplatform") {
            if (!project.providers.systemProperty("os.name").get().startsWith("Mac", ignoreCase = true)) {
                project.extensions.add("maxCmpIos", MaxCmpIosExtension {})
                return@withPlugin
            }

            val metadata = Properties().apply {
                MaxCmpIosPlugin::class.java.getResourceAsStream("/max-cmp-ios.properties")
                    .use { load(checkNotNull(it)) }
            }
            val max = metadata.getProperty("max.version")
            val ump = metadata.getProperty("ump.version")
            val umpSha = metadata.getProperty("ump.sha256")
            val frameworks = listOf(
                IosFramework(
                    "AppLovinSDK", "appLovin", max, metadata.getProperty("max.sha256"), "maxCmpIosArchive",
                    "https://artifacts.applovin.com/ios/com/applovin/applovin-sdk/AppLovinSDK-$max.xcframework.zip",
                ),
                IosFramework(
                    "UserMessagingPlatform", "ump", ump, umpSha, "maxCmpUmpIosArchive",
                    "https://dl.google.com/googleadmobadssdk/${umpSha.take(16)}/googleusermessagingplatformios-spm-$ump.zip",
                ),
            )
            val offline = project.gradle.startParameter.isOffline
            val downloads = frameworks.associateWith { framework ->
                val local = project.providers.gradleProperty(framework.localProperty)
                project.tasks.register("prepare${framework.name}", PrepareIosFramework::class.java) {
                    group = "build setup"
                    description = "Prepares the verified ${framework.name} iOS XCFramework."
                    frameworkName.set(framework.name)
                    archiveUrl.set(framework.url)
                    checksum.set(framework.sha256)
                    destination.set(project.layout.buildDirectory.dir("max-cmp-ios/${framework.name}-${framework.version}"))
                    offlineMode.set(offline)
                    localArchive.set(project.layout.file(local.map(::File)))
                }
            }

            val kotlin = project.extensions.getByType(KotlinMultiplatformExtension::class.java)
            kotlin.targets.withType(KotlinNativeTarget::class.java).configureEach {
                val slice = IosSlice.forTarget(konanTarget) ?: return@configureEach
                binaries.withType(TestExecutable::class.java).configureEach {
                    for ((framework, task) in downloads) {
                        val root = project.layout.buildDirectory.get().asFile
                        val path = framework.sliceDirectory(root, slice)
                        linkerOpts("-F$path", "-framework", framework.name)
                        if (framework.name == "AppLovinSDK") linkerOpts("-rpath", path)
                        linkTaskProvider.configure { dependsOn(task) }
                    }
                    linkerOpts("-framework", "WebKit", "-framework", "JavaScriptCore")
                }
            }

            project.extensions.add("maxCmpIos", MaxCmpIosExtension { definitions ->
                kotlin.targets.withType(KotlinNativeTarget::class.java).configureEach {
                    val slice = IosSlice.forTarget(konanTarget) ?: return@configureEach
                    for ((framework, task) in downloads) {
                        val interop = compilations.getByName("main").cinterops.create(framework.interopName) {
                            definitionFile.set(definitions.resolve("${framework.name}.def"))
                            val root = project.layout.buildDirectory.get().asFile
                            compilerOpts("-F${framework.sliceDirectory(root, slice)}")
                        }
                        project.tasks.matching { it.name == interop.interopProcessingTaskName }.configureEach {
                            dependsOn(task)
                        }
                    }
                }
            })
        }
    }
}

public class MaxCmpIosExtension internal constructor(private val bind: (File) -> Unit) {
    public fun bindFrameworks(definitionsDirectory: File) {
        bind(definitionsDirectory)
    }
}

private data class IosFramework(
    val name: String,
    val interopName: String,
    val version: String,
    val sha256: String,
    val localProperty: String,
    val url: String,
) {
    fun sliceDirectory(build: File, slice: IosSlice): String =
        build.resolve("max-cmp-ios/$name-$version/$name.xcframework/${slice.path}").absolutePath
}

internal enum class IosSlice(val path: String) {
    Device("ios-arm64"),
    Simulator("ios-arm64_x86_64-simulator");

    companion object {
        fun forTarget(target: KonanTarget): IosSlice? = when (target) {
            KonanTarget.IOS_ARM64 -> Device
            KonanTarget.IOS_SIMULATOR_ARM64 -> Simulator
            else -> null
        }
    }
}
