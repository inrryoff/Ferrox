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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class OssCredit(
    val name: String,
    val author: String,
    val license: String,
    val role: String,
    val url: String
)

private val OSS_CREDITS = listOf(
    OssCredit(
        name = "Ferrox (v0.1.0-beta)",
        author = "Inrry Castro (inrryoff)",
        license = "GNU GPLv3",
        role = "IDE nativa Android (Rust JNI + Jetpack Compose) sem rastreadores.",
        url = "https://www.gnu.org/licenses/gpl-3.0.html"
    ),
    OssCredit(
        name = "termux/termux-app (v0.118.3)",
        author = "Termux Contributors",
        license = "GNU GPLv3",
        role = "Integracao opcional externa via RUN_COMMAND (sem embutir APK ou modulos do Termux).",
        url = "https://github.com/termux/termux-app"
    ),
    OssCredit(
        name = "Rosemoe/sora-editor (0.24.4)",
        author = "Rosemoe",
        license = "LGPL-2.1",
        role = "Editor de codigo nativo de alta fluidez com selecao e esquema carbon.",
        url = "https://github.com/Rosemoe/sora-editor"
    ),
    OssCredit(
        name = "openid/appauth-android (0.11.1)",
        author = "OpenID Foundation",
        license = "Apache-2.0",
        role = "Autenticacao OAuth 2.0 PKCE em Custom Tabs para GitHub e Google.",
        url = "https://github.com/openid/appauth-android"
    ),
    OssCredit(
        name = "noties/markwon (4.6.2)",
        author = "Dimitry Ivanov",
        license = "Apache-2.0",
        role = "Renderizacao nativa de respostas em Markdown GFM, tabelas e tasklists.",
        url = "https://github.com/noties/markwon"
    ),
    OssCredit(
        name = "Rust Core Crates",
        author = "Comunidade Rust",
        license = "MIT / Apache-2.0",
        role = "ureq (rustls), serde, serde_json, tar, flate2, zip, lzma-rs, sha2, hex, jni.",
        url = "https://crates.io"
    )
)

fun openExternalUrl(ctx: Context, url: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
    }.onFailure {
        Toast.makeText(ctx, "Nao foi possivel abrir o navegador.", Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun TermsGplDialog(
    alreadyAccepted: Boolean,
    onAccept: () -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = { if (alreadyAccepted) onDismiss() },
        containerColor = SurfaceBg,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Gavel, null, tint = AccentEmerald, modifier = Modifier.size(20.dp))
                Text("Termos de Uso & GNU GPLv3", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Ferrox v0.1.0-beta — criado por Inrry Castro (inrryoff).",
                    color = AccentCyan,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "1. Licenca Livre (GNU GPLv3): Este aplicativo e distribuido sob a licenca GNU General Public License v3.0, sem garantias. A integracao com Termux externo e opcional.",
                    color = TextSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )
                Text(
                    "2. Privacidade e Secrets: Suas chaves de API e tokens OAuth ficam cifrados localmente no Android Keystore (AES-256-GCM) e nunca sao enviados a servidores de terceiros nem vinculados ao historico da conta.",
                    color = TextSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )
                Text(
                    "3. Execucao Local: Comandos no terminal, arquivos do workspace e pacotes em \$PREFIX operam dentro do sandbox do app no seu aparelho.",
                    color = TextSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )
                OutlinedButton(
                    onClick = { openExternalUrl(ctx, "https://www.gnu.org/licenses/gpl-3.0.html") },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(15.dp))
                    Text("  Ler texto oficial da GPLv3 (gnu.org)", fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onAccept,
                colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
            ) {
                Text(
                    if (alreadyAccepted) "Entendido" else "Aceitar GPLv3 e Continuar",
                    color = Color(0xFF052E1E),
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = if (alreadyAccepted) {
            {
                TextButton(onClick = onDismiss) {
                    Text("Fechar", color = TextSecondary)
                }
            }
        } else null
    )
}

@Composable
fun LicensesTabScreen(onOpenTermsPopup: () -> Unit) {
    val ctx = LocalContext.current
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(CanvasBg),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(SurfaceBg)
                    .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.VerifiedUser, null, tint = AccentEmerald, modifier = Modifier.size(20.dp))
                    Text(
                        "Ferrox · v0.1.0-beta",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
                Text(
                    "Autor: Inrry Castro (inrryoff) · Licenca GNU GPLv3",
                    color = AccentCyan,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
                Text(
                    "IDE Android enxuta em Rust + Kotlin/Compose, sem telemetria ou rastreadores, com codigo aberto e creditos transparentes.",
                    color = TextSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onOpenTermsPopup,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("Termos & GPLv3", color = Color(0xFF052E1E), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = { openExternalUrl(ctx, "https://www.gnu.org/licenses/gpl-3.0.html") },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(14.dp))
                        Text(" gnu.org/gpl-3.0", fontSize = 12.sp)
                    }
                }
            }
        }

        item {
            Text(
                "Projetos & Bibliotecas Open Source",
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.5.sp,
                modifier = Modifier.padding(top = 4.dp, start = 2.dp)
            )
        }

        items(OSS_CREDITS) { item ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(SurfaceBg)
                    .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        item.name,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.5.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        item.license,
                        color = AccentEmerald,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    "Autor: ${item.author}",
                    color = AccentCyan,
                    fontSize = 11.5.sp
                )
                Text(
                    item.role,
                    color = TextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
                TextButton(
                    onClick = { openExternalUrl(ctx, item.url) },
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = TextSecondary, modifier = Modifier.size(13.dp))
                    Text("  ${item.url}", color = TextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}
