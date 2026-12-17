package com.dsbuilder.frontend.feature.theme.application

import com.dsbuilder.frontend.core.application.CredentialProvider
import com.dsbuilder.frontend.core.application.ProjectApiUrlProvider
import com.dsbuilder.frontend.core.application.ProjectContextReadResult
import com.dsbuilder.frontend.core.application.ProjectContextReader
import com.dsbuilder.frontend.core.auth.BackendCredential
import com.dsbuilder.frontend.core.domain.ProjectContext
import com.dsbuilder.frontend.feature.theme.domain.PaletteColorSpace
import com.dsbuilder.frontend.feature.theme.domain.PaletteColors
import com.dsbuilder.frontend.feature.theme.domain.PaletteColorsBuildResult
import com.dsbuilder.frontend.feature.theme.domain.PaletteColorsBuilder
import com.dsbuilder.frontend.feature.theme.domain.PaletteItem
import com.dsbuilder.frontend.feature.theme.domain.PaletteTenantSelector
import com.dsbuilder.frontend.feature.theme.domain.Tenant
import com.dsbuilder.frontend.feature.theme.domain.TenantPalette

/**
 * Use case `dsbuilder palette fetch`: загружает палитру и пишет `.sdds/palette/colors.json`.
 *
 * Источник — тема из `--tenant` или `palette.tenant` конфига (все группы её палитры), иначе общая палитра стенда
 * из каталога целиком одной группой `base`; базовая палитра требует входа. Контекст, адрес API и учётные данные
 * выбираются так же, как у `theme fetch`. Цветовое пространство базовой палитры — `--color-space`, иначе `hex`;
 * в конфиге оно не хранится. Значение и сочетание с темой проверяются до учётных данных и сети.
 * Шаг палитры в `ds fetch` без входа может пропустить базовую палитру ([FetchPaletteCommand.skipBaseWithoutSignIn]).
 */
