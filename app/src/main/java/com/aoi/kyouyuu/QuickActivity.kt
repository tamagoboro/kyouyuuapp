package com.aoi.kyouyuu

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * ウィジェットから開く小さな入力画面（アプリ全体は開かない）。
 * ・✏️ 書く：伝言を書く／買い物に足す
 * ・伝言をタップ：返事ボタンと返信
 */
class QuickActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Repo.init(this)
        Repo.requestRefresh(this)
        Look.load(this)
        val messageId = intent.getLongExtra(EXTRA_MESSAGE, -1L)
        setContent {
            KyouyuuTheme {
                QuickSheet(messageId = messageId, onClose = { finish() })
            }
        }
    }

    companion object {
        const val EXTRA_MESSAGE = "message_id"

        fun writeIntent(c: Context): PendingIntent =
            PendingIntent.getActivity(
                c, 40,
                Intent(c, QuickActivity::class.java).setAction("com.aoi.kyouyuu.WRITE")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

        /** 一覧の各行が伝言IDを足して使うひな形（足すために MUTABLE） */
        fun messageTemplate(c: Context): PendingIntent =
            PendingIntent.getActivity(
                c, 41,
                Intent(c, QuickActivity::class.java).setAction("com.aoi.kyouyuu.MESSAGE")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickSheet(messageId: Long, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val feed by Repo.feed.collectAsState()
    val f = feed
    val msg = f?.messages?.firstOrNull { it.id == messageId }
    var text by remember { mutableStateOf("") }
    var toList by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val voice = rememberVoiceInput { said -> text = (if (text.isBlank()) "" else "$text ") + said }

    LaunchedEffect(Unit) {
        if (messageId <= 0) try { focus.requestFocus() } catch (e: Exception) { }
    }

    fun done(err: String?, ok: String) {
        busy = false
        if (err != null) {
            Widgets.buzz(context, false)
            context.toast(err)
        } else {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            context.toast(ok)
            onClose()
        }
    }

    fun sendText() {
        val t = text.trim()
        if (t.isEmpty() || busy) return
        busy = true
        scope.launch {
            when {
                msg != null -> {
                    val orig = if (msg.body.length > 15) msg.body.take(15) + "…" else msg.body
                    done(Repo.send(context, "text", "「$orig」→ $t", "↩"), "返信しました")
                }
                toList -> {
                    val names = t.split(Regex("[、,，・\\n　 ]+")).map { it.trim() }.filter { it.isNotEmpty() }
                    Prefs.addItemHistory(context, names)
                    var err: String? = null
                    for (n in names) err = Repo.itemAdd(context, n) ?: err
                    done(err, "買い物リストに足しました")
                }
                else -> done(Repo.send(context, "text", t), "送りました")
            }
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClose() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Cream),
            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
        ) {
            Column(Modifier.padding(16.dp)) {
                if (f == null) {
                    Text("アプリを開いて家族に参加してください")
                    return@Column
                }
                if (msg != null) {
                    // ---- 伝言への返事 ----
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(msg.memberId, f.nameOf(msg.memberId))
                        Spacer(Modifier.width(8.dp))
                        Text(msg.icon + " " + f.nameOf(msg.memberId), fontWeight = FontWeight.Bold,
                            color = MemberLook.color(msg.memberId), modifier = Modifier.weight(1f))
                        Text(TimeFmt.short(msg.at), fontSize = 12.sp, color = Ink.copy(alpha = 0.6f))
                    }
                    Text(msg.body, fontSize = 19.sp, modifier = Modifier.padding(vertical = 8.dp))
                    if (msg.kind == "poll" && msg.options.isNotEmpty()) {
                        val my = msg.votes[f.me]
                        msg.options.forEachIndexed { i, o ->
                            OutlinedButton(onClick = {
                                busy = true
                                scope.launch { done(Repo.vote(context, msg.id, i), "「$o」に入れました") }
                            }, modifier = Modifier.fillMaxWidth()) { Text((if (my == i) "✅ " else "") + o) }
                        }
                    } else if (msg.memberId != f.me) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((r, label) in Kinds.reactions) {
                                FilterChip(selected = msg.reactionOf(f.me) == r, onClick = {
                                    busy = true
                                    scope.launch { done(Repo.react(context, msg.id, r), "$r $label と返しました") }
                                }, label = { Text("$r $label", fontSize = 15.sp) })
                            }
                        }
                    }
                } else {
                    // ---- 書く ----
                    Text("✏️ 家族に伝える", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        f.presets.forEachIndexed { i, p ->
                            Button(
                                enabled = !busy,
                                onClick = {
                                    busy = true
                                    scope.launch { done(Repo.send(context, p.kind, p.label, p.emoji), "「${p.label}」を送りました") }
                                },
                                colors = if (i == 0) ButtonDefaults.buttonColors()
                                else ButtonDefaults.buttonColors(containerColor = Peach, contentColor = Ink),
                            ) { Text("${p.emoji} ${p.label}") }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = !toList, onClick = { toList = false }, label = { Text("💬 伝言") })
                        FilterChip(selected = toList, onClick = { toList = true }, label = { Text("🛒 買い物リストに足す") })
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = text, onValueChange = { text = it.take(300) },
                        placeholder = {
                            Text(when {
                                msg != null -> "返信を書く"
                                toList -> "牛乳、卵（まとめてOK）"
                                else -> "伝言を書く"
                            })
                        },
                        modifier = Modifier.weight(1f).focusRequester(focus),
                        maxLines = 3,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { sendText() }),
                    )
                    if (text.isBlank()) {
                        IconButton(onClick = voice) { Icon(Icons.Filled.Mic, contentDescription = "声で入力", tint = Brand) }
                    } else {
                        IconButton(onClick = { sendText() }, enabled = !busy) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "送る", tint = Brand)
                        }
                    }
                }
                TextButton(onClick = {
                    context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    onClose()
                }) { Text("アプリを開く") }
            }
        }
    }
}
