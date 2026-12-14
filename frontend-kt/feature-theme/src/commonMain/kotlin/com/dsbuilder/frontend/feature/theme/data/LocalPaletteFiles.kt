package com.dsbuilder.frontend.feature.theme.data

import com.dsbuilder.frontend.core.domain.ProjectContext
import com.dsbuilder.frontend.core.workspace.ProjectConfig
import com.dsbuilder.frontend.core.workspace.ProjectConfigException
import com.dsbuilder.frontend.core.workspace.ProjectConfigStore
import com.dsbuilder.frontend.core.workspace.WorkspaceFileSystem
import com.dsbuilder.frontend.feature.theme.application.LocalPaletteConfig
import com.dsbuilder.frontend.feature.theme.application.LocalPaletteConfigReader
import com.dsbuilder.frontend.feature.theme.application.LocalPaletteConfigResult
import com.dsbuilder.frontend.feature.theme.application.LocalPaletteWriteResult
import com.dsbuilder.frontend.feature.theme.application.LocalPaletteWriter
import com.dsbuilder.frontend.feature.theme.domain.PaletteColors
import com.dsbuilder.frontend.feature.theme.domain.toJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.random.Random

/**
 * Читает `palette.tenant` и alias тем из найденного `.sdds/config.json`. С `--destination` читается уже существующий
 * `<destination>/.sdds/config.json` той же дизайн-системы, чтобы тот же `.sdds` давал ту же палитру с флагом и без;
 * конфиг другой дизайн-системы — ошибка, как при записи.
 */
internal class LocalPaletteConfigFileReader(
    private val fileSystem: WorkspaceFileSystem,
    private val projectConfigStore: ProjectConfigStore,
) : LocalPaletteConfigReader {
    override fun read(context: ProjectContext, destinationDirectory: String?): LocalPaletteConfigResult {
        val configPath = if (destinationDirectory != null) {
            destinationConfigPath(fileSystem, destinationDirectory).takeIf(fileSystem::exists)
        } else {
            context.configPath.takeIf { it.isNotBlank() }
        } ?: return LocalPaletteConfigResult.Read(LocalPaletteConfig())
        return try {
            val config = projectConfigStore.readConfig(configPath)
            if (destinationDirectory != null) requireSameDesignSystem(config, context, configPath)
            LocalPaletteConfigResult.Read(
                LocalPaletteConfig(
                    tenant = config.palette?.tenant,
                    aliases = config.tenants.mapNotNull { tenant -> tenant.alias?.let { it to tenant.id } }.toMap(),
                ),
            )
        } catch (exception: ProjectConfigException) {
            LocalPaletteConfigResult.Failed("Error: ${exception.message}")
        }
    }
}

/**
 * Пишет `colors.json` в `.sdds/palette` найденного проекта либо в `<destination>/.sdds/palette` — тот же `.sdds`,
 * куда `theme fetch --destination` пишет темы. С `--destination` рядом создаётся `config.json`, как у `theme fetch`,
 * чтобы `palette generate` нашёл проект; конфиг той же дизайн-системы (например, от темы в `ds fetch`)
 * переиспользуется, конфиг другой — ошибка до записи палитры.
 */
internal class LocalPaletteFileWriter(
    private val fileSystem: WorkspaceFileSystem,
    private val projectConfigStore: ProjectConfigStore,
) : LocalPaletteWriter {
    private val json = Json { prettyPrint = true }

    // Общего типа ошибок ввода-вывода у платформ нет: File.writeText на JVM бросает IOException, POSIX — свои.
    @Suppress("TooGenericExceptionCaught")
    override fun write(
        context: ProjectContext,
        colors: PaletteColors,
        destinationDirectory: String?,
    ): LocalPaletteWriteResult =
        try {
            val configPath = if (destinationDirectory != null) {
                destinationConfig(context, fileSystem.absolutePath(destinationDirectory))
            } else {
                context.configPath
            }
            val sddsDirectory = fileSystem.parent(configPath)
                ?: throw ProjectConfigException("Cannot resolve .sdds directory from $configPath.")
            val paletteDirectory = fileSystem.resolve(sddsDirectory, PALETTE_DIRECTORY)
            fileSystem.createDirectories(paletteDirectory)
            val path = fileSystem.resolve(paletteDirectory, COLORS_FILE_NAME)
            writeReplacing(path, json.encodeToString(JsonObject.serializer(), colors.toJson()) + "\n")
            LocalPaletteWriteResult.Written(path)
        } catch (exception: ProjectConfigException) {
            LocalPaletteWriteResult.Failed("Error: ${exception.message}")
        } catch (exception: Exception) {
            LocalPaletteWriteResult.Failed("Error: Cannot write palette: ${exception.message}")
        }

    /**
     * Пишет во временный файл рядом и заменяет `path` переименованием: ошибка записи оставляет прежний файл,
     * а не обрезанный JSON. Уникальное имя не даёт параллельным запускам писать в один временный файл.
     */
    @Suppress("TooGenericExceptionCaught")
    private fun writeReplacing(path: String, text: String) {
        val temporary = "$path.${Random.nextLong().toULong().toString(radix = 36)}.tmp"
        try {
            fileSystem.writeText(temporary, text)
            fileSystem.atomicReplace(temporary, path)
        } catch (exception: Throwable) {
            runCatching { fileSystem.deleteFile(temporary) }
            throw exception
        }
    }

    private fun destinationConfig(context: ProjectContext, directory: String): String {
        val existing = destinationConfigPath(fileSystem, directory)
        if (!fileSystem.exists(existing)) {
            return projectConfigStore.createConfig(directory, context.toNewProjectConfig())
        }
        requireSameDesignSystem(projectConfigStore.readConfig(existing), context, existing)
        return existing
    }

    private companion object {
        const val PALETTE_DIRECTORY = "palette"
        const val COLORS_FILE_NAME = "colors.json"
    }
}

/** Путь `config.json` в `.sdds` каталога `--destination`. */
private fun destinationConfigPath(fileSystem: WorkspaceFileSystem, destinationDirectory: String): String =
    fileSystem.resolve(fileSystem.resolve(fileSystem.absolutePath(destinationDirectory), ".sdds"), "config.json")

private fun requireSameDesignSystem(config: ProjectConfig, context: ProjectContext, configPath: String) {
    if (config.projectId != context.projectId.value || config.designSystemId != context.designSystemId.value) {
        throw ProjectConfigException("$configPath belongs to another design system.")
    }
}
