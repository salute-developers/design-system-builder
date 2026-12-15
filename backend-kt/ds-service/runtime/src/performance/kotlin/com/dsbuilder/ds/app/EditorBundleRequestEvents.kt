package com.dsbuilder.ds.app

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory

/** Хранит только события текущего измеряемого запроса, сопоставленные по correlationId. */
internal class EditorBundleRequestEvents : AutoCloseable {
    private val root = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME) as Logger
    private val previousLevel = root.level
    private var correlation: String? = null
    private val events = mutableListOf<JsonObject>()
    private val appender = object : AppenderBase<ILoggingEvent>() {
        override fun append(event: ILoggingEvent) {
            val parsed = runCatching { Json.parseToJsonElement(event.formattedMessage).jsonObject }.getOrNull()
                ?: return
            synchronized(events) {
                if (parsed["correlationId"]?.jsonPrimitive?.content == correlation &&
                    parsed["event"]?.jsonPrimitive?.content in setOf("http_request", "ds_transaction")
                ) {
                    events += parsed
                }
            }
        }
    }

    init {
        appender.start()
        root.addAppender(appender)
        root.level = Level.INFO
    }

    fun begin(id: String) = synchronized(events) {
        events.clear()
        correlation = id
    }

    fun event(type: String): JsonObject = synchronized(events) {
        events.singleOrNull { it["event"]?.jsonPrimitive?.content == type }
            ?: error("Нет единственного события $type для $correlation")
    }

    suspend fun await(type: String): JsonObject = withTimeout(5_000) {
        while (synchronized(events) { events.none { it["event"]?.jsonPrimitive?.content == type } }) {
            delay(1)
        }
        event(type)
    }

    override fun close() {
        root.detachAppender(appender)
        appender.stop()
        root.level = previousLevel
    }
}
