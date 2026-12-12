package com.ezmenu.app

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.ezmenu.app.data.local.EzMenuDatabase
import com.ezmenu.app.data.local.entity.*
import com.ezmenu.app.data.repository.*
import com.ezmenu.app.domain.model.RecipeSnapshot
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipFile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class ArchiveAcceptanceTest {
    @Test fun emptyCategoriesAndLegacyRecipeCategoriesSurviveBackup(): Unit = runBlocking {
        val app = ApplicationProvider.getApplicationContext<EzMenuApplication>()
        val temp = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "category-backup-").toFile()
        val isolated = object : ContextWrapper(app) { override fun getFilesDir() = temp }
        val db = Room.inMemoryDatabaseBuilder(app, EzMenuDatabase::class.java).build()
        val settings = app.services.settingsRepository
        val before = settings.exportSettings()
        try {
            val categories = com.ezmenu.app.data.repository.RecipeCategories(db, settings)
            db.recipeDao().saveFullGraph(RecipeEntity(title = "旧食谱", category = "以前的分类", isDraft = true),
                emptyList(), emptyList(), emptyList(), emptyList())
            val name = "备份分类${System.nanoTime()}"
            assertEquals(name, categories.add("  $name  "))
            assertEquals(name, categories.add(name))
            assertEquals(1, categories.names.first().count { it == name })
            assertTrue("以前的分类" in categories.names.first())

            categories.rename("以前的分类", "改名后的分类")
            categories.recordView(name)
            val archive = ArchiveRepository(isolated, db, settings)
            val backup = archive.export(File(temp, "categories.ezmenu"))
            categories.delete(name)
            assertFalse(name in categories.names.first())
            categories.delete("改名后的分类")
            archive.restore(backup)
            assertEquals(1, categories.names.first().count { it == name })
            assertFalse("以前的分类" in categories.names.first())
            assertTrue("改名后的分类" in categories.names.first())
            assertEquals("改名后的分类", db.recipeDao().observeDrafts().first().single().recipe.category)
            assertEquals(name, categories.rankedNames.first().first { it == name || it == "改名后的分类" })
        } finally {
            settings.importSettings(before)
            db.close()
            temp.deleteRecursively()
        }
    }

    @Test fun largeArchiveAndPreviousCopyRoundTrip(): Unit = runBlocking {
        val app = ApplicationProvider.getApplicationContext<EzMenuApplication>()
        val temp = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "large-backup-").toFile()
        val isolated = object : ContextWrapper(app) { override fun getFilesDir() = File(temp, "files").also { it.mkdirs() } }
        val db = Room.inMemoryDatabaseBuilder(app, EzMenuDatabase::class.java).build()
        val settings = app.services.settingsRepository
        val before = settings.exportSettings()
        val repo = ArchiveRepository(isolated, db, settings)
        val args = InstrumentationRegistry.getArguments()
        val transfer = File(app.cacheDir, "cross-device.ezmenu")
        val photos = File(isolated.filesDir, "covers").also { it.mkdirs() }
        val count = 400
        try {
            val input = if (args.getString("archiveMode") == "receive") transfer else {
                val id = db.recipeDao().saveFullGraph(RecipeEntity(title = "跨设备归档", coverImageRef = "cover:shared.jpg"),
                    emptyList(), emptyList(), listOf(StepEntity(recipeId = 0, title = "慢炖", body = "记录当日火候".repeat(6000),
                        imageRef = "cover:history.jpg")), emptyList())
                File(photos, "shared.jpg").writeText("shared")
                File(photos, "history.jpg").writeText("snapshot only")
                File(photos, "discarded.jpg").writeText("discard")
                val snapshot = RecipeSnapshot(db.recipeDao().getById(id)!!, 4).encode()
                db.withTransaction {
                    repeat(count) { i ->
                        val name = "meal-$i.jpg"
                        File(photos, name).writeBytes(ByteArray(256) { (it + i).toByte() })
                        db.journalDao().insertEntry(CookLogEntity(recipeId = id, cookedAt = i.toLong(), servings = 4,
                            recipeTitle = "跨设备归档", coverRef = "cover:shared.jpg", snapshot = snapshot,
                            photosJson = JSONArray(listOf("cover:$name")).toString(), note = "第" + i + "餐"))
                    }
                    db.recipeDao().permanentlyDelete(id)
                }
                db.recipeDao().insertRecipe(RecipeEntity(title = "仅回收站引用", trashedAt = 2, coverImageRef = "cover:trash.jpg"))
                File(photos, "trash.jpg").writeText("trashed")
                settings.setDefaultServings(7)
                settings.setNickname("归档厨房")
                val file = repo.export(File(temp, "large.ezmenu"))
                ZipFile(file).use {
                    assertTrue(it.getEntry("data.json").size > 32L * 1024 * 1024)
                    assertNull(it.getEntry("covers/discarded.jpg"))
                    assertNotNull(it.getEntry("covers/history.jpg"))
                }
                if (args.getString("archiveMode") == "send") file.copyTo(transfer, overwrite = true)
                file
            }
            val inspection = repo.inspect(input)
            assertEquals(count, inspection.entries)
            assertEquals(count + 3, inspection.photos)
            db.openHelper.writableDatabase.execSQL("DELETE FROM cook_logs")
            db.openHelper.writableDatabase.execSQL("DELETE FROM recipes")
            db.recipeDao().insertRecipe(RecipeEntity(title = "恢复之前"))
            settings.setDefaultServings(3)
            settings.setNickname("原来的厨房")
            repo.restore(input)
            assertEquals(7, settings.defaultServings.first())
            assertEquals("归档厨房", settings.nickname.first())
            assertEquals(count, db.journalDao().personalCount().first())
            val last = db.journalDao().timeline(limit = 1).first().single()
            assertEquals("第399餐", last.note)
            assertEquals("慢炖", RecipeSnapshot.decode(last.snapshot!!).graph.steps.single().title)
            assertEquals("snapshot only", File(photos, "history.jpg").readText())
            assertEquals("trashed", File(photos, "trash.jpg").readText())
            assertArrayEquals(ByteArray(256) { (it + 399).toByte() }, File(photos, "meal-399.jpg").readBytes())
            assertFalse(File(photos, "discarded.jpg").exists())
            val previous = repo.exportPrevious(File(temp, "previous.ezmenu"))
            assertEquals(1, repo.inspect(previous).recipes)
            repo.restore(previous)
            assertEquals(3, settings.defaultServings.first())
            assertEquals("原来的厨房", settings.nickname.first())
            assertEquals("恢复之前", db.recipeDao().browse("%").first().single().recipe.title)
            assertEquals(0, db.journalDao().personalCount().first())
        } finally { settings.importSettings(before); db.close(); temp.deleteRecursively() }
    }

    @Test fun originalFormatAndSessionOnlyPhotoRemainRecoverable(): Unit = runBlocking {
        val app = ApplicationProvider.getApplicationContext<EzMenuApplication>()
        val temp = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "legacy-").toFile()
        val isolated = object : ContextWrapper(app) { override fun getFilesDir() = temp }
        val db = Room.inMemoryDatabaseBuilder(app, EzMenuDatabase::class.java).build()
        val settings = app.services.settingsRepository
        val before = settings.exportSettings()
        try {
            val repo = ArchiveRepository(isolated, db, settings)
            val tables = org.json.JSONObject()
            for (name in listOf("tags","app_meta","cook_logs","pantry_items","steps","recipes","ingredients","recipe_tags","ingredient_groups","editor_drafts"))
                tables.put(name, JSONArray())
            val bytes = org.json.JSONObject().put("settings",org.json.JSONObject().put("nickname","旧版厨房"))
                .put("tables", tables).toString().toByteArray()
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val manifest = org.json.JSONObject().put("format",2).put("checksums", org.json.JSONObject().put("data.json",digest))
            val old = File(temp, "legacy.ezmenu")
            java.util.zip.ZipOutputStream(old.outputStream()).use { zip ->
                zip.putNextEntry(java.util.zip.ZipEntry("manifest.json")); zip.write(manifest.toString().toByteArray()); zip.closeEntry()
                zip.putNextEntry(java.util.zip.ZipEntry("data.json")); zip.write(bytes); zip.closeEntry()
            }
            repo.restore(old)
            assertEquals("旧版厨房", settings.nickname.first())
            val covers = File(temp,"covers").also { it.mkdirs() }
            fun photo(name: String) = File(covers,name).apply { writeText(name); setLastModified(1) }
            val live = photo("cover_session.jpg")
            val discarded = photo("cover_unused.jpg")
            val draftPhoto = photo("cover_draft.jpg")
            val payload = org.json.JSONObject().put("cover","cover:" + draftPhoto.name).put("steps", JSONArray()).toString()
            db.journalDao().saveDraft(EditorDraftEntity("new", null, payload, "草稿", 1))
            val id = db.recipeDao().saveFullGraph(RecipeEntity(title="正在做",coverImageRef="cover:" + live.name),
                emptyList(),emptyList(),listOf(StepEntity(recipeId=0,title="切菜",body="切片")),emptyList())
            val sessions = CookingSessionRepository(db, CookingSessionRepository.clock(app))
            sessions.start(id,2)
            db.recipeDao().getById(id)!!.recipe.let { db.recipeDao().updateRecipe(it.copy(coverImageRef=null)) }
            assertEquals(1, repo.cleanUnusedPhotos())
            assertTrue(live.exists()); assertTrue(draftPhoto.exists()); assertFalse(discarded.exists())
            java.util.zip.ZipFile(repo.export(File(temp,"selected"))).use {
                assertNull(it.getEntry("covers/" + live.name))
                assertNotNull(it.getEntry("covers/" + draftPhoto.name))
            }
            repo.restore(old)
            ZipFile(repo.exportPrevious(File(temp, "recoverable-user-copy"))).use {
                assertNull(it.getEntry("covers/" + live.name))
                assertNotNull(it.getEntry("covers/" + draftPhoto.name))
            }
        } finally { settings.importSettings(before); db.close(); temp.deleteRecursively() }
    }

    @Test fun oversizedPhotoCannotReplaceAnExistingBackup(): Unit = runBlocking {
        val app = ApplicationProvider.getApplicationContext<EzMenuApplication>()
        val temp = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "limits-").toFile()
        val isolated = object : ContextWrapper(app) { override fun getFilesDir() = temp }
        val db = Room.inMemoryDatabaseBuilder(app, EzMenuDatabase::class.java).build()
        try {
            val photo = File(temp, "covers/large.jpg")
            photo.parentFile!!.mkdirs()
            RandomAccessFile(photo, "rw").use { it.setLength(32L * 1024 * 1024 + 1) }
            db.recipeDao().insertRecipe(RecipeEntity(title = "容量边界", coverImageRef = "cover:large.jpg"))
            val target = File(temp, "original").also { it.writeText("original") }
            val repo = ArchiveRepository(isolated, db, app.services.settingsRepository)
            val error = runCatching { repo.export(target) }.exceptionOrNull()
            assertTrue(error?.message.orEmpty().contains("32 MiB"))
            assertEquals("original", target.readText())
        } finally { db.close(); temp.deleteRecursively() }
    }
}
