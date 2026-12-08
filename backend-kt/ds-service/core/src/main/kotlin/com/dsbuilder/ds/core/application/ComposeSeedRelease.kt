package com.dsbuilder.ds.core.application

import java.util.UUID

/** Релиз из настроенной области каталога.
 * @property id идентификатор регистрации.
 * @property version версия UIKit.
 */
data class ComposeSeedRelease(val id: UUID, val version: String)
