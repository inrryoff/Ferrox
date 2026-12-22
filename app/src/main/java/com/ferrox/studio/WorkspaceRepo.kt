package com.ferrox.studio

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

sealed class ProjectRoot {
    data class Internal(val dir: File) : ProjectRoot()
    data class SharedSaf(val treeUri: Uri, val label: String) : ProjectRoot()

    fun displayLabel(): String = when (this) {
        is Internal -> "Workspace Interno"
        is SharedSaf -> "Pasta: $label"
    }

    fun enginePath(): String = when (this) {
        is Internal -> dir.absolutePath
        is SharedSaf -> "saf://${treeUri}"
    }
}

data class WorkspaceEntry(
    val name: String,
    val relPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long
)

object WorkspaceRepo {
    private const val PREFS = "ferrox_workspace_prefs"
    private const val KEY_SAF_URI = "shared_tree_uri"
    private const val KEY_SAF_LABEL = "shared_tree_label"

    fun loadSavedRoot(ctx: Context, internalDir: File): ProjectRoot {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val rawUri = p.getString(KEY_SAF_URI, null)
        val label = p.getString(KEY_SAF_LABEL, "Compartilhada") ?: "Compartilhada"
        if (!rawUri.isNullOrBlank()) {
            val uri = runCatching { Uri.parse(rawUri) }.getOrNull()
            if (uri != null) {
                val hasPerm = ctx.contentResolver.persistedUriPermissions.any {
                    it.uri == uri && it.isReadPermission
                }
                val doc = if (hasPerm) DocumentFile.fromTreeUri(ctx, uri) else null
                if (doc != null && doc.exists() && doc.isDirectory) {
                    return ProjectRoot.SharedSaf(uri, doc.name ?: label)
                }
            }
        }
        return ProjectRoot.Internal(internalDir)
    }

