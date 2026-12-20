package com.gemai.studio

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.documentfile.provider.DocumentFile
import com.gemai.studio.ui.AccentCyan
import com.gemai.studio.ui.AccentEmerald
import com.gemai.studio.ui.CanvasBg
import com.gemai.studio.ui.DangerRed
import com.gemai.studio.ui.ElevatedBg
import com.gemai.studio.ui.EmbeddedTermuxPty
import com.gemai.studio.ui.GemAiTheme
import com.gemai.studio.ui.HairlineBorder
import com.gemai.studio.ui.MarkdownMessageView
import com.gemai.studio.ui.SoraEditorScreen
import com.gemai.studio.ui.SurfaceBg
import com.gemai.studio.ui.TextPrimary
import com.gemai.studio.ui.TextSecondary
import kotlinx.coroutines.launch
import net.openid.appauth.AuthorizationService
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private enum class Tab(val label: String, val icon: ImageVector) {
    CHAT("Chat", Icons.Default.AutoAwesome),
    EDITOR("Editor", Icons.Default.Code),
    TERM("Term", Icons.Default.Terminal),
    FILES("Arq", Icons.Default.Folder),
    PREVIEW("Prev", Icons.Default.Visibility),
    VAULT("Cofre", Icons.Default.Key)
}

private enum class TermMode { PTY, RUST }

private data class ChatEntry(
    val role: String,
    val text: String,
    val actions: List<String> = emptyList(),
    val previewHtml: String? = null
)

private data class TermEntry(val command: String, val output: String, val ok: Boolean)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val workspace = File(filesDir, "workspace").apply {
            mkdirs()
            val readme = File(this, "README.md")
            if (!readme.exists()) {
                readme.writeText(
                    "# GemAi Studio v0.0.1-beta\n\n" +
                        "Workspace local cifrado e isolado.\n" +
                        "- Editor: **Sora Editor**\n" +
                        "- Terminal: **Termux PTY** + **Rust Core**\n" +
                        "- Markdown: **Markwon GFM**\n" +
                        "- OAuth: **AppAuth PKCE**\n"
                )
            }
        }
        setContent {
            GemAiTheme {
                GemAiRoot(workspace)
            }
        }
    }
}

private fun copyText(ctx: Context, text: String) {
    val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cb.setPrimaryClip(ClipData.newPlainText("GemAi", text))
    Toast.makeText(ctx, "Copiado.", Toast.LENGTH_SHORT).show()
}

private fun sanitizeName(raw: String): String {
    val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
    val cleaned = base.replace(Regex("""[^a-zA-Z0-9._-]"""), "_").trimStart('.')
    return cleaned.take(96).ifBlank { "arquivo.txt" }
}

private fun queryDisplayName(ctx: Context, uri: Uri): String {
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) return c.getString(0) ?: "arquivo.txt"
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "arquivo.txt"
}

private fun copyDocTree(ctx: Context, doc: DocumentFile, dest: File, counter: IntArray): Int {
    if (counter[0] >= 300) return counter[0]
    if (doc.isDirectory) {
        dest.mkdirs()
        doc.listFiles().forEach { child ->
            if (counter[0] >= 300) return counter[0]
            val name = sanitizeName(child.name ?: "item")
            copyDocTree(ctx, child, File(dest, name), counter)
        }
    } else if (doc.isFile) {
        runCatching {
            dest.parentFile?.mkdirs()
            ctx.contentResolver.openInputStream(doc.uri)?.use { input ->
                dest.outputStream().use { out ->
                    input.copyTo(out)
                }
            }
            counter[0] += 1
        }
    }
    return counter[0]
}

private fun extForLang(lang: String): String = when (lang.lowercase()) {
    "html", "htm" -> "html"
    "css" -> "css"
    "js", "javascript" -> "js"
    "ts", "typescript" -> "ts"
    "tsx" -> "tsx"
    "kt", "kotlin" -> "kt"
    "rs", "rust" -> "rs"
    "py", "python" -> "py"
    "sh", "bash" -> "sh"
    "json" -> "json"
    "md", "markdown" -> "md"
    "xml" -> "xml"
    "svg" -> "svg"
    "c" -> "c"
    "cpp" -> "cpp"
    "java" -> "java"
    else -> "txt"
}

