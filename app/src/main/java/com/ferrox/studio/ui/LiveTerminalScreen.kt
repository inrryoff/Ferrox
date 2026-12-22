package com.ferrox.studio.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ferrox.studio.NativeCore
import com.ferrox.studio.SecurityVault
import com.ferrox.studio.TermuxBridgeManager
import com.ferrox.studio.TermuxConnectStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject

private data class LocalTermLine(
    val text: String,
    val isCommand: Boolean = false,
    val isError: Boolean = false
)

/**
 * Pure Jetpack Compose ANSI/VT100 terminal buffer.
 * Zero WebView / JS bridge / R8 issues — renders every byte from the Termux PTY directly.
 */
private class AnsiTerminalBuffer(private val maxLines: Int = 800) {
    private val ansi16 = arrayOf(
        Color(0xFF140F0C), Color(0xFFEF4444), Color(0xFFF97316), Color(0xFFFACC15),
        Color(0xFF3B82F6), Color(0xFFA855F7), Color(0xFFFB923C), Color(0xFFE7DDD6),
        Color(0xFF7A6659), Color(0xFFF87171), Color(0xFFFB923C), Color(0xFFFDE047),
        Color(0xFF60A5FA), Color(0xFFC084FC), Color(0xFFFDBA74), Color(0xFFF8F4F0)
    )

    private var fg: Color? = null
    private var bg: Color? = null
    private var bold: Boolean = false
    private var underline: Boolean = false

    private var escState: Int = 0 // 0=normal, 1=ESC, 2=CSI, 3=OSC
    private val escBuf = StringBuilder()
    private val completedLines = mutableListOf<AnnotatedString>()

    private fun currentStyle(): SpanStyle = SpanStyle(
        color = fg ?: Color(0xFFF8F4F0),
        background = bg ?: Color.Transparent,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        textDecoration = if (underline) TextDecoration.Underline else TextDecoration.None
    )

    private fun xterm256(n: Int): Color {
        if (n in 0..15) return ansi16[n]
        if (n in 16..231) {
            val idx = n - 16
            val r = idx / 36
            val g = (idx % 36) / 6
            val b = idx % 6
            val conv = { v: Int -> if (v == 0) 0 else 55 + v * 40 }
            return Color(conv(r), conv(g), conv(b))
        }
        if (n in 232..255) {
            val gray = 8 + (n - 232) * 10
            return Color(gray, gray, gray)
        }
        return Color(0xFFF8F4F0)
    }

    private fun applySgr(paramsRaw: String) {
        val parts = if (paramsRaw.isEmpty()) listOf(0)
        else paramsRaw.split(';').map { it.toIntOrNull() ?: 0 }
        var i = 0
        while (i < parts.size) {
            val p = parts[i]
            when {
                p == 0 -> {
                    fg = null
                    bg = null
                    bold = false
                    underline = false
                }
                p == 1 -> bold = true
                p == 4 -> underline = true
                p == 22 -> bold = false
                p == 24 -> underline = false
                p in 30..37 -> fg = ansi16[p - 30]
                p == 39 -> fg = null
                p in 40..47 -> bg = ansi16[p - 40]
                p == 49 -> bg = null
                p in 90..97 -> fg = ansi16[p - 90 + 8]
                p in 100..107 -> bg = ansi16[p - 100 + 8]
                p == 38 && i + 2 < parts.size && parts[i + 1] == 5 -> {
                    fg = xterm256(parts[i + 2])
                    i += 2
                }
                p == 48 && i + 2 < parts.size && parts[i + 1] == 5 -> {
                    bg = xterm256(parts[i + 2])
                    i += 2
                }
                p == 38 && i + 4 < parts.size && parts[i + 1] == 2 -> {
                    fg = Color(
                        parts[i + 2].coerceIn(0, 255),
                        parts[i + 3].coerceIn(0, 255),
                        parts[i + 4].coerceIn(0, 255)
                    )
                    i += 4
                }
                p == 48 && i + 4 < parts.size && parts[i + 1] == 2 -> {
                    bg = Color(
                        parts[i + 2].coerceIn(0, 255),
                        parts[i + 3].coerceIn(0, 255),
                        parts[i + 4].coerceIn(0, 255)
                    )
                    i += 4
                }
            }
            i += 1
        }
    }

