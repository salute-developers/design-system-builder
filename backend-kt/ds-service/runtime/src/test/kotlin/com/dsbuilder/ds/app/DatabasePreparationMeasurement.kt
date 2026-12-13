package com.dsbuilder.ds.app

import org.flywaydb.core.Flyway
import org.flywaydb.core.api.output.MigrateResult
import org.testcontainers.containers.PostgreSQLContainer

/** Измеряет запуск самостоятельного контейнера, не меняя его жизненный цикл. */
internal fun PostgreSQLContainer<*>.startMeasured(): Unit =
    measureDatabasePreparation("standalone_server") { start() }

/** Измеряет реальную миграцию, включая ожидаемый отказ проверяемого перехода. */
internal fun Flyway.measuredMigrate(): MigrateResult = measureDatabasePreparation("migration") { migrate() }

private inline fun <T> measureDatabasePreparation(phase: String, action: () -> T): T {
    if (System.getenv("DS_VERIFY_DB_TIMINGS") != "true") return action()
    val started = System.nanoTime()
    var success = false
    try {
        return action().also { success = true }
    } finally {
        println("DS_DB_PREPARE $phase ${System.nanoTime() - started} success=$success")
    }
}
