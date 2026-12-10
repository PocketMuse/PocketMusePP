package com.example.pocketmusepp

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal enum class Symbol { Menu, Sidebar, Chat, New, Send, Stop, Play, Delete, Chevron, Download, Bolt, Layers, Check, Clock, Retry, Drive, Close, Info, Share }

@Composable
internal fun SymbolButton(icon: Symbol, label: String, click: () -> Unit, enabled: Boolean = true,
    background: Color = SurfaceRaised, foreground: Color = TextMain) {
    IconButton(onClick = click, enabled = enabled, modifier = Modifier.size(48.dp)
        .semantics { contentDescription = label }) {
        Box(Modifier.size(38.dp).background(background, CircleShape), contentAlignment = Alignment.Center) {
            SymbolView(icon, foreground)
        }
    }
}

@Composable
internal fun SymbolView(icon: Symbol, tint: Color = TextMain) {
    Canvas(Modifier.size(20.dp)) {
        scale(size.width / 24f, size.height / 24f, Offset.Zero) {
            fun line(x: Float, y: Float, x2: Float, y2: Float) =
                drawLine(tint, Offset(x,y), Offset(x2,y2), 1.8f, StrokeCap.Round)
            when (icon) {
                Symbol.Info -> {
                    drawCircle(tint, 9f, Offset(12f,12f), style = Stroke(1.7f))
                    drawCircle(tint, 1.2f, Offset(12f,8f))
                    line(12f,12f,12f,16f)
                }
                Symbol.Share -> {
                    listOf(Offset(5f,12f), Offset(18f,5f), Offset(18f,19f)).forEach {
                        drawCircle(tint, 2.6f, it, style = Stroke(1.7f))
                    }
                    line(7.4f,10.7f,15.6f,6.3f)
                    line(7.4f,13.3f,15.6f,17.7f)
                }
                Symbol.Menu -> { line(3f,8f,21f,8f); line(3f,16f,21f,16f) }
                Symbol.Sidebar -> {
                    drawRoundRect(tint, Offset(2f, 3.5f), Size(20f, 17f), CornerRadius(4f),
                        style = Stroke(1.5f))
                    drawLine(tint, Offset(9f, 4f), Offset(9f, 20f), strokeWidth = 1.5f)
                }
                Symbol.Send -> { line(12f,20f,12f,4f); line(4f,12f,12f,4f); line(12f,4f,20f,12f) }
                Symbol.Stop -> drawRoundRect(tint, Offset(5f,5f), Size(14f,14f), CornerRadius(2f))
                Symbol.Play -> drawPath(Path().apply {
                    moveTo(7f, 4f); lineTo(20f, 12f); lineTo(7f, 20f); close()
                }, tint)
                Symbol.Chevron -> { line(7f,10f,12f,15f); line(12f,15f,17f,10f) }
                Symbol.Download -> {
                    line(12f,3f,12f,15f); line(7f,11f,12f,16f); line(12f,16f,17f,11f)
                    line(4f,20f,20f,20f)
                }
                Symbol.Bolt -> drawPath(Path().apply {
                    moveTo(14f,2f); lineTo(4f,14f); lineTo(11f,14f)
                    lineTo(10f,22f); lineTo(20f,9f); lineTo(13f,9f); close()
                }, tint, style = Stroke(1.6f))
                Symbol.Layers -> {
                    drawPath(Path().apply {
                        moveTo(12f,3f); lineTo(22f,8f); lineTo(12f,13f); lineTo(2f,8f); close()
                    }, tint, style = Stroke(1.6f))
                    line(3f,13f,12f,18f); line(12f,18f,21f,13f)
                    line(3f,17f,12f,22f); line(12f,22f,21f,17f)
                }
                Symbol.Close -> { line(6f,6f,18f,18f); line(18f,6f,6f,18f) }
                Symbol.Check -> { line(4f,12f,9f,17f); line(9f,17f,20f,6f) }
                Symbol.Clock -> {
                    drawCircle(tint, 9f, Offset(12f,12f), style = Stroke(1.6f))
                    line(12f,6f,12f,12f); line(12f,12f,16f,14f)
                }
                Symbol.Retry -> {
                    drawArc(tint, 215f, 290f, false, Offset(4f,4f), Size(16f,16f), style = Stroke(1.6f))
                    line(4f,4f,4f,10f); line(4f,10f,10f,10f)
                }
                Symbol.Drive -> {
                    drawRoundRect(tint, Offset(3f,5f), Size(18f,14f), CornerRadius(2f), style = Stroke(1.6f))
                    line(4f,11f,20f,11f); line(15f,15f,17f,15f)
                }
                Symbol.New -> {
                    drawRoundRect(tint, Offset(3f,5f), Size(15f,16f), CornerRadius(3f), style = Stroke(1.6f))
                    line(11f,13f,20f,4f)
                }
                Symbol.Chat -> drawPath(Path().apply {
                    moveTo(5f,16f)
                    cubicTo(-2f,5f,12f,-1f,19f,6f)
                    cubicTo(26f,14f,16f,22f,9f,18f)
                    lineTo(3f,21f); close()
                }, tint, style = Stroke(1.6f))
                Symbol.Delete -> {
                    line(4f,6f,20f,6f)
                    line(9f,3f,15f,3f)
                    drawRoundRect(tint, Offset(6f,6f), Size(12f,15f), CornerRadius(2f), style = Stroke(1.6f))
                    line(10f,10f,10f,17f)
                    line(14f,10f,14f,17f)
                }
            }
        }
    }
}