    private var lineText = AnnotatedString("")
    private var pendingRun = StringBuilder()

    private fun flushRun() {
        if (pendingRun.isEmpty()) return
        val style = currentStyle()
        val add = AnnotatedString(pendingRun.toString(), style)
        lineText = AnnotatedString.Builder().apply {
            append(lineText)
            append(add)
        }.toAnnotatedString()
        pendingRun.setLength(0)
    }

    private fun commitNewLine() {
        flushRun()
        completedLines.add(lineText)
        if (completedLines.size > maxLines) {
            completedLines.removeAt(0)
        }
        lineText = AnnotatedString("")
    }

    private fun clearCurrentLine() {
        pendingRun.setLength(0)
        lineText = AnnotatedString("")
    }

    private fun backspace() {
        if (pendingRun.isNotEmpty()) {
            pendingRun.deleteCharAt(pendingRun.length - 1)
        } else if (lineText.isNotEmpty()) {
            lineText = lineText.subSequence(0, lineText.length - 1)
        }
    }

    fun clear() {
        pendingRun.setLength(0)
        lineText = AnnotatedString("")
        completedLines.clear()
        fg = null
        bg = null
        bold = false
        underline = false
        escState = 0
        escBuf.setLength(0)
    }

    fun append(chunk: String) {
        var i = 0
        val n = chunk.length
        while (i < n) {
            val ch = chunk[i]
            val code = ch.code
            when (escState) {
                0 -> {
                    when {
                        code == 27 -> {
                            flushRun()
                            escState = 1
                            escBuf.setLength(0)
                        }
                        code == 10 -> { // LF
                            commitNewLine()
                        }
                        code == 13 -> { // CR
                            if (i + 1 < n && chunk[i + 1].code == 10) {
                                // CRLF handled by next char
                            } else {
                                clearCurrentLine()
                            }
                        }
                        code == 8 -> { // BS
                            backspace()
                        }
                        code == 7 -> { // BEL
                        }
                        code >= 32 || ch == '\t' -> {
                            pendingRun.append(if (ch == '\t') "    " else ch.toString())
                        }
                    }
                }
                1 -> {
                    when (ch) {
                        '[' -> {
                            escState = 2
                            escBuf.setLength(0)
                        }
                        ']' -> {
                            escState = 3
                            escBuf.setLength(0)
                        }
                        else -> escState = 0
                    }
                }
                2 -> {
                    if (code in 0x40..0x7e) {
                        val params = escBuf.toString()
                        when (ch) {
                            'm' -> applySgr(params)
                            'J' -> if (params == "2" || params == "3") clear()
                            'K' -> if (params.isEmpty() || params == "2") clearCurrentLine()
                        }
                        escState = 0
                        escBuf.setLength(0)
                    } else {
                        escBuf.append(ch)
                    }
                }
                3 -> {
                    if (code == 7 || (ch == '\\' && escBuf.isNotEmpty() && escBuf.last() == '\u001b')) {
                        escState = 0
                        escBuf.setLength(0)
                    } else {
                        escBuf.append(ch)
                    }
                }
            }
            i += 1
        }
        flushRun()
    }

    fun snapshot(): List<AnnotatedString> {
        val out = ArrayList<AnnotatedString>(completedLines.size + 1)
        out.addAll(completedLines)
        out.add(lineText)
        return out
    }
}

