package com.dsbuilder.ds.app

import org.jetbrains.exposed.v1.core.Transaction
import org.jetbrains.exposed.v1.core.statements.GlobalStatementInterceptor
import org.jetbrains.exposed.v1.core.statements.StatementContext
import org.jetbrains.exposed.v1.core.statements.api.PreparedStatementApi
import org.jetbrains.exposed.v1.core.statements.expandArgs
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.slf4j.MDC
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertEquals

/**
 * Считает обращения Exposed к базе во всех транзакциях тестового процесса. Подключается через ServiceLoader
 * (`META-INF/services`), поэтому видит и транзакции, которые открывают HTTP-маршруты. [snapshot] включает
 * фоновую работу. [readOnlyExecutions] исключает транзакции записи. Для изолированного HTTP-замера
 * используется [countRequest].
 */
class QueryCounter : GlobalStatementInterceptor {
    override fun afterExecution(
        transaction: Transaction,
        contexts: List<StatementContext>,
        executedStatement: PreparedStatementApi,
    ) {
        MDC.get("correlationId")?.let { requestExecutions[it]?.incrementAndGet() }
        if ((transaction as JdbcTransaction).connection.readOnly) {
            reads.incrementAndGet()
            capturedReads.get()?.let { captured -> contexts.forEach { captured.add(it.expandArgs(transaction)) } }
        }
        executions.incrementAndGet()
        statements.addAndGet(contexts.size.toLong())
        if (profiling.get()) {
            val sql = contexts.first().sql(transaction)
            byKind.computeIfAbsent(kind(sql)) { AtomicLong() }.addAndGet(contexts.size.toLong())
        }
    }

    /** Показания счётчика на момент вызова. */
    data class Snapshot(val executions: Long, val statements: Long, val byKind: Map<String, Long>) {
        /** Разность показаний: что произошло между двумя вызовами [QueryCounter.snapshot]. */
        operator fun minus(before: Snapshot) = Snapshot(
            executions - before.executions,
            statements - before.statements,
            byKind.mapValues { (kind, count) -> count - before.byKind.getOrDefault(kind, 0L) }
                .filterValues { it != 0L },
        )
    }

    companion object {
        private val requestExecutions = ConcurrentHashMap<String, AtomicLong>()
        private val reads = AtomicLong()
        private val capturedReads =
            java.util.concurrent.atomic.AtomicReference<java.util.concurrent.ConcurrentLinkedQueue<String>?>()

        /** Собирает точные SQL чтения для последующей проверки плана в изолированной тестовой базе. */
        suspend fun <T> captureReads(request: suspend () -> T): Pair<T, List<String>> {
            val captured = java.util.concurrent.ConcurrentLinkedQueue<String>()
            check(capturedReads.compareAndSet(null, captured))
            try {
                return request() to captured.toList()
            } finally {
                capturedReads.set(null)
            }
        }

        /** Число выполнений в read-only транзакциях Exposed. */
        val readOnlyExecutions: Long get() = reads.get()

        private val executions = AtomicLong()
        private val statements = AtomicLong()
        private val byKind = ConcurrentHashMap<String, AtomicLong>()
        private const val SETTINGS_PREVIEW = 110
        private val profiling = java.util.concurrent.atomic.AtomicBoolean(false)

        /** Включает разбивку по таблице и виду операции; без неё считаются только итоги. */
        fun profile(enabled: Boolean) = profiling.set(enabled)

        /** Текущие показания. */
        fun snapshot() = Snapshot(executions.get(), statements.get(), byKind.mapValues { it.value.get() })

        /** Считает все SQL-вызовы HTTP-запроса с переданным correlationId, исключая фоновую работу. */
        suspend fun <T> countRequest(request: suspend (String) -> T): Pair<T, Long> {
            val id = UUID.randomUUID().toString()
            val executions = AtomicLong()
            requestExecutions[id] = executions
            try {
                val result = request(id)
                val count = executions.get()
                check(count > 0) { "No SQL executions attributed to HTTP request $id" }
                return result to count
            } finally {
                requestExecutions.remove(id)
            }
        }

        /** Проверяет число прямых чтений участников внутри одного HTTP-запроса. */
        suspend fun <T> withMemberReads(expected: Long, request: suspend () -> T): T {
            profile(true)
            try {
                val before = snapshot()
                val result = request()
                val measured = snapshot() - before
                assertEquals(expected, measured.byKind.getOrDefault("SELECT style_combination_members", 0L))
                return result
            } finally {
                profile(false)
            }
        }

        private fun kind(sql: String): String {
            val trimmed = sql.trimStart()
            val verb = trimmed.substringBefore(' ').uppercase()
            return when (verb) {
                "SELECT" -> {
                    if (trimmed.contains(") AS style_combination_members WHERE ", ignoreCase = true)) {
                        return "SELECT style_combination_members"
                    }
                    val from = Regex("(?i)\\bfrom\\s+\"?([a-z_]+)\"?").find(trimmed)?.groupValues?.get(1)
                    if (trimmed.contains("pg_advisory", ignoreCase = true) ||
                        trimmed.contains("set_config", ignoreCase = true) ||
                        trimmed.contains("current_setting", ignoreCase = true)
                    ) {
                        "SELECT <settings/locks> ${trimmed.take(SETTINGS_PREVIEW).replace('\n', ' ')}"
                    } else {
                        "SELECT ${from ?: "?"}"
                    }
                }
                "INSERT" -> "INSERT ${Regex("(?i)into\\s+\"?([a-z_]+)\"?").find(trimmed)?.groupValues?.get(1) ?: "?"}"
                "UPDATE" -> "UPDATE ${Regex("(?i)update\\s+\"?([a-z_]+)\"?").find(trimmed)?.groupValues?.get(1) ?: "?"}"
                "DELETE" -> "DELETE ${Regex("(?i)from\\s+\"?([a-z_]+)\"?").find(trimmed)?.groupValues?.get(1) ?: "?"}"
                else -> verb
            }
        }
    }
}
