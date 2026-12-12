package com.ezmenu.app.data.repository

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.room.withTransaction
import com.ezmenu.app.data.local.EzMenuDatabase
import com.ezmenu.app.data.local.entity.*
import com.ezmenu.app.domain.TimerClock
import com.ezmenu.app.domain.TimerMath
import com.ezmenu.app.domain.model.RecipeSnapshot
import com.ezmenu.app.util.CookingAlarms
import com.ezmenu.app.data.local.relation.RecipeWithDetails
import org.json.JSONArray
import java.util.UUID

class ExistingCookingSession(val session: CookingSession) : IllegalStateException("已有进行中的烹饪，请先继续或结束它")

class CookingSessionRepository(
    private val db: EzMenuDatabase,
    private val clock: TimerClock,
    private val alarms: CookingAlarms? = null,
) {
    val dao = db.journalDao()
    fun active() = dao.observeActive()
    fun observe(id: String) = dao.observeSession(id)
    fun timers(id: String) = dao.observeTimers(id)
    fun remaining(timer: CookingTimer): Long = TimerMath.remaining(timer.remainingMillis,
        timer.deadlineElapsed,clock.elapsedMillis(),timer.state=="RUNNING" && timer.bootCount==clock.bootCount())

    suspend fun start(
        recipeId: Long,
        servings: Int,
        startStep: Int = 0,
        checkedIds: Set<Long> = emptySet(),
        startTimer: Boolean = false,
    ): CookingSession {
        var alarm: CookingTimer? = null
        val result = db.withTransaction {
            val active = dao.active()
            if (active?.recipeId == recipeId) return@withTransaction recover(active)
            val recipes = db.recipeDao()
            val source = requireNotNull(recipes.getById(recipeId)) { "菜谱不存在" }
            val targetId = if (source.recipe.origin == "BUILTIN") recipes.collectBuiltin(recipeId) else recipeId
            active?.let { existing ->
                if (existing.recipeId != targetId) throw ExistingCookingSession(existing)
                return@withTransaction recover(existing)
            }
            val graph = if (recipeId == targetId) source else requireNotNull(recipes.getById(targetId))
            require(graph.recipe.trashedAt == null) { "菜谱已在回收站" }
            require(graph.steps.isNotEmpty()) { "没有可引导的步骤" }
            val prepared = if (targetId == recipeId) {
                graph.ingredients.map { it.id }.filter { it in checkedIds }
            } else {
                copiedIngredientIds(source, graph, checkedIds)
            }
            val snapshot = RecipeSnapshot(graph, servings.coerceIn(1, 10))
            val steps = graph.orderedSteps
            val selectedIndex = if (startTimer && source !== graph) {
                val original = source.orderedSteps[startStep]
                fun matches(step: StepEntity) = step.title == original.title && step.body == original.body && step.timerSeconds == original.timerSeconds
                val occurrence = source.orderedSteps.take(startStep).count(::matches)
                steps.indices.filter { matches(steps[it]) }.getOrNull(occurrence)
                    ?: error("个人副本的步骤已修改，请从副本开始计时")
            } else startStep.coerceIn(0, steps.lastIndex)
            val session = CookingSession(
                UUID.randomUUID().toString(), targetId, snapshot.encode(), snapshot.servings,
                selectedIndex, checkedJson = JSONArray(prepared).toString(),
                startedAt = clock.wallMillis(), bootCount = clock.bootCount(),
            )
            dao.saveSession(session)
            steps.forEachIndexed { index, step ->
                val seconds = step.timerSeconds ?: return@forEachIndexed
                if (seconds > 0) {
                    val timer = CookingTimer(session.id, index, seconds, seconds * 1000L, bootCount = session.bootCount)
                    val initial = if (startTimer && index == selectedIndex) {
                        timer.copy(state = "RUNNING", deadlineElapsed = clock.elapsedMillis() + timer.remainingMillis)
                            .also { alarm = it }
                    } else timer
                    dao.saveTimer(initial)
                }
            }
            session
        }
        alarm?.let { alarms?.schedule(it) }
        return result
    }

    private fun copiedIngredientIds(source: RecipeWithDetails, copy: RecipeWithDetails, checked: Set<Long>): List<Long> {
        // Copies have new database IDs. Match within a named group, preserving duplicate occurrences.
        fun ingredientsByName(graph: RecipeWithDetails) = graph.orderedGroups.flatMap { (group, items) ->
            items.map { (group.name to it.name) to it.id }
        }.groupBy({ it.first }, { it.second })
        val copied = ingredientsByName(copy)
        return ingredientsByName(source).flatMap { (key, ids) ->
            ids.zip(copied[key].orEmpty()).mapNotNull { (old, new) -> new.takeIf { old in checked } }
        }
    }
    suspend fun recoverCurrent(): CookingSession? = dao.active()?.let { recover(it) }
    private suspend fun recover(s: CookingSession): CookingSession {
        if (s.bootCount==clock.bootCount()) return s
        val recovered = s.copy(status="INTERRUPTED",bootCount=clock.bootCount())
        dao.saveSession(recovered)
        dao.timers(s.id).forEach { dao.saveTimer(it.copy(state="PAUSED",deadlineElapsed=null,bootCount=clock.bootCount())) }
        return recovered
    }
    suspend fun openReminder(id: String, index: Int): Boolean = db.withTransaction {
        val session = dao.active() ?: return@withTransaction false
        if (session.id != id || index !in RecipeSnapshot.decode(session.snapshot).graph.steps.indices) return@withTransaction false
        dao.saveSession(session.copy(stepIndex = index))
        true
    }

    suspend fun confirmResume(id: String) { dao.setStatus(id,"ACTIVE") }
    suspend fun step(id: String, index: Int) {
        val s = requireNotNull(dao.session(id)); val count=RecipeSnapshot.decode(s.snapshot).graph.steps.size
        dao.setStep(id,index.coerceIn(0,(count-1).coerceAtLeast(0)))
    }
    suspend fun toggleIngredient(id: String, ingredientId: Long) = db.withTransaction {
        val session = dao.session(id) ?: return@withTransaction
        if (session.status != "ACTIVE") return@withTransaction
        val checked = session.preparedIds().toMutableSet()
        if (!checked.add(ingredientId)) checked.remove(ingredientId)
        dao.setChecked(id, JSONArray(checked.toList()).toString())
    }
    suspend fun changeTimer(id: String, index: Int, action: String) {
        val updated = db.withTransaction {
            val session = requireNotNull(dao.session(id))
            require(session.status=="ACTIVE") { "请先恢复烹饪" }
            val old=dao.timers(id).firstOrNull { it.stepIndex==index } ?: return@withTransaction null
            val left=remaining(old)
            val next=when(action) {
                "toggle" -> if(old.state=="RUNNING") old.copy(remainingMillis=left,deadlineElapsed=null,state="PAUSED")
                    else { val n=left.takeIf { it>0 } ?: old.durationSeconds*1000L
                        old.copy(remainingMillis=n,deadlineElapsed=clock.elapsedMillis()+n,state="RUNNING",bootCount=clock.bootCount()) }
                "add" -> old.copy(state=if(old.state=="DONE") "PAUSED" else old.state, durationSeconds=old.durationSeconds+30,remainingMillis=left+30000,
                    deadlineElapsed=if(old.state=="RUNNING") clock.elapsedMillis()+left+30000 else null)
                "reset" -> old.copy(remainingMillis=old.durationSeconds*1000L,deadlineElapsed=null,state="PAUSED")
                else -> old
            }
            dao.saveTimer(next); next
        }
        updated?.let { alarms?.schedule(it) }
    }
    suspend fun finishDueTimers() {
        val finished = db.withTransaction {
            dao.runningTimers().filter { it.bootCount == clock.bootCount() && remaining(it) == 0L }.onEach {
                dao.saveTimer(it.copy(state = "DONE", remainingMillis = 0, deadlineElapsed = null))
            }
        }
        if (alarms != null) finished.groupBy { it.sessionId }.forEach { (id, timers) ->
            val session = dao.session(id) ?: return@forEach
            val graph = RecipeSnapshot.decode(session.snapshot).graph
            timers.forEach { timer ->
                graph.orderedSteps.getOrNull(timer.stepIndex)?.let { alarms.notifyDone(timer, graph.recipe.title, it.title) }
            }
        }
    }
    suspend fun complete(id: String): Long {
        val result=db.withTransaction {
            dao.entryForSession(id)?.let { return@withTransaction it.id }
            val s=requireNotNull(dao.session(id)) { "烹饪会话不存在" }
            require(s.status=="ACTIVE") { "请先恢复烹饪" }
            val snap=RecipeSnapshot.decode(s.snapshot)
            val r=snap.graph.recipe
            val recipeId = db.recipeDao().existingRecipeId(r.id)
            val logId=dao.insertEntry(CookLogEntity(recipeId=recipeId,cookedAt=clock.wallMillis(),servings=s.servings,
                sessionId=id,snapshot=s.snapshot,recipeTitle=r.title,coverRef=r.coverImageRef))
            check(logId>0)
            if (recipeId != null) db.recipeDao().incrementCookCount(recipeId)
            dao.setStatus(id,"COMPLETED");dao.pauseTimers(id)
            logId
        }
        dao.timers(id).forEach { alarms?.cancel(it) }
        return result
    }
    suspend fun abandon(id: String) {
        dao.timers(id).forEach { alarms?.cancel(it) }
        db.withTransaction { dao.setStatus(id,"ABANDONED");dao.pauseTimers(id) }
    }
    companion object {
        fun clock(context: Context) = object : TimerClock {
            override fun elapsedMillis()=SystemClock.elapsedRealtime()
            override fun wallMillis()=System.currentTimeMillis()
            private val installation by lazy {
                synchronized(CookingSessionRepository::class.java) {
                    val file=java.io.File(context.noBackupFilesDir,"cooking-installation")
                    if(file.isFile && file.readText().isNotBlank())file.readText()
                    else UUID.randomUUID().toString().also{file.parentFile?.mkdirs();file.writeText(it)}
                }
            }
            override fun bootCount()=(installation+":"+Settings.Global.getInt(context.contentResolver,Settings.Global.BOOT_COUNT,0)).hashCode()
        }
    }
}

fun CookingSession.preparedIds(): Set<Long> {
    val values = JSONArray(checkedJson)
    return (0 until values.length()).mapTo(mutableSetOf()) { values.getLong(it) }
}
