package dev.garbage.max.cmp.gradle

import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.jetbrains.kotlin.konan.target.KonanTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class IosFrameworkTest {
    @Test
    fun selectsSlicesByArchitecture() {
        assertEquals(IosSlice.Device, IosSlice.forTarget(KonanTarget.IOS_ARM64))
        assertEquals(IosSlice.Simulator, IosSlice.forTarget(KonanTarget.IOS_SIMULATOR_ARM64))
        assertEquals(null, IosSlice.forTarget(KonanTarget.MACOS_ARM64))
    }

    @Test
    fun extractsBothSlicesAndRejectsTraversal() {
        val temp = Files.createTempDirectory("max-cmp-ios-test").toFile()
        try {
            val archive = temp.resolve("test.zip")
            val destination = temp.resolve("output").toPath()
            ZipOutputStream(archive.outputStream()).use { zip ->
                IosSlice.entries.forEach { slice ->
                    val root = "AppLovinSDK.xcframework/${slice.path}/AppLovinSDK.framework"
                    listOf("$root/AppLovinSDK", "$root/Modules/module.modulemap").forEach { name ->
                        zip.putNextEntry(ZipEntry(name))
                        zip.write(byteArrayOf(1))
                        zip.closeEntry()
                    }
                }
            }
            extractFramework(archive.toPath(), destination, "AppLovinSDK")
            assertTrue(Files.isDirectory(destination.resolve("AppLovinSDK.xcframework/${IosSlice.Device.path}")))

            ZipOutputStream(archive.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("AppLovinSDK.xcframework/../../escape"))
                zip.write(byteArrayOf(1))
                zip.closeEntry()
            }
            assertFailsWith<IllegalStateException> { extractFramework(archive.toPath(), destination, "AppLovinSDK") }
        } finally {
            temp.deleteRecursively()
        }
    }
}
