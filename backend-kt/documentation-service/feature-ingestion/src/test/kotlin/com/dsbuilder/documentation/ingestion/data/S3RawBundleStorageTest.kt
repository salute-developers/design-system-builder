package com.dsbuilder.documentation.ingestion.data

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.dsbuilder.documentation.ingestion.application.BundleSource
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.S3Configuration
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse

class S3RawBundleStorageTest {
    @Test
    fun `storage failure cause is logged without object key or secret`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.requestBody.readBytes()
                val body = "<Error><Code>InvalidArgument</Code><Message>chunked upload rejected</Message></Error>"
                    .toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/xml")
                exchange.sendResponseHeaders(400, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            start()
        }
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val logger = LoggerFactory.getLogger(S3RawBundleStorage::class.java) as Logger
        logger.addAppender(appender)
        val archive = Files.createTempFile("bundle-", ".tar.gz").also { Files.writeString(it, "bundle") }
        try {
            val client = S3Client.builder()
                .region(Region.of("ru-moscow-1"))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("key", "top-secret")))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .endpointOverride(URI.create("http://127.0.0.1:${server.address.port}"))
                .build()
            val storage = S3RawBundleStorage(client, "bucket", "static/dev/documentation/raw")

            assertFails {
                runBlocking { storage.put(BundleSource(archive.toString(), "bundle.tar.gz", "sha", 6), "p1", "b1") }
            }
        } finally {
            logger.detachAppender(appender)
            server.stop(0)
            Files.deleteIfExists(archive)
        }

        val event = appender.list.single()
        assertEquals(Level.WARN, event.level)
        val message = event.formattedMessage
        assertContains(message, "bundleId=b1")
        assertContains(message, "httpStatus=400")
        assertContains(message, "errorCode=InvalidArgument")
        assertFalse(message.contains("static/dev/documentation/raw"))
        assertFalse(message.contains("top-secret"))
    }
}
