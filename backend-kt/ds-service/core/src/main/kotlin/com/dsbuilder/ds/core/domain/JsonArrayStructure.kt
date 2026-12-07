package com.dsbuilder.ds.core.domain

import kotlinx.serialization.json.JsonArray

/** Изменение размера или перенос прежнего элемента массива требует восстановления структуры целиком. */
fun jsonArrayStructureChanged(previous: JsonArray, current: JsonArray): Boolean =
    previous.size != current.size || previous.indices.any { index ->
        previous[index] != current[index] && current.indices.any { other ->
            other != index && previous[index] == current[other]
        }
    }
