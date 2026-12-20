package com.gemai.studio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class CoreResult(val ok: Boolean, val output: String)

object NativeCore {
    init {
        System.loadLibrary("gemai_core")
    }

    @JvmStatic
    private external fun execCommand(workspaceDir: String, commandLine: String, envJson: String): String

    @JvmStatic
    private external fun callGemini(
        apiKey: String,
        model: String,
        systemInstruction: String,
        historyJson: String
    ): String

    suspend fun runCommand(
        workspaceDir: String,
        commandLine: String,
        envJson: String
    ): CoreResult = withContext(Dispatchers.IO) {
        val raw = execCommand(workspaceDir, commandLine, envJson)
        parseCoreResult(raw)
    }

    suspend fun chat(
        apiKey: String,
        model: String,
        systemInstruction: String,
        historyJson: String
    ): CoreResult = withContext(Dispatchers.IO) {
        val raw = callGemini(apiKey, model, systemInstruction, historyJson)
        parseCoreResult(raw)
    }

    private fun parseCoreResult(raw: String): CoreResult {
        return runCatching {
            val obj = JSONObject(raw)
            if (obj.optBoolean("ok", false)) {
                CoreResult(true, obj.optString("output", ""))
            } else {
                CoreResult(false, obj.optString("error", "Erro no nucleo Rust."))
            }
        }.getOrElse {
            CoreResult(false, "Falha ao interpretar retorno nativo.")
        }
    }
}
