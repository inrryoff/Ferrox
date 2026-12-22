package com.ferrox.studio

import androidx.annotation.Keep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class CoreResult(
    val ok: Boolean,
    val output: String,
    val cwd: String = "",
    val toolActions: List<String> = emptyList(),
    val traceLog: List<String> = emptyList(),
    val previewHtml: String? = null,
    val fallbackNeeded: Boolean = false
)

data class SearchHit(
    val path: String,
    val line: Int,
    val snippet: String
)

@Keep
interface AiJniBridge {
    fun onProgress(stage: String, detail: String)
    fun handleSafTool(toolName: String, argsJson: String): String
    fun confirmCommand(command: String, summary: String): String
}

object NativeCore {
    @Volatile
    private var loaded = false

    @Synchronized
    private fun loadNativeIfNeeded() {
        if (!loaded) {
            System.loadLibrary("ferrox_core")
            loaded = true
        }
    }

    suspend fun ensureLoaded() = withContext(Dispatchers.IO) {
        loadNativeIfNeeded()
    }

    @JvmStatic
    private external fun execCommand(
        workspaceDir: String,
        prefixDir: String,
        cwdRel: String,
        commandLine: String,
        envJson: String
    ): String

    @JvmStatic
    private external fun callAiAgent(
        provider: String,
        baseUrl: String,
        apiKey: String,
        model: String,
        systemInstruction: String,
        historyJson: String,
        workspaceDir: String,
        prefixDir: String,
        envJson: String,
        bridgeObj: AiJniBridge?
    ): String

    @JvmStatic
    private external fun callGemini(
        apiKey: String,
        model: String,
        systemInstruction: String,
        historyJson: String,
        workspaceDir: String,
        prefixDir: String,
        envJson: String,
        bridgeObj: AiJniBridge?
    ): String

    @JvmStatic
    private external fun estimateTokens(text: String): String

    @JvmStatic
    private external fun computeDiff(oldText: String, newText: String, label: String): String

    @JvmStatic
    private external fun searchFiles(workspaceDir: String, query: String): String

    @JvmStatic
    private external fun exportZip(workspaceDir: String, outZipPath: String): String

    @JvmStatic
    private external fun syncMcpServers(prefixDir: String, serversJson: String): String

    suspend fun runCommand(
        workspaceDir: String,
        prefixDir: String,
        cwdRel: String,
        commandLine: String,
        envJson: String
    ): CoreResult = withContext(Dispatchers.IO) {
        loadNativeIfNeeded()
        val raw = execCommand(workspaceDir, prefixDir, cwdRel, commandLine, envJson)
        parseResult(raw)
    }

    suspend fun chatWithTools(
        provider: String = "gemini",
        baseUrl: String = AiProvider.GEMINI.defaultBaseUrl,
        apiKey: String,
        model: String,
        systemInstruction: String,
        historyJson: String,
        workspaceDir: String,
        prefixDir: String,
        envJson: String,
        bridge: AiJniBridge? = null
    ): CoreResult = withContext(Dispatchers.IO) {
        loadNativeIfNeeded()
        val raw = callAiAgent(
            provider,
            baseUrl,
            apiKey,
            model,
            systemInstruction,
            historyJson,
            workspaceDir,
            prefixDir,
            envJson,
            bridge
        )
        parseResult(raw)
    }

    suspend fun discoverMcp(prefixDir: String, serversJson: String): CoreResult = withContext(Dispatchers.IO) {
        loadNativeIfNeeded()
        parseResult(syncMcpServers(prefixDir, serversJson))
    }

    suspend fun countTokens(text: String): Int = withContext(Dispatchers.IO) {
        loadNativeIfNeeded()
        runCatching {
            JSONObject(estimateTokens(text)).optInt("tokens", 0)
        }.getOrDefault(0)
    }

    suspend fun diff(oldText: String, newText: String, label: String): String =
        withContext(Dispatchers.IO) {
            loadNativeIfNeeded()
            runCatching {
                JSONObject(computeDiff(oldText, newText, label)).optString("output", "")
            }.getOrDefault("Falha ao calcular diff.")
        }

    suspend fun searchWorkspace(workspaceDir: String, query: String): List<SearchHit> =
        withContext(Dispatchers.IO) {
            if (query.isBlank()) return@withContext emptyList()
            loadNativeIfNeeded()
            runCatching {
                val obj = JSONObject(searchFiles(workspaceDir, query))
                val arr = obj.optJSONArray("hits") ?: return@withContext emptyList()
                val out = mutableListOf<SearchHit>()
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    out += SearchHit(
                        path = item.optString("path", ""),
                        line = item.optInt("line", 1),
                        snippet = item.optString("snippet", "")
                    )
                }
                out
            }.getOrDefault(emptyList())
        }

    suspend fun exportWorkspaceZip(workspaceDir: String, outZipPath: String): CoreResult =
        withContext(Dispatchers.IO) {
            loadNativeIfNeeded()
            runCatching {
                val obj = JSONObject(exportZip(workspaceDir, outZipPath))
                if (obj.optBoolean("ok", false)) {
                    val n = obj.optInt("count", 0)
                    CoreResult(true, "Projeto exportado ($n arquivo(s)).")
                } else {
                    CoreResult(false, obj.optString("error", "Falha ao gerar arquivo ZIP."))
                }
            }.getOrElse {
                CoreResult(false, "Erro ao compactar projeto para ZIP.")
            }
        }

    private fun parseResult(raw: String): CoreResult {
        return runCatching {
            val obj = JSONObject(raw)
            val actions = mutableListOf<String>()
            val arr: JSONArray? = obj.optJSONArray("toolActions")
            if (arr != null) {
                for (i in 0 until arr.length()) actions += arr.optString(i)
            }
            val traces = mutableListOf<String>()
            val traceArr: JSONArray? = obj.optJSONArray("traceLog")
            if (traceArr != null) {
                for (i in 0 until traceArr.length()) traces += traceArr.optString(i)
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
                    traceLog = traces,
                    previewHtml = preview
                )
            } else {
                CoreResult(
                    ok = false,
                    output = obj.optString("error", obj.optString("output", "Erro no motor nativo.")),
                    cwd = obj.optString("cwd", ""),
                    traceLog = traces,
                    fallbackNeeded = obj.optBoolean("fallbackNeeded", false)
                )
            }
        }.getOrElse {
            CoreResult(false, "Nao foi possivel ler a resposta do motor nativo.")
        }
    }
}
