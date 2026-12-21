package com.ferrox.studio

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewTreeObserver
import android.graphics.Rect
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.IntentSenderRequest
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.ferrox.studio.ui.AccentAmber
import com.ferrox.studio.ui.AccentCyan
import com.ferrox.studio.ui.AccentEmerald
import com.ferrox.studio.ui.AccentRust
import com.ferrox.studio.ui.AccentRustBright
import com.ferrox.studio.ui.AccentYellow
import com.ferrox.studio.ui.AppReadyPopupDialog
import com.ferrox.studio.ui.CanvasBg
import com.ferrox.studio.ui.CardBorder
import com.ferrox.studio.ui.ChatWelcomeHub
import com.ferrox.studio.ui.ConfettiExplosionOverlay
import com.ferrox.studio.ui.DangerRed
import com.ferrox.studio.ui.ElevatedBg
import com.ferrox.studio.ui.EmbeddedTermuxPty
import com.ferrox.studio.ui.FileLanguageIcon
import com.ferrox.studio.ui.FerroxTheme
import com.ferrox.studio.ui.HairlineBorder
import com.ferrox.studio.ui.LicensesTabScreen
import com.ferrox.studio.ui.MarkdownMessageView
import com.ferrox.studio.ui.SettingsOverlay
import com.ferrox.studio.ui.SoraEditorScreen
import com.ferrox.studio.ui.SurfaceBg
import com.ferrox.studio.ui.TermsGplDialog
import com.ferrox.studio.ui.TextPrimary
import com.ferrox.studio.ui.TextSecondary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private data class PendingCommandApproval(
    val command: String,
    val summary: String,
    val deferred: CompletableDeferred<String>
)

private enum class Tab(val label: String, val icon: ImageVector) {
    CHAT("Chat", Icons.Default.AutoAwesome),
    EDITOR("Editor", Icons.Default.Code),
    TERM("Term", Icons.Default.Terminal),
    FILES("Arq", Icons.Default.Folder),
    PREVIEW("Prev", Icons.Default.Visibility),
    HISTORY("Hist", Icons.Default.History),
    ABOUT("Sobre", Icons.Default.Info)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val workspace = File(filesDir, "workspace")
        val prefixDir = File(filesDir, "usr")
        setContent {
            FerroxTheme {
                FerroxRoot(internalWorkspace = workspace, prefixDir = prefixDir)
            }
        }
    }
}

private fun copyText(ctx: Context, text: String) {
    val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cb.setPrimaryClip(ClipData.newPlainText("Ferrox", text))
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

private fun isDestructiveCommand(cmd: String): Boolean {
    val lower = cmd.lowercase()
    return lower.contains("rm -rf") || lower.contains("rm -fr") || lower.contains("mkfs") ||
        lower.contains("dd if=") || lower.contains("chmod -r") || lower.contains("> /dev/") ||
        lower.contains("git reset --hard") || lower.contains("git clean -fd") || lower.contains(":(){")
}

private suspend fun buildQuickWorkspaceSnapshot(ctx: Context, root: ProjectRoot): String = withContext(Dispatchers.IO) {
    val entries = runCatching { WorkspaceRepo.listEntries(ctx, root, "") }.getOrDefault(emptyList())
    if (entries.isEmpty()) return@withContext "(workspace vazio)"
    entries.take(30).joinToString(", ") { e -> if (e.isDirectory) "${e.name}/" else "${e.name} (${e.sizeBytes}B)" }
}

private fun buildEnvMap(vault: SecurityVault, account: GoogleAccountSummary? = null): Map<String, String> {
    return runCatching {
        val obj = JSONObject(vault.exportEnvJson())
        val map = mutableMapOf<String, String>()
        obj.keys().forEach { k ->
            if (!k.contains("TOKEN") && !k.contains("KEY") && !k.contains("SECRET") && !k.contains("PASSWORD")) {
                map[k] = obj.optString(k, "")
            }
        }
        if (account != null) {
            val safeName = account.displayName.replace("\n", " ").trim().ifEmpty { account.email }
            map["GIT_AUTHOR_NAME"] = safeName
            map["GIT_AUTHOR_EMAIL"] = account.email
            map["GIT_COMMITTER_NAME"] = safeName
            map["GIT_COMMITTER_EMAIL"] = account.email
        }
        map
    }.getOrDefault(emptyMap())
}

private fun formatDateShort(ts: Long): String {
    if (ts <= 0L) return "agora"
    return SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(ts))
}

