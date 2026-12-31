package com.closetalker.core.storage

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Android local SQLite driver backed by the platform [SQLiteOpenHelper].
 * Operates strictly on-device with zero network dependencies or permissions.
 */
class AndroidSqliteDriver(
    context: Context,
    databaseName: String = ChatDatabaseSchema.DATABASE_NAME,
) : SqliteDriver {

    private val helper = object : SQLiteOpenHelper(
        context.applicationContext,
        databaseName,
        null,
        ChatDatabaseSchema.DATABASE_VERSION,
    ) {
        override fun onCreate(db: SQLiteDatabase) {
            ChatDatabaseSchema.CREATE_STATEMENTS.forEach { sql ->
                db.execSQL(sql)
            }
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            ChatDatabaseSchema.CREATE_STATEMENTS.forEach { sql ->
                db.execSQL(sql)
            }
        }
    }

    override fun execute(sql: String, args: List<String?>) {
        val db = helper.writableDatabase
        if (args.isEmpty()) {
            db.execSQL(sql)
        } else {
            val statement = db.compileStatement(sql)
            try {
                args.forEachIndexed { index, value ->
                    val bindIndex = index + 1
                    if (value == null) {
                        statement.bindNull(bindIndex)
                    } else {
                        statement.bindString(bindIndex, value)
                    }
                }
                statement.execute()
            } finally {
                statement.close()
            }
        }
    }

    override fun query(sql: String, args: List<String?>): List<List<String?>> {
        val db = helper.readableDatabase
        val selectionArgs = args.map { it ?: "" }.toTypedArray()
        val results = mutableListOf<List<String?>>()
        db.rawQuery(sql, if (args.isEmpty()) null else selectionArgs).use { cursor ->
            val columnCount = cursor.columnCount
            while (cursor.moveToNext()) {
                val row = ArrayList<String?>(columnCount)
                for (col in 0 until columnCount) {
                    row.add(if (cursor.isNull(col)) null else cursor.getString(col))
                }
                results.add(row)
            }
        }
        return results
    }

    override fun close() {
        helper.close()
    }
}
