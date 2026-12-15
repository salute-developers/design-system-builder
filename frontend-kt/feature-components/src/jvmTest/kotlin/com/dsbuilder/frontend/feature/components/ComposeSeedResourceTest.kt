package com.dsbuilder.frontend.feature.components

import com.dsbuilder.frontend.core.domain.CoreReleaseRef
import com.dsbuilder.frontend.feature.components.data.ApiMetaImportRequest
import com.dsbuilder.frontend.feature.components.data.toImportRequest
import com.dsbuilder.frontend.feature.components.domain.ComponentPackageMeta
import com.dsbuilder.frontend.feature.components.domain.apimeta.ApiMetaNormalizationResult
import com.dsbuilder.frontend.feature.components.domain.apimeta.ComposeApiMetaNormalizer
import com.dsbuilder.frontend.feature.components.domain.codec.CommonConfig
import com.dsbuilder.frontend.feature.components.domain.codec.ConfigCodec
import com.dsbuilder.frontend.feature.components.domain.codec.ConfigCodecResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals

/** Проверяет воспроизводимость ресурса backend штатным кодеком импорта. */
class ComposeSeedResourceTest {
    @Test
    fun `backend seed matches native package converted by standard codec`() {
        val root = Path.of(requireNotNull(System.getProperty("composeSeed.root")))
        val directory = root.resolve("local-dev/design-system/components")
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
        val meta = json.decodeFromString(
            ComponentPackageMeta.serializer(),
            Files.readString(directory.resolve("meta.json")),
        )
        val manifest = Json.parseToJsonElement(
            Files.readString(
                root.resolve("local-dev/design-system/compose-seed-manifest.json"),
            ),
        ).jsonObject
        val files = (listOf("meta.json") + meta.components.map { it.config }).sorted()
        val resource = buildJsonObject {
            put("core", manifest.getValue("core"))
            put(
                "sources",
                JsonObject(
                    files.associateWith { name ->
                        JsonPrimitive(
                            MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(directory.resolve(name)))
                                .joinToString("") { "%02x".format(it) },
                        )
                    },
                ),
            )
            put(
                "components",
                JsonArray(
                    meta.components.map { entry ->
                        val converted = ConfigCodec().decode(Files.readString(directory.resolve(entry.config)))
                        check(converted is ConfigCodecResult.Success) { "${entry.config}: $converted" }
                        buildJsonObject {
                            put("componentName", entry.componentName)
                            put("styleName", entry.styleName)
                            put("config", json.encodeToJsonElement(CommonConfig.serializer(), converted.value))
                        }
                    },
                ),
            )
        }.toString() + "\n"
        val target = root.resolve(
            "backend-kt/ds-service/feature-components/src/main/resources/compose-component-seeds.json",
        )
        if (System.getProperty("composeSeed.update") == "true") {
            Files.createDirectories(target.parent)
            Files.writeString(target, resource)
        }

        assertEquals(
            resource,
            Files.readString(target),
            "Regenerate with ./gradlew :feature-components:generateComposeSeed",
        )
    }

    @Test
    fun `Core fixture matches the standard API meta normalizer`() {
        val root = Path.of(requireNotNull(System.getProperty("composeSeed.root")))
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
        val manifest = Json.parseToJsonElement(
            Files.readString(
                root.resolve("local-dev/design-system/compose-seed-manifest.json"),
            ),
        ).jsonObject
        ZipFile(root.resolve("local-dev/compose-preview/preview-compose-plugin.zip").toFile()).use { zip ->
            val source = zip.getInputStream(zip.getEntry("api-meta.json")).readBytes()
            val normalized = ComposeApiMetaNormalizer().normalize(source.toString(Charsets.UTF_8))
            check(normalized is ApiMetaNormalizationResult.Normalized)
            val core = manifest.getValue("core").jsonObject
            val request = normalized.manifest.toImportRequest(
                "compose",
                "api-meta.json",
                false,
                CoreReleaseRef(
                    core.getValue("libraryId").toString().trim('"'),
                    "compose",
                    core.getValue("version").toString().trim('"'),
                ),
                source,
                "dev",
            )
            val body = json.encodeToString(ApiMetaImportRequest.serializer(), request) + "\n"
            val fixture = root.resolve("backend-kt/ds-service/runtime/src/test/resources/compose-seed/core-import.json")
            if (System.getProperty("composeSeed.update") == "true") {
                Files.createDirectories(fixture.parent)
                Files.writeString(fixture, body)
            }
            assertEquals(body, Files.readString(fixture), "Regenerate the Core fixture with generateComposeSeed")
        }
    }
}
