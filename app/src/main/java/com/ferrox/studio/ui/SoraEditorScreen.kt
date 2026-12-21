package com.ferrox.studio.ui

import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.ViewSidebar
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.ferrox.studio.NativeCore
import com.ferrox.studio.WorkspaceEntry
import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import kotlinx.coroutines.launch

private fun applyCarbonScheme(editor: CodeEditor) {
    val scheme = editor.colorScheme
    scheme.setColor(EditorColorScheme.WHOLE_BACKGROUND, AndroidColor.parseColor("#07090D"))
    scheme.setColor(EditorColorScheme.LINE_NUMBER_BACKGROUND, AndroidColor.parseColor("#0D1119"))
    scheme.setColor(EditorColorScheme.LINE_NUMBER, AndroidColor.parseColor("#64748B"))
    scheme.setColor(EditorColorScheme.LINE_NUMBER_CURRENT, AndroidColor.parseColor("#10B981"))
    scheme.setColor(EditorColorScheme.CURRENT_LINE, AndroidColor.parseColor("#131A26"))
    scheme.setColor(EditorColorScheme.TEXT_NORMAL, AndroidColor.parseColor("#E2E8F0"))
    scheme.setColor(EditorColorScheme.SELECTION_INSERT, AndroidColor.parseColor("#10B981"))
    scheme.setColor(EditorColorScheme.SELECTION_HANDLE, AndroidColor.parseColor("#10B981"))
    scheme.setColor(EditorColorScheme.SELECTED_TEXT_BACKGROUND, AndroidColor.parseColor("#1E3A5F"))
    scheme.setColor(EditorColorScheme.KEYWORD, AndroidColor.parseColor("#C084FC"))
    scheme.setColor(EditorColorScheme.FUNCTION_NAME, AndroidColor.parseColor("#60A5FA"))
    scheme.setColor(EditorColorScheme.LITERAL, AndroidColor.parseColor("#34D399"))
    scheme.setColor(EditorColorScheme.COMMENT, AndroidColor.parseColor("#64748B"))
    scheme.setColor(EditorColorScheme.OPERATOR, AndroidColor.parseColor("#22D3EE"))
    scheme.setColor(EditorColorScheme.ANNOTATION, AndroidColor.parseColor("#FBBF24"))
    scheme.setColor(EditorColorScheme.IDENTIFIER_VAR, AndroidColor.parseColor("#F8FAFC"))
    scheme.setColor(EditorColorScheme.IDENTIFIER_NAME, AndroidColor.parseColor("#E2E8F0"))
    scheme.setColor(EditorColorScheme.HTML_TAG, AndroidColor.parseColor("#F472B6"))
    scheme.setColor(EditorColorScheme.ATTRIBUTE_NAME, AndroidColor.parseColor("#FBBF24"))
    scheme.setColor(EditorColorScheme.ATTRIBUTE_VALUE, AndroidColor.parseColor("#34D399"))
    scheme.setColor(EditorColorScheme.LINE_DIVIDER, AndroidColor.parseColor("#1E293B"))
    scheme.setColor(EditorColorScheme.BLOCK_LINE, AndroidColor.parseColor("#1E293B"))
}

