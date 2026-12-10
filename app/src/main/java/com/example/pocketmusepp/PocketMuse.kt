package com.example.pocketmusepp

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.pocketmusepp.download.TextStage
import com.example.pocketmusepp.download.BundledDreamShaper
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

internal val Ink = Color(0xFF1B1C20)
internal val Panel = Color(0xFF242529)
internal val SurfaceRaised = Color(0xFF303137)
internal val Bubble = Color(0xFF3E4455)
internal val TextMain = Color(0xFFF0EFEF)
internal val Muted = Color(0xFFB4B5BD)
internal val Accent = Color(0xFFB9D3FF)
internal val Outline = Color(0xFF55565E)
private enum class Tab { Chat, Gallery, Market }

@Composable
internal fun PocketMuse(
    model: ChatViewModel,
    market: @Composable (onBundledDetails: () -> Unit) -> Unit,
) {
    val state by model.session.state.collectAsStateWithLifecycle()
    val selected by model.selected.collectAsStateWithLifecycle()
    val textModels by model.textModels.state.collectAsStateWithLifecycle()
    val gallery by model.gallery.collectAsStateWithLifecycle()
    var viewing by rememberSaveable { mutableStateOf<String?>(null) }
    val chat = state.chats.firstOrNull { it.id == selected }
    LaunchedEffect(state.ready, selected, chat?.id) {
        if (state.ready && selected != null && chat == null) model.select(null)
    }
    var tab by rememberSaveable { mutableStateOf(Tab.Chat) }
    var details by rememberSaveable { mutableStateOf(false) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(state.notice) {
        state.notice?.let { snack.showSnackbar(it); model.session.dismissNotice() }
    }
    MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Ink, surface = Panel,
        onBackground = TextMain, onSurface = TextMain, onSurfaceVariant = Muted)) {
        ModalNavigationDrawer(drawerState = drawer, drawerContent = {
            ModalDrawerSheet(drawerContainerColor = Panel, drawerShape = RoundedCornerShape(0.dp),
                modifier = Modifier.widthIn(max = 330.dp).fillMaxWidth(.85f)) {
                History(state, selected, onClose = { scope.launch { drawer.close() } }, onDelete = model::delete) { id ->
                    model.select(id)
                    tab = Tab.Chat
                    scope.launch { drawer.close() }
                }
            }
        }) {
            Box(Modifier.fillMaxSize().background(Ink).safeDrawingPadding().imePadding()) {
                CompositionLocalProvider(LocalContentColor provides TextMain) {
                    Column {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(64.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            SymbolButton(Symbol.Menu, "대화 기록 열기", { scope.launch { drawer.open() } })
                            Row(Modifier.weight(1f).selectableGroup()) {
                                Tab.entries.forEach { item ->
                                    val active = item == tab
                                    Box(Modifier.weight(1f).height(52.dp).selectable(active, role = Role.Tab,
                                        onClick = { tab = item }), contentAlignment = Alignment.Center) {
                                        Text(item.name, color = if (active) TextMain else Muted, fontSize = 15.sp,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium)
                                        if (active) Spacer(Modifier.align(Alignment.BottomCenter).width(31.dp)
                                            .height(3.dp).background(Accent, CircleShape))
                                    }
                                }
                            }
                        }
                        when (tab) {
                            Tab.Chat -> {
                                val draft by model.draft.collectAsStateWithLifecycle()
                                val readyState = if (textModels.stage == TextStage.Checking) state.copy(ready = false) else state
                                ChatPane(chat, readyState, draft, model::editDraft, onSend = model::send,
                                    onStop = model.session::stop, onModel = { details = true },
                                    gallery = gallery, onImage = { viewing = it }, model = textModels.selected) {
                                    ImageModelPicker(model) { tab = Tab.Market }
                                }
                            }
                            Tab.Gallery -> GalleryScreen(gallery, model::refreshGallery) { viewing = it }
                            Tab.Market -> market { details = true }
                        }
                    }
                    SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
                }
            }
        }
        BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
        val photo = gallery?.byId?.get(viewing)
        LaunchedEffect(viewing, gallery) {
            if (gallery != null && viewing != null && photo == null) viewing = null
        }
        if (photo != null) ImageViewer(photo, { viewing = null }) { id ->
            viewing = null
            model.deleteImage(id) { scope.launch { snack.showSnackbar("이미지를 삭제할 수 없어요.") } }
        }
        if (details && tab == Tab.Chat) {
            ChatModelPicker(textModels.selected, textModels.installed, model.textModels::select) { details = false }
        } else if (details) AlertDialog(onDismissRequest = { details = false }, title = { Text(TextModel.Bundled.label) },
            text = { Text("앱에 포함된 로컬 모델이에요. 대화는 이 기기에서 처리됩니다.") },
            confirmButton = { TextButton(onClick = { details = false }) { Text("확인") } })
    }
}

