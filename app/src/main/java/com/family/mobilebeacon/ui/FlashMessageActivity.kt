package com.family.mobilebeacon.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.family.mobilebeacon.service.BeaconService
import com.family.mobilebeacon.service.FlashState
import kotlinx.coroutines.launch
import com.family.mobilebeacon.ui.theme.BeaconTheme
import java.text.DateFormat
import java.util.Date

/**
 * A message from the PC: a centred card 40% of the screen tall over a dimmed background,
 * shown over the lock screen. OK (or Back) stops the pips and closes it.
 */
class FlashMessageActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = acknowledge()
        })
        // OK tapped on the notification instead: close this popup too.
        lifecycleScope.launch { FlashState.dismissed.collect { finish() } }
        render(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        render(intent) // the newest message wins
    }

    private fun acknowledge() {
        // The message on screen (the newest, if several came in) is the one marked as seen.
        startService(BeaconService.flashOkIntent(this, intent.getStringExtra(EXTRA_MSG_ID)))
        finish()
    }

    private fun render(intent: Intent) {
        val from = intent.getStringExtra(EXTRA_FROM).orEmpty().ifBlank { "the PC" }
        val text = intent.getStringExtra(EXTRA_TEXT).orEmpty()
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(intent.getLongExtra(EXTRA_TIME, System.currentTimeMillis())))
        setContent {
            BeaconTheme {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.6f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth(0.9f)
                            .fillMaxHeight(0.4f),
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White, contentColor = Color.Black),
                        elevation = CardDefaults.cardElevation(defaultElevation = 12.dp),
                    ) {
                        Column(
                            Modifier.fillMaxSize().padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                "💬  Message from $from · $time",
                                fontSize = 15.sp,
                                color = Color(0xFF555555),
                                textAlign = TextAlign.Center,
                            )
                            Box(
                                Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState()),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text,
                                    fontSize = 24.sp,
                                    lineHeight = 30.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Button(
                                onClick = ::acknowledge,
                                colors = ButtonDefaults.buttonColors(containerColor = BLUE, contentColor = Color.White),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(64.dp),
                            ) {
                                Text("OK", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        private val BLUE = Color(0xFF1E6FD9)
        private const val EXTRA_FROM = "from"
        private const val EXTRA_TEXT = "text"
        private const val EXTRA_TIME = "time"
        private const val EXTRA_MSG_ID = "msg_id"

        fun intent(context: Context, from: String, msgId: String, text: String, time: Long): Intent =
            Intent(context, FlashMessageActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_FROM, from)
                .putExtra(EXTRA_MSG_ID, msgId)
                .putExtra(EXTRA_TEXT, text)
                .putExtra(EXTRA_TIME, time)
    }
}
