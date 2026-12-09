package com.openemux.mobile.data.dumps

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.sql.DriverManager
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The dump list's SQL on the JVM, through sqlite-jdbc, bound as text like Android's rawQuery. */
class JdbcSql(file: File) : SqlSource {
    private val connection = DriverManager.getConnection("jdbc:sqlite:${file.path}")

    override fun rows(sql: String, args: List<String>): List<List<String?>> =
        connection.prepareStatement(sql).use { st ->
            args.forEachIndexed { i, a -> st.setString(i + 1, a) }
            st.executeQuery().use { rs ->
                val n = rs.metaData.columnCount
                buildList { while (rs.next()) add((1..n).map { rs.getString(it) }) }
            }
        }

    override fun close() = connection.close()
}

/** Synthetic dump lists: made-up names and filler bytes, never a real game's (CLAUDE.md, "Never in the repository"). */
object DumpFixtures {
    /** The desktop's schema (`core/identity.py`, format 1). */
    private val SCHEMA = listOf(
        "CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)",
        "CREATE TABLE dumps(id INTEGER PRIMARY KEY, system TEXT NOT NULL, name TEXT NOT NULL, game_key TEXT NOT NULL," +
            " region TEXT NOT NULL, languages TEXT NOT NULL, revision TEXT NOT NULL, source TEXT NOT NULL, tracks INTEGER NOT NULL)",
        "CREATE TABLE files(dump_id INTEGER NOT NULL, size INTEGER NOT NULL, crc32 TEXT NOT NULL, sha1 TEXT)",
        "CREATE INDEX files_crc ON files(crc32, size)",
        "CREATE INDEX files_dump ON files(dump_id)",
    )

    data class Dump(
        val id: Long, val system: String, val name: String, val files: List<DumpHash>,
        val region: String = "", val languages: String = "", val revision: String = "", val source: String = "no-intro",
    )

    fun hashOf(bytes: ByteArray): DumpHash {
        val crc = CRC32().apply { update(bytes) }.value
        val sha = MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02X".format(it) }
        return DumpHash(bytes.size.toLong(), "%08X".format(crc), sha)
    }

    /** Filler bytes, the same for the same seed. */
    fun filler(size: Int, seed: Int = 1): ByteArray = ByteArray(size) { ((it * 31 + seed * 7) % 251).toByte() }

    fun database(file: File, dumps: List<Dump>, format: String = "1", version: String = "test-1"): File {
        file.delete()
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { c ->
            c.createStatement().use { st -> SCHEMA.forEach(st::execute) }
            c.prepareStatement("INSERT INTO meta VALUES (?, ?)").use { st ->
                for ((k, v) in listOf("format" to format, "version" to version)) { st.setString(1, k); st.setString(2, v); st.execute() }
            }
            for (d in dumps) {
                c.prepareStatement("INSERT INTO dumps VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)").use { st ->
                    st.setLong(1, d.id); st.setString(2, d.system); st.setString(3, d.name); st.setString(4, d.name.substringBefore(" (").lowercase())
                    st.setString(5, d.region); st.setString(6, d.languages); st.setString(7, d.revision); st.setString(8, d.source); st.setInt(9, d.files.size)
                    st.execute()
                }
                for (f in d.files) {
                    c.prepareStatement("INSERT INTO files VALUES (?, ?, ?, ?)").use { st ->
                        st.setLong(1, d.id); st.setLong(2, f.size); st.setString(3, f.crc32); st.setString(4, f.sha1); st.execute()
                    }
                }
            }
        }
        return file
    }

    /** [db] zipped as the APK carries it: one member, `identity.db`. */
    fun zipped(db: File, member: String = DumpList.DB_FILENAME): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(member))
            zip.write(db.readBytes())
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    /** A list extracted to [dir] from a zip of [dumps], read through sqlite-jdbc. */
    fun list(dir: File, dumps: List<Dump>, format: String = "1"): DumpList {
        val shipped = zipped(database(File(dir, "source.db"), dumps, format))
        return DumpList(File(dir, "identity/identity.db"), { shipped.inputStream() }, ::JdbcSql)
    }
}
