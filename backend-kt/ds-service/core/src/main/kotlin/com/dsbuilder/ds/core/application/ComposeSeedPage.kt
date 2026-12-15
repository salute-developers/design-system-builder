package com.dsbuilder.ds.core.application

import java.util.UUID

/** Одна страница зарегистрированных релизов в канале создания ДС.
 * @property channel канал создания ДС.
 * @property releases упорядоченная страница релизов.
 * @property nextCursor последний проверенный релиз при наличии следующей страницы.
 */
data class ComposeSeedPage(val channel: String, val releases: List<ComposeSeedRelease>, val nextCursor: UUID?)
