package com.ferrox.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class LangBadgeStyle(
    val shortLabel: String,
    val accent: Color
)

fun langBadgeForFile(fileName: String): LangBadgeStyle {
    val ext = fileName.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "rs" -> LangBadgeStyle("RS", Color(0xFFFB923C))
        "kt", "kts" -> LangBadgeStyle("KT", Color(0xFFA78BFA))
        "java" -> LangBadgeStyle("JV", Color(0xFFF59E0B))
        "html", "htm" -> LangBadgeStyle("</>", Color(0xFFF87171))
        "css", "scss" -> LangBadgeStyle("#", Color(0xFF38BDF8))
        "js", "mjs", "cjs" -> LangBadgeStyle("JS", Color(0xFFFACC15))
        "jsx" -> LangBadgeStyle("JX", Color(0xFF38BDF8))
        "ts" -> LangBadgeStyle("TS", Color(0xFF60A5FA))
        "tsx" -> LangBadgeStyle("TX", Color(0xFF38BDF8))
        "py" -> LangBadgeStyle("PY", Color(0xFF34D399))
        "sh", "bash", "zsh" -> LangBadgeStyle("$>", Color(0xFF10B981))
        "json" -> LangBadgeStyle("{}", Color(0xFF22D3EE))
        "md", "markdown" -> LangBadgeStyle("MD", Color(0xFFCBD5E1))
        "xml", "svg" -> LangBadgeStyle("<>", Color(0xFFF472B6))
        "c", "h" -> LangBadgeStyle("C", Color(0xFF818CF8))
        "cpp", "cc", "hpp" -> LangBadgeStyle("C+", Color(0xFF818CF8))
        "toml", "yaml", "yml" -> LangBadgeStyle("CF", Color(0xFFFBBF24))
        "zip", "tar", "gz", "xz" -> LangBadgeStyle("ZP", Color(0xFFFBBF24))
        else -> LangBadgeStyle("TX", Color(0xFF94A3B8))
    }
}

@Composable
fun FileLanguageIcon(
    fileName: String,
    isDirectory: Boolean,
    size: Dp = 24.dp
) {
    if (isDirectory) {
        Icon(
            Icons.Default.Folder,
            contentDescription = "Pasta",
            tint = AccentCyan,
            modifier = Modifier.size(size)
        )
        return
    }
    val style = langBadgeForFile(fileName)
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(6.dp))
            .background(style.accent.copy(alpha = 0.14f))
            .border(1.dp, style.accent.copy(alpha = 0.45f), RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = style.shortLabel,
            color = style.accent,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = if (style.shortLabel.length >= 3) 8.sp else 9.5.sp,
            maxLines = 1
        )
    }
}
