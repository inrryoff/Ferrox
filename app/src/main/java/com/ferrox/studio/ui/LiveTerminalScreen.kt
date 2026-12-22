package com.ferrox.studio.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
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
    private val onResize: (Int, Int) -> Unit
) {
    @JavascriptInterface
    fun onInput(raw: String) {
        onSendInput(raw)
    }

    @JavascriptInterface
    fun onResize(cols: Int, rows: Int) {
        onResize(cols, rows)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LiveTerminalScreen(
    vault: SecurityVault,
    onTokenSaved: () -> Unit,
    onToast: (String) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var port by remember { mutableIntStateOf(TermuxBridgeManager.getPort(ctx)) }
    var statusLabel by remember { mutableStateOf("Conectando...") }
    var isConnected by remember { mutableStateOf(false) }
    var isConnecting by remember { mutableStateOf(false) }
    var showOnboarding by remember { mutableStateOf(false) }
    var onboardingReason by remember { mutableStateOf("") }
    var termuxMissing by remember { mutableStateOf(false) }
    var ctrlArmed by remember { mutableStateOf(false) }
    var altArmed by remember { mutableStateOf(false) }
    var connectTrigger by remember { mutableIntStateOf(0) }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var activeWs by remember { mutableStateOf<WebSocket?>(null) }

    fun pushBase64ToWeb(bytes: ByteArray) {
        val wv = webViewRef ?: return
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        wv.post {
            wv.evaluateJavascript("window.FerroxTerm && window.FerroxTerm.writeBase64('$b64');", null)
        }
    }

    fun pushNoticeToWeb(line: String) {
        val wv = webViewRef ?: return
        val escaped = JSONObject.quote(line + "\r\n")
        wv.post {
            wv.evaluateJavascript("window.FerroxTerm && window.FerroxTerm.writeText($escaped);", null)
        }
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
        } else if (altArmed && raw.isNotEmpty()) {
            out = "" + raw
            altArmed = false
        }
        ws.send(out)
    }

    LaunchedEffect(connectTrigger, port) {
        activeWs?.close(1000, "reconnect")
        activeWs = null
        isConnected = false
        isConnecting = true
        statusLabel = "Verificando 127.0.0.1:$port..."

        when (val result = TermuxBridgeManager.ensureDaemonRunning(ctx, vault, port)) {
            is TermuxConnectStatus.TermuxNotInstalled -> {
                isConnecting = false
                statusLabel = "Termux nao instalado"
                termuxMissing = true
                onboardingReason = "Instale o Termux oficial (F-Droid / GitHub) e execute o setup uma unica vez."
                showOnboarding = true
            }
            is TermuxConnectStatus.TokenMissing -> {
                isConnecting = false
                statusLabel = "Token ausente"
                termuxMissing = false
                onboardingReason = "O daemon esta ativo em 127.0.0.1:${result.port}, mas falta salvar TERMUX_DAEMON_TOKEN no Cofre."
                showOnboarding = true
            }
            is TermuxConnectStatus.SetupRequired -> {
                isConnecting = false
                statusLabel = "Configuracao necessaria"
                termuxMissing = false
                onboardingReason = result.reason
                showOnboarding = true
            }
            is TermuxConnectStatus.Online -> {
                val token = TermuxBridgeManager.getToken(vault)
                statusLabel = "Conectando WebSocket..."
                val ws = TermuxBridgeManager.connectWebSocket(
                    port = result.health.port,
                    token = token,
                    listener = object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            scope.launch(Dispatchers.Main) {
                                isConnected = true
                                isConnecting = false
                                showOnboarding = false
                                statusLabel = "Online · 127.0.0.1:${result.health.port}"
                                webViewRef?.evaluateJavascript("window.FerroxTerm && window.FerroxTerm.reportSize();", null)
                            }
                        }

                        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                            pushBase64ToWeb(bytes.toByteArray())
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            pushBase64ToWeb(text.toByteArray(Charsets.UTF_8))
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            scope.launch(Dispatchers.Main) {
                                isConnected = false
                                isConnecting = false
                                val code = response?.code
                                statusLabel = if (code == 401) "Token invalido (401)" else "Desconectado"
                                if (code == 401) {
                                    onboardingReason = "O daemon rejeitou o token Bearer (401). Atualize TERMUX_DAEMON_TOKEN abaixo."
                                    showOnboarding = true
                                } else {
                                    pushNoticeToWeb("[ferrox] Conexao encerrada: ${t.message ?: "offline"}")
                                }
                            }
                        }

                        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                            scope.launch(Dispatchers.Main) {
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

    Column(modifier = Modifier.fillMaxSize().background(CanvasBg)) {
        // Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SurfaceBg)
                .border(1.dp, HairlineBorder)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                Icons.Default.Terminal,
                null,
                tint = if (isConnected) AccentEmerald else AccentAmber,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "Live Termux · $statusLabel",
                color = if (isConnected) AccentEmerald else TextSecondary,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            if (isConnecting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = AccentCyan
                )
            }
            IconButton(
                onClick = { showOnboarding = true },
                modifier = Modifier.size(44.dp)
            ) {
                Icon(Icons.AutoMirrored.Filled.HelpOutline, "Configurar Termux", tint = AccentCyan, modifier = Modifier.size(18.dp))
            }
            IconButton(
                onClick = {
                    webViewRef?.evaluateJavascript("window.FerroxTerm && window.FerroxTerm.clear();", null)
                },
                modifier = Modifier.size(44.dp)
            ) {
                Icon(Icons.Default.CleaningServices, "Limpar tela do terminal", tint = TextSecondary, modifier = Modifier.size(17.dp))
            }
            IconButton(
                onClick = { connectTrigger += 1 },
                modifier = Modifier.size(44.dp)
            ) {
                Icon(Icons.Default.Refresh, "Reconectar ao Termux", tint = TextSecondary, modifier = Modifier.size(18.dp))
            }
        }

        // Terminal WebView canvas
        Box(modifier = Modifier.weight(1f).fillMaxWidth().background(CanvasBg)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = false
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        setBackgroundColor(android.graphics.Color.parseColor("#07090D"))
                        webViewClient = WebViewClient()
                        addJavascriptInterface(
                            TerminalJsBridge(
                                onSendInput = { raw ->
                                    scope.launch(Dispatchers.Main) {
                                        applyModifiersAndSend(raw)
                                    }
                                },
                                onResize = { cols, rows ->
                                    TermuxBridgeManager.sendResize(activeWs, cols, rows)
                                }
                            ),
                            "FerroxNative"
                        )
                        loadUrl("file:///android_asset/live-terminal.html")
                        webViewRef = this
                    }
                }
            )
            if (!isConnected && !isConnecting) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(12.dp))
                        .background(SurfaceBg.copy(alpha = 0.94f))
                        .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Live Terminal desconectado",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    Text(
                        "Usa o Termux oficial em background via 127.0.0.1:$port",
                        color = TextSecondary,
                        fontSize = 11.5.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { connectTrigger += 1 },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
                        ) {
                            Icon(Icons.Default.PlayArrow, null, tint = Color(0xFF052E1E), modifier = Modifier.size(16.dp))
                            Text(" Conectar", color = Color(0xFF052E1E), fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = { showOnboarding = true }) {
                            Text("Configurar", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // Extra-keys toolbar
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
            ExtraKey("cargo") { applyModifiersAndSend("cargo ") }
        }
    }

    if (showOnboarding) {
        TermuxOnboardingDialog(
            reason = onboardingReason,
            termuxMissing = termuxMissing,
            currentPort = port,
            hasToken = TermuxBridgeManager.getToken(vault).isNotBlank(),
            onSaveAndConnect = { newPort, newToken ->
                port = newPort
                TermuxBridgeManager.savePort(ctx, newPort)
                if (newToken.isNotBlank()) {
                    vault.put(TermuxBridgeManager.VAULT_TOKEN_KEY, newToken.trim())
                    onTokenSaved()
                }
                showOnboarding = false
                connectTrigger += 1
            },
            onCopyScript = {
                val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cb.setPrimaryClip(ClipData.newPlainText("Termux Setup", TermuxBridgeManager.ONBOARDING_ONE_LINER))
                onToast("Comando copiado! Cole no Termux uma unica vez.")
            },
            onDismiss = { showOnboarding = false }
        )
    }
}

