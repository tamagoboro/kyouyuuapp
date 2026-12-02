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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    val snackbar = remember { SnackbarHostState() }
    var lastSeen by remember { mutableLongStateOf(Prefs.lastSeenMsg(context)) }
    var showGuide by remember { mutableStateOf(!Prefs.onboarded(context)) }
    LaunchedEffect(tab, feed) {
        val maxId = feed?.messages?.maxOfOrNull { it.id } ?: 0L
        if (tab == 0 && maxId > lastSeen) {
            lastSeen = maxId
            Prefs.setLastSeenMsg(context, maxId)
        }
    }
    val update by Updater.available.collectAsState()
    val dlProgress by Updater.progress.collectAsState()
    LaunchedEffect(Unit) { Updater.check(context) }
    val unread = feed?.let { f -> f.messages.count { it.id > lastSeen && it.memberId != f.me } } ?: 0

    fun onSent(id: Long, kind: String, body: String) {
        if (id <= 0) return
        scope.launch {
            val timer = launch { delay(5000); snackbar.currentSnackbarData?.dismiss() }
            val r = snackbar.showSnackbar("「$body」を送りました", actionLabel = "取り消す",
                duration = SnackbarDuration.Indefinite)
            timer.cancel()
            if (r == SnackbarResult.ActionPerformed) {
                context.toast(Repo.undoSend(context, id, kind) ?: "取り消しました")
            }
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && !Notifier.canNotify(context)) {
            permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Scaffold(
        containerColor = Cream,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Text("🏠 " + (feed?.groupName ?: Prefs.groupName(context)), fontWeight = FontWeight.Bold,
                        maxLines = 1)
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Cream),
                actions = {
                    Box(
                        Modifier.padding(end = 4.dp).clip(RoundedCornerShape(10.dp)).background(ErrorBg)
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
            Column(Modifier.fillMaxWidth().background(Paper)) {
                if (tab == 0) {
                    Composer(feed, Modifier.then(if (imeVisible) Modifier.imePadding() else Modifier), onSent = ::onSent)
                }
                if (!imeVisible) {
                    NavigationBar(containerColor = Paper) {
                        val openCount = feed?.openItems?.size ?: 0
                        val tabs = listOf("💬" to "伝言", "🛒" to (if (openCount > 0) "買い物 $openCount" else "買い物"),
                            "🍚" to "今日", "📅" to "予定")
                        tabs.forEachIndexed { i, (icon, label) ->
                            NavigationBarItem(
                                selected = tab == i,
                                onClick = { tab = i },
                                icon = {
                                    if (i == 0 && unread > 0 && tab != 0) {
                                        BadgedBox(badge = { Badge { Text(if (unread > 99) "99+" else unread.toString()) } }) {
                                            Text(icon, fontSize = 20.sp)
                                        }
                                    } else Text(icon, fontSize = 20.sp)
                                },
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
                update?.let { u ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                            .background(Peach, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(if (dlProgress != null) "ダウンロード中… ${dlProgress}%" else "🎉 新しい版があります（#${u.build}）",
                            fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Button(enabled = dlProgress == null, onClick = {
                            if (!Updater.canInstall(context)) {
                                context.toast("「この提供元のアプリを許可」をオンにして、もう一度押してください")
                                Updater.openInstallPermission(context)
                            } else scope.launch { Updater.downloadAndInstall(context, u)?.let { context.toast(it) } }
                        }) { Text("更新する") }
                    }
                }
                error?.let { e ->
                    Text("⚠ $e", color = Danger, fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                            .background(ErrorBg, RoundedCornerShape(8.dp)).padding(10.dp))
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

    if (showGuide && feed != null) {
        GuideDialog(feed!!, onClose = {
            showGuide = false
            Prefs.setOnboarded(context, true)
        }, onOpenSettings = {
            showGuide = false
            Prefs.setOnboarded(context, true)
            onSettings()
        })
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
private fun Composer(feed: Feed?, modifier: Modifier, onSent: (Long, String, String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var text by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var showPoll by remember { mutableStateOf(false) }
    var plusMenu by remember { mutableStateOf(false) }
    var pendingPhoto by remember { mutableStateOf<Uri?>(null) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) pendingPhoto = uri
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) pendingPhoto = cameraUri
    }
    val voice = rememberVoiceInput { said -> text = (if (text.isBlank()) "" else "$text ") + said }

    fun send(kind: String, body: String, emoji: String? = null) {
        if (sending || body.isBlank()) return
        sending = true
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        scope.launch {
            val err = Repo.send(context, kind, body, emoji)
            sending = false
            if (err != null) {
                context.toast(err)
            } else {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                if (kind == "text") text = ""
                onSent(Repo.lastSentId, kind, body)
            }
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
                IconButton(onClick = { plusMenu = true }) { Icon(Icons.Filled.Add, contentDescription = "写真・投票") }
                DropdownMenu(expanded = plusMenu, onDismissRequest = { plusMenu = false }) {
                    DropdownMenuItem(text = { Text("📷 カメラで撮る") }, onClick = {
                        plusMenu = false
                        val u = Photos.cameraUri(context)
                        cameraUri = u
                        try { camera.launch(u) } catch (e: Exception) { context.toast("カメラを開けませんでした") }
                    })
                    DropdownMenuItem(text = { Text("🖼 写真を選ぶ") }, onClick = {
                        plusMenu = false
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    })
                    DropdownMenuItem(text = { Text("🗳 みんなに聞く（投票）") }, onClick = {
                        plusMenu = false
                        showPoll = true
                    })
                }
            }
            OutlinedTextField(
                value = text, onValueChange = { text = it.take(500) },
                placeholder = { Text("伝言を書く") },
                modifier = Modifier.weight(1f),
                maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send("text", text) }),
            )
            if (text.isBlank()) {
                IconButton(onClick = voice) { Icon(Icons.Filled.Mic, contentDescription = "声で入力", tint = Brand) }
            } else {
                IconButton(onClick = { send("text", text) }, enabled = !sending) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "送る", tint = Brand)
                }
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

/** 🎤 声で入力。結果の文字を onText に渡す。押したときに呼ぶ関数を返す */
@Composable
fun rememberVoiceInput(onText: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val list = r.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
        list?.firstOrNull()?.takeIf { it.isNotBlank() }?.let(onText)
    }
    return {
        val i = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "ja-JP")
            .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "話してください")
        try { launcher.launch(i) } catch (e: Exception) { context.toast("このスマホでは声の入力が使えません") }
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
        m.kind == "sos" -> ErrorBg
        mine -> MineBg
        else -> Paper
    }
    Box {
        Card(
            colors = CardDefaults.cardColors(containerColor = bg),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().combinedClickable(onClick = {}, onLongClick = { menu = true }),
        ) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(m.memberId, f.nameOf(m.memberId))
                    Spacer(Modifier.width(8.dp))
                    Text(m.icon, fontSize = 18.sp)
                    Spacer(Modifier.width(4.dp))
                    Text(f.nameOf(m.memberId) + if (mine) "（自分）" else "", fontWeight = FontWeight.Bold, fontSize = 14.sp,
                        color = MemberLook.color(m.memberId), modifier = Modifier.weight(1f))
                    if (m.pinned) Text("📌 ", fontSize = 13.sp)
                    Text(TimeFmt.short(m.at), fontSize = 12.sp, color = Ink.copy(alpha = 0.6f))
                    IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "メニュー", tint = Ink.copy(alpha = 0.5f))
                    }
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

// ===================== はじめての案内 =====================

@Composable
private fun GuideDialog(f: Feed, onClose: () -> Unit, onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val joined = Prefs.joinedByCode(context)
    val code = formatInvite(f.inviteCode)
    var step by remember { mutableIntStateOf(0) }
    var widgetAsked by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = {},
        title = { Text("はじめに（${step + 1}/3）") },
        text = {
            Column {
                when (step) {
                    0 -> if (joined) {
                        Text("✅ 「${f.groupName}」に参加できました！", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("ほかの家族も招待したいときは、⚙設定の招待コードを送ってください。", fontSize = 14.sp)
                    } else {
                        Text("👨‍👩‍👧 家族を招待しよう", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("このコードを家族に送ります。家族はアプリを入れて「招待コードで参加」に入れるだけです。", fontSize = 14.sp)
                        Text(code, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp,
                            modifier = Modifier.padding(vertical = 8.dp))
                        Button(onClick = {
                            val msg = "「おうち伝言板」に参加してね！\n招待コード：$code"
                            val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(android.content.Intent.EXTRA_TEXT, msg)
                            context.startActivity(android.content.Intent.createChooser(i, "招待コードを送る"))
                        }) { Text("招待コードを送る") }
                    }
                    1 -> {
                        Text("📱 ウィジェットを置こう", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("ホーム画面から、アプリを開かずに「今から帰る」を送ったり伝言を見たりできます。", fontSize = 14.sp)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = {
                            widgetAsked = true
                            if (!Widgets.requestPin(context, FamilyWidget::class.java)) {
                                context.toast("ホーム画面を長押し →「ウィジェット」→「おうち伝言板」から置いてください")
                            }
                        }) { Text("ホーム画面に置く") }
                        if (widgetAsked) Text("出てきた画面で「追加」を押してください", fontSize = 12.sp,
                            color = Ink.copy(alpha = 0.6f), modifier = Modifier.padding(top = 4.dp))
                        Text("小さい「今から帰る」ボタンや、家族の今どこだけのウィジェットもあります", fontSize = 12.sp,
                            color = Ink.copy(alpha = 0.6f), modifier = Modifier.padding(top = 6.dp))
                    }
                    else -> {
                        Text("📍 場所を登録しよう", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("家や学校・会社を登録すると、1時間に1回「🏠家」のように自動で家族に表示されます。家にいるときに登録するのがかんたんです。",
                            fontSize = 14.sp)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = onOpenSettings) { Text("場所を登録する（設定を開く）") }
                    }
                }
            }
        },
        confirmButton = {
            if (step < 2) Button(onClick = { step++ }) { Text("次へ") }
            else Button(onClick = onClose) { Text("はじめる") }
        },
        dismissButton = {
            Row {
                if (step > 0) TextButton(onClick = { step-- }) { Text("戻る") }
                TextButton(onClick = onClose) { Text("あとで") }
            }
        },
    )
}
