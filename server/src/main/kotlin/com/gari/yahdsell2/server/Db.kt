package com.gari.yahdsell2.server

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.flywaydb.core.Flyway
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Types
import java.util.UUID

/** Small, plain-SQL database helper (PostgreSQL). */
class Db(config: ServerConfig) {
    val dataSource: HikariDataSource = HikariDataSource(HikariConfig().apply {
        jdbcUrl = config.databaseUrl
        username = config.databaseUser
        password = config.databasePassword
        // Free database plans allow only a few connections.
        maximumPoolSize = 5
        minimumIdle = 1
        connectionTimeout = 20_000
        idleTimeout = 120_000
        maxLifetime = 600_000
        poolName = "yahdsell"
    })

    fun migrate() {
        Flyway.configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration")
            .load()
            .migrate()
    }

    suspend fun <T> read(block: (Connection) -> T): T = withContext(Dispatchers.IO) {
        dataSource.connection.use { block(it) }
    }

    suspend fun <T> tx(block: (Connection) -> T): T = withContext(Dispatchers.IO) {
        dataSource.connection.use { c ->
            c.autoCommit = false
            try {
                val result = block(c)
                c.commit()
                result
            } catch (e: Throwable) {
                c.rollback()
                throw e
            } finally {
                c.autoCommit = true
            }
        }
    }

    fun close() = dataSource.close()
}

fun newId(): String = UUID.randomUUID().toString()
fun now(): Long = System.currentTimeMillis()

private fun PreparedStatement.bind(params: List<Any?>) {
    params.forEachIndexed { index, value ->
        val i = index + 1
        when (value) {
            null -> setNull(i, Types.NULL)
            is String -> setString(i, value)
            is Int -> setInt(i, value)
            is Long -> setLong(i, value)
            is Double -> setDouble(i, value)
            is Boolean -> setBoolean(i, value)
            is List<*> -> setArray(i, connection.createArrayOf("text", value.map { it?.toString() }.toTypedArray()))
            else -> setObject(i, value)
        }
    }
}

fun <T> Connection.list(sql: String, params: List<Any?> = emptyList(), map: (ResultSet) -> T): List<T> =
    prepareStatement(sql).use { st ->
        st.bind(params)
        st.executeQuery().use { rs ->
            val out = ArrayList<T>()
            while (rs.next()) out.add(map(rs))
            out
        }
    }

fun <T> Connection.one(sql: String, params: List<Any?> = emptyList(), map: (ResultSet) -> T): T? =
    list(sql, params, map).firstOrNull()

fun Connection.exec(sql: String, params: List<Any?> = emptyList()): Int =
    prepareStatement(sql).use { st ->
        st.bind(params)
        st.executeUpdate()
    }

fun Connection.count(sql: String, params: List<Any?> = emptyList()): Int =
    one(sql, params) { it.getInt(1) } ?: 0

fun ResultSet.str(col: String): String = getString(col) ?: ""
fun ResultSet.strOrNull(col: String): String? = getString(col)
fun ResultSet.longOrNull(col: String): Long? = getLong(col).takeUnless { wasNull() }
fun ResultSet.doubleOrNull(col: String): Double? = getDouble(col).takeUnless { wasNull() }
fun ResultSet.stringList(col: String): List<String> =
    (getArray(col)?.array as? Array<*>)?.mapNotNull { it?.toString() } ?: emptyList()

/** Builds SQL text and its parameters together, so the "?" marks always line up. */
class Sql {
    private val text = StringBuilder()
    val params = ArrayList<Any?>()

    fun add(fragment: String, vararg values: Any?): Sql {
        text.append(fragment).append(' ')
        params.addAll(values)
        return this
    }

    override fun toString() = text.toString()
}

/** Escapes % and _ so user text is matched literally inside LIKE. */
fun likeEscape(s: String) = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