@Composable
private fun TermuxOnboardingDialog(
    reason: String,
    termuxMissing: Boolean,
    currentPort: Int,
    hasToken: Boolean,
    onSaveAndConnect: (Int, String) -> Unit,
    onCopyScript: () -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    var portDraft by remember(currentPort) { mutableStateOf(currentPort.toString()) }
    var tokenDraft by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceBg,
        title = {
            Text("Configurar Live Terminal (Termux)", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (reason.isNotBlank()) {
                    Text(reason, color = AccentAmber, fontSize = 11.5.sp, lineHeight = 16.sp)
                }
                val checklist = buildString {
                    append(if (termuxMissing) "Termux: ausente" else "Termux: instalado")
                    append(" · ")
                    append(if (hasToken) "Token: salvo" else "Token: pendente")
                    append(" · Porta: $currentPort")
                }
                Text(
                    checklist,
                    color = if (!termuxMissing && hasToken) AccentEmerald else AccentCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "1. Cole o comando abaixo no Termux oficial para ativar allow-external-apps e preparar o daemon Rust:",
                    color = TextSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(CanvasBg)
                        .border(1.dp, HairlineBorder, RoundedCornerShape(8.dp))
                        .padding(8.dp)
                ) {
                    Text(
                        TermuxBridgeManager.ONBOARDING_ONE_LINER,
                        color = AccentEmerald,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        modifier = Modifier.weight(1f),
                        onClick = onCopyScript,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
                    ) {
                        Icon(Icons.Default.ContentCopy, null, tint = Color(0xFF052E1E), modifier = Modifier.size(14.dp))
                        Text("  Copiar script", color = Color(0xFF052E1E), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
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
                            }
                        ) {
                            Text("Baixar Termux", fontSize = 11.5.sp)
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    "2. Depois de rodar 'bash ~/GemAi-Studio/termux-daemon/install.sh', cole o token exibido aqui (salvo no Cofre AES-256-GCM):",
                    color = TextSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp
                )
                OutlinedTextField(
                    value = portDraft,
                    onValueChange = { portDraft = it.filter(Char::isDigit).take(5) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Porta local (padrao 8765)", fontSize = 11.sp) }
                )
                OutlinedTextField(
                    value = tokenDraft,
                    onValueChange = { tokenDraft = it },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    label = {
                        Text(
                            if (hasToken) "TERMUX_DAEMON_TOKEN (ja salvo — cole para trocar)" else "TERMUX_DAEMON_TOKEN",
                            fontSize = 11.sp
                        )
                    }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val p = portDraft.toIntOrNull()?.coerceIn(1024, 65535) ?: TermuxBridgeManager.DEFAULT_PORT
                    onSaveAndConnect(p, tokenDraft)
                },
                colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
            ) {
                Text("Salvar e Conectar", color = Color(0xFF052E1E), fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Fechar", color = TextSecondary)
            }
        }
    )
}
