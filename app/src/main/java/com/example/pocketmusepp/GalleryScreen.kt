package com.example.pocketmusepp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.core.net.toUri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun GalleryScreen(state: GalleryState?, retry: () -> Unit, open: (String) -> Unit) {
    if (state == null || state.error || state.images.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            when {
                state == null -> CircularProgressIndicator()
                state.error -> {
                    Text("갤러리를 불러올 수 없어요.")
                    TextButton(onClick = retry) { Text("다시 시도") }
                }
                else -> {
                    Icon(painterResource(R.drawable.ic_image), null, Modifier.size(40.dp), tint = Accent)
                    Spacer(Modifier.height(16.dp))
                    Text("아직 저장된 이미지가 없어요", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text("채팅에서 완성한 그림은 기기 갤러리에도 저장돼요.", color = Muted,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        return
    }
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val groups = remember(state.images, zone) {
        state.images.groupBy { Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate() }
    }
    LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        groups.forEach { (day, photos) ->
            val title = when (day) {
                today -> "오늘"
                today.minusDays(1) -> "어제"
                else -> day.format(DateTimeFormatter.ofPattern("yyyy년 M월 d일"))
            }
            item(key = day.toString(), span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { heading() })
                    Text("${photos.size}장", color = Muted, style = MaterialTheme.typography.labelMedium)
                }
            }
            items(photos, key = { it.id }) { photo ->
                GalleryPhoto(photo, "${photo.modelName} · ${photo.prompt}",
                    modifier = Modifier.aspectRatio(1f).clip(RoundedCornerShape(8.dp)).background(Panel)
                        .testTag("photo-${photo.id}").clickable(onClickLabel = "크게 보기") { open(photo.id) })
            }
        }
    }
}

@Composable
internal fun GalleryPhoto(photo: GalleryImage, description: String, modifier: Modifier) {
    var failed by remember(photo.uri) { mutableStateOf(false) }
    Box(modifier, contentAlignment = Alignment.Center) {
        AsyncImage(photo.uri, description, Modifier.matchParentSize(), contentScale = ContentScale.Crop,
            onError = { failed = true }, onSuccess = { failed = false })
        if (failed) Text("이미지를 열 수 없어요.", Modifier.padding(8.dp), color = Muted,
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun ImageViewer(photo: GalleryImage, close: () -> Unit, delete: (String) -> Unit) {
    var info by rememberSaveable(photo.id) { mutableStateOf(false) }
    var confirm by rememberSaveable(photo.id) { mutableStateOf(false) }
    val context = LocalContext.current
    Dialog(onDismissRequest = close, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            ZoomablePhoto(photo)
            val button = Panel.copy(alpha = .86f)
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().safeDrawingPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SymbolButton(Symbol.Close, "사진 닫기", close, background = button)
                Spacer(Modifier.weight(1f))
                SymbolButton(Symbol.Info, "생성 정보", { info = true }, background = button)
                SymbolButton(Symbol.Share, "이미지 공유", {
                    try {
                        context.startActivity(Intent.createChooser(shareImage(photo), "이미지 공유"))
                    } catch (_: android.content.ActivityNotFoundException) {
                        Toast.makeText(context, "공유할 앱을 찾을 수 없어요.", Toast.LENGTH_SHORT).show()
                    }
                }, background = button)
                SymbolButton(Symbol.Delete, "이미지 삭제", { confirm = true }, background = button)
            }
        }
        if (info) ImageInfo(photo) { info = false }
        if (confirm) AlertDialog(onDismissRequest = { confirm = false },
            title = { Text("이미지를 삭제할까요?") },
            text = { Text("기기 사진과 Gallery의 생성 정보를 삭제합니다. 채팅에는 그림 없이 대화와 생성 설정만 남아요.") },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("취소") } },
            confirmButton = {
                TextButton(onClick = { confirm = false; delete(photo.id) }) {
                    Text("삭제", color = MaterialTheme.colorScheme.error)
                }
            })
    }
}

internal fun shareImage(photo: GalleryImage): Intent {
    val uri = photo.uri.toUri()
    return Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri("PocketMuse", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

@Composable
private fun ZoomablePhoto(photo: GalleryImage) {
    var scale by remember(photo.id) { mutableFloatStateOf(1f) }
    var offset by remember(photo.id) { mutableStateOf(Offset.Zero) }
    var failed by remember(photo.id) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().pointerInput(photo.id) {
        detectTapGestures(onDoubleTap = {
            scale = if (scale > 1f) 1f else 2.5f
            offset = Offset.Zero
        })
    }.pointerInput(photo.id) {
        detectTransformGestures { centroid, pan, zoom, _ ->
            val next = (scale * zoom).coerceIn(1f, 6f)
            val focus = centroid - Offset(size.width / 2f, size.height / 2f)
            val target = focus + (offset - focus) * (next / scale) + pan
            val side = minOf(size.width, size.height) * next
            val maxX = ((side - size.width) / 2f).coerceAtLeast(0f)
            val maxY = ((side - size.height) / 2f).coerceAtLeast(0f)
            offset = Offset(target.x.coerceIn(-maxX, maxX), target.y.coerceIn(-maxY, maxY))
            scale = next
        }
    }, contentAlignment = Alignment.Center) {
        AsyncImage(photo.uri, "원본 이미지", modifier = Modifier.fillMaxSize().graphicsLayer {
            scaleX = scale
            scaleY = scale
            translationX = offset.x
            translationY = offset.y
        }, onError = { failed = true })
        if (failed) Text("이미지를 열 수 없어요.", color = Muted)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImageInfo(photo: GalleryImage, close: () -> Unit) {
    val time = Instant.ofEpochMilli(photo.createdAt).atZone(ZoneId.systemDefault())
    ModalBottomSheet(onDismissRequest = close, containerColor = Panel, contentColor = TextMain,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 22.dp, end = 22.dp, bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(photo.modelName, style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold)
                    Text(time.format(DateTimeFormatter.ofPattern("yyyy. M. d.  HH:mm")), color = Muted,
                        style = MaterialTheme.typography.bodySmall)
                }
                SymbolButton(Symbol.Close, "정보 닫기", close)
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("프롬프트", Modifier.weight(1f), color = Accent, fontWeight = FontWeight.Medium)
                CopyButton("프롬프트", photo.prompt)
            }
            SelectionContainer {
                Text(photo.prompt, Modifier.fillMaxWidth().background(Ink, RoundedCornerShape(12.dp)).padding(14.dp),
                    style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(14.dp))
            Detail("생성 방식", if (photo.strength != null) "이미지 수정 · img2img" else "새 이미지 · txt2img")
            Detail("샘플러", photo.sampler)
            Detail("스텝", photo.steps.toString())
            Detail("CFG Scale", photo.guidance.toString())
            photo.strength?.let { Detail("수정 강도", it.toString()) }
            Detail("Seed", photo.seed.toString(), copy = true)
            HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Outline)
            Detail("크기", "${photo.width} × ${photo.height} · PNG")
            Detail("기반 모델", photo.baseModel)
            Detail("LoRA", photo.lora)
            Detail("양자화", "${photo.quantization} · 보정 ${photo.hqqIterations}회")
        }
    }
}

@Composable
private fun Detail(label: String, value: String, copy: Boolean = false) {
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Muted, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
        if (copy) CopyButton(label, value)
    }
}

@Composable
private fun CopyButton(label: String, value: String) {
    val context = LocalContext.current
    TextButton(onClick = {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, value))
        if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(context, "복사했어요.", Toast.LENGTH_SHORT).show()
    }) { Text("복사") }
}
