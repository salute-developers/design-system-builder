package com.dsbuilder.documentation.app

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.dsbuilder.documentation.processing.application.ProcessingRunResult
import kotlin.test.Test
import kotlin.test.assertEquals

class DocumentationProcessingLogTest {
    @Test
    fun `processing outcomes are logged with job id and failure code`() {
        val logger = LoggerContext().getLogger("DocumentationProcessingTest")
        val appender = ListAppender<ILoggingEvent>().apply {
            context = logger.loggerContext
            start()
        }
        logger.addAppender(appender)

        listOf(
            ProcessingRunResult.Idle,
            ProcessingRunResult.Published("job-1", "publication-1"),
            ProcessingRunResult.RetryScheduled("job-2", 1, "STORAGE_UNAVAILABLE"),
            ProcessingRunResult.Failed("job-3", "DOCUMENTATION_VALIDATION_FAILED"),
            ProcessingRunResult.LeaseLost("job-4"),
        ).forEach { logProcessingResult(it, logger as Logger) }

        assertEquals(
            listOf(
                Level.INFO to "Documentation job published: jobId=job-1, publicationId=publication-1",
                Level.WARN to "Documentation job scheduled for retry: jobId=job-2, attempt=1, code=STORAGE_UNAVAILABLE",
                Level.WARN to "Documentation job failed: jobId=job-3, code=DOCUMENTATION_VALIDATION_FAILED",
                Level.WARN to "Documentation job lease lost: jobId=job-4",
            ),
            appender.list.map { it.level to it.formattedMessage },
        )
    }
}
