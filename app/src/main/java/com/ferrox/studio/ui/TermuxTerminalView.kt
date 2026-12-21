package com.ferrox.studio.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.Typeface
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.ferrox.studio.NativeCore
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

private fun ensurePrefixLayout(workspacePath: String, prefixPath: String): File {
    val prefixDir = File(prefixPath).apply { mkdirs() }
    listOf(
        "bin",
        "etc",
        "lib",
        "share",
        "tmp",
        "var/lib/apt/lists",
        "var/lib/dpkg",
        "var/cache/apt/archives"
    ).forEach { File(prefixDir, it).mkdirs() }

    val shrc = File(workspacePath, ".ferrox_shrc")
    shrc.writeText(
        """
        export PREFIX="$prefixPath"
        export HOME="$workspacePath"
        export ZDOTDIR="$workspacePath"
        export TMPDIR="$prefixPath/tmp"
        export LD_LIBRARY_PATH="$prefixPath/lib"
        export TERMINFO="$prefixPath/share/terminfo"
        export TERMINFO_DIRS="$prefixPath/share/terminfo:/system/etc/terminfo"
        export PATH="$prefixPath/bin:/system/bin:/system/xbin"
        stty sane 2>/dev/null || true
        stty erase '^?' 2>/dev/null || true
        stty -ixon 2>/dev/null || true
        if [ -n "${'$'}ZSH_VERSION" ]; then
          setopt PROMPT_PERCENT 2>/dev/null || true
          if [ -f "${'$'}PREFIX/share/terminfo/x/xterm-256color" ]; then
            PROMPT='%F{cyan}%~%f %F{green}%#%f '
          else
            PROMPT='%~ %# '
          fi
          HISTFILE="${'$'}HOME/.zsh_history"
          HISTSIZE=2000
          SAVEHIST=2000
          bindkey -e 2>/dev/null || true
          bindkey '^?' backward-delete-char 2>/dev/null || true
          bindkey '^H' backward-delete-char 2>/dev/null || true
          bindkey '^[[3~' delete-char 2>/dev/null || true
          bindkey '^[[D' backward-char 2>/dev/null || true
          bindkey '^[[C' forward-char 2>/dev/null || true
          bindkey '^[[A' up-line-or-history 2>/dev/null || true
          bindkey '^[[B' down-line-or-history 2>/dev/null || true
          bindkey '^[[H' beginning-of-line 2>/dev/null || true
          bindkey '^[[F' end-of-line 2>/dev/null || true
          bindkey '^[OH' beginning-of-line 2>/dev/null || true
          bindkey '^[OF' end-of-line 2>/dev/null || true
        else
          export PS1='~ $ '
        fi
        _ferrox_seq=0
        _ferrox_bridge() {
          _cmd="$1"
          shift
          _tmpdir="${'$'}PREFIX/tmp"
          mkdir -p "${'$'}_tmpdir" 2>/dev/null || true
          _req_tmp="${'$'}_tmpdir/bridge.req.tmp"
          _req="${'$'}_tmpdir/bridge.req"
          _out="${'$'}_tmpdir/bridge.out"
          _rc="${'$'}_tmpdir/bridge.rc"
          _done="${'$'}_tmpdir/bridge.done"
          _prog="${'$'}_tmpdir/bridge.progress"
          rm -f "${'$'}_req_tmp" "${'$'}_out" "${'$'}_rc" "${'$'}_done" "${'$'}_prog"
          _joined="${'$'}_cmd"
          for _arg in "${'$'}@"; do
            case "${'$'}_arg" in
              *" "*|*"	"*) _joined="${'$'}_joined '${'$'}_arg'" ;;
              *) _joined="${'$'}_joined ${'$'}_arg" ;;
            esac
          done
          printf '%s\n%s\n' "${'$'}PWD" "${'$'}_joined" > "${'$'}_req_tmp"
          mv -f "${'$'}_req_tmp" "${'$'}_req"
          _ferrox_seq=${'$'}(( _ferrox_seq + 1 ))
          printf '\033]2;__FERROX_BRIDGE_%s__\007' "${'$'}_ferrox_seq"
          _n=0
          _idle=0
          _plines=0
          while [ ! -f "${'$'}_done" ] && [ "${'$'}_n" -lt 3000 ] && [ "${'$'}_idle" -lt 600 ]; do
            if [ -f "${'$'}_prog" ]; then
              _cur=$(wc -l < "${'$'}_prog" 2>/dev/null || echo 0)
              _cur=${'$'}{_cur:-0}
              if [ "${'$'}_cur" -gt "${'$'}_plines" ]; then
                sed -n "${'$'}((_plines + 1)),${'$'}{_cur}p" "${'$'}_prog" 2>/dev/null
                _plines="${'$'}_cur"
                _idle=0
              else
                _idle=${'$'}((_idle + 1))
              fi
            else
              _idle=${'$'}((_idle + 1))
            fi
            sleep 0.1 2>/dev/null || sleep 1
            _n=${'$'}((_n + 1))
          done
          if [ ! -f "${'$'}_done" ]; then
            echo "[Ferrox] Tempo esgotado aguardando '${'$'}_cmd'."
            rm -f "${'$'}_req" "${'$'}_req_tmp" "${'$'}_prog"
            printf '\033]2;Ferrox PTY\007'
            return 124
          fi
          if [ -f "${'$'}_out" ]; then cat "${'$'}_out"; fi
          _code=0
          if [ -f "${'$'}_rc" ]; then _code=$(cat "${'$'}_rc" 2>/dev/null); fi
          rm -f "${'$'}_done" "${'$'}_out" "${'$'}_rc" "${'$'}_prog"
          printf '\033]2;Ferrox PTY\007'
          return "${'$'}{_code:-0}"
        }
        _ferrox_run_tool() {
          _t="$1"; shift
          _b="${'$'}PREFIX/bin/${'$'}_t"
          if [ -x "${'$'}_b" ] && ! grep -q "Ferrox Rust built-in shim" "${'$'}_b" 2>/dev/null; then
            "${'$'}_b" "${'$'}@"
          else
            _ferrox_bridge "${'$'}_t" "${'$'}@"
          fi
        }
        pkg() { _ferrox_bridge pkg "${'$'}@"; }
        apt() { _ferrox_bridge apt "${'$'}@"; }
        apt-get() { _ferrox_bridge apt-get "${'$'}@"; }
        zip() { _ferrox_run_tool zip "${'$'}@"; }
        unzip() { _ferrox_run_tool unzip "${'$'}@"; }
        sha256sum() { _ferrox_run_tool sha256sum "${'$'}@"; }
        git() { _ferrox_run_tool git "${'$'}@"; }
        curl() { _ferrox_run_tool curl "${'$'}@"; }
        wget() { _ferrox_run_tool wget "${'$'}@"; }
        which() { _ferrox_run_tool which "${'$'}@"; }
        uname() { _ferrox_run_tool uname "${'$'}@"; }
        whoami() { _ferrox_run_tool whoami "${'$'}@"; }
        if [ -z "${'$'}ZSH_VERSION" ] && [ -z "${'$'}FERROX_NO_ZSH" ] && [ -x "${'$'}PREFIX/bin/zsh" ]; then
          export SHELL="${'$'}PREFIX/bin/zsh"
          exec "${'$'}PREFIX/bin/zsh" -i
        fi
        """.trimIndent() + "\n",
        Charsets.UTF_8
    )
    File(workspacePath, ".zshrc").writeText(
        "if [ -f \"\$HOME/.ferrox_shrc\" ]; then . \"\$HOME/.ferrox_shrc\"; fi\n",
        Charsets.UTF_8
    )
    return shrc
}

