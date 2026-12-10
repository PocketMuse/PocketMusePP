package com.example.pocketmusepp.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.pocketmusepp.Accent
import com.example.pocketmusepp.Ink
import com.example.pocketmusepp.TextModel
import com.example.pocketmusepp.download.TextModelState
import com.example.pocketmusepp.download.TextStage
import com.example.pocketmusepp.download.qwenBytes

@Composable
internal fun TextModelRow(state: TextModelState, canRemove: Boolean, download: () -> Unit,
    pause: () -> Unit, remove: () -> Unit) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    val stage = state.stage
    val context = LocalContext.current
    val size = Formatter.formatShortFileSize(context, qwenBytes)
    val subtitle = when (stage) {
        TextStage.Checking -> "확인 중"
        TextStage.Missing -> "Hugging Face · $size"
        TextStage.Queued -> "대기 중"
        TextStage.Downloading, TextStage.Paused, TextStage.Pausing ->
            if (stage == TextStage.Downloading && state.bytes == qwenBytes) "파일 검증 중"
            else "${Formatter.formatShortFileSize(context, state.bytes)} / $size"
        TextStage.Ready -> "$size · 설치됨"
        TextStage.Removing -> "삭제 중"
        TextStage.Failed -> "작업 실패"
    }
    ListItem(
        modifier = Modifier.clip(RoundedCornerShape(12.dp)),
        headlineContent = { Text(TextModel.TwoB.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state.installed || stage == TextStage.Paused || stage == TextStage.Failed) {
                    TextButton(enabled = canRemove, onClick = { confirm = true }) { Text("삭제", maxLines = 1) }
                }
                when (stage) {
                    TextStage.Missing -> Button(onClick = download, contentPadding = PaddingValues(horizontal = 16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink)) {
                        Text("다운로드", maxLines = 1)
                    }
                    TextStage.Queued, TextStage.Downloading, TextStage.Pausing, TextStage.Paused -> {
                        val paused = stage == TextStage.Paused
                        IconButton(onClick = if (paused) download else pause, enabled = stage != TextStage.Pausing,
                            modifier = Modifier.semantics {
                                contentDescription = if (paused) "다운로드 이어받기" else "다운로드 일시 중지"
                            }) {
                            DownloadProgressBadge(state.bytes, qwenBytes, paused = paused)
                        }
                    }
                    TextStage.Failed -> TextButton(onClick = download) {
                        Text(if (state.bytes > 0) "이어받기" else "다시 시도", maxLines = 1)
                    }
                    TextStage.Checking, TextStage.Ready, TextStage.Removing -> Unit
                }
            }
        }
    )
    state.error?.let {
        Text(it, Modifier.padding(start = 16.dp, top = 4.dp, end = 16.dp),
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Qwen3.5 2B를 삭제할까요?") },
        text = { Text("받은 모델 파일을 삭제하고 내장 0.8B를 사용해요. 대화 기록은 유지됩니다.") },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("취소") } },
        confirmButton = { TextButton(enabled = canRemove, onClick = { confirm = false; remove() }) { Text("삭제") } })
}
