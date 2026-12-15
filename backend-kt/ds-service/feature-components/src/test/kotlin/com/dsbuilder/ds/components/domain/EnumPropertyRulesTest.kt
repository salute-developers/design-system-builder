package com.dsbuilder.ds.components.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class EnumPropertyRulesTest {
    private val values = listOf("none", "outer", "inner")
    private val labelPlacement = PropertyDefinition("labelPlacement", "enum", values)

    @Test
    fun `an enum declaration needs a non-empty distinct list and a default from it`() {
        assertNull(EnumPropertyRules.validateDeclaration("enum", values, "outer"))
        assertNull(EnumPropertyRules.validateDeclaration("enum", values, null))
        assertEquals(
            PropertyDeclarationViolation.MissingValues,
            EnumPropertyRules.validateDeclaration("enum", null, null),
        )
        assertEquals(
            PropertyDeclarationViolation.MissingValues,
            EnumPropertyRules.validateDeclaration("enum", emptyList(), null),
        )
        assertEquals(
            PropertyDeclarationViolation.InvalidValues,
            EnumPropertyRules.validateDeclaration("enum", listOf("a", "a"), null),
        )
        assertEquals(
            PropertyDeclarationViolation.InvalidValues,
            EnumPropertyRules.validateDeclaration("enum", listOf("a", " "), null),
        )
        assertIs<PropertyDeclarationViolation.DefaultNotInValues>(
            EnumPropertyRules.validateDeclaration("enum", values, "left"),
        )
    }

    @Test
    fun `other types take no list`() {
        assertNull(EnumPropertyRules.validateDeclaration("color", null, "#fff"))
        assertIs<PropertyDeclarationViolation.ValuesNotAllowed>(
            EnumPropertyRules.validateDeclaration("value", values, null),
        )
    }

    @Test
    fun `a type change across enum is refused only for a property with values`() {
        assertNull(EnumPropertyRules.validateTypeChange("value", "enum", hasValues = false))
        assertNull(EnumPropertyRules.validateTypeChange("value", "color", hasValues = true))
        assertNull(EnumPropertyRules.validateTypeChange("enum", "enum", hasValues = true))
        assertIs<PropertyDeclarationViolation.TypeChangeWithValues>(
            EnumPropertyRules.validateTypeChange("enum", "value", hasValues = true),
        )
        assertIs<PropertyDeclarationViolation.TypeChangeWithValues>(
            EnumPropertyRules.validateTypeChange("value", "enum", hasValues = true),
        )
    }

    @Test
    fun `an enum value is a literal from the list`() {
        assertNull(EnumPropertyRules.validateValue(labelPlacement, StoredPropertyValue("none")))
        assertEquals(
            PropertyValueViolation.NotInEnum("labelPlacement", "left", values),
            EnumPropertyRules.validateValue(labelPlacement, StoredPropertyValue("left")),
        )
        assertIs<PropertyValueViolation.NotInEnum>(
            EnumPropertyRules.validateValue(labelPlacement, StoredPropertyValue(null)),
        )
        assertIs<PropertyValueViolation.NotInEnum>(
            EnumPropertyRules.validateValue(labelPlacement, StoredPropertyValue("")),
        )
    }

    @Test
    fun `an enum value refuses a token alpha adjustment and states`() {
        val cases = mapOf(
            "tokenId" to StoredPropertyValue(null, tokenReference = true),
            "alpha" to StoredPropertyValue("none", alpha = "0.5"),
            "adjustment" to StoredPropertyValue("none", adjustment = "2"),
            "states" to StoredPropertyValue("none", states = true),
        )
        cases.forEach { (field, value) ->
            assertEquals(
                PropertyValueViolation.LiteralOnly("labelPlacement", field, values),
                EnumPropertyRules.validateValue(labelPlacement, value),
                field,
            )
        }
    }

    @Test
    fun `values of other types are not checked`() {
        val padding = PropertyDefinition("padding", "dimension", null)
        assertNull(EnumPropertyRules.validateValue(padding, StoredPropertyValue("left", tokenReference = true)))
    }
}
