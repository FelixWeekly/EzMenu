package com.ezmenu.app

import android.content.*
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.*
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ezmenu.app.data.local.*
import com.ezmenu.app.data.local.entity.*
import com.ezmenu.app.data.repository.*
import com.ezmenu.app.domain.TimerClock
import com.ezmenu.app.domain.model.RecipeSnapshot
import com.ezmenu.app.navigation.Routes
import com.ezmenu.app.ui.screens.editor.RecipeEditorViewModel
import com.ezmenu.app.util.RecipeExport
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class StudioDataRegressionTest {
    private lateinit var context: Context
    private lateinit var db: EzMenuDatabase
    private val models=mutableListOf<RecipeEditorViewModel>()
    private class Clock : TimerClock {
        var elapsed=1000L;var wall=1700000000000L;var boot=1
        override fun elapsedMillis()=elapsed;override fun wallMillis()=wall;override fun bootCount()=boot
    }
    @Before fun setup(){context=ApplicationProvider.getApplicationContext();db=Room.inMemoryDatabaseBuilder(context,EzMenuDatabase::class.java).build()}
    @After fun cleanup(){models.forEach{it.viewModelScope.cancel()};db.close()}
    private suspend fun recipe(origin: String="USER"): Long = db.recipeDao().saveFullGraph(RecipeEntity(title="手记回归炖菜",baseServings=4,coverImageRef="drawable:recipe_beef_stew",cookTimeMinutes=90,origin=origin,sourceKey=if(origin=="BUILTIN")"builtin-test" else null),
        listOf(IngredientGroupEntity(recipeId=0,name="主料")),listOf(listOf(IngredientEntity(groupId=0,recipeId=0,name="牛肉",baseAmount=600.0,unitLabel="g"))),
        listOf(StepEntity(recipeId=0,title="煎香",body="煎至表面上色",timerSeconds=30),StepEntity(recipeId=0,title="炖煮",body="炖至软烂",timerSeconds=60)),emptyList())

    @Test fun historicalRecipeSurvivesEditsAndPermanentDeletion(): Unit=runBlocking {
        val id=recipe();val repo=CookingSessionRepository(db,Clock());val session=repo.start(id,2)
        val logId=repo.complete(session.id)
        val graph=db.recipeDao().getById(id)!!;db.recipeDao().updateRecipe(graph.recipe.copy(title="已经改过",baseServings=9))
        db.recipeDao().trash(id,1);db.recipeDao().permanentlyDelete(id)
        val log=db.journalDao().entry(logId)!!;val historical=RecipeSnapshot.decode(log.snapshot!!)
        assertEquals("手记回归炖菜",historical.graph.recipe.title);assertEquals(4,historical.graph.recipe.baseServings)
        assertEquals(2,historical.servings);assertEquals(600.0,historical.graph.ingredients.single().baseAmount!!,0.0)
        assertNull(log.recipeId);assertEquals("煎香",historical.graph.orderedSteps.first().title)
    }
    @Test fun completionIsIdempotentEvenUnderConcurrentRetries(): Unit=runBlocking {
        val id=recipe();val repo=CookingSessionRepository(db,Clock());val session=repo.start(id,3)
        val ids=coroutineScope{(1..15).map{async(Dispatchers.Default){repo.complete(session.id)}}.awaitAll()}
        assertEquals(1,ids.distinct().size);assertEquals(1,db.journalDao().personalCount().first())
        assertEquals(1,db.recipeDao().getById(id)!!.recipe.cookCount)
    }

    @Test fun removeDraftDistinguishesSavedDraftFromUnsavedEdits(): Unit = runBlocking {
        val journal = db.journalDao()
        val recipes = db.recipeDao()
        val published = recipe()
        val draft = recipes.insertRecipe(RecipeEntity(title = "暂存草稿", isDraft = true))
        val automatic = EditorDraftEntity("new", null, "{}", "新草稿", 1L)
        journal.saveDraft(automatic)
        journal.saveDraft(automatic.copy(key = "recipe:$published", recipeId = published))
        journal.saveDraft(automatic.copy(key = "recipe:$draft", recipeId = draft))
        val listings = journal.draftListings(40).first()
        assertEquals(3, listings.size)
        listings.forEach { recipes.removeDraft(it) }
        assertTrue(journal.draftListings(40).first().isEmpty())
        assertNull(journal.draft("new"))
        assertNull(journal.draft("recipe:$published"))
        assertNull(recipes.getById(published)!!.recipe.trashedAt)
        assertNotNull(recipes.getById(draft)!!.recipe.trashedAt)
        recipes.trash(draft, null)
        assertEquals("新草稿", journal.draftListings(40).first().single().title)
        recipes.permanentlyDelete(draft)
        assertNull(journal.draft("recipe:$draft"))
        assertTrue(journal.draftListings(40).first().isEmpty())
    }

    @Test fun deletingJournalEntryUpdatesCountsAndLatestWithoutRemovingRecipe(): Unit = runBlocking {
        val id = recipe()
        val sessions = CookingSessionRepository(db, Clock())
        val journal = JournalRepository(db.journalDao())
        val first = sessions.complete(sessions.start(id, 2).id)
        val lastSession = sessions.start(id, 3)
        val last = sessions.complete(lastSession.id)
        journal.saveReflection(last, "第二餐", "加盐", emptyList())
        assertEquals(last, journal.latest(id).first()!!.id)
        journal.delete(last)
        assertNull(db.journalDao().session(lastSession.id))
        assertTrue(db.journalDao().timers(lastSession.id).isEmpty())
        assertTrue(runCatching { journal.delete(last) }.isFailure)
        assertEquals(1, db.recipeDao().getById(id)!!.recipe.cookCount)
        assertEquals(1, db.journalDao().personalCount().first())
        assertEquals(first, journal.latest(id).first()!!.id)
        assertTrue(journal.search("第二餐", null, null, 10).first().isEmpty())
        val active = sessions.start(id, 4)
        db.recipeDao().permanentlyDelete(id)
        val detached = sessions.complete(active.id)
        assertNull(db.journalDao().entry(detached)!!.recipeId)
        journal.delete(first)
        journal.delete(detached)
        assertTrue(journal.timeline().first().isEmpty())
    }

    @Test fun journalSearchIncludesHistoryAndSearchesBeforePaging(): Unit = runBlocking {
        val id = recipe()
        val repository = JournalRepository(db.journalDao())
        val oldTitle = "去年冬天的炖菜"
        val entry = db.journalDao().insertEntry(CookLogEntity(recipeId = id, cookedAt = 1, recipeTitle = oldTitle,
            note = "盐减 10%", nextTime = "小火_慢炖"))
        repeat(65) { db.journalDao().insertEntry(CookLogEntity(recipeId = id, cookedAt = 10L + it, recipeTitle = "新的名字")) }
        val legacy = db.journalDao().insertEntry(CookLogEntity(recipeId = null, cookedAt = 0, source = "LEGACY"))
        for (query in listOf(oldTitle, "10%", "_慢炖")) {
            assertEquals(listOf(entry), repository.search(query, null, null, 1).first().map { it.id })
        }
        assertEquals(66, repository.dishes("手记回归", 2).first().single().meals)
        assertEquals(legacy, repository.search("旧版料理记录", null, "", 2).first().single().id)
        assertTrue(repository.hasPublishedRecipe(id).first())
        db.recipeDao().trash(id, 20)
        assertFalse(repository.hasPublishedRecipe(id).first())
        assertEquals(66, repository.search("", id, null, 80).first().size)
        db.recipeDao().permanentlyDelete(id)
        val detached = repository.dishes(oldTitle, 1).first().single()
        assertNull(detached.recipeId)
        assertEquals(entry, repository.search("", null, detached.title, 2).first().single().id)
        assertTrue(runCatching { repository.saveReflection(-1L, "不存在", "", emptyList()) }.isFailure)
    }
    @Test fun independentStepTimersPersistAcrossNavigationAndProcessRecreation(): Unit=runBlocking {
        val clock=Clock();val repo=CookingSessionRepository(db,clock);val session=repo.start(recipe(),2)
        repo.changeTimer(session.id,0,"toggle");clock.elapsed+=5000
        repo.step(session.id,1);repo.changeTimer(session.id,1,"toggle");clock.elapsed+=10000
        val recreated=CookingSessionRepository(db,clock);val restored=recreated.recoverCurrent()!!
        assertEquals(1,restored.stepIndex);val timers=db.journalDao().timers(session.id)
        assertEquals(15000,recreated.remaining(timers.first{it.stepIndex==0}));assertEquals(50000,recreated.remaining(timers.first{it.stepIndex==1}))
        clock.boot++;val interrupted=recreated.recoverCurrent()!!;assertEquals("INTERRUPTED",interrupted.status)
        assertTrue(db.journalDao().timers(session.id).all{it.state=="PAUSED"&&it.deadlineElapsed==null})
    }
    @Test fun onlyOneSessionCanBeActiveAndBuiltinsCollectOnlyOnce(): Unit=runBlocking {
        val original=recipe("BUILTIN");val copy=db.recipeDao().collectBuiltin(original)
        assertNotEquals(original,copy);assertEquals(copy,db.recipeDao().collectBuiltin(original))
        assertEquals("USER",db.recipeDao().getById(copy)!!.recipe.origin)
        val repo=CookingSessionRepository(db,Clock());val session=repo.start(copy,2)
        assertEquals(session.id,repo.start(copy,4).id)
        try{repo.start(recipe(),2);fail("must reject concurrent dishes")}catch(expected:ExistingCookingSession){assertEquals(session.id,expected.session.id)}
    }
    @Test fun collectedIngredientsAndTimersSurviveRepeatedStarts(): Unit = runBlocking {
        val original = recipe("BUILTIN")
        val originalItem = db.recipeDao().getById(original)!!.ingredients.single().id
        val clock = Clock()
        val sessions = CookingSessionRepository(db, clock)
        val session = sessions.start(original, 5, 1, setOf(originalItem), startTimer = true)
        val copiedItem = RecipeSnapshot.decode(session.snapshot).graph.ingredients.single().id
        assertNotEquals(originalItem, copiedItem)
        assertEquals(setOf(copiedItem), session.preparedIds())
        val before = db.journalDao().timers(session.id).single { it.stepIndex == 1 }
        val resumed = CookingSessionRepository(db, clock).start(original, 2, 0, startTimer = true)
        assertEquals(session.id, resumed.id)
        assertEquals(5, resumed.servings)
        assertEquals(1, resumed.stepIndex)
        assertEquals(setOf(copiedItem), resumed.preparedIds())
        assertEquals(before, db.journalDao().timers(session.id).single { it.stepIndex == 1 })
        assertEquals("RUNNING", before.state)
        sessions.toggleIngredient(session.id, copiedItem)
        assertTrue(sessions.recoverCurrent()!!.preparedIds().isEmpty())
        clock.boot++
        assertEquals("INTERRUPTED", sessions.recoverCurrent()!!.status)
        sessions.confirmResume(session.id)
        sessions.abandon(session.id)
        assertNull(sessions.recoverCurrent())
        assertEquals(0, db.journalDao().personalCount().first())
    }

    @Test fun freshCatalogNeverInventsPersonalActivity(): Unit=runBlocking {
        DatabaseSeeder.seed(context,db);DatabaseSeeder.seed(context,db)
        assertEquals(16,db.recipeDao().browse("%",2,limit=100).first().size)
        assertEquals(0,db.journalDao().personalCount().first());assertEquals(0,db.recipeDao().observePantryCount().first())
        assertEquals(0,db.recipeDao().observePublishedCount().first())
    }
    @Test fun editorAutosaveIsSeparateFromPublishedRecipeAndRestores(): Unit=runBlocking {
        val id=recipe();val repo=RecipeRepository(db.recipeDao(),db.journalDao());val settings=(context as EzMenuApplication).services.settingsRepository
        fun editor()=RecipeEditorViewModel(repo,SavedStateHandle(mapOf(Routes.ARG_RECIPE_ID to id)),settings).also{models+=it}
        val first=editor();withTimeout(10000){first.uiState.first{!it.loading}};first.onTitleChange("草稿中的新标题");first.flushDraft()
        assertEquals("手记回归炖菜",db.recipeDao().getById(id)!!.recipe.title)
        first.viewModelScope.cancel();val second=editor();withTimeout(10000){second.uiState.first{it.title=="草稿中的新标题"}}
        second.discardDraft();assertNull(db.journalDao().draft("recipe:"+id));assertEquals("手记回归炖菜",db.recipeDao().getById(id)!!.recipe.title)
    }
    @Test fun editorOnlyKeepsChangesAndPublishesWithItsDraftRemoval(): Unit = runBlocking {
        val id = recipe()
        val settings = (context as EzMenuApplication).services.settingsRepository
        val repo = RecipeRepository(db.recipeDao(), db.journalDao())
        val new = RecipeEditorViewModel(repo, SavedStateHandle(), settings).also { models += it }
        val editing = RecipeEditorViewModel(repo, SavedStateHandle(mapOf(Routes.ARG_RECIPE_ID to id)), settings).also { models += it }
        withTimeout(10000) { new.uiState.first { !it.loading }; editing.uiState.first { !it.loading } }
        assertTrue(new.flushDraft())
        assertTrue(editing.flushDraft())
        assertTrue(db.journalDao().drafts().first().isEmpty())
        assertTrue(db.journalDao().draftListings(40).first().isEmpty())
        val title = editing.uiState.value.title
        editing.onTitleChange("改了一次")
        assertTrue(editing.flushDraft())
        assertEquals("改了一次", db.journalDao().draftListings(1).first().single().title)
        val storedRecipe = db.recipeDao().getById(id)!!.recipe
        db.recipeDao().updateRecipe(storedRecipe.copy(isDraft = true))
        assertEquals(listOf("改了一次"), db.journalDao().draftListings(40).first().map { it.title })
        db.recipeDao().updateRecipe(storedRecipe)
        editing.onTitleChange(title)
        assertTrue(editing.flushDraft())
        assertNull(db.journalDao().draft("recipe:$id"))

        editing.onTitleChange("最终版本")
        assertTrue(editing.flushDraft())
        val sql = db.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER fail_draft_delete BEFORE DELETE ON editor_drafts BEGIN SELECT RAISE(ABORT, 'simulated storage failure'); END")
        editing.onPublish()
        withTimeout(10000) { editing.uiState.first { it.toast == "保存失败，请重试" } }
        assertEquals(title, db.recipeDao().getById(id)!!.recipe.title)
        assertNotNull(db.journalDao().draft("recipe:$id"))
        sql.execSQL("DROP TRIGGER fail_draft_delete")
        editing.onPublish()
        withTimeout(10000) { editing.uiState.first { it.savedAndExit } }
        assertEquals("最终版本", db.recipeDao().getById(id)!!.recipe.title)
        assertNull(db.journalDao().draft("recipe:$id"))
    }
    @Test fun backupRoundTripAndCorruptionPreserveCurrentData(): Unit=runBlocking {
        val temp=File(context.cacheDir,"archive-test-"+UUID.randomUUID()).also{it.mkdirs()}
        val wrapped=object:ContextWrapper(context){override fun getFilesDir()=File(temp,"files").also{it.mkdirs()}}
        val settings=(context as EzMenuApplication).services.settingsRepository;val original=settings.exportSettings()
        try{
            val id=recipe();val sessions=CookingSessionRepository(db,Clock());sessions.complete(sessions.start(id,2).id)
            val photo=File(wrapped.filesDir,"covers/probe.jpg");photo.parentFile!!.mkdirs();photo.writeBytes(byteArrayOf(1,2,3))
            db.recipeDao().getById(id)!!.recipe.let { db.recipeDao().updateRecipe(it.copy(coverImageRef = "cover:probe.jpg")) }
            val repo=ArchiveRepository(wrapped,db,settings);val file=repo.export(File(temp,"archive.ezmenu"));assertEquals(1,repo.inspect(file).entries)
            val graph=db.recipeDao().getById(id)!!;db.recipeDao().updateRecipe(graph.recipe.copy(title="临时改名"));repo.restore(file)
            assertEquals("手记回归炖菜",db.recipeDao().getById(id)!!.recipe.title)
            val invalid=File(temp,"invalid.ezmenu");invalid.writeText("corrupted")
            try{repo.restore(invalid);fail("must reject corrupt archive")}catch(expected:Exception){assertEquals(1,db.journalDao().personalCount().first())}
            assertArrayEquals(byteArrayOf(1,2,3),photo.readBytes())
        }finally{settings.importSettings(original);temp.deleteRecursively()}
    }
    @Test fun pantryEditsAndBackupPreserveNamesAndStaplePreference(): Unit = runBlocking {
        val temp = File(context.cacheDir, "pantry-" + UUID.randomUUID()).also { it.mkdirs() }
        val isolated = object : ContextWrapper(context) { override fun getFilesDir() = File(temp, "files").also { it.mkdirs() } }
        val settings = (context as EzMenuApplication).services.settingsRepository
        val before = settings.exportSettings()
        try {
            settings.importSettings(JSONObject().put("leftovers", JSONArray(listOf("西红柿")).toString()))
            assertFalse(settings.pantrySelection.first().includeStaples)
            coroutineScope {
                launch { settings.addLeftovers(listOf("鸡蛋")) }
                launch { settings.addLeftovers(listOf("番茄", "豆腐")) }
                launch { settings.removeLeftover("西红柿") }
            }
            val names = settings.pantrySelection.first().names
            assertTrue("鸡蛋" in names && "豆腐" in names && "西红柿" !in names)
            settings.setIncludeStaples(true)
            settings.renameLeftover(names.first(), "  测试冬瓜  ")
            assertEquals("测试冬瓜", settings.pantrySelection.first().names.first())
            assertTrue(runCatching { settings.renameLeftover("测试冬瓜", "番茄、盐") }.isFailure)
            val expected = settings.pantrySelection.first()
            val archive = ArchiveRepository(isolated, db, settings)
            val file = archive.export(File(temp, "pantry.ezmenu"))
            settings.setLeftovers(emptyList())
            settings.setIncludeStaples(false)
            archive.restore(file)
            assertEquals(expected, SettingsRepository(context).pantrySelection.first())
        } finally {
            settings.importSettings(before)
            temp.deleteRecursively()
        }
    }

    @Test fun versionOneMigrationPreservesEveryOldRecord(): Unit=runBlocking {
        val name="migration-"+UUID.randomUUID()+".db"
        val old=context.openOrCreateDatabase(name,0,null)
        val testContext=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context
        val schema=JSONObject(testContext.assets.open("v1-schema.json").bufferedReader().readText()).getJSONObject("database")
        val entities=schema.getJSONArray("entities")
        for(i in 0 until entities.length()){val entity=entities.getJSONObject(i);old.execSQL(entity.getString("createSql").replace("$"+"{TABLE_NAME}",entity.getString("tableName")));val indices=(entity.optJSONArray("indices")?:JSONArray());for(j in 0 until indices.length())old.execSQL(indices.getJSONObject(j).getString("createSql").replace("$"+"{TABLE_NAME}",entity.getString("tableName")))}
        val recipe=entities.getJSONObject(0).getJSONArray("fields");val values=ContentValues()
        for(i in 0 until recipe.length()){val f=recipe.getJSONObject(i);val key=f.getString("columnName");if(!f.optBoolean("notNull"))values.putNull(key)else if(f.getString("affinity")=="TEXT")values.put(key,if(key=="title")"迁移旧菜谱" else "")else values.put(key,if(key=="id")11 else if(key=="isFavorite")1 else if(key=="baseServings")4 else 0)}
        old.insertOrThrow("recipes",null,values);old.execSQL("INSERT INTO cook_logs(id,recipeId,cookedAt,servings) VALUES(1,11,1700000000000,4)");old.version=1;old.close()
        val migrated=Room.databaseBuilder(context,EzMenuDatabase::class.java,name).addMigrations(MIGRATION_1_2).build()
        try{val r=migrated.recipeDao().getById(11)!!.recipe;assertEquals("LEGACY",r.origin);assertTrue(r.isFavorite);assertEquals(4,r.baseServings)
            val log=migrated.journalDao().entry(1)!!;assertEquals("LEGACY",log.source);assertNull(log.snapshot);assertEquals("迁移旧菜谱",log.recipeTitle)
        }finally{migrated.close();context.deleteDatabase(name)}
    }
    @Test fun failedPhotoRestoreRollsBackTheCurrentCookingSession(): Unit=runBlocking {
        val temp=File(context.cacheDir,"restore-io-"+UUID.randomUUID()).also{it.mkdirs()}
        val wrapped=object:ContextWrapper(context){override fun getFilesDir()=File(temp,"files").also{it.mkdirs()}}
        val settings=(context as EzMenuApplication).services.settingsRepository;val original=settings.exportSettings()
        try{
            val id=recipe();val sessions=CookingSessionRepository(db,Clock());val active=sessions.start(id,2)
            val photo=File(wrapped.filesDir,"covers/probe.jpg");photo.parentFile!!.mkdirs();photo.writeBytes(byteArrayOf(1,2,3))
            db.recipeDao().getById(id)!!.recipe.let { db.recipeDao().updateRecipe(it.copy(coverImageRef = "cover:probe.jpg")) }
            val repo=ArchiveRepository(wrapped,db,settings);val archive=repo.export(File(temp,"restore.ezmenu"))
            db.recipeDao().getById(id)!!.recipe.let { db.recipeDao().updateRecipe(it.copy(title = "待保留的原菜", coverImageRef = null)) }
            check(photo.delete());check(photo.mkdir())
            try{repo.restore(archive);fail("write failure should roll back")}catch(expected:Exception){
                assertEquals(active.id,db.journalDao().active()!!.id)
                assertEquals("待保留的原菜",db.recipeDao().getById(id)!!.recipe.title)
            }
        }finally{settings.importSettings(original);temp.deleteRecursively()}
    }
    @Test fun interruptedRestoreRollsBackOnNextStartup(): Unit=runBlocking {
        val temp=File(context.cacheDir,"recover-test-"+UUID.randomUUID()).also{it.mkdirs()}
        val wrapped=object:ContextWrapper(context){override fun getFilesDir()=File(temp,"files").also{it.mkdirs()}}
        val settings=(context as EzMenuApplication).services.settingsRepository;val original=settings.exportSettings()
        try{val id=recipe();val repo=ArchiveRepository(wrapped,db,settings)
            repo.export(File(wrapped.filesDir,"restore-rollback.ezmenu"));File(wrapped.filesDir,"restore.pending").writeText("rollback")
            val graph=db.recipeDao().getById(id)!!;db.recipeDao().updateRecipe(graph.recipe.copy(title="恢复中断的半成品"))
            repo.recoverIfNeeded();assertEquals("手记回归炖菜",db.recipeDao().getById(id)!!.recipe.title);assertFalse(File(wrapped.filesDir,"restore.pending").exists())
        }finally{settings.importSettings(original);temp.deleteRecursively()}
    }
    @Test fun scaledListingsAvoidLoadingRecipeGraphs(): Unit=runBlocking {
        val start=android.os.SystemClock.elapsedRealtime()
        db.withTransaction{
            repeat(1000){db.recipeDao().insertRecipe(RecipeEntity(title="规模食谱"+it,origin="USER",updatedAt=it.toLong()))}
            repeat(5000){db.journalDao().insertEntry(CookLogEntity(recipeId=null,cookedAt=it.toLong(),recipeTitle="规模手记"+it))}
        }
        val samples=mutableListOf<Long>()
        repeat(10){val begin=android.os.SystemClock.elapsedRealtime();assertEquals(40,db.recipeDao().browse("%",limit=40).first().size);assertEquals(60,db.journalDao().timeline().first().size);samples+=android.os.SystemClock.elapsedRealtime()-begin}
        val graphSamples=mutableListOf<Long>()
        repeat(10){val begin=android.os.SystemClock.elapsedRealtime();db.recipeDao().observePublished().first();graphSamples+=android.os.SystemClock.elapsedRealtime()-begin}
        File(context.cacheDir,"studio-performance.json").writeText(JSONObject().put("recipes",1000).put("entries",5000).put("fixtureMs",android.os.SystemClock.elapsedRealtime()-start).put("querySamplesMs",JSONArray(samples)).put("originalGraphQuerySamplesMs",JSONArray(graphSamples)).put("device",android.os.Build.MODEL).put("sdk",android.os.Build.VERSION.SDK_INT).toString())
    }
    @Test fun missingPhotoTargetAndLargeOriginalServingsSurviveEditing(): Unit = runBlocking {
        val id = recipe()
        val dao = db.recipeDao()
        dao.updateRecipe(dao.getById(id)!!.recipe.copy(baseServings = 18))
        val editor = RecipeEditorViewModel(RecipeRepository(dao, db.journalDao()),
            SavedStateHandle(mapOf(Routes.ARG_RECIPE_ID to id)), SettingsRepository(context)).also { models += it }
        val original = editor.uiState.first { !it.loading }
        assertEquals(18, original.servings)
        editor.onServingsDelta(2)
        assertEquals(20, editor.uiState.value.servings)
        val missing = original.steps.last().uid
        editor.onRemoveStep(missing)
        editor.applyPickedPhoto(missing, "cover:unassigned.jpg")
        assertEquals(original.coverRef, editor.uiState.value.coverRef)
        assertTrue(editor.uiState.value.toast.orEmpty().contains("已不存在"))
        editor.onPublish()
        withTimeout(10000) { editor.uiState.first { it.savedAndExit } }
        assertEquals(20, dao.getById(id)!!.recipe.baseServings)
    }

    @Test fun measureDeepPagesAndReturnWindow(): Unit = runBlocking {
        db.withTransaction {
            repeat(1000) { index ->
                db.recipeDao().insertRecipe(RecipeEntity(title = "目录" + index, updatedAt = index.toLong()))
                db.recipeDao().insertRecipe(RecipeEntity(title = "回收站" + index, updatedAt = index.toLong(), trashedAt = 1))
            }
        }
        val samples = JSONArray()
        fun allocated() = android.os.Debug.getRuntimeStat("art.gc.bytes-allocated").toLong()
        for ((scope, mode) in listOf(1 to "all", 3 to "trash")) {
            val sizes = kotlinx.coroutines.channels.Channel<Int>(kotlinx.coroutines.channels.Channel.RENDEZVOUS)
            val results = kotlinx.coroutines.channels.Channel<List<com.ezmenu.app.data.local.relation.RecipeListing>>()
            val job = launch {
                db.browsePages(kotlinx.coroutines.flow.flow { for (n in sizes) emit(n) }, scope = scope, mode = mode)
                    .collect { results.send(it) }
            }
            var expected = emptyList<Long>()
            for (page in 1..20) {
                val limit = page * 40
                var mem = allocated()
                var start = System.nanoTime()
                val old = db.recipeDao().browse("%", scope, mode, limit = limit + 1).first()
                val oldMs = (System.nanoTime() - start) / 1000000
                val oldBytes = allocated() - mem
                start = System.nanoTime()
                mem = allocated()
                sizes.send(limit)
                val current = results.receive()
                val newMs = (System.nanoTime() - start) / 1000000
                val newBytes = allocated() - mem
                expected = old.map { it.recipe.id }
                assertEquals(expected, current.map { it.recipe.id })
                samples.put(JSONObject().put("mode", mode).put("page", page).put("windowRows", old.size)
                    .put("incrementRows", if (page == 1) 41 else 40).put("oldMs", oldMs).put("newMs", newMs)
                    .put("oldAllocatedBytes", oldBytes).put("newAllocatedBytes", newBytes))
            }
            job.cancelAndJoin()
            val mem = allocated()
            val start = System.nanoTime()
            val returned = db.browsePages(kotlinx.coroutines.flow.flowOf(800), scope = scope, mode = mode).first()
            val ms = (System.nanoTime() - start) / 1000000
            val bytes = allocated() - mem
            assertEquals(expected, returned.map { it.recipe.id })
            samples.put(JSONObject().put("mode", mode).put("returnMs", ms).put("returnAllocatedBytes", bytes).put("returnRows", returned.size))
            if (scope == 3) {
                val trashStart = System.nanoTime()
                val trashMemory = allocated()
                val original = db.recipeDao().browse("%", scope, mode, limit = 10000).first()
                samples.put(JSONObject().put("legacyTrashRows", original.size).put("legacyTrashMs", (System.nanoTime() - trashStart) / 1000000)
                    .put("legacyTrashAllocatedBytes", allocated() - trashMemory))
            }
        }
        File(context.cacheDir, "deep-pages.json").writeText(samples.toString())
    }

    @Test fun exportsProduceReadableFilesWithChineseAndImages(): Unit=runBlocking {
        val id = recipe()
        val original = db.recipeDao().getById(id)!!
        val photo = android.graphics.BitmapFactory.decodeResource(context.resources, R.drawable.editorial_beef)
        val portrait = android.graphics.Bitmap.createBitmap(photo, photo.width / 4, 0, photo.width / 3, photo.height)
        val dir = File(context.filesDir, "covers").also { it.mkdirs() }
        val source = File.createTempFile("portrait-", ".jpg", dir)
        source.outputStream().use { portrait.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        portrait.recycle()
        photo.recycle()
        val ref = "cover:" + source.name
        val extra = List(35) { n -> StepEntity(recipeId = id, sortOrder = n + 2, title = "长内容步骤" + n,
            body = "这是验证中文长内容自然分页的做法说明。".repeat(8), imageRef = when (n) {
                0 -> ref; 1 -> "drawable:recipe_salmon_hero"; 2 -> "drawable:step_salmon_marinate"; else -> null
            }) }
        val graph = original.copy(recipe = original.recipe.copy(baseServings = 2, coverImageRef = ref), steps = original.steps + extra)
        val snapshot = RecipeSnapshot(graph, 4)
        val exporter = RecipeExport(context)
        val log = CookLogEntity(recipeId = id, cookedAt = 1, note = "当餐心得", photosJson = JSONArray(listOf(ref)).toString())
        val png=exporter.image(snapshot, log);val pdf=exporter.pdf(snapshot, log);val md=exporter.markdown(snapshot, log)
        assertTrue(png.length()>1000);assertTrue(pdf.readBytes().take(4).toByteArray().contentEquals("%PDF".toByteArray()))
        java.util.zip.ZipFile(md).use{zip->val text=zip.getInputStream(zip.getEntry("recipe.md")).bufferedReader().readText();assertTrue(text.contains("1200g"));assertTrue(text.contains("4 人份"));assertTrue(text.substringAfter("长内容步骤0").substringBefore("长内容步骤1").contains("![料理图片]")); assertTrue(text.substringAfter("当餐心得").substringBefore("## 食材").contains("![料理图片]"))}
        md.copyTo(File(context.cacheDir, "studio-export.zip"), overwrite = true)
        source.delete()
        png.copyTo(File(context.cacheDir,"studio-export.png"),overwrite=true);pdf.copyTo(File(context.cacheDir,"studio-export.pdf"),overwrite=true)
    }
}
