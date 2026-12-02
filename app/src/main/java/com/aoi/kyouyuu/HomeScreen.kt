package com.aoi.kyouyuu

import android.Manifest
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun MainScreen(onSettings: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val feed by Repo.feed.collectAsState()
    val error by Repo.error.collectAsState()
    val refreshing by Repo.refreshing.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var confirmSos by remember { mutableStateOf(false) }
    val imeVisible = WindowInsets.isImeVisible

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && !Notifier.canNotify(context)) {
            permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Scaffold(
        containerColor = Cream,
        topBar = {
            TopAppBar(
                title = {
                    Text("🏠 " + (feed?.groupName ?: Prefs.groupName(context)), fontWeight = FontWeight.Bold,
                        maxLines = 1)
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Cream),
                actions = {
                    Box(
                        Modifier.padding(end = 4.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFFFFEBEE))
                            .combinedClickable(
                                onClick = { context.toast("SOSは長押しで送れます") },
                                onLongClick = { confirmSos = true },
                            ).padding(horizontal = 10.dp, vertical = 6.dp)
                    ) { Text("🆘", fontSize = 18.sp) }
                    IconButton(onClick = { Repo.requestRefresh(context) }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "更新")
                    }
                    IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, contentDescription = "設定") }
                },
            )
        },
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(Color.White)) {
                if (tab == 0) {
                    Composer(feed, Modifier.then(if (imeVisible) Modifier.imePadding() else Modifier))
                }
                if (!imeVisible) {
                    NavigationBar(containerColor = Color.White) {
                        val openCount = feed?.openItems?.size ?: 0
                        val tabs = listOf("💬" to "伝言", "🛒" to (if (openCount > 0) "買い物 $openCount" else "買い物"),
                            "🍚" to "今日", "📅" to "予定")
                        tabs.forEachIndexed { i, (icon, label) ->
                            NavigationBarItem(
                                selected = tab == i,
                                onClick = { tab = i },
                                icon = { Text(icon, fontSize = 20.sp) },
                                label = { Text(label) },
                            )
                        }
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
            Column(Modifier.fillMaxSize()) {
                error?.let { e ->
                    Text("⚠ $e", color = Danger, fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                            .background(Color(0xFFFFEBEE), RoundedCornerShape(8.dp)).padding(10.dp))
                }
                if (f == null) {
                    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
                        Text("読み込み中…", modifier = Modifier.padding(24.dp))
                    }
                } else when (tab) {
                    0 -> MessagesTab(f)
                    1 -> ShoppingTab(f)
                    2 -> TodayTab(f)
                    else -> CalendarTab(f)
                }
            }
        }
    }

    if (confirmSos) {
        AlertDialog(
            onDismissRequest = { confirmSos = false },
            title = { Text("🆘 SOSを送りますか？") },
            text = { Text("家族全員のスマホで、大きな音の通知が鳴ります。") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmSos = false
                        scope.launch {
                            val err = Repo.send(context, "sos", "SOS！すぐ連絡して", "🆘")
                            context.toast(err ?: "SOSを送りました")
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Danger),
                ) { Text("送る") }
            },
            dismissButton = { TextButton(onClick = { confirmSos = false }) { Text("やめる") } },
        )
    }
}

// ===================== 入力欄 =====================

@Composable
private fun Composer(feed: Feed?, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var showPoll by remember { mutableStateOf(false) }
    var photoMenu by remember { mutableStateOf(false) }
    var pendingPhoto by remember { mutableStateOf<Uri?>(null) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) pendingPhoto = uri
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) pendingPhoto = cameraUri
    }

    fun send(kind: String, body: String, emoji: String? = null) {
        if (sending || body.isBlank()) return
        sending = true
        scope.launch {
            val err = Repo.send(context, kind, body, emoji)
            sending = false
            if (err != null) context.toast(err) else if (kind == "text") text = ""
        }
    }

    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((i, p) in (feed?.presets ?: Kinds.defaultPresets).withIndex()) {
                Button(
                    onClick = { send(p.kind, p.label, p.emoji) },
                    enabled = !sending,
                    colors = if (i == 0) ButtonDefaults.buttonColors()
                    else ButtonDefaults.buttonColors(containerColor = Peach, contentColor = Ink),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) { Text("${p.emoji} ${p.label}", fontSize = 15.sp) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box {
                IconButton(onClick = { photoMenu = true }) { Text("📷", fontSize = 20.sp) }
                DropdownMenu(expanded = photoMenu, onDismissRequest = { photoMenu = false }) {
                    DropdownMenuItem(text = { Text("カメラで撮る") }, onClick = {
                        photoMenu = false
                        val u = Photos.cameraUri(context)
                        cameraUri = u
                        try { camera.launch(u) } catch (e: Exception) { context.toast("カメラを開けませんでした") }
                    })
                    DropdownMenuItem(text = { Text("写真を選ぶ") }, onClick = {
                        photoMenu = false
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    })
                }
            }
            IconButton(onClick = { showPoll = true }) { Text("🗳", fontSize = 20.sp) }
            OutlinedTextField(
                value = text, onValueChange = { text = it.take(500) },
                placeholder = { Text("伝言を書く") },
                modifier = Modifier.weight(1f),
                maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send("text", text) }),
            )
            IconButton(onClick = { send("text", text) }, enabled = !sending && text.isNotBlank()) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "送る", tint = Brand)
            }
        }
    }

    if (showPoll) PollDialog(onDismiss = { showPoll = false })

    pendingPhoto?.let { uri ->
        PhotoSendDialog(uri, initialCaption = text, onDismiss = { pendingPhoto = null }, onSent = {
            pendingPhoto = null
            text = ""
        })
    }
}

