package com.dsbuilder.frontend.feature.theme.application

import com.dsbuilder.frontend.core.auth.BackendCredential
import com.dsbuilder.frontend.core.domain.ProjectApiUrl
import com.dsbuilder.frontend.core.domain.ProjectContext
import com.dsbuilder.frontend.feature.theme.domain.PaletteItem
import com.dsbuilder.frontend.feature.theme.domain.Tenant
import com.dsbuilder.frontend.feature.theme.domain.ThemeWritePlan
import com.dsbuilder.frontend.feature.theme.domain.Token
import com.dsbuilder.frontend.feature.theme.domain.TokenValue

internal interface RemoteThemeDataSource {
    suspend fun fetchTenants(command: RemoteThemeCommand): RemoteThemeResult<List<Tenant>>

    suspend fun fetchTokens(command: RemoteThemeCommand): RemoteThemeResult<List<Token>>

    suspend fun fetchPalette(command: RemoteThemeCommand): RemoteThemeResult<List<PaletteItem>>

    suspend fun fetchTokenValues(command: RemoteTenantThemeCommand): RemoteThemeResult<List<TokenValue>>
}

internal fun interface LocalThemeWriter {
    fun write(
        context: ProjectContext,
        writePlan: ThemeWritePlan,
        destinationDirectory: String?,
    ): LocalThemeWriteResult
}

internal data class RemoteThemeCommand(
    val context: ProjectContext,
    val apiUrl: ProjectApiUrl,
    val credential: BackendCredential,
    val readContext: String? = null,
)

internal data class RemoteTenantThemeCommand(
    val context: ProjectContext,
    val apiUrl: ProjectApiUrl,
    val credential: BackendCredential,
    val readContext: String? = null,
    val tenantId: String,
)

internal sealed interface RemoteThemeResult<out T> {
    data class Success<T>(
        val value: T,
        val readContext: String? = null,
    ) : RemoteThemeResult<T>

    data class Failed(
        val message: String,
        /** HTTP-статус отказа сервера; `null`, если ответа не было или он не разобран. */
        val statusCode: Int? = null,
    ) : RemoteThemeResult<Nothing>
}

internal sealed interface LocalThemeWriteResult {
    data class Written(val configPath: String) : LocalThemeWriteResult

    data class Failed(
        val message: String,
    ) : LocalThemeWriteResult
}
