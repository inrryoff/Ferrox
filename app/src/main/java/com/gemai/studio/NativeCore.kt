package com.gemai.studio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class CoreResult(
    val ok: Boolean,
    val output: String,
    val cwd: String = "",
    val toolActions: List<String> = emptyList(),
    val previewHtml: String? = null
)

object NativeCore {
    init {
        System.loadLibrary("gemai_core")
    }

    @JvmStatic
    private external fun execCommand(
        workspaceDir: String,
        cwdRel: String,
        commandLine: String,
        envJson: String
    ): String

    @JvmStatic
    private external fun callGemini(
        apiKey: String,
        model: String,
        systemInstruction: String,
        historyJson: String,
        workspaceDir: String,
        envJson: String
    ): String

    @JvmStatic
    private external fun estimateTokens(text: String): String

    @JvmStatic
    private external fun computeDiff(oldText: String, newText: String, label: String): String

    suspend fun runCommand(
        workspaceDir: String,
        cwdRel: String,
        commandLine: String,
        envJson: String
    ): CoreResult = withContext(Dispatchers.IO) {
        val raw = execCommand(workspaceDir, cwdRel, commandLine, envJson)
        parseResult(raw)
    }

    suspend fun chatWithTools(
        apiKey: String,
        model: String,
        systemInstruction: String,
        historyJson: String,
        workspaceDir: String,
        envJson: String
    ): CoreResult = withContext(Dispatchers.IO) {
        val raw = callGemini(apiKey, model, systemInstruction, historyJson, workspaceDir, envJson)
        parseResult(raw)
    }

    suspend fun countTokens(text: String): Int = withContext(Dispatchers.IO) {
        runCatching {
            JSONObject(estimateTokens(text)).optInt("tokens", 0)
        }.getOrDefault(0)
    }

    suspend fun diff(oldText: String, newText: String, label: String): String =
        withContext(Dispatchers.IO) {
            runCatching {
                JSONObject(computeDiff(oldText, newText, label)).optString("output", "")
            }.getOrDefault("Falha ao calcular diff.")
        }

    private fun parseResult(raw: String): CoreResult {
        return runCatching {
            val obj = JSONObject(raw)
            val actions = mutableListOf<String>()
            val arr: JSONArray? = obj.optJSONArray("toolActions")
            if (arr != null) {
                for (i in 0 until arr.length()) actions += arr.optString(i)
            }
            val preview = if (obj.isNull("previewHtml")) {
                null
            } else {
                obj.optString("previewHtml").takeIf { it.isNotBlank() }
            }
            if (obj.optBoolean("ok", false)) {
                CoreResult(
                    ok = true,
                    output = obj.optString("output", ""),
                    cwd = obj.optString("cwd", ""),
                    toolActions = actions,
                    previewHtml = preview
                )
            } else {
                CoreResult(
                    ok = false,
                    output = obj.optString("error", obj.optString("output", "Erro no nucleo Rust.")),
                    cwd = obj.optString("cwd", "")
                )
            }
        }.getOrElse {
            CoreResult(false, "Falha ao interpretar retorno nativo.")
        }
    }
}