private fun writeWorkspaceFile(workspace: File, relPath: String, content: String): File {
    val safeRel = relPath
        .replace('\\', '/')
        .split('/')
        .filter { it.isNotBlank() && it != "." && it != ".." }
        .joinToString("/")
        .ifBlank { "sem_titulo.txt" }
    val target = File(workspace, safeRel)
    val rootCanon = workspace.canonicalFile
    val targetCanon = target.canonicalFile
    if (targetCanon.path != rootCanon.path && !targetCanon.path.startsWith(rootCanon.path + File.separator)) {
        throw SecurityException("Caminho fora do workspace bloqueado.")
    }
    targetCanon.parentFile?.mkdirs()
    targetCanon.writeText(content, Charsets.UTF_8)
    return targetCanon
}

private fun buildEnvMap(vault: SecurityVault): Map<String, String> {
    return runCatching {
        val obj = JSONObject(vault.exportEnvJson())
        val map = mutableMapOf<String, String>()
        obj.keys().forEach { k ->
            if (!k.contains("TOKEN") && !k.contains("KEY") && !k.contains("SECRET")) {
                map[k] = obj.optString(k, "")
            }
        }
        map
    }.getOrDefault(emptyMap())
}

@Composable
private fun GemAiRoot(workspace: File) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val vault = remember { SecurityVault(ctx) }
    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0

    var activeTab by remember { mutableStateOf(Tab.CHAT) }
    var activeModel by remember { mutableStateOf("gemini-3.5-flash-lite") }
    var account by remember { mutableStateOf(GoogleAuthHelper.loadSavedAccount(ctx)) }
    var avatarBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var avatarMenuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(account?.photoUrl) {
        avatarBitmap = GoogleAuthHelper.loadAvatarBitmap(account?.photoUrl)
    }

    // Chat state
    val messages = remember {
        mutableStateListOf(
            ChatEntry(
                "model",
                "GemAi Studio **v0.0.1-beta** pronto.\n\n" +
                    "- **Editor:** Sora Editor nativo com diff em Rust\n" +
                    "- **Terminal:** Termux PTY embutido + modo Rust (`tar`, `zip`, `unzip`, `*`)\n" +
                    "- **Markdown:** Markwon GFM com Preview HTML\n" +
                    "- **OAuth:** AppAuth PKCE + Cofre AES-256-GCM"
            )
        )
    }
    var chatInput by remember { mutableStateOf("") }
    var chatBusy by remember { mutableStateOf(false) }
    val chatListState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) chatListState.animateScrollToItem(messages.lastIndex)
    }

    // Editor state (Sora Editor)
    var editorPath by remember { mutableStateOf("README.md") }
    var editorDiskContent by remember {
        mutableStateOf(
            runCatching { File(workspace, "README.md").readText(Charsets.UTF_8) }.getOrDefault("")
        )
    }
    var editorSeedVersion by remember { mutableIntStateOf(0) }

    // Terminal state
    var termMode by remember { mutableStateOf(TermMode.PTY) }
    var termCwd by remember { mutableStateOf("") }
    var termInput by remember { mutableStateOf("") }
    var termBusy by remember { mutableStateOf(false) }
    val termLogs = remember {
        mutableStateListOf(
            TermEntry("", "Motor Rust pronto (tar, zip, unzip, gzip, grep, *, cd, &&, >). Digite 'help'.", true)
        )
    }
    val termHistory = remember { mutableStateListOf<String>() }
    var termHistIdx by remember { mutableIntStateOf(-1) }
    val termListState = rememberLazyListState()

    LaunchedEffect(termLogs.size) {
        if (termLogs.isNotEmpty()) termListState.animateScrollToItem(termLogs.lastIndex)
    }

    // Files state
    var currentDirRel by remember { mutableStateOf("") }
    var filesList by remember { mutableStateOf<List<File>>(emptyList()) }

    fun refreshFiles() {
        val dir = if (currentDirRel.isBlank()) workspace else File(workspace, currentDirRel)
        filesList = dir.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })) ?: emptyList()
    }

    LaunchedEffect(currentDirRel) { refreshFiles() }

    // Preview state
    var previewHtml by remember {
        mutableStateOf(
            "<!doctype html><html><body style='margin:0;background:#0a0c10;color:#f1f5f9;font-family:sans-serif;display:flex;align-items:center;justify-content:center;min-height:100vh'>" +
                "<div style='text-align:center;padding:24px'><h2 style='color:#10b981;margin:0 0 8px'>Preview Sandbox</h2>" +
                "<p style='color:#94a3b8;font-size:14px'>Clique em <b>Preview</b> em qualquer bloco HTML no Chat, Editor ou Arquivos.</p></div></body></html>"
        )
    }
    var previewTitle by remember { mutableStateOf("sandbox.html") }
    var showPreviewCode by remember { mutableStateOf(false) }
    var previewReloadKey by remember { mutableIntStateOf(0) }

    // Vault state
    var vaultKeys by remember { mutableStateOf(vault.listKeys()) }
    var vaultKeyInput by remember { mutableStateOf("GEMINI_API_KEY") }
    var vaultValInput by remember { mutableStateOf("") }
    var oauthStatus by remember { mutableStateOf("") }
    var pendingAuthService by remember { mutableStateOf<AuthorizationService?>(null) }

    val oauthLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        pendingAuthService?.dispose()
        pendingAuthService = null
        OAuthManager.handleAuthResult(ctx, res.data, vault) { outcome ->
            vaultKeys = vault.listKeys()
            oauthStatus = outcome.getOrElse { it.message ?: "Falha no OAuth PKCE." }
            Toast.makeText(ctx, oauthStatus, Toast.LENGTH_LONG).show()
        }
    }

    // SAF File + Directory pickers
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        var count = 0
        val targetDir = if (currentDirRel.isBlank()) workspace else File(workspace, currentDirRel)
        targetDir.mkdirs()
        uris.forEach { uri ->
            runCatching {
                val name = sanitizeName(queryDisplayName(ctx, uri))
                ctx.contentResolver.openInputStream(uri)?.use { input ->
                    File(targetDir, name).outputStream().use { out -> input.copyTo(out) }
                }
                count++
            }
        }
        refreshFiles()
        if (count > 0) Toast.makeText(ctx, "$count arquivo(s) importado(s).", Toast.LENGTH_SHORT).show()
    }

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri != null) {
            val doc = DocumentFile.fromTreeUri(ctx, treeUri)
            if (doc != null) {
                val folderName = sanitizeName(doc.name ?: "pasta")
                val targetDir = if (currentDirRel.isBlank()) File(workspace, folderName) else File(workspace, "$currentDirRel/$folderName")
                val copied = copyDocTree(ctx, doc, targetDir, intArrayOf(0))
                refreshFiles()
                Toast.makeText(ctx, "$copied arquivo(s) copiado(s) para $folderName/", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun openInEditor(relPath: String, content: String) {
        editorPath = relPath
        editorDiskContent = content
        editorSeedVersion += 1
        activeTab = Tab.EDITOR
    }

    fun openPreview(title: String, html: String) {
        previewTitle = title
        previewHtml = html
        showPreviewCode = false
        previewReloadKey += 1
        activeTab = Tab.PREVIEW
    }

    fun saveCodeSnippet(lang: String, content: String) {
        val ext = extForLang(lang)
        val fileName = if (ext == "html") "index.html" else "snippet_${System.currentTimeMillis() % 10000}.$ext"
        runCatching {
            writeWorkspaceFile(workspace, fileName, content)
            refreshFiles()
            Toast.makeText(ctx, "Salvo em $fileName", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(ctx, it.message ?: "Erro ao salvar.", Toast.LENGTH_SHORT).show()
        }
    }

    fun sendChat(prompt: String) {
        val clean = prompt.trim()
        if (clean.isEmpty() || chatBusy) return
        val apiKey = vault.effectiveGeminiKey()
        if (apiKey.isEmpty()) {
            Toast.makeText(ctx, "Configure GEMINI_API_KEY na aba Cofre.", Toast.LENGTH_LONG).show()
            activeTab = Tab.VAULT
            return
        }
        messages += ChatEntry("user", clean)
        chatInput = ""
        chatBusy = true
        scope.launch {
            val hist = JSONArray()
            messages.takeLast(14).forEach { m ->
                hist.put(JSONObject().put("role", m.role).put("text", m.text))
            }
            val sys = "Voce e o assistente de codigo nativo do GemAi Studio v0.0.1-beta. " +
                "Responda em portugues do Brasil com Markdown limpo. " +
                "Voce possui ferramentas reais para listar, ler, gravar arquivos e rodar comandos no workspace local."
            val res = NativeCore.chatWithTools(
                apiKey = apiKey,
                model = activeModel,
                systemInstruction = sys,
                historyJson = hist.toString(),
                workspaceDir = workspace.absolutePath,
                envJson = vault.exportEnvJson()
            )
            messages += ChatEntry(
                role = "model",
                text = res.output,
                actions = res.toolActions,
                previewHtml = res.previewHtml
            )
            if (res.toolActions.isNotEmpty()) refreshFiles()
            chatBusy = false
        }
    }

    fun runRustTerm(raw: String) {
        val cmd = raw.trim()
        if (cmd.isEmpty() || termBusy) return
        if (cmd == "clear") {
            termLogs.clear()
            termInput = ""
            return
        }
        termHistory.add(0, cmd)
        termHistIdx = -1
        termInput = ""
        termBusy = true
        scope.launch {
            val res = NativeCore.runCommand(workspace.absolutePath, termCwd, cmd, vault.exportEnvJson())
            termCwd = res.cwd
            termLogs += TermEntry(cmd, res.output.ifBlank { "(ok)" }, res.ok)
            refreshFiles()
            termBusy = false
        }
    }

    Scaffold(
        containerColor = CanvasBg,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SurfaceBg)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("GemAi Studio", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(6.dp))
                Text(
                    "v0.0.1-beta",
                    color = TextSecondary,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                Spacer(Modifier.weight(1f))
                // Circular Google avatar menu
                Box {
                    val bmp = avatarBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Conta Google",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .border(1.5.dp, AccentEmerald, CircleShape)
                                .clickable { avatarMenuOpen = true }
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(ElevatedBg)
                                .border(1.dp, HairlineBorder, CircleShape)
                                .clickable { avatarMenuOpen = true },
                            contentAlignment = Alignment.Center
                        ) {
                            val initial = account?.displayName?.firstOrNull()?.uppercaseChar()?.toString()
                            if (initial != null) {
                                Text(initial, color = AccentEmerald, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            } else {
                                Icon(Icons.Default.AccountCircle, "Conta", tint = TextSecondary, modifier = Modifier.size(22.dp))
                            }
                        }
                    }
                    DropdownMenu(
                        expanded = avatarMenuOpen,
                        onDismissRequest = { avatarMenuOpen = false },
                        modifier = Modifier.background(ElevatedBg)
                    ) {
                        account?.let { acc ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(acc.displayName, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        Text(acc.email, color = TextSecondary, fontSize = 11.sp)
                                    }
                                },
                                onClick = { avatarMenuOpen = false }
                            )
                            HorizontalDivider(color = HairlineBorder)
                        }
                        DropdownMenuItem(
                            text = { Text("Gerenciar Cofre & OAuth", color = TextPrimary, fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Default.Key, null, tint = AccentEmerald) },
                            onClick = {
                                avatarMenuOpen = false
                                activeTab = Tab.VAULT
                            }
                        )
                        if (account != null) {
                            DropdownMenuItem(
                                text = { Text("Sair da conta", color = DangerRed, fontSize = 13.sp) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.Logout, null, tint = DangerRed) },
                                onClick = {
                                    avatarMenuOpen = false
                                    scope.launch {
                                        GoogleAuthHelper.signOut(ctx)
                                        account = null
                                        avatarBitmap = null
                                        Toast.makeText(ctx, "Desconectado.", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                        }
                    }
                }
            }
        },
        bottomBar = {
            if (!imeVisible) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceBg)
                        .border(width = 1.dp, color = HairlineBorder)
                        .height(54.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Tab.entries.forEach { tab ->
                        val selected = activeTab == tab
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .clickable { activeTab = tab },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                tab.icon,
                                contentDescription = tab.label,
                                tint = if (selected) AccentEmerald else TextSecondary,
                                modifier = Modifier.size(19.dp)
                            )
                            Text(
                                tab.label,
                                color = if (selected) AccentEmerald else TextSecondary,
                                fontSize = 10.sp,
                                maxLines = 1,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
        }
    ) { pad ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .consumeWindowInsets(pad)
                .imePadding()
        ) {
            when (activeTab) {
                // --- CHAT (Interactions API + Markwon GFM) ---
                Tab.CHAT -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(CanvasBg)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf("gemini-3.5-flash-lite" to "Rapido", "gemini-helium" to "Equilibrado").forEach { (id, label) ->
                                val active = activeModel == id
                                TextButton(
                                    onClick = { activeModel = id },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (active) ElevatedBg else CanvasBg)
                                        .border(1.dp, if (active) AccentEmerald else HairlineBorder, RoundedCornerShape(8.dp))
                                ) {
                                    Text(label, color = if (active) AccentEmerald else TextSecondary, fontSize = 11.sp)
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            Text(
                                if (vault.effectiveGeminiKey().isNotEmpty()) "Key OK" else "Sem Key",
                                color = if (vault.effectiveGeminiKey().isNotEmpty()) AccentEmerald else DangerRed,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        LazyColumn(
                            state = chatListState,
                            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            items(messages) { msg ->
                                val isUser = msg.role == "user"
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isUser) ElevatedBg else SurfaceBg)
                                        .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp))
                                        .padding(10.dp)
                                ) {
                                    Text(
                                        if (isUser) "Voce" else "Gemini",
                                        color = if (isUser) AccentCyan else AccentEmerald,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    if (isUser) {
                                        Text(msg.text, color = TextPrimary, fontSize = 14.sp)
                                    } else {
                                        MarkdownMessageView(
                                            markdown = msg.text,
                                            onCopyCode = { copyText(ctx, it) },
                                            onSaveCode = { lang, code -> saveCodeSnippet(lang, code) },
                                            onPreviewHtml = { openPreview("preview.html", it) },
                                            onOpenInEditor = { lang, code ->
                                                openInEditor("rascunho.${extForLang(lang)}", code)
                                            }
                                        )
                                    }
                                    if (msg.actions.isNotEmpty()) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            "Ferramentas: " + msg.actions.joinToString(" | "),
                                            color = TextSecondary,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                    msg.previewHtml?.let { html ->
                                        TextButton(onClick = { openPreview("index.html", html) }) {
                                            Icon(Icons.Default.Visibility, null, tint = AccentEmerald, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Abrir Preview", color = AccentEmerald, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                            if (chatBusy) {
                                item {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(8.dp)) {
                                        CircularProgressIndicator(color = AccentEmerald, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Processando no nucleo Rust...", color = TextSecondary, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(SurfaceBg)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = chatInput,
                                onValueChange = { chatInput = it },
                                modifier = Modifier.weight(1f),
                                placeholder = { Text("Pergunte ou peca para editar arquivos...", fontSize = 13.sp) },
                                maxLines = 3,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = { sendChat(chatInput) })
                            )
                            Spacer(Modifier.width(6.dp))
                            IconButton(
                                onClick = { sendChat(chatInput) },
                                enabled = !chatBusy && chatInput.isNotBlank(),
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(AccentEmerald)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, "Enviar", tint = Color(0xFF052E1E))
                            }
                        }
                    }
                }

                // --- EDITOR (Rosemoe/sora-editor 0.24.7) ---
                Tab.EDITOR -> {
                    SoraEditorScreen(
                        filePath = editorPath,
                        diskContent = editorDiskContent,
                        editorSeedVersion = editorSeedVersion,
                        onPathChange = { editorPath = it },
                        onSave = { path, content ->
                            runCatching {
                                writeWorkspaceFile(workspace, path, content)
                                editorDiskContent = content
                                refreshFiles()
                                Toast.makeText(ctx, "Salvo: $path", Toast.LENGTH_SHORT).show()
                            }.onFailure {
                                Toast.makeText(ctx, it.message ?: "Erro ao salvar.", Toast.LENGTH_LONG).show()
                            }
                        },
                        onSendToAi = { path, content, tokens ->
                            chatInput = "Analise `$path` (~$tokens tokens):\n```\n${content.take(12000)}\n```"
                            activeTab = Tab.CHAT
                            Toast.makeText(ctx, "Contexto anexado (~$tokens tokens).", Toast.LENGTH_SHORT).show()
                        },
                        onPreviewHtml = { html -> openPreview(editorPath, html) }
                    )
                }

                // --- TERMINAL (Embedded Termux PTY v0.118.3 + Rust mode toggle) ---
                Tab.TERM -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(SurfaceBg)
                                .border(1.dp, HairlineBorder)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            TermMode.entries.forEach { mode ->
                                val active = termMode == mode
                                TextButton(
                                    onClick = { termMode = mode },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (active) AccentEmerald else ElevatedBg)
                                ) {
                                    Text(
                                        if (mode == TermMode.PTY) "Termux PTY" else "Rust Core",
                                        color = if (active) Color(0xFF052E1E) else TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            Text(
                                if (termMode == TermMode.PTY) "/system/bin/sh" else "/${termCwd}",
                                color = TextSecondary,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (termMode == TermMode.PTY) {
                            EmbeddedTermuxPty(
                                workspacePath = workspace.absolutePath,
                                envMap = remember(vaultKeys) { buildEnvMap(vault) },
                                onToast = { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show() }
                            )
                        } else {
                            LazyColumn(
                                state = termListState,
                                modifier = Modifier.weight(1f).fillMaxWidth().background(CanvasBg).padding(horizontal = 10.dp),
                                contentPadding = PaddingValues(vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(termLogs) { entry ->
                                    Column {
                                        if (entry.command.isNotEmpty()) {
                                            Text(
                                                "$ ${entry.command}",
                                                color = AccentEmerald,
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                        Text(
                                            entry.output,
                                            color = if (entry.ok) TextPrimary else DangerRed,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(SurfaceBg)
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 6.dp, vertical = 3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                listOf("↑", "↓", "*", "/", "-", "&&", ">", "ls", "cd ..", "unzip -l", "rm -rf").forEach { key ->
                                    TextButton(
                                        onClick = {
                                            when (key) {
                                                "↑" -> if (termHistory.isNotEmpty()) {
                                                    termHistIdx = (termHistIdx + 1).coerceAtMost(termHistory.lastIndex)
                                                    termInput = termHistory[termHistIdx]
                                                }
                                                "↓" -> if (termHistIdx > 0) {
                                                    termHistIdx -= 1
                                                    termInput = termHistory[termHistIdx]
                                                } else {
                                                    termHistIdx = -1
                                                    termInput = ""
                                                }
                                                else -> termInput += if (termInput.isEmpty() || termInput.endsWith(" ")) key else " $key"
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(ElevatedBg)
                                            .border(1.dp, HairlineBorder, RoundedCornerShape(6.dp))
                                    ) {
                                        Text(key, color = TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(SurfaceBg)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = termInput,
                                    onValueChange = { termInput = it },
                                    modifier = Modifier
                                        .weight(1f)
                                        .onPreviewKeyEvent { ev ->
                                            if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter) {
                                                runRustTerm(termInput)
                                                true
                                            } else {
                                                false
                                            }
                                        },
                                    singleLine = true,
                                    placeholder = { Text("tar -xzf app.tar.gz | ls *.md | zip ...", fontSize = 12.sp) },
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(onSend = { runRustTerm(termInput) })
                                )
                                Spacer(Modifier.width(6.dp))
                                Button(
                                    onClick = { runRustTerm(termInput) },
                                    enabled = !termBusy,
                                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
                                ) {
                                    Text("OK", color = Color(0xFF052E1E), fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                // --- FILES (SAF File + Folder Picker -> Sora Editor / Preview / AI) ---
                Tab.FILES -> {
                    Column(modifier = Modifier.fillMaxSize().padding(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { pickFiles.launch(arrayOf("*/*")) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.UploadFile, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Arquivo", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = { pickFolder.launch(null) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.CreateNewFolder, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Pasta", fontSize = 12.sp)
                            }
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { refreshFiles() }) {
                                Icon(Icons.Default.Refresh, "Atualizar", tint = TextSecondary)
                            }
                        }
                        if (currentDirRel.isNotEmpty()) {
                            TextButton(onClick = {
                                currentDirRel = currentDirRel.substringBeforeLast('/', "")
                            }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Voltar (/$currentDirRel)", color = AccentCyan, fontSize = 12.sp)
                            }
                        }
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(filesList) { f ->
                                val relPath = if (currentDirRel.isBlank()) f.name else "$currentDirRel/${f.name}"
                                val lower = f.name.lowercase()
                                val isHtml = lower.endsWith(".html") || lower.endsWith(".htm") || lower.endsWith(".svg")
                                val isArchive = lower.endsWith(".zip") || lower.endsWith(".tar") || lower.endsWith(".tar.gz") || lower.endsWith(".tgz")
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(SurfaceBg)
                                        .border(1.dp, HairlineBorder, RoundedCornerShape(8.dp))
                                        .clickable {
                                            if (f.isDirectory) {
                                                currentDirRel = relPath
                                            } else if (!isArchive && f.length() < 512 * 1024) {
                                                openInEditor(relPath, runCatching { f.readText(Charsets.UTF_8) }.getOrDefault(""))
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        if (f.isDirectory) Icons.Default.Folder else Icons.Default.Description,
                                        null,
                                        tint = if (f.isDirectory) AccentCyan else TextSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(f.name, color = TextPrimary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (!f.isDirectory) {
                                            Text("${f.length()} B", color = TextSecondary, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                        }
                                    }
                                    if (!f.isDirectory && isHtml) {
                                        TextButton(onClick = {
                                            openPreview(f.name, runCatching { f.readText(Charsets.UTF_8) }.getOrDefault(""))
                                        }) { Text("Prev", color = AccentEmerald, fontSize = 11.sp) }
                                    }
                                    if (!f.isDirectory && isArchive) {
                                        TextButton(onClick = {
                                            val cmd = if (lower.endsWith(".zip")) "unzip $relPath" else "tar -xzf $relPath"
                                            termMode = TermMode.RUST
                                            activeTab = Tab.TERM
                                            runRustTerm(cmd)
                                        }) { Text("Extrair", color = AccentCyan, fontSize = 11.sp) }
                                    }
                                    if (!f.isDirectory && !isArchive) {
                                        TextButton(onClick = {
                                            val content = runCatching { f.readText(Charsets.UTF_8) }.getOrDefault("")
                                            scope.launch {
                                                val tokens = NativeCore.countTokens(content)
                                                chatInput = "Leia `$relPath` (~$tokens tokens) e ajude com este codigo."
                                                activeTab = Tab.CHAT
                                            }
                                        }) { Text("IA", color = AccentCyan, fontSize = 11.sp) }
                                    }
                                    IconButton(onClick = {
                                        f.deleteRecursively()
                                        refreshFiles()
                                    }) {
                                        Icon(Icons.Default.Delete, "Remover", tint = DangerRed, modifier = Modifier.size(17.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                // --- PREVIEW (Sandboxed WebView) ---
                Tab.PREVIEW -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(SurfaceBg)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(previewTitle, color = AccentEmerald, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = {
                                val idx = File(workspace, "index.html")
                                if (idx.exists()) {
                                    openPreview("index.html", idx.readText(Charsets.UTF_8))
                                } else {
                                    Toast.makeText(ctx, "Nenhum index.html salvo.", Toast.LENGTH_SHORT).show()
                                }
                            }) { Text("index.html", color = AccentCyan, fontSize = 11.sp) }
                            TextButton(onClick = { showPreviewCode = !showPreviewCode }) {
                                Text(if (showPreviewCode) "Visual" else "Codigo", color = TextPrimary, fontSize = 11.sp)
                            }
                            IconButton(onClick = { previewReloadKey += 1 }) {
                                Icon(Icons.Default.Refresh, "Recarregar", tint = TextSecondary)
                            }
                        }
                        if (showPreviewCode) {
                            LazyColumn(modifier = Modifier.fillMaxSize().background(CanvasBg).padding(10.dp)) {
                                item {
                                    Text(previewHtml, color = TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                                }
                            }
                        } else {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { c ->
                                    WebView(c).apply {
                                        settings.javaScriptEnabled = true
                                        settings.allowFileAccess = false
                                        settings.allowContentAccess = false
                                        settings.domStorageEnabled = false
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
                                        }
                                        loadDataWithBaseURL(null, previewHtml, "text/html", "utf-8", null)
                                    }
                                },
                                update = { wv ->
                                    val tag = previewReloadKey to previewHtml.hashCode()
                                    if (wv.tag != tag) {
                                        wv.tag = tag
                                        wv.loadDataWithBaseURL(null, previewHtml, "text/html", "utf-8", null)
                                    }
                                }
                            )
                        }
                    }
                }

                // --- VAULT (Keystore AES-256-GCM + AppAuth OAuth PKCE + Google Avatar) ---
                Tab.VAULT -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            Text("Cofre Cifrado (AES-256-GCM / Keystore)", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("Chaves locais nunca vao para backup nem telemetria.", color = TextSecondary, fontSize = 11.sp)
                        }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = vaultKeyInput,
                                    onValueChange = { vaultKeyInput = it },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    label = { Text("Nome", fontSize = 11.sp) }
                                )
                                OutlinedTextField(
                                    value = vaultValInput,
                                    onValueChange = { vaultValInput = it },
                                    modifier = Modifier.weight(1.2f),
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    label = { Text("Valor", fontSize = 11.sp) }
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Button(
                                onClick = {
                                    vault.put(vaultKeyInput, vaultValInput)
                                    vaultValInput = ""
                                    vaultKeys = vault.listKeys()
                                    Toast.makeText(ctx, "Salvo cifrado no Cofre.", Toast.LENGTH_SHORT).show()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Salvar Secret / Variavel", color = Color(0xFF052E1E), fontWeight = FontWeight.SemiBold)
                            }
                        }
                        items(vaultKeys) { k ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(SurfaceBg)
                                    .border(1.dp, HairlineBorder, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(k, color = AccentEmerald, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                IconButton(onClick = {
                                    vault.remove(k)
                                    vaultKeys = vault.listKeys()
                                }) {
                                    Icon(Icons.Default.Delete, "Remover", tint = DangerRed, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        item {
                            HorizontalDivider(color = HairlineBorder, modifier = Modifier.padding(vertical = 4.dp))
                            Text("OAuth 2.0 PKCE (AppAuth / Custom Tabs)", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OAuthProvider.entries.forEach { provider ->
                                    OutlinedButton(
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            OAuthManager.buildAuthIntent(ctx, provider, vault)
                                                .onSuccess { (service, intent) ->
                                                    pendingAuthService = service
                                                    oauthLauncher.launch(intent)
                                                }
                                                .onFailure {
                                                    oauthStatus = it.message ?: "Erro OAuth."
                                                    Toast.makeText(ctx, oauthStatus, Toast.LENGTH_LONG).show()
                                                }
                                        }
                                    ) {
                                        Text(provider.label, fontSize = 12.sp)
                                    }
                                }
                            }
                            if (oauthStatus.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text(oauthStatus, color = AccentCyan, fontSize = 11.sp)
                            }
                        }
                        item {
                            Spacer(Modifier.height(4.dp))
                            Button(
                                onClick = {
                                    scope.launch {
                                        GoogleAuthHelper.signIn(ctx)
                                            .onSuccess {
                                                account = it
                                                Toast.makeText(ctx, "Bem-vindo, ${it.displayName}", Toast.LENGTH_SHORT).show()
                                            }
                                            .onFailure {
                                                Toast.makeText(ctx, it.message ?: "Falha no login Google.", Toast.LENGTH_LONG).show()
                                            }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = ElevatedBg)
                            ) {
                                Icon(Icons.Default.AccountCircle, null, tint = AccentEmerald)
                                Spacer(Modifier.width(6.dp))
                                Text(account?.email ?: "Entrar com Google (Avatar)", color = TextPrimary, fontSize = 13.sp)
                            }
                        }
                        item {
                            HorizontalDivider(color = HairlineBorder, modifier = Modifier.padding(vertical = 4.dp))
                            Text("Open source integrado no APK", color = TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "sora-editor 0.24.7  |  termux-app v0.118.3\nappauth-android 0.11.1  |  markwon 4.6.2",
                                color = TextSecondary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
