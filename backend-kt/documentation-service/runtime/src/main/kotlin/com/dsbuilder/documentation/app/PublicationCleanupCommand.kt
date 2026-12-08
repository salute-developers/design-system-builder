package com.dsbuilder.documentation.app

import com.dsbuilder.documentation.processing.application.DefaultCleanupSupersededPublicationUseCase
import com.dsbuilder.documentation.processing.data.ExposedPublicationCleanupRepository
import com.dsbuilder.documentation.processing.data.S3PublicationObjectDeleter
import com.dsbuilder.documentation.processing.domain.PublicationCleanupRunResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.jdbc.Database
import java.util.UUID

/** Одноразовая операторская команда для проверки и очистки одного снимка документации. */
object PublicationCleanupCommand {
    /** preview печатает JSON Lines, apply обрабатывает ровно одно готовое задание. */
    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        require(args.size == 2 && args[0] in setOf("preview", "apply")) {
            "Usage: PublicationCleanupCommand <preview|apply> <publicationId>"
        }
        val publicationId = args[1]
        require(UUID.fromString(publicationId).toString() == publicationId) { "Expected a canonical publication UUID" }
        val environment = EnvironmentConfiguration()
        val database = Database.connect(
            url = requireNotNull(environment.optional("DOCUMENTATION_DATABASE_URL")),
            user = requireNotNull(environment.optional("DOCUMENTATION_POSTGRES_USER")),
            password = requireNotNull(environment.optional("DOCUMENTATION_POSTGRES_PASSWORD")),
        )
        val bucket = requireNotNull(environment.optional("DOCUMENTATION_S3_BUCKET"))
        val repository = ExposedPublicationCleanupRepository(database, bucket, onlyPublicationId = publicationId)
        if (args[0] == "preview") {
            val objects =
                checkNotNull(repository.preview(publicationId)) { "No safe cleanup target for this publication" }
            for (item in objects) {
                println(
                    buildJsonObject {
                        put("bucket", item.bucket)
                        put("key", item.key)
                        put("size", item.size)
                    },
                )
            }
        } else {
            apply(environment, repository, publicationId)
        }
    }

    private suspend fun apply(
        environment: EnvironmentConfiguration,
        repository: ExposedPublicationCleanupRepository,
        publicationId: String,
    ) {
        val policy = createCleanupPolicy(environment)
        val metrics = PublicationLifecycleTelemetry()
        createS3Client(environment).use { client ->
            val processor = DefaultCleanupSupersededPublicationUseCase(
                repository,
                S3PublicationObjectDeleter(client),
                metrics,
                policy,
                metrics,
            )
            val result = processor.processNext("manual-${UUID.randomUUID()}")
            check(result is PublicationCleanupRunResult.Succeeded) { "Cleanup $publicationId: $result" }
            println("Cleaned $publicationId: ${result.deleted.count} objects, ${result.deleted.bytes} bytes")
        }
    }
}
