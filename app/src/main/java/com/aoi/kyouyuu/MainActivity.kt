package com.aoi.kyouyuu

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private val Brand = Color(0xFFE07A3F)
private val Cream = Color(0xFFFFF8EF)
private val Ink = Color(0xFF3E2C1C)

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
                    secondaryContainer = Color(0xFFFFE3CF),
                    onSecondaryContainer = Ink,
                    background = Cream,
                    surface = Cream,
                    onSurface = Ink,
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
        else -> HomeScreen(onSettings = { showSettings = true })
    }
}

// ===================== 最初の画面 =====================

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
        error?.let {
            Text(it, color = Color(0xFFC62828), modifier = Modifier.padding(top = 12.dp))
        }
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
            if (busy) CircularProgressIndicator(Modifier.width(22.dp), color = Color.White, strokeWidth = 2.dp)
            else Text(if (tab == 0) "参加する" else "家族を作る", fontSize = 16.sp)
        }
    }
}

// ===================== ホーム =====================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(onSettings: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val feed by Repo.feed.collectAsState()
    val error by Repo.error.collectAsState()
    val refreshing by Repo.refreshing.collectAsState()
    var text by remember { mutableStateOf("") }
    var buyMode by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<Message?>(null) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && !Notifier.canNotify(context)) {
            permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun send(kind: String, body: String) {
        if (sending || body.isBlank()) return
        sending = true
        scope.launch {
            val err = Repo.post(context, kind, body)
            sending = false
            if (err != null) Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
            else if (kind == "text" || kind == "buy") { text = ""; buyMode = false }
        }
    }

    Scaffold(
        containerColor = Cream,
        topBar = {
            TopAppBar(
                title = { Text("🏠 " + (feed?.groupName ?: Prefs.groupName(context)), fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Cream),
                actions = {
                    IconButton(onClick = { Repo.requestRefresh(context) }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "更新")
                    }
                    IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, contentDescription = "設定") }
                },
            )
        },
        bottomBar = {
            Column(
                Modifier.fillMaxWidth().background(Color.White).navigationBarsPadding().imePadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (p in Kinds.presets) {
                        val main = p.kind == "home"
                        Button(
                            onClick = { send(p.kind, p.label) },
                            enabled = !sending,
                            colors = if (main) ButtonDefaults.buttonColors()
                            else ButtonDefaults.buttonColors(containerColor = Color(0xFFFFE3CF), contentColor = Ink),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        ) { Text("${p.emoji} ${p.label}", fontSize = 15.sp) }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(selected = buyMode, onClick = { buyMode = !buyMode }, label = { Text("🛒買い物") })
                    Spacer(Modifier.width(6.dp))
                    OutlinedTextField(
                        value = text, onValueChange = { text = it.take(500) },
                        placeholder = { Text(if (buyMode) "牛乳買ってきて" else "伝言を書く") },
                        modifier = Modifier.weight(1f),
                        maxLines = 3,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                            onSend = { send(if (buyMode) "buy" else "text", text) }
                        ),
                    )
                    IconButton(onClick = { send(if (buyMode) "buy" else "text", text) }, enabled = !sending && text.isNotBlank()) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "送る", tint = Brand)
                    }
                }
            }
        },
    ) { pad ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { Repo.requestRefresh(context) },
            modifier = Modifier.fillMaxSize().padding(pad),
        ) {
            val f = feed
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                error?.let { e ->
                    item {
                        Text("⚠ $e", color = Color(0xFFC62828), fontSize = 13.sp,
                            modifier = Modifier.fillMaxWidth().background(Color(0xFFFFEBEE), RoundedCornerShape(8.dp)).padding(10.dp))
                    }
                }
                if (f == null) {
                    item { Text("読み込み中…", modifier = Modifier.padding(24.dp)) }
                } else if (f.messages.isEmpty()) {
                    item {
                        Text("まだ伝言はありません。\n下のボタンで送ってみましょう。\n\n家族を招待するには ⚙ 設定 から招待コードを送ってください。",
                            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp))
                    }
                } else {
                    items(f.messages, key = { it.id }) { m ->
                        MessageCard(
                            f, m,
                            onAck = {
                                scope.launch {
                                    Repo.ack(context, m.id)?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
                                }
                            },
                            onLongPress = { if (m.memberId == f.me) deleteTarget = m },
                        )
                    }
                }
            }
        }
    }

    deleteTarget?.let { m ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("この伝言を消しますか？") },
            text = { Text(m.body) },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    scope.launch { Repo.delete(context, m.id)?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() } }
                }) { Text("消す") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("やめる") } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageCard(f: Feed, m: Message, onAck: () -> Unit, onLongPress: () -> Unit) {
    val mine = m.memberId == f.me
    val iAcked = m.acks.contains(f.me)
    val ackNames = f.ackNames(m)
    Card(
        colors = CardDefaults.cardColors(containerColor = if (mine) Color(0xFFFFF0E2) else Color.White),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = {}, onLongClick = onLongPress),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Kinds.emoji(m.kind), fontSize = 22.sp)
                Spacer(Modifier.width(8.dp))
                Text(f.nameOf(m.memberId) + if (mine) "（自分）" else "", fontWeight = FontWeight.Bold, fontSize = 14.sp,
                    modifier = Modifier.weight(1f))
                Text(TimeFmt.short(m.at), fontSize = 12.sp, color = Ink.copy(alpha = 0.6f))
            }
            Spacer(Modifier.height(6.dp))
            Text(m.body, fontSize = 18.sp)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (ackNames.isEmpty()) "" else "👍 " + ackNames.joinToString("・") + " が了解",
                    fontSize = 12.sp, color = Ink.copy(alpha = 0.7f), modifier = Modifier.weight(1f),
                )
                if (!mine) {
                    if (iAcked) {
                        OutlinedButton(onClick = onAck, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                            Text("👍 了解済み", fontSize = 13.sp)
                        }
                    } else {
                        FilledTonalButton(onClick = onAck, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                            Text("👍 了解", fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }
}

// ===================== 設定 =====================

@SuppressLint("BatteryLife")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(onBack: () -> Unit, onLeft: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val feed by Repo.feed.collectAsState()
    var alwaysOn by remember { mutableStateOf(Prefs.alwaysOn(context)) }
    var name by remember { mutableStateOf(feed?.nameOf(feed?.me) ?: "") }
    var confirmLeave by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)

    val code = formatInvite(feed?.inviteCode ?: "")

    Scaffold(
        containerColor = Cream,
        topBar = {
            TopAppBar(
                title = { Text("設定") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Cream),
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Section("家族を招待する") {
                Text("招待コード", fontSize = 12.sp)
                Text(code.ifEmpty { "読み込み中…" }, fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text("家族はアプリを入れて「招待コードで参加」にこのコードを入れます", fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                Button(onClick = {
                    val msg = "「おうち伝言板」に参加してね！\n招待コード：$code\n\nアプリはここから：\nhttps://github.com/tamagoboro/kyouyuuapp/releases/latest"
                    val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, msg)
                    context.startActivity(Intent.createChooser(i, "招待コードを送る"))
                }, enabled = code.isNotEmpty()) { Text("招待コードを送る") }
                val members = feed?.members ?: emptyList()
                if (members.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text("参加している家族：" + members.joinToString("・") { it.name }, fontSize = 13.sp)
                }
            }

            Section("自分の名前") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = name, onValueChange = { name = it.take(20) }, singleLine = true,
                        modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        scope.launch {
                            val err = Repo.rename(context, name)
                            Toast.makeText(context, err ?: "名前を変えました", Toast.LENGTH_SHORT).show()
                        }
                    }, enabled = name.isNotBlank()) { Text("保存") }
                }
            }

            Section("常時受信") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("アプリを閉じていてもすぐ受け取る", fontWeight = FontWeight.Bold)
                        Text(
                            "オン：伝言が来たらすぐ通知とウィジェットが変わります（通知欄に小さな表示が常に出ます）\n" +
                                "オフ：15分おきに更新します。🔄ボタンを押せばすぐ最新になります",
                            fontSize = 12.sp,
                        )
                    }
                    Switch(checked = alwaysOn, onCheckedChange = {
                        alwaysOn = it
                        Prefs.setAlwaysOn(context, it)
                        if (it) SyncService.startIfEnabled(context) else SyncService.stop(context)
                    })
                }
                val pm = context.getSystemService(PowerManager::class.java)
                if (alwaysOn && pm != null && !pm.isIgnoringBatteryOptimizations(context.packageName)) {
                    Spacer(Modifier.height(6.dp))
                    Text("スマホが省電力で接続を切ることがあります。下のボタンで「制限しない」にすると安定します。", fontSize = 12.sp)
                    OutlinedButton(onClick = {
                        try {
                            context.startActivity(
                                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + context.packageName))
                            )
                        } catch (e: Exception) {
                            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        }
                    }) { Text("電池の最適化を外す") }
                }
            }

            Section("その他") {
                Text("ホーム画面を長押し →「ウィジェット」→「おうち伝言板」で、ウィジェットを置けます", fontSize = 13.sp)
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                TextButton(onClick = { confirmLeave = true }) {
                    Text("この家族から抜ける", color = Color(0xFFC62828))
                }
                Text("バージョン ${BuildConfig.VERSION_NAME}", fontSize = 12.sp, color = Ink.copy(alpha = 0.5f))
            }
        }
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("家族から抜けますか？") },
            text = { Text("この端末は家族の伝言を受け取らなくなります。招待コードを入れればまた参加できます。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLeave = false
                    scope.launch {
                        val err = Repo.leave(context)
                        if (err != null) Toast.makeText(context, err, Toast.LENGTH_SHORT).show() else onLeft()
                    }
                }) { Text("抜ける") }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("やめる") } },
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(title, fontWeight = FontWeight.Bold, color = Brand, fontSize = 14.sp)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}
