package com.dsbuilder.ds.app

import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals

/** Создание дизайн-системы выбирает дочерние строки модели компонентов по индексу, а не полным проходом. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class ComponentChildLookupIndexesPostgresIntegrationTest {
    @Test
    fun `every parent lookup of component model children leads an index`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            val indexed = DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use {
                it.createStatement().executeQuery(LEADING_COLUMNS).use { rows ->
                    buildSet { while (rows.next()) add(rows.getString(1) to rows.getString(2)) }
                }
            }
            assertEquals(emptyList(), PARENT_LOOKUPS.filterNot { it in indexed })
        }
    }

    private companion object {
        val LEADING_COLUMNS = """
            SELECT c.relname, a.attname
            FROM pg_index i
            JOIN pg_class c ON c.oid = i.indrelid
            JOIN pg_namespace n ON n.oid = c.relnamespace AND n.nspname = 'public'
            JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = i.indkey[0]
        """.trimIndent()

        val PARENT_LOOKUPS = listOf(
            "appearance_combination_members" to "appearance_combination_id",
            "component_style_reference_styles" to "reference_id",
            "variation_property_values" to "style_id",
            "variation_property_values" to "appearance_id",
            "appearance_variation_values" to "appearance_variation_id",
            "component_style_reference_revisions" to "invariant_property_value_id",
            "component_style_reference_revisions" to "variation_property_value_id",
            "component_style_reference_revisions" to "style_combination_id",
            "component_style_reference_revisions" to "target_appearance_id",
            "appearance_combinations" to "appearance_id",
            "style_combinations" to "appearance_id",
            "invariant_property_values" to "appearance_id",
            "style_combination_members" to "combination_id",
            "property_variations" to "variation_id",
        )
    }
}