private data class NativeTermuxEnv(
    val prefix: File,
    val home: File,
    val shell: File
)

private fun detectNativeTermuxEnv(): NativeTermuxEnv? = runCatching {
    val prefix = File("/data/data/com.termux/files/usr")
    val home = File("/data/data/com.termux/files/home")
    if (!prefix.isDirectory || !prefix.canRead()) return@runCatching null
    val shell = listOf("zsh", "bash", "login", "sh")
        .map { File(prefix, "bin/$it") }
        .firstOrNull { it.isFile && it.canExecute() }
        ?: return@runCatching null
    NativeTermuxEnv(prefix = prefix, home = home, shell = shell)
}.getOrNull()

object TermuxSessionController {
    private val ANSI_REGEX = Regex("\u001B\[[0-?]*[ -/]*[@-~]|\u001B\][^\u0007]*\u0007")
    @Volatile
    private var sessionRef: WeakReference<TerminalSession>? = null

    fun attach(session: TerminalSession) {
        sessionRef = WeakReference(session)
    }

    fun detach(session: TerminalSession) {
        if (sessionRef?.get() === session) {
            sessionRef = null
        }
    }

    fun isAttached(): Boolean = sessionRef?.get()?.isRunning == true

    fun writeCommand(command: String): Boolean {
        val s = sessionRef?.get() ?: return false
        return runCatching {
            s.write(if (command.endsWith("\n")) command else command + "\n")
            true
        }.getOrDefault(false)
    }

