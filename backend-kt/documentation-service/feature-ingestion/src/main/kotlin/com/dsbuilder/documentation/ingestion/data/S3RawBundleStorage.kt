package com.dsbuilder.documentation.ingestion.data

import com.dsbuilder.documentation.ingestion.application.BundleSource
import com.dsbuilder.documentation.ingestion.application.RawBundleStorage
import com.dsbuilder.documentation.ingestion.application.StoredBundle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import software.amazon.awssdk.awscore.exception.AwsServiceException
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.HeadBucketRequest
import software.amazon.awssdk.services.s3.model.HeadObjectRequest
import software.amazon.awssdk.services.s3.model.PutObjectRequest
import software.amazon.awssdk.services.s3.model.S3Exception
import java.nio.file.Path

/** S3-compatible immutable storage исходных compressed bundles. */
class S3RawBundleStorage(private val client: S3Client, private val bucket: String, prefix: String) : RawBundleStorage {
    private val prefix = prefix.trim('/')

    // Журналируем любую причину отказа записи и пробрасываем её дальше без изменений.
    @Suppress("TooGenericExceptionCaught")
    override suspend fun put(
        source: BundleSource,
        projectId: String,
        bundleId: String,
    ): StoredBundle = withContext(Dispatchers.IO) {
        val relative = "projects/$projectId/documentation/bundles/$bundleId/bundle.tar.gz"
        val key = if (prefix.isEmpty()) relative else "$prefix/$relative"
        try {
            putImmutable(source, key)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // Клиент получает только STORAGE_UNAVAILABLE, поэтому причину видно лишь в журнале.
            // Сообщение исключения не пишем: в нём бывают ключ объекта и адрес хранилища.
            val service = failure as? AwsServiceException
            log.warn(
                "Raw documentation bundle storage failed: bundleId={}, exception={}, httpStatus={}, errorCode={}",
                bundleId,
                failure.javaClass.name,
                service?.statusCode(),
                service?.awsErrorDetails()?.errorCode(),
            )
            throw failure
        }
        StoredBundle(bucket, key)
    }

    private fun putImmutable(source: BundleSource, key: String) {
        try {
            client.putObject(
                PutObjectRequest.builder().bucket(bucket).key(key).contentLength(source.compressedSize)
                    .metadata(mapOf("sha256" to source.sha256)).ifNoneMatch("*").build(),
                RequestBody.fromFile(Path.of(source.location)),
            )
        } catch (failure: S3Exception) {
            if (failure.statusCode() != PRECONDITION_FAILED) throw failure
            val existing = client.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build())
            check(existing.contentLength() == source.compressedSize && existing.metadata()["sha256"] == source.sha256) {
                "Reserved raw bundle differs from the uploaded archive"
            }
        }
    }

    /** Проверяет доступность заранее созданного bucket. */
    suspend fun isReady(): Boolean = withContext(Dispatchers.IO) {
        try {
            client.headBucket(HeadBucketRequest.builder().bucket(bucket).build())
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(S3RawBundleStorage::class.java)
        const val PRECONDITION_FAILED = 412
    }
}
