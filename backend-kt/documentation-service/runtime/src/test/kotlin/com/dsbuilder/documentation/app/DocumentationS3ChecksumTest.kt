package com.dsbuilder.documentation.app

import com.sun.net.httpserver.HttpServer
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.S3Configuration
import software.amazon.awssdk.services.s3.model.PutObjectRequest
import java.net.InetSocketAddress
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DocumentationS3ChecksumTest {
    @Test
    fun `put object is sent without aws-chunked trailer checksum`() {
        val captured = mutableMapOf<String, List<String>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                captured.putAll(exchange.requestHeaders.mapKeys { it.key.lowercase() })
                exchange.requestBody.readBytes()
                exchange.responseHeaders.add("ETag", "\"etag\"")
                exchange.sendResponseHeaders(200, -1)
                exchange.close()
            }
            start()
        }
        try {
            S3Client.builder()
                .region(Region.of("ru-moscow-1"))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("key", "secret")))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .endpointOverride(URI.create("http://127.0.0.1:${server.address.port}"))
                .withS3CompatibleChecksums()
                .build()
                .use { client ->
                    client.putObject(
                        PutObjectRequest.builder().bucket("bucket").key("raw/bundle.tar.gz").build(),
                        RequestBody.fromBytes("bundle".toByteArray()),
                    )
                }
        } finally {
            server.stop(0)
        }

        // Без WHEN_REQUIRED SDK добавляет CRC32 в trailer (x-amz-trailer, ...-PAYLOAD-TRAILER), что отклоняет OBS.
        // Подпись чанков без trailer на http — штатное поведение SDK, по https он шлёт тело целиком.
        assertNotNull(captured["x-amz-content-sha256"])
        assertNull(captured["x-amz-trailer"])
        assertNull(captured["x-amz-sdk-checksum-algorithm"])
        assertFalse(captured.getValue("x-amz-content-sha256").single().endsWith("TRAILER"))
    }
}
