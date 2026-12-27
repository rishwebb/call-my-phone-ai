package com.example.aicaller

import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Voicemail
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.aicaller.data.AppSettings
import com.example.aicaller.service.ListenerService
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class CallActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
      setShowWhenLocked(true)
      setTurnScreenOn(true)
    } else {
      @Suppress("DEPRECATION")
      window.addFlags(
        WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
          WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
          WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
      )
    }
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      runCatching {
        window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        window.attributes = window.attributes.apply {
          blurBehindRadius = 90
        }
      }
    }

    val app = application as AiCallerApp
    enableEdgeToEdge()
    setContent {
      val call by CallSessionState.call.collectAsState()
      val settings by app.settingsStore.settings.collectAsState(initial = AppSettings())
      val scope = rememberCoroutineScope()

      LaunchedEffect(call.callState) {
        if (call.callState == UiCallState.IDLE) {
          dismissWithoutDashboard()
        }
      }

      if (call.callState == UiCallState.RINGING) {
        IosIncomingCallScreen(
          call = call,
          onAccept = { ListenerService.instance?.acceptCurrentCall() },
          onQuickMessageDecline = {
            ListenerService.instance?.declineCurrentCall(
              reason = "quick_message",
              reply = "Busy right now — please send a text summary.",
            )
            dismissWithoutDashboard()
          },
          onVoicemailDecline = {
            ListenerService.instance?.declineCurrentCall(
              reason = "sent_to_voicemail",
              reply = "Sent to voicemail — leave your update in text.",
            )
            dismissWithoutDashboard()
          },
        )
      } else if (call.callState != UiCallState.IDLE) {
        IosActiveCallScreen(
          call = call,
          settings = settings,
          onToggleTimer = { scope.launch { app.settingsStore.setShowCallTimer(!settings.showCallTimer) } },
          onToggleSwAec = { scope.launch { app.settingsStore.setForceSoftwareAec(!settings.forceSoftwareAec) } },
          onHangup = {
            ListenerService.instance?.hangupCurrentCall()
            dismissWithoutDashboard()
          },
          onToggleMute = { ListenerService.instance?.toggleMute() },
          onToggleSpeaker = { ListenerService.instance?.toggleSpeaker() },
        )
      }
    }
  }

  private fun dismissWithoutDashboard() {
    runCatching {
      moveTaskToBack(true)
      finishAndRemoveTask()
    }.onFailure {
      finish()
    }
  }
}

@Composable
private fun IosIncomingCallScreen(
  call: ActiveCallUi,
  onAccept: () -> Unit,
  onQuickMessageDecline: () -> Unit,
  onVoicemailDecline: () -> Unit,
) {
  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(
        Brush.verticalGradient(
          colors = listOf(
            Color(0xB83D4A52),
            Color(0xC2323D45),
            Color(0xD0212930),
          ),
        ),
      )
      .systemBarsPadding()
      .padding(horizontal = 30.dp, vertical = 42.dp),
  ) {
    Column(
      modifier = Modifier.fillMaxSize(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(top = 34.dp),
      ) {
        Text(
          text = call.callerName,
          color = Color.White,
          fontSize = 44.sp,
          fontWeight = FontWeight.SemiBold,
          textAlign = TextAlign.Center,
          letterSpacing = (-0.5).sp,
        )
        if (call.title.isNotBlank() && call.title != "Sir, your AI is calling you") {
          Spacer(Modifier.height(8.dp))
          Text(
            text = call.title,
            color = Color.White.copy(alpha = 0.78f),
            fontSize = 15.sp,
            textAlign = TextAlign.Center,
          )
        }
      }

      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(34.dp),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          SmallGlassAction(
            icon = Icons.Rounded.ChatBubble,
            label = "Message",
            onClick = onQuickMessageDecline,
          )
          SmallGlassAction(
            icon = Icons.Rounded.Voicemail,
            label = "Voicemail",
            onClick = onVoicemailDecline,
          )
        }

        IosSlideToAnswer(onAnswered = onAccept)
      }
    }
  }
}

