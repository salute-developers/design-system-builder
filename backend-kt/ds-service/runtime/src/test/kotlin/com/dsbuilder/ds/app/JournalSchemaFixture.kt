package com.dsbuilder.ds.app

import java.sql.Connection

/** Добавляет схему для проверки актуальными репозиториями, пропуская миграции данных V46/V47. */
internal object JournalSchemaFixture {
    fun applyTo(connection: Connection) {
        connection.createStatement().use { statement ->
            for (file in listOf(
                "V48__journal_action_membership.sql",
                "V49__journal_action_origins.sql",
                "V50__color_token_creation_action.sql",
                "V51__journal_action_order.sql",
                "V54__compose_preview_pull_requests.sql",
            )) {
                val resource = requireNotNull(javaClass.getResource("/dsbuilder/ds/db/migration/$file"))
                statement.execute(resource.readText())
            }
        }
    }
}
