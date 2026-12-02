package com.family.mobilebeacon.ui

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.family.mobilebeacon.ui.theme.BeaconTheme

/** Full-screen "Mia's phone is at 10% — please charge it" message from another phone. */
class BatteryAlertActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        render(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        render(intent)
    }

    private fun render(intent: Intent) {
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty().ifBlank { "A phone" }
        val level = intent.getIntExtra(EXTRA_LEVEL, -1)
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)
        setContent {
            BeaconTheme {
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(AMBER)
                        .padding(32.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // 🪫 (empty battery) needs Android 13+ fonts; older phones get 🔋.
                    Text(if (Build.VERSION.SDK_INT >= 33) "🪫" else "🔋", fontSize = 72.sp)
                    Text(
                        if (level >= 0) "$name is at $level%" else "$name battery is low",
                        color = Color.Black,
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Black,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        "Please charge $name.",
                        color = Color.Black,
                        fontSize = 22.sp,
                        textAlign = TextAlign.Center,
                    )
                    Button(
                        onClick = {
                            getSystemService(NotificationManager::class.java).cancel(notificationId)
                            finish()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Black, contentColor = Color.White),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(72.dp),
                    ) {
                        Text("OK", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    companion object {
        private val AMBER = Color(0xFFFFB300)
        private const val EXTRA_NAME = "name"
        private const val EXTRA_LEVEL = "level"
        private const val EXTRA_NOTIFICATION_ID = "notification_id"

        fun intent(context: Context, name: String, level: Int, notificationId: Int): Intent =
            Intent(context, BatteryAlertActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_NAME, name)
                .putExtra(EXTRA_LEVEL, level)
                .putExtra(EXTRA_NOTIFICATION_ID, notificationId)
    }
}
