package com.aoi.kyouyuu

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private val presetKinds = listOf(
    "text" to "ふつう",
    "home" to "帰る（今どこ→帰宅中）",
    "meal" to "ご飯いる（ご飯表に入る）",
    "nomeal" to "ご飯いらない（ご飯表に入る）",
    "late" to "遅くなる",
)

@SuppressLint("BatteryLife")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onLeft: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val feed by Repo.feed.collectAsState()
    var alwaysOn by remember { mutableStateOf(Prefs.alwaysOn(context)) }
    var eventReminder by remember { mutableStateOf(Prefs.eventReminder(context)) }
    var name by remember { mutableStateOf(feed?.myName ?: "") }
    var confirmLeave by remember { mutableStateOf(false) }
    var addRoutine by remember { mutableStateOf(false) }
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
            Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SectionCard("家族を招待する") {
                Text("招待コード", fontSize = 12.sp)
                Text(code.ifEmpty { "読み込み中…" }, fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text("家族はアプリを入れて「招待コードで参加」にこのコードを入れます", fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                Button(onClick = {
                    val msg = "「おうち伝言板」に参加してね！\n招待コード：$code"
                    val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, msg)
                    context.startActivity(Intent.createChooser(i, "招待コードを送る"))
                }, enabled = code.isNotEmpty()) { Text("招待コードを送る") }
                val members = feed?.members ?: emptyList()
                if (members.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text("参加している家族：" + members.joinToString("・") { it.name }, fontSize = 13.sp)
                }
            }

            SectionCard("自分の名前") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = name, onValueChange = { name = it.take(20) }, singleLine = true,
                        modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        scope.launch { context.toast(Repo.rename(context, name) ?: "名前を変えました") }
                    }, enabled = name.isNotBlank()) { Text("保存") }
                }
            }

            feed?.let { f -> PresetEditor(f) }

            SectionCard("⏰ 毎日のくり返し") {
                Text("決まった時刻に、家族全員のスマホにお知らせが出ます", fontSize = 12.sp)
                val routines = feed?.routines ?: emptyList()
                if (routines.isEmpty()) {
                    Text("まだありません（例：毎朝7:00「今日のご飯いる？」）", fontSize = 13.sp,
                        color = Ink.copy(alpha = 0.6f), modifier = Modifier.padding(vertical = 6.dp))
                }
                for (r in routines) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${r.daysLabel()} ${r.hhmm}", fontSize = 12.sp, color = Brand, fontWeight = FontWeight.Bold)
                            Text("${r.icon} ${r.question}", fontSize = 15.sp)
                            if (r.answers.isNotEmpty()) Text("答え：" + r.answers.joinToString(" / "), fontSize = 12.sp,
                                color = Ink.copy(alpha = 0.6f))
                        }
                        IconButton(onClick = {
                            scope.launch { Repo.routineDelete(context, r.id)?.let { context.toast(it) } }
                        }) { Icon(Icons.Filled.Close, contentDescription = "消す", tint = Ink.copy(alpha = 0.4f)) }
                    }
                }
                OutlinedButton(onClick = { addRoutine = true }) { Text("＋ くり返しを追加") }
            }

            GoogleCalendarSection()

            SectionCard("通知") {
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
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("前の日の夜8時に「明日の予定」", fontWeight = FontWeight.Bold)
                        Text("この端末だけの設定です", fontSize = 12.sp)
                    }
                    Switch(checked = eventReminder, onCheckedChange = {
                        eventReminder = it
                        Prefs.setEventReminder(context, it)
                        Alarms.schedule(context)
                    })
                }
                val pm = context.getSystemService(PowerManager::class.java)
                if (pm != null && !pm.isIgnoringBatteryOptimizations(context.packageName)) {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text("スマホの省電力で通知が遅れることがあります。下のボタンで「制限しない」にすると安定します。", fontSize = 12.sp)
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

            SectionCard("その他") {
                Text("ホーム画面を長押し →「ウィジェット」→「おうち伝言板」で、ウィジェットを置けます。ボタンには定型ボタンの1・2番目が出ます", fontSize = 13.sp)
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                TextButton(onClick = { confirmLeave = true }) { Text("この家族から抜ける", color = Danger) }
                Text("バージョン ${BuildConfig.VERSION_NAME}", fontSize = 12.sp, color = Ink.copy(alpha = 0.5f))
            }
        }
    }

    if (addRoutine) RoutineDialog(onDismiss = { addRoutine = false })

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
                        if (err != null) context.toast(err) else onLeft()
                    }
                }) { Text("抜ける") }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("やめる") } },
        )
    }
}

