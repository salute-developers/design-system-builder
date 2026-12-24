package com.dsbuilder.ds.designsystems

import com.dsbuilder.ds.core.application.RequestHash
import com.dsbuilder.ds.designsystems.application.CreateDesignSystem
import com.dsbuilder.ds.designsystems.application.requestBody
import com.dsbuilder.ds.designsystems.presentation.CreateDesignSystemRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Старые ключи повторения обычного создания остаются действительными после добавления ZIP-импорта. */
class CreateDesignSystemRequestHashTest {
    @Test
    fun `platforms normalize before hashing and reject invalid choices`() {
        val request = CreateDesignSystemRequest("Example", "Project")
        val command = CreateDesignSystem("Example", "Project", null)
        fun hash(vararg names: String) = RequestHash.canonical(
            command.requestBody(requireNotNull(request.copy(seedPlatforms = names.toList()).platforms())),
        )
        assertEquals(RequestHash.canonical(command), hash("web", "compose"))
        assertEquals(hash("compose", "web"), hash("web", "compose"))
        assertEquals(4, setOf(hash(), hash("web"), hash("compose"), hash("compose", "web")).size)
        assertNull(request.copy(seedPlatforms = listOf("ios")).platforms())
        assertNull(request.copy(seedPlatforms = listOf("web", "web")).platforms())
        assertNull(request.copy(seedPlatforms = listOf("web"), composeCoreReleaseId = "id").platforms())
    }

    @Test
    fun `ordinary create request retains its pre-import fingerprint`() {
        assertEquals(
            "6602eee9f4f7e87fa3825dd299be2d287ad9c5005fde15ba644a672ea7fea23b",
            RequestHash.canonical(CreateDesignSystem("Example", "Project", null)),
        )
    }
}
