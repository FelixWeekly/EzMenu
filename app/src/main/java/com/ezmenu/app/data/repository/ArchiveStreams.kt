package com.ezmenu.app.data.repository

import android.database.Cursor
import android.util.JsonReader
import android.util.JsonToken
import androidx.sqlite.db.SupportSQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.Writer
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Both sides of the format use the same uncompressed-byte and entry budget. */
internal class ArchiveStreams {
    private var total = 0L
    private var count = 0
    fun transfer(name: String, input: java.io.InputStream, output: java.io.OutputStream): String {
        require(++count <= 30000) { "备份最多包含 30000 项" }
        val limit = when (name) {
            "data.json" -> MAX_TOTAL
            "manifest.json" -> 8L * 1024 * 1024
            else -> 32L * 1024 * 1024
        }
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        var size = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            size += n
            total += n
            require(size <= limit && total <= MAX_TOTAL) { "超过备份容量（总计 512 MiB，单张照片 32 MiB）" }
            output.write(buffer, 0, n)
            digest.update(buffer, 0, n)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
    companion object { const val MAX_TOTAL = 512L * 1024 * 1024 }
}

internal val archiveTables = listOf("recipes", "ingredient_groups", "ingredients", "steps", "tags", "recipe_tags", "cook_logs", "pantry_items", "editor_drafts", "app_meta")
internal val sessionTables = listOf("cooking_sessions", "cooking_timers")
private val photoName = Regex("[A-Za-z0-9_.-]+")
internal fun validPhotoName(name: String) = photoName.matches(name) && !name.contains("..") && name != "."

internal fun collectMedia(table: String, row: JSONObject, names: MutableSet<String>) {
    fun add(ref: String) {
        val path = ref.replace('\\', '/')
        val name = when {
            ref.startsWith("cover:") -> ref.removePrefix("cover:")
            path.contains("/files/covers/") -> path.substringAfterLast('/')
            else -> return
        }
        require(validPhotoName(name)) { "照片引用无效" }
        names.add(name)
    }
    fun snapshot(json: JSONObject) {
        add(json.getJSONObject("recipe").optString("coverImageRef"))
        val steps = json.getJSONArray("steps")
        for (i in 0 until steps.length()) add(steps.getJSONObject(i).optString("imageRef"))
    }
    when (table) {
        "recipes" -> add(row.optString("coverImageRef"))
        "steps" -> add(row.optString("imageRef"))
        "cook_logs" -> {
            add(row.optString("coverRef"))
            val photos = JSONArray(row.getString("photosJson"))
            for (i in 0 until photos.length()) add(photos.getString(i))
            if (!row.isNull("snapshot")) snapshot(JSONObject(row.getString("snapshot")))
        }
        "editor_drafts" -> {
            val draft = JSONObject(row.getString("payload"))
            add(draft.optString("cover"))
            val steps = draft.getJSONArray("steps")
            for (i in 0 until steps.length()) {
                val step = steps.getJSONObject(i)
                add(step.optString("image"))
                add(step.optJSONObject("original")?.optString("imageRef").orEmpty())
            }
        }
        "cooking_sessions" -> if (row.getString("status") in setOf("ACTIVE", "INTERRUPTED"))
            snapshot(JSONObject(row.getString("snapshot")))
    }
}

internal fun writeArchiveTables(sql: SupportSQLiteDatabase, writer: Writer, tables: List<String>, media: MutableSet<String>) {
    writer.write("{")
    tables.forEachIndexed { index, table ->
        if (index > 0) writer.write(",")
        writer.write(JSONObject.quote(table) + ":[")
        sql.query("SELECT * FROM $table").use { cursor ->
            while (cursor.moveToNext()) {
                val row = JSONObject()
                cursor.columnNames.forEachIndexed { i, key ->
                    row.put(key, when (cursor.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                        Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                        Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                        else -> cursor.getString(i)
                    })
                }
                collectMedia(table, row, media)
                if (!cursor.isFirst) writer.write(",")
                writer.write(row.toString())
            }
        }
        writer.write("]")
    }
    writer.write("}")
}

internal fun readArchiveRow(reader: JsonReader): JSONObject = JSONObject().apply {
    reader.beginObject()
    while (reader.hasNext()) {
        val key = reader.nextName()
        require(!has(key)) { "备份字段重复" }
        put(key, when (reader.peek()) {
            JsonToken.NULL -> { reader.nextNull(); JSONObject.NULL }
            JsonToken.NUMBER -> reader.nextString().let { it.toIntOrNull() ?: it.toLongOrNull() ?: it.toDouble() }
            JsonToken.BOOLEAN -> reader.nextBoolean()
            JsonToken.STRING -> reader.nextString()
            else -> error("备份字段类型不匹配")
        })
    }
    reader.endObject()
}

internal fun readArchiveTables(reader: JsonReader, expected: List<String>, consume: (String, JsonReader) -> Unit) {
    val seen = mutableSetOf<String>()
    reader.beginObject()
    while (reader.hasNext()) {
        val table = reader.nextName()
        require(table in expected && seen.add(table)) { "备份数据表无效" }
        reader.beginArray()
        consume(table, reader)
        reader.endArray()
    }
    reader.endObject()
    require(seen == expected.toSet()) { "备份数据表不完整" }
}

internal data class StagedArchive(val dir: File, val settings: JSONObject, val inspection: ArchiveRepository.Inspection)

internal fun stageArchive(file: File, dir: File): StagedArchive {
    val hashes = mutableMapOf<String, String>()
    val budget = ArchiveStreams()
    ZipInputStream(file.inputStream().buffered()).use { zip ->
        while (true) {
            val name = (zip.nextEntry ?: break).name
            require(name == "manifest.json" || name == "data.json" ||
                (name.startsWith("covers/") && validPhotoName(name.removePrefix("covers/")))) { "备份包含无效路径" }
            val dest = File(dir, name)
            require(!dest.exists()) { "备份包含重复文件" }
            dest.parentFile?.mkdirs()
            hashes[name] = dest.outputStream().buffered().use { budget.transfer(name, zip, it) }
            zip.closeEntry()
        }
    }
    require(hashes.remove("manifest.json") != null && "data.json" in hashes) { "缺少备份清单或数据" }
    val manifest = JSONObject(File(dir, "manifest.json").readText())
    require(manifest.getInt("format") == 2) { "不支持的备份版本" }
    val checks = manifest.getJSONObject("checksums")
    require(checks.length() == hashes.size && hashes.all { (name, hash) -> checks.optString(name) == hash }) { "备份校验失败" }
    var prefs: JSONObject? = null
    var hasTables = false
    val counts = mutableMapOf<String, Int>()
    val data = File(dir, "data.json")
    JsonReader(data.bufferedReader()).use { reader ->
        reader.beginObject()
        while (reader.hasNext()) when (reader.nextName()) {
            "tables" -> {
                require(!hasTables)
                readArchiveTables(reader, archiveTables) { table, rows ->
                    var count = 0
                    File(dir, "$table.rows").bufferedWriter().use { out ->
                        while (rows.hasNext()) {
                            out.write(readArchiveRow(rows).toString())
                            out.newLine()
                            count++
                        }
                    }
                    counts[table] = count
                }
                hasTables = true
            }
            "settings" -> { require(prefs == null); prefs = readArchiveRow(reader) }
            else -> error("未知的备份内容")
        }
        reader.endObject()
        require(hasTables && reader.peek() == JsonToken.END_DOCUMENT)
    }
    data.delete()
    return StagedArchive(dir, requireNotNull(prefs), ArchiveRepository.Inspection(counts.getValue("recipes"), counts.getValue("cook_logs"), hashes.size - 1))
}