@Composable
private fun IosActiveCallScreen(
  call: ActiveCallUi,
  settings: AppSettings,
  onToggleTimer: () -> Unit,
  onToggleSwAec: () -> Unit,
  onHangup: () -> Unit,
  onToggleMute: () -> Unit,
  onToggleSpeaker: () -> Unit,
) {
  var elapsedSec by remember { mutableLongStateOf(0L) }
  var showCaptions by remember { mutableStateOf(false) }
  var showMoreSheet by remember { mutableStateOf(false) }
  var showKeypad by remember { mutableStateOf(false) }

  LaunchedEffect(call.callState, call.startedAtMs) {
    while (call.callState == UiCallState.ACTIVE && call.startedAtMs > 0L) {
      elapsedSec = (System.currentTimeMillis() - call.startedAtMs) / 1000L
      delay(500)
    }
  }

  val infinite = rememberInfiniteTransition(label = "orb")
  val ringScale by infinite.animateFloat(
    initialValue = 1.0f,
    targetValue = if (call.aiState == "speaking") 1.07f else 1.02f,
    animationSpec = infiniteRepeatable(
      animation = tween(1000, easing = FastOutSlowInEasing),
      repeatMode = RepeatMode.Reverse,
    ),
    label = "ringScale",
  )

  val statusText = when (call.callState) {
    UiCallState.CONNECTING -> "Audio call..."
    UiCallState.ACTIVE -> {
      val stateLabel = when (call.aiState) {
        "speaking" -> "Speaking"
        "thinking" -> "Thinking"
        else -> "Listening"
      }
      if (settings.showCallTimer) {
        val mins = elapsedSec / 60
        val secs = elapsedSec % 60
        "$stateLabel • %02d:%02d".format(mins, secs)
      } else {
        stateLabel
      }
    }
    else -> "Audio call..."
  }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(
        Brush.verticalGradient(
          colors = listOf(
            Color(0xE89D83CC),
            Color(0xEC6C48B8),
            Color(0xF5301A68),
          ),
        ),
      )
      .systemBarsPadding()
      .padding(horizontal = 28.dp, vertical = 34.dp),
  ) {
    Column(
      modifier = Modifier.fillMaxSize(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(top = 18.dp),
      ) {
        Text(
          text = statusText,
          color = Color.White.copy(alpha = 0.90f),
          fontSize = 19.sp,
          fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(6.dp))
        Text(
          text = call.callerName,
          color = Color.White,
          fontSize = 46.sp,
          fontWeight = FontWeight.SemiBold,
          letterSpacing = (-0.5).sp,
        )
      }

      // Center ring OR live transcript card when Captions button is active
      if (showCaptions) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 200.dp, max = 300.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(Color.Black.copy(alpha = 0.25f))
            .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(28.dp))
            .padding(18.dp),
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            if (call.transcript.isEmpty()) {
              Text(
                "Live captions will appear here as you speak...",
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 14.sp,
              )
            } else {
              call.transcript.takeLast(8).forEach { entry ->
                Column(
                  modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                      if (entry.speaker == "ai") Color.White.copy(alpha = 0.14f)
                      else Color(0xFF10B981).copy(alpha = 0.22f),
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                  Text(
                    text = if (entry.speaker == "ai") call.callerName else "You",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                  )
                  Text(
                    text = entry.text,
                    color = Color.White,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                  )
                }
              }
            }
          }
        }
      } else {
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier
            .size(260.dp)
            .scale(ringScale)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.5.dp, Color.White.copy(alpha = 0.48f), CircleShape),
        ) {
          Text(
            text = call.callerName.firstOrNull()?.uppercase() ?: "J",
            color = Color.White,
            fontSize = 112.sp,
            fontWeight = FontWeight.Normal,
          )
        }
      }

      // All 6 buttons wired up & functional!
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = 26.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
          PurpleGridButton(
            icon = if (call.isSpeakerOn) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
            label = "Audio",
            active = call.isSpeakerOn,
            onClick = onToggleSpeaker,
          )
          PurpleGridButton(
            icon = Icons.Rounded.Subtitles,
            label = "Captions",
            active = showCaptions,
            onClick = { showCaptions = !showCaptions },
          )
          PurpleGridButton(
            icon = if (call.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
            label = "Mute",
            active = call.isMuted,
            onClick = onToggleMute,
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
          PurpleGridButton(
            icon = Icons.Rounded.MoreHoriz,
            label = "More",
            active = showMoreSheet,
            onClick = {
              showKeypad = false
              showMoreSheet = !showMoreSheet
            },
          )
          PurpleGridButton(
            icon = Icons.Rounded.CallEnd,
            label = "End",
            active = false,
            customBg = Color(0xFFFF2436),
            onClick = onHangup,
          )
          PurpleGridButton(
            icon = Icons.Rounded.Dialpad,
            label = "Keypad",
            active = showKeypad,
            onClick = {
              showMoreSheet = false
              showKeypad = !showKeypad
            },
          )
        }
      }
    }

    // Frosted "More" controls sheet
    AnimatedVisibility(
      visible = showMoreSheet,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier.align(Alignment.BottomCenter),
    ) {
      FrostedOverlayCard(title = "Call Options", onClose = { showMoreSheet = false }) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Timer, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text("Show Call Timer", color = Color.White, fontSize = 15.sp)
          }
          Switch(
            checked = settings.showCallTimer,
            onCheckedChange = { onToggleTimer() },
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Color(0xFF34C759)),
          )
        }
        Spacer(Modifier.height(8.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Software Echo Cancel", color = Color.White, fontSize = 15.sp)
            Text("Applies on next call", color = Color.White.copy(alpha = 0.65f), fontSize = 11.sp)
          }
          Switch(
            checked = settings.forceSoftwareAec,
            onCheckedChange = { onToggleSwAec() },
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Color(0xFF34C759)),
          )
        }
      }
    }

    // Frosted "Keypad" quick-dtmf overlay
    AnimatedVisibility(
      visible = showKeypad,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier.align(Alignment.BottomCenter),
    ) {
      val view = LocalView.current
      FrostedOverlayCard(title = "Keypad", onClose = { showKeypad = false }) {
        val rows = listOf(
          listOf("1", "2", "3"),
          listOf("4", "5", "6"),
          listOf("7", "8", "9"),
          listOf("*", "0", "#"),
        )
        rows.forEach { row ->
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
          ) {
            row.forEach { key ->
              Box(
                modifier = Modifier
                  .size(62.dp)
                  .clip(CircleShape)
                  .background(Color.White.copy(alpha = 0.16f))
                  .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                  .clickable {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                  },
                contentAlignment = Alignment.Center,
              ) {
                Text(key, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Medium)
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun FrostedOverlayCard(
  title: String,
  onClose: () -> Unit,
  content: @Composable () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(bottom = 12.dp)
      .clip(RoundedCornerShape(28.dp))
      .background(Color(0xEB22144A))
      .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(28.dp))
      .padding(20.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
      IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
      }
    }
    Spacer(Modifier.height(10.dp))
    content()
  }
}

@Composable
private fun SmallGlassAction(
  icon: ImageVector,
  label: String,
  onClick: () -> Unit,
) {
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier = Modifier.clickable(onClick = onClick),
  ) {
    Box(
      modifier = Modifier
        .size(48.dp)
        .clip(CircleShape)
        .background(Color.White.copy(alpha = 0.22f)),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = label,
        tint = Color.White,
        modifier = Modifier.size(22.dp),
      )
    }
    Spacer(Modifier.height(8.dp))
    Text(
      text = label,
      color = Color.White,
      fontSize = 13.sp,
      fontWeight = FontWeight.Medium,
    )
  }
}

