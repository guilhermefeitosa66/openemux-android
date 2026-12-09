package com.openemux.mobile.data.dumps

import android.database.sqlite.SQLiteDatabase
import java.io.File

/** The dump list through Android's own SQLite, read-only (issue 1279). */
class AndroidSql(file: File) : SqlSource {
    private val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)

    override fun rows(sql: String, args: List<String>): List<List<String?>> =
        db.rawQuery(sql, args.toTypedArray()).use { c ->
            buildList { while (c.moveToNext()) add((0 until c.columnCount).map { if (c.isNull(it)) null else c.getString(it) }) }
        }

    override fun close() = db.close()
}
