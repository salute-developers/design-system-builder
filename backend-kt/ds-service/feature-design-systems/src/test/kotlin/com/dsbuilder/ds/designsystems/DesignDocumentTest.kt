package com.dsbuilder.ds.designsystems

import com.dsbuilder.ds.designsystems.domain.DesignDocumentContent
import com.dsbuilder.ds.designsystems.domain.DesignDocumentEditToken
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Проверяет границы исходного текста и защиту от повторного использования идентичности и границы. */
class DesignDocumentTest {
    @Test
    fun `normalization preserves Markdown spaces empty lines and trailing newline`() {
        val source = "# Заголовок  \r\n\r\n| A | B |\r|---|---|\n| x | y |\r\n\r\n"
        assertEquals("# Заголовок  \n\n| A | B |\n|---|---|\n| x | y |\n\n", DesignDocumentContent.normalize(source))
        assertEquals("", DesignDocumentContent.normalize(""))
    }

    @Test
    fun `limit measures UTF8 bytes rather than character count`() {
        assertTrue(DesignDocumentContent.fits("a".repeat(256 * 1024)))
        assertFalse(DesignDocumentContent.fits("a".repeat(256 * 1024 + 1)))
        assertTrue(DesignDocumentContent.fits("я".repeat(128 * 1024)))
        assertFalse(DesignDocumentContent.fits("я".repeat(128 * 1024 + 1)))
        assertTrue(DesignDocumentContent.fits("😀".repeat(64 * 1024)))
        assertFalse(DesignDocumentContent.fits("😀".repeat(64 * 1024 + 1)))
    }

    @Test
    fun `token distinguishes recreated documents and successive draft boundaries`() {
        val token = DesignDocumentEditToken(UUID.randomUUID(), UUID.randomUUID(), Long.MAX_VALUE)
        assertEquals(token, DesignDocumentEditToken.parse(token.encode()))
        assertFalse(token.encode() == token.copy(documentId = UUID.randomUUID()).encode())
        assertFalse(token.encode() == token.copy(draftId = UUID.randomUUID()).encode())
    }

    @Test
    fun `malformed ambiguous and overflowed tokens are rejected`() {
        val id = UUID.randomUUID()
        listOf(
            "",
            "v2.$id.$id.1",
            "v1.$id.$id.-1",
            "v1.$id.$id.01",
            "v1.$id.$id.+1",
            "v1.$id.$id.9223372036854775808",
            "v1.1-1-1-1-1.$id.1",
            "v1.$id.$id.1.extra",
        ).forEach { assertNull(DesignDocumentEditToken.parse(it), it) }
    }
}
