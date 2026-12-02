package com.ezmenu.app

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ezmenu.app.data.local.entity.RecipeEntity
import com.ezmenu.app.data.local.entity.StepEntity
import com.ezmenu.app.util.CookingAlarms
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class CookingAlarmRegressionTest {
    @Test fun backgroundReminderOrDeniedPermissionFallback(): Unit=runBlocking {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val s=(context as EzMenuApplication).services
        val coldProbe = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("prepareColdReminder") == "true"
        val id=s.database.recipeDao().saveFullGraph(RecipeEntity(title="后台计时回归"),emptyList(),emptyList(),
            (if (coldProbe) listOf("冷启动第一步", "后台第二步") else listOf("后台计时")).map { StepEntity(recipeId=0,title=it,body="验证系统到时提醒",timerSeconds=2) },emptyList())
        var sessionId: String?=null
        var handedOff = false
        val alarms=CookingAlarms(context)
        try {
            assertNull("Use a dedicated test emulator with no active cooking session",s.database.journalDao().active())
            val session=s.cookingSessions.start(id,2);sessionId=session.id
            s.cookingSessions.changeTimer(session.id,0,"toggle")
            if (coldProbe) { check(alarms.enabled()); s.cookingSessions.changeTimer(session.id,1,"toggle") }
            if(alarms.enabled()) {
                withTimeout(20000){while(s.database.journalDao().timers(session.id).any { it.state != "DONE" })delay(100)}
                val expected=(session.id+0).hashCode()
                withTimeout(10000){while(context.getSystemService(NotificationManager::class.java).activeNotifications.none{it.id==expected})delay(100)}
                if (coldProbe) {
                    withTimeout(10000) { while (context.getSystemService(NotificationManager::class.java).activeNotifications.none { it.id == (session.id+1).hashCode() }) delay(100) }
                    handedOff = true
                }
            } else {
                delay(2200);s.cookingSessions.finishDueTimers()
                assertEquals("DONE",s.database.journalDao().timers(session.id).single().state)
            }
        } finally {
            if (!handedOff) sessionId?.let{sid->
                s.cookingSessions.abandon(sid)
                context.getSystemService(NotificationManager::class.java).cancel((sid+0).hashCode())
                s.database.openHelper.writableDatabase.execSQL("DELETE FROM cooking_timers WHERE sessionId=?",arrayOf(sid))
                s.database.openHelper.writableDatabase.execSQL("DELETE FROM cooking_sessions WHERE id=?",arrayOf(sid))
            }
            if (!handedOff) s.database.recipeDao().deleteRecipe(id)
        }
    }
}
