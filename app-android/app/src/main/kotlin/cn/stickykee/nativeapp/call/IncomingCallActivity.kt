package cn.stickykee.nativeapp.call

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.stickykee.nativeapp.MainActivity
import cn.stickykee.nativeapp.common.realtime.CallState
import cn.stickykee.nativeapp.common.realtime.CallStateHolder
import cn.stickykee.nativeapp.ui.design.Sk
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.Alignment.Companion.Center
import kotlinx.coroutines.launch

/**
 * 全屏来电界面：锁屏/息屏时由全屏 Intent 唤醒，展示来电人与接听/拒绝。
 * 状态离开 Incoming（接听进入通话 / 拒绝 / 对方挂断）时自动收尾。
 */
class IncomingCallActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val caller = intent?.getStringExtra("caller").orEmpty()
        setContent {
            val state by CallStateHolder.state.collectAsState()
            val incoming = state as? CallState.Incoming
            val name = incoming?.callerName?.ifBlank { incoming.callerId } ?: caller
            // 来电结束/接听后收起本页；接听成功时把用户带回 App 内通话界面
            androidx.compose.runtime.LaunchedEffect(state) {
                when (state) {
                    is CallState.Incoming -> Unit
                    is CallState.InCall -> {
                        runCatching {
                            startActivity(Intent(this@IncomingCallActivity, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            })
                        }
                        finish()
                    }
                    else -> finish()
                }
            }
            BackHandler {
                if (CallManager.isAttached()) CallManager.reject()
                finish()
            }
            IncomingCallScreen(
                caller = name.ifBlank { "语音来电" },
                onReject = {
                    if (CallManager.isAttached()) CallManager.reject()
                    finish()
                },
                onAccept = {
                    if (CallManager.isAttached()) CallManager.accept()
                    runCatching {
                        startActivity(Intent(this@IncomingCallActivity, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        })
                    }
                    finish()
                },
            )
        }
    }
}

@Composable
private fun IncomingCallScreen(
    caller: String,
    onReject: () -> Unit,
    onAccept: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0B1220), Color(0xFF111C30), Color(0xFF0A0F1A)),
                ),
            )
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(70.dp))
            Box(
                modifier = Modifier
                    .size(104.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF2F7CF6)),
                contentAlignment = Center,
            ) {
                Text(
                    text = caller.trim().firstOrNull()?.toString()?.uppercase() ?: "来",
                    color = Color.White,
                    fontSize = 42.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(22.dp))
            Text("语音来电", color = Color.White.copy(alpha = 0.65f), fontSize = 15.sp)
            Spacer(Modifier.height(8.dp))
            Text(caller, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("邀请你进行语音通话", color = Color.White.copy(alpha = 0.62f), fontSize = 15.sp)
            Spacer(Modifier.weight(1f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CallCircleButton(label = "拒绝", color = Color(0xFFE5484D), glyph = "✕", onClick = onReject)
                CallCircleButton(label = "接听", color = Color(0xFF17B26A), glyph = "✓", onClick = onAccept)
            }
            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
private fun CallCircleButton(
    label: String,
    color: Color,
    glyph: String,
    onClick: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(74.dp)
                .clip(CircleShape)
                .background(color)
                .clickable(onClick = onClick),
            contentAlignment = Center,
        ) {
            Text(glyph, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        Text(label, color = Color.White.copy(alpha = 0.86f), fontSize = 15.sp)
    }
}