@Composable
private fun PresetEditor(f: Feed) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val list = remember(f.presets) { mutableStateListOf<Preset>().apply { addAll(f.presets) } }
    var busy by remember { mutableStateOf(false) }

    SectionCard("🔘 定型ボタン（家族みんな共通）") {
        Text("左の絵文字と文字を変えられます。↑↓で並び替え", fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
        list.forEachIndexed { i, p ->
            var kindMenu by remember(i) { mutableStateOf(false) }
            Column(Modifier.padding(vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = p.emoji, onValueChange = { list[i] = p.copy(emoji = it.take(4)) },
                        singleLine = true, modifier = Modifier.width(64.dp))
                    Spacer(Modifier.width(6.dp))
                    OutlinedTextField(value = p.label, onValueChange = { list[i] = p.copy(label = it.take(20)) },
                        singleLine = true, modifier = Modifier.weight(1f))
                    Column {
                        IconButton(onClick = { if (i > 0) { val x = list.removeAt(i); list.add(i - 1, x) } },
                            modifier = Modifier.size(28.dp)) { Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "上へ") }
                        IconButton(onClick = { if (i < list.size - 1) { val x = list.removeAt(i); list.add(i + 1, x) } },
                            modifier = Modifier.size(28.dp)) { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "下へ") }
                    }
                    IconButton(onClick = { list.removeAt(i) }) {
                        Icon(Icons.Filled.Close, contentDescription = "消す", tint = Ink.copy(alpha = 0.4f))
                    }
                }
                Box {
                    TextButton(onClick = { kindMenu = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text("種類：" + (presetKinds.firstOrNull { it.first == p.kind }?.second ?: "ふつう"), fontSize = 12.sp)
                    }
                    DropdownMenu(expanded = kindMenu, onDismissRequest = { kindMenu = false }) {
                        for ((k, label) in presetKinds) {
                            DropdownMenuItem(text = { Text(label) }, onClick = { list[i] = p.copy(kind = k); kindMenu = false })
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (list.size < 12) OutlinedButton(onClick = { list.add(Preset("text", "💬", "")) }) { Text("＋ 追加") }
            OutlinedButton(onClick = {
                list.clear(); list.addAll(listOf(
                    Preset("home", "🏠", "今から帰る"), Preset("text", "🚉", "駅に着いた"),
                    Preset("text", "🚗", "迎えに来て"), Preset("text", "🛁", "お風呂わかして"),
                    Preset("meal", "🍚", "ご飯いる"), Preset("nomeal", "🙅", "ご飯いらない"),
                    Preset("late", "🌙", "遅くなる"),
                ))
            }) { Text("おすすめを入れる") }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !busy && list.any { it.label.isNotBlank() }, onClick = {
                busy = true
                scope.launch {
                    val err = Repo.setPresets(context, list.filter { it.label.isNotBlank() })
                    busy = false
                    context.toast(err ?: "ボタンを保存しました")
                }
            }) { Text("保存") }
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    val err = Repo.setPresets(context, null)
                    busy = false
                    context.toast(err ?: "最初のボタンに戻しました")
                }
            }) { Text("最初に戻す") }
        }
    }
}

private data class RoutineTemplate(val emoji: String, val question: String, val kind: String, val answers: List<String>)