public class FetchPaletteUseCase internal constructor(
    private val projectContextReader: ProjectContextReader,
    private val credentialProvider: CredentialProvider,
    private val projectApiUrlProvider: ProjectApiUrlProvider,
    private val remotePaletteSource: RemotePaletteSource,
    private val localPaletteConfigReader: LocalPaletteConfigReader,
    private val localPaletteWriter: LocalPaletteWriter,
) {
    /** Загружает палитру и записывает `colors.json`; при любой ошибке файл не меняется. */
    @Suppress("ReturnCount")
    public suspend fun execute(command: FetchPaletteCommand): FetchPaletteResult {
        val (localConfig, tenant, colorSpace) = when (val selection = selectSource(command)) {
            is SourceSelection.Failed -> return FetchPaletteResult.Failed(selection.message)
            is SourceSelection.Selected -> selection
        }
        val runtime = when (
            val result = resolveThemeRuntime(
                projectContextReader = projectContextReader,
                credentialProvider = credentialProvider,
                projectApiUrlProvider = projectApiUrlProvider,
                request = ThemeRuntimeRequest(
                    operation = "palette fetch",
                    apiKeyOverride = command.apiKeyOverride,
                    apiUrlOverride = command.apiUrlOverride,
                    designSystemUri = command.designSystemUri,
                    destinationDirectory = command.destinationDirectory,
                ),
            )
        ) {
            is RuntimeResolutionResult.Failed -> return FetchPaletteResult.Failed(result.message)
            is RuntimeResolutionResult.Resolved -> result.runtime.copy(readContext = command.readContext)
        }
        if (tenant == null && command.skipBaseWithoutSignIn && runtime.credential == BackendCredential.Anonymous) {
            return FetchPaletteResult.Skipped(SKIPPED_WITHOUT_SIGN_IN)
        }
        val loaded = when (tenant) {
            null -> loadBase(runtime, colorSpace)
            else -> loadTenant(runtime, tenant, localConfig.aliases)
        }
        val palette = when (loaded) {
            is PaletteLoad.Failed -> return FetchPaletteResult.Failed(loaded.message)
            is PaletteLoad.Loaded -> loaded
        }
        val written = localPaletteWriter.write(runtime.context, palette.colors, command.destinationDirectory)
        return when (written) {
            is LocalPaletteWriteResult.Failed -> FetchPaletteResult.Failed(written.message)
            is LocalPaletteWriteResult.Written -> FetchPaletteResult.Fetched(
                source = palette.source,
                groupCount = palette.colors.groups.size,
                path = written.path,
                readContext = palette.readContext,
                colorSpace = colorSpace,
            )
        }
    }

    /**
     * Проверяет `--color-space` и его сочетание с темой без учётных данных и сети. `ds fetch` вызывает её до
     * загрузки темы, чтобы ошибка в аргументах не оставляла на диске половину результата. Ошибки контекста и
     * локального конфига здесь не возвращаются: о них сообщает сам шаг палитры, как раньше.
     *
     * @return текст ошибки или `null`, если аргументы допустимы.
     */
    public fun validate(command: FetchPaletteCommand): String? {
        val contextResult = projectContextReader.requireContext(null, command.designSystemUri)
        val context = (contextResult as? ProjectContextReadResult.Found)?.context
        val configResult = context?.let { localPaletteConfigReader.read(it, command.destinationDirectory) }
        val localTenant = (configResult as? LocalPaletteConfigResult.Read)?.config?.tenant
        val selection = selectColorSpace(command.tenant ?: localTenant, command.colorSpace)
        return (selection as? ColorSpaceSelection.Failed)?.message
    }

    /**
     * Источник и цветовое пространство из команды и локального конфига — без учётных данных и сети: неизвестное
     * пространство и тема вместе с OKLCH отклоняются до них.
     */
    @Suppress("ReturnCount")
    private fun selectSource(command: FetchPaletteCommand): SourceSelection {
        val context = when (val result = projectContextReader.requireContext(null, command.designSystemUri)) {
            is ProjectContextReadResult.Failed -> return SourceSelection.Failed(result.message)
            is ProjectContextReadResult.Found -> result.context
        }
        val localConfig = when (val result = localPaletteConfigReader.read(context, command.destinationDirectory)) {
            is LocalPaletteConfigResult.Failed -> return SourceSelection.Failed(result.message)
            is LocalPaletteConfigResult.Read -> result.config
        }
        val tenant = command.tenant ?: localConfig.tenant
        return when (val selection = selectColorSpace(tenant, command.colorSpace)) {
            is ColorSpaceSelection.Failed -> SourceSelection.Failed(selection.message)
            is ColorSpaceSelection.Selected -> SourceSelection.Selected(localConfig, tenant, selection.colorSpace)
        }
    }

    /** Пространство только из флага, без него — `hex`; палитра темы бывает только в HEX. */
    private fun selectColorSpace(tenant: String?, value: String?): ColorSpaceSelection {
        val colorSpace = when (value) {
            null -> PaletteColorSpace.HEX
            else -> PaletteColorSpace.fromWire(value)
                ?: return ColorSpaceSelection.Failed(PaletteColorSpace.unknownMessage(value))
        }
        if (tenant != null && colorSpace != PaletteColorSpace.HEX) return ColorSpaceSelection.Failed(THEME_HEX_ONLY)
        return ColorSpaceSelection.Selected(colorSpace)
    }

    /**
     * Сначала читает темы ДС на границе: так ошибочная ДС падает до записи, а результат получает границу.
     * Затем — общий каталог палитры без границы. Сервер без OKLCH-палитры отвечает на `colorSpace=oklch`
     * HEX-строками или пустым списком: такой ответ отклоняется без записи.
     */
    @Suppress("ReturnCount")
    private suspend fun loadBase(runtime: ThemeRuntime, colorSpace: PaletteColorSpace): PaletteLoad {
        if (runtime.credential == BackendCredential.Anonymous) return PaletteLoad.Failed(SIGN_IN_REQUIRED)
        val tenants = when (val result = remotePaletteSource.fetchTenants(runtime.remoteCommand())) {
            is RemoteThemeResult.Failed -> return PaletteLoad.Failed(result.message)
            is RemoteThemeResult.Success -> result
        }
        val items = when (val result = remotePaletteSource.fetchBasePalette(runtime.remoteCommand(), colorSpace)) {
            is RemoteThemeResult.Failed -> return PaletteLoad.Failed(result.message)
            is RemoteThemeResult.Success -> result.value
        }
        if (colorSpace == PaletteColorSpace.OKLCH && !items.isOklchPalette()) {
            return PaletteLoad.Failed(
                OKLCH_UNSUPPORTED,
            )
        }
        return built(
            PaletteColorsBuilder.fromBase(items),
            source = PaletteColorsBuilder.BASE_GROUP,
            readContext = runtime.readContext ?: tenants.readContext,
        )
    }

    @Suppress("ReturnCount")
    private suspend fun loadTenant(runtime: ThemeRuntime, value: String, aliases: Map<String, String>): PaletteLoad {
        val tenants = when (val result = remotePaletteSource.fetchTenants(runtime.remoteCommand())) {
            is RemoteThemeResult.Failed -> return PaletteLoad.Failed(result.message)
            is RemoteThemeResult.Success -> result
        }
        val readContext = runtime.readContext ?: tenants.readContext
        val tenant = PaletteTenantSelector.select(value, tenants.value, aliases)
            ?: return PaletteLoad.Failed(
                "Error: Theme `$value` is not found. Available themes: " +
                    tenants.value.joinToString { it.name }.ifEmpty { "none" } + ".",
            )
        val tenantPalette = remotePaletteSource.fetchTenantPalette(runtime.tenantCommand(tenant, readContext))
        val palette = when (val result = tenantPalette) {
            is RemoteThemeResult.Failed -> return PaletteLoad.Failed(
                if (result.statusCode == NOT_FOUND) {
                    "Error: Theme `${tenant.name}` has no palette in this version of the design system. " +
                        "Remove palette.tenant from .sdds/config.json to fetch the base palette."
                } else {
                    result.message
                },
            )
            is RemoteThemeResult.Success -> result.value
        }
        return built(PaletteColorsBuilder.fromTenant(palette), source = tenant.name, readContext = readContext)
    }

    private fun built(result: PaletteColorsBuildResult, source: String, readContext: String?): PaletteLoad =
        when (result) {
            is PaletteColorsBuildResult.Failed -> PaletteLoad.Failed(result.message)
            is PaletteColorsBuildResult.Built -> PaletteLoad.Loaded(result.colors, source, readContext)
        }

    private fun List<PaletteItem>.isOklchPalette(): Boolean =
        isNotEmpty() && all { it.value.startsWith(PaletteColorSpace.OKLCH_VALUE_PREFIX) }

    private fun ThemeRuntime.remoteCommand() = RemoteThemeCommand(context, apiUrl, credential, readContext)

    private fun ThemeRuntime.tenantCommand(tenant: Tenant, readContext: String?) =
        RemoteTenantThemeCommand(context, apiUrl, credential, readContext, tenant.id)

    private sealed interface SourceSelection {
        data class Selected(
            val localConfig: LocalPaletteConfig,
            val tenant: String?,
            val colorSpace: PaletteColorSpace,
        ) : SourceSelection

        data class Failed(val message: String) : SourceSelection
    }

    private sealed interface ColorSpaceSelection {
        data class Selected(val colorSpace: PaletteColorSpace) : ColorSpaceSelection

        data class Failed(val message: String) : ColorSpaceSelection
    }

    private sealed interface PaletteLoad {
        data class Loaded(val colors: PaletteColors, val source: String, val readContext: String?) : PaletteLoad

        data class Failed(val message: String) : PaletteLoad
    }

    private companion object {
        const val NOT_FOUND = 404
        const val SKIPPED_WITHOUT_SIGN_IN = "Palette: skipped, the base palette requires sign-in. " +
            "Run dsbuilder auth login or pass --api-key to fetch it."
        const val SIGN_IN_REQUIRED = "Error: Base palette requires sign-in: run dsbuilder auth login or pass --api-key."
        const val THEME_HEX_ONLY = "Error: Theme palettes are available only in hex. " +
            "Remove --color-space oklch, or fetch the base palette without a theme."
        const val OKLCH_UNSUPPORTED = "Error: The server does not provide the OKLCH palette yet. " +
            "Fetch the hex palette or update DS Builder."
    }
}

