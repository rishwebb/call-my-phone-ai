package com.example.aicaller

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.aicaller.data.AppSettings
import com.example.aicaller.data.PairingPayload
import com.example.aicaller.data.protocolJson
import com.example.aicaller.service.ListenerService
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.io.File
import kotlinx.coroutines.launch

private val BgDark = Color(0xFF060913)
private val CardDark = Color(0xFF10172A)
private val AccentCyan = Color(0xFF22D3EE)
private val AccentGreen = Color(0xFF10B981)
private val TextMuted = Color(0xFF94A3B8)

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()

    val app = application as AiCallerApp
    handlePairDeepLink(intent, app)

    setContent {
      MainScaffold(app)
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handlePairDeepLink(intent, application as AiCallerApp)
  }

  private fun handlePairDeepLink(intent: Intent?, app: AiCallerApp) {
    val data = intent?.data ?: return
    if (data.scheme != "aicaller" || data.host != "pair") return
    val url = data.getQueryParameter("url") ?: return
    val token = data.getQueryParameter("token") ?: return
    val pin = data.getQueryParameter("certPin")
    val caller = data.getQueryParameter("callerName")
    kotlinx.coroutines.MainScope().launch {
      app.settingsStore.savePairing(url, token, pin, caller)
      ListenerService.start(this@MainActivity)
    }
  }
}

@Composable
private fun MainScaffold(app: AiCallerApp) {
  var selectedTab by remember { mutableIntStateOf(0) }
  val settings by app.settingsStore.settings.collectAsState(initial = AppSettings())
  val conn by CallSessionState.connection.collectAsState()
  val serverName by CallSessionState.connectedServer.collectAsState()
  val lastError by CallSessionState.lastError.collectAsState()

  Scaffold(
    containerColor = BgDark,
    bottomBar = {
      NavigationBar(containerColor = Color(0xFF0B1120)) {
        NavigationBarItem(
          selected = selectedTab == 0,
          onClick = { selectedTab = 0 },
          icon = { Icon(Icons.Rounded.Call, contentDescription = "Home") },
          label = { Text("Home") },
        )
        NavigationBarItem(
          selected = selectedTab == 1,
          onClick = { selectedTab = 1 },
          icon = { Icon(Icons.Rounded.QrCodeScanner, contentDescription = "Pair") },
          label = { Text("Pair") },
        )
        NavigationBarItem(
          selected = selectedTab == 2,
          onClick = { selectedTab = 2 },
          icon = { Icon(Icons.Rounded.Settings, contentDescription = "Setup") },
          label = { Text("Setup") },
        )
      }
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .padding(horizontal = 18.dp),
    ) {
      when (selectedTab) {
        0 -> HomeTab(app, settings, conn, serverName, lastError, onGoPair = { selectedTab = 1 })
        1 -> PairTab(app, settings)
        2 -> SetupTab(app, settings)
      }
    }
  }
}