private val routineTemplates = listOf(
    RoutineTemplate("🍚", "今日のご飯いる？", "meal_ask", emptyList()),
    RoutineTemplate("🕐", "今日は何時に帰る？", "ask", listOf("18時ごろ", "20時ごろ", "もっと遅い")),
    RoutineTemplate("🍱", "明日お弁当いる？", "ask", listOf("いる", "いらない")),
    RoutineTemplate("🍞", "明日の朝ご飯いる？", "ask", listOf("いる", "いらない")),
    RoutineTemplate("🧺", "洗濯物ある？", "ask", listOf("ある", "ない")),
    RoutineTemplate("🛁", "お風呂どうする？", "ask", listOf("先に入る", "あとで", "今日は入らない")),
    RoutineTemplate("🗑", "ゴミ出しした？", "ask", listOf("した", "まだ", "おねがい")),
    RoutineTemplate("💊", "お薬飲んだ？", "ask", listOf("飲んだ", "まだ")),
    RoutineTemplate("📚", "宿題終わった？", "ask", listOf("終わった", "まだ")),
    RoutineTemplate("😴", "もう寝る？", "ask", listOf("寝る", "まだ起きてる")),
    RoutineTemplate("⏰", "お知らせだけ（答えなし）", "text", emptyList()),
    RoutineTemplate("✏️", "自分で作る", "ask", listOf("", "", "")),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoutineDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var time by remember { mutableStateOf("07:00") }
    var days by remember { mutableIntStateOf(127) }
    var kind by remember { mutableStateOf("meal_ask") }
    var question by remember { mutableStateOf("今日のご飯いる？") }
    val answers = remember { mutableStateListOf("", "", "") }
    var picked by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val norm = time.trim().let { if (Regex("^[0-9]:[0-5][0-9]$").matches(it)) "0$it" else it }
    val timeOk = Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$").matches(norm)
    val names = listOf("月", "火", "水", "木", "金", "土", "日")

    fun pick(i: Int) {
        val t = routineTemplates[i]
        picked = i
        kind = t.kind
        question = if (t.question.startsWith("お知らせだけ") || t.question == "自分で作る") "" else t.question
        for (j in 0 until 3) answers[j] = t.answers.getOrElse(j) { "" }
    }

    val cleanAnswers = answers.map { it.replace("|", "").trim() }.filter { it.isNotEmpty() }
    val body = if (kind == "ask" && cleanAnswers.isNotEmpty())
        (listOf(question.replace("|", "").trim()) + cleanAnswers).joinToString("|")
    else question.replace("|", "").trim()

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("⏰ くり返しを追加") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("なにを聞く？", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    routineTemplates.forEachIndexed { i, t ->
                        FilterChip(selected = picked == i, onClick = { pick(i) },
                            label = { Text(t.emoji + " " + t.question, fontSize = 12.sp) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = question, onValueChange = { question = it.take(60) },
                    label = { Text(if (kind == "text") "お知らせの文" else "質問") }, modifier = Modifier.fillMaxWidth())
                when (kind) {
                    "meal_ask" -> Text("答え：🍚いる / 🙅いらない / 🌙遅くなる（「今日」タブのご飯表に入ります）",
                        fontSize = 12.sp, color = Ink.copy(alpha = 0.7f), modifier = Modifier.padding(top = 4.dp))
                    "ask" -> {
                        Text("答えボタン（3つまで。押すと家族に伝わります）", fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                        for (j in 0 until 3) {
                            OutlinedTextField(value = answers[j], onValueChange = { answers[j] = it.take(12) },
                                singleLine = true, label = { Text("答え ${j + 1}") },
                                modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = time, onValueChange = { time = it.take(5) }, singleLine = true,
                    label = { Text("時刻（例 07:00）") }, isError = !timeOk, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Text("曜日", fontSize = 12.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    names.forEachIndexed { i, n ->
                        val on = ((days shr i) and 1) == 1
                        FilterChip(selected = on, onClick = { days = days xor (1 shl i) }, label = { Text(n) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { days = 127 }) { Text("毎日") }
                    TextButton(onClick = { days = 31 }) { Text("平日") }
                    TextButton(onClick = { days = 96 }) { Text("土日") }
                }
                Text("家族全員のスマホに出ます", fontSize = 11.sp, color = Ink.copy(alpha = 0.5f))
            }
        },
        confirmButton = {
            Button(enabled = !busy && timeOk && days != 0 && question.isNotBlank() && body.length <= 100, onClick = {
                busy = true
                scope.launch {
                    val err = Repo.routineAdd(context, norm, days, if (kind == "meal_ask") "meal_ask" else "text", body)
                    busy = false
                    if (err != null) context.toast(err) else onDismiss()
                }
            }) { Text("追加") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("やめる") } },
    )
}

@Composable
private fun GoogleCalendarSection() {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(GCal.hasPermission(context)) }
    var selected by remember { mutableStateOf(Prefs.gcalIds(context)) }
    val calendars = remember(granted) { GCal.calendars(context) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { ok ->
        granted = ok
        if (!ok) context.toast("カレンダーを読む許可がありません")
    }

    fun save(ids: Set<Long>) {
        selected = ids
        Prefs.setGcalIds(context, ids)
        Repo.gcalTick.value = Repo.gcalTick.value + 1
        Alarms.schedule(context)
    }

    SectionCard("📅 Googleカレンダー（自分だけ）") {
        Text("スマホに入っているGoogleアカウントのカレンダーを、予定タブと「今日」に表示します。家族には送りません。",
            fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        if (!granted) {
            Button(onClick = { launcher.launch(android.Manifest.permission.READ_CALENDAR) }) {
                Text("Googleカレンダーとつなぐ")
            }
            return@SectionCard
        }
        if (calendars.isEmpty()) {
            Text("カレンダーが見つかりません。スマホの設定 →「パスワードとアカウント」でGoogleアカウントの「カレンダー」の同期をオンにしてください。",
                fontSize = 13.sp)
            return@SectionCard
        }
        Text("表示するカレンダーを選んでください", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        var lastAccount = ""
        for (cal in calendars) {
            if (cal.account != lastAccount) {
                lastAccount = cal.account
                Text((if (cal.isGoogle) "👤 " else "📱 ") + cal.account, fontSize = 12.sp, color = Brand,
                    modifier = Modifier.padding(top = 8.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = selected.contains(cal.id), onCheckedChange = { on ->
                    save(if (on) selected + cal.id else selected - cal.id)
                })
                ColorDot(cal.color)
                Text(cal.name, fontSize = 15.sp, modifier = Modifier.weight(1f))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { save(calendars.filter { it.isGoogle }.map { it.id }.toSet()) }) { Text("Googleを全部") }
            TextButton(onClick = { save(emptySet()) }) { Text("全部外す") }
        }
    }
}
