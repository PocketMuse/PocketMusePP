package com.example.pocketmusepp.ui

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.example.pocketmusepp.R
import com.example.pocketmusepp.Accent
import com.example.pocketmusepp.Muted
import com.example.pocketmusepp.SurfaceRaised
import com.example.pocketmusepp.Symbol
import com.example.pocketmusepp.SymbolView
import com.example.pocketmusepp.catalog.CatalogCheckpoint
import com.example.pocketmusepp.download.ModelInstall
import com.example.pocketmusepp.download.Stage
import com.example.pocketmusepp.download.progressText

@Composable
internal fun ModelArtwork(url: String?, modifier: Modifier = Modifier) {
    Box(modifier.background(SurfaceRaised), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_image), null, Modifier.size(28.dp), tint = Muted)
        AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize())
    }
}

@Composable
internal fun CheckpointCard(model: CatalogCheckpoint, install: ModelInstall?, select: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val context = LocalContext.current
    val state = install?.progressText(context) ?: "설치 전"
    val action = if (install == null) "다운로드" else "설치 상세 보기"
    Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f).clip(shape)
        .clickable(role = Role.Button, onClickLabel = action, onClick = select)
        .semantics { stateDescription = state }
        .border(1.dp, Color.White.copy(alpha = .12f), shape)) {
        ModelArtwork(model.thumbnailUrl, Modifier.matchParentSize())
        Spacer(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to Color.Transparent, .32f to Color.Transparent, .70f to Color.Black.copy(alpha = .55f),
            1f to Color.Black.copy(alpha = .92f)
        )))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
            Text(model.modelName, color = Color.White, fontFamily = FontFamily.Serif,
                fontSize = 21.sp, lineHeight = 23.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 36.dp))
            Spacer(Modifier.height(4.dp))
            val size = Formatter.formatShortFileSize(context, (model.sizeKB * 1024).toLong())
            Text("${model.versionName} · SD 1.5 · $size", color = Color.White.copy(alpha = .86f),
                style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 36.dp))
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(8.dp)) { InstallBadge(install) }
    }
}

@Composable
internal fun InstallBadge(item: ModelInstall?) {
    val stage = item?.stage
    val fraction = item?.total?.takeIf { it > 0 }?.let { (item.bytes.toDouble() / it).toFloat().coerceIn(0f, 1f) }
    val busy = stage == Stage.Downloading || stage == Stage.Converting
    val accent = when (stage) {
        Stage.Failed -> MaterialTheme.colorScheme.error
        Stage.Ready, Stage.Converting, Stage.Downloading -> Accent
        else -> Color.White.copy(alpha = .75f)
    }
    Box(Modifier.size(36.dp).background(Color(0xDE18191D), CircleShape)
        .border(1.dp, accent.copy(alpha = .78f), CircleShape), contentAlignment = Alignment.Center) {
        if (busy && fraction == null) {
            CircularProgressIndicator(modifier = Modifier.fillMaxSize(), color = Accent, strokeWidth = 2.dp)
        } else if (busy && fraction != null) {
            CircularProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxSize(),
                color = Accent, strokeWidth = 2.dp, trackColor = Color.Transparent)
        }
        if (stage == Stage.Downloading && fraction != null) {
            Text("${(fraction * 100).toInt()}%", color = Color.White, fontSize = 10.sp, maxLines = 1)
        } else {
            val icon = when (stage) {
                null, Stage.Downloading -> Symbol.Download
                Stage.Converting -> Symbol.Bolt
                Stage.Ready -> Symbol.Check
                Stage.Failed, Stage.Cancelled -> Symbol.Retry
                else -> Symbol.Clock
            }
            SymbolView(icon, if (stage == Stage.Ready || stage == Stage.Failed) accent else Color.White)
        }
    }
}
