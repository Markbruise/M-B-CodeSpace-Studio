package com.markbruise.codespace

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtensionManagementTest {
    @Test
    fun importSettingsPermissionsStorageUpdateAndUninstallWork() {
        withTemporaryManager { root ->
            val original = manifest(version = "1.0.0")
            val originalArchive = packageArchive(original)
            val remote = FakeExtensionRemote()
            val manager = ExtensionManager(root, remote)

            val installed = manager.importPackage(ByteArrayInputStream(originalArchive))
            assertEquals(original.identifier, installed.manifest.identifier)
            assertFalse(installed.enabled)
            assertTrue(installed.grantedPermissions.isEmpty())
            assertThrows(IOException::class.java) { manager.apiFor(original.identifier) }

            manager.setEnabled(original.identifier, true)
            manager.setPermissionGranted(original.identifier, ExtensionPermission.PROJECT_READ, true)
            manager.setSetting(original.identifier, "label", "Warm palette")
            val api = manager.apiFor(original.identifier)
            assertTrue(api.hasPermission(ExtensionPermission.PROJECT_READ))
            api.storage.put("last-file", "src/main.kt")
            assertEquals("src/main.kt", api.storage.get("last-file"))

            val updatedManifest = manifest(version = "1.1.0")
            val updatedArchive = packageArchive(updatedManifest)
            remote.packageBytes = updatedArchive
            val marketplaceItem =
                MarketplaceExtension(
                    manifest = updatedManifest,
                    packageUrl = "https://extensions.example.org/color-tools.mbextension",
                    sha256 = sha256(updatedArchive),
                )
            val updated =
                manager.updateFromMarketplace(
                    marketplaceItem,
                    "https://extensions.example.org/catalog.json",
                )

            assertTrue(updated.enabled)
            assertTrue(ExtensionPermission.PROJECT_READ in updated.grantedPermissions)
            assertEquals("Warm palette", updated.settingValues["label"])
            assertEquals(1, manager.installed().size)

            manager.setEnabled(original.identifier, false)
            assertFalse(api.hasPermission(ExtensionPermission.PROJECT_READ))
            assertThrows(IOException::class.java) { api.storage.get("last-file") }
            manager.uninstall(original.identifier)
            assertTrue(manager.installed().isEmpty())
            assertThrows(IOException::class.java) { api.storage.get("last-file") }
        }
    }

    @Test
    fun rejectsUnsafePackagesIncompatibleManifestsAndBadMarketplaceDigests() {
        withTemporaryManager { root ->
            val manager = ExtensionManager(root)
            val unsafeArchive = packageArchive(manifest(), entryName = "../manifest.json")
            assertThrows(IOException::class.java) {
                manager.importPackage(ByteArrayInputStream(unsafeArchive))
            }

            val incompatible = manifest(minimumStudioVersion = "0.2.0")
            assertThrows(IOException::class.java) {
                manager.importPackage(ByteArrayInputStream(packageArchive(incompatible)))
            }
            assertTrue(manager.installed().isEmpty())

            val itemManifest = manifest()
            val archive = packageArchive(itemManifest)
            val remote = FakeExtensionRemote().apply { packageBytes = archive }
            val remoteManager = ExtensionManager(root, remote)
            val item =
                MarketplaceExtension(
                    manifest = itemManifest,
                    packageUrl = "https://extensions.example.org/color-tools.mbextension",
                    sha256 = "0".repeat(64),
                )
            assertThrows(IOException::class.java) {
                remoteManager.installFromMarketplace(item, "https://extensions.example.org/catalog.json")
            }
            assertTrue(remoteManager.installed().isEmpty())
            assertThrows(IOException::class.java) {
                remoteManager.addMarketplace("Insecure", "http://extensions.example.org/catalog.json")
            }
        }
    }

    private fun withTemporaryManager(block: (File) -> Unit) {
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "extensions-test-${UUID.randomUUID()}")
        try {
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun manifest(
        version: String = "1.0.0",
        minimumStudioVersion: String? = "0.1.0",
    ) = ExtensionManifest(
        identifier = "example.color-tools",
        name = "Color Tools",
        version = version,
        author = "Example Studio",
        description = "Color-related editor tools.",
        apiVersion = 1,
        minimumStudioVersion = minimumStudioVersion,
        maximumStudioVersion = null,
        permissions = setOf(ExtensionPermission.PROJECT_READ),
        activationEvents = setOf("onFileOpen"),
        settings = listOf(
            ExtensionSettingDefinition(
                key = "label",
                label = "Palette label",
                type = ExtensionSettingType.TEXT,
                defaultValue = "",
            ),
        ),
    )

    private fun packageArchive(
        manifest: ExtensionManifest,
        entryName: String = "manifest.json",
    ): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(entryName))
            zip.write(manifest.toJson().toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return output.toByteArray()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private class FakeExtensionRemote : ExtensionRemote {
        var packageBytes: ByteArray = byteArrayOf()

        override fun browse(catalogUrl: String): List<MarketplaceExtension> = emptyList()

        override fun openPackage(packageUrl: String): InputStream =
            ByteArrayInputStream(packageBytes)
    }
}
