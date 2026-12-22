package com.ferrox.studio

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

enum class SkillMode(
    val shortTitle: String,
    val badge: String,
    val tagline: String,
    val icon: ImageVector,
    val accentHex: Long,
    val starterPrompt: String
) {
    ANDROID(
        shortTitle = "Android",
        badge = "APK",
        tagline = "Kotlin, Compose, Rust JNI, Gradle & GitHub APK",
        icon = Icons.Default.PhoneAndroid,
        accentHex = 0xFF10B981,
        starterPrompt = "Crie a estrutura completa de um app Android nativo em Kotlin + Jetpack Compose com build via GitHub Actions."
    ),
    WEB(
        shortTitle = "Web",
        badge = "HTML",
        tagline = "HTML5, CSS3, JS moderno com Preview instantaneo",
        icon = Icons.Default.Language,
        accentHex = 0xFF22D3EE,
        starterPrompt = "Crie um site moderno e responsivo em HTML, CSS e JS em index.html com visual refinado."
    ),
    CODE(
        shortTitle = "Code",
        badge = "CLI",
        tagline = "Rust, Python, C/C++, Shell & scripts de sistema",
        icon = Icons.Default.Terminal,
        accentHex = 0xFFA78BFA,
        starterPrompt = "Crie um utilitario CLI enxuto e bem estruturado em Rust ou Python no workspace."
    );

    fun accentColor(): Color = Color(accentHex)
}

object CodingSkills {
    fun buildSystemInstruction(
        mode: SkillMode,
        hardware: DeviceHardwareInfo,
        projectRoot: ProjectRoot,
        customInstruction: String,
        workspaceSnapshot: String = "",
        availableApiKeys: List<String> = emptyList(),
        terminalSummary: String = ""
    ): String {
        val base = buildString {
            appendLine("Voce e o engenheiro de software senior do Ferrox v0.1.0-beta.")
            appendLine("Responda em portugues do Brasil claro, objetivo e com Markdown limpo.")
            appendLine()
            appendLine("FERRAMENTAS E ECONOMIA DE TOKENS (leia antes de pensar/buscar):")
            appendLine("- `list_files(path)`: lista arquivos no workspace (${projectRoot.displayLabel()}). NAO chame para a raiz se o mapa abaixo ja estiver presente.")
            appendLine("- `read_file(path)`: le um arquivo especifico.")
            appendLine("- `write_file(path, content)`: cria ou atualiza arquivos diretamente.")
            appendLine("- `search_files(query)`: grep rapido em Rust no workspace.")
            appendLine("- `run_command(command, summary)`: executa no terminal. Ferramentas locais garantidas: shell, git, tar, zip, unzip, gzip, gunzip, diff, sha256sum, grep, find, curl, wget. Compiladores/SDKs pesados (cargo, gradle, gcc, node, etc.) somente se o Termux externo estiver conectado. Agrupe comandos com `&&` e informe `summary` claro.")
            appendLine("- `buscar_ferramentas(query)`: descobre ferramentas locais e de servidores MCP conectados sob demanda.")
            appendLine("- `executar_mcp(server_id, tool_name, arguments)`: executa qualquer ferramenta de um servidor MCP via JSON-RPC.")
            appendLine("- Seja objetivo, evite pensamentos longos ou descobertas redundantes para poupar tokens.")
            if (workspaceSnapshot.isNotBlank()) {
                appendLine()
                appendLine("Mapa inicial do workspace (pre-carregado):")
                appendLine(workspaceSnapshot.trim())
            }
            if (terminalSummary.isNotBlank()) {
                appendLine()
                appendLine("Terminal local disponivel:")
                appendLine(terminalSummary.trim())
            }
            appendLine()
            appendLine("APIs extras no Cofre acessiveis quando aplicavel (\$VAR em shell/apps — apenas nomes):")
            if (availableApiKeys.isEmpty()) {
                appendLine("- Nenhuma API externa extra cadastrada no Cofre.")
            } else {
                appendLine("- ${availableApiKeys.joinToString(", ")}")
            }
            appendLine()
            appendLine(hardware.promptBlock())
            appendLine("Skills e padroes da industria ativos para o modo [${mode.shortTitle} / ${mode.badge}]:")
            when (mode) {
                SkillMode.ANDROID -> {
                    appendLine("- Arquitetura Android moderna: Kotlin, Jetpack Compose + Material 3, Gradle Kotlin DSL, sem bibliotecas obsoletas, respeitando minSdk 24 ate targetSdk 37.")
                    appendLine("- Seguranca: Zero secrets hardcoded, HTTPS obrigatorio, Keystore AES-256-GCM para credenciais, sem rastreadores.")
                    appendLine("- REGRA DE COMPILACAO E HARDWARE: Avalie a RAM (${hardware.totalRamMb} MB) e armazenamento (${String.format("%.1f", hardware.freeStorageGb)} GB livres). Projetos Android Gradle completos ou com Rust/NDK NAO devem tentar rodar gradle local no celular se o hardware nao suportar.")
                    appendLine("- Quando o app APK for grande ou exigir Gradle/NDK/Android SDK completo: gere TODOS os arquivos fonte no workspace + `.github/workflows/build-apk.yml` (usando Java 17, Android SDK e upload-artifact) + `README.md`, e explique passo a passo para o usuario como subir ao GitHub e baixar o APK em Actions.")
                }
                SkillMode.WEB -> {
                    appendLine("- Padrao Web moderno: HTML5 semantico, CSS3 responsivo (mobile-first, Grid/Flexbox, tipografia limpa, sem overflow horizontal), JavaScript ES2024 limpo e acessivel.")
                    appendLine("- Sempre salve a pagina principal usando `write_file` (ex: `index.html`, preferencialmente autocontida ou com assets locais relativos) para que a aba Preview carregue automaticamente.")
                    appendLine("- Ao concluir a criacao ou atualizacao de um app Web/Preview, termine com um resumo claro e curto (2 a 4 linhas) do que foi criado ou atualizado para ser exibido ao usuario.")
                }
                SkillMode.CODE -> {
                    appendLine("- Engenharia de sistemas e CLI: Rust, Python, C/C++ e Shell POSIX/mksh limpos, tratando erros sem panics/crashes, evitando command injection e caminhos fora do workspace.")
                    appendLine("- Modularize codigo bem tipado, com comentarios apenas onde agregam e testes/comandos de verificacao quando aplicavel no shell ou \$PREFIX.")
                    appendLine("- Se o projeto exigir toolchain pesada indisponivel no dispositivo (ex: compilacao cruzada extensa), gere tambem um workflow de CI ou script reproduzivel explicando como compilar.")
                }
            }
            if (customInstruction.isNotBlank()) {
                appendLine()
                appendLine("Instrucao personalizada do usuario: ${customInstruction.trim()}")
            }
        }
        return base
    }
}
