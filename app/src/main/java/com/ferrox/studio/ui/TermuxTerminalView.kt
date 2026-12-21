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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import org.json.JSONObject
import java.io.File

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
        export TMPDIR="$prefixPath/tmp"
        export PATH="$prefixPath/bin:/system/bin:/system/xbin"
        export PS1='~ $ '

        _ferrox_bridge() {
          _cmd="$1"
          shift
          _req="${'$'}PREFIX/tmp/bridge.req"
          _out="${'$'}PREFIX/tmp/bridge.out"
          _rc="${'$'}PREFIX/tmp/bridge.rc"
          _done="${'$'}PREFIX/tmp/bridge.done"
          rm -f "${'$'}_out" "${'$'}_rc" "${'$'}_done"
          _joined="${'$'}_cmd"
          for _arg in "${'$'}@"; do
            case "${'$'}_arg" in
              *" "*|*"	"*) _joined="${'$'}_joined '${'$'}_arg'" ;;
              *) _joined="${'$'}_joined ${'$'}_arg" ;;
            esac
          done
          printf '%s\n%s\n' "${'$'}PWD" "${'$'}_joined" > "${'$'}_req"
          printf '\033]2;__FERROX_BRIDGE__\007'
          _n=0
          while [ ! -f "${'$'}_done" ] && [ "${'$'}_n" -lt 600 ]; do
            usleep 50000 2>/dev/null || sleep 0.1 2>/dev/null || sleep 1
            _n=${'$'}((_n + 1))
          done
          if [ -f "${'$'}_out" ]; then
            cat "${'$'}_out"
          fi
          _code=0
          if [ -f "${'$'}_rc" ]; then
            _code=$(cat "${'$'}_rc" 2>/dev/null)
          fi
          rm -f "${'$'}_done"
          printf '\033]2;Ferrox PTY\007'
          return "${'$'}{_code:-0}"
        }

        pkg() { _ferrox_bridge pkg "${'$'}@"; }
        apt() { _ferrox_bridge apt "${'$'}@"; }
        zip() { _ferrox_bridge zip "${'$'}@"; }
        unzip() { _ferrox_bridge unzip "${'$'}@"; }
        sha256sum() { _ferrox_bridge sha256sum "${'$'}@"; }
        git() { _ferrox_bridge git "${'$'}@"; }
        curl() { _ferrox_bridge curl "${'$'}@"; }
        wget() { _ferrox_bridge wget "${'$'}@"; }
        which() { _ferrox_bridge which "${'$'}@"; }
        uname() { _ferrox_bridge uname "${'$'}@"; }
        whoami() { _ferrox_bridge whoami "${'$'}@"; }
        """.trimIndent() + "\n",
        Charsets.UTF_8
    )
    return shrc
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
    onToast: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var ctrlArmed by remember { mutableStateOf(false) }
    var altArmed by remember { mutableStateOf(false) }
    var sessionSeed by remember { mutableIntStateOf(0) }
    var terminalViewRef by remember { mutableStateOf<TerminalView?>(null) }

    val shrcFile = remember(workspacePath, prefixPath, sessionSeed) {
        ensurePrefixLayout(workspacePath, prefixPath)
    }

    val envJsonString = remember(envMap, bridgeEnvJson) {
        if (bridgeEnvJson.isNotBlank()) bridgeEnvJson
        else JSONObject().apply {
            envMap.forEach { (k, v) -> put(k, v) }
        }.toString()
    }

    val sessionClient = remember(context, workspacePath, prefixPath, envJsonString) {
        object : TerminalSessionClient {
            override fun onTextChanged(changedSession: TerminalSession) {
                terminalViewRef?.onScreenUpdated()
            }

            override fun onTitleChanged(changedSession: TerminalSession) {
                if (changedSession.title == "__FERROX_BRIDGE__") {
                    val tmpDir = File(prefixPath, "tmp")
                    val reqFile = File(tmpDir, "bridge.req")
                    if (!reqFile.exists()) return
                    val lines = runCatching { reqFile.readLines(Charsets.UTF_8) }.getOrNull() ?: return
                    reqFile.delete()
                    val reqPwd = lines.getOrNull(0).orEmpty().ifBlank { workspacePath }
                    val reqCmd = lines.getOrNull(1).orEmpty().trim()
                    if (reqCmd.isEmpty()) return

                    scope.launch(Dispatchers.IO) {
                        val cwdRel = relPathFromPwd(workspacePath, reqPwd)
                        val res = NativeCore.runCommand(
                            workspaceDir = workspacePath,
                            prefixDir = prefixPath,
                            cwdRel = cwdRel,
                            commandLine = reqCmd,
                            envJson = envJsonString
                        )
                        File(tmpDir, "bridge.out").writeText(
                            if (res.output.endsWith("\n") || res.output.isEmpty()) res.output else res.output + "\n",
                            Charsets.UTF_8
                        )
                        File(tmpDir, "bridge.rc").writeText(if (res.ok) "0" else "1", Charsets.UTF_8)
                        File(tmpDir, "bridge.done").writeText("1", Charsets.UTF_8)
                    }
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

    val session = remember(workspacePath, prefixPath, sessionSeed) {
        val baseEnv = mutableListOf(
            "HOME=$workspacePath",
            "PWD=$workspacePath",
            "PREFIX=$prefixPath",
            "TMPDIR=$prefixPath/tmp",
            "ENV=${shrcFile.absolutePath}",
            "PS1=~ \$ ",
            "PATH=$prefixPath/bin:/system/bin:/system/xbin",
            "TERM=xterm-256color",
            "LANG=C.UTF-8"
        )
        envMap.forEach { (k, v) ->
            if (k.matches(Regex("^[A-Za-z_][A-Za-z0-9_]*$")) &&
                k !in setOf("HOME", "PWD", "PREFIX", "TMPDIR", "ENV", "PS1", "PATH")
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
            override fun shouldEnforceCharBasedInput(): Boolean = true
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
        onDispose {
            runCatching { session.finishIfRunning() }
        }
    }

    Column(modifier = Modifier.fillMaxSize().background(CanvasBg)) {
        // Barra compacta de status + atalhos $PREFIX / pkg
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SurfaceBg)
                .border(1.dp, HairlineBorder)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                "~ $  Termux PTY · \$PREFIX",
                color = AccentEmerald,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = { session.write("pkg bootstrap\n") },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Icon(Icons.Default.SystemUpdateAlt, null, tint = AccentCyan, modifier = Modifier.size(14.dp))
                Text(" Bootstrap", color = AccentCyan, fontSize = 11.sp)
            }
            TextButton(
                onClick = { session.write("clear\n") },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Icon(Icons.Default.CleaningServices, null, tint = TextSecondary, modifier = Modifier.size(14.dp))
            }
            TextButton(
                onClick = { sessionSeed += 1 },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Icon(Icons.Default.Refresh, null, tint = TextSecondary, modifier = Modifier.size(14.dp))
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

        // Termux extra-keys bar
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
            fun ExtraKey(label: String, active: Boolean = false, onClick: () -> Unit) {
                TextButton(
                    onClick = onClick,
                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 2.dp),
                    modifier = Modifier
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

            ExtraKey("ESC") { session.write("\u001b") }
            ExtraKey("TAB") { session.write("\t") }
            ExtraKey("CTRL", active = ctrlArmed) { ctrlArmed = !ctrlArmed }
            ExtraKey("ALT", active = altArmed) { altArmed = !altArmed }
            ExtraKey("↑") { session.write("\u001b[A") }
            ExtraKey("↓") { session.write("\u001b[B") }
            ExtraKey("←") { session.write("\u001b[D") }
            ExtraKey("→") { session.write("\u001b[C") }
            ExtraKey("*") { session.write("*") }
            ExtraKey("/") { session.write("/") }
            ExtraKey("-") { session.write("-") }
            ExtraKey("|") { session.write("|") }
            ExtraKey("&&") { session.write("&& ") }
            ExtraKey(">") { session.write("> ") }
            ExtraKey("^C") { session.write("\u0003") }
            ExtraKey("pkg") { session.write("pkg ") }
            ExtraKey("git") { session.write("git ") }
            ExtraKey("curl") { session.write("curl ") }
            ExtraKey("boot") { session.write("pkg bootstrap\n") }
        }
    }
}
