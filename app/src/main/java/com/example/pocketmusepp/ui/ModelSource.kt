package com.example.pocketmusepp.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.em
import com.example.pocketmusepp.R

internal enum class ModelSource(val label: String, @DrawableRes val logo: Int) {
    HuggingFace("Hugging Face", R.drawable.provider_huggingface),
    Civitai("Civitai", R.drawable.provider_civitai)
}

@Composable
internal fun SourceDescription(source: ModelSource, details: String, style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified, maxLines: Int = Int.MAX_VALUE) {
    Text(buildAnnotatedString {
        appendInlineContent("source", source.label)
        append('\u00a0')
        append(details)
    }, style = style, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        inlineContent = mapOf("source" to InlineTextContent(
            Placeholder(1.2.em, 1.2.em, PlaceholderVerticalAlign.TextCenter)
        ) { Image(painterResource(source.logo), null, Modifier.fillMaxSize()) }))
}
