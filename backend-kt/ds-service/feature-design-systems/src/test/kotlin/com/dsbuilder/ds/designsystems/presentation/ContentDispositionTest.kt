package com.dsbuilder.ds.designsystems.presentation

import kotlin.test.Test
import kotlin.test.assertEquals

class ContentDispositionTest {
    @Test
    fun `file name is sent as ascii fallback and utf-8 extended value`() {
        assertEquals(
            "attachment; filename=\"____-Light.zip\"; filename*=UTF-8''%D0%A1%D0%B1%D0%B5%D1%80-Light.zip",
            contentDisposition("Сбер-Light.zip"),
        )
        assertEquals(
            "attachment; filename=\"my _x_.zip\"; filename*=UTF-8''my%20%22x%22.zip",
            contentDisposition("my \"x\".zip"),
        )
    }
}
