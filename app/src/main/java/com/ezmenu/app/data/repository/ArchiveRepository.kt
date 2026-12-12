package com.ezmenu.app.data.repository

import android.content.Context
import android.util.JsonReader
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.ezmenu.app.data.local.EzMenuDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveRepository(private val context: Context, private val db: EzMenuDatabase, private val settings: SettingsRepository) {
    private val lock = Mutex()
    private val pending get() = File(context.filesDir, "restore.pending")
    private val transientRollback get() = File(context.filesDir, "restore-sessions.json")
    private val sessionPhotos get() = File(context.filesDir, "restore-session-photos")
    private val rollback get() = File(context.filesDir, "restore-rollback.ezmenu")
    val hasPreviousBackup get() = rollback.isFile && !pending.exists()
    private val covers get() = File(context.filesDir, "covers")

    data class Inspection(val recipes: Int, val entries: Int, val photos: Int)

    private fun tempDirectory(): File = Files.createTempDirectory(context.cacheDir.toPath(), "ezmenu-archive-").toFile()
    private fun replace(source: File, target: File) {
        Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    suspend fun export(target: File): File = withContext(Dispatchers.IO) {
        lock.withLock { writeArchive(target) }
    }

    private suspend fun writeArchive(target: File, sessionFile: File? = null): File {
        val dir = tempDirectory()
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, target.name + "." + UUID.randomUUID() + ".tmp")
        try {
            val media = sortedSetOf<String>()
            val localMedia = sortedSetOf<String>()
            val data = File(dir, "data.json")
            val preferences = settings.exportSettings()
            db.withTransaction {
                val sql = db.openHelper.writableDatabase
                db.journalDao().meta(CategoryState.KEY)?.let { encoded ->
                    val categories = JSONObject(encoded)
                    for (key in listOf(CategoryState.NAMES, CategoryState.TIMES, CategoryState.VIEWS)) {
                        preferences.put(key, categories.getString(key))
                    }
                }
                data.bufferedWriter().use { writer ->
                    writer.write("{\"tables\":")
                    writeArchiveTables(sql, writer, archiveTables, media)
                    writer.write(",\"settings\":" + preferences + "}")
                }
                sessionFile?.bufferedWriter()?.use { writeArchiveTables(sql, it, sessionTables, localMedia) }
            }
            if (sessionFile != null) {
                if (sessionPhotos.exists()) check(sessionPhotos.deleteRecursively())
                (localMedia - media).forEach { name ->
                    check(sessionPhotos.isDirectory || sessionPhotos.mkdirs())
                    File(covers, name).copyTo(File(sessionPhotos, name))
                }
            }
            val checks = JSONObject()
            val budget = ArchiveStreams()
            ZipOutputStream(temp.outputStream().buffered()).use { zip ->
                fun add(name: String, input: java.io.InputStream) {
                    val hash = input.use {
                        zip.putNextEntry(ZipEntry(name))
                        budget.transfer(name, it, zip)
                    }
                    zip.closeEntry()
                    if (name != "manifest.json") checks.put(name, hash)
                }
                add("data.json", data.inputStream())
                media.forEach { name ->
                    val photo = File(covers, name)
                    require(photo.isFile) { "缺少照片 $name，无法创建完整备份" }
                    add("covers/$name", photo.inputStream())
                }
                val manifest = JSONObject().put("format", 2).put("checksums", checks)
                add("manifest.json", manifest.toString().byteInputStream())
            }
            replace(temp, target)
            return target
        } finally { temp.delete(); dir.deleteRecursively() }
    }

    suspend fun inspect(file: File): Inspection = withContext(Dispatchers.IO) {
        val dir = tempDirectory()
        try { stageArchive(file, dir).inspection } finally { dir.deleteRecursively() }
    }

    private fun insertRows(sql: SupportSQLiteDatabase, table: String, next: () -> JSONObject?) {
        val columns = sql.query("PRAGMA table_info($table)").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(1)) }
        }
        val placeholders = columns.joinToString { "?" }
        sql.compileStatement("INSERT INTO $table (" + columns.joinToString() + ") VALUES ($placeholders)").use { insert ->
            while (true) {
                val record = next() ?: break
                require(record.length() == columns.size && columns.all(record::has)) { "备份字段不匹配" }
                columns.forEachIndexed { i, key ->
                    when (val value = record.get(key)) {
                        JSONObject.NULL -> insert.bindNull(i + 1)
                        is Float, is Double -> insert.bindDouble(i + 1, (value as Number).toDouble())
                        is Number -> insert.bindLong(i + 1, value.toLong())
                        is String -> insert.bindString(i + 1, value)
                        else -> error("备份字段类型无效")
                    }
                }
                insert.executeInsert()
            }
        }
    }

    private suspend fun apply(staged: StagedArchive) {
        db.withTransaction {
            val sql = db.openHelper.writableDatabase
            (archiveTables + sessionTables).reversed().forEach { sql.execSQL("DELETE FROM $it") }
            archiveTables.forEach { table ->
                File(staged.dir, "$table.rows").bufferedReader().use { rows ->
                    insertRows(sql, table) { rows.readLine()?.let(::JSONObject) }
                }
            }
            sql.query("PRAGMA foreign_key_check").use { require(!it.moveToFirst()) { "备份关联数据损坏" } }
        }
        val photos = File(staged.dir, "covers").listFiles().orEmpty()
        if (photos.isNotEmpty()) check(covers.isDirectory || covers.mkdirs()) { "照片目录无法写入" }
        photos.forEach { file ->
            val temp = File.createTempFile("restore-", ".tmp", covers)
            try { file.copyTo(temp, overwrite = true); replace(temp, File(covers, file.name)) } finally { temp.delete() }
        }
        settings.importSettings(staged.settings)
    }

    private suspend fun rollBack() {
        val dir = tempDirectory()
        try {
            apply(stageArchive(rollback, dir))
            sessionPhotos.listFiles().orEmpty().forEach { photo ->
                check(covers.isDirectory || covers.mkdirs())
                val temp = File.createTempFile("rollback-", ".tmp", covers)
                try { photo.copyTo(temp, overwrite = true); replace(temp, File(covers, photo.name)) }
                finally { temp.delete() }
            }
            if (transientRollback.isFile) db.withTransaction {
                JsonReader(transientRollback.bufferedReader()).use { reader ->
                    readArchiveTables(reader, sessionTables) { table, rows ->
                        insertRows(db.openHelper.writableDatabase, table) { if (rows.hasNext()) readArchiveRow(rows) else null }
                    }
                }
            }
            check(pending.delete())
            transientRollback.delete()
            sessionPhotos.deleteRecursively()
        } finally { dir.deleteRecursively() }
    }

    suspend fun restore(file: File) = withContext(Dispatchers.IO) {
        lock.withLock {
            val dir = tempDirectory()
            try {
                if (pending.exists()) rollBack()
                val staged = stageArchive(file, dir)
                writeArchive(rollback, transientRollback)
                pending.writeText("rollback")
                withContext(NonCancellable) {
                    try {
                        apply(staged)
                        check(pending.delete())
                    } catch (e: Exception) {
                        try { rollBack() } catch (failure: Exception) { e.addSuppressed(failure) }
                        throw e
                    }
                    val incoming = File(dir, "covers")
                    covers.listFiles()?.filter { it.isFile && !File(incoming, it.name).exists() }?.forEach { it.delete() }
                }
            } finally {
                dir.deleteRecursively()
                if (!pending.exists()) {
                    transientRollback.delete()
                    sessionPhotos.deleteRecursively()
                }
            }
        }
    }

    /** Clean only files owned by the image importer, after checking archived and live references. */
    suspend fun cleanUnusedPhotos(): Int = withContext(Dispatchers.IO) {
        lock.withLock {
            val cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
            val candidates = covers.listFiles().orEmpty().filter {
                it.isFile && it.name.startsWith("cover_") && it.name.endsWith(".jpg") && it.lastModified() < cutoff
            }
            if (candidates.isEmpty()) return@withLock 0
            db.withTransaction {
                val keep = mutableSetOf<String>()
                val projections = mapOf("recipes" to "coverImageRef", "steps" to "imageRef",
                    "cook_logs" to "coverRef,photosJson,snapshot", "editor_drafts" to "payload",
                    "cooking_sessions" to "status,snapshot")
                projections.forEach { (table, fields) ->
                    val where = if (table == "cooking_sessions") " WHERE status IN ('ACTIVE','INTERRUPTED')" else ""
                    db.openHelper.writableDatabase.query("SELECT $fields FROM $table$where").use { cursor ->
                        while (cursor.moveToNext()) {
                            val row = JSONObject()
                            cursor.columnNames.forEachIndexed { i, key -> row.put(key, cursor.getString(i) ?: JSONObject.NULL) }
                            collectMedia(table, row, keep)
                        }
                    }
                }
                candidates.count { it.name !in keep && it.delete() }
            }
        }
    }

    suspend fun exportPrevious(target: File) = withContext(Dispatchers.IO) {
        lock.withLock {
            check(hasPreviousBackup) { "没有恢复前副本" }
            target.parentFile?.mkdirs()
            val temp = File.createTempFile("previous-", ".tmp", target.absoluteFile.parentFile)
            try {
                rollback.copyTo(temp, overwrite = true)
                replace(temp, target)
                target
            } finally { temp.delete() }
        }
    }

    suspend fun recoverIfNeeded() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (pending.exists()) rollBack() else {
                transientRollback.delete()
                sessionPhotos.deleteRecursively()
            }
        }
    }
}