@Composable
fun SoraEditorScreen(
    filePath: String?,
    diskContent: String,
    editorSeedVersion: Int,
    projectLabel: String,
    sidebarOpen: Boolean,
    onSidebarOpenChange: (Boolean) -> Unit,
    sidebarDirRel: String,
    sidebarEntries: List<WorkspaceEntry>,
    onNavigateSidebar: (String) -> Unit,
    onOpenSidebarEntry: (WorkspaceEntry) -> Unit,
    onRefreshSidebar: () -> Unit,
    onCreateNewFile: () -> Unit,
    onCloseFile: () -> Unit,
    onPathChange: (String) -> Unit,
    onSave: (path: String, content: String, closeAfter: Boolean) -> Unit,
    onSendToAi: (String, String, Int) -> Unit,
    onPreviewHtml: (String) -> Unit,
    onBackToChat: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    var editorRef by remember { mutableStateOf<CodeEditor?>(null) }
    var diffText by remember { mutableStateOf<String?>(null) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameDraft by remember(filePath) { mutableStateOf(filePath.orEmpty()) }
    var tokenEstimate by remember { mutableIntStateOf(0) }

    val activePath = filePath.orEmpty()
    val fileExt = activePath.substringAfterLast('.', "").lowercase()
    val isHtml = fileExt in setOf("html", "htm", "svg")

    LaunchedEffect(editorSeedVersion, filePath) {
        if (filePath != null) {
            editorRef?.let { ed ->
                ed.setText(diskContent)
                ed.setEditorLanguage(FerroxSyntaxLanguage(fileExt))
                applyCarbonScheme(ed)
            }
            tokenEstimate = NativeCore.countTokens(diskContent)
        } else {
            editorRef?.setEditorLanguage(EmptyLanguage())
            editorRef?.setText("")
            tokenEstimate = 0
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            editorRef?.setEditorLanguage(EmptyLanguage())
            editorRef?.release()
            editorRef = null
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(CanvasBg)) {
        // Editor top toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SurfaceBg)
                .border(1.dp, HairlineBorder)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBackToChat, modifier = Modifier.size(34.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar ao Chat", tint = AccentEmerald, modifier = Modifier.size(19.dp))
            }
            IconButton(
                onClick = {
                    val next = !sidebarOpen
                    onSidebarOpenChange(next)
                    if (next) onRefreshSidebar()
                },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    Icons.Default.ViewSidebar,
                    contentDescription = "Painel de arquivos",
                    tint = if (sidebarOpen) AccentEmerald else TextSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }

            if (filePath != null) {
                FileLanguageIcon(
                    fileName = activePath.substringAfterLast('/'),
                    isDirectory = false,
                    size = 24.dp
                )
                Spacer(Modifier.width(8.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            renameDraft = activePath
                            showRenameDialog = true
                        }
                ) {
                    Text(
                        activePath,
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "~$tokenEstimate tokens · ${fileExt.ifBlank { "txt" }.uppercase()}",
                        color = AccentEmerald,
                        fontSize = 10.sp
                    )
                }
                IconButton(onClick = { editorRef?.undo() }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.AutoMirrored.Filled.Undo, "Desfazer", tint = TextSecondary, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { editorRef?.redo() }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.AutoMirrored.Filled.Redo, "Refazer", tint = TextSecondary, modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = {
                        val current = editorRef?.text?.toString() ?: diskContent
                        scope.launch {
                            diffText = NativeCore.diff(diskContent, current, activePath.ifBlank { "arquivo" })
                        }
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(Icons.Default.CompareArrows, "Ver Diff", tint = AccentCyan, modifier = Modifier.size(18.dp))
                }
                if (isHtml) {
                    IconButton(
                        onClick = {
                            val current = editorRef?.text?.toString() ?: diskContent
                            onPreviewHtml(current)
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.Visibility, "Preview", tint = AccentEmerald, modifier = Modifier.size(18.dp))
                    }
                }
                IconButton(
                    onClick = {
                        val current = editorRef?.text?.toString() ?: diskContent
                        scope.launch {
                            val tok = NativeCore.countTokens(current)
                            tokenEstimate = tok
                            onSendToAi(activePath.ifBlank { "codigo.txt" }, current, tok)
                        }
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(Icons.Default.Send, "Enviar para IA", tint = AccentCyan, modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = {
                        val current = editorRef?.text?.toString() ?: diskContent
                        onSave(activePath.ifBlank { "codigo.txt" }, current, false)
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(Icons.Default.Save, "Salvar", tint = AccentEmerald, modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = onCloseFile,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(Icons.Default.Close, "Fechar arquivo", tint = DangerRed, modifier = Modifier.size(18.dp))
                }
            } else {
                Text(
                    "Editor · $projectLabel",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onCreateNewFile,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Icon(Icons.Default.NoteAdd, null, tint = AccentEmerald, modifier = Modifier.size(15.dp))
                    Text(" Novo", color = AccentEmerald, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Main Area: Editor Canvas + Click-Outside Scrim + Expandable Left File Drawer
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (filePath == null) {
                // VSCode-style empty editor view
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(CanvasBg),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Icon(
                            Icons.Default.Code,
                            contentDescription = null,
                            tint = AccentEmerald.copy(alpha = 0.65f),
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            "Nenhum arquivo aberto",
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp
                        )
                        Text(
                            "Abra um arquivo pelo painel lateral ou crie um novo para editar com cores de sintaxe.",
                            color = TextSecondary,
                            fontSize = 12.sp
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    onSidebarOpenChange(true)
                                    onRefreshSidebar()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
                            ) {
                                Icon(Icons.Default.FolderOpen, null, tint = Color(0xFF052E1E), modifier = Modifier.size(16.dp))
                                Text("  Arquivos", color = Color(0xFF052E1E), fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            }
                            OutlinedButton(onClick = onCreateNewFile) {
                                Icon(Icons.Default.NoteAdd, null, modifier = Modifier.size(16.dp))
                                Text("  Novo", fontSize = 12.sp)
                            }
                        }
                    }
                }
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        CodeEditor(ctx).apply {
                            typefaceText = Typeface.MONOSPACE
                            typefaceLineNumber = Typeface.MONOSPACE
                            setTextSize(13f)
                            isLineNumberEnabled = true
                            setWordwrap(false)
                            tabWidth = 2
                            setEditorLanguage(FerroxSyntaxLanguage(fileExt))
                            applyCarbonScheme(this)
                            setText(diskContent)
                            editorRef = this
                        }
                    }
                )
            }
            if (sidebarOpen) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            onSidebarOpenChange(false)
                        }
                )
            }
            EditorDrawerVisibility(visible = sidebarOpen) {
                Column(
                    modifier = Modifier
                        .width(225.dp)
                        .fillMaxHeight()
                        .background(SurfaceBg)
                        .border(1.dp, HairlineBorder)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {}
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ElevatedBg)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "EXPLORADOR",
                            color = TextSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onCreateNewFile, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Default.NoteAdd, "Novo arquivo", tint = AccentEmerald, modifier = Modifier.size(15.dp))
                        }
                        IconButton(onClick = onRefreshSidebar, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Default.Refresh, "Atualizar", tint = TextSecondary, modifier = Modifier.size(15.dp))
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (sidebarDirRel.isNotEmpty()) {
                            IconButton(
                                onClick = { onNavigateSidebar(sidebarDirRel.substringBeforeLast('/', "")) },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Subir", tint = AccentCyan, modifier = Modifier.size(14.dp))
                            }
                        }
                        Text(
                            text = if (sidebarDirRel.isBlank()) "/" else "/$sidebarDirRel",
                            color = AccentCyan,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    HorizontalDivider(color = HairlineBorder)

                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(6.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        items(sidebarEntries, key = { it.relPath }) { entry ->
                            val isActive = entry.relPath == filePath
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (isActive) ElevatedBg else Color.Transparent)
                                    .clickable {
                                        if (entry.isDirectory) {
                                            onNavigateSidebar(entry.relPath)
                                        } else {
                                            onOpenSidebarEntry(entry)
                                            onSidebarOpenChange(false)
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                FileLanguageIcon(
                                    fileName = entry.name,
                                    isDirectory = entry.isDirectory,
                                    size = 20.dp
                                )
                                Text(
                                    entry.name,
                                    color = if (isActive) AccentEmerald else TextPrimary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

        }
        // Barra semi-rolante em blocos (switch) para simbolos de codigo
        if (filePath != null) {
            val symPager = rememberPagerState(pageCount = { 2 })
            Column(modifier = Modifier.fillMaxWidth().background(SurfaceBg).border(1.dp, HairlineBorder).padding(horizontal = 6.dp, vertical = 5.dp)) {
                HorizontalPager(state = symPager, modifier = Modifier.fillMaxWidth()) { page ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (page == 0) {
                            listOf("{", "}", "(", ")", "[", "]", ";", "=").forEach { sym ->
                                Box(
                                    modifier = Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(6.dp)).background(ElevatedBg).border(1.dp, HairlineBorder, RoundedCornerShape(6.dp))
                                        .clickable { editorRef?.insertText(sym, sym.length); editorRef?.requestFocus() },
                                    contentAlignment = Alignment.Center
                                ) { Text(sym, color = TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
                            }
                        } else {
                            listOf("  " to "TAB", "\"" to "\"", "'" to "'", "->" to "->", "=>" to "=>", "/" to "/").forEach { (sym, lbl) ->
                                Box(
                                    modifier = Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(6.dp)).background(ElevatedBg).border(1.dp, HairlineBorder, RoundedCornerShape(6.dp))
                                        .clickable { editorRef?.insertText(sym, sym.length); editorRef?.requestFocus() },
                                    contentAlignment = Alignment.Center
                                ) { Text(lbl, color = TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp) }
                            }
                            Box(
                                modifier = Modifier.weight(1.8f).height(34.dp).clip(RoundedCornerShape(6.dp)).background(AccentEmerald.copy(alpha = 0.16f)).border(1.dp, AccentEmerald.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                                    .clickable {
                                        val current = editorRef?.text?.toString() ?: diskContent
                                        onSave(activePath.ifBlank { "codigo.txt" }, current, true)
                                    },
                                contentAlignment = Alignment.Center
                            ) { Text("Salvar", color = AccentEmerald, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold) }
                        }
                    }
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
                        onSave(activePath.ifBlank { "codigo.txt" }, current, false)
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

@Composable
private fun EditorDrawerVisibility(
    visible: Boolean,
    content: @Composable () -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = expandHorizontally(),
        exit = shrinkHorizontally()
    ) {
        content()
    }
}
