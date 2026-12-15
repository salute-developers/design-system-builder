package com.dsbuilder.ds.core.application

/** Явная гарантия эквивалентности describeEntities и порционного visit для одних идентификаторов. */
interface JournalProjectionHandler {
    /** Стандартные ревизии значений или тем имеют ту же семантику, что и компактная сводка значений. */
    val supportsValueSummary: Boolean get() = false
}
