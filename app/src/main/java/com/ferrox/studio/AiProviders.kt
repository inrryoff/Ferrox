package com.ferrox.studio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

enum class AiProvider(
    val id: String,
    val displayName: String,
    val vaultKeyName: String,
    val authSubtitle: String,
    val defaultBaseUrl: String
) {
    GEMINI(
        id = "gemini",
        displayName = "Gemini",
        vaultKeyName = "GEMINI_API_KEY",
        authSubtitle = "API Key do Gemini ou Conta Google conectada",
        defaultBaseUrl = "https://generativelanguage.googleapis.com"
    ),
    OPENAI(
        id = "openai",
        displayName = "OpenAI",
        vaultKeyName = "OPENAI_API_KEY",
        authSubtitle = "API Key OpenAI (GPT / o-series / Codex)",
        defaultBaseUrl = "https://api.openai.com/v1"
    ),
    ANTHROPIC(
        id = "anthropic",
        displayName = "Anthropic (Claude)",
        vaultKeyName = "ANTHROPIC_API_KEY",
        authSubtitle = "API Key Anthropic",
        defaultBaseUrl = "https://api.anthropic.com/v1"
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter",
        vaultKeyName = "OPENROUTER_API_KEY",
        authSubtitle = "API Key OpenRouter (acesso unificado a dezenas de modelos)",
        defaultBaseUrl = "https://openrouter.ai/api/v1"
    ),
    GROQ(
        id = "groq",
        displayName = "Groq",
        vaultKeyName = "GROQ_API_KEY",
        authSubtitle = "API Key Groq (inferencia rapida)",
        defaultBaseUrl = "https://api.groq.com/openai/v1"
    ),
    CUSTOM(
        id = "custom",
        displayName = "Custom / Local (Ollama)",
        vaultKeyName = "CUSTOM_AI_API_KEY",
        authSubtitle = "URL compativel com OpenAI (Ollama, LM Studio ou proxy proprio)",
        defaultBaseUrl = "http://127.0.0.1:11434/v1"
    );

    companion object {
        val onlineProviders: List<AiProvider> = listOf(GEMINI, OPENAI, ANTHROPIC, OPENROUTER, GROQ)
        fun fromId(id: String): AiProvider = entries.firstOrNull { it.id == id } ?: GEMINI
    }
}

data class AiModelOption(
    val provider: AiProvider,
    val id: String,
    val title: String,
    val note: String
)

data class CascadeCandidate(
    val provider: AiProvider,
    val model: String
)

data class McpServerConfig(
    val id: String,
    val name: String,
    val transport: String,
    val target: String,
    val enabled: Boolean = true
)

object AiAdmissionFilter {
    private val blockedKeywords = listOf(
        "embed", "embedding", "text-embedding", "bge-", "e5-", "nomic-embed",
        "whisper", "tts", "audio-preview", "realtime-audio", "transcribe", "speech",
        "dall-e", "dalle", "imagen", "flux", "stable-diffusion", "sdxl",
        "midjourney", "veo", "sora", "lyria", "moderation"
    )

    fun validateModel(modelId: String): Pair<Boolean, String?> {
        val clean = modelId.trim().lowercase()
        if (clean.isBlank()) return false to "Informe um ID de modelo de texto/chat valido."
        val hit = blockedKeywords.firstOrNull { clean.contains(it) }
        if (hit != null) {
            return false to "Modelo '$modelId' bloqueado pelo Filtro de Admissao (tipo '$hit' nao suporta chat de texto)."
        }
        return true to null
    }
}

object AiKeyDetector {
    fun detectByPrefix(rawKey: String): AiProvider? {
        val k = rawKey.trim()
        if (k.isEmpty()) return null
        return when {
            k.startsWith("AIza") -> AiProvider.GEMINI
            k.startsWith("sk-ant-") -> AiProvider.ANTHROPIC
            k.startsWith("sk-or-") -> AiProvider.OPENROUTER
            k.startsWith("gsk_") -> AiProvider.GROQ
            k.startsWith("sk-") -> AiProvider.OPENAI
            else -> null
        }
    }

    suspend fun detectOnlineProvider(rawKey: String): AiProvider? {
        val clean = rawKey.trim()
        if (clean.isEmpty()) return null
        detectByPrefix(clean)?.let { return it }
        return withContext(Dispatchers.IO) {
            fun probe(urlStr: String, headers: Map<String, String>): Boolean {
                var conn: HttpURLConnection? = null
                return try {
                    conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 4500
                        readTimeout = 4500
                        headers.forEach { (k, v) -> setRequestProperty(k, v) }
                    }
                    conn.responseCode in 200..299
                } catch (_: Exception) {
                    false
                } finally {
                    conn?.disconnect()
                }
            }
            val enc = URLEncoder.encode(clean, "UTF-8")
            when {
                probe("https://generativelanguage.googleapis.com/v1beta/models?key=$enc", emptyMap()) -> AiProvider.GEMINI
                probe("https://api.openai.com/v1/models", mapOf("Authorization" to "Bearer $clean")) -> AiProvider.OPENAI
                probe("https://api.anthropic.com/v1/models", mapOf("x-api-key" to clean, "anthropic-version" to "2023-06-01")) -> AiProvider.ANTHROPIC
                probe("https://openrouter.ai/api/v1/auth/key", mapOf("Authorization" to "Bearer $clean")) -> AiProvider.OPENROUTER
                probe("https://api.groq.com/openai/v1/models", mapOf("Authorization" to "Bearer $clean")) -> AiProvider.GROQ
                else -> null
            }
        }
    }
}

