package com.ferrox.studio.ui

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
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Science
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
    driveStatus: String,
    driveBusy: Boolean,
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
    onDriveBackup: (String) -> Unit,
    onDriveRestore: (String) -> Unit,
    onDriveExportZip: () -> Unit,
    onDriveListZips: () -> Unit,
    onDriveExportDocs: () -> Unit,
    onDriveExportColab: () -> Unit,
    onDriveBackup: (String) -> Unit,
    onDriveRestore: (String) -> Unit,
    onDriveExportZip: () -> Unit,
    onDriveListZips: () -> Unit,
    onDriveExportDocs: () -> Unit,
    onDriveExportColab: () -> Unit,
    onDriveBackup: (String) -> Unit,
    onDriveRestore: (String) -> Unit,
    onDriveExportZip: () -> Unit,
    onDriveListZips: () -> Unit,
    onDriveExportDocs: () -> Unit,
    onDriveExportColab: () -> Unit,
    onDriveBackup: (String) -> Unit,
    onDriveRestore: (String) -> Unit,
    onDriveExportZip: () -> Unit,
    onDriveListZips: () -> Unit,
    onDriveExportDocs: () -> Unit,
    onDriveExportColab: () -> Unit,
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
    var driveBackupPassword by remember { mutableStateOf("") }
    var driveBackupPassword by remember { mutableStateOf("") }
    var driveBackupPassword by remember { mutableStateOf("") }
    var driveBackupPassword by remember { mutableStateOf("") }

    val configuredOnlineProviders = AiProvider.onlineProviders.filter { vaultKeys.contains(it.vaultKeyName) }
    val localConnected = vaultKeys.contains("CUSTOM_AI_BASE_URL") || vaultKeys.contains("CUSTOM_AI_API_KEY")
    val externalSecrets = vaultKeys.filterNot { it in SecurityVault.INTERNAL_SECRET_KEYS }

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
                        Text("Configuracoes", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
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
                            title = "Provedores de IA",
                            subtitle = ""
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
                            ) { Text("Salvar IA Local", color = AccentCyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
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
                            title = "Fallback",
                            subtitle = ""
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
                            title = "MCP",
                            subtitle = ""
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
                            title = "APIs e Secrets",
                            subtitle = ""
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
                            Text("  Salvar", color = Color(0xFF1F0D04), fontWeight = FontWeight.SemiBold)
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
                            title = "Contas",
                            subtitle = "Login Google identifica sua conta (nao libera API do Gemini)."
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
                                HorizontalDivider(color = HairlineBorder)
                                OutlinedTextField(
                                    value = driveBackupPassword,
                                    onValueChange = { driveBackupPassword = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    label = { Text("Senha para chaves no backup (opcional)", fontSize = 10.5.sp) },
                                    placeholder = { Text("Deixe vazio para nao enviar chaves", fontSize = 10.5.sp) }
                                )
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(
                                        onClick = { onDriveBackup(driveBackupPassword) },
                                        enabled = !driveBusy,
                                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.CloudUpload, null, tint = Color(0xFF082F49), modifier = Modifier.size(14.dp))
                                        Text(" Backup", color = Color(0xFF082F49), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    OutlinedButton(
                                        onClick = { onDriveRestore(driveBackupPassword) },
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.CloudDownload, null, modifier = Modifier.size(14.dp))
                                        Text(" Restaurar", fontSize = 11.5.sp)
                                    }
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(
                                        onClick = onDriveExportZip,
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.FolderZip, null, modifier = Modifier.size(14.dp))
                                        Text(" Salvar .zip", fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = onDriveListZips,
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.CloudDownload, null, modifier = Modifier.size(14.dp))
                                        Text(" Abrir .zip", fontSize = 11.sp)
                                    }
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(
                                        onClick = onDriveExportDocs,
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Description, null, modifier = Modifier.size(14.dp))
                                        Text(" Docs", fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = onDriveExportColab,
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Science, null, modifier = Modifier.size(14.dp))
                                        Text(" Colab", fontSize = 11.sp)
                                    }
                                }
                                if (driveStatus.isNotBlank()) {
                                    Text(driveStatus, color = AccentCyan, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
                                }
                                HorizontalDivider(color = HairlineBorder)
                                OutlinedTextField(
                                    value = driveBackupPassword,
                                    onValueChange = { driveBackupPassword = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    label = { Text("Senha para chaves no backup (opcional)", fontSize = 10.5.sp) },
                                    placeholder = { Text("Deixe vazio para nao enviar chaves", fontSize = 10.5.sp) }
                                )
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(
                                        onClick = { onDriveBackup(driveBackupPassword) },
                                        enabled = !driveBusy,
                                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.CloudUpload, null, tint = Color(0xFF082F49), modifier = Modifier.size(14.dp))
                                        Text(" Backup", color = Color(0xFF082F49), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    OutlinedButton(
                                        onClick = { onDriveRestore(driveBackupPassword) },
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.CloudDownload, null, modifier = Modifier.size(14.dp))
                                        Text(" Restaurar", fontSize = 11.5.sp)
                                    }
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(
                                        onClick = onDriveExportZip,
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.FolderZip, null, modifier = Modifier.size(14.dp))
                                        Text(" Salvar .zip", fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = onDriveListZips,
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.CloudDownload, null, modifier = Modifier.size(14.dp))
                                        Text(" Abrir .zip", fontSize = 11.sp)
                                    }
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(
                                        onClick = onDriveExportDocs,
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Description, null, modifier = Modifier.size(14.dp))
                                        Text(" Docs", fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = onDriveExportColab,
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Science, null, modifier = Modifier.size(14.dp))
                                        Text(" Colab", fontSize = 11.sp)
                                    }
                                }
                                if (driveStatus.isNotBlank()) {
                                    Text(driveStatus, color = AccentCyan, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
                                }
                                HorizontalDivider(color = HairlineBorder)
                                OutlinedTextField(
                                    value = driveBackupPassword,
                                    onValueChange = { driveBackupPassword = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    label = { Text("Senha para chaves no backup (opcional)", fontSize = 10.5.sp) },
                                    placeholder = { Text("Deixe vazio para nao enviar chaves", fontSize = 10.5.sp) }
                                )
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(
                                        onClick = { onDriveBackup(driveBackupPassword) },
                                        enabled = !driveBusy,
                                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.CloudUpload, null, tint = Color(0xFF082F49), modifier = Modifier.size(14.dp))
                                        Text(" Backup", color = Color(0xFF082F49), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    OutlinedButton(
                                        onClick = { onDriveRestore(driveBackupPassword) },
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.CloudDownload, null, modifier = Modifier.size(14.dp))
                                        Text(" Restaurar", fontSize = 11.5.sp)
                                    }
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(
                                        onClick = onDriveExportZip,
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.FolderZip, null, modifier = Modifier.size(14.dp))
                                        Text(" Salvar .zip", fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = onDriveListZips,
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.CloudDownload, null, modifier = Modifier.size(14.dp))
                                        Text(" Abrir .zip", fontSize = 11.sp)
                                    }
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(
                                        onClick = onDriveExportDocs,
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Description, null, modifier = Modifier.size(14.dp))
                                        Text(" Docs", fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = onDriveExportColab,
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Science, null, modifier = Modifier.size(14.dp))
                                        Text(" Colab", fontSize = 11.sp)
                                    }
                                }
                                if (driveStatus.isNotBlank()) {
                                    Text(driveStatus, color = AccentCyan, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
                                }
                                HorizontalDivider(color = HairlineBorder)
                                OutlinedTextField(
                                    value = driveBackupPassword,
                                    onValueChange = { driveBackupPassword = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    label = { Text("Senha para chaves no backup (opcional)", fontSize = 10.5.sp) },
                                    placeholder = { Text("Deixe vazio para nao enviar chaves", fontSize = 10.5.sp) }
                                )
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(
                                        onClick = { onDriveBackup(driveBackupPassword) },
                                        enabled = !driveBusy,
                                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.CloudUpload, null, tint = Color(0xFF082F49), modifier = Modifier.size(14.dp))
                                        Text(" Backup", color = Color(0xFF082F49), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    OutlinedButton(
                                        onClick = { onDriveRestore(driveBackupPassword) },
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.CloudDownload, null, modifier = Modifier.size(14.dp))
                                        Text(" Restaurar", fontSize = 11.5.sp)
                                    }
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(
                                        onClick = onDriveExportZip,
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.FolderZip, null, modifier = Modifier.size(14.dp))
                                        Text(" Salvar .zip", fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = onDriveListZips,
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.CloudDownload, null, modifier = Modifier.size(14.dp))
                                        Text(" Abrir .zip", fontSize = 11.sp)
                                    }
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(
                                        onClick = onDriveExportDocs,
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Description, null, modifier = Modifier.size(14.dp))
                                        Text(" Docs", fontSize = 11.sp)
                                    }
                                    OutlinedButton(
                                        onClick = onDriveExportColab,
                                        enabled = !driveBusy,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Science, null, modifier = Modifier.size(14.dp))
                                        Text(" Colab", fontSize = 11.sp)
                                    }
                                }
                                if (driveStatus.isNotBlank()) {
                                    Text(driveStatus, color = AccentCyan, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp)
                                }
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

                        }
                    }

                    item {
                        HorizontalDivider(color = HairlineBorder, modifier = Modifier.padding(vertical = 4.dp))
                        SectionHeader(
                            icon = Icons.Default.SystemUpdateAlt,
                            title = "Terminal e Pacotes",
                            subtitle = "$prefixPath"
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
        if (subtitle.isNotBlank()) {
            Text(subtitle, color = TextSecondary, fontSize = 11.sp, lineHeight = 15.sp)
        }
    }
}
