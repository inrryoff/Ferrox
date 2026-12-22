package com.ferrox.studio

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class TermuxDaemonHealth(
    val online: Boolean,
    val version: String = "",
    val ptyActive: Boolean = false,
    val port: Int = TermuxBridgeManager.DEFAULT_PORT,
    val error: String = ""
)

data class TermuxExecResult(
    val ok: Boolean,
    val mode: String,
    val stdout: String,
    val stderr: String,
    val exitCode: Int?,
    val timedOut: Boolean,
    val error: String = ""
)

sealed class TermuxConnectStatus {
    data class Online(val health: TermuxDaemonHealth) : TermuxConnectStatus()
    data object TermuxNotInstalled : TermuxConnectStatus()
    data class TokenMissing(val port: Int) : TermuxConnectStatus()
    data class PermissionMissing(val port: Int) : TermuxConnectStatus()
    data class SetupRequired(val reason: String, val port: Int) : TermuxConnectStatus()
}

object TermuxBridgeManager {
    const val DEFAULT_PORT = 8765
    const val VAULT_TOKEN_KEY = "TERMUX_DAEMON_TOKEN"
    const val PREFS_NAME = "ferrox_termux_bridge"
    const val RUN_COMMAND_PERMISSION = "com.termux.permission.RUN_COMMAND"
    private const val TERMUX_PKG = "com.termux"
    private const val TERMUX_RUN_CMD_ACTION = "com.termux.RUN_COMMAND"
    private const val TERMUX_RUN_CMD_SERVICE = "com.termux.app.RunCommandService"
    private const val DAEMON_START_SCRIPT = "/data/data/com.termux/files/home/.ferrox/start-daemon.sh"
    private const val DAEMON_WORKDIR = "/data/data/com.termux/files/home"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(65, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    private val healthClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(1200, TimeUnit.MILLISECONDS)
            .readTimeout(1500, TimeUnit.MILLISECONDS)
            .build()
    }

    fun getPort(ctx: Context): Int {
        val raw = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt("port", DEFAULT_PORT)
        return raw.coerceIn(1024, 65535)
    }

    fun savePort(ctx: Context, port: Int) {
        val safe = port.coerceIn(1024, 65535)
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt("port", safe)
            .apply()
    }

    fun getToken(vault: SecurityVault): String = vault.get(VAULT_TOKEN_KEY).replace(Regex("\\s+"), "")

    fun hasRunCommandPermission(ctx: Context): Boolean {
        return runCatching {
            ContextCompat.checkSelfPermission(ctx, RUN_COMMAND_PERMISSION) ==
                PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun isTermuxInstalled(ctx: Context): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.packageManager.getPackageInfo(
                    TERMUX_PKG,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                ctx.packageManager.getPackageInfo(TERMUX_PKG, 0)
            }
            true
        }.getOrDefault(false)
    }

