package com.dsbuilder.frontend.cli

import com.dsbuilder.frontend.analytics.metrica.KtorMetricaTransport
import com.dsbuilder.frontend.analytics.metrica.MetricaConfig
import com.dsbuilder.frontend.analytics.metrica.createMetricaAnalytics
import com.dsbuilder.frontend.core.analytics.Analytics
import com.dsbuilder.frontend.core.analytics.AnalyticsContext
import com.dsbuilder.frontend.core.application.ClientRuntime
import com.dsbuilder.frontend.core.auth.CredentialStoreFileSystem
import com.dsbuilder.frontend.core.auth.CredentialStoreLock
import com.dsbuilder.frontend.core.auth.EnvironmentReader
import com.dsbuilder.frontend.core.auth.FileCredentialStore
import com.dsbuilder.frontend.core.auth.ProcessCredentialStoreLock
import com.dsbuilder.frontend.core.network.KtorAuthenticatedHttpClientFactory
import com.dsbuilder.frontend.core.network.KtorTokenClient
import com.dsbuilder.frontend.core.workspace.WorkspaceFileSystem
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import okio.BufferedSink
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import okio.sink
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.PosixFilePermissions
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Создает JVM runtime-зависимости CLI.
 */
public actual fun defaultClientRuntime(): ClientRuntime {
    val httpClient = HttpClient(CIO) {
        configureCliTimeouts()
    }
    val consent = createCliConsent(
        JvmCredentialStoreFileSystem,
        JvmCredentialStoreLock,
        EnvironmentReader { name -> System.getenv(name) },
        JvmPkcePlatform,
        { HttpClient(CIO) { followRedirects = false } },
    )
    return ClientRuntime(
        analyticsConsent = consent,
        fileSystem = JvmWorkspaceFileSystem,
        environmentReader = EnvironmentReader { name -> System.getenv(name) },
        httpClientFactory = KtorAuthenticatedHttpClientFactory { httpClient },
        processRunner = JvmProcessRunner,
        credentialStore = FileCredentialStore(JvmCredentialStoreFileSystem, JvmCredentialStoreLock),
        tokenClient = KtorTokenClient(httpClient),
        pkcePlatform = JvmPkcePlatform,
        close = {
            consent.close()
            httpClient.close()
        },
    )
}

private object JvmWorkspaceFileSystem : WorkspaceFileSystem {
    override fun currentWorkingDirectory(): String = File("").absoluteFile.normalize().path

    override fun parent(path: String): String? = File(path).absoluteFile.normalize().parent

    override fun resolve(parent: String, child: String): String = File(parent, child).normalize().path

    override fun absolutePath(path: String): String = File(path).absoluteFile.normalize().path

    override fun canonicalPath(path: String): String = FileSystem.SYSTEM.canonicalize(path.toPath()).toString()

    override fun deleteRecursively(path: String) {
        FileSystem.SYSTEM.deleteRecursively(path.toPath())
    }

    override fun exists(path: String): Boolean = File(path).exists()

    override fun isDirectory(path: String): Boolean = File(path).isDirectory

    override fun createDirectories(path: String) {
        File(path).mkdirs()
    }

    override fun listFiles(path: String): List<String> =
        File(path).listFiles()
            ?.map { it.normalize().path }
            .orEmpty()

    override fun readText(path: String): String = File(path).readText()

    override fun readBytes(path: String): ByteArray = File(path).readBytes()

    override fun writeText(path: String, text: String) {
        File(path).writeText(text)
    }

    override fun writeBytes(path: String, bytes: ByteArray) {
        File(path).writeBytes(bytes)
    }

    override fun atomicReplace(source: String, target: String) {
        Files.move(File(source).toPath(), File(target).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    override fun sink(path: String): BufferedSink = File(path).sink().buffer()

    override fun deleteFile(path: String) {
        File(path).delete()
    }
}

internal object JvmCredentialStoreFileSystem : CredentialStoreFileSystem {
    override fun homeDirectory(): String = System.getProperty("user.home")

    override fun resolve(parent: String, child: String): String = File(parent, child).normalize().path

    override fun exists(path: String): Boolean = File(path).exists()

    override fun createDirectories(path: String) {
        File(path).mkdirs()
    }

    override fun readText(path: String): String = File(path).readText()

    override fun writeText(path: String, text: String) {
        File(path).writeText(text)
    }

    override fun atomicReplace(source: String, target: String) {
        Files.move(File(source).toPath(), File(target).toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    override fun deleteFile(path: String) {
        File(path).delete()
    }

    override fun setPosixPermissions(path: String, mode: String) {
        runCatching {
            Files.setPosixFilePermissions(File(path).toPath(), PosixFilePermissions.fromString(toPosixString(mode)))
        }
    }

    private fun toPosixString(mode: String): String =
        when (mode) {
            "0700" -> "rwx------"
            "0600" -> "rw-------"
            else -> "---------"
        }
}

internal object JvmCredentialStoreLock : CredentialStoreLock by ProcessCredentialStoreLock(JvmCredentialLockPlatform)

@OptIn(ExperimentalTime::class)
internal actual fun platformAnalytics(
    config: MetricaConfig,
    channel: String,
    allowed: suspend () -> Boolean,
): Analytics {
    return createMetricaAnalytics(
        config,
        AnalyticsContext(channel, VERSION, jvmAnalyticsOs()),
        CliMetricaIdentityStore(JvmCredentialStoreFileSystem, JvmCredentialStoreLock),
        ConsentMetricaTransport(KtorMetricaTransport(HttpClient(CIO)), allowed),
        { Clock.System.now().epochSeconds },
    )
}

private val jvmOsFamilies = mapOf(
    "windows" to "windows",
    "mac" to "macos",
    "darwin" to "macos",
    "linux" to "linux",
)

internal fun jvmAnalyticsOs(osName: String = System.getProperty("os.name")): String =
    jvmOsFamilies[osName.substringBefore(' ').lowercase()] ?: "other"
