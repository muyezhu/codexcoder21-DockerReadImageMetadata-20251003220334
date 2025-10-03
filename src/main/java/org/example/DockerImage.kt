package org.example

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import java.io.File
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Top-level function to create a DockerImage from a Java File.
 * This provides compatibility with existing Java code that uses File objects.
 */
fun DockerImage(file: File): DockerImage {
    return DockerImage(FileSystem.SYSTEM, file.absolutePath.toPath())
}

class DockerImage(private val fileSystem: FileSystem, private val tarballPath: Path) {
    val objectMapper = ObjectMapper().registerModule(KotlinModule.Builder().build())
    private var manifestNode: JsonNode? = null
    private var configNode: JsonNode? = null
    private val fileContents = mutableMapOf<String, ByteArray>()

    init {
        readMetadata()
    }

    private fun readMetadata() {
        if (!fileSystem.exists(tarballPath)) {
            throw IllegalArgumentException("Tarball not found at $tarballPath")
        }

        TarArchiveInputStream(fileSystem.source(tarballPath).buffer().inputStream()).use { tarInput ->
            var entry = tarInput.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val content = tarInput.readBytes()
                    fileContents[entry.name] = content
                    if (entry.name == "manifest.json") {
                        manifestNode = objectMapper.readTree(content.toString(Charsets.UTF_8))
                    }
                }
                entry = tarInput.nextEntry
            }
        }

        manifestNode?.let {
            manifest ->
            if (manifest.isArray && manifest.size() > 0) {
                val configPath = manifest[0]?.get("Config")?.asText()
                if (configPath != null) {
                    val configContent = fileContents[configPath]
                    if (configContent != null) {
                        configNode = objectMapper.readTree(configContent.toString(Charsets.UTF_8))
                    } else {
                        throw IllegalStateException("Image configuration file '$configPath' not found in the tarball.")
                    }
                } else {
                    throw IllegalStateException("'Config' field not found in manifest.json.")
                }
            } else {
                throw IllegalStateException("Invalid manifest.json format.")
            }
        } ?: throw IllegalStateException("manifest.json not found in the tarball.")
    }

    fun getManifest(): JsonNode? = manifestNode

    fun getConfig(): JsonNode? = configNode

    fun getTags(): List<String> {
        val tags = mutableListOf<String>()
        manifestNode?.let {
            manifest ->
            if (manifest.isArray && manifest.size() > 0) {
                val repoTagsNode = manifest[0]?.get("RepoTags")
                if (repoTagsNode != null && repoTagsNode.isArray) {
                    repoTagsNode.forEach { tag ->
                        tags.add(tag.asText())
                    }
                }
            }
        }
        return tags
    }

    fun getLayers(): List<String> {
        val layers = mutableListOf<String>()
        manifestNode?.let { manifest ->
            if (manifest.isArray && manifest.size() > 0) {
                val layersNode = manifest[0]?.get("Layers")
                if (layersNode != null && layersNode.isArray) {
                    layersNode.forEach { layer ->
                        layers.add(layer.asText())
                    }
                }
            }
        }
        return layers
    }

    fun setTags(newTags: List<String>) {
        manifestNode?.let {
            manifest ->
            if (manifest.isArray && manifest.size() > 0) {
                val newRepoTagsNode = objectMapper.createArrayNode()
                newTags.forEach { newRepoTagsNode.add(objectMapper.getNodeFactory().textNode(it)) }
                (manifest[0] as com.fasterxml.jackson.databind.node.ObjectNode).replace("RepoTags", newRepoTagsNode)

                // Write updated manifest.json back to the tarball
                val updatedManifestContent = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifestNode)
                fileContents["manifest.json"] = updatedManifestContent

                // Create a temporary file for the new tarball
                val tempTarballPath = (System.getProperty("java.io.tmpdir") + "/docker-image-temp-" + System.currentTimeMillis() + ".tar").toPath()

                TarArchiveOutputStream(fileSystem.sink(tempTarballPath).buffer().outputStream()).use { tarOutput ->
                    for ((name, content) in fileContents) {
                        val entry = TarArchiveEntry(name)
                        entry.size = content.size.toLong()
                        tarOutput.putArchiveEntry(entry)
                        tarOutput.write(content)
                        tarOutput.closeArchiveEntry()
                    }
                }
                // Replace the original tarball with the new one
                fileSystem.atomicMove(tempTarballPath, tarballPath)
            } else {
                throw IllegalStateException("Invalid manifest.json format.")
            }
        } ?: throw IllegalStateException("manifest.json not found.")
    }
}