@Composable
private fun PhotoSendDialog(uri: Uri, initialCaption: String, onDismiss: () -> Unit, onSent: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var caption by remember { mutableStateOf(initialCaption) }
    var busy by remember { mutableStateOf(false) }
    val preview by produceState<Bitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            try {
                val o = BitmapFactory.Options().apply { inSampleSize = 4 }
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            } catch (e: Exception) { null }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("📷 写真を送る") },
        text = {
            Column {
                preview?.let {
                    Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(12.dp)))
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedTextField(value = caption, onValueChange = { caption = it.take(200) },
                    label = { Text("ひとこと（例：これでいい？）") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    val b64 = withContext(Dispatchers.IO) { try { Photos.encode(context, uri) } catch (e: Exception) { null } }
                    val err = if (b64 == null) "写真を読み込めませんでした"
                    else Repo.send(context, "photo", caption.ifBlank { "写真" }, "📷", photoB64 = b64)
                    busy = false
                    if (err != null) context.toast(err) else onSent()
                }
            }) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                else Text("送る")
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("やめる") } },
    )
}

@Composable
private fun PollDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var question by remember { mutableStateOf("今日なに食べたい？") }
    val options = remember { mutableStateListOf("", "", "") }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("🗳 みんなに聞く") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(value = question, onValueChange = { question = it.take(100) },
                    label = { Text("質問") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                options.forEachIndexed { i, o ->
                    OutlinedTextField(
                        value = o, onValueChange = { options[i] = it.take(40) },
                        label = { Text("選択肢 ${i + 1}") }, singleLine = true,
                        placeholder = { Text(listOf("カレー", "ハンバーグ", "おまかせ", "麺類", "魚", "鍋", "外食", "なんでも")[i % 8]) },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    )
                }
                if (options.size < 8) TextButton(onClick = { options.add("") }) { Text("＋ 選択肢を増やす") }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && question.isNotBlank() && options.count { it.isNotBlank() } >= 2,
                onClick = {
                    busy = true
                    scope.launch {
                        val err = Repo.send(context, "poll", question, "🗳", options = options.filter { it.isNotBlank() })
                        busy = false
                        if (err != null) context.toast(err) else onDismiss()
                    }
                },
            ) { Text("送る") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("やめる") } },
    )
}

// ===================== 伝言の一覧 =====================

