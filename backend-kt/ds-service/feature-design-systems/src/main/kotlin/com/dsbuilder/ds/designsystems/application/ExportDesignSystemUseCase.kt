package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.authorization.ProjectScope
import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import com.dsbuilder.ds.designsystems.domain.DesignSystemTenantSummary
import java.util.UUID

/**
 * Экспортирует активный черновик дизайн-системы или одну её тему ZIP в раскладке `theme fetch` с `tenant.json`.
 * Экспорт не пишет в базу.
 */
@Suppress("LongParameterList")
class ExportDesignSystemUseCase(
    private val policy: DsAccessPolicy,
    private val transactions: TransactionRunner,
    private val systems: DesignSystemRepository,
    private val aggregate: DesignSystemAggregateRepository,
    private val themes: ExportedThemeReader,
    private val writer: ThemeArchiveWriter,
) {
    /** Архив всех тем либо темы [tenantId]. */
    @Suppress("ReturnCount")
    suspend fun execute(context: DsRequestContext, designSystemId: UUID, tenantId: UUID?): DsResult<ExportedArchive> {
        policy.require(context, ProjectScope.TENANTS_READ).let { if (it is DsResult.Failure) return it }
        val source = when (val read = readSource(context, designSystemId)) {
            is DsResult.Failure -> return read
            is DsResult.Success -> read.value
        }
        if (source.tenants.isEmpty()) {
            return DsResult.Failure(
                DsFailure.Conflict("DESIGN_SYSTEM_HAS_NO_THEMES", message = "У дизайн-системы нет тем для экспорта"),
            )
        }
        val selected = tenantId?.let { id ->
            source.tenants.filter { it.id == id }.ifEmpty { return DsResult.Failure(DsFailure.NotFound) }
        } ?: source.tenants
        notExportable(selected, source.definitions)?.let { return DsResult.Failure(it) }
        val definitions = source.definitions.associateBy { it.id }
        val tenants = when (val read = themes.read(context, designSystemId, selected.map { it.id }, definitions)) {
            is DsResult.Failure -> return read
            is DsResult.Success -> read.value
        }
        val written = writer.write(
            DesignSystemArchive(designSystemId, source.definitions, tenants, themes.palette(context)),
        )
        tooLarge(written)?.let { reason -> return DsResult.Failure(notExportable(reason, emptyMap())) }
        val suffix = tenantId?.let { "-${selected.single().name.orEmpty().trim()}" }.orEmpty()
        return DsResult.Success(ExportedArchive("${source.name}$suffix.zip", written.bytes))
    }

    private suspend fun readSource(context: DsRequestContext, designSystemId: UUID): DsResult<Source> =
        transactions.readOnly(context) {
            val id = DesignSystemId(designSystemId)
            val system = systems.findAccessible(context.projectId, id)
            val tenants = system?.let { aggregate.listTenants(context.projectId, id) }
            val tokens = system?.let { aggregate.listTokens(context.projectId, id, null, null) }
            if (system == null || tenants == null || tokens == null) {
                DsResult.Failure(DsFailure.NotFound)
            } else {
                val untyped = tokens.filter { it.type == null }.map { it.name }
                if (untyped.isNotEmpty()) {
                    DsResult.Failure(notExportable("У токенов нет типа", mapOf("tokens" to untyped)))
                } else {
                    DsResult.Success(
                        Source(
                            system.name,
                            tenants.sortedBy { it.createdAt },
                            tokens.map {
                                ExportedDefinition(
                                    it.id,
                                    it.name,
                                    requireNotNull(it.type),
                                    it.displayName,
                                    it.description,
                                    it.enabled ?: true,
                                    it.createdAt,
                                    it.updatedAt,
                                )
                            },
                        ),
                    )
                }
            }
        }

    /** Отказ, если данные нельзя записать однозначно: имена тем и токены с префиксом режима. */
    @Suppress("ReturnCount")
    private fun notExportable(
        tenants: List<DesignSystemTenantSummary>,
        definitions: List<ExportedDefinition>,
    ): DsFailure? {
        val unnamed = tenants.filter { it.name.isNullOrBlank() }.map { it.id.toString() }
        if (unnamed.isNotEmpty()) return notExportable("У тем нет имени", mapOf("tenants" to unnamed))
        val duplicated = tenants.groupBy { requireNotNull(it.name).trim().lowercase() }.values
            .filter { it.size > 1 }.flatten().mapNotNull { it.name }
        if (duplicated.isNotEmpty()) {
            return notExportable("Имена тем совпадают без учёта регистра", mapOf("tenants" to duplicated))
        }
        val prefixed = definitions.map { it.name }.filter { it.startsWith("dark.") || it.startsWith("light.") }
        if (prefixed.isNotEmpty()) {
            return notExportable("Имена токенов начинаются с префикса режима", mapOf("tokens" to prefixed))
        }
        return null
    }

    private fun tooLarge(written: WrittenArchive): String? = when {
        written.entries > ThemeArchiveLimits.MAX_ENTRIES ->
            "В архиве ${written.entries} записей, импорт принимает до ${ThemeArchiveLimits.MAX_ENTRIES}"
        written.bytes.size > ThemeArchiveLimits.MAX_ARCHIVE_BYTES -> "Архив больше 8 МиБ"
        written.unpackedBytes > ThemeArchiveLimits.MAX_UNPACKED_BYTES -> "Распакованный архив больше 64 МиБ"
        written.largestEntry > ThemeArchiveLimits.MAX_ARCHIVE_BYTES -> "Файл архива больше 8 МиБ"
        else -> null
    }

    private class Source(
        val name: String,
        val tenants: List<DesignSystemTenantSummary>,
        val definitions: List<ExportedDefinition>,
    )
}

/** `409 DESIGN_SYSTEM_NOT_EXPORTABLE` с причиной и именами строками в `details`. */
fun notExportable(message: String, details: Map<String, List<String>>) = DsFailure.Conflict(
    "DESIGN_SYSTEM_NOT_EXPORTABLE",
    message = message,
    textDetails = details,
)
