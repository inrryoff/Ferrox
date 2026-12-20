package com.gemai.studio.ui

import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.gemai.studio.NativeCore
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import kotlinx.coroutines.launch

private fun applyCarbonScheme(editor: CodeEditor) {
    val scheme = editor.colorScheme
    scheme.setColor(EditorColorScheme.WHOLE_BACKGROUND, AndroidColor.parseColor("#0A0C10"))
    scheme.setColor(EditorColorScheme.LINE_NUMBER_BACKGROUND, AndroidColor.parseColor("#0E1218"))
    scheme.setColor(EditorColorScheme.LINE_NUMBER, AndroidColor.parseColor("#64748B"))
    scheme.setColor(EditorColorScheme.LINE_NUMBER_CURRENT, AndroidColor.parseColor("#10B981"))
    scheme.setColor(EditorColorScheme.CURRENT_LINE, AndroidColor.parseColor("#141923"))
    scheme.setColor(EditorColorScheme.TEXT_NORMAL, AndroidColor.parseColor("#F1F5F9"))
    scheme.setColor(EditorColorScheme.SELECTION_INSERT, AndroidColor.parseColor("#10B981"))
    scheme.setColor(EditorColorScheme.SELECTION_HANDLE, AndroidColor.parseColor("#10B981"))
    scheme.setColor(EditorColorScheme.SELECTED_TEXT_BACKGROUND, AndroidColor.parseColor("#1E3A5F"))
    scheme.setColor(EditorColorScheme.KEYWORD, AndroidColor.parseColor("#22D3EE"))
    scheme.setColor(EditorColorScheme.LITERAL, AndroidColor.parseColor("#34D399"))
    scheme.setColor(EditorColorScheme.COMMENT, AndroidColor.parseColor("#64748B"))
    scheme.setColor(EditorColorScheme.LINE_DIVIDER, AndroidColor.parseColor("#232A38"))
    scheme.setColor(EditorColorScheme.BLOCK_LINE, AndroidColor.parseColor("#1E293B"))
}

@Composable
fun SoraEditorScreen(
    filePath: String,
    diskContent: String,
    editorSeedVersion: Int,
    onPathChange: (String) -> Unit,
    onSave: (String, String) -> Unit,
    onSendToAi: (String, String, Int) -> Unit,
    onPreviewHtml: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var editorRef by remember { mutableStateOf<CodeEditor?>(null) }
    var diffText by remember { mutableStateOf<String?>(null) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameDraft by remember(filePath) { mutableStateOf(filePath) }
    var tokenEstimate by remember { mutableIntStateOf(0) }

    val isHtml = filePath.lowercase().endsWith(".html") ||
        filePath.lowercase().endsWith(".htm") ||
        filePath.lowercase().endsWith(".svg")

    LaunchedEffect(editorSeedVersion, diskContent) {
        editorRef?.setText(diskContent)
        tokenEstimate = NativeCore.countTokens(diskContent)
    }

    DisposableEffect(Unit) {
        onDispose {
            editorRef?.release()
            editorRef = null
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(CanvasBg)) {
        // Editor toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SurfaceBg)
                .border(1.dp, HairlineBorder)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = {
                    renameDraft = filePath
                    showRenameDialog = true
                },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                modifier = Modifier.weight(1f)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        filePath.ifBlank { "sem_titulo.txt" },
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    Text(
                        "~$tokenEstimate tokens  |  Sora Editor",
                        color = AccentEmerald,
                        fontSize = 10.sp
                    )
                }
            }
            IconButton(onClick = { editorRef?.undo() }) {
                Icon(Icons.AutoMirrored.Filled.Undo, "Desfazer", tint = TextSecondary)
            }
            IconButton(onClick = { editorRef?.redo() }) {
                Icon(Icons.AutoMirrored.Filled.Redo, "Refazer", tint = TextSecondary)
            }
            IconButton(onClick = {
                val current = editorRef?.text?.toString() ?: diskContent
                scope.launch {
                    diffText = NativeCore.diff(diskContent, current, filePath.ifBlank { "arquivo" })
                }
            }) {
                Icon(Icons.Default.CompareArrows, "Ver Diff", tint = AccentCyan)
            }
            if (isHtml) {
                IconButton(onClick = {
                    val current = editorRef?.text?.toString() ?: diskContent
                    onPreviewHtml(current)
                }) {
                    Icon(Icons.Default.Visibility, "Preview", tint = AccentEmerald)
                }
            }
            IconButton(onClick = {
                val current = editorRef?.text?.toString() ?: diskContent
                scope.launch {
                    val tok = NativeCore.countTokens(current)
                    tokenEstimate = tok
                    onSendToAi(filePath.ifBlank { "codigo.txt" }, current, tok)
                }
            }) {
                Icon(Icons.Default.Send, "Enviar para IA", tint = AccentCyan)
            }
            IconButton(onClick = {
                val current = editorRef?.text?.toString() ?: diskContent
                onSave(filePath.ifBlank { "codigo.txt" }, current)
            }) {
                Icon(Icons.Default.Save, "Salvar", tint = AccentEmerald)
            }
        }

        // Sora CodeEditor native view
        AndroidView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            factory = { ctx ->
                CodeEditor(ctx).apply {
                    setText(diskContent)
                    typefaceText = Typeface.MONOSPACE
                    typefaceLineNumber = Typeface.MONOSPACE
                    setTextSize(13f)
                    isLineNumberEnabled = true
                    setWordwrap(false)
                    tabWidth = 2
                    applyCarbonScheme(this)
                    editorRef = this
                }
            }
        )

        // Coding quick-symbols strip
        val symbols = listOf("{", "}", "(", ")", "[", "]", ";", "=", "\"", "'", "*", "/", "->", "=>", "  ")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SurfaceBg)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            symbols.forEach { sym ->
                val label = if (sym == "  ") "TAB" else sym
                TextButton(
                    onClick = {
                        editorRef?.insertText(sym, sym.length)
                        editorRef?.requestFocus()
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(ElevatedBg)
                        .border(1.dp, HairlineBorder, RoundedCornerShape(6.dp))
                ) {
                    Text(
                        label,
                        color = TextPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = SurfaceBg,
            title = { Text("Caminho do arquivo", color = TextPrimary) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    placeholder = { Text("ex: src/index.html") }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onPathChange(renameDraft.trim().ifBlank { "sem_titulo.txt" })
                        showRenameDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
                ) { Text("Aplicar", color = Color(0xFF052E1E)) }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("Cancelar") }
            }
        )
    }

    diffText?.let { diff ->
        AlertDialog(
            onDismissRequest = { diffText = null },
            containerColor = SurfaceBg,
            title = { Text("Diff unificado (Rust)", color = TextPrimary) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .background(CanvasBg)
                        .border(1.dp, HairlineBorder, RoundedCornerShape(8.dp))
                        .padding(8.dp)
                ) {
                    diff.split("\n").forEach { line ->
                        val color = when {
                            line.startsWith("+") && !line.startsWith("+++") -> AccentEmerald
                            line.startsWith("-") && !line.startsWith("---") -> DangerRed
                            line.startsWith("@@") -> AccentCyan
                            else -> TextSecondary
                        }
                        Text(
                            line,
                            color = color,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val current = editorRef?.text?.toString() ?: diskContent
                        onSave(filePath.ifBlank { "codigo.txt" }, current)
                        diffText = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
                ) { Text("Salvar no disco", color = Color(0xFF052E1E)) }
            },
            dismissButton = {
                TextButton(onClick = { diffText = null }) { Text("Fechar") }
            }
        )
    }
}
