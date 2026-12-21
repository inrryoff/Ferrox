package com.gemai.studio.ui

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.RadioButtonUnchecked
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gemai.studio.GoogleAccountSummary
import com.gemai.studio.OAuthProvider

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
    activeModel: String,
    customInstruction: String,
    vaultKeys: List<String>,
    account: GoogleAccountSummary?,
    oauthStatus: String,
    prefixPath: String,
    pkgStatus: String,
    pkgBusy: Boolean,
    onSelectModel: (String) -> Unit,
    onChangeCustomInstruction: (String) -> Unit,
    onSaveSecret: (String, String) -> Unit,
    onRemoveSecret: (String) -> Unit,
    onGoogleSignIn: () -> Unit,
    onGoogleSignOut: () -> Unit,
    onStartOAuth: (OAuthProvider) -> Unit,
    onPkgUpdate: () -> Unit,
    onOpenTerms: () -> Unit,
    onOpenLicensesTab: () -> Unit,
    onClose: () -> Unit
) {
    var customModelDraft by remember(activeModel) { mutableStateOf(activeModel) }
    var secretKeyDraft by remember { mutableStateOf("GEMINI_API_KEY") }
    var secretValDraft by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = CanvasBg
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Full-screen overlay top bar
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
                            "Configuracoes & Cofre",
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            "Modelos Gemini · Secrets AES-256-GCM · Contas · \$PREFIX",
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
                    // 1. SECAO MODELO GEMINI
                    item {
                        SectionHeader(
                            icon = Icons.Default.Memory,
                            title = "Modelo da IA (Gemini)",
                            subtitle = "Escolha um modelo especifico ou informe o ID exato abaixo."
                        )
                    }

                    items(GEMINI_MODEL_OPTIONS) { opt ->
                        val selected = activeModel == opt.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) ElevatedBg else SurfaceBg)
                                .border(
                                    1.dp,
                                    if (selected) AccentEmerald else HairlineBorder,
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable {
                                    customModelDraft = opt.id
                                    onSelectModel(opt.id)
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                null,
                                tint = if (selected) AccentEmerald else TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(opt.title, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("${opt.id} · ${opt.note}", color = TextSecondary, fontSize = 11.sp)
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
                                label = { Text("ID do modelo especifico", fontSize = 11.sp) }
                            )
                            Button(
                                onClick = {
                                    val clean = customModelDraft.trim()
                                    if (clean.isNotEmpty()) onSelectModel(clean)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = AccentCyan)
                            ) {
                                Text("Aplicar", color = Color(0xFF082F49), fontWeight = FontWeight.SemiBold)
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

                    // 2. SECAO COFRE AES-256-GCM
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
                            listOf("GEMINI_API_KEY", "GITHUB_OAUTH_CLIENT_ID", "GOOGLE_WEB_CLIENT_ID").forEach { preset ->
                                OutlinedButton(
                                    onClick = { secretKeyDraft = preset },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        preset.substringBefore("_"),
                                        fontSize = 10.5.sp,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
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
                            Icon(Icons.Default.Security, null, tint = Color(0xFF052E1E), modifier = Modifier.size(16.dp))
                            Text("  Salvar cifrado no Cofre", color = Color(0xFF052E1E), fontWeight = FontWeight.SemiBold)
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

                    // 3. SECAO CONTAS & AUTENTICACAO
                    item {
                        HorizontalDivider(color = HairlineBorder, modifier = Modifier.padding(vertical = 4.dp))
                        SectionHeader(
                            icon = Icons.Default.AccountCircle,
                            title = "Contas Google (GMS) & GitHub OAuth",
                            subtitle = "Google Credential Manager (GMS) e gratuito e nao exige conta de faturamento. O historico de conversas e separado por conta."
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
                                    "Conectado: ${account.displayName}",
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
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OAuthProvider.entries.forEach { provider ->
                                    OutlinedButton(
                                        modifier = Modifier.weight(1f),
                                        onClick = { onStartOAuth(provider) }
                                    ) {
                                        Text(provider.label, fontSize = 11.5.sp)
                                    }
                                }
                            }
                            if (oauthStatus.isNotBlank()) {
                                Text(oauthStatus, color = AccentCyan, fontSize = 11.sp)
                            }
                        }
                    }

                    // 4. SECAO $PREFIX & PKG
                    item {
                        HorizontalDivider(color = HairlineBorder, modifier = Modifier.padding(vertical = 4.dp))
                        SectionHeader(
                            icon = Icons.Default.SystemUpdateAlt,
                            title = "Ambiente \$PREFIX & Gerenciador pkg / apt",
                            subtitle = "Pacotes instalados em: $prefixPath"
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

                    // 5. TERMOS & LICENCAS GPLv3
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
        Text(subtitle, color = TextSecondary, fontSize = 11.5.sp, lineHeight = 16.sp)
    }
}
