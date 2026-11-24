package dev.garbage.max.cmp.gradle

import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.ZipFile
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

@CacheableTask
public abstract class PrepareIosFramework : DefaultTask() {
    @get:Input
    public abstract val frameworkName: Property<String>

    @get:Input
    public abstract val archiveUrl: Property<String>

    @get:Input
    public abstract val checksum: Property<String>

    @get:Optional
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    public abstract val localArchive: RegularFileProperty

    @get:OutputDirectory
    public abstract val destination: DirectoryProperty

    @get:Internal
    public abstract val offlineMode: Property<Boolean>

    @TaskAction
    internal fun prepare() {
        val zip = temporaryDir.resolve("max-sdk.zip")
        val archive = localArchive.asFile.orNull ?: run {
            if (offlineMode.get()) {
                throw GradleException("${frameworkName.get()} is unavailable offline. Supply its verified ZIP as a Gradle property.")
            }
            URI.create(archiveUrl.get()).toURL().openConnection().apply {
                connectTimeout = 15_000
                readTimeout = 60_000
            }.getInputStream().use { input -> zip.outputStream().use { input.copyTo(it) } }
            zip
        }

        val hash = MessageDigest.getInstance("SHA-256")
        archive.inputStream().buffered().use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                hash.update(buffer, 0, count)
            }
        }
        check(HexFormat.of().formatHex(hash.digest()).equals(checksum.get(), ignoreCase = true)) {
            "${frameworkName.get()} archive checksum mismatch."
        }

        val staging = Files.createTempDirectory(temporaryDir.toPath(), "max-sdk-")
        try {
            extractFramework(archive.toPath(), staging, frameworkName.get())
            val target = destination.get().asFile
            check(target.deleteRecursively())
            staging.toFile().copyRecursively(target, overwrite = true)
        } finally {
            staging.toFile().deleteRecursively()
            zip.delete()
        }
    }
}

internal fun extractFramework(archive: Path, staging: Path, frameworkName: String) {
    ZipFile(archive.toFile()).use { zip ->
        for (entry in zip.entries()) {
            if (!entry.name.startsWith("$frameworkName.xcframework/")) continue
            val entryPath = staging.resolve(entry.name).normalize()
            check(entryPath.startsWith(staging.resolve("$frameworkName.xcframework"))) { "Invalid XCFramework ZIP entry." }
            if (entry.isDirectory) {
                Files.createDirectories(entryPath)
            } else {
                Files.createDirectories(entryPath.parent)
                zip.getInputStream(entry).use { Files.copy(it, entryPath) }
            }
        }
    }
    for (slice in IosSlice.entries) {
        val framework = staging.resolve("$frameworkName.xcframework/${slice.path}/$frameworkName.framework")
        check(Files.isRegularFile(framework.resolve(frameworkName)) &&
            Files.isRegularFile(framework.resolve("Modules/module.modulemap"))) {
            "$frameworkName is missing the ${slice.name} binary or module map."
        }
    }
}
