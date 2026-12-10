package com.example.pocketmusepp.ui

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pocketmusepp.*
import com.example.pocketmusepp.auth.AuthState
import com.example.pocketmusepp.catalog.CatalogCheckpoint
import com.example.pocketmusepp.download.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MarketSheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, containerColor = Panel, contentColor = TextMain,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 20.dp), content = content)
    }
}

@Composable
internal fun ModelHeading(name: String, version: String, thumbnail: String?, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ModelArtwork(thumbnail, Modifier.size(width = 64.dp, height = 80.dp).clip(RoundedCornerShape(10.dp)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(name, fontFamily = FontFamily.Serif, fontSize = 23.sp, lineHeight = 25.sp,
                maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            SourceDescription(ModelSource.Civitai, "Stable Diffusion 1.5 · $version",
                style = MaterialTheme.typography.bodySmall, color = Muted)
        }
        SymbolButton(Symbol.Close, "닫기", onClose, foreground = Muted)
    }
    HorizontalDivider(color = Outline.copy(alpha = .48f))
}

@Composable
internal fun DownloadSheet(
    model: CatalogCheckpoint, authState: AuthState, canSubmit: Boolean, onClose: () -> Unit, onInstall: (InstallRequest) -> Unit
) {
    val bytes = (model.sizeKB * 1024).toLong()
    val defaults = remember(model) {
        InstallRequest(model.modelId, model.modelVersionId, model.fileId, model.modelName, model.versionName,
            bytes, model.sha256, thumbnailUrl = model.thumbnailUrl)
    }
    var iterations by rememberSaveable { mutableIntStateOf(defaults.iterations) }
    var lcm by rememberSaveable { mutableStateOf(defaults.lcm) }
    var keep by rememberSaveable { mutableStateOf(defaults.keepSource) }
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
    val installedSize = Formatter.formatShortFileSize(LocalContext.current, OUTPUT_BYTES + if (keep) bytes else 0L)

    MarketSheet(onClose) {
        ModelHeading(model.modelName, model.versionName, model.thumbnailUrl, onClose)
        SwitchOption(Symbol.Bolt, "LCM LoRA 적용", lcm, "적은 스텝으로 이미지를 생성할 수 있어요.") { lcm = it }
        HorizontalDivider(color = Outline.copy(alpha = .38f))
        Row(Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = if (advancedExpanded) "접기" else "펼치기") {
                advancedExpanded = !advancedExpanded
            }
            .semantics { stateDescription = if (advancedExpanded) "펼쳐짐" else "접힘" }
            .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("고급 옵션", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Box(Modifier.rotate(if (advancedExpanded) 180f else 0f)) { SymbolView(Symbol.Chevron, Muted) }
        }
        if (advancedExpanded) {
            HqqSlider(iterations) { iterations = it }
            HorizontalDivider(color = Outline.copy(alpha = .38f))
            SwitchOption(Symbol.Drive, "변환 후 원본 보관", keep) { keep = it }
        }
        if (authState !is AuthState.Connected || !authState.modelsRead) {
            Text(if (authState is AuthState.Connected) "모델 다운로드 권한을 받기 위해 Civitai에 한 번 더 연결해요."
                else "다운로드하려면 Civitai 계정 연결이 필요해요.",
                color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 10.dp))
        }
        Button(onClick = { onInstall(defaults.copy(iterations = iterations, lcm = lcm, keepSource = keep)) },
            enabled = canSubmit, colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Ink),
            modifier = Modifier.padding(top = 14.dp).fillMaxWidth().heightIn(min = 50.dp)) {
            SymbolView(Symbol.Download, LocalContentColor.current)
            Spacer(Modifier.width(8.dp))
            Text(buildAnnotatedString {
                append("다운로드")
                withStyle(MaterialTheme.typography.labelMedium.toSpanStyle()) { append("  ·  약 $installedSize") }
            })
        }
    }
}

@Composable
private fun SwitchOption(icon: Symbol, label: String, checked: Boolean, description: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange)
        .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SymbolView(icon)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            if (description != null) Text(description, color = Muted, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = null,
            colors = SwitchDefaults.colors(checkedTrackColor = Accent, checkedThumbColor = Ink))
    }
}