/**
 * Command model для [FetchPaletteUseCase].
 *
 * @property apiKeyOverride runtime override из `--api-key`.
 * @property apiUrlOverride runtime API URL override.
 * @property designSystemUri явная ссылка на дизайн-систему.
 * @property destinationDirectory каталог, в `.sdds` которого пишется палитра без локального проекта.
 * @property tenant тема из `--tenant` (`id`, имя или alias); важнее `palette.tenant` конфига.
 * @property readContext граница чтения, уже выбранная предыдущим шагом `ds fetch`.
 * @property colorSpace значение `--color-space` (`hex` или `oklch`), без него — `hex`; в конфиг не пишется.
 * @property skipBaseWithoutSignIn при анонимных учётных данных пропустить базовую палитру вместо ошибки
 * ([FetchPaletteResult.Skipped]): так `ds fetch` публичной ДС без входа завершается успешно.
 */
public data class FetchPaletteCommand(
    public val apiKeyOverride: String?,
    public val apiUrlOverride: String?,
    public val designSystemUri: String? = null,
    public val destinationDirectory: String? = null,
    public val tenant: String? = null,
    public val readContext: String? = null,
    public val colorSpace: String? = null,
    public val skipBaseWithoutSignIn: Boolean = false,
)

/** Результат загрузки палитры. */
public sealed interface FetchPaletteResult {
    /**
     * Палитра записана.
     *
     * @property source `base` или имя темы.
     * @property groupCount число групп в `colors.json`.
     * @property path путь записанного `colors.json`.
     * @property readContext граница чтения, на которой загружена палитра.
     * @property colorSpace цветовое пространство записанной палитры.
     */
    public data class Fetched(
        public val source: String,
        public val groupCount: Int,
        public val path: String,
        public val readContext: String? = null,
        public val colorSpace: PaletteColorSpace = PaletteColorSpace.HEX,
    ) : FetchPaletteResult

