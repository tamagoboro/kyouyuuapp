package com.aoi.kyouyuu

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@Composable
fun rememberCalEntries(f: Feed): List<CalEntry> {
    val context = LocalContext.current
    val tick by Repo.gcalTick.collectAsState()
    val fallback = remember(f) {
        f.upcomingEvents().map { (d, e) ->
            CalEntry(d, e.time, (if (e.yearly) "🎂 " else "") + e.title,
                "${f.nameOf(e.by)} が追加" + if (e.yearly) "・毎年" else "", null, e)
        }
    }
    val list by produceState(fallback, f, tick) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { GCal.merged(context, f) }
    }
    return list
}

@Composable
private fun rememberAct(): (suspend () -> String?) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return { block -> scope.launch { block()?.let { context.toast(it) } } }
}

// ===================== 買い物 =====================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShoppingTab(f: Feed) {
    val context = LocalContext.current
    val act = rememberAct()
    var name by remember { mutableStateOf("") }
    var hist by remember { mutableStateOf(Prefs.itemHistory(context)) }
    val voice = rememberVoiceInput { said -> name = (if (name.isBlank()) "" else "$name、") + said }

    /** 「牛乳、卵 パン」→ 3つに分けて追加 */
    fun addAll(raw: String) {
        val names = raw.split(Regex("[、,，・\\n　 ]+"))
            .map { it.trim().removeSuffix("買ってきて").removeSuffix("を").trim() }
            .filter { it.isNotEmpty() }.distinct().take(20)
        if (names.isEmpty()) return
        Prefs.addItemHistory(context, names)
        hist = Prefs.itemHistory(context)
        act {
            var err: String? = null
            for (n in names) err = Repo.itemAdd(context, n) ?: err
            err ?: if (names.size > 1) "${names.size}こ追加しました" else null
        }
    }

    fun add() {
        val n = name.trim()
        if (n.isEmpty()) return
        name = ""
        addAll(n)
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(200) },
                    placeholder = { Text("牛乳、卵、パン（まとめてOK）") }, singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = voice) {
                            Icon(androidx.compose.material.icons.Icons.Filled.Mic, contentDescription = "声で入力", tint = Brand)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { add() }),
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = { add() }, enabled = name.isNotBlank()) { Text("追加") }
            }
        }
        val openNames = f.items.filter { !it.done }.map { it.name }.toSet()
        val suggestions = hist.entries.sortedByDescending { it.value }.map { it.key }.filter { it !in openNames }.take(12)
        if (suggestions.isNotEmpty()) {
            item {
                Text("よく買うもの（タップで追加）", fontSize = 12.sp, color = Ink.copy(alpha = 0.6f))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (s in suggestions) SuggestionChip(onClick = { addAll(s) }, label = { Text(s) })
                }
            }
        }
        item {
            FilledTonalButton(
                onClick = { act { Repo.send(context, "shop", "スーパーにいるよ！ほかに買うものある？", "🛒") ?: "家族に知らせました" } },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("🛒 スーパーにいるよ（家族に知らせる）", fontSize = 15.sp) }
        }
        val open = f.items.filter { !it.done }
        val done = f.items.filter { it.done }
        if (open.isEmpty()) {
            item { Text("買うものはありません 🎉", modifier = Modifier.padding(16.dp), color = Ink.copy(alpha = 0.6f)) }
        }
        items(open, key = { it.id }) { i -> ItemRow(f, i) }
        if (done.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    Text("買ったもの（1日で消えます）", fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { act { Repo.itemsClearDone(context) } }) { Text("今すぐ消す") }
                }
            }
            items(done, key = { it.id }) { i -> ItemRow(f, i) }
        }
    }
}

@Composable
private fun ItemRow(f: Feed, i: Item) {
    val context = LocalContext.current
    val act = rememberAct()
    Card(colors = CardDefaults.cardColors(containerColor = Paper)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = i.done, onCheckedChange = { act { Repo.itemToggle(context, i.id) } })
            Column(Modifier.weight(1f)) {
                Text(i.name, fontSize = 17.sp, textDecoration = if (i.done) TextDecoration.LineThrough else null,
                    color = if (i.done) Ink.copy(alpha = 0.5f) else Ink)
                val who = if (i.done) "${f.nameOf(i.doneBy)} が買った ${TimeFmt.short(i.doneAt)}"
                else "${f.nameOf(i.addedBy)} が追加"
                Text(who, fontSize = 11.sp, color = Ink.copy(alpha = 0.55f))
            }
            IconButton(onClick = { act { Repo.itemDelete(context, i.id) } }) {
                Icon(Icons.Filled.Close, contentDescription = "消す", tint = Ink.copy(alpha = 0.4f))
            }
        }
    }
}

