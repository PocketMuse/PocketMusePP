package com.example.pocketmusepp

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun ChatPane(chat: Conversation?, state: SessionState, draft: String, onDraftChange: (String) -> Unit,
    onSend: (String) -> Boolean,
    onStop: () -> Unit, onModel: () -> Unit, imageControls: @Composable RowScope.() -> Unit = {}) {
    val busy = state.activeId != null
    val ownsReply = busy && chat?.id == state.activeId
    val canCompose = state.ready && !busy && chat?.id !in state.deleting
    val keyboard = LocalSoftwareKeyboardController.current
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (chat == null) {
                Text("PocketMuse", Modifier.align(Alignment.Center), fontSize = 42.sp,
                    fontFamily = FontFamily.Serif, color = Muted.copy(alpha = .65f), letterSpacing = (-1.2).sp)
            } else key(chat.id) {
                Transcript(chat, state.frame.takeIf { ownsReply })
            }
        }
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clip(CircleShape).background(SurfaceRaised).clickable(onClick = onModel)
                    .heightIn(min = 44.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    SymbolView(Symbol.Chat)
                    Spacer(Modifier.width(6.dp))
                    Text("Qwen", fontSize = 14.sp)
                    SymbolView(Symbol.Chevron, Muted)
                }
                imageControls()
            }
            Spacer(Modifier.height(9.dp))
            val hint = when {
                !state.ready -> "대화 기록을 불러오고 있어요"
                chat?.id in state.deleting -> "대화를 삭제하고 있어요"
                ownsReply && state.stopping -> "생성을 멈추고 있어요"
                ownsReply -> "답변을 생성하고 있어요"
                busy -> "다른 대화에서 답변을 생성하고 있어요"
                else -> "무엇이든 이야기해 보세요"
            }
            Row(Modifier.fillMaxWidth().border(1.dp, Outline, RoundedCornerShape(26.dp))
                .padding(start = 17.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(value = draft, onValueChange = onDraftChange, enabled = canCompose,
                    modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                    textStyle = TextStyle(color = TextMain, fontSize = 16.sp, lineHeight = 22.sp),
                    maxLines = 5, cursorBrush = SolidColor(Accent),
                    decorationBox = { field -> Box {
                        if (draft.isEmpty()) Text(hint, color = Muted, fontSize = 15.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        field()
                    } })
                if (ownsReply) {
                    SymbolButton(Symbol.Stop, "생성 중지", onStop, enabled = !state.stopping,
                        background = SurfaceRaised, foreground = Accent)
                } else {
                    val enabled = canCompose && draft.isNotBlank()
                    SymbolButton(Symbol.Send, "메시지 전송", {
                        if (onSend(draft)) {
                            keyboard?.hide()
                        }
                    }, enabled = enabled, background = if (enabled) Accent else if (busy) SurfaceRaised else Accent.copy(alpha = .65f),
                        foreground = if (busy) Muted else Ink)
                }
            }
        }
    }
}

@Composable
private fun Transcript(chat: Conversation, frame: ImageFrame?) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = chat.messages.size)
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress to list.canScrollForward }.collect { (scrolling, more) ->
            if (scrolling) follow = !more
        }
    }
    LaunchedEffect(chat.messages.size, chat.messages.lastOrNull()?.text?.length, frame != null) {
        if (follow && chat.messages.isNotEmpty()) {
            list.scrollToItem(chat.messages.size)
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items(chat.messages, key = { it.id }) { message ->
            val user = message.role == "user"
            Row(Modifier.fillMaxWidth(), horizontalArrangement = if (user) Arrangement.End else Arrangement.Start) {
                Column(Modifier.fillMaxWidth(if (user) .83f else .92f), horizontalAlignment =
                    if (user) Alignment.End else Alignment.Start) {
                    if (message.text.isNotEmpty()) SelectionContainer {
                        Text(message.text, Modifier.background(if (user) Bubble else Panel, RoundedCornerShape(17.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp), fontSize = 16.sp, lineHeight = 24.sp)
                    }
                    val live = frame.takeIf { message.status == ReplyStatus.generating }
                    if (live != null || message.image != null) ChatImage(chat.id, message, live)
                    val label = when (message.status) {
                        ReplyStatus.generating -> live?.phase ?: if (message.text.isEmpty()) "답변 준비 중…" else null
                        ReplyStatus.interrupted, ReplyStatus.stopped -> "생성 중단됨"
                        ReplyStatus.failed -> "생성 오류 · " + (message.error ?: "모델을 실행할 수 없어요.")
                        else -> null
                    }
                    if (label != null) Text(label, Modifier.padding(6.dp), color = Muted, fontSize = 13.sp)
                }
            }
        }
        item(key = "end") { Spacer(Modifier.height(1.dp)) }
    }
}

@Composable
private fun ChatImage(chatId: String, message: ChatMessage, frame: ImageFrame?) {
    val ref = message.image
    val header = frame?.header ?: ref?.let { imageHeader(it.modelName, it.metadata.steps, it.metadata.mode) } ?: return
    Text(header, color = Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
    val app = LocalContext.current.applicationContext as PocketMuseApp
    var missing by remember(ref) { mutableStateOf(false) }
    val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, ref, frame?.preview) {
        val decoded = withContext(Dispatchers.IO) {
            val bytes = frame?.preview ?: ref?.let { app.imageCache.read(chatId, message.id, it) }
            bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
        }
        missing = ref != null && decoded == null
        value = decoded
    }
    Box(Modifier.widthIn(max = 420.dp).fillMaxWidth().aspectRatio(1f)
        .clip(RoundedCornerShape(17.dp)).background(Panel), contentAlignment = Alignment.Center) {
        val current = bitmap
        when {
            current != null -> Image(current, if (ref == null) "생성 중 미리보기" else "생성 이미지", Modifier.fillMaxSize())
            missing -> Text("캐시가 없어 이미지를 표시할 수 없어요.", color = Muted, modifier = Modifier.padding(16.dp))
            else -> CircularProgressIndicator(Modifier.size(28.dp))
        }
    }
}