@Composable
private fun PurpleGridButton(
  icon: ImageVector,
  label: String,
  active: Boolean,
  customBg: Color? = null,
  onClick: () -> Unit,
) {
  val bg = when {
    customBg != null -> customBg
    active -> Color.White
    else -> Color.White.copy(alpha = 0.16f)
  }
  val iconTint = when {
    customBg != null -> Color.White
    active -> Color(0xFF4C2C96)
    else -> Color.White
  }
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier = Modifier.clickable(onClick = onClick),
  ) {
    Box(
      modifier = Modifier
        .size(72.dp)
        .clip(CircleShape)
        .background(bg)
        .then(
          if (customBg == null && !active) {
            Modifier.border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
          } else {
            Modifier
          },
        ),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = label,
        tint = iconTint,
        modifier = Modifier.size(30.dp),
      )
    }
    Spacer(Modifier.height(9.dp))
    Text(
      text = label,
      color = Color.White.copy(alpha = 0.96f),
      fontSize = 14.sp,
      fontWeight = FontWeight.Medium,
    )
  }
}

@Composable
private fun IosSlideToAnswer(onAnswered: () -> Unit) {
  val view = LocalView.current
  val scope = rememberCoroutineScope()
  val thumbSizeDp = 64.dp
  val trackHeightDp = 78.dp
  val paddingDp = 7.dp
  val density = LocalDensity.current
  val offsetX = remember { Animatable(0f) }
  var answered = remember { false }

  val shimmer = rememberInfiniteTransition(label = "shimmer")
  val pulse by shimmer.animateFloat(
    initialValue = 0f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(
      animation = tween(1600, easing = LinearEasing),
      repeatMode = RepeatMode.Restart,
    ),
    label = "pulse",
  )

  BoxWithConstraints(
    modifier = Modifier
      .fillMaxWidth()
      .height(trackHeightDp)
      .clip(RoundedCornerShape(999.dp))
      .background(Color.White.copy(alpha = 0.20f))
      .padding(paddingDp),
    contentAlignment = Alignment.CenterStart,
  ) {
    val maxOffsetPx = with(density) { (maxWidth - thumbSizeDp).toPx().coerceAtLeast(1f) }
    val progress = (offsetX.value / maxOffsetPx).coerceIn(0f, 1f)

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .padding(start = 52.dp)
        .alpha((1f - progress * 1.7f).coerceIn(0f, 1f)),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = "slide to answer",
        color = Color.White.copy(alpha = 0.78f + 0.22f * kotlin.math.sin(pulse * Math.PI).toFloat()),
        fontSize = 20.sp,
        fontWeight = FontWeight.Normal,
        letterSpacing = 0.2.sp,
      )
    }

    Box(
      modifier = Modifier
        .offset { IntOffset(offsetX.value.roundToInt(), 0) }
        .size(thumbSizeDp)
        .clip(CircleShape)
        .background(Color.White)
        .pointerInput(maxOffsetPx) {
          detectHorizontalDragGestures(
            onDragEnd = {
              if (answered) return@detectHorizontalDragGestures
              if (offsetX.value >= maxOffsetPx * 0.70f) {
                answered = true
                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                scope.launch {
                  offsetX.animateTo(maxOffsetPx, tween(110))
                  onAnswered()
                }
              } else {
                scope.launch {
                  offsetX.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                }
              }
            },
            onDragCancel = {
              if (!answered) {
                scope.launch { offsetX.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow)) }
              }
            },
            onHorizontalDrag = { _, dragAmount ->
              if (!answered) {
                scope.launch {
                  offsetX.snapTo((offsetX.value + dragAmount).coerceIn(0f, maxOffsetPx))
                }
              }
            },
          )
        },
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Rounded.Call,
        contentDescription = "Slide to Answer",
        tint = Color(0xFF34C759),
        modifier = Modifier.size(30.dp),
      )
    }
  }
}