// ===================== 今日 =====================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TodayTab(f: Feed) {
    val context = LocalContext.current
    val act = rememberAct()
    val entries = rememberCalEntries(f)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard("🍚 今日のご飯（${TimeFmt.day(f.today, f.today)}）") {
                val no = f.members.count { f.meals[it.id] == "no" }
                val late = f.members.count { f.meals[it.id] == "late" }
                val yes = f.members.size - no
                Text("作るのは $yes 人分" + if (late > 0) "（うち $late 人は遅れて）" else "", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("何も言っていない人は「いる」になります", fontSize = 12.sp, color = Ink.copy(alpha = 0.6f))
                Spacer(Modifier.height(8.dp))
                for (mb in f.members) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text(mb.name + if (mb.id == f.me) "（自分）" else "", modifier = Modifier.weight(1f))
                        Text(Kinds.mealLabel(f.meals[mb.id]))
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("自分の答え", fontSize = 12.sp)
                val mine = f.meals[f.me]
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((s, label) in listOf("no" to "🙅 いらない", "late" to "🌙 遅れて食べる")) {
                        FilterChip(selected = mine == s, onClick = {
                            act { Repo.setMeal(context, if (mine == s) null else s) }
                        }, label = { Text(label) })
                    }
                }
                Text("毎日0時（日本時間）にリセットされます", fontSize = 11.sp, color = Ink.copy(alpha = 0.5f))
            }
        }
        item {
            SectionCard("📍 今どこ") {
                for (mb in f.members) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text(mb.name + if (mb.id == f.me) "（自分）" else "", modifier = Modifier.weight(1f))
                        Text((mb.status ?: "—") + if (mb.statusAt > 0 && mb.status != null) "  " + TimeFmt.short(mb.statusAt) else "",
                            fontSize = 14.sp)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("自分の状態（「今から帰る」を押すと自動で🚃帰宅中になります）", fontSize = 12.sp)
                val me = f.members.firstOrNull { it.id == f.me }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (s in Kinds.statuses) {
                        FilterChip(selected = me?.status == s, onClick = {
                            act { Repo.setStatus(context, if (me?.status == s) null else s) }
                        }, label = { Text(s) })
                    }
                }
            }
        }
        item {
            SectionCard("📅 今日・明日の予定") {
                val soon = entries.filter { !it.date.isAfter(f.today.plusDays(1)) }
                if (soon.isEmpty()) Text("予定はありません", color = Ink.copy(alpha = 0.6f))
                for (e in soon) EventLine(f, e)
            }
        }
    }
}

@Composable
private fun EventLine(f: Feed, e: CalEntry) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        ColorDot(e.color)
        Text(TimeFmt.day(e.date, f.today) + (e.time?.let { " $it" } ?: ""), fontSize = 13.sp, modifier = Modifier.width(140.dp))
        Text(e.title, fontSize = 15.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
fun ColorDot(color: Int?) {
    Box(
        Modifier.padding(end = 8.dp).size(10.dp).clip(androidx.compose.foundation.shape.CircleShape)
            .background(if (color != null) androidx.compose.ui.graphics.Color(color) else Brand)
    )
}

// ===================== 予定 =====================

@Composable
fun CalendarTab(f: Feed) {
    val context = LocalContext.current
    val act = rememberAct()
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Event?>(null) }
    val list = rememberCalEntries(f)

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) { Text("＋ 予定を追加") }
            Text("前の日の夜8時に、家族みんなにお知らせが出ます", fontSize = 12.sp, color = Ink.copy(alpha = 0.6f),
                modifier = Modifier.padding(top = 4.dp))
        }
        if (list.isEmpty()) item { Text("予定はありません", modifier = Modifier.padding(16.dp), color = Ink.copy(alpha = 0.6f)) }
        items(list) { e ->
            Card(colors = CardDefaults.cardColors(containerColor = Paper)) {
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    ColorDot(e.color)
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        Text(TimeFmt.day(e.date, f.today) + (e.time?.let { "  $it" } ?: ""), fontSize = 13.sp,
                            color = if (e.date == f.today) Brand else Ink.copy(alpha = 0.7f), fontWeight = FontWeight.Bold)
                        Text(e.title, fontSize = 17.sp)
                        Text(if (e.family != null) "🏠 " + e.sub else "📅 " + e.sub + "（自分だけ）", fontSize = 11.sp,
                            color = Ink.copy(alpha = 0.5f))
                    }
                    val fam = e.family
                    if (fam != null) {
                        IconButton(onClick = { deleting = fam }) {
                            Icon(Icons.Filled.Close, contentDescription = "消す", tint = Ink.copy(alpha = 0.4f))
                        }
                    }
                }
            }
        }
    }

    if (adding) EventDialog(f.today, onDismiss = { adding = false })
    deleting?.let { e ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("この予定を消しますか？") },
            text = { Text(e.title) },
            confirmButton = { TextButton(onClick = { deleting = null; act { Repo.eventDelete(context, e.id) } }) { Text("消す") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("やめる") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EventDialog(today: LocalDate, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var time by remember { mutableStateOf("") }
    var yearly by remember { mutableStateOf(false) }
    var day by remember { mutableStateOf(today) }
    var picking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val normTime = TimeFmt.normalizeHm(time)
    val timeOk = time.isBlank() || normTime != null

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("📅 予定を追加") },
        text = {
            Column {
                OutlinedTextField(value = title, onValueChange = { title = it.take(60) }, singleLine = true,
                    label = { Text("なにがある？（例：歯医者、ママの誕生日）") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("日にち：" + TimeFmt.day(day, today) + (if (day.year != today.year) " ${day.year}年" else ""))
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = time, onValueChange = { time = it.take(5) }, singleLine = true,
                    label = { Text("時刻（なくてもOK・例 1800）") }, isError = !timeOk,
                    supportingText = {
                        if (time.isNotBlank()) Text(if (normTime != null) "→ $normTime" else "時刻として読めません")
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = yearly, onCheckedChange = { yearly = it })
                    Text("毎年くり返す（誕生日など）")
                }
            }
        },
        confirmButton = {
            Button(enabled = !busy && title.isNotBlank() && timeOk, onClick = {
                busy = true
                scope.launch {
                    val t = if (time.isBlank()) null else normTime
                    val err = Repo.eventAdd(context, day.toString(), t, title.trim(), yearly)
                    busy = false
                    if (err != null) context.toast(err) else onDismiss()
                }
            }) { Text("追加") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("やめる") } },
    )

    if (picking) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = day.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { day = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    picking = false
                }) { Text("決定") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("やめる") } },
        ) { DatePicker(state = state) }
    }
}
