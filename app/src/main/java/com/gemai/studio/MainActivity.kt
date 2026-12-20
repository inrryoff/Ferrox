package com.gemai.studio

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gemai.studio.ui.*
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { GemAiTheme { GemAiRoot() } }
    }
}

private enum class Tab(val label: String) {
    CHAT("Chat"),
    TERMINAL("Terminal"),
    FILES("Arquivos"),
    VAULT("Cofre")
}

private data class Msg(val role: String, val text: String)

private fun copyText(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("GemAi", text))
    Toast.makeText(ctx, "Copiado", Toast.LENGTH_SHORT).show()
}

private fun sanitizeFileName(raw: String): String {
    return raw.substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        .take(96)
        .ifBlank { "upload.txt" }
}

private fun queryDisplayName(ctx: Context, uri: Uri): String {
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) return sanitizeFileName(c.getString(0) ?: "upload.txt")
    }
    return "upload.txt"
}

@Composable
private fun GemAiRoot() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val vault = remember { SecurityVault(ctx) }
    val workspace = remember { File(ctx.filesDir, "workspace").apply { mkdirs() } }

    var tab by remember { mutableStateOf(Tab.CHAT) }
    var model by remember { mutableStateOf("gemini-3.5-flash-lite") }
    var messages by remember { mutableStateOf(listOf<Msg>()) }
    var chatDraft by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }

    var termLog by remember { mutableStateOf(listOf("GemAi Rust Core pronto. Digite 'help'.")) }
    var termDraft by remember { mutableStateOf("") }
    var files by remember { mutableStateOf(workspace.listFiles()?.sortedBy { it.name } ?: emptyList()) }
    var vaultKeys by remember { mutableStateOf(vault.listKeys()) }
    var googleAccount by remember { mutableStateOf<GoogleAccountSummary?>(null) }

    fun refreshFiles() {
        files = workspace.listFiles()?.sortedBy { it.name } ?: emptyList()
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                val name = queryDisplayName(ctx, uri)
                val dest = File(workspace, name)
                ctx.contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { out -> input.copyTo(out) }
                }
                refreshFiles()
                Toast.makeText(ctx, "Importado: $name", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(ctx, "Falha ao importar arquivo", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun sendChat(prompt: String) {
        val clean = prompt.trim()
        if (clean.isEmpty() || sending) return
        val next = messages + Msg("user", clean)
        messages = next
        chatDraft = ""
        sending = true

        val arr = JSONArray()
        next.takeLast(16).forEach { m -> arr.put(JSONObject().put("role", m.role).put("text", m.text)) }

        scope.launch {
            val res = NativeCore.chat(
                apiKey = vault.effectiveGeminiKey(),
                model = model,
                systemInstruction = "Você é o GemAi Studio rodando nativamente em Rust + Kotlin. Responda em pt-BR direto e objetivo.",
                historyJson = arr.toString()
            )
            sending = false
            messages = messages + Msg("assistant", if (res.ok) res.output else "Erro: ${res.output}")
        }
    }

    fun runTerm(cmd: String) {
        val clean = cmd.trim()
        if (clean.isEmpty()) return
        termDraft = ""
        if (clean == "clear") {
            termLog = emptyList()
            return
        }
        scope.launch {
            val res = NativeCore.runCommand(workspace.absolutePath, clean, vault.exportEnvJson())
            termLog = termLog + "$ $clean" + res.output
            refreshFiles()
        }
    }

    Scaffold(
        containerColor = CanvasBg,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CanvasBg)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("GemAi Studio", style = MaterialTheme.typography.titleLarge)
                if (tab == Tab.CHAT) {
                    TextButton(onClick = { model = if (model == "gemini-3.5-flash-lite") "gemini-helium" else "gemini-3.5-flash-lite" }) {
                        Text(if (model == "gemini-3.5-flash-lite") "Rápido" else "Equilibrado", color = AccentEmerald)
                    }
                }
            }
        },
        bottomBar = {
            NavigationBar(containerColor = SurfaceBg, tonalElevation = 0.dp) {
                Tab.entries.forEach { item ->
                    val icon = when (item) {
                        Tab.CHAT -> Icons.Outlined.ChatBubbleOutline
                        Tab.TERMINAL -> Icons.Outlined.Terminal
                        Tab.FILES -> Icons.Outlined.FolderOpen
                        Tab.VAULT -> Icons.Outlined.Lock
                    }
                    NavigationBarItem(
                        selected = tab == item,
                        onClick = { tab = item },
                        icon = { Icon(icon, contentDescription = item.label) },
                        label = { Text(item.label, fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AccentEmerald,
                            selectedTextColor = AccentEmerald,
                            unselectedIconColor = TextSecondary,
                            unselectedTextColor = TextSecondary,
                            indicatorColor = ElevatedBg
                        )
                    )
                }
            }
        }
    ) { pad ->
        Box(modifier = Modifier.fillMaxSize().padding(pad).imePadding()) {
            when (tab) {
                Tab.CHAT -> Column(Modifier.fillMaxSize()) {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (messages.isEmpty()) {
                            item {
                                Text("Chat nativo em Rust + Kotlin", style = MaterialTheme.typography.titleMedium)
                                Spacer(Modifier.height(4.dp))
                                Text("Use a aba Arquivos para importar código local e enviar direto para a IA.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        items(messages) { m ->
                            val user = m.role == "user"
                            Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
                                Surface(
                                    color = if (user) ElevatedBg else SurfaceBg,
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, HairlineBorder)
                                ) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(m.text, style = MaterialTheme.typography.bodyMedium)
                                        if (!user) {
                                            TextButton(onClick = { copyText(ctx, m.text) }) {
                                                Text("Copiar", color = AccentEmerald, fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (sending) item { Text("Processando...", style = MaterialTheme.typography.bodySmall) }
                    }
                    Row(Modifier.fillMaxWidth().background(SurfaceBg).padding(12.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = chatDraft, onValueChange = { chatDraft = it }, modifier = Modifier.weight(1f), placeholder = { Text("Pergunte algo...") }, maxLines = 4)
                        FilledIconButton(onClick = { sendChat(chatDraft) }, enabled = chatDraft.isNotBlank() && !sending) {
                            Icon(Icons.Outlined.ArrowUpward, contentDescription = "Enviar")
                        }
                    }
                }

                Tab.TERMINAL -> Column(Modifier.fillMaxSize()) {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth().background(CanvasBg),
                        contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(termLog) { line ->
                            Text(
                                line,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                color = if (line.startsWith("$ ")) AccentEmerald else TextPrimary
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth().background(SurfaceBg).padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = termDraft,
                            onValueChange = { termDraft = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = { Text("tar -tzf app.tar.gz | ls | zip ...") }
                        )
                        Button(onClick = { runTerm(termDraft) }) { Text("OK") }
                    }
                }

                Tab.FILES -> Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Workspace local", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = { importLauncher.launch(arrayOf("*/*")) }) { Text("Importar") }
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(files) { f ->
                            Surface(color = SurfaceBg, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, HairlineBorder), modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column(Modifier.weight(1f)) {
                                        Text(f.name, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                        Text("${f.length()} bytes", style = MaterialTheme.typography.bodySmall)
                                    }
                                    Row {
                                        if (f.isFile && f.length() < 64_000) {
                                            TextButton(onClick = {
                                                val content = runCatching { f.readText() }.getOrDefault("")
                                                chatDraft = "Analise o arquivo ${f.name}:\n```\n${content.take(8000)}\n```"
                                                tab = Tab.CHAT
                                            }) { Text("IA", color = AccentCyan, fontSize = 12.sp) }
                                        }
                                        IconButton(onClick = { f.deleteRecursively(); refreshFiles() }) {
                                            Icon(Icons.Outlined.Delete, contentDescription = "Excluir", tint = TextSecondary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Tab.VAULT -> {
                    var keyName by remember { mutableStateOf("") }
                    var keyValue by remember { mutableStateOf("") }
                    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        item {
                            Text("Cofre criptografado", style = MaterialTheme.typography.titleMedium)
                            Text("AES-256-GCM no Android Keystore (Android 7–17). Zero rastreadores.", style = MaterialTheme.typography.bodySmall)
                        }
                        item {
                            Surface(color = SurfaceBg, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, HairlineBorder), modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Conta Google (OAuth)", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                    Text(
                                        googleAccount?.let { "${it.displayName} (${it.email})" } ?: "Não conectado",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Button(onClick = {
                                        scope.launch {
                                            GoogleAuthHelper.signIn(ctx)
                                                .onSuccess { googleAccount = it }
                                                .onFailure { Toast.makeText(ctx, it.message ?: "Erro OAuth", Toast.LENGTH_LONG).show() }
                                        }
                                    }) { Text("Entrar com Google") }
                                }
                            }
                        }
                        item {
                            Surface(color = SurfaceBg, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, HairlineBorder), modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Secrets e variáveis", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                    OutlinedTextField(value = keyName, onValueChange = { keyName = it }, singleLine = true, placeholder = { Text("Ex.: GEMINI_API_KEY") }, modifier = Modifier.fillMaxWidth())
                                    OutlinedTextField(value = keyValue, onValueChange = { keyValue = it }, singleLine = true, placeholder = { Text("Valor secreto") }, modifier = Modifier.fillMaxWidth())
                                    Button(onClick = {
                                        if (keyName.isNotBlank()) {
                                            vault.put(keyName, keyValue)
                                            keyName = ""
                                            keyValue = ""
                                            vaultKeys = vault.listKeys()
                                        }
                                    }) { Text("Salvar no Cofre") }
                                }
                            }
                        }
                        items(vaultKeys) { k ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(k, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                                TextButton(onClick = { vault.remove(k); vaultKeys = vault.listKeys() }) {
                                    Text("Remover", color = DangerRed, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
