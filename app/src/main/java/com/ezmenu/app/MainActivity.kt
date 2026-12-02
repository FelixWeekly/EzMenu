package com.ezmenu.app

import android.os.Bundle
import android.content.Intent
import androidx.compose.runtime.mutableStateOf
import com.ezmenu.app.util.CookingAlarms
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.ezmenu.app.ui.studio.StudioApp
import com.ezmenu.app.ui.theme.EzMenuTheme

class MainActivity : ComponentActivity() {
    private val reminder = mutableStateOf<ReminderTarget?>(null)

    private fun receiveReminder(intent: Intent?) {
        val uri = intent?.data ?: return
        if (intent.action != CookingAlarms.OPEN_TIMER || uri.scheme != "ezmenu" || uri.host != "timer") return
        val parts = uri.pathSegments
        val index = parts.getOrNull(1)?.toIntOrNull() ?: return
        if (parts.size == 2 && index >= 0) reminder.value = ReminderTarget(parts.first(), index)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveReminder(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        reminder.value?.let {
            outState.putString("pendingSession", it.sessionId)
            outState.putInt("pendingStep", it.step)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) receiveReminder(intent) else {
            savedInstanceState.getString("pendingSession")?.let {
                reminder.value = ReminderTarget(it, savedInstanceState.getInt("pendingStep"))
            }
        }
        setContent {
            StudioApp(reminder.value) {
                reminder.value = null
            }
        }
    }
}

data class ReminderTarget(val sessionId: String, val step: Int)