@Composable
private fun MessagesTab(f: Feed) {
    if (f.messages.isEmpty()) {
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Text("まだ伝言はありません。\n下のボタンで送ってみましょう。\n\n家族を招待するには ⚙ 設定 から招待コードを送ってください。",
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp))
        }
        return
    }
    val list = remember(f) { f.messages.sortedWith(compareByDescending<Message> { it.pinned }.thenByDescending { it.id }) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(list, key = { it.id }) { m -> MessageCard(f, m) }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun MessageCard(f: Feed, m: Message) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mine = m.memberId == f.me
    val myReaction = m.reactionOf(f.me)
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var bigPhoto by remember { mutableStateOf(false) }

    fun act(block: suspend () -> String?) {
        scope.launch { block()?.let { context.toast(it) } }
    }

    val bg = when {
        m.kind == "sos" -> Color(0xFFFFEBEE)
        mine -> Color(0xFFFFF0E2)
        else -> Color.White
    }
    Box {
        Card(
            colors = CardDefaults.cardColors(containerColor = bg),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().combinedClickable(onClick = {}, onLongClick = { menu = true }),
        ) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(m.icon, fontSize = 22.sp)
                    Spacer(Modifier.width(8.dp))
                    Text(f.nameOf(m.memberId) + if (mine) "（自分）" else "", fontWeight = FontWeight.Bold, fontSize = 14.sp,
                        modifier = Modifier.weight(1f))
                    if (m.pinned) Text("📌 ", fontSize = 13.sp)
                    Text(TimeFmt.short(m.at), fontSize = 12.sp, color = Ink.copy(alpha = 0.6f))
                }
                Spacer(Modifier.height(6.dp))
                Text(m.body, fontSize = 18.sp, fontWeight = if (m.kind == "sos") FontWeight.Bold else FontWeight.Normal,
                    color = if (m.kind == "sos") Danger else Ink)

                if (m.kind == "shop" && f.openItems.isNotEmpty()) {
                    Text("買うもの：" + f.openItems.joinToString("、") { it.name }, fontSize = 13.sp,
                        color = Ink.copy(alpha = 0.8f), modifier = Modifier.padding(top = 4.dp))
                }

                if (m.hasPhoto) {
                    Spacer(Modifier.height(8.dp))
                    PhotoThumb(m.id, Modifier.fillMaxWidth().heightIn(max = 280.dp).clickable { bigPhoto = true })
                }

                if (m.kind == "poll" && m.options.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    val myVote = m.votes[f.me]
                    m.options.forEachIndexed { i, o ->
                        val voters = m.votes.filter { it.value == i }.keys.map { f.nameOf(it) }
                        val selected = myVote == i
                        OutlinedButton(
                            onClick = { act { Repo.vote(context, m.id, i) } },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            colors = if (selected) ButtonDefaults.outlinedButtonColors(containerColor = Peach)
                            else ButtonDefaults.outlinedButtonColors(),
                        ) {
                            Text((if (selected) "✅ " else "") + o, modifier = Modifier.weight(1f), fontSize = 15.sp)
                            Text(if (voters.isEmpty()) "" else "${voters.size}  " + voters.joinToString("・"), fontSize = 12.sp)
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                // 返事のまとめ
                val grouped = m.reactions.groupBy { it.r }
                if (grouped.isNotEmpty()) {
                    Text(grouped.entries.joinToString("  ") { (r, l) -> r + " " + l.joinToString("・") { f.nameOf(it.memberId) } },
                        fontSize = 12.sp, color = Ink.copy(alpha = 0.75f))
                }
                if (mine && m.kind != "sos") {
                    val waiting = f.members.filter { it.id != f.me && m.reactionOf(it.id) == null && m.votes[it.id] == null }
                    if (waiting.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("まだ：" + waiting.joinToString("・") { it.name }, fontSize = 12.sp,
                                color = Ink.copy(alpha = 0.6f), modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                act { Repo.nudge(context, m.id) ?: "もう一度お知らせしました" }
                            }) { Text("🔔 もう一度", fontSize = 13.sp) }
                        }
                    }
                } else if (!mine) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((r, label) in Kinds.reactions) {
                            FilterChip(
                                selected = myReaction == r,
                                onClick = { act { Repo.react(context, m.id, r) } },
                                label = { Text("$r $label", fontSize = 13.sp) },
                            )
                        }
                    }
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text(if (m.pinned) "📌 ピン留めを外す" else "📌 上に固定する") }, onClick = {
                menu = false; act { Repo.pin(context, m.id) }
            })
            if (mine) {
                DropdownMenuItem(text = { Text("🔔 もう一度お知らせ") }, onClick = {
                    menu = false; act { Repo.nudge(context, m.id) }
                })
                DropdownMenuItem(text = { Text("🗑 消す", color = Danger) }, onClick = { menu = false; confirmDelete = true })
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("この伝言を消しますか？") },
            text = { Text(m.body) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; act { Repo.delete(context, m.id) } }) { Text("消す") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("やめる") } },
        )
    }
    if (bigPhoto) {
        Dialog(onDismissRequest = { bigPhoto = false }) {
            Box(Modifier.fillMaxWidth().clickable { bigPhoto = false }) {
                PhotoThumb(m.id, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun PhotoThumb(id: Long, modifier: Modifier) {
    val context = LocalContext.current
    var tries by remember { mutableIntStateOf(0) }
    val bmp by produceState<Bitmap?>(null, id, tries) {
        value = withContext(Dispatchers.IO) {
            Repo.photoFile(context, id)?.let { f -> try { BitmapFactory.decodeFile(f.absolutePath) } catch (e: Exception) { null } }
        }
    }
    val b = bmp
    if (b != null) {
        Image(b.asImageBitmap(), contentDescription = "写真", contentScale = ContentScale.Fit,
            modifier = modifier.clip(RoundedCornerShape(12.dp)))
    } else {
        Box(
            Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(12.dp)).background(Peach)
                .clickable { tries++ },
            contentAlignment = Alignment.Center,
        ) { Text("📷 写真を読み込み中…（タップで再読み込み）", fontSize = 12.sp) }
    }
}
