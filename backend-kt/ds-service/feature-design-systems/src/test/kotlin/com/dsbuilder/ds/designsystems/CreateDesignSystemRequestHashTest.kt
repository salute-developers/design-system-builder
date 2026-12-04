package com.dsbuilder.ds.designsystems

import com.dsbuilder.ds.core.application.RequestHash
import com.dsbuilder.ds.designsystems.application.CreateDesignSystem
import kotlin.test.Test
import kotlin.test.assertEquals

/** Старые ключи повторения обычного создания остаются действительными после добавления ZIP-импорта. */
class CreateDesignSystemRequestHashTest {
    @Test
    fun `ordinary create request retains its pre-import fingerprint`() {
        assertEquals(
            "6602eee9f4f7e87fa3825dd299be2d287ad9c5005fde15ba644a672ea7fea23b",
            RequestHash.canonical(CreateDesignSystem("Example", "Project", null)),
        )
    }
}
