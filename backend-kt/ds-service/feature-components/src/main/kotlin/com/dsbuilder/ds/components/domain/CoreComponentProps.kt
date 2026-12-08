package com.dsbuilder.ds.components.domain

/** Пропсы корня компонента по выбранному релизу Core и ключи его `runtimeProps`. */
data class CoreComponentProps(
    /** Пропсы корня по имени. */
    val props: Map<String, CoreProp>,
    /** Имена пропсов ядра свойств `enum`: ключи канала `runtimeProps`, которые принимают любые стили. */
    val runtimeKeys: Set<String>,
)
