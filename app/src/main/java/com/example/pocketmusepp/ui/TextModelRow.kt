package com.example.pocketmusepp.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.pocketmusepp.TextModel
import com.example.pocketmusepp.download.TextModelState
import com.example.pocketmusepp.download.TextStage
import com.example.pocketmusepp.download.qwenBytes

@Composable
internal fun TextModelRow(state: TextModelState, canRemove: Boolean, download: () -> Unit,
    pause: () -> Unit, remove: () -> Unit) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    val stage = state.stage
    val size = Formatter.formatShortFileSize(LocalContext.current, qwenBytes)
    val label = when (stage) {
        TextStage.Checking -> "확인 중"
        TextStage.Queued -> "대기 중"
        TextStage.Downloading -> if (state.bytes == qwenBytes) "파일 검증 중" else "다운로드 중 · ${state.percent}%"
        TextStage.Pausing -> "중지 중"
        TextStage.Paused -> "일시 중지 · ${state.percent}%"
        TextStage.Ready -> if (state.selected == TextModel.TwoB) "사용 중" else "설치됨 · Chat에서 선택하세요"
        TextStage.Removing -> "삭제 중"
        else -> null
    }
    ListItem(headlineContent = { Text(TextModel.TwoB.label) }, supportingContent = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Hugging Face · $size")
            if (label != null) Text(label)
            if (stage == TextStage.Downloading) LinearProgressIndicator(progress = { state.bytes.toFloat() / qwenBytes })
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, trailingContent = {
        Column(horizontalAlignment = Alignment.End) {
            when (stage) {
                TextStage.Missing -> Button(onClick = download) { Text("다운로드") }
                TextStage.Failed, TextStage.Paused -> TextButton(onClick = download) {
                    Text(if (state.bytes > 0) "이어받기" else "다시 시도")
                }
                TextStage.Queued, TextStage.Downloading -> TextButton(onClick = pause) { Text("일시 중지") }
                else -> Unit
            }
            if (state.installed || stage == TextStage.Paused || stage == TextStage.Failed) {
                TextButton(enabled = canRemove, onClick = { confirm = true }) { Text("삭제") }
            }
        }
    })
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Qwen3.5 2B를 삭제할까요?") },
        text = { Text("받은 모델 파일을 삭제하고 내장 0.8B를 사용해요. 대화 기록은 유지됩니다.") },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("취소") } },
        confirmButton = { TextButton(enabled = canRemove, onClick = { confirm = false; remove() }) { Text("삭제") } })
}
