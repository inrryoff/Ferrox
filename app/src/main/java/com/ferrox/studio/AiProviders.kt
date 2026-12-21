package com.ferrox.studio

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
        fun fromId(id: String): AiProvider = entries.firstOrNull { it.id == id } ?: GEMINI
    }
}

data class AiModelOption(
    val provider: AiProvider,
    val id: String,
    val title: String,
    val note: String
)

object AiCatalog {
    val modelsByProvider: Map<AiProvider, List<AiModelOption>> = linkedMapOf(
        AiProvider.GEMINI to listOf(
            AiModelOption(AiProvider.GEMINI, "gemini-3.5-flash-lite", "Gemini 3.5 Flash Lite", "Mais rapido e leve para edicao diaria"),
            AiModelOption(AiProvider.GEMINI, "gemini-helium", "Gemini Helium", "Equilibrio entre velocidade e codigo"),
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