@Composable
fun LiveTerminalScreen(
    vault: SecurityVault,
    workspaceDir: String,
    prefixDir: String,
    onTokenSaved: () -> Unit,
    onToast: (String) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var port by remember { mutableIntStateOf(TermuxBridgeManager.getPort(ctx)) }
    var statusLabel by remember { mutableStateOf("Desconectado") }
    var isConnected by remember { mutableStateOf(false) }
    var isConnecting by remember { mutableStateOf(false) }
    var useLocalTerminal by remember { mutableStateOf(false) }
    var termuxMissing by remember { mutableStateOf(false) }
    var connectError by remember { mutableStateOf("") }
    var showConnectDialog by remember { mutableStateOf(false) }
    var ctrlArmed by remember { mutableStateOf(false) }
    var altArmed by remember { mutableStateOf(false) }
    var connectTrigger by remember { mutableIntStateOf(0) }
    var wsGeneration by remember { mutableIntStateOf(0) }

    var activeWs by remember { mutableStateOf<WebSocket?>(null) }
    var hasReceivedPtyBytes by remember { mutableStateOf(false) }

    // Native Termux terminal output state (100% Compose — zero WebView!)
    val termBuffer = remember { AnsiTerminalBuffer(maxLines = 800) }
    val termLines = remember { mutableStateListOf<AnnotatedString>() }
    val termListState = rememberLazyListState()
    var termuxCmd by remember { mutableStateOf("") }
    var lastCols by remember { mutableIntStateOf(0) }
    var lastRows by remember { mutableIntStateOf(0) }

    // Local built-in terminal state (when not connected to Termux)
    val localLogs = remember {
        mutableStateListOf(
            LocalTermLine("Terminal padrao do Ferrox pronto."),
            LocalTermLine("Ferramentas locais: shell, git, tar, zip, unzip, gzip, gunzip, diff, sha256sum, grep, find, curl, wget.")
        )
    }
    var localCmd by remember { mutableStateOf("") }
    var localCwd by remember { mutableStateOf("") }
    var localBusy by remember { mutableStateOf(false) }
    val localListState = rememberLazyListState()

    fun refreshTermLines() {
        val snap = termBuffer.snapshot()
        termLines.clear()
        termLines.addAll(snap)
    }

    fun appendTermText(raw: String) {
        scope.launch(Dispatchers.Main) {
            termBuffer.append(raw)
            refreshTermLines()
        }
    }

    fun appendTermNotice(line: String, isError: Boolean = false) {
        scope.launch(Dispatchers.Main) {
            val code = if (isError) "31" else "33"
            termBuffer.append("\u001b[${code}m$line\u001b[0m\r\n")
            refreshTermLines()
        }
    }

    LaunchedEffect(termLines.size) {
        if (termLines.isNotEmpty()) {
            termListState.animateScrollToItem(termLines.lastIndex)
        }
    }

    LaunchedEffect(localLogs.size) {
        if (localLogs.isNotEmpty()) {
            localListState.animateScrollToItem(localLogs.lastIndex)
        }
    }

    fun runLocalCommand(rawCmd: String) {
        val clean = rawCmd.trim()
        if (clean.isEmpty() || localBusy) return
        if (clean == "clear" || clean == "cls") {
            localLogs.clear()
            localCmd = ""
            return
        }
        val promptPrefix = if (localCwd.isBlank()) "~ $" else "~/$localCwd $"
        localLogs.add(LocalTermLine("$promptPrefix $clean", isCommand = true))
        localCmd = ""
        localBusy = true
        scope.launch {
            val res = NativeCore.runCommand(
                workspaceDir = workspaceDir,
                prefixDir = prefixDir,
                cwdRel = localCwd,
                commandLine = clean,
                envJson = vault.exportEnvJson()
            )
            localCwd = res.cwd
            if (res.output.isNotBlank()) {
                res.output.lines().forEach { line ->
                    localLogs.add(LocalTermLine(line, isError = !res.ok))
                }
            } else if (!res.ok) {
                localLogs.add(LocalTermLine("Comando falhou.", isError = true))
            }
            localBusy = false
        }
    }

    fun sendToTermux(raw: String) {
        val ws = activeWs
        if (ws == null) {
            appendTermNotice("[ferrox] Sem conexao ativa com o Termux. Toque em Reconectar.", isError = true)
            return
        }
        val sent = ws.send(raw)
        if (!sent) {
            appendTermNotice("[ferrox] Falha ao enviar dados ao Termux. Toque em Reconectar.", isError = true)
        }
    }

    fun submitTermuxCommand() {
        val text = termuxCmd
        termuxCmd = ""
        sendToTermux(text + "\r")
    }

    fun applyModifiersAndSend(raw: String) {
        var out = raw
        if (ctrlArmed && raw.length == 1) {
            val c = raw[0].lowercaseChar()
            if (c in 'a'..'z') {
                out = (c.code - 'a'.code + 1).toChar().toString()
            }
            ctrlArmed = false
        }
        if (altArmed && out.isNotEmpty()) {
            out = "\u001b$out"
            altArmed = false
        }
        sendToTermux(out)
    }

    fun disconnectTermux() {
        wsGeneration += 1
        activeWs?.close(1000, "user disconnected")
        activeWs = null
        isConnected = false
        isConnecting = false
        statusLabel = "Desconectado"
    }

    LaunchedEffect(Unit) {
        if (TermuxBridgeManager.getToken(vault).isNotBlank()) {
            connectTrigger += 1
        }
    }

    LaunchedEffect(connectTrigger) {
        if (connectTrigger == 0) return@LaunchedEffect
        val myGen = wsGeneration + 1
        wsGeneration = myGen
        activeWs?.close(1000, "reconnecting")
        activeWs = null
        isConnected = false
        isConnecting = true
        connectError = ""
        termuxMissing = !TermuxBridgeManager.isTermuxInstalled(ctx)
        statusLabel = "Conectando..."

        when (val result = TermuxBridgeManager.ensureDaemonRunning(ctx, vault, port)) {
            is TermuxConnectStatus.TermuxNotInstalled -> {
                isConnecting = false
                statusLabel = "Desconectado"
                termuxMissing = true
                connectError = "Termux nao encontrado neste aparelho."
            }
            is TermuxConnectStatus.TokenMissing -> {
                isConnecting = false
                statusLabel = "Desconectado"
                termuxMissing = false
                connectError = "Cole a chave do Termux para conectar."
            }
            is TermuxConnectStatus.SetupRequired -> {
                isConnecting = false
                statusLabel = "Desconectado"
                termuxMissing = false
                connectError = result.reason
            }
            is TermuxConnectStatus.Online -> {
                val token = TermuxBridgeManager.getToken(vault)
                val ws = TermuxBridgeManager.connectWebSocket(
                    port = result.health.port,
                    token = token,
                    listener = object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            scope.launch(Dispatchers.Main) {
                                if (myGen != wsGeneration) return@launch
                                isConnected = true
                                isConnecting = false
                                useLocalTerminal = false
                                showConnectDialog = false
                                connectError = ""
                                hasReceivedPtyBytes = false
                                statusLabel = "Termux · 127.0.0.1:${result.health.port}"
                                termBuffer.clear()
                                appendTermNotice("[ferrox] Conectado ao Termux · 127.0.0.1:${result.health.port}")
                                if (lastCols >= 20 && lastRows >= 6) {
                                    TermuxBridgeManager.sendResize(webSocket, lastCols, lastRows)
                                }
                                scope.launch {
                                    delay(400)
                                    if (myGen == wsGeneration && isConnected && !hasReceivedPtyBytes) {
                                        webSocket.send("\r")
                                    }
                                }
                            }
                        }

                        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                            if (myGen != wsGeneration) return
                            hasReceivedPtyBytes = true
                            val decoded = bytes.toByteArray().toString(Charsets.UTF_8)
                            appendTermText(decoded)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            if (myGen != wsGeneration) return
                            hasReceivedPtyBytes = true
                            appendTermText(text)
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            scope.launch(Dispatchers.Main) {
                                if (myGen != wsGeneration) return@launch
                                isConnected = false
                                isConnecting = false
                                val code = response?.code
                                statusLabel = "Desconectado"
                                if (code == 401 || code == 403) {
                                    connectError = "Chave rejeitada pelo daemon (HTTP $code). Confira o token e tente novamente."
                                    showConnectDialog = true
                                } else {
                                    val detail = listOfNotNull(
                                        code?.let { "HTTP $it" },
                                        t.message?.takeIf { it.isNotBlank() } ?: t::class.java.simpleName
                                    ).joinToString(" · ").ifBlank { "sem resposta" }
                                    appendTermNotice("[ferrox] Conexao encerrada: $detail", isError = true)
                                    connectError = "Falha ao conectar ao Termux ($detail)."
                                }
                            }
                        }

                        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                            scope.launch(Dispatchers.Main) {
                                if (myGen != wsGeneration) return@launch
                                isConnected = false
                                isConnecting = false
                                statusLabel = "Desconectado"
                                appendTermNotice("[ferrox] Sessao encerrada (codigo $code).")
                            }
                        }
                    }
                )
                activeWs = ws
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            wsGeneration += 1
            activeWs?.close(1000, "screen disposed")
            activeWs = null
        }
    }

    when {
        // 1. CONNECTED TO EXTERNAL TERMUX LIVE TERMINAL (100% NATIVE COMPOSE ANSI VIEW)
        isConnected -> {
            Column(modifier = Modifier.fillMaxSize().background(CanvasBg)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceBg)
                        .border(1.dp, HairlineBorder)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        Icons.Default.Terminal,
                        contentDescription = null,
                        tint = AccentEmerald,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = statusLabel,
                        color = AccentEmerald,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            disconnectTermux()
                            useLocalTerminal = true
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("Padrao", color = TextSecondary, fontSize = 11.sp)
                    }
                    IconButton(
                        onClick = {
                            termBuffer.clear()
                            refreshTermLines()
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Default.CleaningServices, "Limpar tela do terminal", tint = TextSecondary, modifier = Modifier.size(17.dp))
                    }
                    IconButton(
                        onClick = { connectTrigger += 1 },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Default.Refresh, "Reconectar ao Termux", tint = TextSecondary, modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = { disconnectTermux() },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Default.LinkOff, "Desconectar do Termux", tint = AccentAmber, modifier = Modifier.size(18.dp))
                    }
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(CanvasBg)
                ) {
                    val cols = (maxWidth.value / 7.4f).toInt().coerceIn(24, 240)
                    val rows = (maxHeight.value / 18f).toInt().coerceIn(8, 120)
                    LaunchedEffect(cols, rows, activeWs) {
                        lastCols = cols
                        lastRows = rows
                        TermuxBridgeManager.sendResize(activeWs, cols, rows)
                    }

                    SelectionContainer(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = termListState,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            itemsIndexed(termLines) { idx, line ->
                                val isLast = idx == termLines.lastIndex
                                Text(
                                    text = if (isLast && line.isEmpty()) AnnotatedString("▌", SpanStyle(color = AccentEmerald)) else line,
                                    color = TextPrimary,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }

                // Native command input bar (always works on every Android keyboard + paste)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceBg)
                        .border(1.dp, HairlineBorder)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = termuxCmd,
                        onValueChange = { termuxCmd = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = {
                            Text("Digite um comando...", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = TextSecondary)
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { submitTermuxCommand() })
                    )
                    IconButton(
                        onClick = { submitTermuxCommand() },
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(AccentEmerald)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, "Enviar comando ao Termux", tint = Color(0xFF1F0D04), modifier = Modifier.size(18.dp))
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceBg)
                        .border(1.dp, HairlineBorder)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    @Composable
                    fun ExtraKey(label: String, a11y: String = label, active: Boolean = false, onClick: () -> Unit) {
                        TextButton(
                            onClick = onClick,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .semantics { contentDescription = a11y }
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (active) AccentEmerald else ElevatedBg)
                                .border(1.dp, HairlineBorder, RoundedCornerShape(6.dp))
                        ) {
                            Text(
                                label,
                                color = if (active) CanvasBg else TextPrimary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    ExtraKey("ENTER", "Enviar Enter") { applyModifiersAndSend("\r") }
                    ExtraKey("ESC", "Tecla Escape") { applyModifiersAndSend("\u001b") }
                    ExtraKey("TAB", "Tecla Tab") { applyModifiersAndSend("\t") }
                    ExtraKey("CTRL", if (ctrlArmed) "Control ativado" else "Ativar Control", active = ctrlArmed) { ctrlArmed = !ctrlArmed }
                    ExtraKey("ALT", if (altArmed) "Alt ativado" else "Ativar Alt", active = altArmed) { altArmed = !altArmed }
                    ExtraKey("↑", "Seta para cima") { applyModifiersAndSend("\u001b[A") }
                    ExtraKey("↓", "Seta para baixo") { applyModifiersAndSend("\u001b[B") }
                    ExtraKey("←", "Seta para esquerda") { applyModifiersAndSend("\u001b[D") }
                    ExtraKey("→", "Seta para direita") { applyModifiersAndSend("\u001b[C") }
                    ExtraKey("/", "Barra") { applyModifiersAndSend("/") }
                    ExtraKey("-", "Hifen") { applyModifiersAndSend("-") }
                    ExtraKey("|", "Pipe") { applyModifiersAndSend("|") }
                    ExtraKey("&&", "E comercial duplo") { applyModifiersAndSend("&& ") }
                    ExtraKey("^C", "Interromper comando Control C") { applyModifiersAndSend("\u0003") }
                    ExtraKey("ls") { sendToTermux("ls -la\r") }
                    ExtraKey("pwd") { sendToTermux("pwd\r") }
                    ExtraKey("pkg") { termuxCmd += "pkg " }
                    ExtraKey("git") { termuxCmd += "git " }
                    ExtraKey("tar") { termuxCmd += "tar " }
                    ExtraKey("cargo") { termuxCmd += "cargo " }
                }
            }
        }

        // 2. BUILT-IN DEFAULT TERMINAL (NO TERMUX REQUIRED)
        useLocalTerminal -> {
            Column(modifier = Modifier.fillMaxSize().background(CanvasBg)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceBg)
                        .border(1.dp, HairlineBorder)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        Icons.Default.Terminal,
                        null,
                        tint = AccentCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (localCwd.isBlank()) "Terminal padrao · ~" else "Terminal padrao · ~/$localCwd",
                        color = AccentCyan,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { showConnectDialog = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Icon(Icons.Default.Link, null, tint = AccentEmerald, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Termux", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                    IconButton(
                        onClick = { localLogs.clear() },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Default.CleaningServices, "Limpar terminal padrao", tint = TextSecondary, modifier = Modifier.size(17.dp))
                    }
                }

                LazyColumn(
                    state = localListState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    itemsIndexed(localLogs) { _, entry ->
                        SelectionContainer {
                            Text(
                                text = entry.text,
                                color = when {
                                    entry.isCommand -> AccentEmerald
                                    entry.isError -> DangerRed
                                    else -> TextPrimary
                                },
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceBg)
                        .border(1.dp, HairlineBorder)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf("ls", "pwd", "git status", "tar", "zip", "unzip", "diff", "grep", "find", "curl", "clear").forEach { quick ->
                        TextButton(
                            onClick = {
                                if (quick == "clear" || quick == "ls" || quick == "pwd" || quick == "git status") {
                                    runLocalCommand(quick)
                                } else {
                                    localCmd = "$quick "
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 3.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(ElevatedBg)
                                .border(1.dp, HairlineBorder, RoundedCornerShape(6.dp))
                        ) {
                            Text(quick, color = TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceBg)
                        .border(1.dp, HairlineBorder)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = localCmd,
                        onValueChange = { localCmd = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = {
                            Text("Comando (shell, git, tar, zip, diff...)", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = TextSecondary)
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { runLocalCommand(localCmd) })
                    )
                    IconButton(
                        enabled = !localBusy && localCmd.isNotBlank(),
                        onClick = { runLocalCommand(localCmd) },
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (!localBusy && localCmd.isNotBlank()) AccentEmerald else ElevatedBg)
                    ) {
                        if (localBusy) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), color = AccentEmerald, strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.AutoMirrored.Filled.Send, "Executar comando", tint = if (localCmd.isNotBlank()) Color(0xFF1F0D04) else TextSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // 3. DISCONNECTED CLEAN SCREEN — NO HIDDEN TERMINAL
        else -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(CanvasBg)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(SurfaceBg)
                        .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(ElevatedBg)
                            .border(1.dp, HairlineBorder, RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isConnecting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                color = AccentEmerald,
                                strokeWidth = 2.5.dp
                            )
                        } else {
                            Icon(
                                Icons.Default.Terminal,
                                contentDescription = null,
                                tint = AccentEmerald,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }

                    Text(
                        text = if (isConnecting) "Conectando..." else "Conecte-se ao Termux",
                        color = TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { heading() }
                    )

                    if (connectError.isNotBlank()) {
                        Text(
                            text = connectError,
                            color = AccentAmber,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                    }

                    Button(
                        enabled = !isConnecting,
                        onClick = { showConnectDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(Icons.Default.Link, null, tint = Color(0xFF1F0D04), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Conectar ao Termux", color = Color(0xFF1F0D04), fontWeight = FontWeight.SemiBold)
                    }

                    OutlinedButton(
                        onClick = { useLocalTerminal = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(Icons.Default.Terminal, null, tint = AccentCyan, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Usar terminal padrao", color = TextPrimary, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }

    if (showConnectDialog) {
        TermuxConnectDialog(
            currentPort = port,
            hasToken = TermuxBridgeManager.getToken(vault).isNotBlank(),
            termuxMissing = termuxMissing,
            errorText = connectError,
            onConnect = { newPort, newToken ->
                port = newPort
                TermuxBridgeManager.savePort(ctx, newPort)
                if (newToken.isNotBlank()) {
                    vault.put(TermuxBridgeManager.VAULT_TOKEN_KEY, newToken.replace(Regex("\\s+"), ""))
                    onTokenSaved()
                }
                showConnectDialog = false
                connectTrigger += 1
            },
            onCopyScript = {
                val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cb.setPrimaryClip(ClipData.newPlainText("Termux Setup", TermuxBridgeManager.ONBOARDING_ONE_LINER))
                onToast("Script copiado.")
            },
            onDismiss = { showConnectDialog = false }
        )
    }
}

@Composable
private fun TermuxConnectDialog(
    currentPort: Int,
    hasToken: Boolean,
    termuxMissing: Boolean,
    errorText: String,
    onConnect: (port: Int, token: String) -> Unit,
    onCopyScript: () -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    var tokenDraft by remember { mutableStateOf("") }
    var portDraft by remember { mutableStateOf(currentPort.toString()) }
    var showPort by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceBg,
        title = {
            Text(
                "Conectar ao Termux",
                color = TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() }
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (errorText.isNotBlank()) {
                    Text(errorText, color = AccentAmber, fontSize = 12.sp)
                }

                OutlinedTextField(
                    value = tokenDraft,
                    onValueChange = { tokenDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    label = {
                        Text(
                            if (hasToken) "Nova chave (opcional)" else "Chave do Termux",
                            fontSize = 12.sp
                        )
                    },
                    placeholder = { Text("Cole a chave aqui", fontSize = 12.sp) }
                )

                TextButton(
                    onClick = { showPort = !showPort },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                ) {
                    Text(
                        if (showPort) "Ocultar porta" else "Porta ($portDraft)",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }

                if (showPort) {
                    OutlinedTextField(
                        value = portDraft,
                        onValueChange = { portDraft = it.filter { ch -> ch.isDigit() } },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Porta local", fontSize = 12.sp) }
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = onCopyScript,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, null, tint = AccentCyan, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copiar script", color = AccentCyan, fontSize = 11.sp)
                    }
                    if (termuxMissing) {
                        TextButton(
                            onClick = {
                                runCatching {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://f-droid.org/packages/com.termux/")))
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text("Baixar Termux", color = AccentEmerald, fontSize = 11.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = hasToken || tokenDraft.isNotBlank(),
                onClick = {
                    val p = portDraft.toIntOrNull()?.coerceIn(1024, 65535) ?: TermuxBridgeManager.DEFAULT_PORT
                    onConnect(p, tokenDraft)
                },
                colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
            ) {
                Text("Conectar", color = Color(0xFF1F0D04), fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar", color = TextSecondary)
            }
        }
    )
}