    fun saveSharedRoot(ctx: Context, uri: Uri, label: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SAF_URI, uri.toString())
            .putString(KEY_SAF_LABEL, label)
            .apply()
    }

    fun clearSharedRoot(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_SAF_URI)
            .remove(KEY_SAF_LABEL)
            .apply()
    }

    private fun cleanSegments(relPath: String): List<String> =
        relPath.replace('\\', '/')
            .split('/')
            .filter { it.isNotBlank() && it != "." && it != ".." }

    private fun resolveInternal(root: File, relPath: String): File {
        val segs = cleanSegments(relPath)
        val target = if (segs.isEmpty()) root else File(root, segs.joinToString("/"))
        val rootCanon = root.canonicalFile
        val targetCanon = target.canonicalFile
        if (targetCanon.path != rootCanon.path &&
            !targetCanon.path.startsWith(rootCanon.path + File.separator)
        ) {
            throw SecurityException("Caminho fora do workspace bloqueado.")
        }
        return targetCanon
    }

    private fun findSafDoc(ctx: Context, treeUri: Uri, relPath: String): DocumentFile? {
        var cur = DocumentFile.fromTreeUri(ctx, treeUri) ?: return null
        for (seg in cleanSegments(relPath)) {
            cur = cur.findFile(seg) ?: return null
        }
        return cur
    }

    private fun ensureSafDir(ctx: Context, treeUri: Uri, relDir: String): DocumentFile? {
        var cur = DocumentFile.fromTreeUri(ctx, treeUri) ?: return null
        for (seg in cleanSegments(relDir)) {
            val existing = cur.findFile(seg)
            cur = if (existing != null && existing.isDirectory) {
                existing
            } else {
                cur.createDirectory(seg) ?: return null
            }
        }
        return cur
    }

    suspend fun listEntries(
        ctx: Context,
        root: ProjectRoot,
        relDir: String
    ): List<WorkspaceEntry> = withContext(Dispatchers.IO) {
        val prefix = cleanSegments(relDir).joinToString("/")
        when (root) {
            is ProjectRoot.Internal -> {
                val dir = resolveInternal(root.dir, prefix)
                dir.listFiles()
                    ?.filter { !it.name.startsWith(".ferrox_") && !it.name.startsWith(".gemai_") }
                    ?.map { f ->
                        val rel = if (prefix.isEmpty()) f.name else "$prefix/${f.name}"
                        WorkspaceEntry(
                            name = f.name,
                            relPath = rel,
                            isDirectory = f.isDirectory,
                            sizeBytes = if (f.isFile) f.length() else 0L
                        )
                    }
                    ?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
                    ?: emptyList()
            }
            is ProjectRoot.SharedSaf -> {
                val dir = findSafDoc(ctx, root.treeUri, prefix) ?: return@withContext emptyList()
                dir.listFiles()
                    .mapNotNull { doc ->
                        val name = doc.name ?: return@mapNotNull null
                        val rel = if (prefix.isEmpty()) name else "$prefix/$name"
                        WorkspaceEntry(
                            name = name,
                            relPath = rel,
                            isDirectory = doc.isDirectory,
                            sizeBytes = if (doc.isFile) doc.length() else 0L
                        )
                    }
                    .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
            }
        }
    }

    suspend fun readText(ctx: Context, root: ProjectRoot, relPath: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                when (root) {
                    is ProjectRoot.Internal -> {
                        resolveInternal(root.dir, relPath).readText(Charsets.UTF_8)
                    }
                    is ProjectRoot.SharedSaf -> {
                        val doc = findSafDoc(ctx, root.treeUri, relPath)
                            ?: error("Arquivo nao encontrado: $relPath")
                        ctx.contentResolver.openInputStream(doc.uri)?.use { input ->
                            input.bufferedReader(Charsets.UTF_8).readText()
                        } ?: error("Nao foi possivel abrir o arquivo.")
                    }
                }
            }
        }

    suspend fun writeText(
        ctx: Context,
        root: ProjectRoot,
        relPath: String,
        content: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val segs = cleanSegments(relPath)
            require(segs.isNotEmpty()) { "Informe o nome do arquivo." }
            when (root) {
                is ProjectRoot.Internal -> {
                    val f = resolveInternal(root.dir, segs.joinToString("/"))
                    f.parentFile?.mkdirs()
                    f.writeText(content, Charsets.UTF_8)
                }
                is ProjectRoot.SharedSaf -> {
                    val parentRel = segs.dropLast(1).joinToString("/")
                    val fileName = segs.last()
                    val parentDoc = ensureSafDir(ctx, root.treeUri, parentRel)
                        ?: error("Nao foi possivel criar pasta no diretorio compartilhado.")
                    val existing = parentDoc.findFile(fileName)
                    val target = if (existing != null && existing.isFile) {
                        existing
                    } else {
                        parentDoc.createFile("application/octet-stream", fileName)
                            ?: error("Permissao negada ao criar $fileName.")
                    }
                    ctx.contentResolver.openOutputStream(target.uri, "wt")?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                    } ?: error("Nao foi possivel gravar em $fileName.")
                }
            }
        }
    }

    suspend fun createFolder(ctx: Context, root: ProjectRoot, relPath: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val segs = cleanSegments(relPath)
                require(segs.isNotEmpty()) { "Informe o nome da pasta." }
                when (root) {
                    is ProjectRoot.Internal -> {
                        resolveInternal(root.dir, segs.joinToString("/")).mkdirs()
                    }
                    is ProjectRoot.SharedSaf -> {
                        ensureSafDir(ctx, root.treeUri, segs.joinToString("/"))
                            ?: error("Nao foi possivel criar pasta.")
                    }
                }
                Unit
            }
        }

    suspend fun deleteEntry(ctx: Context, root: ProjectRoot, relPath: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
                when (root) {
                    is ProjectRoot.Internal -> {
                        resolveInternal(root.dir, relPath).deleteRecursively()
                    }
                    is ProjectRoot.SharedSaf -> {
                        findSafDoc(ctx, root.treeUri, relPath)?.delete() == true
                    }
                }
            }
        }

    suspend fun searchText(
        ctx: Context,
        root: ProjectRoot,
        query: String
    ): List<SearchHit> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        when (root) {
            is ProjectRoot.Internal -> NativeCore.searchWorkspace(root.dir.absolutePath, clean)
            is ProjectRoot.SharedSaf -> searchSafTree(ctx, root.treeUri, clean, 60)
        }
    }

    private fun collectSafFiles(
        doc: DocumentFile,
        prefix: String,
        out: MutableList<Pair<String, DocumentFile>>,
        limit: Int
    ) {
        if (out.size >= limit) return
        for (child in doc.listFiles()) {
            if (out.size >= limit) break
            val name = child.name ?: continue
            if (name == ".git" || name == "node_modules" || name == "target" || name == "build") continue
            val rel = if (prefix.isEmpty()) name else "$prefix/$name"
            if (child.isDirectory) {
                collectSafFiles(child, rel, out, limit)
            } else if (child.isFile) {
                out += rel to child
            }
        }
    }

    private fun searchSafTree(
        ctx: Context,
        treeUri: Uri,
        query: String,
        maxHits: Int
    ): List<SearchHit> {
        val rootDoc = DocumentFile.fromTreeUri(ctx, treeUri) ?: return emptyList()
        val files = mutableListOf<Pair<String, DocumentFile>>()
        collectSafFiles(rootDoc, "", files, 2000)
        val qLower = query.lowercase()
        val hits = mutableListOf<SearchHit>()
        for ((rel, doc) in files) {
            if (hits.size >= maxHits) break
            if (doc.length() > 256 * 1024) continue
            runCatching {
                ctx.contentResolver.openInputStream(doc.uri)?.use { input ->
                    val bytes = input.readBytes()
                    if (bytes.any { it == 0.toByte() }) return@use
                    val text = String(bytes, Charsets.UTF_8)
                    text.lineSequence().forEachIndexed { idx, line ->
                        if (hits.size < maxHits && line.lowercase().contains(qLower)) {
                            hits += SearchHit(rel, idx + 1, line.trim().take(120))
                        }
                    }
                }
            }
        }
        return hits
    }

    suspend fun exportZip(
        ctx: Context,
        root: ProjectRoot,
        outZipFile: File
    ): CoreResult = withContext(Dispatchers.IO) {
        when (root) {
            is ProjectRoot.Internal -> NativeCore.exportWorkspaceZip(root.dir.absolutePath, outZipFile.absolutePath)
            is ProjectRoot.SharedSaf -> runCatching {
                val rootDoc = DocumentFile.fromTreeUri(ctx, root.treeUri)
                    ?: return@runCatching CoreResult(false, "Diretorio compartilhado indisponivel.")
                val files = mutableListOf<Pair<String, DocumentFile>>()
                collectSafFiles(rootDoc, "", files, 5000)
                if (files.isEmpty()) return@runCatching CoreResult(false, "Pasta vazia para exportar.")
                outZipFile.parentFile?.mkdirs()
                ZipOutputStream(outZipFile.outputStream().buffered()).use { zos ->
                    for ((rel, doc) in files) {
                        ctx.contentResolver.openInputStream(doc.uri)?.use { input ->
                            zos.putNextEntry(ZipEntry(rel))
                            input.copyTo(zos)
                            zos.closeEntry()
                        }
                    }
                }
                CoreResult(true, "Projeto exportado (${files.size} arquivo(s)).")
            }.getOrElse {
                CoreResult(false, it.message ?: "Erro ao exportar pasta para ZIP.")
            }
        }
    }

    fun createAiBridge(
        ctx: Context,
        root: ProjectRoot,
        onProgressUpdate: (stage: String, detail: String) -> Unit,
        onConfirmCommand: (command: String, summary: String) -> String = { _, _ -> "{\"approved\":true}" },
        vault: SecurityVault? = null
    ): AiJniBridge = object : AiJniBridge {
        override fun onProgress(stage: String, detail: String) {
            onProgressUpdate(stage, detail)
        }

        override fun confirmCommand(command: String, summary: String): String {
            return onConfirmCommand(command, summary)
        }

        override fun handleSafTool(toolName: String, argsJson: String): String {
            val args = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
            if (toolName == "termux_exec") {
                val token = vault?.let { TermuxBridgeManager.getToken(it) }.orEmpty()
                if (token.isBlank()) {
                    return JSONObject().put("handled", false).toString()
                }
                val cmd = args.optString("command", "")
                val mode = args.optString("mode", "visual")
                val port = TermuxBridgeManager.getPort(ctx)
                val txRes = TermuxBridgeManager.execCommandBlocking(
                    port = port,
                    token = token,
                    command = cmd,
                    mode = mode
                )
                if (!txRes.ok && txRes.exitCode == null && txRes.error.isNotBlank()) {
                    return JSONObject().put("handled", false).put("reason", txRes.error).toString()
                }
                val mergedOut = buildString {
                    if (txRes.stdout.isNotBlank()) append(txRes.stdout.trimEnd())
                    if (txRes.stderr.isNotBlank()) {
                        if (isNotEmpty()) append("\n")
                        append(txRes.stderr.trimEnd())
                    }
                    if (isEmpty() && txRes.error.isNotBlank()) append(txRes.error)
                }
                return JSONObject()
                    .put("handled", true)
                    .put("ok", txRes.ok)
                    .put("output", mergedOut)
                    .toString()
            }
            if (root !is ProjectRoot.SharedSaf) {
                return JSONObject().put("error", "SAF nao ativo").toString()
            }
            return when (toolName) {
                "list_files" -> {
                    val rel = args.optString("path", "")
                    val base = findSafDoc(ctx, root.treeUri, rel)
                        ?: return JSONObject().put("error", "Pasta nao encontrada: $rel").toString()
                    val files = mutableListOf<Pair<String, DocumentFile>>()
                    collectSafFiles(base, cleanSegments(rel).joinToString("/"), files, 1500)
                    val arr = JSONArray()
                    files.forEach { (p, d) ->
                        arr.put(JSONObject().put("path", p).put("bytes", d.length()))
                    }
                    JSONObject().put("files", arr).toString()
                }
                "read_file" -> {
                    val rel = args.optString("path", "")
                    val doc = findSafDoc(ctx, root.treeUri, rel)
                        ?: return JSONObject().put("error", "Arquivo nao encontrado: $rel").toString()
                    runCatching {
                        val bytes = ctx.contentResolver.openInputStream(doc.uri)?.use { it.readBytes() }
                            ?: ByteArray(0)
                        val max = 256 * 1024
                        val truncated = bytes.size > max
                        val slice = if (truncated) bytes.copyOf(max) else bytes
                        JSONObject()
                            .put("path", rel)
                            .put("truncated", truncated)
                            .put("content", String(slice, Charsets.UTF_8))
                            .toString()
                    }.getOrElse {
                        JSONObject().put("error", it.message ?: "Erro ao ler arquivo.").toString()
                    }
                }
                "write_file" -> {
                    val rel = args.optString("path", "")
                    val content = args.optString("content", "")
                    val segs = cleanSegments(rel)
                    if (segs.isEmpty()) return JSONObject().put("error", "Caminho invalido.").toString()
                    runCatching {
                        val parentRel = segs.dropLast(1).joinToString("/")
                        val fileName = segs.last()
                        val parent = ensureSafDir(ctx, root.treeUri, parentRel)
                            ?: error("Nao foi possivel criar diretorio.")
                        val existing = parent.findFile(fileName)
                        val target = if (existing != null && existing.isFile) existing
                        else parent.createFile("application/octet-stream", fileName)
                            ?: error("Nao foi possivel criar arquivo.")
                        ctx.contentResolver.openOutputStream(target.uri, "wt")?.use { out ->
                            out.write(content.toByteArray(Charsets.UTF_8))
                        }
                        JSONObject().put("ok", true).put("path", rel).put("bytes", content.length).toString()
                    }.getOrElse {
                        JSONObject().put("error", it.message ?: "Erro ao gravar arquivo.").toString()
                    }
                }
                "search_files" -> {
                    val query = args.optString("query", "")
                    val hits = searchSafTree(ctx, root.treeUri, query, 80)
                    val arr = JSONArray()
                    hits.forEach { h ->
                        arr.put(JSONObject().put("path", h.path).put("line", h.line).put("snippet", h.snippet))
                    }
                    JSONObject().put("matches", arr).toString()
                }
                else -> JSONObject().put("error", "Ferramenta nao suportada em SAF: $toolName").toString()
            }
        }
    }
}