@Composable
private fun HomeTab(
  app: AiCallerApp,
  settings: AppSettings,
  conn: ConnectionStatus,
  serverName: String,
  lastError: String?,
  onGoPair: () -> Unit,
) {
  val ctx = LocalContext.current
  val scope = rememberCoroutineScope()
  var callerInput by remember(settings.callerNameOverride) { mutableStateOf(settings.callerNameOverride) }

  val statusColor = when (conn) {
    ConnectionStatus.CONNECTED -> AccentGreen
    ConnectionStatus.CONNECTING -> Color(0xFFF59E0B)
    ConnectionStatus.AUTH_ERROR -> Color(0xFFEF4444)
    ConnectionStatus.DISCONNECTED -> Color(0xFF64748B)
  }
  val statusLabel = when (conn) {
    ConnectionStatus.CONNECTED -> "Connected to ${serverName.ifBlank { "Laptop" }}"
    ConnectionStatus.CONNECTING -> "Connecting..."
    ConnectionStatus.AUTH_ERROR -> "Auth error — re-pair"
    ConnectionStatus.DISCONNECTED -> "Disconnected"
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Spacer(Modifier.height(10.dp))
    Text("AI Caller", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)

    Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(20.dp)) {
      Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Box(modifier = Modifier.size(12.dp).clip(CircleShape).background(statusColor))
          Spacer(Modifier.width(10.dp))
          Text(statusLabel, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        }
        if (settings.wsUrl.isNotBlank()) {
          Text(settings.wsUrl, color = TextMuted, fontSize = 12.sp)
        }
        if (!lastError.isNullOrBlank() && conn != ConnectionStatus.CONNECTED) {
          Text(lastError, color = Color(0xFFFCA5A5), fontSize = 12.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          if (settings.isPaired) {
            Button(
              onClick = { ListenerService.start(ctx) },
              colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black),
              modifier = Modifier.weight(1f),
            ) {
              Text(if (conn == ConnectionStatus.CONNECTED) "Reconnect" else "Connect")
            }
            OutlinedButton(
              onClick = { ListenerService.stop(ctx) },
              modifier = Modifier.weight(1f),
            ) {
              Text("Pause", color = Color.White)
            }
          } else {
            Button(
              onClick = onGoPair,
              colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text("Pair with Laptop")
            }
          }
        }
      }
    }

    Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(20.dp)) {
      Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Caller Name", color = Color.White, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
          value = callerInput,
          onValueChange = { callerInput = it },
          singleLine = true,
          label = { Text("Shown on incoming call screen") },
          modifier = Modifier.fillMaxWidth(),
        )
        Button(
          onClick = { scope.launch { app.settingsStore.saveCallerName(callerInput) } },
          modifier = Modifier.fillMaxWidth(),
          colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B)),
        ) {
          Text("Save Caller Name", color = Color.White)
        }
      }
    }

    Button(
      onClick = { ListenerService.triggerTestRing(ctx) },
      colors = ButtonDefaults.buttonColors(containerColor = AccentGreen, contentColor = Color.Black),
      shape = RoundedCornerShape(16.dp),
      modifier = Modifier
        .fillMaxWidth()
        .height(54.dp),
    ) {
      Icon(Icons.Rounded.Call, contentDescription = null)
      Spacer(Modifier.width(8.dp))
      Text("Test Ring (Preview Call Screen)", fontWeight = FontWeight.Bold)
    }

    Text(
      "Tip: Keep AI Caller minimized (don't swipe it away) so incoming calls pop right over any app while recording.",
      color = TextMuted,
      fontSize = 12.sp,
    )
    Spacer(Modifier.height(12.dp))
  }
}

@Composable
private fun PairTab(app: AiCallerApp, settings: AppSettings) {
  val ctx = LocalContext.current
  val scope = rememberCoroutineScope()
  var jsonInput by remember { mutableStateOf("") }
  var feedback by remember { mutableStateOf<String?>(null) }

  fun applyPairingJson(raw: String) {
    runCatching {
      val parsed = protocolJson.decodeFromString(PairingPayload.serializer(), raw.trim())
      require(parsed.url.isNotBlank() && parsed.token.isNotBlank()) { "Missing url or token" }
      scope.launch {
        app.settingsStore.savePairing(parsed.url, parsed.token, parsed.certPin, parsed.callerName)
        ListenerService.start(ctx)
        feedback = "Paired! Connecting to ${parsed.url}"
      }
    }.onFailure {
      feedback = "Invalid pairing JSON: ${it.message}"
    }
  }

  val qrLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
    if (!result.contents.isNullOrBlank()) {
      jsonInput = result.contents
      applyPairingJson(result.contents)
    }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Spacer(Modifier.height(10.dp))
    Text("Pair Laptop", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)

    Button(
      onClick = {
        val opts = ScanOptions().apply {
          setPrompt("Scan the QR code from AI Caller bridge terminal")
          setBeepEnabled(false)
          setOrientationLocked(false)
        }
        qrLauncher.launch(opts)
      },
      colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black),
      modifier = Modifier
        .fillMaxWidth()
        .height(54.dp),
      shape = RoundedCornerShape(16.dp),
    ) {
      Icon(Icons.Rounded.QrCodeScanner, contentDescription = null)
      Spacer(Modifier.width(8.dp))
      Text("Scan Bridge QR Code", fontWeight = FontWeight.Bold)
    }

    Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(20.dp)) {
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Or Paste Pairing JSON", color = Color.White, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
          value = jsonInput,
          onValueChange = { jsonInput = it },
          minLines = 4,
          label = { Text("{\"v\":1,\"url\":\"wss://...\",\"token\":\"...\"}") },
          modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = { applyPairingJson(jsonInput) }, modifier = Modifier.fillMaxWidth()) {
          Text("Save & Connect")
        }
      }
    }

    if (feedback != null) {
      Text(feedback!!, color = AccentCyan, fontSize = 13.sp)
    }
    if (settings.isPaired) {
      Text("Currently paired: ${settings.wsUrl}", color = TextMuted, fontSize = 12.sp)
    }
  }
}