    fun getCleanTranscript(maxLines: Int = 120): String {
        val s = sessionRef?.get() ?: return ""
        val raw = runCatching { s.emulator?.screen?.transcriptText.orEmpty() }.getOrDefault("")
        val clean = ANSI_REGEX.replace(raw, "").replace("\r", "")
        return clean.lines()
            .filter { it.isNotBlank() }
            .takeLast(maxLines)
            .joinToString("\n")
    }
}

private fun relPathFromPwd(workspacePath: String, pwd: String): String {
    val ws = runCatching { File(workspacePath).canonicalPath }.getOrDefault(workspacePath)
    val cur = runCatching { File(pwd).canonicalPath }.getOrDefault(pwd)
    if (cur == ws) return ""
    val prefix = ws.trimEnd('/') + "/"
    return if (cur.startsWith(prefix)) cur.removePrefix(prefix) else ""
}

@Composable
fun EmbeddedTermuxPty(
    workspacePath: String,
    prefixPath: String,
    envMap: Map<String, String>,
    bridgeEnvJson: String,
    onBackToChat: () -> Unit = {},
    onToast: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var ctrlArmed by remember { mutableStateOf(false) }
    var altArmed by remember { mutableStateOf(false) }
    var sessionSeed by remember { mutableIntStateOf(0) }
    var terminalViewRef by remember { mutableStateOf<TerminalView?>(null) }
    var bootstrapBusy by remember { mutableStateOf(false) }

    val nativeTermux = remember(sessionSeed) { detectNativeTermuxEnv() }

    val shrcFile = remember(workspacePath, prefixPath, sessionSeed, nativeTermux) {
        if (nativeTermux == null) ensurePrefixLayout(workspacePath, prefixPath) else null
    }

    val envJsonString = remember(envMap, bridgeEnvJson) {
        if (bridgeEnvJson.isNotBlank()) bridgeEnvJson
        else JSONObject().apply {
            envMap.forEach { (k, v) -> put(k, v) }
        }.toString()
    }

    LaunchedEffect(prefixPath, nativeTermux) {
        if (nativeTermux != null) return@LaunchedEffect
        val marker = File(prefixPath, ".ferrox_bootstrapped")
        val zshBin = File(prefixPath, "bin/zsh")
        val terminfoFile = File(prefixPath, "share/terminfo/x/xterm-256color")
        if (!marker.exists() || !zshBin.exists() || !terminfoFile.exists()) {
            bootstrapBusy = true
            val res = withContext(Dispatchers.IO) {
                NativeCore.runCommand(workspacePath, prefixPath, "", "pkg bootstrap", envJsonString)
            }
            if (res.ok) {
                runCatching { marker.writeText("1", Charsets.UTF_8) }
                sessionSeed += 1
            }
            bootstrapBusy = false
        }
    }

    val bridgeBusy = remember(prefixPath) { AtomicBoolean(false) }

    val dispatchBridgeIfReady: () -> Unit = remember(workspacePath, prefixPath, envJsonString) {
        {
            if (bridgeBusy.compareAndSet(false, true)) {
                val tmpDir = File(prefixPath, "tmp").apply { mkdirs() }
                val reqFile = File(tmpDir, "bridge.req")
                val runFile = File(tmpDir, "bridge.run")
                val claimed = reqFile.exists() && (reqFile.renameTo(runFile) || runCatching {
                    reqFile.copyTo(runFile, overwrite = true)
                    reqFile.delete()
                    true
                }.getOrDefault(false))
                if (!claimed) {
                    bridgeBusy.set(false)
                } else {
                    scope.launch(Dispatchers.IO) {
                        var outText = ""
                        var okFlag = false
                        try {
                            val lines = runCatching { runFile.readLines(Charsets.UTF_8) }.getOrNull().orEmpty()
                            runCatching { runFile.delete() }
                            val reqPwd = lines.getOrNull(0).orEmpty().ifBlank { workspacePath }
                            val reqCmd = lines.getOrNull(1).orEmpty().trim()
                            if (reqCmd.isNotEmpty()) {
                                val cwdRel = relPathFromPwd(workspacePath, reqPwd)
                                val res = NativeCore.runCommand(
                                    workspaceDir = workspacePath,
                                    prefixDir = prefixPath,
                                    cwdRel = cwdRel,
                                    commandLine = reqCmd,
                                    envJson = envJsonString
                                )
                                okFlag = res.ok
                                outText = res.output
                            } else {
                                okFlag = true
                            }
                        } catch (e: Throwable) {
                            okFlag = false
                            outText = "Erro interno no bridge: ${e.message ?: e.javaClass.simpleName}"
                        } finally {
                            runCatching {
                                File(tmpDir, "bridge.out").writeText(
                                    if (outText.endsWith("\n") || outText.isEmpty()) outText else outText + "\n",
                                    Charsets.UTF_8
                                )
                                File(tmpDir, "bridge.rc").writeText(if (okFlag) "0" else "1", Charsets.UTF_8)
                                File(tmpDir, "bridge.done").writeText("1", Charsets.UTF_8)
                            }
                            bridgeBusy.set(false)
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(prefixPath, workspacePath, envJsonString, nativeTermux) {
        if (nativeTermux != null) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val reqFile = File(File(prefixPath, "tmp"), "bridge.req")
            while (isActive) {
                if (reqFile.exists()) {
                    dispatchBridgeIfReady()
                }
                delay(40L)
            }
        }
    }

    val sessionClient = remember(context, workspacePath, prefixPath, envJsonString) {
        object : TerminalSessionClient {
            override fun onTextChanged(changedSession: TerminalSession) {
                terminalViewRef?.onScreenUpdated()
            }

            override fun onTitleChanged(changedSession: TerminalSession) {
                if (changedSession.title?.startsWith("__FERROX_BRIDGE_") == true) {
                    dispatchBridgeIfReady()
                }
            }

            override fun onSessionFinished(finishedSession: TerminalSession) {
                onToast("Sessao PTY finalizada.")
            }

            override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
                if (text.isNullOrEmpty()) return
                val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cb.setPrimaryClip(ClipData.newPlainText("Ferrox PTY", text))
                onToast("Copiado do terminal.")
            }

            override fun onPasteTextFromClipboard(session: TerminalSession?) {
                val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val txt = cb.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                if (!txt.isNullOrEmpty()) {
                    session?.write(txt)
                }
            }

            override fun onBell(session: TerminalSession) {}
            override fun onColorsChanged(session: TerminalSession) {}
            override fun onTerminalCursorStateChange(state: Boolean) {}
            override fun getTerminalCursorStyle(): Int = 0

            override fun logError(tag: String?, message: String?) {
                Log.e(tag ?: "TermuxPTY", message ?: "")
            }

            override fun logWarn(tag: String?, message: String?) {
                Log.w(tag ?: "TermuxPTY", message ?: "")
            }

            override fun logInfo(tag: String?, message: String?) {
                Log.i(tag ?: "TermuxPTY", message ?: "")
            }

            override fun logDebug(tag: String?, message: String?) {
                Log.d(tag ?: "TermuxPTY", message ?: "")
            }

            override fun logVerbose(tag: String?, message: String?) {
                Log.v(tag ?: "TermuxPTY", message ?: "")
            }

            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {
                Log.e(tag ?: "TermuxPTY", message ?: "", e)
            }

            override fun logStackTrace(tag: String?, e: Exception?) {
                Log.e(tag ?: "TermuxPTY", "", e)
            }
        }
    }

    val session = remember(workspacePath, prefixPath, sessionSeed, nativeTermux) {
        if (nativeTermux != null) {
            val tPrefix = nativeTermux.prefix.absolutePath
            val tHome = nativeTermux.home.absolutePath
            val startDir = if (File(workspacePath).let { it.isDirectory && it.canWrite() }) workspacePath else tHome
            val baseEnv = mutableListOf(
                "PREFIX=$tPrefix",
                "HOME=$tHome",
                "FERROX_WORKSPACE=$workspacePath",
                "TMPDIR=$tPrefix/tmp",
                "LD_LIBRARY_PATH=$tPrefix/lib",
                "PATH=$tPrefix/bin:$tPrefix/bin/applets",
                "TERM=xterm-256color",
                "COLORTERM=truecolor",
                "LANG=en_US.UTF-8",
                "TERMUX_VERSION=0.118.3"
            )
            envMap.forEach { (k, v) ->
                if (k.matches(Regex("^[A-Za-z_][A-Za-z0-9_]*$")) &&
                    k !in setOf("HOME", "ZDOTDIR", "PWD", "PREFIX", "TMPDIR", "ENV", "LD_LIBRARY_PATH", "PS1", "PATH")
                ) {
                    baseEnv += "$k=$v"
                }
            }
            val shellArgs = if (nativeTermux.shell.name == "login") emptyArray() else arrayOf("-l")
            TerminalSession(
                nativeTermux.shell.absolutePath,
                startDir,
                shellArgs,
                baseEnv.toTypedArray(),
                2000,
                sessionClient
            )
        } else {
            val baseEnv = mutableListOf(
                "HOME=$workspacePath",
                "ZDOTDIR=$workspacePath",
                "PWD=$workspacePath",
                "PREFIX=$prefixPath",
                "TMPDIR=$prefixPath/tmp",
                "ENV=${shrcFile!!.absolutePath}",
                "LD_LIBRARY_PATH=$prefixPath/lib",
                "TERMINFO=$prefixPath/share/terminfo",
                "TERMINFO_DIRS=$prefixPath/share/terminfo:/system/etc/terminfo",
                "SSL_CERT_FILE=$prefixPath/etc/tls/cert.pem",
                "CURL_CA_BUNDLE=$prefixPath/etc/tls/cert.pem",
                "PS1=~ \$ ",
                "PATH=$prefixPath/bin:/system/bin:/system/xbin",
                "TERM=xterm-256color",
                "LANG=C.UTF-8"
            )
            envMap.forEach { (k, v) ->
                if (k.matches(Regex("^[A-Za-z_][A-Za-z0-9_]*$")) &&
                    k !in setOf("HOME", "ZDOTDIR", "PWD", "PREFIX", "TMPDIR", "ENV", "LD_LIBRARY_PATH", "PS1", "PATH")
                ) {
                    baseEnv += "$k=$v"
                }
            }
            TerminalSession(
                "/system/bin/sh",
                workspacePath,
                arrayOf("-i"),
                baseEnv.toTypedArray(),
                2000,
                sessionClient
            )
        }
    }

    val viewClient = remember(context) {
        object : TerminalViewClient {
            private var textSizePx = 28

            override fun onScale(scale: Float): Float {
                if (scale < 0.9f || scale > 1.1f) {
                    val next = (textSizePx * scale).toInt().coerceIn(18, 52)
                    textSizePx = next
                    terminalViewRef?.setTextSize(next)
                    return 1.0f
                }
                return scale
            }

            override fun onSingleTapUp(e: MotionEvent?) {
                terminalViewRef?.let { tv ->
                    tv.requestFocus()
                    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                    imm.showSoftInput(tv, InputMethodManager.SHOW_IMPLICIT)
                }
            }

            override fun shouldBackButtonBeMappedToEscape(): Boolean = false
            override fun shouldEnforceCharBasedInput(): Boolean = false
            override fun shouldUseCtrlSpaceWorkaround(): Boolean = true
            override fun isTerminalViewSelected(): Boolean = true
            override fun copyModeChanged(copyMode: Boolean) {}

            override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?): Boolean = false
            override fun onKeyUp(keyCode: Int, e: KeyEvent?): Boolean = false
            override fun onLongPress(event: MotionEvent?): Boolean = false

            override fun readControlKey(): Boolean {
                val active = ctrlArmed
                ctrlArmed = false
                return active
            }

            override fun readAltKey(): Boolean {
                val active = altArmed
                altArmed = false
                return active
            }

            override fun readShiftKey(): Boolean = false
            override fun readFnKey(): Boolean = false
            override fun onCodePoint(
                codePoint: Int,
                ctrlDown: Boolean,
                session: TerminalSession?
            ): Boolean = false

            override fun onEmulatorSet() {
                terminalViewRef?.setTerminalCursorBlinkerState(true, true)
            }

            override fun logError(tag: String?, message: String?) {
                Log.e(tag ?: "TermuxView", message ?: "")
            }

            override fun logWarn(tag: String?, message: String?) {
                Log.w(tag ?: "TermuxView", message ?: "")
            }

            override fun logInfo(tag: String?, message: String?) {
                Log.i(tag ?: "TermuxView", message ?: "")
            }

            override fun logDebug(tag: String?, message: String?) {
                Log.d(tag ?: "TermuxView", message ?: "")
            }

            override fun logVerbose(tag: String?, message: String?) {
                Log.v(tag ?: "TermuxView", message ?: "")
            }

            override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {
                Log.e(tag ?: "TermuxView", message ?: "", e)
            }

            override fun logStackTrace(tag: String?, e: Exception?) {
                Log.e(tag ?: "TermuxView", "", e)
            }
        }
    }

    DisposableEffect(session) {
        TermuxSessionController.attach(session)
        onDispose {
            TermuxSessionController.detach(session)
            runCatching { session.finishIfRunning() }
        }
    }

    val zshActive = remember(prefixPath, sessionSeed, bootstrapBusy) {
        File(prefixPath, "bin/zsh").canExecute()
    }

    Column(modifier = Modifier.fillMaxSize().background(CanvasBg)) {
        Row(
            modifier = Modifier.fillMaxWidth().background(SurfaceBg).border(1.dp, HairlineBorder).padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconButton(onClick = onBackToChat, modifier = Modifier.size(30.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar ao Chat", tint = AccentEmerald, modifier = Modifier.size(18.dp))
            }
            Text(
                when {
                    nativeTermux != null -> "Termux · ${nativeTermux.shell.name}"
                    bootstrapBusy -> "Preparando terminal..."
                    zshActive -> "Sandbox · zsh"
                    else -> "Sandbox · sh"
                },
                color = if (bootstrapBusy) AccentCyan else AccentEmerald,
                fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { session.write("clear\n") }, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.CleaningServices, "Limpar", tint = TextSecondary, modifier = Modifier.size(16.dp))
            }
            IconButton(onClick = { sessionSeed += 1 }, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Default.Refresh, "Reiniciar", tint = TextSecondary, modifier = Modifier.size(16.dp))
            }
        }
        AndroidView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(CanvasBg),
            update = { tv ->
                if (tv.currentSession !== session) {
                    tv.attachSession(session)
                    tv.updateSize()
                }
            },
            factory = { ctx ->
                TerminalView(ctx, null).apply {
                    setBackgroundColor(AndroidColor.parseColor("#07090D"))
                    setTextSize(28)
                    setTypeface(Typeface.MONOSPACE)
                    setTerminalViewClient(viewClient)
                    attachSession(session)
                    isFocusable = true
                    isFocusableInTouchMode = true
                    terminalViewRef = this
                    post {
                        requestFocus()
                        updateSize()
                    }
                }
            }
        )

        // Barra semi-rolante em blocos (switch) estilo Termux original
        val pagerState = rememberPagerState(pageCount = { 3 })

        @Composable
        fun TermKeyBox(label: String, active: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
            Box(
                modifier = modifier.height(34.dp).clip(RoundedCornerShape(6.dp))
                    .background(if (active) AccentEmerald else ElevatedBg)
                    .border(1.dp, HairlineBorder, RoundedCornerShape(6.dp))
                    .clickable(onClick = onClick),
                contentAlignment = Alignment.Center
            ) {
                Text(label, color = if (active) CanvasBg else TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth().background(SurfaceBg).border(1.dp, HairlineBorder).padding(horizontal = 6.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth()) { page ->
                when (page) {
                    0 -> Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TermKeyBox("Esc", modifier = Modifier.weight(1f)) { session.write("\u001b") }
                            TermKeyBox("Tab", modifier = Modifier.weight(1f)) { session.write("\t") }
                            TermKeyBox("←", modifier = Modifier.weight(1f)) { session.write("\u001b[D") }
                            TermKeyBox("↑", modifier = Modifier.weight(1f)) { session.write("\u001b[A") }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TermKeyBox("Ctrl", active = ctrlArmed, modifier = Modifier.weight(1f)) { ctrlArmed = !ctrlArmed }
                            TermKeyBox("Alt", active = altArmed, modifier = Modifier.weight(1f)) { altArmed = !altArmed }
                            TermKeyBox("→", modifier = Modifier.weight(1f)) { session.write("\u001b[C") }
                            TermKeyBox("↓", modifier = Modifier.weight(1f)) { session.write("\u001b[B") }
                        }
                    }
                    1 -> Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TermKeyBox("/", modifier = Modifier.weight(1f)) { session.write("/") }
                            TermKeyBox("-", modifier = Modifier.weight(1f)) { session.write("-") }
                            TermKeyBox("|", modifier = Modifier.weight(1f)) { session.write("|") }
                            TermKeyBox("~", modifier = Modifier.weight(1f)) { session.write("~") }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TermKeyBox("&&", modifier = Modifier.weight(1f)) { session.write("&& ") }
                            TermKeyBox(">", modifier = Modifier.weight(1f)) { session.write("> ") }
                            TermKeyBox("*", modifier = Modifier.weight(1f)) { session.write("*") }
                            TermKeyBox("^C", modifier = Modifier.weight(1f)) { session.write("\u0003") }
                        }
                    }
                    else -> Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TermKeyBox("pkg", modifier = Modifier.weight(1f)) { session.write("pkg ") }
                            TermKeyBox("git", modifier = Modifier.weight(1f)) { session.write("git ") }
                            TermKeyBox("zsh", modifier = Modifier.weight(1f)) { session.write("zsh\n") }
                            TermKeyBox("curl", modifier = Modifier.weight(1f)) { session.write("curl ") }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TermKeyBox("ls", modifier = Modifier.weight(1f)) { session.write("ls -la\n") }
                            TermKeyBox("pwd", modifier = Modifier.weight(1f)) { session.write("pwd\n") }
                            TermKeyBox("HOME", modifier = Modifier.weight(1f)) { session.write("\$HOME") }
                            TermKeyBox("^D", modifier = Modifier.weight(1f)) { session.write("\u0004") }
                        }
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                repeat(3) { idx ->
                    val selected = pagerState.currentPage == idx
                    Box(modifier = Modifier.padding(horizontal = 3.dp).width(if (selected) 16.dp else 6.dp).height(4.dp).clip(CircleShape).background(if (selected) AccentEmerald else HairlineBorder))
                }
            }
        }
    }
}
