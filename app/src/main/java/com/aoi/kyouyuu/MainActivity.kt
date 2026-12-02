package com.aoi.kyouyuu

import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

val Brand = Color(0xFFE07A3F)
val Cream = Color(0xFFFFF8EF)
val Ink = Color(0xFF3E2C1C)
val Peach = Color(0xFFFFE3CF)
val Danger = Color(0xFFC62828)

fun Context.toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

class MainActivity : ComponentActivity() {
    private var realtime: RealtimeClient? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Repo.init(this)
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Brand,
                    onPrimary = Color.White,
                    secondaryContainer = Peach,
                    onSecondaryContainer = Ink,
                    background = Cream,
                    surface = Cream,
                    onSurface = Ink,
                    surfaceContainer = Color.White,
                )
            ) {
                Surface(Modifier.fillMaxSize(), color = Cream) { Root(onSessionChanged = { onSessionChanged() }) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Repo.appVisible = true
        Notifier.cancelMessages(this)
        Repo.requestRefresh(this)
        connectRealtime()
        SyncService.startIfEnabled(this)
    }

    override fun onPause() {
        Repo.appVisible = false
        realtime?.close()
        realtime = null
        super.onPause()
    }

    private fun connectRealtime() {
        realtime?.close()
        realtime = null
        val ch = Prefs.channel(this) ?: return
        val app = applicationContext
        realtime = RealtimeClient(ch, onChanged = { Repo.requestRefresh(app) }, onJoined = { Repo.requestRefresh(app) })
            .also { it.connect() }
    }

    private fun onSessionChanged() {
        connectRealtime()
        if (Prefs.token(this) != null) SyncService.startIfEnabled(this) else SyncService.stop(this)
        Alarms.schedule(this)
        FamilyWidget.updateAll(this)
    }
}

@Composable
private fun Root(onSessionChanged: () -> Unit) {
    val loggedIn by Repo.loggedIn.collectAsState()
    var showSettings by remember { mutableStateOf(false) }
    if (!Api.configured) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text("接続先が設定されていません", textAlign = TextAlign.Center)
        }
        return
    }
    when {
        !loggedIn -> SetupScreen(onDone = onSessionChanged)
        showSettings -> SettingsScreen(onBack = { showSettings = false }, onLeft = {
            showSettings = false
            onSessionChanged()
        })
        else -> MainScreen(onSettings = { showSettings = true })
    }
}

@Composable
private fun SetupScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var myName by remember { mutableStateOf("") }
    var groupName by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("🏠", fontSize = 56.sp)
        Text("おうち伝言板", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("家族の「今から帰る」「ご飯いらない」をワンタップで", fontSize = 13.sp, color = Ink.copy(alpha = 0.7f))
        Spacer(Modifier.height(24.dp))
        TabRow(selectedTabIndex = tab, containerColor = Cream) {
            Tab(selected = tab == 0, onClick = { tab = 0; error = null }, text = { Text("招待コードで参加") })
            Tab(selected = tab == 1, onClick = { tab = 1; error = null }, text = { Text("家族を作る") })
        }
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = myName, onValueChange = { myName = it.take(20) },
            label = { Text("あなたの名前（例：ママ、あおい）") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        if (tab == 0) {
            OutlinedTextField(
                value = code, onValueChange = { code = it.uppercase().take(12) },
                label = { Text("招待コード（8文字）") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                modifier = Modifier.fillMaxWidth(),
            )
            Text("家族のだれかのアプリの「⚙ 設定」に出ています", fontSize = 12.sp, color = Ink.copy(alpha = 0.6f),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        } else {
            OutlinedTextField(
                value = groupName, onValueChange = { groupName = it.take(30) },
                label = { Text("家族の名前（例：たまご家）") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text("作ったあと、招待コードを家族に送って参加してもらいます", fontSize = 12.sp, color = Ink.copy(alpha = 0.6f),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        }
        error?.let { Text(it, color = Danger, modifier = Modifier.padding(top = 12.dp)) }
        Spacer(Modifier.height(20.dp))
        Button(
            enabled = !busy && myName.isNotBlank() && (tab == 1 || code.isNotBlank()),
            onClick = {
                busy = true; error = null
                scope.launch {
                    val err = if (tab == 0) Repo.join(context, code, myName)
                    else Repo.createGroup(context, groupName, myName)
                    busy = false
                    if (err == null) onDone() else error = err
                }
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
            else Text(if (tab == 0) "参加する" else "家族を作る", fontSize = 16.sp)
        }
    }
}

@Composable
fun SectionCard(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(title, fontWeight = FontWeight.Bold, color = Brand, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}