private fun extractAiSummary(markdown: String): String {
    val withoutCode = markdown.replace(Regex("```[\\s\\S]*?```"), "").trim()
    val lines = withoutCode.lines().map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.isEmpty()) return "Aplicacao Web gerada e pronta para testar no Preview."
    return lines.take(4).joinToString("\n").take(360)
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun FerroxRoot(internalWorkspace: File, prefixDir: File) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val vault = remember { SecurityVault(ctx) }
    val appPrefs = remember { ctx.getSharedPreferences("ferrox_app_prefs", Context.MODE_PRIVATE) }
    var hardwareInfo by remember {
        mutableStateOf(
            DeviceHardwareInfo(
                modelLabel = android.os.Build.MODEL ?: "Android",
                androidLabel = "Android ${android.os.Build.VERSION.RELEASE}",
                cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
                primaryAbi = android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a",
                totalRamMb = 0L,
                availRamMb = 0L,
                totalStorageGb = 0.0,
                freeStorageGb = 0.0
            )
        )
    }

    var activeTab by remember { mutableStateOf(Tab.CHAT) }
    var activeProvider by remember {
        val savedProv = appPrefs.getString("active_provider", AiProvider.GEMINI.id) ?: AiProvider.GEMINI.id
        mutableStateOf(AiProvider.fromId(savedProv))
    }
    var activeModel by remember {
        mutableStateOf(appPrefs.getString("active_model", "gemini-3.5-flash-lite") ?: "gemini-3.5-flash-lite")
    }
    var autoApproveSessionCommands by remember { mutableStateOf(false) }
    var pendingCommandApproval by remember { mutableStateOf<PendingCommandApproval?>(null) }
    var customInstruction by remember {
        mutableStateOf(appPrefs.getString("custom_instruction", "") ?: "")
    }
    var skillMode by remember {
        val saved = appPrefs.getString("skill_mode", SkillMode.ANDROID.name) ?: SkillMode.ANDROID.name
        mutableStateOf(runCatching { SkillMode.valueOf(saved) }.getOrDefault(SkillMode.ANDROID))
    }
    var showSettingsOverlay by remember { mutableStateOf(false) }
    var modelMenuOpen by remember { mutableStateOf(false) }
    var cascadeList by remember {
        mutableStateOf(OrchestratorCodec.decodeCascade(appPrefs.getString("cascade_queue", "") ?: ""))
    }
    var mcpServers by remember {
        mutableStateOf(OrchestratorCodec.decodeMcpServers(appPrefs.getString("mcp_servers", "") ?: ""))
    }
    var mcpStatus by remember { mutableStateOf("") }
    var mcpBusy by remember { mutableStateOf(false) }

    // Active project root (Internal OR Shared SAF directory without copying!)
    var projectRoot by remember { mutableStateOf<ProjectRoot>(ProjectRoot.Internal(internalWorkspace)) }

    // Terms & GPLv3 acceptance
    var termsAccepted by remember { mutableStateOf(appPrefs.getBoolean("accepted_gpl_v002", false)) }
    var showTermsDialog by remember { mutableStateOf(!appPrefs.getBoolean("accepted_gpl_v002", false)) }

    // Google Account (GMS Credential Manager — gratuito)
    var account by remember { mutableStateOf(GoogleAuthHelper.loadSavedAccount(ctx)) }
    var avatarBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var accountMenuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(account?.photoUrl) {
        avatarBitmap = GoogleAuthHelper.loadAvatarBitmap(account?.photoUrl)
    }

    // Account-scoped History + active Chat session
    var currentSessionId by remember { mutableStateOf(UUID.randomUUID().toString()) }
    var savedSessions by remember(account?.email) { mutableStateOf<List<ChatSessionRecord>>(emptyList()) }
    var historyQuery by remember { mutableStateOf("") }

    val messages = remember { mutableStateListOf<ChatEntry>() }
    var chatInput by remember { mutableStateOf("") }
    var chatBusy by remember { mutableStateOf(false) }
    var liveStatus by remember { mutableStateOf("") }
    val liveTrace = remember { mutableStateListOf<String>() }
    var liveTraceExpanded by remember { mutableStateOf(false) }
    var expandedTraceMsgIndices by remember { mutableStateOf<Set<Int>>(emptySet()) }
    val chatListState = rememberLazyListState()

    LaunchedEffect(account?.email) {
        val list = withContext(Dispatchers.IO) { HistoryStore.loadSessions(ctx, account?.email) }
        savedSessions = list
        messages.clear()
        if (list.isNotEmpty()) {
            val latest = list.first()
            currentSessionId = latest.id
            messages.addAll(latest.messages)
        } else {
            currentSessionId = UUID.randomUUID().toString()
        }
    }

    LaunchedEffect(messages.size, chatBusy) {
        if (messages.isNotEmpty()) chatListState.animateScrollToItem(messages.lastIndex)
    }

    fun startNewSession() {
        autoApproveSessionCommands = false
        currentSessionId = UUID.randomUUID().toString()
        messages.clear()
        expandedTraceMsgIndices = emptySet()
        activeTab = Tab.CHAT
    }

    fun persistCurrentSession() {
        if (messages.any { it.role == "user" }) {
            savedSessions = HistoryStore.upsertSession(
                ctx = ctx,
                accountEmail = account?.email,
                sessionId = currentSessionId,
                model = activeModel,
                messages = messages.toList()
            )
        }
    }

    // Editor state (starts empty like VSCode!)
    var editorPath by remember { mutableStateOf<String?>(null) }
    var editorSidebarOpen by remember { mutableStateOf(false) }
    var lastBackPressMs by remember { mutableLongStateOf(0L) }
    var editorDiskContent by remember { mutableStateOf("") }
    var editorSeedVersion by remember { mutableIntStateOf(0) }
    var editorSidebarDirRel by remember { mutableStateOf("") }
    var editorSidebarEntries by remember { mutableStateOf<List<WorkspaceEntry>>(emptyList()) }

    fun refreshEditorSidebar() {
        scope.launch {
            editorSidebarEntries = WorkspaceRepo.listEntries(ctx, projectRoot, editorSidebarDirRel)
        }
    }

    // Files & search state
    var currentDirRel by remember { mutableStateOf("") }
    var filesList by remember { mutableStateOf<List<WorkspaceEntry>>(emptyList()) }
    var fileSearchQuery by remember { mutableStateOf("") }
    var searchHits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var showNewItemDialog by remember { mutableStateOf<Boolean?>(null) } // true=folder, false=file
    var newItemName by remember { mutableStateOf("") }

    fun refreshFiles() {
        scope.launch {
            filesList = WorkspaceRepo.listEntries(ctx, projectRoot, currentDirRel)
            editorSidebarEntries = WorkspaceRepo.listEntries(ctx, projectRoot, editorSidebarDirRel)
        }
    }

    LaunchedEffect(projectRoot, currentDirRel) {
        filesList = WorkspaceRepo.listEntries(ctx, projectRoot, currentDirRel)
    }
    LaunchedEffect(projectRoot, editorSidebarDirRel) {
        editorSidebarEntries = WorkspaceRepo.listEntries(ctx, projectRoot, editorSidebarDirRel)
    }

    // Preview + One-Shot Party Confetti & Summary Popup state
    var previewHtml by remember {
        mutableStateOf(
            "<!doctype html><html><body style='margin:0;background:#07090d;color:#f1f5f9;font-family:sans-serif;display:flex;align-items:center;justify-content:center;min-height:100vh'>" +
                "<div style='text-align:center;padding:24px'><h2 style='color:#10b981;margin:0 0 8px'>Preview Sandbox</h2>" +
                "<p style='color:#94a3b8;font-size:14px'>Peca um site no Chat ou abra qualquer arquivo HTML em Preview.</p></div></body></html>"
        )
    }
    var previewTitle by remember { mutableStateOf("sandbox.html") }
    var showPreviewCode by remember { mutableStateOf(false) }
    var previewReloadKey by remember { mutableIntStateOf(0) }
    var previewUpdateCounter by remember { mutableIntStateOf(0) }
    var pendingCelebrationKey by remember { mutableStateOf<Int?>(null) }
    var pendingCelebrationSummary by remember { mutableStateOf("") }
    var activeConfettiKey by remember { mutableIntStateOf(0) }
    var readyDialogSummary by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(activeTab, chatBusy, pendingCelebrationKey) {
        if (activeTab == Tab.PREVIEW && !chatBusy && pendingCelebrationKey != null) {
            val key = pendingCelebrationKey!!
            pendingCelebrationKey = null // consumed once!
            activeConfettiKey = key
            readyDialogSummary = pendingCelebrationSummary
        }
    }

    // Vault & OAuth & $PREFIX pkg state
    var vaultKeys by remember { mutableStateOf<List<String>>(emptyList()) }
    var deviceCode by remember { mutableStateOf<GitHubDeviceCode?>(null) }
    var deviceFlowBusy by remember { mutableStateOf(false) }
    var driveStatus by remember { mutableStateOf("") }
    var driveBusy by remember { mutableStateOf(false) }
    var driveZipList by remember { mutableStateOf<List<DriveBackupItem>>(emptyList()) }
    var showDriveZipDialog by remember { mutableStateOf(false) }
    var pendingDriveAction by remember { mutableStateOf<(suspend (String) -> Unit)?>(null) }

    LaunchedEffect(account?.email, account?.displayName) {
        if (account != null) {
            withContext(Dispatchers.IO) { GoogleDriveHelper.syncGitIdentity(internalWorkspace, account) }
        }
    }

    val driveConsentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { res ->
        val action = pendingDriveAction
        pendingDriveAction = null
        val tokRes = GoogleDriveHelper.tokenFromConsentIntent(ctx, res.resultCode, res.data)
        tokRes.onSuccess { token ->
            if (action != null) {
                scope.launch {
                    driveBusy = true
                    try { action(token) } finally { driveBusy = false }
                }
            }
        }.onFailure { err ->
            driveBusy = false
            driveStatus = err.message ?: "Autorizacao cancelada."
            Toast.makeText(ctx, driveStatus, Toast.LENGTH_LONG).show()
        }
    }

    fun runWithDriveToken(block: suspend (String) -> Unit) {
        if (account == null) {
            Toast.makeText(ctx, "Entre com sua conta Google primeiro.", Toast.LENGTH_SHORT).show()
            return
        }
        if (driveBusy) return
        driveBusy = true
        scope.launch {
            when (val auth = GoogleDriveHelper.authorizeDrive(ctx)) {
                is DriveAuthOutcome.Token -> {
                    try { block(auth.accessToken) } finally { driveBusy = false }
                }
                is DriveAuthOutcome.NeedsConsent -> {
                    pendingDriveAction = block
                    driveBusy = false
                    driveConsentLauncher.launch(IntentSenderRequest.Builder(auth.intentSender).build())
                }
                is DriveAuthOutcome.Error -> {
                    driveBusy = false
                    driveStatus = auth.message
                    Toast.makeText(ctx, auth.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    var devicePollJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            internalWorkspace.mkdirs()
            prefixDir.mkdirs()
            val readme = File(internalWorkspace, "README.md")
            if (!readme.exists()) {
                readme.writeText(
                    "# Ferrox v0.1.0-beta\n\n" +
                        "IDE Android nativa criada por **Inrry Castro (inrryoff)** sob **GNU GPLv3**.\n" +
                        "- Editor: **Sora Editor** com cores de sintaxe + painel lateral\n" +
                        "- Terminal: **Termux PTY (`~ \$`)** + **`\$PREFIX` (`pkg` / `apt`)** + **`git` nativo em Rust**\n" +
                        "- Diretorio Compartilhado: **SAF nativo sem limite ou copia pesada**\n" +
                        "- Seguranca: **Keystore AES-256-GCM** + **GitHub Device Flow & Google GMS**\n"
                )
            }
            val savedRoot = WorkspaceRepo.loadSavedRoot(ctx, internalWorkspace)
            val collectedHw = DeviceSpecsHelper.collect(ctx)
            val loadedKeys = vault.listKeys()
            withContext(Dispatchers.Main) {
                projectRoot = savedRoot
                hardwareInfo = collectedHw
                vaultKeys = loadedKeys
            }
            NativeCore.ensureLoaded()
            val encodedMcp = OrchestratorCodec.encodeMcpServers(mcpServers)
            val syncRes = NativeCore.discoverMcp(prefixDir.absolutePath, encodedMcp)
            withContext(Dispatchers.Main) { if (syncRes.ok) mcpStatus = syncRes.output }
        }
    }
    var oauthStatus by remember { mutableStateOf("") }
    var pkgStatus by remember { mutableStateOf("") }
    var pkgBusy by remember { mutableStateOf(false) }

    // SAF File import (individual files into current directory)
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            var count = 0
            uris.forEach { uri ->
                runCatching {
                    val name = sanitizeName(queryDisplayName(ctx, uri))
                    val rel = if (currentDirRel.isBlank()) name else "$currentDirRel/$name"
                    val content = ctx.contentResolver.openInputStream(uri)?.use {
                        it.bufferedReader(Charsets.UTF_8).readText()
                    } ?: ""
                    WorkspaceRepo.writeText(ctx, projectRoot, rel, content)
                    count++
                }
            }
            refreshFiles()
            if (count > 0) Toast.makeText(ctx, "$count arquivo(s) importado(s).", Toast.LENGTH_SHORT).show()
        }
    }

    // Shared SAF Directory Mount (ZERO copy, ZERO 300-item limit!)
    val pickSharedFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri != null) {
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                ctx.contentResolver.takePersistableUriPermission(treeUri, flags)
            }
            val doc = DocumentFile.fromTreeUri(ctx, treeUri)
            val label = doc?.name ?: "Compartilhada"
            WorkspaceRepo.saveSharedRoot(ctx, treeUri, label)
            projectRoot = ProjectRoot.SharedSaf(treeUri, label)
            currentDirRel = ""
            editorSidebarDirRel = ""
            editorPath = null
            searchHits = emptyList()
            Toast.makeText(ctx, "Diretorio compartilhado montado: $label", Toast.LENGTH_SHORT).show()
        }
    }

    fun openInEditor(relPath: String, content: String) {
        editorPath = relPath
        editorDiskContent = content
        editorSeedVersion += 1
        activeTab = Tab.EDITOR
    }

    fun openEntryInEditor(entry: WorkspaceEntry) {
        scope.launch {
            WorkspaceRepo.readText(ctx, projectRoot, entry.relPath)
                .onSuccess { text ->
                    openInEditor(entry.relPath, text)
                }
                .onFailure {
                    Toast.makeText(ctx, it.message ?: "Erro ao abrir arquivo.", Toast.LENGTH_SHORT).show()
                }
        }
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
        scope.launch {
            WorkspaceRepo.writeText(ctx, projectRoot, fileName, content)
                .onSuccess {
                    refreshFiles()
                    Toast.makeText(ctx, "Salvo em $fileName", Toast.LENGTH_SHORT).show()
                }
                .onFailure {
                    Toast.makeText(ctx, it.message ?: "Erro ao salvar.", Toast.LENGTH_SHORT).show()
                }
        }
    }

    fun exportProjectAsZip() {
        scope.launch {
            val exportDir = File(ctx.cacheDir, "exports").apply { mkdirs() }
            val zipFile = File(exportDir, "Ferrox-Workspace.zip")
            val res = WorkspaceRepo.exportZip(ctx, projectRoot, zipFile)
            if (!res.ok) {
                Toast.makeText(ctx, res.output, Toast.LENGTH_LONG).show()
                return@launch
            }
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", zipFile)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(shareIntent, "Exportar projeto (.zip)"))
        }
    }

    fun sendChat(prompt: String) {
        val clean = prompt.trim()
        if (clean.isEmpty() || chatBusy) return

        val (validActive, rejectMsg) = AiAdmissionFilter.validateModel(activeModel)
        if (!validActive) {
            messages += ChatEntry(role = "model", text = rejectMsg ?: "Modelo invalido.", isError = true)
            persistCurrentSession()
            return
        }

        val rawCandidates = listOf(CascadeCandidate(activeProvider, activeModel)) + cascadeList
        val candidates = rawCandidates.distinct().filter { cand ->
            AiAdmissionFilter.validateModel(cand.model).first &&
                (cand.provider == AiProvider.CUSTOM || vault.effectiveApiKeyFor(cand.provider).isNotEmpty())
        }
        if (candidates.isEmpty()) {
            messages += ChatEntry(
                role = "model",
                text = "Nenhuma chave configurada para **${activeProvider.displayName}** (ou fila de fallback). Abra a engrenagem -> IA Online / IA Local.",
                isError = true
            )
            persistCurrentSession()
            return
        }

        messages += ChatEntry("user", clean)
        chatInput = ""
        chatBusy = true
        liveStatus = "Analisando projeto (${skillMode.shortTitle})..."
        liveTrace.clear()
        liveTrace.add("[init] Cascata: ${candidates.joinToString(" -> ") { it.model }}")
        liveTraceExpanded = false
        persistCurrentSession()

        scope.launch {
            val hist = JSONArray()
            messages.filterNot { it.isError }.takeLast(14).forEach { m ->
                hist.put(JSONObject().put("role", m.role).put("text", m.text))
            }
            val wsSnapshot = buildQuickWorkspaceSnapshot(ctx, projectRoot)
            val extSecretNames = vault.listExternalApiSecrets()
            val termSummary = "zsh / sh · \$PREFIX=${prefixDir.absolutePath} · pkg & git ativos"
            val sys = CodingSkills.buildSystemInstruction(
                mode = skillMode,
                hardware = hardwareInfo,
                projectRoot = projectRoot,
                customInstruction = customInstruction,
                workspaceSnapshot = wsSnapshot,
                availableApiKeys = extSecretNames,
                terminalSummary = termSummary
            )

            val bridge = WorkspaceRepo.createAiBridge(
                ctx = ctx,
                root = projectRoot,
                onProgressUpdate = { stage, detail ->
                    scope.launch(Dispatchers.Main) {
                        liveStatus = detail
                        liveTrace.add("[$stage] $detail")
                    }
                },
                onConfirmCommand = { cmd, summary ->
                    val dangerous = isDestructiveCommand(cmd)
                    if (autoApproveSessionCommands && !dangerous) {
                        JSONObject().put("approved", true).toString()
                    } else {
                        val warnSummary = if (dangerous) "[ALERTA DE AUDITORIA] Comando potencialmente destrutivo! $summary" else summary
                        val deferred = CompletableDeferred<String>()
                        scope.launch(Dispatchers.Main) {
                            pendingCommandApproval = PendingCommandApproval(cmd, warnSummary, deferred)
                        }
                        runBlocking { deferred.await() }
                    }
                }
            )

            val envJsonStr = vault.exportEnvJson()
            val wsPath = projectRoot.enginePath()
            val pxPath = prefixDir.absolutePath
            var winnerRes: CoreResult? = null
            var winnerCand: CascadeCandidate? = null
            var lastErrorMsg = ""

            for ((idx, cand) in candidates.withIndex()) {
                liveStatus = "Executando com ${cand.provider.displayName} · ${cand.model}..."
                liveTrace.add("[cascade#${idx + 1}] ${cand.provider.id}:${cand.model}")
                val res = NativeCore.chatWithTools(
                    provider = cand.provider.id,
                    baseUrl = vault.effectiveBaseUrlFor(cand.provider),
                    apiKey = vault.effectiveApiKeyFor(cand.provider),
                    model = cand.model,
                    systemInstruction = sys,
                    historyJson = hist.toString(),
                    workspaceDir = wsPath,
                    prefixDir = pxPath,
                    envJson = envJsonStr,
                    bridge = bridge
                )
                if (res.ok) {
                    winnerRes = res
                    winnerCand = cand
                    break
                }
                lastErrorMsg = res.output
                liveTrace.add("[fallback] ${cand.model} falhou (${res.output.take(120)})")
                if (!res.fallbackNeeded && idx == candidates.lastIndex) break
            }

            if (winnerRes != null && winnerCand != null) {
                val combinedTrace = if (winnerRes.traceLog.isNotEmpty()) winnerRes.traceLog else liveTrace.toList()
                val signedOutput = winnerRes.output.trimEnd() +
                    "\n\n---\n⚡ *Executado com ${winnerCand.provider.displayName} · ${winnerCand.model}*"
                messages += ChatEntry(
                    role = "model",
                    text = signedOutput,
                    actions = winnerRes.toolActions,
                    traceLog = combinedTrace,
                    previewHtml = winnerRes.previewHtml,
                    isError = false
                )
                if (winnerRes.toolActions.isNotEmpty()) refreshFiles()
                if (!winnerRes.previewHtml.isNullOrBlank()) {
                    previewTitle = "index.html"
                    previewHtml = winnerRes.previewHtml
                    showPreviewCode = false
                    previewReloadKey += 1
                    previewUpdateCounter += 1
                    pendingCelebrationKey = previewUpdateCounter
                    pendingCelebrationSummary = extractAiSummary(winnerRes.output)
                }
            } else {
                messages += ChatEntry(
                    role = "model",
                    text = "Todos os modelos da cascata falharam. Ultimo erro: $lastErrorMsg",
                    traceLog = liveTrace.toList(),
                    isError = true
                )
            }
            persistCurrentSession()
            chatBusy = false
            liveStatus = ""
        }
    }

    BackHandler(enabled = true) {
        when {
            showSettingsOverlay -> showSettingsOverlay = false
            showNewItemDialog != null -> showNewItemDialog = null
            readyDialogSummary != null -> readyDialogSummary = null
            showTermsDialog && termsAccepted -> showTermsDialog = false
            activeTab == Tab.EDITOR && editorSidebarOpen -> editorSidebarOpen = false
            activeTab == Tab.FILES && currentDirRel.isNotEmpty() -> {
                currentDirRel = currentDirRel.substringBeforeLast('/', "")
            }
            activeTab != Tab.CHAT -> activeTab = Tab.CHAT
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs <= 2000L) {
                    (ctx as? Activity)?.finish()
                } else {
                    lastBackPressMs = now
                    Toast.makeText(ctx, "Pressione voltar novamente para sair", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val rootView = LocalView.current
    var isImeOpen by remember { mutableStateOf(false) }
    DisposableEffect(rootView) {
        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            val rect = Rect()
            rootView.getWindowVisibleDisplayFrame(rect)
            val screenH = rootView.rootView.height
            val kbH = screenH - rect.bottom
            isImeOpen = screenH > 0 && kbH > screenH * 0.15
        }
        rootView.viewTreeObserver.addOnGlobalLayoutListener(listener)
        onDispose {
            runCatching { rootView.viewTreeObserver.removeOnGlobalLayoutListener(listener) }
        }
    }
    val hideBottomBarForIme = isImeOpen && (activeTab == Tab.TERM || activeTab == Tab.EDITOR)

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(CanvasBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
        containerColor = CanvasBg,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SurfaceBg)
                    .border(1.dp, HairlineBorder)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(ElevatedBg)
                        .border(1.dp, AccentEmerald.copy(alpha = 0.6f), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        ">_",
                        color = AccentEmerald,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
                Spacer(Modifier.width(10.dp))
                Box(modifier = Modifier.weight(1f)) {
                    Column(modifier = Modifier.fillMaxWidth().clickable { modelMenuOpen = true }) {
                        Text("Ferrox", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${activeProvider.displayName} · $activeModel",
                                color = AccentCyan, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                            )
                            Icon(Icons.Default.ExpandMore, contentDescription = "Trocar modelo", tint = AccentCyan, modifier = Modifier.size(14.dp))
                        }
                    }
                    DropdownMenu(expanded = modelMenuOpen, onDismissRequest = { modelMenuOpen = false }, containerColor = SurfaceBg) {
                        val sortedProviders = AiProvider.entries.sortedByDescending { prov ->
                            vaultKeys.contains(prov.vaultKeyName) || (prov == AiProvider.CUSTOM && vaultKeys.contains("CUSTOM_AI_BASE_URL"))
                        }
                        sortedProviders.forEach { prov ->
                            val isConfigured = vaultKeys.contains(prov.vaultKeyName) || (prov == AiProvider.CUSTOM && vaultKeys.contains("CUSTOM_AI_BASE_URL"))
                            val models = (AiCatalog.modelsByProvider[prov] ?: emptyList()).filter { AiAdmissionFilter.validateModel(it.id).first }
                            DropdownMenuItem(
                                enabled = false,
                                text = {
                                    Text(
                                        if (isConfigured) prov.displayName else "${prov.displayName} (Sem chave)",
                                        color = if (isConfigured) AccentYellow else TextSecondary.copy(alpha = 0.45f),
                                        fontSize = 11.sp, fontWeight = FontWeight.Bold
                                    )
                                },
                                onClick = {}
                            )
                            models.forEach { opt ->
                                val isCurrent = activeProvider == prov && activeModel == opt.id
                                DropdownMenuItem(
                                    enabled = isConfigured || prov == AiProvider.CUSTOM,
                                    text = {
                                        Text(
                                            opt.title,
                                            color = when {
                                                !isConfigured && prov != AiProvider.CUSTOM -> TextSecondary.copy(alpha = 0.4f)
                                                isCurrent -> AccentEmerald
                                                else -> TextPrimary
                                            },
                                            fontSize = 12.5.sp
                                        )
                                    },
                                    trailingIcon = if (isCurrent) { { Icon(Icons.Default.Check, null, tint = AccentEmerald, modifier = Modifier.size(15.dp)) } } else null,
                                    onClick = {
                                        modelMenuOpen = false
                                        activeProvider = prov
                                        activeModel = opt.id
                                        appPrefs.edit().putString("active_provider", prov.id).putString("active_model", opt.id).apply()
                                    }
                                )
                            }
                        }
                    }
                }

                // Circular Google Account Avatar + Menu
                Box {
                    IconButton(onClick = { accountMenuOpen = true }, modifier = Modifier.size(36.dp)) {
                        if (avatarBitmap != null) {
                            Image(
                                bitmap = avatarBitmap!!.asImageBitmap(),
                                contentDescription = "Conta Google",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .border(1.dp, AccentEmerald, CircleShape)
                            )
                        } else if (account != null) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(AccentEmerald),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    account!!.displayName.firstOrNull()?.uppercase() ?: "G",
                                    color = Color(0xFF1F0D04),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            }
                        } else {
                            Icon(
                                Icons.Default.AccountCircle,
                                contentDescription = "Entrar com Google",
                                tint = TextSecondary,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = accountMenuOpen,
                        onDismissRequest = { accountMenuOpen = false },
                        containerColor = ElevatedBg
                    ) {
                        if (account != null) {
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(account!!.displayName, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        Text(account!!.email, color = TextSecondary, fontSize = 11.sp)
                                    }
                                },
                                onClick = { accountMenuOpen = false }
                            )
                            DropdownMenuItem(
                                text = { Text("Historico desta conta", color = AccentCyan) },
                                leadingIcon = { Icon(Icons.Default.History, null, tint = AccentCyan) },
                                onClick = {
                                    accountMenuOpen = false
                                    activeTab = Tab.HISTORY
                                }
                            )
                            HorizontalDivider(color = HairlineBorder)
                            DropdownMenuItem(
                                text = { Text("Sair da conta Google", color = DangerRed) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.Logout, null, tint = DangerRed) },
                                onClick = {
                                    accountMenuOpen = false
                                    scope.launch {
                                        GoogleAuthHelper.signOut(ctx)
                                        account = null
                                        Toast.makeText(ctx, "Conta desconectada.", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text("Entrar com Google", color = AccentEmerald) },
                                leadingIcon = { Icon(Icons.Default.AccountCircle, null, tint = AccentEmerald) },
                                onClick = {
                                    accountMenuOpen = false
                                    scope.launch {
                                        GoogleAuthHelper.signIn(ctx, vault)
                                            .onSuccess {
                                                account = it
                                                Toast.makeText(ctx, "Conectado: ${it.displayName}", Toast.LENGTH_SHORT).show()
                                            }
                                            .onFailure {
                                                Toast.makeText(ctx, it.message ?: "Falha no login Google.", Toast.LENGTH_LONG).show()
                                            }
                                    }
                                }
                            )
                        }
                    }
                }

                // Gear Icon -> Full-Screen Settings Overlay
                IconButton(onClick = { showSettingsOverlay = true }, modifier = Modifier.size(36.dp)) {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = "Configuracoes e Cofre",
                        tint = TextPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        },
        bottomBar = {
            if (!hideBottomBarForIme) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SurfaceBg)
                    .border(1.dp, HairlineBorder)
                    .padding(vertical = 4.dp, horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Tab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { activeTab = tab }
                            .padding(vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            tab.icon,
                            contentDescription = tab.label,
                            tint = if (selected) AccentEmerald else TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            tab.label,
                            color = if (selected) AccentEmerald else TextSecondary,
                            fontSize = 10.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (activeTab) {
                Tab.CHAT -> {
                    Column(modifier = Modifier.fillMaxSize()) {
                        // Compact Session Header + Active Skill Mode
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(SurfaceBg)
                                .border(1.dp, HairlineBorder)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = projectRoot.displayLabel(),
                                color = AccentCyan,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${skillMode.shortTitle} · ${skillMode.badge}",
                                color = skillMode.accentColor(),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                            TextButton(
                                onClick = { startNewSession() },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Icon(Icons.Default.Add, null, tint = AccentEmerald, modifier = Modifier.size(14.dp))
                                Text(" Novo App", color = AccentEmerald, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        LazyColumn(
                            state = chatListState,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (messages.none { it.role == "user" }) {
                                item {
                                    ChatWelcomeHub(
                                        selectedMode = skillMode,
                                        hardware = hardwareInfo,
                                        onSelectMode = { mode ->
                                            skillMode = mode
                                            appPrefs.edit().putString("skill_mode", mode.name).apply()
                                        },
                                        onUseStarterPrompt = { starter -> chatInput = starter }
                                    )
                                }
                            }

                            items(messages.size) { index ->
                                val msg = messages[index]
                                val isUser = msg.role == "user"
                                val bgColor = when {
                                    isUser -> ElevatedBg
                                    msg.isError -> Color(0xFF1D1316)
                                    else -> SurfaceBg
                                }
                                val borderColor = when {
                                    msg.isError -> DangerRed.copy(alpha = 0.5f)
                                    isUser -> CardBorder
                                    else -> HairlineBorder
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(bgColor)
                                        .border(1.dp, borderColor, RoundedCornerShape(12.dp))
                                        .padding(12.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (msg.isError) {
                                            Icon(Icons.Default.WarningAmber, null, tint = AccentAmber, modifier = Modifier.size(14.dp))
                                        }
                                        Text(
                                            when {
                                                isUser -> "Voce"
                                                msg.isError -> "Aviso da API / Conexao"
                                                else -> "Ferrox ($activeModel)"
                                            },
                                            color = when {
                                                isUser -> AccentCyan
                                                msg.isError -> AccentAmber
                                                else -> AccentEmerald
                                            },
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    if (isUser) {
                                        SelectionContainer {
                                            Text(msg.text, color = TextPrimary, fontSize = 14.sp, lineHeight = 20.sp)
                                        }
                                    } else {
                                        MarkdownMessageView(
                                            markdown = msg.text,
                                            onCopyCode = { copyText(ctx, it) },
                                            onSaveCode = { lang, code -> saveCodeSnippet(lang, code) },
                                            onPreviewHtml = { html -> openPreview("chat_preview.html", html) },
                                            onOpenInEditor = { lang, code ->
                                                val ext = extForLang(lang)
                                                openInEditor("scratch.$ext", code)
                                            }
                                        )
                                        if (msg.isError) {
                                            Spacer(Modifier.height(6.dp))
                                            OutlinedButton(
                                                onClick = { showSettingsOverlay = true },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                            ) {
                                                Icon(Icons.Default.Settings, null, modifier = Modifier.size(14.dp))
                                                Text("  Verificar chave / modelo (⚙️)", fontSize = 11.5.sp)
                                            }
                                        }
                                        if (msg.traceLog.isNotEmpty() || msg.actions.isNotEmpty()) {
                                            val expanded = index in expandedTraceMsgIndices
                                            Spacer(Modifier.height(6.dp))
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(CanvasBg)
                                                    .border(1.dp, HairlineBorder, RoundedCornerShape(8.dp))
                                                    .clickable {
                                                        expandedTraceMsgIndices = if (expanded) {
                                                            expandedTraceMsgIndices - index
                                                        } else {
                                                            expandedTraceMsgIndices + index
                                                        }
                                                    }
                                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    "Etapas executadas (${msg.traceLog.size.coerceAtLeast(msg.actions.size)})",
                                                    color = TextSecondary,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 10.5.sp,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Icon(
                                                    if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                                    null,
                                                    tint = AccentCyan,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                            AnimatedVisibility(visible = expanded) {
                                                SelectionContainer {
                                                    Column(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(top = 6.dp)
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .background(CanvasBg)
                                                            .border(1.dp, HairlineBorder, RoundedCornerShape(8.dp))
                                                            .padding(8.dp),
                                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                                    ) {
                                                        val itemsToShow = msg.traceLog.ifEmpty { msg.actions }
                                                        itemsToShow.forEach { step ->
                                                            Text(
                                                                "• $step",
                                                                color = TextSecondary,
                                                                fontFamily = FontFamily.Monospace,
                                                                fontSize = 10.5.sp
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        if (!msg.previewHtml.isNullOrBlank()) {
                                            Spacer(Modifier.height(6.dp))
                                            Button(
                                                onClick = { openPreview("preview.html", msg.previewHtml) },
                                                colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                            ) {
                                                Icon(Icons.Default.Visibility, null, tint = Color(0xFF1F0D04), modifier = Modifier.size(15.dp))
                                                Text("  Abrir Preview HTML", color = Color(0xFF1F0D04), fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }

                            if (chatBusy) {
                                item {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(SurfaceBg)
                                            .border(1.dp, AccentEmerald.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                            .clickable { liveTraceExpanded = !liveTraceExpanded }
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = AccentEmerald
                                            )
                                            Text(
                                                liveStatus.ifBlank { "Pensando..." },
                                                color = TextPrimary,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Icon(
                                                if (liveTraceExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                                contentDescription = "Ver detalhes em tempo real",
                                                tint = AccentCyan,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        Text(
                                            if (liveTraceExpanded) "Ocultar pensamento e acoes" else "Toque para acompanhar em tempo real",
                                            color = AccentCyan,
                                            fontSize = 10.5.sp
                                        )
                                        AnimatedVisibility(visible = liveTraceExpanded) {
                                            SelectionContainer {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(CanvasBg)
                                                        .border(1.dp, HairlineBorder, RoundedCornerShape(8.dp))
                                                        .padding(8.dp),
                                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                                ) {
                                                    liveTrace.forEach { step ->
                                                        Text(
                                                            step,
                                                            color = TextSecondary,
                                                            fontFamily = FontFamily.Monospace,
                                                            fontSize = 10.5.sp
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(SurfaceBg)
                                .border(1.dp, HairlineBorder)
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = chatInput,
                                onValueChange = { chatInput = it },
                                modifier = Modifier.weight(1f),
                                placeholder = { Text("Descreva o que deseja criar no modo ${skillMode.shortTitle}...", fontSize = 13.sp) },
                                maxLines = 4
                            )
                            IconButton(
                                onClick = { sendChat(chatInput) },
                                enabled = !chatBusy && chatInput.isNotBlank(),
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (!chatBusy && chatInput.isNotBlank()) AccentEmerald else ElevatedBg)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "Enviar",
                                    tint = if (!chatBusy && chatInput.isNotBlank()) Color(0xFF1F0D04) else TextSecondary
                                )
                            }
                        }
                    }
                }

                Tab.EDITOR -> {
                    SoraEditorScreen(
                        filePath = editorPath,
                        diskContent = editorDiskContent,
                        editorSeedVersion = editorSeedVersion,
                        projectLabel = projectRoot.displayLabel(),
                        sidebarOpen = editorSidebarOpen,
                        onSidebarOpenChange = { editorSidebarOpen = it },
                        sidebarDirRel = editorSidebarDirRel,
                        sidebarEntries = editorSidebarEntries,
                        onNavigateSidebar = { editorSidebarDirRel = it },
                        onOpenSidebarEntry = { openEntryInEditor(it) },
                        onRefreshSidebar = { refreshEditorSidebar() },
                        onCreateNewFile = {
                            newItemName = ""
                            showNewItemDialog = false
                        },
                        onCloseFile = {
                            editorPath = null
                            editorDiskContent = ""
                        },
                        onPathChange = { editorPath = it },
                        onSave = { rel, text, closeAfter ->
                            scope.launch {
                                WorkspaceRepo.writeText(ctx, projectRoot, rel, text)
                                    .onSuccess {
                                        refreshFiles()
                                        if (closeAfter) {
                                            editorPath = null
                                            editorDiskContent = ""
                                            Toast.makeText(ctx, "Salvo e fechado: $rel", Toast.LENGTH_SHORT).show()
                                        } else {
                                            editorPath = rel
                                            editorDiskContent = text
                                            Toast.makeText(ctx, "Salvo em $rel", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    .onFailure {
                                        Toast.makeText(ctx, it.message ?: "Erro ao salvar.", Toast.LENGTH_LONG).show()
                                    }
                            }
                        },
                        onSendToAi = { rel, code, tokens ->
                            activeTab = Tab.CHAT
                            sendChat("Analise o arquivo `$rel` (~$tokens tokens):\n```\n$code\n```")
                        },
                        onPreviewHtml = { html ->
                            openPreview(editorPath?.ifBlank { "editor.html" } ?: "editor.html", html)
                        },
                        onBackToChat = { activeTab = Tab.CHAT }
                    )
                }

                Tab.TERM -> {
                    EmbeddedTermuxPty(
                        workspacePath = internalWorkspace.absolutePath,
                        prefixPath = prefixDir.absolutePath,
                        envMap = buildEnvMap(vault, account),
                        bridgeEnvJson = vault.exportEnvJson(),
                        onBackToChat = { activeTab = Tab.CHAT },
                        onToast = { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show() }
                    )
                }

                Tab.FILES -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Active Root indicator (Shared SAF vs Internal)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(SurfaceBg)
                                .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                if (projectRoot is ProjectRoot.SharedSaf) Icons.Default.FolderShared else Icons.Default.Folder,
                                null,
                                tint = AccentCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            SelectionContainer(modifier = Modifier.weight(1f)) {
                                Text(
                                    projectRoot.displayLabel(),
                                    color = TextPrimary,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (projectRoot is ProjectRoot.SharedSaf) {
                                TextButton(
                                    onClick = {
                                        WorkspaceRepo.clearSharedRoot(ctx)
                                        projectRoot = ProjectRoot.Internal(internalWorkspace)
                                        currentDirRel = ""
                                        editorSidebarDirRel = ""
                                        editorPath = null
                                        searchHits = emptyList()
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text("Usar Interno", color = AccentAmber, fontSize = 11.sp)
                                }
                            }
                        }

                        // File actions row: Shared Folder (zero copy!), Import File, New File, New Folder, Export ZIP
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Button(
                                onClick = { pickSharedFolder.launch(null) },
                                colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.FolderShared, null, tint = Color(0xFF1F0D04), modifier = Modifier.size(15.dp))
                                Text(" Abrir Pasta", color = Color(0xFF1F0D04), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                            OutlinedButton(
                                onClick = { pickFiles.launch(arrayOf("*/*")) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.UploadFile, null, modifier = Modifier.size(15.dp))
                                Text(" Importar", fontSize = 11.5.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    newItemName = ""
                                    showNewItemDialog = false
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.NoteAdd, null, modifier = Modifier.size(15.dp))
                                Text(" + Arquivo", fontSize = 11.5.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    newItemName = ""
                                    showNewItemDialog = true
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.CreateNewFolder, null, modifier = Modifier.size(15.dp))
                                Text(" + Pasta", fontSize = 11.5.sp)
                            }
                            OutlinedButton(
                                onClick = { exportProjectAsZip() },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Archive, null, modifier = Modifier.size(15.dp))
                                Text(" ZIP", fontSize = 11.5.sp)
                            }
                        }

                        // Global Search
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = fileSearchQuery,
                                onValueChange = {
                                    fileSearchQuery = it
                                    if (it.isBlank()) searchHits = emptyList()
                                },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                placeholder = { Text("Buscar texto em todo o projeto...", fontSize = 12.sp) }
                            )
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        searchHits = WorkspaceRepo.searchText(ctx, projectRoot, fileSearchQuery.trim())
                                    }
                                },
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ElevatedBg)
                                    .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp))
                            ) {
                                Icon(Icons.Default.Search, "Buscar", tint = AccentCyan)
                            }
                        }

                        if (searchHits.isNotEmpty()) {
                            Text(
                                "${searchHits.size} resultado(s) para \"$fileSearchQuery\"",
                                color = AccentCyan,
                                fontSize = 11.sp
                            )
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(160.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(SurfaceBg)
                                    .border(1.dp, CardBorder, RoundedCornerShape(10.dp)),
                                contentPadding = PaddingValues(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(searchHits) { hit ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable {
                                                scope.launch {
                                                    WorkspaceRepo.readText(ctx, projectRoot, hit.path)
                                                        .onSuccess { txt -> openInEditor(hit.path, txt) }
                                                }
                                            }
                                            .padding(horizontal = 8.dp, vertical = 5.dp)
                                    ) {
                                        SelectionContainer {
                                            Column {
                                                Text(
                                                    "${hit.path}:${hit.line}",
                                                    color = AccentEmerald,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                Text(
                                                    hit.snippet,
                                                    color = TextSecondary,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Breadcrumb
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (currentDirRel.isNotEmpty()) {
                                IconButton(
                                    onClick = { currentDirRel = currentDirRel.substringBeforeLast('/', "") },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = AccentCyan)
                                }
                            }
                            SelectionContainer(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (currentDirRel.isBlank()) "/" else "/$currentDirRel",
                                    color = TextSecondary,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp
                                )
                            }
                            IconButton(onClick = { refreshFiles() }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Default.Refresh, "Atualizar", tint = TextSecondary)
                            }
                        }

                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(filesList, key = { it.relPath }) { entry ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(SurfaceBg)
                                        .border(1.dp, HairlineBorder, RoundedCornerShape(10.dp))
                                        .clickable {
                                            if (entry.isDirectory) {
                                                currentDirRel = entry.relPath
                                            } else {
                                                openEntryInEditor(entry)
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FileLanguageIcon(
                                        fileName = entry.name,
                                        isDirectory = entry.isDirectory,
                                        size = 26.dp
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    SelectionContainer(modifier = Modifier.weight(1f)) {
                                        Column {
                                            Text(entry.name, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                            Text(
                                                if (entry.isDirectory) "Pasta" else "${entry.sizeBytes} bytes",
                                                color = TextSecondary,
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                                    if (!entry.isDirectory && (entry.name.endsWith(".html", true) || entry.name.endsWith(".svg", true))) {
                                        IconButton(onClick = {
                                            scope.launch {
                                                WorkspaceRepo.readText(ctx, projectRoot, entry.relPath)
                                                    .onSuccess { html -> openPreview(entry.relPath, html) }
                                            }
                                        }) {
                                            Icon(Icons.Default.Visibility, "Preview", tint = AccentEmerald, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    IconButton(onClick = {
                                        scope.launch {
                                            WorkspaceRepo.deleteEntry(ctx, projectRoot, entry.relPath)
                                            if (editorPath == entry.relPath) {
                                                editorPath = null
                                                editorDiskContent = ""
                                            }
                                            refreshFiles()
                                        }
                                    }) {
                                        Icon(Icons.Default.Delete, "Apagar", tint = DangerRed, modifier = Modifier.size(17.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                Tab.PREVIEW -> {
                    DisposableEffect(Unit) { onDispose { activeConfettiKey = 0 } }
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(SurfaceBg)
                                    .border(1.dp, HairlineBorder)
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    previewTitle,
                                    color = AccentEmerald,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { showPreviewCode = !showPreviewCode }) {
                                    Text(if (showPreviewCode) "Ver Renderizado" else "Ver Codigo", color = AccentCyan, fontSize = 12.sp)
                                }
                                IconButton(onClick = { previewReloadKey += 1 }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.Refresh, "Recarregar", tint = TextSecondary)
                                }
                            }

                            if (chatBusy) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .background(CanvasBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                        modifier = Modifier.padding(24.dp)
                                    ) {
                                        CircularProgressIndicator(color = AccentEmerald, strokeWidth = 3.dp)
                                        Text(
                                            "Seu app esta em processamento",
                                            color = TextPrimary,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 15.sp
                                        )
                                        Text(
                                            liveStatus.ifBlank { "Gerando codigo e arquivos..." },
                                            color = AccentCyan,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.5.sp
                                        )
                                    }
                                }
                            } else if (showPreviewCode) {
                                SelectionContainer {
                                    Text(
                                        previewHtml,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                            .padding(12.dp),
                                        color = TextPrimary,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp
                                    )
                                }
                            } else {
                                AndroidView(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    factory = { c ->
                                        WebView(c).apply {
                                            settings.javaScriptEnabled = true
                                            settings.allowFileAccess = false
                                            settings.allowContentAccess = false
                                            settings.domStorageEnabled = false
                                            webViewClient = object : WebViewClient() {
                                                override fun shouldOverrideUrlLoading(
                                                    view: WebView?,
                                                    request: WebResourceRequest?
                                                ): Boolean = true
                                            }
                                        }
                                    },
                                    update = { wv ->
                                        wv.tag = previewReloadKey
                                        wv.loadDataWithBaseURL("https://sandbox.local/", previewHtml, "text/html", "UTF-8", null)
                                    }
                                )
                            }
                        }

                        if (activeConfettiKey > 0) {
                            ConfettiExplosionOverlay(
                                triggerKey = activeConfettiKey,
                                onFinished = { activeConfettiKey = 0 }
                            )
                        }
                    }
                }

                Tab.HISTORY -> {
                    val filtered = remember(savedSessions, historyQuery) {
                        val q = historyQuery.trim().lowercase()
                        if (q.isEmpty()) savedSessions
                        else savedSessions.filter { s ->
                            s.title.lowercase().contains(q) ||
                                s.messages.any { it.text.lowercase().contains(q) }
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Historico da Conta", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                Text(
                                    if (account != null) "${account!!.email} · Secrets nunca sao salvas aqui"
                                    else "Modo visitante local · Entre com Google para separar por conta",
                                    color = TextSecondary,
                                    fontSize = 11.sp
                                )
                            }
                            Button(
                                onClick = { startNewSession() },
                                colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Add, null, tint = Color(0xFF1F0D04), modifier = Modifier.size(15.dp))
                                Text(" Novo App", color = Color(0xFF1F0D04), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        OutlinedTextField(
                            value = historyQuery,
                            onValueChange = { historyQuery = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text("Filtrar conversas...", fontSize = 12.sp) }
                        )

                        if (filtered.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "Nenhuma conversa salva para esta conta ainda.",
                                    color = TextSecondary,
                                    fontSize = 13.sp
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(filtered, key = { it.id }) { sess ->
                                    val isCurrent = sess.id == currentSessionId
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(if (isCurrent) ElevatedBg else SurfaceBg)
                                            .border(
                                                1.dp,
                                                if (isCurrent) AccentEmerald else HairlineBorder,
                                                RoundedCornerShape(12.dp)
                                            )
                                            .clickable {
                                                currentSessionId = sess.id
                                                messages.clear()
                                                messages.addAll(sess.messages)
                                                activeTab = Tab.CHAT
                                            }
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                sess.title,
                                                color = TextPrimary,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 13.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                "${sess.model} · ${sess.messages.size} msg · ${formatDateShort(sess.updatedAt)}",
                                                color = TextSecondary,
                                                fontSize = 11.sp
                                            )
                                        }
                                        IconButton(onClick = {
                                            savedSessions = HistoryStore.deleteSession(ctx, account?.email, sess.id)
                                            if (sess.id == currentSessionId) startNewSession()
                                        }) {
                                            Icon(Icons.Default.Delete, "Apagar sessao", tint = DangerRed, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Tab.ABOUT -> {
                    LicensesTabScreen(onOpenTermsPopup = { showTermsDialog = true })
                }
            }
        }
    }

    // Novo arquivo / pasta dialog
    showNewItemDialog?.let { isFolder ->
        AlertDialog(
            onDismissRequest = { showNewItemDialog = null },
            containerColor = SurfaceBg,
            title = {
                Text(
                    if (isFolder) "Nova pasta" else "Novo arquivo",
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                OutlinedTextField(
                    value = newItemName,
                    onValueChange = { newItemName = it },
                    singleLine = true,
                    label = { Text(if (isFolder) "Nome da pasta" else "Ex: main.rs ou index.html") }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val clean = sanitizeName(newItemName)
                        val baseRel = if (activeTab == Tab.EDITOR) editorSidebarDirRel else currentDirRel
                        val rel = if (baseRel.isBlank()) clean else "$baseRel/$clean"
                        scope.launch {
                            if (isFolder) {
                                WorkspaceRepo.createFolder(ctx, projectRoot, rel)
                                refreshFiles()
                            } else {
                                WorkspaceRepo.writeText(ctx, projectRoot, rel, "")
                                    .onSuccess {
                                        refreshFiles()
                                        openInEditor(rel, "")
                                    }
                                    .onFailure {
                                        Toast.makeText(ctx, it.message ?: "Erro ao criar arquivo.", Toast.LENGTH_SHORT).show()
                                    }
                            }
                        }
                        showNewItemDialog = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald)
                ) {
                    Text("Criar", color = Color(0xFF1F0D04), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewItemDialog = null }) {
                    Text("Cancelar", color = TextSecondary)
                }
            }
        )
    }

    // One-shot App Ready Popup in Preview
    readyDialogSummary?.let { summary ->
        AppReadyPopupDialog(
            summary = summary,
            onDismiss = { readyDialogSummary = null }
        )
    }


    // Dialog interativo de confirmacao de comando pela IA
    pendingCommandApproval?.let { req ->
        var alternativeReply by remember(req) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = {
                pendingCommandApproval = null
                req.deferred.complete(
                    JSONObject()
                        .put("approved", false)
                        .put("user_feedback", "Comando recusado pelo usuario.")
                        .toString()
                )
            },
            containerColor = SurfaceBg,
            title = {
                Text(
                    "Executar comando no terminal?",
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.5.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(CanvasBg)
                            .border(1.dp, CardBorder, RoundedCornerShape(8.dp))
                            .padding(10.dp)
                    ) {
                        Text(
                            text = req.command,
                            color = AccentCyan,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp
                        )
                    }
                    Text(
                        text = req.summary.ifBlank { "A IA solicitou executar este comando no workspace." },
                        color = TextSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                    )
                    OutlinedTextField(
                        value = alternativeReply,
                        onValueChange = { alternativeReply = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        maxLines = 4,
                        label = { Text("Responder ou pedir outra coisa no lugar", fontSize = 11.sp) },
                        placeholder = { Text("Ex: Use outro comando ou explique antes...", fontSize = 11.5.sp) }
                    )
                    if (alternativeReply.isNotBlank()) {
                        Button(
                            onClick = {
                                val reply = alternativeReply.trim()
                                pendingCommandApproval = null
                                req.deferred.complete(
                                    JSONObject()
                                        .put("approved", false)
                                        .put("user_feedback", reply)
                                        .toString()
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = ElevatedBg)
                        ) {
                            Text("Enviar resposta no lugar do comando", color = TextPrimary, fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            pendingCommandApproval = null
                            req.deferred.complete(
                                JSONObject()
                                    .put("approved", false)
                                    .put(
                                        "user_feedback",
                                        alternativeReply.trim().ifBlank { "Comando recusado pelo usuario." }
                                    )
                                    .toString()
                            )
                        },
                        border = androidx.compose.foundation.BorderStroke(1.dp, HairlineBorder),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                    ) {
                        Text("Recusar", color = TextSecondary, fontSize = 11.5.sp, maxLines = 1)
                    }
                    Button(
                        onClick = {
                            pendingCommandApproval = null
                            req.deferred.complete(JSONObject().put("approved", true).toString())
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentYellow),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                    ) {
                        Text("Aceitar", color = Color(0xFF1F1400), fontWeight = FontWeight.Bold, fontSize = 11.5.sp, maxLines = 1)
                    }
                    Button(
                        onClick = {
                            autoApproveSessionCommands = true
                            pendingCommandApproval = null
                            req.deferred.complete(JSONObject().put("approved", true).toString())
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentRust),
                        modifier = Modifier.weight(1.25f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                    ) {
                        Text("Aceitar tudo", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.5.sp, maxLines = 1)
                    }
                }
            }
        )
    }

    // Full-screen Gear Settings Overlay
    if (showSettingsOverlay) {
        SettingsOverlay(
            activeProvider = activeProvider,
            activeModel = activeModel,
            customInstruction = customInstruction,
            vaultKeys = vaultKeys,
            cascadeList = cascadeList,
            mcpServers = mcpServers,
            mcpStatus = mcpStatus,
            mcpBusy = mcpBusy,
            account = account,
            oauthStatus = oauthStatus,
            driveStatus = driveStatus,
            driveBusy = driveBusy,
            deviceCode = deviceCode,
            deviceFlowBusy = deviceFlowBusy,
            prefixPath = prefixDir.absolutePath,
            pkgStatus = pkgStatus,
            pkgBusy = pkgBusy,
            onSelectProviderAndModel = { prov, mdl ->
                activeProvider = prov
                activeModel = mdl
                appPrefs.edit().putString("active_provider", prov.id).putString("active_model", mdl).apply()
                Toast.makeText(ctx, "Ativo: ${prov.displayName} · $mdl", Toast.LENGTH_SHORT).show()
            },
            onUpdateCascade = { nextList ->
                cascadeList = nextList
                appPrefs.edit().putString("cascade_queue", OrchestratorCodec.encodeCascade(nextList)).apply()
            },
            onSaveMcpServer = { srv ->
                val updated = mcpServers.filterNot { it.id == srv.id } + srv
                mcpServers = updated
                val enc = OrchestratorCodec.encodeMcpServers(updated)
                appPrefs.edit().putString("mcp_servers", enc).apply()
                scope.launch {
                    mcpBusy = true
                    mcpStatus = NativeCore.discoverMcp(prefixDir.absolutePath, enc).output
                    mcpBusy = false
                }
            },
            onRemoveMcpServer = { id ->
                val updated = mcpServers.filterNot { it.id == id }
                mcpServers = updated
                val enc = OrchestratorCodec.encodeMcpServers(updated)
                appPrefs.edit().putString("mcp_servers", enc).apply()
                scope.launch {
                    mcpBusy = true
                    mcpStatus = NativeCore.discoverMcp(prefixDir.absolutePath, enc).output
                    mcpBusy = false
                }
            },
            onSyncMcp = {
                if (!mcpBusy) {
                    mcpBusy = true
                    val enc = OrchestratorCodec.encodeMcpServers(mcpServers)
                    scope.launch {
                        mcpStatus = NativeCore.discoverMcp(prefixDir.absolutePath, enc).output
                        mcpBusy = false
                    }
                }
            },
            onChangeCustomInstruction = { txtVal ->
                customInstruction = txtVal
                appPrefs.edit().putString("custom_instruction", txtVal).apply()
            },
            onSaveSecret = { k, v ->
                vault.put(k, v)
                vaultKeys = vault.listKeys()
                Toast.makeText(ctx, "Secret '$k' salva cifrada no Cofre.", Toast.LENGTH_SHORT).show()
            },
            onRemoveSecret = { k ->
                vault.remove(k)
                vaultKeys = vault.listKeys()
            },
            onGoogleSignIn = {
                scope.launch {
                    GoogleAuthHelper.signIn(ctx, vault)
                        .onSuccess {
                            account = it
                            Toast.makeText(ctx, "Conectado: ${it.displayName}", Toast.LENGTH_SHORT).show()
                        }
                        .onFailure {
                            Toast.makeText(ctx, it.message ?: "Falha no login Google.", Toast.LENGTH_LONG).show()
                        }
                }
            },
            onGoogleSignOut = {
                scope.launch {
                    GoogleAuthHelper.signOut(ctx)
                    account = null
                    driveStatus = ""
                    Toast.makeText(ctx, "Conta Google desconectada.", Toast.LENGTH_SHORT).show()
                }
            },
            onDriveBackup = { masterPass ->
                runWithDriveToken { token ->
                    driveStatus = "Enviando backup..."
                    val payload = JSONObject()
                        .put("version", 1)
                        .put("updatedAt", System.currentTimeMillis())
                        .put("active_provider", activeProvider.id)
                        .put("active_model", activeModel)
                        .put("custom_instruction", customInstruction)
                        .put("skill_mode", skillMode.name)
                        .put("cascade_queue", OrchestratorCodec.encodeCascade(cascadeList))
                        .put("mcp_servers", OrchestratorCodec.encodeMcpServers(mcpServers))
                        .put("sessions_json", HistoryStore.exportSessionsJson(ctx, account?.email))
                    if (masterPass.isNotBlank()) {
                        payload.put("vault_enc", GoogleDriveHelper.encryptVaultJson(vault.exportEnvJson(), masterPass))
                    }
                    GoogleDriveHelper.backupToAppData(token, payload.toString())
                        .onSuccess { msg ->
                            driveStatus = msg
                            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                        }
                        .onFailure { err ->
                            driveStatus = err.message ?: "Falha no backup."
                            Toast.makeText(ctx, driveStatus, Toast.LENGTH_LONG).show()
                        }
                }
            },
            onDriveRestore = { masterPass ->
                runWithDriveToken { token ->
                    driveStatus = "Restaurando backup..."
                    GoogleDriveHelper.restoreFromAppData(token)
                        .onSuccess { raw ->
                            val obj = JSONObject(raw)
                            val provId = obj.optString("active_provider", activeProvider.id)
                            val prov = AiProvider.fromId(provId)
                            val mdl = obj.optString("active_model", activeModel).ifBlank { activeModel }
                            val instr = obj.optString("custom_instruction", customInstruction)
                            val modeName = obj.optString("skill_mode", skillMode.name)
                            val nextMode = runCatching { SkillMode.valueOf(modeName) }.getOrDefault(skillMode)
                            val nextCascade = OrchestratorCodec.decodeCascade(obj.optString("cascade_queue", ""))
                            val nextMcp = OrchestratorCodec.decodeMcpServers(obj.optString("mcp_servers", ""))
                            activeProvider = prov
                            activeModel = mdl
                            customInstruction = instr
                            skillMode = nextMode
                            cascadeList = nextCascade
                            mcpServers = nextMcp
                            appPrefs.edit()
                                .putString("active_provider", prov.id)
                                .putString("active_model", mdl)
                                .putString("custom_instruction", instr)
                                .putString("skill_mode", nextMode.name)
                                .putString("cascade_queue", OrchestratorCodec.encodeCascade(nextCascade))
                                .putString("mcp_servers", OrchestratorCodec.encodeMcpServers(nextMcp))
                                .apply()
                            val sessJson = obj.optString("sessions_json", "")
                            if (sessJson.isNotBlank()) {
                                savedSessions = HistoryStore.importSessionsJson(ctx, account?.email, sessJson)
                            }
                            var extraMsg = ""
                            val vaultEnc = obj.optString("vault_enc", "")
                            if (vaultEnc.isNotBlank()) {
                                if (masterPass.isNotBlank()) {
                                    GoogleDriveHelper.decryptVaultJson(vaultEnc, masterPass)
                                        .onSuccess { plainVault ->
                                            val kv = JSONObject(plainVault)
                                            kv.keys().forEach { k -> vault.put(k, kv.optString(k, "")) }
                                            vaultKeys = vault.listKeys()
                                            extraMsg = " + chaves restauradas."
                                        }
                                        .onFailure { extraMsg = " (senha incorreta para chaves)." }
                                } else {
                                    extraMsg = " (informe a senha para restaurar chaves)."
                                }
                            }
                            driveStatus = "Backup restaurado$extraMsg"
                            Toast.makeText(ctx, driveStatus, Toast.LENGTH_LONG).show()
                        }
                        .onFailure { err ->
                            driveStatus = err.message ?: "Falha ao restaurar."
                            Toast.makeText(ctx, driveStatus, Toast.LENGTH_LONG).show()
                        }
                }
            },
            onDriveExportZip = {
                runWithDriveToken { token ->
                    driveStatus = "Compactando projeto..."
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date())
                    val zipName = "ferrox_${stamp}.zip"
                    val tmpZip = File(ctx.cacheDir, zipName)
                    val zipRes = NativeCore.exportWorkspaceZip(internalWorkspace.absolutePath, tmpZip.absolutePath)
                    if (!zipRes.ok || !tmpZip.exists()) {
                        driveStatus = zipRes.output
                        Toast.makeText(ctx, driveStatus, Toast.LENGTH_LONG).show()
                        return@runWithDriveToken
                    }
                    driveStatus = "Enviando $zipName..."
                    GoogleDriveHelper.uploadProjectZip(token, tmpZip, zipName)
                        .onSuccess { msg ->
                            driveStatus = msg
                            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                        }
                        .onFailure { err ->
                            driveStatus = err.message ?: "Falha ao enviar ZIP."
                            Toast.makeText(ctx, driveStatus, Toast.LENGTH_LONG).show()
                        }
                    runCatching { tmpZip.delete() }
                }
            },
            onDriveListZips = {
                runWithDriveToken { token ->
                    driveStatus = "Listando backups..."
                    GoogleDriveHelper.listProjectZips(token)
                        .onSuccess { list ->
                            driveZipList = list
                            if (list.isEmpty()) {
                                driveStatus = "Nenhum .zip encontrado no Drive."
                                Toast.makeText(ctx, driveStatus, Toast.LENGTH_SHORT).show()
                            } else {
                                driveStatus = "${list.size} backup(s) encontrado(s)."
                                showDriveZipDialog = true
                            }
                        }
                        .onFailure { err ->
                            driveStatus = err.message ?: "Falha ao listar ZIPs."
                            Toast.makeText(ctx, driveStatus, Toast.LENGTH_LONG).show()
                        }
                }
            },
            onDriveExportDocs = {
                runWithDriveToken { token ->
                    driveStatus = "Exportando para Docs..."
                    val stamp = SimpleDateFormat("dd-MM HH-mm", Locale.getDefault()).format(Date())
                    val readmeFile = File(internalWorkspace, "README.md")
                    val content = when {
                        messages.isNotEmpty() -> messages.joinToString("

") { "[${it.role.uppercase()}]
${it.text}" }
                        readmeFile.exists() -> readmeFile.readText(Charsets.UTF_8)
                        else -> "Projeto Ferrox"
                    }
                    GoogleDriveHelper.exportAsGoogleDoc(token, "Ferrox $stamp", content)
                        .onSuccess { url ->
                            driveStatus = "Doc criado no Drive."
                            runCatching {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }
                        .onFailure { err ->
                            driveStatus = err.message ?: "Falha ao exportar Docs."
                            Toast.makeText(ctx, driveStatus, Toast.LENGTH_LONG).show()
                        }
                }
            },
            onDriveExportColab = {
                runWithDriveToken { token ->
                    driveStatus = "Exportando para Colab..."
                    val code = editorDiskContent.ifBlank {
                        "# Ferrox -> Google Colab
print('Hello from Ferrox!')"
                    }
                    val title = editorPath?.substringAfterLast('/')?.substringBeforeLast('.')?.ifBlank { "ferrox_notebook" } ?: "ferrox_notebook"
                    GoogleDriveHelper.exportAsColabNotebook(token, title, code)
                        .onSuccess { url ->
                            driveStatus = "Notebook aberto no Colab."
                            runCatching {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }
                        .onFailure { err ->
                            driveStatus = err.message ?: "Falha ao exportar Colab."
                            Toast.makeText(ctx, driveStatus, Toast.LENGTH_LONG).show()
                        }
                }
            },
            onStartGitHubDeviceFlow = {
                devicePollJob?.cancel()
                deviceFlowBusy = true
                oauthStatus = "Solicitando codigo de dispositivo no GitHub..."
                devicePollJob = scope.launch {
                    val codeRes = OAuthManager.requestGitHubDeviceCode(vault)
                    if (codeRes.isFailure) {
                        deviceFlowBusy = false
                        oauthStatus = codeRes.exceptionOrNull()?.message ?: "Falha ao conectar GitHub."
                        Toast.makeText(ctx, oauthStatus, Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    val dc = codeRes.getOrThrow()
                    deviceCode = dc
                    oauthStatus = "Aguardando voce autorizar o codigo ${dc.userCode} no navegador..."
                    var waitSec = dc.intervalSec.coerceAtLeast(5)
                    val deadline = System.currentTimeMillis() + dc.expiresInSec * 1000L
                    while (System.currentTimeMillis() < deadline) {
                        delay(waitSec * 1000L)
                        when (val outcome = OAuthManager.pollGitHubDeviceToken(vault, dc.deviceCode)) {
                            is DevicePollOutcome.Authorized -> {
                                vaultKeys = vault.listKeys()
                                deviceCode = null
                                deviceFlowBusy = false
                                oauthStatus = outcome.message
                                Toast.makeText(ctx, outcome.message, Toast.LENGTH_LONG).show()
                                return@launch
                            }
                            is DevicePollOutcome.Pending -> {
                                if (outcome.extraWaitSec > 0) waitSec += outcome.extraWaitSec
                            }
                            is DevicePollOutcome.Failed -> {
                                deviceCode = null
                                deviceFlowBusy = false
                                oauthStatus = outcome.error
                                Toast.makeText(ctx, outcome.error, Toast.LENGTH_LONG).show()
                                return@launch
                            }
                        }
                    }
                    deviceCode = null
                    deviceFlowBusy = false
                    oauthStatus = "Tempo do codigo expirado. Tente novamente."
                }
            },
            onCancelGitHubDeviceFlow = {
                devicePollJob?.cancel()
                devicePollJob = null
                deviceCode = null
                deviceFlowBusy = false
                oauthStatus = "Conexao GitHub cancelada."
            },
            onPkgUpdate = {
                if (!pkgBusy) {
                    pkgBusy = true
                    scope.launch {
                        val res = NativeCore.runCommand(
                            workspaceDir = internalWorkspace.absolutePath,
                            prefixDir = prefixDir.absolutePath,
                            cwdRel = "",
                            commandLine = "pkg update",
                            envJson = vault.exportEnvJson()
                        )
                        pkgStatus = res.output
                        pkgBusy = false
                    }
                }
            },
                        onOpenTerms = { showTermsDialog = true },
            onOpenLicensesTab = { activeTab = Tab.ABOUT },
            onClose = { showSettingsOverlay = false }
        )
    }

    if (showDriveZipDialog) {
        AlertDialog(
            onDismissRequest = { showDriveZipDialog = false },
            containerColor = SurfaceBg,
            title = { Text("Backups .zip no Drive", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    driveZipList.forEach { item ->
                        OutlinedButton(
                            onClick = {
                                showDriveZipDialog = false
                                runWithDriveToken { token ->
                                    driveStatus = "Baixando ${item.name}..."
                                    GoogleDriveHelper.downloadAndExtractZip(token, item.id, internalWorkspace)
                                        .onSuccess { count ->
                                            refreshFiles()
                                            driveStatus = "$count arquivo(s) restaurado(s) de ${item.name}."
                                            Toast.makeText(ctx, driveStatus, Toast.LENGTH_LONG).show()
                                        }
                                        .onFailure { err ->
                                            driveStatus = err.message ?: "Falha ao restaurar ZIP."
                                            Toast.makeText(ctx, driveStatus, Toast.LENGTH_LONG).show()
                                        }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(item.name, color = TextPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${item.modifiedTime} · ${(item.sizeBytes / 1024).coerceAtLeast(1)} KB", color = TextSecondary, fontSize = 10.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDriveZipDialog = false }) { Text("Fechar", color = TextSecondary) }
            }
        )
    }

    // First-launch / Reopenable Terms & GNU GPLv3 Dialog
    if (showTermsDialog) {
        TermsGplDialog(
            alreadyAccepted = termsAccepted,
            onAccept = {
                termsAccepted = true
                appPrefs.edit().putBoolean("accepted_gpl_v002", true).apply()
                showTermsDialog = false
            },
            onDismiss = { showTermsDialog = false }
        )
    }
}
