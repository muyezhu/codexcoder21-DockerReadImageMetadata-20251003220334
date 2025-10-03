package org.example

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.source
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.text.Charsets

class DockerImage(private val fileSystem: FileSystem, private val tarballPath: okio.Path) {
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

        fileSystem.source(tarballPath).buffer().use { source ->
            TarArchiveInputStream(source.inputStream()).use { tarInput ->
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

                val updatedManifestContent = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifestNode)
                fileContents["manifest.json"] = updatedManifestContent

                val tempTarballPath = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "temp-docker-image.tar"
                fileSystem.sink(tempTarballPath).buffer().use { sink ->
                    TarArchiveOutputStream(sink.outputStream()).use { tarOutput ->
                        for ((name, content) in fileContents) {
                            val entry = TarArchiveEntry(name)
                            entry.size = content.size.toLong()
                            tarOutput.putArchiveEntry(entry)
                            tarOutput.write(content)
                            tarOutput.closeArchiveEntry()
                        }
                    }
                }
                fileSystem.atomicMove(tempTarballPath, tarballPath)
            } else {
                throw IllegalStateException("Invalid manifest.json format.")
            }
        } ?: throw IllegalStateException("manifest.json not found.")
    }
}

fun DockerImage(tarball: java.io.File): DockerImage {
    return DockerImage(FileSystem.SYSTEM, tarball.absolutePath.toPath())
}