    /**
     * Базовая палитра пропущена без сети: учётные данные анонимные, а команда разрешила пропуск;
     * `colors.json` не изменён.
     *
     * @property message user-facing сообщение о пропуске.
     */
    public data class Skipped(public val message: String) : FetchPaletteResult

    /**
     * Загрузка завершилась ошибкой; `colors.json` не изменён.
     *
     * @property message user-facing ошибка.
     */
    public data class Failed(public val message: String) : FetchPaletteResult
}

internal interface RemotePaletteSource {
    suspend fun fetchTenants(command: RemoteThemeCommand): RemoteThemeResult<List<Tenant>>

    suspend fun fetchBasePalette(
        command: RemoteThemeCommand,
        colorSpace: PaletteColorSpace,
    ): RemoteThemeResult<List<PaletteItem>>

    suspend fun fetchTenantPalette(command: RemoteTenantThemeCommand): RemoteThemeResult<TenantPalette>
}

/**
 * Источник палитры из локального конфига.
 *
 * @property aliases alias темы → её `id`.
 */
internal data class LocalPaletteConfig(
    val tenant: String? = null,
    val aliases: Map<String, String> = emptyMap(),
)

internal sealed interface LocalPaletteConfigResult {
    data class Read(val config: LocalPaletteConfig) : LocalPaletteConfigResult

    data class Failed(val message: String) : LocalPaletteConfigResult
}

internal fun interface LocalPaletteConfigReader {
    /**
     * `palette.tenant` и alias тем из `.sdds/config.json` проекта либо из уже существующего конфига той же
     * дизайн-системы в `<destinationDirectory>/.sdds`; без конфига — пусто.
     */
    fun read(context: ProjectContext, destinationDirectory: String?): LocalPaletteConfigResult
}

internal sealed interface LocalPaletteWriteResult {
    data class Written(val path: String) : LocalPaletteWriteResult

    data class Failed(val message: String) : LocalPaletteWriteResult
}

internal fun interface LocalPaletteWriter {
    fun write(context: ProjectContext, colors: PaletteColors, destinationDirectory: String?): LocalPaletteWriteResult
}
