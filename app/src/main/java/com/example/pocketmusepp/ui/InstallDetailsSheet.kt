package com.example.pocketmusepp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.pocketmusepp.*
import com.example.pocketmusepp.download.ModelInstall
import com.example.pocketmusepp.download.Stage
import com.example.pocketmusepp.download.progressText

@Composable
internal fun InstallDetailsSheet(item: ModelInstall, thumbnail: String?, canRetry: Boolean,
    onClose: () -> Unit, onCancel: () -> Unit, onRetry: () -> Unit) {
    val request = item.request
    MarketSheet(onClose) {
        ModelHeading(request.modelName, request.versionName, thumbnail, onClose)
        Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            InstallBadge(item)
            Column(Modifier.weight(1f)) {
                Text("설치 상태", color = Muted, style = MaterialTheme.typography.labelMedium)
                Text(item.progressText(LocalContext.current), style = MaterialTheme.typography.titleMedium)
            }
        }
        if (item.stage == Stage.Downloading || item.stage == Stage.Converting) {
            val total = item.total
            if (total != null && total > 0L) {
                LinearProgressIndicator(progress = { (item.bytes.toDouble() / total).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(), color = Accent, trackColor = SurfaceRaised)
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent, trackColor = SurfaceRaised)
            }
            Spacer(Modifier.height(16.dp))
        }
        val lcm = if (request.lcm) "적용" else "사용 안 함"
        val source = if (request.keepSource) "보관" else "설치 완료 후 삭제"
        Column(Modifier.fillMaxWidth().background(SurfaceRaised, RoundedCornerShape(12.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingValue("HQQ 양자화", "보정 ${request.iterations}회")
            SettingValue("LCM LoRA", lcm)
            SettingValue("다운로드 원본", source)
        }
        Spacer(Modifier.height(12.dp))
        when (item.stage) {
            Stage.Failed, Stage.Cancelled -> Button(enabled = canRetry, onClick = onRetry,
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink),
                modifier = Modifier.fillMaxWidth()) { Text("다시 시도") }
            Stage.Queued, Stage.Downloading, Stage.Verifying, Stage.Converting ->
                OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                    Text("설치 취소", color = MaterialTheme.colorScheme.error)
                }
            Stage.Registering, Stage.Cancelling, Stage.Ready -> Unit
        }
    }
}

@Composable
private fun SettingValue(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), color = Muted, style = MaterialTheme.typography.bodySmall)
        Text(value, style = MaterialTheme.typography.labelMedium)
    }
}
