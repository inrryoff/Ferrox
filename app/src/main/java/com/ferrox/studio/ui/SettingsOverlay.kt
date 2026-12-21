package com.ferrox.studio.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ferrox.studio.AiCatalog
import com.ferrox.studio.AiProvider
import com.ferrox.studio.GitHubDeviceCode
import com.ferrox.studio.GoogleAccountSummary

data class GeminiModelOption(
    val id: String,
    val title: String,
    val note: String
)

val GEMINI_MODEL_OPTIONS = listOf(
    GeminiModelOption("gemini-3.5-flash-lite", "Gemini 3.5 Flash Lite", "Mais rapido e leve para edicao diaria"),
    GeminiModelOption("gemini-helium", "Gemini Helium", "Equilibrio entre velocidade e codigo"),
    GeminiModelOption("gemini-4-hydrogen", "Gemini 4 Hydrogen", "Raciocinio tecnico e depuracao"),
    GeminiModelOption("gemini-4-neon", "Gemini 4 Neon", "Arquitetura multi-arquivos"),
    GeminiModelOption("gemini-4-carbon", "Gemini 4 Carbon", "Maxima capacidade para projetos grandes")
)

@Composable
fun SettingsOverlay(
    activeProvider: AiProvider,
    activeModel: String,
    customInstruction: String,
    vaultKeys: List<String>,
    account: GoogleAccountSummary?,
    oauthStatus: String,
    deviceCode: GitHubDeviceCode?,
    deviceFlowBusy: Boolean,
    prefixPath: String,
    pkgStatus: String,
    pkgBusy: Boolean,
    onSelectProviderAndModel: (AiProvider, String) -> Unit,
    onChangeCustomInstruction: (String) -> Unit,
    onSaveSecret: (String, String) -> Unit,
    onRemoveSecret: (String) -> Unit,
    onGoogleSignIn: () -> Unit,
    onGoogleSignOut: () -> Unit,
    onStartGitHubDeviceFlow: () -> Unit,
    onCancelGitHubDeviceFlow: () -> Unit,
    onPkgUpdate: () -> Unit,
    onOpenTerms: () -> Unit,
    onOpenLicensesTab: () -> Unit,
    onClose: () -> Unit
) {
    val ctx = LocalContext.current
    var customModelDraft by remember(activeModel) { mutableStateOf(activeModel) }
    var secretKeyDraft by remember { mutableStateOf("GEMINI_API_KEY") }
    var secretValDraft by remember { mutableStateOf("") }
    var showAuthHelpDialog by remember { mutableStateOf(false) }

    val githubConnected = vaultKeys.contains("OAUTH_GITHUB_ACCESS_TOKEN") || vaultKeys.contains("GITHUB_TOKEN")

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = CanvasBg
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceBg)
                        .border(1.dp, HairlineBorder)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Ferrox · Configuracoes & Cofre",
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            "com.ferrox.studio · Secrets AES-256-GCM · Contas · Git · \$PREFIX",
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, "Fechar configuracoes", tint = TextPrimary)
                    }
                }

                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        SectionHeader(
                            icon = Icons.Default.Key,
                            title = "Contas & Provedores de IA",
                            subtitle = "Adicione chaves de acesso ou endpoint local para usar qualquer agente abaixo (AES-256-GCM)."
                        )
                    }
                    items(AiProvider.entries) { prov ->
                        val isConfigured = vaultKeys.contains(prov.vaultKeyName) ||
                            (prov == AiProvider.CUSTOM && vaultKeys.contains("CUSTOM_AI_BASE_URL"))
                        var provKeyDraft by remember(prov) { mutableStateOf("") }
                        var provUrlDraft by remember(prov) { mutableStateOf(prov.defaultBaseUrl) }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(SurfaceBg)
                                .border(
                                    1.dp,
                                    if (isConfigured) AccentRustBright.copy(alpha = 0.65f) else HairlineBorder,
                                    RoundedCornerShape(10.dp)
                                )
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    prov.displayName,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    if (isConfigured) "Conectado" else "Nao conectado",
                                    color = if (isConfigured) AccentYellow else TextSecondary,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp
                                )
                            }
                            Text(prov.authSubtitle, color = TextSecondary, fontSize = 11.sp)
                            if (prov == AiProvider.CUSTOM) {
                                OutlinedTextField(
                                    value = provUrlDraft,
                                    onValueChange = { provUrlDraft = it },
                                    singleLine = true,
                                    label = { Text("Base URL (Ollama / OpenAI compat)", fontSize = 10.5.sp) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = provKeyDraft,
                                    onValueChange = { provKeyDraft = it },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    label = { Text(prov.vaultKeyName, fontSize = 10.5.sp) },
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = {
                                        if (prov == AiProvider.CUSTOM && provUrlDraft.isNotBlank()) {
                                            onSaveSecret("CUSTOM_AI_BASE_URL", provUrlDraft.trim())
                                        }
                                        if (provKeyDraft.isNotBlank()) {
                                            onSaveSecret(prov.vaultKeyName, provKeyDraft.trim())
                                            provKeyDraft = ""
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentRust)
                                ) {
                                    Text("Salvar", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }

                    item {
                        HorizontalDivider(color = HairlineBorder, modifier = Modifier.padding(vertical = 4.dp))
                        SectionHeader(
                            icon = Icons.Default.Memory,
                            title = "Modelos por Agente",
                            subtitle = "Escolha o provedor e o modelo ativo para o chat."
                        )
                    }
                    AiCatalog.modelsByProvider.forEach { (prov, models) ->
                        item(key = "agent_header_${prov.id}") {
                            Text(
                                text = prov.displayName,
                                color = AccentRustBright,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp,
                                modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                            )
                        }
                        items(models, key = { "${prov.id}_${it.id}" }) { opt ->
                            val selected = activeProvider == prov && activeModel == opt.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) ElevatedBg else SurfaceBg)
                                    .border(
                                        1.dp,
                                        if (selected) AccentRustBright else HairlineBorder,
                                        RoundedCornerShape(10.dp)
                                    )
                                    .clickable { onSelectProviderAndModel(prov, opt.id) }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                    null,
                                    tint = if (selected) AccentRustBright else TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(opt.title, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("${opt.id} · ${opt.note}", color = TextSecondary, fontSize = 11.sp)
                                }
                            }
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = customModelDraft,
                                onValueChange = { customModelDraft = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                label = { Text("ID especifico em ${activeProvider.displayName}", fontSize = 11.sp) }
                            )
                            Button(
                                onClick = {
                                    val clean = customModelDraft.trim()
                                    if (clean.isNotEmpty()) onSelectProviderAndModel(activeProvider, clean)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = AccentRust)
                            ) {
                                Text("Aplicar", color = Color.White, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = customInstruction,
                            onValueChange = onChangeCustomInstruction,
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2,
                            maxLines = 4,
                            label = { Text("Instrucao extra para a IA (opcional)", fontSize = 11.sp) },
                            placeholder = { Text("Ex: Priorize Rust e explique com exemplos curtos.", fontSize = 12.sp) }
                        )
                    }

                    item {
                        HorizontalDivider(color = HairlineBorder, modifier = Modifier.padding(vertical = 4.dp))
                        SectionHeader(
                            icon = Icons.Default.Key,
                            title = "Cofre AES-256-GCM (Secrets & Variaveis)",
                            subtitle = "As Secrets ficam apenas neste aparelho (Android Keystore) e NUNCA sao salvas na conta Google ou no historico."
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "GEMINI_API_KEY" to "Gemini",
                                "OPENAI_API_KEY" to "OpenAI",
                                "ANTHROPIC_API_KEY" to "Claude",
                                "OPENROUTER_API_KEY" to "OpenRouter"
                            ).forEach { (preset, label) ->
                                OutlinedButton(
                                    onClick = { secretKeyDraft = preset },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(label, fontSize = 10.sp, maxLines = 1)
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
<<<<<<< HEAD
=======
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "GOOGLE_WEB_CLIENT_ID" to "Google ID",
                                "GITHUB_OAUTH_CLIENT_ID" to "GH ID",
                                "GITHUB_TOKEN" to "GH Token"
                            ).forEach { (preset, label) ->
                                OutlinedButton(
                                    onClick = { secretKeyDraft = preset },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(label, fontSize = 10.sp, maxLines = 1)
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
>>>>>>> dfa5258 (teste 1)
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = secretKeyDraft,
                                onValueChange = { secretKeyDraft = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                label = { Text("Chave / Variavel", fontSize = 11.sp) }
                            )
                            OutlinedTextField(
                                value = secretValDraft,
                                onValueChange = { secretValDraft = it },
                                modifier = Modifier.weight(1.2f),
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                label = { Text("Valor secreto", fontSize = 11.sp) }
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                if (secretKeyDraft.isNotBlank() && secretValDraft.isNotBlank()) {
                                    onSaveSecret(secretKeyDraft, secretValDraft)
                                    secretValDraft = ""
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Security, null, tint = Color(0xFF1F0D04), modifier = Modifier.size(16.dp))
                            Text("  Salvar cifrado no Cofre", color = Color(0xFF1F0D04), fontWeight = FontWeight.SemiBold)
                        }
                    }

                    if (vaultKeys.isEmpty()) {
                        item {
                            Text(
                                "Nenhuma chave salva no Cofre ainda. Adicione GEMINI_API_KEY acima.",
                                color = AccentAmber,
                                fontSize = 11.5.sp
                            )
                        }
                    } else {
                        items(vaultKeys) { keyName ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(SurfaceBg)
                                    .border(1.dp, HairlineBorder, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    keyName,
                                    color = AccentEmerald,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Text("••••••••", color = TextSecondary, fontSize = 12.sp)
                                IconButton(onClick = { onRemoveSecret(keyName) }) {
                                    Icon(Icons.Default.Delete, "Remover", tint = DangerRed, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }

                    item {
                        HorizontalDivider(color = HairlineBorder, modifier = Modifier.padding(vertical = 4.dp))
                        SectionHeader(
                            icon = Icons.Default.AccountCircle,
                            title = "Contas Google (GMS) & GitHub (git push/pull)",
                            subtitle = "Google Credential Manager (GMS) nao exige faturamento. GitHub usa Device Flow (sem client_secret no APK) para liberar git clone/pull/push."
                        )
                        Spacer(Modifier.height(8.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(SurfaceBg)
                                .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (account != null) {
                                Text(
                                    "Google conectado: ${account.displayName}",
                                    color = TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp
                                )
                                Text(
                                    account.email,
                                    color = AccentCyan,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp
                                )
                                OutlinedButton(
                                    onClick = onGoogleSignOut,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Logout, null, modifier = Modifier.size(16.dp))
                                    Text("  Desconectar conta Google", fontSize = 12.sp)
                                }
                            } else {
                                Button(
                                    onClick = onGoogleSignIn,
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        "Entrar com Google (GMS gratuito)",
                                        color = Color(0xFF082F49),
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            Button(
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !deviceFlowBusy,
                                onClick = onStartGitHubDeviceFlow,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (githubConnected) ElevatedBg else AccentEmerald
                                )
                            ) {
                                Text(
                                    if (githubConnected) "Reconectar GitHub (Device Flow)" else "Conectar GitHub (Device Flow · git push/pull)",
                                    color = if (githubConnected) AccentEmerald else Color(0xFF1F0D04),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            if (githubConnected) {
                                Text(
                                    "GitHub pronto para git clone / git pull / git push no Terminal e IA.",
                                    color = AccentEmerald,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            if (deviceCode != null) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(ElevatedBg)
                                        .border(1.dp, AccentEmerald.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        "Digite este codigo em github.com/login/device:",
                                        color = TextSecondary,
                                        fontSize = 11.5.sp
                                    )
                                    Text(
                                        deviceCode.userCode,
                                        color = AccentEmerald,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 20.sp
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            modifier = Modifier.weight(1f),
                                            onClick = {
                                                val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                cb.setPrimaryClip(ClipData.newPlainText("GitHub Code", deviceCode.userCode))
                                                Toast.makeText(ctx, "Codigo copiado!", Toast.LENGTH_SHORT).show()
                                                runCatching {
                                                    ctx.startActivity(
                                                        Intent(Intent.ACTION_VIEW, Uri.parse(deviceCode.verificationUri))
                                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    )
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
                                        ) {
                                            Icon(Icons.Default.ContentCopy, null, tint = Color(0xFF1F0D04), modifier = Modifier.size(14.dp))
                                            Text("  Copiar & Abrir GitHub", color = Color(0xFF1F0D04), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                        OutlinedButton(onClick = onCancelGitHubDeviceFlow) {
                                            Text("Cancelar", fontSize = 11.5.sp)
                                        }
                                    }
                                }
                            }

                            if (oauthStatus.isNotBlank()) {
                                Text(oauthStatus, color = AccentCyan, fontSize = 11.sp)
                            }

                            OutlinedButton(
                                onClick = { showAuthHelpDialog = true },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.AutoMirrored.Filled.HelpOutline, null, modifier = Modifier.size(15.dp))
                                Text("  Como configurar GitHub OAuth & Google GMS?", fontSize = 11.5.sp)
                            }
                        }
                    }

                    item {
                        HorizontalDivider(color = HairlineBorder, modifier = Modifier.padding(vertical = 4.dp))
                        SectionHeader(
                            icon = Icons.Default.SystemUpdateAlt,
                            title = "Ambiente \$PREFIX, Git & Gerenciador pkg",
                            subtitle = "Pacotes em: $prefixPath · git nativo em Rust ativo."
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = onPkgUpdate,
                            enabled = !pkgBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = ElevatedBg),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                if (pkgBusy) "Atualizando repositorio Termux..." else "Atualizar indice pkg (apt update)",
                                color = TextPrimary,
                                fontSize = 12.5.sp
                            )
                        }
                        if (pkgStatus.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(pkgStatus, color = AccentEmerald, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                        }
                    }

                    item {
                        HorizontalDivider(color = HairlineBorder, modifier = Modifier.padding(vertical = 4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onOpenTerms,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Gavel, null, modifier = Modifier.size(15.dp))
                                Text("  Termos & GPLv3", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    onClose()
                                    onOpenLicensesTab()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.VerifiedUser, null, modifier = Modifier.size(15.dp))
                                Text("  Creditos / Licencas", fontSize = 12.sp)
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                    }
                }
            }
        }
    }

    if (showAuthHelpDialog) {
        AlertDialog(
            onDismissRequest = { showAuthHelpDialog = false },
            containerColor = SurfaceBg,
            title = {
                Text("Guia: GitHub OAuth & Google GMS", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("1) GitHub (para git clone / pull / push):", color = AccentEmerald, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
                    Text(
                        "- Opcao A (OAuth Device Flow — recomendado):\n" +
                            "  1. Acesse github.com -> Settings -> Developer settings -> OAuth Apps -> New OAuth App.\n" +
                            "  2. Application name: Ferrox.\n" +
                            "  3. Homepage URL: https://github.com\n" +
<<<<<<< HEAD
                            "  4. Callback URL: com.ferrox.studio:/oauth2redirect\n" +
=======
                            "  4. Callback URL: https://github.com\n" +
>>>>>>> dfa5258 (teste 1)
                            "  5. Crie o app, marque 'Enable Device Flow' e salve.\n" +
                            "  6. Copie o Client ID e cole em GITHUB_OAUTH_CLIENT_ID no Cofre (nao precisa de Client Secret!).\n" +
                            "- Opcao B (Token direto):\n" +
                            "  Crie um Personal Access Token com escopo 'repo' e salve em GITHUB_TOKEN no Cofre.",
                        color = TextSecondary,
                        fontSize = 11.5.sp,
                        lineHeight = 16.5.sp
                    )
                    HorizontalDivider(color = HairlineBorder)
                    Text("2) Google GMS Login (gratuito, sem faturamento):", color = AccentCyan, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
                    Text(
                        "1. Acesse console.cloud.google.com e crie um projeto (nao precisa ativar faturamento).\n" +
                            "2. Em Google Auth Platform -> Branding/Audience, preencha nome do app (Ferrox) e e-mail.\n" +
                            "3. Em Clients -> Create Client -> Android: pacote com.ferrox.studio + SHA-1 da assinatura.\n" +
                            "4. Crie tambem um Client do tipo 'Web application' (mesmo projeto) e copie o Client ID.\n" +
                            "5. Cole esse Client ID em GOOGLE_WEB_CLIENT_ID no Cofre (ou nos Secrets do GitHub Actions).",
                        color = TextSecondary,
                        fontSize = 11.5.sp,
                        lineHeight = 16.5.sp
                    )
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                ctx.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/developers"))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(14.dp))
                        Text("  Abrir GitHub Developer Settings", fontSize = 11.5.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { showAuthHelpDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
                ) {
                    Text("Entendi", color = Color(0xFF1F0D04), fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }
}

@Composable
private fun SectionHeader(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Icon(icon, null, tint = AccentEmerald, modifier = Modifier.size(17.dp))
            Text(title, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        }
        Text(subtitle, color = TextSecondary, fontSize = 11.5.sp, lineHeight = 16.sp)
    }
}