object OrchestratorCodec {
    fun encodeCascade(list: List<CascadeCandidate>): String {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("provider", it.provider.id).put("model", it.model)) }
        return arr.toString()
    }

    fun decodeCascade(raw: String): List<CascadeCandidate> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val p = AiProvider.fromId(obj.optString("provider"))
                val m = obj.optString("model").trim()
                if (m.isBlank() || !AiAdmissionFilter.validateModel(m).first) null else CascadeCandidate(p, m)
            }
        }.getOrDefault(emptyList())
    }

    fun encodeMcpServers(list: List<McpServerConfig>): String {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject()
                    .put("id", it.id)
                    .put("name", it.name)
                    .put("transport", it.transport)
                    .put("command", if (it.transport == "stdio") it.target else "")
                    .put("url", if (it.transport != "stdio") it.target else "")
                    .put("enabled", it.enabled)
            )
        }
        return arr.toString()
    }

    fun decodeMcpServers(raw: String): List<McpServerConfig> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val transport = o.optString("transport", "stdio").lowercase().let { if (it == "sse" || it == "http") "sse" else "stdio" }
                val target = if (transport == "stdio") o.optString("command") else o.optString("url")
                val id = o.optString("id").ifBlank { "mcp_${i + 1}" }
                if (target.isBlank()) null
                else McpServerConfig(id = id, name = o.optString("name", id), transport = transport, target = target, enabled = o.optBoolean("enabled", true))
            }
        }.getOrDefault(emptyList())
    }
}

object AiCatalog {
    val modelsByProvider: Map<AiProvider, List<AiModelOption>> = linkedMapOf(
        AiProvider.GEMINI to listOf(
            AiModelOption(AiProvider.GEMINI, "gemini-helium", "Gemini Helium", "Padrao recomendado: rapido e bom para codigo"),
            AiModelOption(AiProvider.GEMINI, "gemini-3.5-flash-lite", "Gemini 3.5 Flash Lite", "Mais leve para tarefas simples"),
            AiModelOption(AiProvider.GEMINI, "gemini-4-hydrogen", "Gemini 4 Hydrogen", "Raciocinio tecnico e depuracao"),
            AiModelOption(AiProvider.GEMINI, "gemini-4-neon", "Gemini 4 Neon", "Arquitetura multi-arquivos"),
            AiModelOption(AiProvider.GEMINI, "gemini-4-carbon", "Gemini 4 Carbon", "Maxima capacidade para projetos grandes")
        ),
        AiProvider.OPENAI to listOf(
            AiModelOption(AiProvider.OPENAI, "gpt-4.1", "GPT-4.1", "Codigo e ferramentas complexas"),
            AiModelOption(AiProvider.OPENAI, "o4-mini", "o4-mini", "Raciocinio rapido para engenharia"),
            AiModelOption(AiProvider.OPENAI, "gpt-4o", "GPT-4o", "Multimodal e versatil")
        ),
        AiProvider.ANTHROPIC to listOf(
            AiModelOption(AiProvider.ANTHROPIC, "claude-sonnet-4-20250514", "Claude Sonnet 4", "Refatoracao e engenharia"),
            AiModelOption(AiProvider.ANTHROPIC, "claude-3-5-haiku-latest", "Claude 3.5 Haiku", "Respostas rapidas")
        ),
        AiProvider.OPENROUTER to listOf(
            AiModelOption(AiProvider.OPENROUTER, "deepseek/deepseek-chat", "DeepSeek V3", "Otimo custo-beneficio em codigo"),
            AiModelOption(AiProvider.OPENROUTER, "deepseek/deepseek-r1", "DeepSeek R1", "Raciocinio passo a passo"),
            AiModelOption(AiProvider.OPENROUTER, "qwen/qwen-2.5-coder-32b-instruct", "Qwen 2.5 Coder 32B", "Especializado em programacao")
        ),
        AiProvider.GROQ to listOf(
            AiModelOption(AiProvider.GROQ, "llama-3.3-70b-versatile", "Llama 3.3 70B", "Alta velocidade na Groq"),
            AiModelOption(AiProvider.GROQ, "qwen-qwq-32b", "Qwen QwQ 32B", "Raciocinio tecnico")
        ),
        AiProvider.CUSTOM to listOf(
            AiModelOption(AiProvider.CUSTOM, "qwen2.5-coder:7b", "Qwen 2.5 Coder (Local)", "Ollama / servidor local"),
            AiModelOption(AiProvider.CUSTOM, "llama3.2", "Llama 3.2 (Local)", "Execucao offline")
        )
    )
}
