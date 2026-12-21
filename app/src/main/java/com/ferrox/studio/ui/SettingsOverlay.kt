package com.ferrox.studio.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ferrox.studio.AiAdmissionFilter
import com.ferrox.studio.AiCatalog
import com.ferrox.studio.AiKeyDetector
import com.ferrox.studio.AiProvider
import com.ferrox.studio.CascadeCandidate
import com.ferrox.studio.GitHubDeviceCode
import com.ferrox.studio.GoogleAccountSummary
import com.ferrox.studio.McpServerConfig
import com.ferrox.studio.SecurityVault
import kotlinx.coroutines.launch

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
    cascadeList: List<CascadeCandidate>,
    mcpServers: List<McpServerConfig>,
    mcpStatus: String,
    mcpBusy: Boolean,
    account: GoogleAccountSummary?,
    oauthStatus: String,
    deviceCode: GitHubDeviceCode?,
    deviceFlowBusy: Boolean,
    prefixPath: String,
    pkgStatus: String,
    pkgBusy: Boolean,
    onSelectProviderAndModel: (AiProvider, String) -> Unit,
    onUpdateCascade: (List<CascadeCandidate>) -> Unit,
    onSaveMcpServer: (McpServerConfig) -> Unit,
    onRemoveMcpServer: (String) -> Unit,
    onSyncMcp: () -> Unit,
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
    val scope = rememberCoroutineScope()
    var onlineKeyDraft by remember { mutableStateOf("") }
    var onlineDetectBusy by remember { mutableStateOf(false) }
    var onlineStatusMsg by remember { mutableStateOf("") }
    var customOnlineModelDraft by remember { mutableStateOf("") }
    var localUrlDraft by remember { mutableStateOf(AiProvider.CUSTOM.defaultBaseUrl) }
    var localKeyDraft by remember { mutableStateOf("") }
    var localModelDraft by remember { mutableStateOf("") }
    var cascadeCustomModel by remember { mutableStateOf("") }
    var cascadeProviderIdx by remember { mutableIntStateOf(0) }
    var mcpNameDraft by remember { mutableStateOf("") }
    var mcpTransportDraft by remember { mutableStateOf("stdio") }
    var mcpTargetDraft by remember { mutableStateOf("") }
    var secretKeyDraft by remember { mutableStateOf("") }
    var secretValDraft by remember { mutableStateOf("") }

    val configuredOnlineProviders = AiProvider.onlineProviders.filter { vaultKeys.contains(it.vaultKeyName) }
    val localConnected = vaultKeys.contains("CUSTOM_AI_BASE_URL") || vaultKeys.contains("CUSTOM_AI_API_KEY")
    val externalSecrets = vaultKeys.filterNot { it in SecurityVault.INTERNAL_SECRET_KEYS }
    val githubConnected = vaultKeys.contains("OAUTH_GITHUB_ACCESS_TOKEN") || vaultKeys.contains("GITHUB_TOKEN")

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = CanvasBg) {
            Column(modifier = Modifier.fillMaxSize().imePadding()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceBg)
                        .border(1.dp, HairlineBorder)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Ferrox · Configuracoes & Cofre", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("Orquestrador 4 Camadas · MCP · Secrets AES-256-GCM · \$PREFIX", color = TextSecondary, fontSize = 11.sp)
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
                            icon = Icons.Default.AutoAwesome,
                            title = "Provedores de IA (2 campos)",
                            subtitle = "Cole sua chave de API: identificamos Gemini, Claude, OpenAI, OpenRouter ou Groq sem gastar tokens."
                        )
                        Spacer(Modifier.height(8.dp))
                        Column(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(SurfaceBg)
                                .border(1.dp, if (configuredOnlineProviders.isNotEmpty()) AccentRustBright.copy(alpha = 0.65f) else HairlineBorder, RoundedCornerShape(10.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("IA Online", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
                                Text(
                                    if (configuredOnlineProviders.isEmpty()) "Nenhuma chave"
                                    else configuredOnlineProviders.joinToString(" · ") { it.displayName },
                                    color = if (configuredOnlineProviders.isEmpty()) TextSecondary else AccentEmerald,
                                    fontFamily = FontFamily.Monospace, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = onlineKeyDraft, onValueChange = { onlineKeyDraft = it },
                                    modifier = Modifier.weight(1f), singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    label = { Text("Chave API Online", fontSize = 11.sp) },
                                    placeholder = { Text("AIza..., sk-..., sk-ant-, gsk_...", fontSize = 11.sp) }
                                )
                                Button(
                                    enabled = !onlineDetectBusy && onlineKeyDraft.isNotBlank(),
                                    onClick = {
                                        val key = onlineKeyDraft.trim()
                                        onlineDetectBusy = true
                                        onlineStatusMsg = "Identificando provedor..."
                                        scope.launch {
                                            val detected = AiKeyDetector.detectOnlineProvider(key)
                                            onlineDetectBusy = false
                                            if (detected == null) {
                                                onlineStatusMsg = "Nao reconhecida automaticamente. Verifique a chave."
                                            } else {
                                                onSaveSecret(detected.vaultKeyName, key)
                                                val defModel = AiCatalog.modelsByProvider[detected]?.firstOrNull()?.id ?: activeModel
                                                onSelectProviderAndModel(detected, defModel)
                                                onlineKeyDraft = ""
                                                onlineStatusMsg = "Detectado ${detected.displayName} e salvo no Cofre."
                                            }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentRust)
                                ) { Text(if (onlineDetectBusy) "..." else "Conectar", color = Color.White, fontSize = 12.sp) }
                            }
                            if (onlineStatusMsg.isNotBlank()) Text(onlineStatusMsg, color = AccentCyan, fontSize = 11.sp)
                            configuredOnlineProviders.forEach { prov ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ElevatedBg).padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("${prov.displayName} (${prov.vaultKeyName})", color = AccentEmerald, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                    IconButton(onClick = { onRemoveSecret(prov.vaultKeyName) }, modifier = Modifier.size(24.dp)) {
                                        Icon(Icons.Default.Delete, "Remover", tint = DangerRed, modifier = Modifier.size(15.dp))
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = customOnlineModelDraft, onValueChange = { customOnlineModelDraft = it },
                                    modifier = Modifier.weight(1f), singleLine = true,
                                    label = { Text("Modelo customizado (opcional)", fontSize = 10.5.sp) },
                                    placeholder = { Text("Ex: gemini-2.5-pro, gpt-4.1", fontSize = 11.sp) }
                                )
                                TextButton(
                                    enabled = customOnlineModelDraft.isNotBlank(),
                                    onClick = {
                                        val mdl = customOnlineModelDraft.trim()
                                        val (ok, reason) = AiAdmissionFilter.validateModel(mdl)
                                        if (!ok) Toast.makeText(ctx, reason ?: "Modelo bloqueado.", Toast.LENGTH_LONG).show()
                                        else {
                                            val targetProv = if (activeProvider == AiProvider.CUSTOM) configuredOnlineProviders.firstOrNull() ?: AiProvider.GEMINI else activeProvider
                                            onSelectProviderAndModel(targetProv, mdl)
                                            customOnlineModelDraft = ""
                                        }
                                    }
                                ) { Text("Aplicar", color = AccentCyan, fontSize = 12.sp) }
                            }
                        }
                    }

                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(SurfaceBg)
                                .border(1.dp, if (localConnected) AccentCyan.copy(alpha = 0.65f) else HairlineBorder, RoundedCornerShape(10.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("IA Local", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
                                Text(if (localConnected) "Configurado" else "Ollama / llama.cpp", color = if (localConnected) AccentCyan else TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
                            }
                            OutlinedTextField(
                                value = localUrlDraft, onValueChange = { localUrlDraft = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                                label = { Text("Endpoint Base URL", fontSize = 11.sp) }, placeholder = { Text("http://127.0.0.1:11434/v1", fontSize = 11.sp) }
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = localKeyDraft, onValueChange = { localKeyDraft = it }, modifier = Modifier.weight(1f), singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(), label = { Text("Token (opcional)", fontSize = 11.sp) }, placeholder = { Text("Bearer opcional", fontSize = 11.sp) }
                                )
                                OutlinedTextField(
                                    value = localModelDraft, onValueChange = { localModelDraft = it }, modifier = Modifier.weight(1f), singleLine = true,
                                    label = { Text("Modelo local", fontSize = 11.sp) }, placeholder = { Text("qwen2.5-coder:7b", fontSize = 11.sp) }
                                )
                            }
                            Button(
                                onClick = {
                                    val urlClean = localUrlDraft.trim().ifBlank { AiProvider.CUSTOM.defaultBaseUrl }
                                    val mdl = localModelDraft.trim().ifBlank { "qwen2.5-coder:7b" }
                                    val (ok, reason) = AiAdmissionFilter.validateModel(mdl)
                                    if (!ok) Toast.makeText(ctx, reason ?: "Modelo bloqueado.", Toast.LENGTH_LONG).show()
                                    else {
                                        onSaveSecret("CUSTOM_AI_BASE_URL", urlClean)
                                        if (localKeyDraft.isNotBlank()) onSaveSecret("CUSTOM_AI_API_KEY", localKeyDraft.trim())
                                        onSelectProviderAndModel(AiProvider.CUSTOM, mdl)
                                        localKeyDraft = ""
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = ElevatedBg), modifier = Modifier.fillMaxWidth()
                            ) { Text("Salvar IA Local e Ativar", color = AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = customInstruction, onValueChange = onChangeCustomInstruction, modifier = Modifier.fillMaxWidth(),
                            minLines = 2, maxLines = 4, label = { Text("Instrucao extra para a IA (opcional)", fontSize = 11.sp) },
                            placeholder = { Text("Ex: Priorize Rust e explique com exemplos curtos.", fontSize = 12.sp) }
                        )
                    }

                    item {
                        HorizontalDivider(color = HairlineBorder, modifier = Modifier.padding(vertical = 4.dp))
                        SectionHeader(
                            icon = Icons.Default.Layers,
                            title = "Motor de Fallback em Cascata",
                            subtitle = "Se o modelo principal falhar (429/500/offline ou 2 erros de tool), troca silenciosamente para o proximo."
                        )
                        Spacer(Modifier.height(6.dp))
                        val providerChoices = AiProvider.entries
                        val selectedCascadeProv = providerChoices[cascadeProviderIdx % providerChoices.size]
                        Column(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(SurfaceBg)
                                .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp)).padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("1º (Principal): ${activeProvider.displayName} · $activeModel", color = AccentEmerald, fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            if (cascadeList.isEmpty()) {
                                Text("Nenhum fallback adicional configurado.", color = TextSecondary, fontSize = 11.sp)
                            } else {
                                cascadeList.forEachIndexed { idx, item ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ElevatedBg).padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("${idx + 2}º · ${item.provider.displayName} · ${item.model}", color = TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        IconButton(enabled = idx > 0, onClick = {
                                            val c = cascadeList.toMutableList(); val m = c.removeAt(idx); c.add(idx - 1, m); onUpdateCascade(c)
                                        }, modifier = Modifier.size(26.dp)) { Icon(Icons.Default.ArrowUpward, "Subir", tint = if (idx > 0) AccentCyan else TextSecondary.copy(alpha = 0.3f), modifier = Modifier.size(15.dp)) }
                                        IconButton(enabled = idx < cascadeList.lastIndex, onClick = {
                                            val c = cascadeList.toMutableList(); val m = c.removeAt(idx); c.add(idx + 1, m); onUpdateCascade(c)
                                        }, modifier = Modifier.size(26.dp)) { Icon(Icons.Default.ArrowDownward, "Descer", tint = if (idx < cascadeList.lastIndex) AccentCyan else TextSecondary.copy(alpha = 0.3f), modifier = Modifier.size(15.dp)) }
                                        IconButton(onClick = {
                                            val c = cascadeList.toMutableList(); c.removeAt(idx); onUpdateCascade(c)
                                        }, modifier = Modifier.size(26.dp)) { Icon(Icons.Default.Delete, "Remover", tint = DangerRed, modifier = Modifier.size(15.dp)) }
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(onClick = { cascadeProviderIdx = (cascadeProviderIdx + 1) % providerChoices.size }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                                    Text(selectedCascadeProv.displayName, fontSize = 11.sp, color = AccentYellow)
                                }
                                OutlinedTextField(
                                    value = cascadeCustomModel, onValueChange = { cascadeCustomModel = it }, modifier = Modifier.weight(1f), singleLine = true,
                                    label = { Text("Modelo de fallback", fontSize = 10.5.sp) },
                                    placeholder = { Text(AiCatalog.modelsByProvider[selectedCascadeProv]?.firstOrNull()?.id ?: "gpt-4o-mini", fontSize = 10.5.sp) }
                                )
                                Button(
                                    onClick = {
                                        val mdl = cascadeCustomModel.trim().ifBlank { AiCatalog.modelsByProvider[selectedCascadeProv]?.firstOrNull()?.id.orEmpty() }
                                        val (ok, reason) = AiAdmissionFilter.validateModel(mdl)
                                        if (!ok) Toast.makeText(ctx, reason ?: "Modelo rejeitado.", Toast.LENGTH_LONG).show()
                                        else {
                                            val cand = CascadeCandidate(selectedCascadeProv, mdl)
                                            if (cascadeList.none { it == cand }) onUpdateCascade(cascadeList + cand)
                                            cascadeCustomModel = ""
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                ) { Icon(Icons.Default.Add, null, tint = Color(0xFF052E1E), modifier = Modifier.size(16.dp)) }
                            }
                        }
                    }

                    item {
                        HorizontalDivider(color = HairlineBorder, modifier = Modifier.padding(vertical = 4.dp))
                        SectionHeader(
                            icon = Icons.Default.Hub,
                            title = "Servidores MCP (stdio / SSE)",
                            subtitle = "Qualquer modelo aciona tools externas via buscar_ferramentas e executar_mcp."
                        )
                        Spacer(Modifier.height(6.dp))
                        Column(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(SurfaceBg)
                                .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp)).padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            mcpServers.forEach { srv ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(ElevatedBg).padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${srv.name} [${srv.transport.uppercase()}]", color = if (srv.enabled) AccentCyan else TextSecondary, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                        Text(srv.target, color = TextSecondary, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Switch(checked = srv.enabled, onCheckedChange = { onSaveMcpServer(srv.copy(enabled = it)) })
                                    IconButton(onClick = { onRemoveMcpServer(srv.id) }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Default.Delete, "Remover", tint = DangerRed, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = mcpNameDraft, onValueChange = { mcpNameDraft = it }, modifier = Modifier.weight(1f), singleLine = true,
                                    label = { Text("Nome", fontSize = 10.5.sp) }, placeholder = { Text("Ex: git-mcp", fontSize = 10.5.sp) }
                                )
                                OutlinedButton(onClick = { mcpTransportDraft = if (mcpTransportDraft == "stdio") "sse" else "stdio" }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                                    Text(mcpTransportDraft.uppercase(), color = AccentYellow, fontSize = 11.sp)
                                }
                            }
                            OutlinedTextField(
                                value = mcpTargetDraft, onValueChange = { mcpTargetDraft = it }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                                label = { Text(if (mcpTransportDraft == "stdio") "Comando stdio" else "Endpoint HTTP / SSE", fontSize = 10.5.sp) },
                                placeholder = { Text(if (mcpTransportDraft == "stdio") "npx -y @modelcontextprotocol/server-filesystem ." else "https://meu-servidor.local/mcp", fontSize = 10.5.sp) }
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = mcpTargetDraft.isNotBlank(),
                                    onClick = {
                                        val cleanName = mcpNameDraft.trim().ifBlank { "mcp_${mcpServers.size + 1}" }
                                        val id = cleanName.lowercase().replace(Regex("[^a-z0-9_-]"), "_").ifBlank { "mcp_${System.currentTimeMillis() % 1000}" }
                                        onSaveMcpServer(McpServerConfig(id = id, name = cleanName, transport = mcpTransportDraft, target = mcpTargetDraft.trim(), enabled = true))
                                        mcpNameDraft = ""; mcpTargetDraft = ""
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald), modifier = Modifier.weight(1f)
                                ) { Text("Adicionar MCP", color = Color(0xFF052E1E), fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                                OutlinedButton(enabled = !mcpBusy, onClick = onSyncMcp, modifier = Modifier.weight(1f)) {
                                    Text(if (mcpBusy) "Sincronizando..." else "Sincronizar tools", color = AccentCyan, fontSize = 11.5.sp)
                                }
                            }
                            if (mcpStatus.isNotBlank()) Text(mcpStatus, color = AccentCyan, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
                        }
                    }

                    item {
                        HorizontalDivider(color = HairlineBorder, modifier = Modifier.padding(vertical = 4.dp))
                        SectionHeader(
                            icon = Icons.Default.Key,
                            title = "Cofre AES-256-GCM (Secrets para APIs Externas)",
                            subtitle = "Adicione chaves de servicos externos (Stripe, Supabase, Maps). A IA recebe apenas os nomes (\$VAR) para scripts e apps."
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("STRIPE_API_KEY" to "Stripe", "SUPABASE_URL" to "Supabase", "MAPS_API_KEY" to "Maps", "GITHUB_TOKEN" to "GH Token").forEach { (preset, label) ->
                                OutlinedButton(onClick = { secretKeyDraft = preset }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp), modifier = Modifier.weight(1f)) {
                                    Text(label, fontSize = 10.sp, maxLines = 1)
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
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
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = secretKeyDraft, onValueChange = { secretKeyDraft = it }, modifier = Modifier.weight(1f), singleLine = true,
                                label = { Text("Variavel / Nome", fontSize = 11.sp) }, placeholder = { Text("Ex: RESEND_API_KEY", fontSize = 11.sp) }
                            )
                            OutlinedTextField(
                                value = secretValDraft, onValueChange = { secretValDraft = it }, modifier = Modifier.weight(1.2f), singleLine = true,
                                visualTransformation = PasswordVisualTransformation(), label = { Text("Valor secreto", fontSize = 11.sp) }, placeholder = { Text("Cole o token aqui", fontSize = 11.sp) }
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                if (secretKeyDraft.isNotBlank() && secretValDraft.isNotBlank()) {
                                    onSaveSecret(secretKeyDraft.trim(), secretValDraft.trim())
                                    secretKeyDraft = ""; secretValDraft = ""
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald), modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Security, null, tint = Color(0xFF1F0D04), modifier = Modifier.size(16.dp))
                            Text("  Salvar cifrado no Cofre", color = Color(0xFF1F0D04), fontWeight = FontWeight.SemiBold)
                        }
                    }

                    if (externalSecrets.isEmpty()) {
                        item { Text("Nenhuma Secret de API externa salva ainda.", color = TextSecondary, fontSize = 11.5.sp) }
                    } else {
                        items(externalSecrets) { keyName ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(SurfaceBg).border(1.dp, HairlineBorder, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(keyName, color = AccentEmerald, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                Text("••••••••", color = TextSecondary, fontSize = 12.sp)
                                IconButton(onClick = { onRemoveSecret(keyName) }) { Icon(Icons.Default.Delete, "Remover", tint = DangerRed, modifier = Modifier.size(16.dp)) }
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

                            if (!githubConnected) {
                                Button(
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = !deviceFlowBusy,
                                    onClick = onStartGitHubDeviceFlow,
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
                                ) {
                                    Text(
                                        if (deviceFlowBusy) "Aguardando autorizacao no GitHub..." else "Conectar GitHub (Device Flow · git push/pull)",
                                        color = Color(0xFF1F0D04),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            } else {
                                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("GitHub conectado (git clone/pull/push ativos)", color = AccentEmerald, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    TextButton(onClick = {
                                        onRemoveSecret("OAUTH_GITHUB_ACCESS_TOKEN")
                                        onRemoveSecret("GITHUB_TOKEN")
                                    }) { Text("Desconectar", color = DangerRed, fontSize = 11.sp) }
                                }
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
                            "  4. Callback URL: https://github.com\n" +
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
