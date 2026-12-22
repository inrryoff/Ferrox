package com.ferrox.studio.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Keyboard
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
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

/**
 * Pure Jetpack Compose ANSI/VT100 terminal buffer.
 * Renders as a single AnnotatedString inside SelectionContainer so multi-line
 * text selection & copying works natively across the entire terminal buffer.
 */
private class AnsiTerminalBuffer(private val maxLines: Int = 600) {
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
    private var lineText = AnnotatedString("")
    private val pendingRun = StringBuilder()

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
                p == 0 -> { fg = null; bg = null; bold = false; underline = false }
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
                    fg = xterm256(parts[i + 2]); i += 2
                }
                p == 48 && i + 2 < parts.size && parts[i + 1] == 5 -> {
                    bg = xterm256(parts[i + 2]); i += 2
                }
                p == 38 && i + 4 < parts.size && parts[i + 1] == 2 -> {
                    fg = Color(
                        parts[i + 2].coerceIn(0, 255),
                        parts[i + 3].coerceIn(0, 255),
                        parts[i + 4].coerceIn(0, 255)
                    ); i += 4
                }
                p == 48 && i + 4 < parts.size && parts[i + 1] == 2 -> {
                    bg = Color(
                        parts[i + 2].coerceIn(0, 255),
                        parts[i + 3].coerceIn(0, 255),
                        parts[i + 4].coerceIn(0, 255)
                    ); i += 4
                }
            }
            i += 1
        }
    }

    private fun flushRun() {
        if (pendingRun.isEmpty()) return
        val add = AnnotatedString(pendingRun.toString(), currentStyle())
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
                0 -> when {
                    code == 27 -> { flushRun(); escState = 1; escBuf.setLength(0) }
                    code == 10 -> commitNewLine()
                    code == 13 -> if (!(i + 1 < n && chunk[i + 1].code == 10)) clearCurrentLine()
                    code == 8 -> backspace()
                    code == 7 -> {}
                    code >= 32 || ch == '\t' -> pendingRun.append(if (ch == '\t') "    " else ch.toString())
                }
                1 -> when (ch) {
                    '[' -> { escState = 2; escBuf.setLength(0) }
                    ']' -> { escState = 3; escBuf.setLength(0) }
                    else -> escState = 0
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

    fun buildDocument(cursorSuffix: String = "▌"): AnnotatedString = buildAnnotatedString {
        completedLines.forEachIndexed { _, l ->
            append(l)
            append('\n')
        }
        append(lineText)
        if (cursorSuffix.isNotEmpty()) {
            pushStyle(SpanStyle(color = AccentEmerald, fontWeight = FontWeight.Bold))
            append(cursorSuffix)
            pop()
        }
    }
}

private const val IME_SENTINEL = " "

@Composable
private fun DirectImeCapture(
    focusRequester: FocusRequester,
    onText: (String) -> Unit,
    onBackspace: () -> Unit,
    onEnter: () -> Unit
) {
    // Sentinel-based invisible BasicTextField so every Android IME (Gboard/Samsung/SwiftKey)
    // reliably delivers single chars, pasted multi-char text, Enter, and Backspace directly
    // into the terminal without rendering a separate bottom input bar.
    var fieldValue by remember {
        mutableStateOf(TextFieldValue(IME_SENTINEL, TextRange(IME_SENTINEL.length)))
    }

    BasicTextField(
        value = fieldValue,
        onValueChange = { next ->
            val raw = next.text
            when {
                raw.isEmpty() -> onBackspace()
                raw.contains('\n') -> {
                    val before = raw.removePrefix(IME_SENTINEL).replace("\r", "")
                    val pieces = before.split('\n')
                    pieces.forEachIndexed { idx, part ->
                        if (part.isNotEmpty()) onText(part)
                        if (idx < pieces.lastIndex) onEnter()
                    }
                }
                raw.length > IME_SENTINEL.length && raw.startsWith(IME_SENTINEL) -> {
                    onText(raw.substring(IME_SENTINEL.length))
                }
                raw.length > IME_SENTINEL.length && raw.endsWith(IME_SENTINEL) -> {
                    onText(raw.substring(0, raw.length - IME_SENTINEL.length))
                }
                raw != IME_SENTINEL -> {
                    onText(raw)
                }
            }
            fieldValue = TextFieldValue(IME_SENTINEL, TextRange(IME_SENTINEL.length))
        },
        singleLine = true,
        textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
        cursorBrush = SolidColor(Color.Transparent),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Send
        ),
        keyboardActions = KeyboardActions(
            onSend = {
                onEnter()
                fieldValue = TextFieldValue(IME_SENTINEL, TextRange(IME_SENTINEL.length))
            },
            onDone = {
                onEnter()
                fieldValue = TextFieldValue(IME_SENTINEL, TextRange(IME_SENTINEL.length))
            }
        ),
        modifier = Modifier
            .size(1.dp)
            .alpha(0.01f)
            .focusRequester(focusRequester)
    )
}