@Composable
private fun SetupTab(app: AiCallerApp, settings: AppSettings) {
  val ctx = LocalContext.current
  val scope = rememberCoroutineScope()
  var refreshTick by remember { mutableIntStateOf(0) }

  val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
    refreshTick++
  }
  val ringtoneLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
    if (uri != null) {
      scope.launch {
        val copied = copyRingtoneToPrivateStorage(ctx, uri)
        if (copied != null) {
          app.settingsStore.saveRingtone(copied.first, copied.second)
        }
      }
    }
  }

  val hasMic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
  val hasNotif = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
  val hasFsi = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
    ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
  val hasOverlay = Settings.canDrawOverlays(ctx)
  val hasBattery = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

  // force recomposition reference
  @Suppress("UNUSED_EXPRESSION")
  refreshTick

  Column(
    modifier = Modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Spacer(Modifier.height(10.dp))
    Text("Setup & Ringtone", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)

    PermissionRow("Microphone", "Needed for voice calls", hasMic) {
      permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
    }
    PermissionRow("Notifications", "Required for incoming call alerts", hasNotif) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
      }
    }
    PermissionRow("Full-Screen Incoming Call", "Wake screen & show call UI", hasFsi) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
          data = Uri.parse("package:${ctx.packageName}")
        }
        ctx.startActivity(intent)
      }
    }
    PermissionRow("Display Over Other Apps", "Pop up while doom-scrolling", hasOverlay) {
      val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
      ctx.startActivity(intent)
    }
    PermissionRow("Battery Unrestricted", "Prevents HyperOS from sleeping app", hasBattery) {
      val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
      ctx.startActivity(intent)
    }

    Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(18.dp)) {
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = AccentCyan)
          Spacer(Modifier.width(8.dp))
          Text("Custom Ringtone: ${settings.ringtoneLabel}", color = Color.White, fontWeight = FontWeight.SemiBold)
        }
        Button(
          onClick = { ringtoneLauncher.launch(arrayOf("audio/*")) },
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text("Pick Audio File (MP3 / OGG / WAV)")
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Text("Ring even on Silent Mode", color = Color.White, fontSize = 14.sp)
          Switch(
            checked = settings.overrideSilentMode,
            onCheckedChange = { scope.launch { app.settingsStore.setOverrideSilent(it) } },
          )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Hide Call Notification", color = Color.White, fontSize = 14.sp)
            Text("Show only the full-screen call UI", color = TextMuted, fontSize = 11.sp)
          }
          Switch(
            checked = settings.suppressCallNotification,
            onCheckedChange = { scope.launch { app.settingsStore.setSuppressCallNotification(it) } },
          )
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text("Force Software Echo Cancellation", color = Color.White, fontSize = 14.sp)
            Text("Enable if Poco speakerphone echoes", color = TextMuted, fontSize = 11.sp)
          }
          Switch(
            checked = settings.forceSoftwareAec,
            onCheckedChange = { scope.launch { app.settingsStore.setForceSoftwareAec(it) } },
          )
        }
      }
    }

    OutlinedButton(onClick = { refreshTick++ }, modifier = Modifier.fillMaxWidth()) {
      Text("Refresh Permission Status", color = Color.White)
    }
    Spacer(Modifier.height(14.dp))
  }
}

@Composable
private fun PermissionRow(title: String, subtitle: String, granted: Boolean, onFix: () -> Unit) {
  Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(16.dp)) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
        Icon(
          imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
          contentDescription = null,
          tint = if (granted) AccentGreen else Color(0xFFF59E0B),
        )
        Spacer(Modifier.width(12.dp))
        Column {
          Text(title, color = Color.White, fontWeight = FontWeight.Medium, fontSize = 14.sp)
          Text(subtitle, color = TextMuted, fontSize = 11.sp)
        }
      }
      if (!granted) {
        Button(
          onClick = onFix,
          colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color.Black),
        ) {
          Text("Grant")
        }
      }
    }
  }
}

private fun copyRingtoneToPrivateStorage(context: Context, uri: Uri): Pair<String, String>? {
  return runCatching {
    var displayName = "custom_ringtone.mp3"
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
      if (c.moveToFirst()) displayName = c.getString(0) ?: displayName
    }
    val dir = File(context.filesDir, "ringtones").apply { mkdirs() }
    val dest = File(dir, "active_ringtone")
    context.contentResolver.openInputStream(uri)?.use { input ->
      dest.outputStream().use { output -> input.copyTo(output) }
    } ?: return null
    dest.absolutePath to displayName
  }.getOrNull()
}
