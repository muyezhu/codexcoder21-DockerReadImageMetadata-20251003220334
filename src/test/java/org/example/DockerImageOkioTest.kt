package org.example

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import okio.FileSystem
import okio.Path.Companion.toPath
import java.io.File
import java.io.FileOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry

class DockerImageOkioTest {

    private val TEST_TARBALL_PATH = "./test-okio-image.tar"
    private val MANIFEST_CONTENT = """
        [
          {
            "Config": "config.json",
            "RepoTags": [
              "test/okio:latest"
            ],
            "Layers": [
              "layer1.tar"
            ]
          }
        ]
    """.trimIndent()
    private val CONFIG_CONTENT = """
        {
          "architecture": "amd64",
          "os": "linux"
        }
    """.trimIndent()

    @BeforeEach
    fun setup() {
        // Create a dummy tarball for testing
        createDummyTarball()
    }

    @AfterEach
    fun teardown() {
        // Clean up the dummy tarball
        File(TEST_TARBALL_PATH).delete()
    }

    private fun createDummyTarball() {
        TarArchiveOutputStream(FileOutputStream(TEST_TARBALL_PATH)).use { tarOutput ->
            // Add manifest.json
            val manifestEntry = TarArchiveEntry("manifest.json")
            val manifestBytes = MANIFEST_CONTENT.toByteArray(Charsets.UTF_8)
            manifestEntry.size = manifestBytes.size.toLong()
            tarOutput.putArchiveEntry(manifestEntry)
            tarOutput.write(manifestBytes)
            tarOutput.closeArchiveEntry()

            // Add config.json
            val configEntry = TarArchiveEntry("config.json")
            val configBytes = CONFIG_CONTENT.toByteArray(Charsets.UTF_8)
            configEntry.size = configBytes.size.toLong()
            tarOutput.putArchiveEntry(configEntry)
            tarOutput.write(configBytes)
            tarOutput.closeArchiveEntry()
        }
    }

    @Test
    fun testDockerImageWithOkioConstructor() {
        // Test using the Okio FileSystem and Path constructor directly
        val dockerImage = DockerImage(FileSystem.SYSTEM, TEST_TARBALL_PATH.toPath())
        
        val manifest = dockerImage.getManifest()
        assertNotNull(manifest)
        
        val tags = dockerImage.getTags()
        assertEquals(1, tags.size)
        assertEquals("test/okio:latest", tags[0])
        
        val config = dockerImage.getConfig()
        assertNotNull(config)
        assertEquals("amd64", config!!["architecture"].asText())
    }

    @Test
    fun testDockerImageWithFileConstructor() {
        // Test using the top-level function with Java File
        val file = File(TEST_TARBALL_PATH)
        val dockerImage = DockerImage(file)
        
        val manifest = dockerImage.getManifest()
        assertNotNull(manifest)
        
        val tags = dockerImage.getTags()
        assertEquals(1, tags.size)
        assertEquals("test/okio:latest", tags[0])
        
        val config = dockerImage.getConfig()
        assertNotNull(config)
        assertEquals("amd64", config!!["architecture"].asText())
    }

    @Test
    fun testBothConstructorsProduceSameResult() {
        // Create instances using both methods
        val dockerImageOkio = DockerImage(FileSystem.SYSTEM, TEST_TARBALL_PATH.toPath())
        val dockerImageFile = DockerImage(File(TEST_TARBALL_PATH))
        
        // Verify both produce the same results
        val tagsOkio = dockerImageOkio.getTags()
        val tagsFile = dockerImageFile.getTags()
        assertEquals(tagsOkio, tagsFile)
        
        // Check manifest
        val manifestOkio = dockerImageOkio.getManifest()
        val manifestFile = dockerImageFile.getManifest()
        assertNotNull(manifestOkio)
        assertNotNull(manifestFile)
        assertEquals(manifestOkio.toString(), manifestFile.toString())
        
        // Check config
        val configOkio = dockerImageOkio.getConfig()
        val configFile = dockerImageFile.getConfig()
        assertNotNull(configOkio)
        assertNotNull(configFile)
        assertEquals(configOkio.toString(), configFile.toString())
    }
}