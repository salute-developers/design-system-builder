package com.dsbuilder.ds.designsystems

import com.dsbuilder.ds.designsystems.application.ArchiveFileName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ArchiveFileNameTest {
    @Test
    fun `design system name drops path extension and browser copy suffix`() {
        assertEquals("Сбер Онлайн", ArchiveFileName.designSystemName("Сбер Онлайн.zip"))
        assertEquals("brand", ArchiveFileName.designSystemName("C:\\Users\\me\\brand.ZIP"))
        assertEquals("brand", ArchiveFileName.designSystemName("/tmp/brand (1).zip"))
        assertEquals("brand-dark", ArchiveFileName.designSystemName("  brand-dark.zip "))
        assertNull(ArchiveFileName.designSystemName(".zip"))
        assertNull(ArchiveFileName.designSystemName(null))
    }
}
