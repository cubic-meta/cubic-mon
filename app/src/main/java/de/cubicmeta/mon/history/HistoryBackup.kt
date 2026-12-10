package de.cubicmeta.mon.history

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import androidx.sqlite.db.SupportSQLiteDatabase
import de.cubicmeta.mon.history.db.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter

/**
 * Writes the whole history (network, memory, every series and the speed test results) to a JSON
 * file and reads it back,
 * replacing what is stored. Meant for carrying the history across a reinstall or onto another
 * device.
 *
 * The file keeps each table as a column header plus rows of values (numbers; strings and nulls only
 * where the column takes them), so a file from an older or
 * newer build still loads: missing columns take the column default, unknown ones are ignored.
 * Both directions stream, since the hour and day tiers add up to hundreds of thousands of rows.
 */
class HistoryBackup(
    private val db: AppDatabase,
    private val flushAll: suspend () -> Unit,
    private val appVersion: String,
    private val clock: () -> Long,
) {
    data class Counts(val bucket: Int, val gauge: Int, val series: Int, val speedTests: Int = 0) {
        val total: Int get() = bucket + gauge + series + speedTests
    }

    class InvalidBackupException(message: String) : Exception(message)

    /** Flushes the pending samples first, so the file holds everything recorded up to now. */
    suspend fun export(out: OutputStream): Counts {
        flushAll()
        return withContext(Dispatchers.IO) {
            val counts = IntArray(TABLES.size)
            val writer = JsonWriter(OutputStreamWriter(out, Charsets.UTF_8))
            db.runInTransaction {
                val sql = db.openHelper.writableDatabase
                writer.beginObject()
                writer.name("format").value(FORMAT)
                writer.name("formatVersion").value(FORMAT_VERSION.toLong())
                writer.name("schemaVersion").value(sql.version.toLong())
                writer.name("appVersion").value(appVersion)
                writer.name("exportedAtMs").value(clock())
                writer.name("tables").beginObject()
                TABLES.forEachIndexed { i, table -> counts[i] = writeTable(sql, table, writer) }
                writer.endObject()
                writer.endObject()
            }
            writer.flush()
            Counts(counts[0], counts[1], counts[2], counts[3])
        }
    }

    private fun writeTable(sql: SupportSQLiteDatabase, table: String, writer: JsonWriter): Int {
        var rows = 0
        sql.query("SELECT * FROM $table").use { c ->
            writer.name(table).beginObject()
            writer.name("columns").beginArray()
            c.columnNames.forEach { writer.value(it) }
            writer.endArray()
            writer.name("rows").beginArray()
            while (c.moveToNext()) {
                writer.beginArray()
                for (col in 0 until c.columnCount) {
                    when (c.getType(col)) {
                        Cursor.FIELD_TYPE_NULL -> writer.nullValue()
                        Cursor.FIELD_TYPE_STRING -> writer.value(c.getString(col))
                        else -> writer.value(c.getLong(col))
                    }
                }
                writer.endArray()
                rows++
            }
            writer.endArray()
            writer.endObject()
        }
        return rows
    }

    /**
     * Clears all history tables and fills them from [input] in one transaction. Anything wrong
     * with the file throws, and the transaction rolls back, leaving the stored history as it was.
     */
    suspend fun import(input: InputStream): Counts = withContext(Dispatchers.IO) {
        val reader = JsonReader(InputStreamReader(input, Charsets.UTF_8))
        val counts = IntArray(TABLES.size)
        db.runInTransaction {
            val sql = db.openHelper.writableDatabase
            TABLES.forEach { sql.execSQL("DELETE FROM $it") }
            var formatSeen = false
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "format" -> {
                        val format = reader.nextString()
                        if (format != FORMAT) throw InvalidBackupException("Not a cubic-mon history file ($format)")
                        formatSeen = true
                    }
                    "formatVersion" -> {
                        val version = reader.nextInt()
                        if (version > FORMAT_VERSION) {
                            throw InvalidBackupException("File format $version is newer than this app supports ($FORMAT_VERSION)")
                        }
                    }
                    "tables" -> {
                        if (!formatSeen) throw InvalidBackupException("Not a cubic-mon history file")
                        reader.beginObject()
                        while (reader.hasNext()) {
                            val i = TABLES.indexOf(reader.nextName())
                            if (i < 0) reader.skipValue() else counts[i] = readTable(sql, TABLES[i], reader)
                        }
                        reader.endObject()
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            if (!formatSeen) throw InvalidBackupException("Not a cubic-mon history file")
        }
        Counts(counts[0], counts[1], counts[2], counts[3])
    }

    private class Column(val name: String, val required: Boolean, val nullable: Boolean, val text: Boolean)

    private fun readTable(sql: SupportSQLiteDatabase, table: String, reader: JsonReader): Int {
        val known = columnsOf(sql, table).associateBy { it.name }
        // For each column of the file: the live table's column, or null to drop it.
        var mapping: List<Column?>? = null
        var rows = 0
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "columns" -> {
                    val names = mutableListOf<String>()
                    reader.beginArray()
                    while (reader.hasNext()) names += reader.nextString()
                    reader.endArray()
                    val missing = known.values.filter { it.required && it.name !in names }
                    if (missing.isNotEmpty()) {
                        throw InvalidBackupException("$table lacks the columns ${missing.joinToString { it.name }}")
                    }
                    mapping = names.map { known[it] }
                }
                "rows" -> {
                    val columns = mapping ?: throw InvalidBackupException("$table has rows before its columns")
                    val tierIndex = columns.indexOfFirst { it?.name == "tier" }
                    reader.beginArray()
                    while (reader.hasNext()) {
                        val values = ContentValues(columns.size)
                        var i = 0
                        reader.beginArray()
                        while (reader.hasNext()) {
                            val column = columns.getOrNull(i++)
                            if (column == null) reader.skipValue() else readValue(reader, table, column, values)
                        }
                        reader.endArray()
                        if (i != columns.size) throw InvalidBackupException("$table has a row with $i values, expected ${columns.size}")
                        // A tier this build does not know would crash Tier.fromId when read.
                        if (tierIndex >= 0 && values.getAsLong("tier").toInt() !in TIER_IDS) continue
                        sql.insert(table, SQLiteDatabase.CONFLICT_REPLACE, values)
                        rows++
                    }
                    reader.endArray()
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return rows
    }

    private fun readValue(reader: JsonReader, table: String, column: Column, values: ContentValues) {
        when (reader.peek()) {
            JsonToken.NUMBER -> values.put(column.name, reader.nextLong())
            JsonToken.STRING if column.text -> values.put(column.name, reader.nextString())
            JsonToken.NULL if column.nullable -> {
                reader.nextNull()
                values.putNull(column.name)
            }
            else -> throw InvalidBackupException("$table.${column.name} has a value of the wrong type")
        }
    }

    /** The live table's columns; required means NOT NULL without a default. */
    private fun columnsOf(sql: SupportSQLiteDatabase, table: String): List<Column> =
        sql.query("PRAGMA table_info($table)").use { c ->
            val name = c.getColumnIndexOrThrow("name")
            val notNull = c.getColumnIndexOrThrow("notnull")
            val default = c.getColumnIndexOrThrow("dflt_value")
            val type = c.getColumnIndexOrThrow("type")
            buildList {
                while (c.moveToNext()) {
                    val isNotNull = c.getInt(notNull) == 1
                    add(
                        Column(
                            c.getString(name),
                            required = isNotNull && c.isNull(default),
                            nullable = !isNotNull,
                            text = c.getString(type).equals("TEXT", ignoreCase = true),
                        ),
                    )
                }
            }
        }

    companion object {
        const val FORMAT = "cubic-mon-history"
        const val FORMAT_VERSION = 1

        /** Fixed, so a file can never name a table to write to. Order matches [Counts]. */
        internal val TABLES = listOf("bucket", "gauge_bucket", "series_bucket", "speed_test")
        private val TIER_IDS = Tier.entries.map { it.id }.toSet()
    }
}
