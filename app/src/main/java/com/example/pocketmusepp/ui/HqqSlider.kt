package com.example.pocketmusepp.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.pocketmusepp.Accent
import com.example.pocketmusepp.Ink
import com.example.pocketmusepp.Muted
import com.example.pocketmusepp.Outline
import com.example.pocketmusepp.Symbol
import com.example.pocketmusepp.SymbolView
import com.example.pocketmusepp.TextMain
import com.example.pocketmusepp.download.iterationChoices
import kotlin.math.abs

private val thumbWidth = 32.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HqqSlider(iterations: Int, onChange: (Int) -> Unit) {
    val range = iterationChoices.first.toFloat()..iterationChoices.last.toFloat()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val dragged by source.collectIsDraggedAsState()
    val focused by source.collectIsFocusedAsState()
    val emphasis by animateFloatAsState(if (pressed || dragged || focused) 1f else 0f, label = "HQQ thumb")

    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SymbolView(Symbol.Layers)
            Column(Modifier.weight(1f)) {
                Text("HQQ 양자화", style = MaterialTheme.typography.titleSmall)
                Text("보정 횟수가 많을수록 변환 시간이 길어져요.", style = MaterialTheme.typography.bodySmall, color = Muted)
            }
        }
        Slider(
            value = iterations.toFloat(),
            onValueChange = { raw -> onChange(iterationChoices.minBy { abs(it - raw) }) },
            valueRange = range,
            steps = iterationChoices.count() - 2,
            interactionSource = source,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics {
                contentDescription = "HQQ 보정 횟수"
                stateDescription = "${iterations}회"
            },
            thumb = {
                Canvas(Modifier.size(thumbWidth)) {
                    val radius = (8f + emphasis).dp.toPx()
                    drawCircle(Accent.copy(alpha = .10f + .10f * emphasis), (12f + 3f * emphasis).dp.toPx())
                    drawCircle(Ink, radius + 1.dp.toPx())
                    drawCircle(TextMain, radius)
                    drawCircle(Ink, 2.dp.toPx())
                }
            },
            track = { state ->
                Canvas(Modifier.fillMaxWidth().height(12.dp)) {
                    fun stop(value: Float): Offset {
                        val fraction = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
                        val x = if (layoutDirection == LayoutDirection.Rtl) 1f - fraction else fraction
                        return Offset(x * size.width, center.y)
                    }
                    val start = stop(range.start)
                    val end = stop(range.endInclusive)
                    val weight = 2.dp.toPx()
                    drawLine(Outline, start, end, weight, StrokeCap.Round)
                    drawLine(Accent, start, stop(state.value), weight, StrokeCap.Round)
                    for (count in iterationChoices) {
                        val point = stop(count.toFloat())
                        if (count < iterations) {
                            drawCircle(Accent, 2.5.dp.toPx(), point)
                        } else if (count > iterations) {
                            drawCircle(Ink, 2.5.dp.toPx(), point)
                            drawCircle(Muted, 2.5.dp.toPx(), point, style = Stroke(1.dp.toPx()))
                        }
                    }
                }
            }
        )
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { }, horizontalArrangement = Arrangement.SpaceBetween) {
            for (count in iterationChoices) {
                Box(Modifier.width(thumbWidth), contentAlignment = Alignment.Center) {
                    Text(count.toString(), style = MaterialTheme.typography.labelSmall,
                        color = if (count == iterations) Accent else Muted)
                }
            }
        }
    }
}
