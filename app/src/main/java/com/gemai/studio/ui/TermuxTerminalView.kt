package com.gemai.studio.ui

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

@Composable
fun EmbeddedTermuxPty(
    workspacePath: String,
    envMap: Map<String, String>,
    onToast: (String) -> Unit
) {
    val context = LocalContext.current
    var ctrlArmed by remember { mutableStateOf(false) }
    var altArmed by remember { mutableStateOf(false) }
    var terminalViewRef by remember { mutableStateOf<TerminalView?>(null) }

    val sessionClient = remember(context) {
        object : TerminalSessionClient {
            override fun onTextChanged(changedSession: TerminalSession) {
                terminalViewRef?.onScreenUpdated()
            }

            override fun onTitleChanged(changedSession: TerminalSession) {}

            override fun onSessionFinished(finishedSession: TerminalSession) {
                onToast("Sessao PTY finalizada.")
            }

            override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
                if (text.isNullOrEmpty()) return
                val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cb.setPrimaryClip(ClipData.newPlainText("GemAi PTY", text))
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
            override fun setTerminalShellPid(session: TerminalSession, pid: Int) {}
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

    val session = remember(workspacePath) {
        val baseEnv = mutableListOf(
            "HOME=$workspacePath",
            "PWD=$workspacePath",
            "PATH=/system/bin:/system/xbin",
            "TERM=xterm-256color",
            "LANG=C.UTF-8"
        )
        envMap.forEach { (k, v) ->
            if (k.matches(Regex("^[A-Za-z_][A-Za-z0-9_]*$"))) {
                baseEnv += "$k=$v"
            }
        }
        TerminalSession(
            "/system/bin/sh",
            workspacePath,
            arrayOf(),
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

            override fun onKeyDown(keyCode: Int, e: KeyEvent?, session: TerminalSession?): Boolean {
                return false
            }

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
        AndroidView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(CanvasBg),
            factory = { ctx ->
                TerminalView(ctx, null).apply {
                    setBackgroundColor(AndroidColor.parseColor("#0A0C10"))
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
            ExtraKey("CLS") { session.write("clear\n") }
        }
    }
}
