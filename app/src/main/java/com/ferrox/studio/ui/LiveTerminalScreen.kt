package com.ferrox.studio.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material.icons.filled.Keyboard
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.ferrox.studio.NativeCore
import com.ferrox.studio.SecurityVault
import com.ferrox.studio.TermuxBridgeManager
import com.ferrox.studio.TermuxConnectStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject

private class TerminalJsBridge(
    private val onSendInput: (String) -> Unit,
    private val onResize: (Int, Int) -> Unit,
    private val onShowKeyboard: () -> Unit
) {
    @JavascriptInterface
    fun onInput(raw: String) {
        onSendInput(raw)
    }

    @JavascriptInterface
    fun onResize(cols: Int, rows: Int) {
        onResize(cols, rows)
    }

    @JavascriptInterface
    fun onRequestKeyboard() {
        onShowKeyboard()
    }
}

private data class LocalTermLine(
    val text: String,
    val isCommand: Boolean = false,
    val isError: Boolean = false
)

@SuppressLint("SetJavaScriptEnabled")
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
    var showConnectDialog by remember { mutableStateOf(false) }
    var connectError by remember { mutableStateOf("") }
    var termuxMissing by remember { mutableStateOf(!TermuxBridgeManager.isTermuxInstalled(ctx)) }
    var ctrlArmed by remember { mutableStateOf(false) }
    var altArmed by remember { mutableStateOf(false) }
    var connectTrigger by remember { mutableIntStateOf(0) }
    var wsGeneration by remember { mutableIntStateOf(0) }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var webReady by remember { mutableStateOf(false) }
    var hasReceivedPtyBytes by remember { mutableStateOf(false) }
    val pendingChunks = remember { mutableStateListOf<ByteArray>() }
    var termuxCmd by remember { mutableStateOf("") }
    var activeWs by remember { mutableStateOf<WebSocket?>(null) }

    // Default built-in terminal state (works without Termux)
    var localCwd by remember { mutableStateOf("") }
    var localCmd by remember { mutableStateOf("") }
    var localBusy by remember { mutableStateOf(false) }
    val localLogs = remember {
        mutableStateListOf(
            LocalTermLine("Terminal padrao do Ferrox pronto."),
            LocalTermLine("Ferramentas: shell, git, tar, zip, unzip, gzip, diff, sha256sum, grep, find, curl, wget.")
        )
    }
    val localListState = rememberLazyListState()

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

    fun flushPendingChunks(wv: WebView) {
        if (pendingChunks.isEmpty()) return
        val copy = pendingChunks.toList()
        pendingChunks.clear()
        wv.post {
            copy.forEach { chunk ->
                val b64 = Base64.encodeToString(chunk, Base64.NO_WRAP)
                wv.evaluateJavascript("window.FerroxTerm && window.FerroxTerm.writeBase64('$b64');", null)
            }
        }
    }

    fun pushBase64ToWeb(bytes: ByteArray) {
        scope.launch(Dispatchers.Main) {
            hasReceivedPtyBytes = true
            val wv = webViewRef
            if (wv == null || !webReady) {
                pendingChunks.add(bytes)
                while (pendingChunks.size > 200) pendingChunks.removeAt(0)
                return@launch
            }
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            wv.evaluateJavascript("window.FerroxTerm && window.FerroxTerm.writeBase64('$b64');", null)
        }
    }

    fun pushNoticeToWeb(line: String) {
        scope.launch(Dispatchers.Main) {
            val wv = webViewRef
            val escaped = JSONObject.quote(line + "\r\n")
            if (wv == null || !webReady) {
                pendingChunks.add((line + "\r\n").toByteArray(Charsets.UTF_8))
                return@launch
            }
            wv.evaluateJavascript("window.FerroxTerm && window.FerroxTerm.writeText($escaped);", null)
        }
    }

    fun showWebKeyboard() {
        val wv = webViewRef ?: return
        wv.post {
            wv.requestFocus()
            val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(wv, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    fun submitTermuxCommand() {
        val ws = activeWs ?: return
        val text = termuxCmd
        termuxCmd = ""
        ws.send(text + "\r")
    }

    fun applyModifiersAndSend(raw: String) {
        val ws = activeWs ?: return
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
        ws.send(out)
    }

    fun disconnectTermux() {
        activeWs?.close(1000, "user disconnected")
        activeWs = null
        isConnected = false
        isConnecting = false
        statusLabel = "Desconectado"
    }

    // Attempt silent auto-connect ONLY when token is already saved in the vault
    LaunchedEffect(Unit) {
        if (TermuxBridgeManager.getToken(vault).isNotBlank() && TermuxBridgeManager.isTermuxInstalled(ctx)) {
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
                                pushNoticeToWeb("[ferrox] Conectado ao Termux · 127.0.0.1:${result.health.port}")
                                webViewRef?.evaluateJavascript("window.FerroxTerm && window.FerroxTerm.reportSize();", null)
                                scope.launch {
                                    kotlinx.coroutines.delay(350)
                                    if (myGen == wsGeneration && isConnected && !hasReceivedPtyBytes) {
                                        activeWs?.send("\r")
                                    }
                                }
                            }
                        }

                        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                            if (myGen != wsGeneration) return
                            pushBase64ToWeb(bytes.toByteArray())
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            if (myGen != wsGeneration) return
                            pushBase64ToWeb(text.toByteArray(Charsets.UTF_8))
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
                                    pushNoticeToWeb("[ferrox] Conexao encerrada: $detail")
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
            activeWs?.close(1000, "screen disposed")
            activeWs = null
        }
    }

    when {
        // 1. CONNECTED LIVE TERMUX VIEW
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
                        null,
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
                            webViewRef?.evaluateJavascript("window.FerroxTerm && window.FerroxTerm.clear();", null)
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

                Box(modifier = Modifier.weight(1f).fillMaxWidth().background(CanvasBg)) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { context ->
                            WebView(context).apply {
                                isFocusable = true
                                isFocusableInTouchMode = true
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = false
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                setBackgroundColor(android.graphics.Color.parseColor("#0A0807"))
                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        if (view == null) return
                                        webReady = true
                                        flushPendingChunks(view)
                                        view.evaluateJavascript("window.FerroxTerm && window.FerroxTerm.reportSize();", null)
                                    }
                                }
                                addJavascriptInterface(
                                    TerminalJsBridge(
                                        onSendInput = { raw -> activeWs?.send(raw) },
                                        onResize = { cols, rows ->
                                            TermuxBridgeManager.sendResize(activeWs, cols, rows)
                                        },
                                        onShowKeyboard = { showWebKeyboard() }
                                    ),
                                    "FerroxNative"
                                )
                                loadUrl("file:///android_asset/live-terminal.html")
                                webViewRef = this
                                webReady = false
                            }
                        }
                    )
                }

                // Native command input bar (always works on every Android keyboard + paste)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceBg)
                        .border(1.dp, HairlineBorder)
                        .padding(horizontal = 6.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = { showWebKeyboard() },
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(Icons.Default.Keyboard, "Abrir teclado direto no terminal", tint = AccentEmerald, modifier = Modifier.size(18.dp))
                    }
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
                            .size(40.dp)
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
                    ExtraKey("pkg") { applyModifiersAndSend("pkg ") }
                    ExtraKey("git") { applyModifiersAndSend("git ") }
                    ExtraKey("tar") { applyModifiersAndSend("tar ") }
                    ExtraKey("cargo") { applyModifiersAndSend("cargo ") }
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
                    items(localLogs) { line ->
                        SelectionContainer {
                            Text(
                                text = line.text,
                                color = when {
                                    line.isCommand -> AccentEmerald
                                    line.isError -> AccentAmber
                                    else -> TextPrimary
                                },
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }

                // Quick built-in tool chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceBg)
                        .border(1.dp, HairlineBorder)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("ls -la", "git status", "git log", "tar", "zip", "unzip", "diff", "sha256sum", "clear").forEach { chip ->
                        TextButton(
                            onClick = {
                                if (chip in listOf("ls -la", "git status", "git log", "clear")) {
                                    runLocalCommand(chip)
                                } else {
                                    localCmd = "$chip "
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 2.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(ElevatedBg)
                                .border(1.dp, HairlineBorder, RoundedCornerShape(6.dp))
                        ) {
                            Text(chip, color = TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceBg)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = localCmd,
                        onValueChange = { localCmd = it },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        placeholder = {
                            Text("Digite um comando (ex: ls, git, tar, unzip, diff)...", fontSize = 11.5.sp)
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { runLocalCommand(localCmd) })
                    )
                    IconButton(
                        onClick = { runLocalCommand(localCmd) },
                        enabled = !localBusy && localCmd.isNotBlank(),
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (localCmd.isNotBlank() && !localBusy) AccentEmerald else ElevatedBg)
                    ) {
                        if (localBusy) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = AccentCyan)
                        } else {
                            Icon(
                                Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Executar comando",
                                tint = if (localCmd.isNotBlank()) Color(0xFF052E1E) else TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        // 3. CLEAN DISCONNECTED LANDING (NO HIDDEN TERMINAL BEHIND)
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
                        .clip(RoundedCornerShape(16.dp))
                        .background(SurfaceBg)
                        .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
                        .padding(horizontal = 20.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(ElevatedBg)
                            .border(1.dp, AccentEmerald.copy(alpha = 0.5f), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isConnecting) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp, color = AccentEmerald)
                        } else {
                            Icon(Icons.Default.Terminal, null, tint = AccentEmerald, modifier = Modifier.size(28.dp))
                        }
                    }

                    Text(
                        text = if (isConnecting) "Conectando ao Termux..." else "Conecte-se ao Termux",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        textAlign = TextAlign.Center,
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

                    Spacer(Modifier.height(4.dp))

                    Button(
                        onClick = { showConnectDialog = true },
                        enabled = !isConnecting,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
                    ) {
                        Icon(Icons.Default.Link, null, tint = Color(0xFF052E1E), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Conectar ao Termux",
                            color = Color(0xFF052E1E),
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.5.sp
                        )
                    }

                    OutlinedButton(
                        onClick = { useLocalTerminal = true },
                        modifier = Modifier.fillMaxWidth().height(46.dp)
                    ) {
                        Icon(Icons.Default.Terminal, null, tint = AccentCyan, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Usar terminal padrao", color = TextPrimary, fontSize = 13.sp)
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
    onConnect: (Int, String) -> Unit,
    onCopyScript: () -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    var tokenDraft by remember { mutableStateOf("") }
    var portDraft by remember(currentPort) { mutableStateOf(currentPort.toString()) }
    var showAdvanced by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceBg,
        title = {
            Text("Conectar ao Termux", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (errorText.isNotBlank()) {
                    Text(errorText, color = AccentAmber, fontSize = 11.5.sp)
                }

                OutlinedTextField(
                    value = tokenDraft,
                    onValueChange = { tokenDraft = it },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    label = {
                        Text(
                            if (hasToken) "Chave do Termux (salva — cole para trocar)" else "Chave do Termux",
                            fontSize = 12.sp
                        )
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onCopyScript,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, null, tint = AccentCyan, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copiar script", color = AccentCyan, fontSize = 11.5.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(
                        onClick = { showAdvanced = !showAdvanced },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(if (showAdvanced) "Ocultar porta" else "Porta ($currentPort)", color = TextSecondary, fontSize = 11.sp)
                    }
                }

                if (showAdvanced) {
                    OutlinedTextField(
                        value = portDraft,
                        onValueChange = { portDraft = it.filter(Char::isDigit).take(5) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Porta local", fontSize = 11.sp) }
                    )
                }

                if (termuxMissing) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                ctx.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://f-droid.org/packages/com.termux/"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Baixar Termux (F-Droid)", fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val p = portDraft.toIntOrNull()?.coerceIn(1024, 65535) ?: TermuxBridgeManager.DEFAULT_PORT
                    onConnect(p, tokenDraft)
                },
                colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
            ) {
                Text("Conectar", color = Color(0xFF052E1E), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar", color = TextSecondary)
            }
        }
    )
}