    suspend fun checkHealth(port: Int = DEFAULT_PORT): TermuxDaemonHealth =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url("http://127.0.0.1:$port/api/health")
                .get()
                .build()
            runCatching {
                healthClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        return@use TermuxDaemonHealth(
                            online = false,
                            port = port,
                            error = "HTTP ${resp.code}"
                        )
                    }
                    val body = resp.body?.string().orEmpty()
                    val obj = JSONObject(body)
                    TermuxDaemonHealth(
                        online = obj.optBoolean("ok", false),
                        version = obj.optString("version", ""),
                        ptyActive = obj.optBoolean("pty_active", false),
                        port = obj.optInt("port", port)
                    )
                }
            }.getOrElse { err ->
                TermuxDaemonHealth(
                    online = false,
                    port = port,
                    error = err.message ?: "Offline"
                )
            }
        }

    fun startDaemonViaRunCommand(ctx: Context, port: Int): Result<Unit> {
        return runCatching {
            val intent = Intent(TERMUX_RUN_CMD_ACTION).apply {
                setClassName(TERMUX_PKG, TERMUX_RUN_CMD_SERVICE)
                putExtra("com.termux.RUN_COMMAND_PATH", DAEMON_START_SCRIPT)
                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf(port.toString()))
                putExtra("com.termux.RUN_COMMAND_WORKDIR", DAEMON_WORKDIR)
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
                putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
            Unit
        }
    }

    suspend fun ensureDaemonRunning(
        ctx: Context,
        vault: SecurityVault,
        port: Int = getPort(ctx)
    ): TermuxConnectStatus {
        val token = getToken(vault)
        val initial = checkHealth(port)
        if (initial.online) {
            return if (token.isBlank()) {
                TermuxConnectStatus.TokenMissing(port)
            } else {
                TermuxConnectStatus.Online(initial)
            }
        }

        if (!isTermuxInstalled(ctx)) {
            return TermuxConnectStatus.TermuxNotInstalled
        }

        if (!hasRunCommandPermission(ctx)) {
            return TermuxConnectStatus.PermissionMissing(port)
        }

        val dispatch = startDaemonViaRunCommand(ctx, port)
        if (dispatch.isFailure) {
            val err = dispatch.exceptionOrNull()
            if (err is SecurityException || (err?.message?.contains("RUN_COMMAND", ignoreCase = true) == true)) {
                return TermuxConnectStatus.PermissionMissing(port)
            }
            return TermuxConnectStatus.SetupRequired(
                reason = "Nao foi possivel iniciar o daemon no Termux automaticamente. Ative allow-external-apps = true ou rode bash ~/.ferrox/start-daemon.sh no Termux.",
                port = port
            )
        }

        repeat(8) {
            delay(750)
            val h = checkHealth(port)
            if (h.online) {
                return if (token.isBlank()) {
                    TermuxConnectStatus.TokenMissing(port)
                } else {
                    TermuxConnectStatus.Online(h)
                }
            }
        }

        return TermuxConnectStatus.SetupRequired(
            reason = "O daemon nao respondeu em 127.0.0.1:$port. " +
                "Execute o setup inicial no Termux uma unica vez e ative allow-external-apps = true.",
            port = port
        )
    }

    fun connectWebSocket(
        port: Int,
        token: String,
        listener: WebSocketListener
    ): WebSocket {
        val req = Request.Builder()
            .url("ws://127.0.0.1:$port/ws/terminal")
            .addHeader("Authorization", "Bearer $token")
            .build()
        return httpClient.newWebSocket(req, listener)
    }

    fun sendResize(ws: WebSocket?, cols: Int, rows: Int) {
        if (ws == null) return
        val payload = JSONObject()
            .put("type", "resize")
            .put("cols", cols.coerceIn(20, 400))
            .put("rows", rows.coerceIn(5, 200))
            .toString()
        ws.send(payload)
    }

    suspend fun execCommand(
        port: Int,
        token: String,
        command: String,
        mode: String = "visual",
        cwd: String? = null,
        timeoutSecs: Int = 60
    ): TermuxExecResult = withContext(Dispatchers.IO) {
        if (token.isBlank()) {
            return@withContext TermuxExecResult(
                ok = false,
                mode = mode,
                stdout = "",
                stderr = "",
                exitCode = null,
                timedOut = false,
                error = "Token TERMUX_DAEMON_TOKEN ausente no Cofre."
            )
        }
        val payload = JSONObject()
            .put("command", command)
            .put("mode", mode)
            .put("timeout_secs", timeoutSecs.coerceIn(5, 300))
        if (!cwd.isNullOrBlank()) {
            payload.put("cwd", cwd)
        }
        val req = Request.Builder()
            .url("http://127.0.0.1:$port/api/exec")
            .addHeader("Authorization", "Bearer $token")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()
        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.code == 401) {
                    return@use TermuxExecResult(
                        ok = false,
                        mode = mode,
                        stdout = "",
                        stderr = "",
                        exitCode = null,
                        timedOut = false,
                        error = "Token Bearer rejeitado pelo daemon (401). Confira TERMUX_DAEMON_TOKEN no Cofre."
                    )
                }
                if (!resp.isSuccessful) {
                    return@use TermuxExecResult(
                        ok = false,
                        mode = mode,
                        stdout = "",
                        stderr = "",
                        exitCode = null,
                        timedOut = false,
                        error = "Daemon retornou HTTP ${resp.code}: $raw"
                    )
                }
                val obj = JSONObject(raw)
                val code = if (obj.isNull("exit_code")) null else obj.optInt("exit_code")
                TermuxExecResult(
                    ok = obj.optBoolean("ok", false),
                    mode = obj.optString("mode", mode),
                    stdout = obj.optString("stdout", ""),
                    stderr = obj.optString("stderr", ""),
                    exitCode = code,
                    timedOut = obj.optBoolean("timed_out", false)
                )
            }
        }.getOrElse { err ->
            TermuxExecResult(
                ok = false,
                mode = mode,
                stdout = "",
                stderr = "",
                exitCode = null,
                timedOut = false,
                error = err.message ?: "Falha ao conectar em 127.0.0.1:$port"
            )
        }
    }

    fun execCommandBlocking(
        port: Int,
        token: String,
        command: String,
        mode: String = "visual",
        cwd: String? = null,
        timeoutSecs: Int = 60
    ): TermuxExecResult {
        if (token.isBlank()) {
            return TermuxExecResult(false, mode, "", "", null, false, "TERMUX_DAEMON_TOKEN ausente.")
        }
        val payload = JSONObject()
            .put("command", command)
            .put("mode", mode)
            .put("timeout_secs", timeoutSecs.coerceIn(5, 300))
        if (!cwd.isNullOrBlank()) payload.put("cwd", cwd)
        val req = Request.Builder()
            .url("http://127.0.0.1:$port/api/exec")
            .addHeader("Authorization", "Bearer $token")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@use TermuxExecResult(false, mode, "", "", null, false, "HTTP ${resp.code}: $raw")
                }
                val obj = JSONObject(raw)
                val code = if (obj.isNull("exit_code")) null else obj.optInt("exit_code")
                TermuxExecResult(
                    ok = obj.optBoolean("ok", false),
                    mode = obj.optString("mode", mode),
                    stdout = obj.optString("stdout", ""),
                    stderr = obj.optString("stderr", ""),
                    exitCode = code,
                    timedOut = obj.optBoolean("timed_out", false)
                )
            }
        }.getOrElse { err ->
            TermuxExecResult(false, mode, "", "", null, false, err.message ?: "Daemon offline")
        }
    }

    const val ONBOARDING_ONE_LINER =
        "mkdir -p ~/.termux && (grep -q '^allow-external-apps' ~/.termux/termux.properties 2>/dev/null && sed -i 's/^allow-external-apps.*/allow-external-apps = true/' ~/.termux/termux.properties || echo 'allow-external-apps = true' >> ~/.termux/termux.properties) && termux-reload-settings && pkg update -y && pkg install -y rust clang pkg-config openssl-tool && echo 'Agora rode: bash ~/Ferrox/termux-daemon/install.sh'"
}
