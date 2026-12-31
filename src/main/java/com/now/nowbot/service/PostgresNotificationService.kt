package com.now.nowbot.service

import com.zaxxer.hikari.HikariDataSource
import jakarta.annotation.PreDestroy
import org.postgresql.PGConnection
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import java.sql.Connection
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

@Service
class PostgresNotificationService(private val dataSource: DataSource) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val jdbc = JdbcTemplate(dataSource)
    private val handlers = ConcurrentHashMap<String, (String) -> Unit>()
    private val listener = Thread.ofVirtual().name("nowbot-pg-listener").unstarted(::listen)

    fun subscribe(channel: String, handler: (String) -> Unit) {
        require(channel.matches(Regex("[a-z_]+")))
        check(listener.state == Thread.State.NEW && handlers.putIfAbsent(channel, handler) == null)
    }

    fun publish(channel: String, payload: String) {
        jdbc.queryForObject("SELECT 1 FROM pg_notify(?, ?)", Int::class.java, channel, payload)
    }

    @EventListener(ApplicationReadyEvent::class)
    fun start() = listener.start()

    @PreDestroy
    fun stop() = listener.interrupt()

    private fun listen() {
        while (!listener.isInterrupted) {
            try {
                val connection = dataSource.connection
                try {
                    receiveNotifications(connection)
                } finally {
                    closeListenerConnection(connection)
                }
            } catch (e: Exception) {
                if (listener.isInterrupted) return
                log.warn("PostgreSQL 监听连接中断, 3 秒后重连", e)
                try {
                    Thread.sleep(3000)
                } catch (_: InterruptedException) {
                    return
                }
            }
        }
    }

    private fun closeListenerConnection(connection: Connection) {
        // LISTEN 随物理会话结束, 避免在断开的连接上执行 UNLISTEN 覆盖原异常.
        if (dataSource is HikariDataSource) {
            dataSource.evictConnection(connection)
            return
        }
        connection.use {
            if (connection.isValid(5)) connection.createStatement().use { it.execute("UNLISTEN *") }
        }
    }

    private fun receiveNotifications(connection: Connection) {
        connection.autoCommit = true
        val pg = connection.unwrap(PGConnection::class.java)
        connection.createStatement().use { statement ->
            handlers.keys.forEach { statement.execute("LISTEN $it") }
        }

        // getNotifications 只读套接字, 连接池也不会为已借出的连接保活.
        var lastHeartbeat = System.nanoTime()
        while (!listener.isInterrupted) {
            if (System.nanoTime() - lastHeartbeat >= TimeUnit.MINUTES.toNanos(1)) {
                check(connection.isValid(5)) { "PostgreSQL 监听连接心跳失败" }
                lastHeartbeat = System.nanoTime()
            }
            for (notice in pg.getNotifications(1000).orEmpty()) {
                val handler = handlers[notice.name] ?: continue
                Thread.startVirtualThread {
                    runCatching { handler(notice.parameter) }
                        .onFailure { log.error("处理 PostgreSQL 通知失败: ${notice.name}", it) }
                }
            }
        }
    }
}
