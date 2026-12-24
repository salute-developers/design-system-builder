package com.dsbuilder.ds.app

import io.ktor.http.HttpMethod
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.runTestApplication
import io.ktor.test.dispatcher.runTestWithRealTime
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.minutes

/** Предел реального времени одного интеграционного сценария на общем медленном раннере CI. */
val INTEGRATION_TEST_TIMEOUT = 5.minutes

/**
 * Замена `io.ktor.server.testing.testApplication` для сценариев с PostgreSQL.
 *
 * Ktor 3.3 зашивает в `testApplication` предел `runTest` в 60 секунд, и изменить его нельзя ни параметром, ни
 * системным свойством kotlinx-coroutines-test. Локально самый долгий сценарий занимает около 22 секунд, но на раннере
 * GitHub Actions все тесты идут в 3–4 раза медленнее, и разные сценарии стабильно упирались в минуту. Тело сценария
 * то же самое, меняется только предел.
 *
 * С [journalStatistics] перед запросом журнала (`/changes`) после записей пересобирается статистика этой БД.
 * На стенде её пересобирает автоанализ (V56); без этого планировщик видит пустые таблицы, запросы журнала идут
 * десятки секунд и упираются в лимит чтения журнала. Хрупкость SQL журнала на свежем импорте — отдельная задача
 * (tools/verification/README.md).
 */
fun integrationTestApplication(
    journalStatistics: IsolatedPostgresDatabase? = null,
    block: suspend ApplicationTestBuilder.() -> Unit,
) {
    runTestWithRealTime(timeout = INTEGRATION_TEST_TIMEOUT) {
        runTestApplication {
            journalStatistics?.let { database -> application { refreshJournalStatistics(database) } }
            block()
        }
    }
}

private fun Application.refreshJournalStatistics(database: IsolatedPostgresDatabase) {
    val stale = AtomicBoolean(true)
    intercept(ApplicationCallPipeline.Plugins) {
        if ("/changes" in call.request.path() && stale.getAndSet(false)) database.analyze()
        if (call.request.httpMethod != HttpMethod.Get) stale.set(true)
    }
}
