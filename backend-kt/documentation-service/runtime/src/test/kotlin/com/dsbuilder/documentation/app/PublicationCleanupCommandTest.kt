package com.dsbuilder.documentation.app

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PublicationCleanupCommandTest {
    @Test
    fun `documented JVM entry remains public static and validates arguments before accessing services`() {
        val command = Class.forName("com.dsbuilder.documentation.app.PublicationCleanupCommand")
        val entry = command.getDeclaredMethod("main", Array<String>::class.java)
        assertTrue(Modifier.isPublic(entry.modifiers))
        assertTrue(Modifier.isStatic(entry.modifiers))
        assertEquals(Void.TYPE, entry.returnType)
        val thrown = assertFailsWith<InvocationTargetException> { entry.invoke(null, emptyArray<String>() as Any) }
        val failure = assertIs<IllegalArgumentException>(thrown.cause)
        assertEquals("Usage: PublicationCleanupCommand <preview|apply> <publicationId>", failure.message)
    }
}