/**
 * Exact 3-page swipeable block toolbar from Ferrox 1ac52b60 TermuxTerminalView.kt.
 */
@Composable
private fun TermuxPagerToolbar(
    ctrlArmed: Boolean,
    altArmed: Boolean,
    onToggleCtrl: () -> Unit,
    onToggleAlt: () -> Unit,
    onSendRaw: (String) -> Unit
) {
    val pagerState = rememberPagerState(pageCount = { 3 })

    @Composable
    fun TermKeyBox(label: String, active: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
        Box(
            modifier = modifier
                .height(34.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (active) AccentEmerald else ElevatedBg)
                .border(1.dp, HairlineBorder, RoundedCornerShape(6.dp))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Text(
                label,
                color = if (active) CanvasBg else TextPrimary,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(SurfaceBg)
            .border(1.dp, HairlineBorder)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth()) { page ->
            when (page) {
                0 -> Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TermKeyBox("Esc", modifier = Modifier.weight(1f)) { onSendRaw("\u001b") }
                        TermKeyBox("Tab", modifier = Modifier.weight(1f)) { onSendRaw("\t") }
                        TermKeyBox("←", modifier = Modifier.weight(1f)) { onSendRaw("\u001b[D") }
                        TermKeyBox("↑", modifier = Modifier.weight(1f)) { onSendRaw("\u001b[A") }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TermKeyBox("Ctrl", active = ctrlArmed, modifier = Modifier.weight(1f), onClick = onToggleCtrl)
                        TermKeyBox("Alt", active = altArmed, modifier = Modifier.weight(1f), onClick = onToggleAlt)
                        TermKeyBox("→", modifier = Modifier.weight(1f)) { onSendRaw("\u001b[C") }
                        TermKeyBox("↓", modifier = Modifier.weight(1f)) { onSendRaw("\u001b[B") }
                    }
                }
                1 -> Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TermKeyBox("/", modifier = Modifier.weight(1f)) { onSendRaw("/") }
                        TermKeyBox("-", modifier = Modifier.weight(1f)) { onSendRaw("-") }
                        TermKeyBox("|", modifier = Modifier.weight(1f)) { onSendRaw("|") }
                        TermKeyBox("~", modifier = Modifier.weight(1f)) { onSendRaw("~") }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TermKeyBox("&&", modifier = Modifier.weight(1f)) { onSendRaw("&& ") }
                        TermKeyBox(">", modifier = Modifier.weight(1f)) { onSendRaw("> ") }
                        TermKeyBox("*", modifier = Modifier.weight(1f)) { onSendRaw("*") }
                        TermKeyBox("^C", modifier = Modifier.weight(1f)) { onSendRaw("\u0003") }
                    }
                }
                else -> Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TermKeyBox("pkg", modifier = Modifier.weight(1f)) { onSendRaw("pkg ") }
                        TermKeyBox("git", modifier = Modifier.weight(1f)) { onSendRaw("git ") }
                        TermKeyBox("zsh", modifier = Modifier.weight(1f)) { onSendRaw("zsh\n") }
                        TermKeyBox("curl", modifier = Modifier.weight(1f)) { onSendRaw("curl ") }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TermKeyBox("ls", modifier = Modifier.weight(1f)) { onSendRaw("ls -la\n") }
                        TermKeyBox("pwd", modifier = Modifier.weight(1f)) { onSendRaw("pwd\n") }
                        TermKeyBox("HOME", modifier = Modifier.weight(1f)) { onSendRaw("\$HOME") }
                        TermKeyBox("^D", modifier = Modifier.weight(1f)) { onSendRaw("\u0004") }
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(3) { idx ->
                val selected = pagerState.currentPage == idx
                Box(
                    modifier = Modifier
                        .padding(horizontal = 3.dp)
                        .width(if (selected) 16.dp else 6.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(if (selected) AccentEmerald else HairlineBorder)
                )
            }
        }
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
    val keyboard = LocalSoftwareKeyboardController.current

    var port by remember { mutableIntStateOf(TermuxBridgeManager.getPort(ctx)) }
    var statusLabel by remember { mutableStateOf("Desconectado") }
    var isConnected by remember { mutableStateOf(false) }
    var isConnecting by remember { mutableStateOf(false) }
    var useLocalTerminal by remember { mutableStateOf(false) }
    var termuxMissing by remember { mutableStateOf(false) }
    var permissionMissing by remember { mutableStateOf(false) }
    var askedPermissionOnce by remember { mutableStateOf(false) }
    var connectError by remember { mutableStateOf("") }
    var showConnectDialog by remember { mutableStateOf(false) }
    var ctrlArmed by remember { mutableStateOf(false) }
    var altArmed by remember { mutableStateOf(false) }
    var connectTrigger by remember { mutableIntStateOf(0) }
    var wsGeneration by remember { mutableIntStateOf(0) }

    val runCmdPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            permissionMissing = false
            connectError = ""
            connectTrigger += 1
        } else {
            permissionMissing = true
            connectError = "Permissao RUN_COMMAND negada. Ative em Config. do app → Permissoes adicionais, ou inicie o daemon no Termux."
        }
    }

    var activeWs by remember { mutableStateOf<WebSocket?>(null) }
    var hasReceivedPtyBytes by remember { mutableStateOf(false) }

    // Safe real POSIX workspace dir for the built-in shell (never pass saf:// URI to Rust fs)
    val safeLocalWorkspace = remember(workspaceDir, ctx) {
        if (workspaceDir.startsWith("saf://") || workspaceDir.isBlank()) {
            java.io.File(ctx.filesDir, "workspace").absolutePath
        } else {
            workspaceDir
        }
    }

    // Shared focus requester for direct in-terminal typing (no separate bottom bar)
    val termFocus = remember { FocusRequester() }
    val localFocus = remember { FocusRequester() }

    // Termux live terminal ANSI state (single AnnotatedString = native multi-line selection!)
    val termBuffer = remember { AnsiTerminalBuffer(maxLines = 600) }
    var termDoc by remember { mutableStateOf(AnnotatedString("")) }
    val termScroll = rememberScrollState()
    var lastCols by remember { mutableIntStateOf(0) }
    var lastRows by remember { mutableIntStateOf(0) }

    // Built-in default terminal state (direct inline prompt + full multi-line selection!)
    val localBuffer = remember {
        AnsiTerminalBuffer(maxLines = 600).apply {
            append("Terminal padrao do Ferrox pronto.\r\n")
            append("Ferramentas: shell, git, tar, zip, unzip, gzip, gunzip, diff, sha256sum, grep, find, curl, wget.\r\n")
        }
    }
    var localDoc by remember { mutableStateOf(AnnotatedString("")) }
    var localInput by remember { mutableStateOf("") }
    var localCwd by remember { mutableStateOf("") }
    var localBusy by remember { mutableStateOf(false) }
    val localHistory = remember { mutableStateListOf<String>() }
    var localHistoryIdx by remember { mutableIntStateOf(-1) }
    val localScroll = rememberScrollState()

    fun refreshTermDoc() {
        termDoc = termBuffer.buildDocument(cursorSuffix = "▌")
    }

    fun refreshLocalDoc() {
        val prompt = if (localBusy) "" else (if (localCwd.isBlank()) "~ $ " else "~/$localCwd $ ")
        val baseDoc = localBuffer.buildDocument(cursorSuffix = "")
        localDoc = buildAnnotatedString {
            append(baseDoc)
            if (!localBusy) {
                pushStyle(SpanStyle(color = AccentEmerald, fontWeight = FontWeight.SemiBold))
                append(prompt)
                pop()
                pushStyle(SpanStyle(color = TextPrimary))
                append(localInput)
                pop()
                pushStyle(SpanStyle(color = AccentEmerald, fontWeight = FontWeight.Bold))
                append("▌")
                pop()
            } else {
                pushStyle(SpanStyle(color = AccentCopper))
                append("executando...")
                pop()
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshTermDoc()
        refreshLocalDoc()
    }

    LaunchedEffect(termDoc) {
        termScroll.scrollTo(termScroll.maxValue)
    }

    LaunchedEffect(localDoc) {
        localScroll.scrollTo(localScroll.maxValue)
    }

    fun appendTermText(raw: String) {
        scope.launch(Dispatchers.Main) {
            termBuffer.append(raw)
            refreshTermDoc()
        }
    }

    fun appendTermNotice(line: String, isError: Boolean = false) {
        scope.launch(Dispatchers.Main) {
            val code = if (isError) "31" else "33"
            termBuffer.append("\u001b[${code}m$line\u001b[0m\r\n")
            refreshTermDoc()
        }
    }

    fun focusTerminalInput(target: FocusRequester) {
        runCatching { target.requestFocus() }
        keyboard?.show()
    }

    fun sendToTermux(raw: String) {
        val ws = activeWs
        if (ws == null) {
            appendTermNotice("[ferrox] Sem conexao ativa. Toque em Reconectar.", isError = true)
            return
        }
        val sent = ws.send(raw)
        if (!sent) {
            appendTermNotice("[ferrox] Falha ao enviar ao Termux. Toque em Reconectar.", isError = true)
        }
    }

    fun applyModifiersAndSendTermux(raw: String) {
        var out = raw
        if (ctrlArmed && raw.length == 1) {
            val c = raw[0].lowercaseChar()
            if (c in 'a'..'z') out = (c.code - 'a'.code + 1).toChar().toString()
            ctrlArmed = false
        }
        if (altArmed && out.isNotEmpty()) {
            out = "\u001b$out"
            altArmed = false
        }
        sendToTermux(out)
    }

    fun runLocalCommand(rawCmd: String) {
        val clean = rawCmd.trim()
        val prompt = if (localCwd.isBlank()) "~ $ " else "~/$localCwd $ "
        localBuffer.append("\u001b[32m$prompt\u001b[0m$rawCmd\r\n")
        localInput = ""
        localHistoryIdx = -1
        if (clean.isEmpty()) {
            refreshLocalDoc()
            return
        }
        if (localHistory.lastOrNull() != clean) {
            localHistory.add(clean)
            if (localHistory.size > 80) localHistory.removeAt(0)
        }
        if (clean == "clear" || clean == "cls") {
            localBuffer.clear()
            refreshLocalDoc()
            return
        }
        if (localBusy) {
            refreshLocalDoc()
            return
        }
        localBusy = true
        refreshLocalDoc()
        scope.launch {
            val res = NativeCore.runCommand(
                workspaceDir = safeLocalWorkspace,
                prefixDir = prefixDir,
                cwdRel = localCwd,
                commandLine = clean,
                envJson = vault.exportEnvJson()
            )
            localCwd = res.cwd
            if (res.output.isNotBlank()) {
                val color = if (res.ok) "" else "\u001b[31m"
                val reset = if (res.ok) "" else "\u001b[0m"
                localBuffer.append("$color${res.output}$reset\r\n")
            } else if (!res.ok) {
                localBuffer.append("\u001b[31mComando falhou.\u001b[0m\r\n")
            }
            localBusy = false
            refreshLocalDoc()
        }
    }

    fun handleLocalToolbarKey(raw: String) {
        when (raw) {
            "\u001b[A" -> { // Up history
                if (localHistory.isNotEmpty()) {
                    val nextIdx = if (localHistoryIdx < 0) localHistory.lastIndex else (localHistoryIdx - 1).coerceAtLeast(0)
                    localHistoryIdx = nextIdx
                    localInput = localHistory[nextIdx]
                    refreshLocalDoc()
                }
            }
            "\u001b[B" -> { // Down history
                if (localHistory.isNotEmpty() && localHistoryIdx >= 0) {
                    val nextIdx = localHistoryIdx + 1
                    if (nextIdx >= localHistory.size) {
                        localHistoryIdx = -1
                        localInput = ""
                    } else {
                        localHistoryIdx = nextIdx
                        localInput = localHistory[nextIdx]
                    }
                    refreshLocalDoc()
                }
            }
            "\u0003" -> { // ^C cancels current typed line
                val prompt = if (localCwd.isBlank()) "~ $ " else "~/$localCwd $ "
                localBuffer.append("\u001b[32m$prompt\u001b[0m$localInput^C\r\n")
                localInput = ""
                refreshLocalDoc()
            }
            "\u0004" -> { // ^D clears or exits
                localInput = ""
                refreshLocalDoc()
            }
            "\u001b", "\u001b[C", "\u001b[D", "\t" -> {}
            else -> {
                val cleaned = raw.replace("\r", "\n")
                if (cleaned.contains('\n')) {
                    val parts = cleaned.split('\n')
                    parts.forEachIndexed { idx, part ->
                        localInput += part
                        if (idx < parts.lastIndex) runLocalCommand(localInput)
                    }
                    refreshLocalDoc()
                } else {
                    localInput += cleaned
                    refreshLocalDoc()
                }
            }
        }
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
        permissionMissing = false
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
            is TermuxConnectStatus.PermissionMissing -> {
                isConnecting = false
                statusLabel = "Desconectado"
                termuxMissing = false
                permissionMissing = true
                connectError = "Permita que o Ferrox execute comandos no Termux (ou inicie bash ~/.ferrox/start-daemon.sh no Termux)."
                if (!askedPermissionOnce) {
                    askedPermissionOnce = true
                    runCatching {
                        runCmdPermissionLauncher.launch(TermuxBridgeManager.RUN_COMMAND_PERMISSION)
                    }
                }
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
                                    delay(350)
                                    if (myGen == wsGeneration && isConnected && !hasReceivedPtyBytes) {
                                        webSocket.send("\r")
                                    }
                                }
                                focusTerminalInput(termFocus)
                            }
                        }

                        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                            if (myGen != wsGeneration) return
                            hasReceivedPtyBytes = true
                            appendTermText(bytes.toByteArray().toString(Charsets.UTF_8))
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
        // 1. CONNECTED TO EXTERNAL TERMUX (direct in-terminal input + full multi-line selection + original 3-page toolbar)
        isConnected -> {
            Column(modifier = Modifier.fillMaxSize().background(CanvasBg)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceBg)
                        .border(1.dp, HairlineBorder)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Icon(Icons.Default.Terminal, null, tint = AccentEmerald, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = statusLabel,
                        color = AccentEmerald,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                        maxLines = 1
                    )
                    TextButton(
                        onClick = {
                            disconnectTermux()
                            useLocalTerminal = true
                        },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text("Padrao", color = TextSecondary, fontSize = 11.sp)
                    }
                    IconButton(onClick = { focusTerminalInput(termFocus) }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Keyboard, "Abrir teclado", tint = AccentEmerald, modifier = Modifier.size(17.dp))
                    }
                    IconButton(
                        onClick = {
                            termBuffer.clear()
                            refreshTermDoc()
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Default.CleaningServices, "Limpar terminal", tint = TextSecondary, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = { connectTrigger += 1 }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Refresh, "Reconectar ao Termux", tint = TextSecondary, modifier = Modifier.size(17.dp))
                    }
                    IconButton(onClick = { disconnectTermux() }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.LinkOff, "Desconectar", tint = AccentAmber, modifier = Modifier.size(17.dp))
                    }
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(CanvasBg)
                        .pointerInput(Unit) {
                            // Quick tap focuses direct typing; long-press passes through to SelectionContainer!
                            detectTapGestures(onTap = { focusTerminalInput(termFocus) })
                        }
                ) {
                    val cols = (maxWidth.value / 7.4f).toInt().coerceIn(24, 240)
                    val rows = (maxHeight.value / 17.5f).toInt().coerceIn(8, 120)
                    LaunchedEffect(cols, rows, activeWs) {
                        lastCols = cols
                        lastRows = rows
                        TermuxBridgeManager.sendResize(activeWs, cols, rows)
                    }

                    SelectionContainer(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(termScroll)
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = termDoc,
                                color = TextPrimary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    DirectImeCapture(
                        focusRequester = termFocus,
                        onText = { applyModifiersAndSendTermux(it) },
                        onBackspace = { sendToTermux("\u007f") },
                        onEnter = { sendToTermux("\r") }
                    )
                }

                TermuxPagerToolbar(
                    ctrlArmed = ctrlArmed,
                    altArmed = altArmed,
                    onToggleCtrl = { ctrlArmed = !ctrlArmed },
                    onToggleAlt = { altArmed = !altArmed },
                    onSendRaw = { applyModifiersAndSendTermux(it) }
                )
            }
        }

        // 2. BUILT-IN DEFAULT TERMINAL (direct in-terminal input + full multi-line selection + original 3-page toolbar)
        useLocalTerminal -> {
            Column(modifier = Modifier.fillMaxSize().background(CanvasBg)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceBg)
                        .border(1.dp, HairlineBorder)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Icon(Icons.Default.Terminal, null, tint = AccentCyan, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (localCwd.isBlank()) "Padrao · ~" else "Padrao · ~/$localCwd",
                        color = AccentCyan,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                        maxLines = 1
                    )
                    TextButton(
                        onClick = { showConnectDialog = true },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Icon(Icons.Default.Link, null, tint = AccentEmerald, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("Termux", color = AccentEmerald, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                    IconButton(onClick = { focusTerminalInput(localFocus) }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Keyboard, "Abrir teclado", tint = AccentCyan, modifier = Modifier.size(17.dp))
                    }
                    IconButton(
                        onClick = {
                            localBuffer.clear()
                            localInput = ""
                            refreshLocalDoc()
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Default.CleaningServices, "Limpar terminal", tint = TextSecondary, modifier = Modifier.size(16.dp))
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(CanvasBg)
                        .pointerInput(Unit) {
                            detectTapGestures(onTap = { focusTerminalInput(localFocus) })
                        }
                ) {
                    SelectionContainer(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(localScroll)
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = localDoc,
                                color = TextPrimary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    DirectImeCapture(
                        focusRequester = localFocus,
                        onText = { typed ->
                            localInput += typed.replace("\r", "")
                            refreshLocalDoc()
                        },
                        onBackspace = {
                            if (localInput.isNotEmpty()) {
                                localInput = localInput.dropLast(1)
                                refreshLocalDoc()
                            }
                        },
                        onEnter = { runLocalCommand(localInput) }
                    )
                }

                TermuxPagerToolbar(
                    ctrlArmed = ctrlArmed,
                    altArmed = altArmed,
                    onToggleCtrl = { ctrlArmed = !ctrlArmed },
                    onToggleAlt = { altArmed = !altArmed },
                    onSendRaw = { handleLocalToolbarKey(it) }
                )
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
                            CircularProgressIndicator(modifier = Modifier.size(26.dp), color = AccentEmerald, strokeWidth = 2.5.dp)
                        } else {
                            Icon(Icons.Default.Terminal, null, tint = AccentEmerald, modifier = Modifier.size(28.dp))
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

                    if (permissionMissing && !isConnecting) {
                        Button(
                            onClick = {
                                if (!askedPermissionOnce) {
                                    askedPermissionOnce = true
                                    runCatching {
                                        runCmdPermissionLauncher.launch(TermuxBridgeManager.RUN_COMMAND_PERMISSION)
                                    }
                                } else {
                                    runCatching {
                                        ctx.startActivity(
                                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                                data = Uri.fromParts("package", ctx.packageName, null)
                                            }
                                        )
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald),
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Text("Permitir no Android", color = Color(0xFF1F0D04), fontWeight = FontWeight.SemiBold)
                        }
                    }

                    Button(
                        enabled = !isConnecting,
                        onClick = { showConnectDialog = true },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Icon(Icons.Default.Link, null, tint = Color(0xFF1F0D04), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Conectar ao Termux", color = Color(0xFF1F0D04), fontWeight = FontWeight.SemiBold)
                    }

                    OutlinedButton(
                        onClick = { useLocalTerminal = true },
                        modifier = Modifier.fillMaxWidth().height(48.dp)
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
