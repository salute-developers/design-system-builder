package com.dsbuilder.frontend.cli.feature.docs.presentation

import com.dsbuilder.frontend.cli.presentation.AnalyticsCliCommand
import com.dsbuilder.frontend.feature.docs.application.DEFAULT_WAIT_TIMEOUT_SECONDS
import com.dsbuilder.frontend.feature.docs.application.DocsJobDiagnostic
import com.dsbuilder.frontend.feature.docs.application.DocsPublishCommand
import com.dsbuilder.frontend.feature.docs.application.DocsPublishResult
import com.dsbuilder.frontend.feature.docs.application.DocsPublishUseCase
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.parameters.options.check
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.help
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.long

/**
 * CLI command для `dsbuilder docs publish`.
 *
 * Отправляет gzip-архив пакета в сервис документации.
 */
internal class DocsPublishCliCommand(
    private val publishUseCase: DocsPublishUseCase,
) : AnalyticsCliCommand(name = "publish", operation = "docs publish") {

    private val bundle: String by option("--bundle")
        .default(".sdds/temp/docs-bundle.tar.gz")

    private val apiKey: String? by option("--api-key")

    private val designSystem: String? by option("--design-system")

    private val noWait: Boolean by option("--no-wait")
        .flag()
        .help("Exit right after the bundle is accepted instead of waiting for the processing result.")

    private val waitTimeout: Long by option("--wait-timeout")
        .long()
        .default(DEFAULT_WAIT_TIMEOUT_SECONDS)
        .help("Seconds to wait for the processing result (default: $DEFAULT_WAIT_TIMEOUT_SECONDS).")
        .check("must be positive") { it > 0 }

    override suspend fun runOperation() {
        val result = publishUseCase.execute(
            DocsPublishCommand(
                bundlePath = bundle,
                apiKeyOverride = apiKey,
                apiUrlOverride = null,
                designSystemUri = designSystem,
                waitForResult = !noWait,
                waitTimeoutSeconds = waitTimeout,
            ),
        ) { bundleId, jobId ->
            echo("Bundle ID: $bundleId, Job ID: $jobId, Status: accepted. Waiting for processing...")
        }

        when (result) {
            is DocsPublishResult.Accepted -> {
                echo("Bundle ID: ${result.bundleId}, Job ID: ${result.jobId}, Status: ${result.status}")
            }
            is DocsPublishResult.Published -> {
                echo("Published. Job ID: ${result.jobId}, Publication ID: ${result.publicationId ?: "unknown"}")
                printDiagnostics("Warnings", result.warnings)
            }
            is DocsPublishResult.ProcessingFailed -> {
                val reason = result.failure?.let { "${it.code}: ${it.message}" } ?: "no failure details"
                echo("Processing failed. Job ID: ${result.jobId}. $reason")
                printDiagnostics("Errors", result.errors)
                throw ProgramResult(statusCode = 1)
            }
            is DocsPublishResult.StillProcessing -> {
                echo(
                    "Processing is still running after ${result.timeoutSeconds}s " +
                        "(last status: ${result.lastStatus ?: "unknown"}). Job ID: ${result.jobId}",
                )
                throw ProgramResult(statusCode = 1)
            }
            is DocsPublishResult.StatusUnavailable -> {
                val reason = result.httpStatus?.let { "HTTP $it" } ?: "backend is unreachable"
                echo(
                    "Warning: bundle accepted, but the processing result cannot be read ($reason). " +
                        "Job ID: ${result.jobId}",
                )
            }
            is DocsPublishResult.Failed -> {
                echo(result.message)
                throw ProgramResult(statusCode = 1)
            }
        }
    }

    private fun printDiagnostics(title: String, diagnostics: List<DocsJobDiagnostic>) {
        if (diagnostics.isEmpty()) return
        echo("$title: ${diagnostics.size}")
        diagnostics.take(MAX_PRINTED_DIAGNOSTICS).forEach { diagnostic ->
            val path = diagnostic.path?.let { " ($it)" }.orEmpty()
            echo("  ${diagnostic.code}: ${diagnostic.message}$path")
        }
        if (diagnostics.size > MAX_PRINTED_DIAGNOSTICS) {
            echo("  ... and ${diagnostics.size - MAX_PRINTED_DIAGNOSTICS} more")
        }
    }

    override fun help(context: Context): String =
        "Publish documentation bundle to the documentation service and wait for the processing result."

    private companion object {
        const val MAX_PRINTED_DIAGNOSTICS = 50
    }
}
