package com.dsbuilder.ds.core.data

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.jetbrains.exposed.v1.core.DatabaseConfig
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.sql.Connection

/**
 * Bounded PostgreSQL connection pool and its Exposed handle.
 *
 * @property database Exposed database bound to the owned Hikari pool
 */
class PostgresDatabasePool private constructor(
    private val dataSource: HikariDataSource,
    val database: Database,
) : AutoCloseable {
    private val ownedDatabases = mutableListOf(database)
    private val statistics = JournalStatisticsRefresher(database).also {
        JournalStatisticsRefresh.register(database, it)
    }

    /** Number of connections currently borrowed from the pool. */
    val activeConnections: Int
        get() = dataSource.hikariPoolMXBean.activeConnections

    /** Number of idle connections currently retained by the pool. */
    val idleConnections: Int
        get() = dataSource.hikariPoolMXBean.idleConnections

    /** Number of callers currently waiting for a connection. */
    val pendingConnections: Int
        get() = dataSource.hikariPoolMXBean.threadsAwaitingConnection

    /** Total number of physical connections owned by the pool. */
    val totalConnections: Int
        get() = dataSource.hikariPoolMXBean.totalConnections

    /** Ограниченный снимок счётчиков без адресов БД и учётных данных. */
    fun diagnosticState(): Map<String, Int> = mapOf(
        "active" to activeConnections,
        "idle" to idleConnections,
        "pending" to pendingConnections,
        "total" to totalConnections,
    )

    @Synchronized
    override fun close() {
        try {
            JournalStatisticsRefresh.unregister(database)
            statistics.close()
            dataSource.close()
        } finally {
            ownedDatabases.forEach(TransactionManager::closeAndUnregister)
            ownedDatabases.clear()
        }
    }

    @Synchronized
    internal fun ownDatabase(database: Database) {
        if (dataSource.isClosed) {
            TransactionManager.closeAndUnregister(database)
            error("PostgreSQL pool is closed")
        }
        ownedDatabases += database
    }

    internal fun borrowPublicationConnection(): Connection = dataSource.connection

    internal fun evictPublicationConnection(connection: Connection) = dataSource.evictConnection(connection)

    companion object {
        /** Creates a validated bounded PostgreSQL pool. */
        fun create(
            jdbcUrl: String,
            user: String,
            password: String,
            maximumPoolSize: Int,
            connectionTimeoutMs: Long,
        ): PostgresDatabasePool {
            require(maximumPoolSize > 0) { "Pool size must be positive" }
            val configuration = HikariConfig().apply {
                this.jdbcUrl = jdbcUrl
                username = user
                this.password = password
                driverClassName = "org.postgresql.Driver"
                this.maximumPoolSize = maximumPoolSize
                minimumIdle = 0
                this.connectionTimeout = connectionTimeoutMs
                poolName = "ds-service-postgres"
                isAutoCommit = false
                // Пакетные вставки уходят многострочными INSERT вместо команды на каждую строку.
                // Для переписанных пакетов драйвер возвращает SUCCESS_NO_INFO вместо числа строк:
                // на счётчики batchInsert не полагаться.
                addDataSourceProperty("reWriteBatchedInserts", "true")
            }
            val dataSource = HikariDataSource(configuration)
            // Exposed по умолчанию повторяет транзакцию на любую SQLException, включая нехватку пула и отмену
            // по statement_timeout; повтор конфликтов сериализации делает ExposedTransactionRunner сам.
            val database = Database.connect(dataSource, databaseConfig = DatabaseConfig { defaultMaxAttempts = 1 })
            return PostgresDatabasePool(dataSource, database)
        }
    }
}
