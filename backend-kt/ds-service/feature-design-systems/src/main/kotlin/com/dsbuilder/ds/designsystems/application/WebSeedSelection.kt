package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import java.util.UUID

/** Выбор Web для обычного создания дизайн-системы.
 * @property id конкретный кандидат, при отсутствии берётся последний.
 * @property channel канал создания, сохранённый очередью.
 */
data class WebSeedSelection(val id: UUID?, val channel: String?)

internal fun noCompatibleWebCore(channel: String, diagnostic: String) = DsResult.Failure(
    DsFailure.Unprocessable(
        "WEB_SEED_NO_COMPATIBLE_CORE",
        "В канале $channel нет Web Core, совместимого со стартовыми стилями. ${diagnostic.trimEnd('.')}. " +
            "Повторите создание после обновления Web Core или стартовых стилей.",
        mapOf("channel" to channel),
    ),
)