@Composable
internal fun ChatModelPicker(selected: TextModel, installed: Boolean, onSelect: (TextModel) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        text = {
            Column(Modifier.selectableGroup()) {
                for (option in TextModel.entries) {
                    if (option == TextModel.TwoB && !installed) continue
                    val chosen = selected == option
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(if (chosen) SurfaceRaised else Color.Transparent)
                        .selectable(chosen, role = Role.RadioButton, onClick = { onSelect(option); onDismiss() })
                        .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(option.label, Modifier.weight(1f), color = TextMain, fontWeight = FontWeight.Medium)
                        if (option == TextModel.Bundled) DefaultModelBadge()
                        Spacer(Modifier.width(8.dp))
                        RadioButton(selected = chosen, onClick = null)
                    }
                }
                Text(if (installed) "선택한 모델은 다음 메시지부터 사용해요." else "Market → Text에서 2B를 설치할 수 있어요.",
                    Modifier.padding(top = 12.dp), color = Muted, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}

@Composable
internal fun DefaultModelBadge() {
    Text("default", Modifier.background(Bubble, RoundedCornerShape(3.dp))
        .padding(horizontal = 7.dp, vertical = 2.dp), color = Accent, style = MaterialTheme.typography.labelSmall)
}

@Composable
internal fun History(state: SessionState, selected: String?, onClose: () -> Unit, onDelete: (String) -> Unit,
    onSelect: (String?) -> Unit) {
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    val pending = state.chats.firstOrNull { it.id == deleteId }
    if (pending != null) {
        AlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text("대화를 삭제할까요?") },
            text = { Text("‘${pending.title}’ 대화가 삭제됩니다. 갤러리에 저장된 사진은 유지됩니다.") },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text("취소") } },
            confirmButton = {
                TextButton(onClick = {
                    deleteId = null
                    onDelete(pending.id)
                }) { Text("삭제", color = MaterialTheme.colorScheme.error) }
            },
        )
    }
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val groups = state.chats.groupBy {
        when (it.updatedAt.atZone(zone).toLocalDate()) {
            today -> "오늘"
            today.minusDays(1) -> "어제"
            else -> "이전"
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().height(76.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("PocketMuse", Modifier.weight(1f), fontSize = 22.sp, fontFamily = FontFamily.Serif)
            SymbolButton(Symbol.Sidebar, "대화 기록 닫기", onClose, background = Color.Transparent, foreground = Muted)
        }
        Row(Modifier.fillMaxWidth().minimumInteractiveComponentSize().clip(RoundedCornerShape(10.dp))
            .background(Bubble).clickable(role = Role.Button) { onSelect(null) }
            .heightIn(min = 40.dp).padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            SymbolView(Symbol.New, Accent)
            Spacer(Modifier.width(12.dp))
            Text("새 채팅", fontWeight = FontWeight.Medium)
        }
        LazyColumn(contentPadding = PaddingValues(vertical = 12.dp)) {
            if (state.chats.isEmpty() && state.ready) item {
                Text("아직 저장된 대화가 없어요", Modifier.padding(vertical = 16.dp), color = Muted)
            }
            groups.forEach { (label, chats) ->
                item(key = label) { Text(label, Modifier.padding(top = 20.dp, bottom = 8.dp), color = Muted, fontSize = 13.sp) }
                items(chats, key = { it.id }) { chat ->
                    Row(Modifier.fillMaxWidth().testTag("history-${chat.id}").clip(RoundedCornerShape(10.dp))
                        .background(if (chat.id == selected) SurfaceRaised else Color.Transparent)
                        .clickable { onSelect(chat.id) }.heightIn(min = 48.dp).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        SymbolView(Symbol.Chat, Muted)
                        Spacer(Modifier.width(12.dp))
                        Text(chat.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (state.activeId == chat.id) Text("응답 중", Modifier.padding(start = 6.dp), color = Accent, fontSize = 12.sp)
                        val canDelete = state.activeId != chat.id && chat.id !in state.deleting
                        SymbolButton(Symbol.Delete, "${chat.title} 대화 삭제", { deleteId = chat.id },
                            enabled = canDelete, background = Color.Transparent,
                            foreground = if (canDelete) Muted else Outline)
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.ImageModelPicker(model: ChatViewModel, market: () -> Unit) {
    val enabled by model.imageGenerationEnabled.collectAsStateWithLifecycle()
    val selected by model.imageModelId.collectAsStateWithLifecycle()
    val models by model.imageModels.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    val current = models.selectedImage(selected)
    Row(Modifier.weight(1f, fill = false).clip(CircleShape).background(SurfaceRaised)
        .clickable { open = true }.heightIn(min = 44.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SymbolView(Symbol.Layers, if (enabled) Accent else Muted)
        Spacer(Modifier.width(6.dp))
        Text(if (enabled) current.name else "이미지 · 꺼짐",
            Modifier.weight(1f, fill = false), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        SymbolView(Symbol.Chevron, Muted)
    }
    if (open) AlertDialog(onDismissRequest = { open = false }, containerColor = Panel,
        title = { Text("이미지 모델") },
        text = {
            LazyColumn {
                item {
                    Row(Modifier.fillMaxWidth().selectable(enabled, role = Role.Switch,
                        onClick = { model.setImageGenerationEnabled(!enabled) }), verticalAlignment = Alignment.CenterVertically) {
                        Text("채팅에서 이미지 생성", Modifier.weight(1f))
                        Switch(checked = enabled, onCheckedChange = null)
                    }
                    Text("요청을 잘못 이해해 이미지를 만들거나 직전 그림을 수정할 수 있어요. 완성된 그림은 기기 갤러리에 자동 저장돼요.",
                        color = Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                }
                if (enabled) items(models, key = { it.engine.modelId }) { item ->
                    val chosen = item.engine.modelId == current.engine.modelId
                    Row(Modifier.fillMaxWidth().testTag("image-model-${item.engine.modelId}")
                        .selectable(chosen, role = Role.RadioButton, onClick = {
                            model.chooseImage(item.engine.modelId)
                            open = false
                        }).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(item.name, Modifier.weight(1f))
                        if (item.engine.modelId == BundledDreamShaper.ID) DefaultModelBadge()
                        RadioButton(chosen, onClick = null)
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = { open = false; market() }) { Text("Market 열기") } },
        confirmButton = { TextButton(onClick = { open = false }) { Text("닫기") } })
}
