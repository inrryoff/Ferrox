package com.ferrox.studio

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.util.Base64
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.zip.ZipInputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed class DriveAuthOutcome {
    data class Token(val accessToken: String) : DriveAuthOutcome()
    data class NeedsConsent(val intentSender: IntentSender) : DriveAuthOutcome()
    data class Error(val message: String) : DriveAuthOutcome()
}

data class DriveBackupItem(
    val id: String,
    val name: String,
    val modifiedTime: String,
    val sizeBytes: Long
)

object GoogleDriveHelper {
    private const val SCOPE_APPDATA = "https://www.googleapis.com/auth/drive.appdata"
    private const val SCOPE_DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
    private const val BACKUP_FILE_NAME = "ferrox_backup_v1.json"
    private const val BACKUPS_FOLDER_NAME = "Ferrox Backups"

    private fun requiredScopes(): List<Scope> = listOf(Scope(SCOPE_APPDATA), Scope(SCOPE_DRIVE_FILE))

    suspend fun authorizeDrive(context: Context): DriveAuthOutcome {
        return try {
            val req = AuthorizationRequest.builder()
                .setRequestedScopes(requiredScopes())
                .build()
            val result = suspendCancellableCoroutine { cont ->
                Identity.getAuthorizationClient(context)
                    .authorize(req)
                    .addOnSuccessListener { r -> if (cont.isActive) cont.resume(r) }
                    .addOnFailureListener { e -> if (cont.isActive) cont.resumeWithException(e) }
            }
            if (result.hasResolution()) {
                val sender = result.pendingIntent?.intentSender
                if (sender != null) {
                    DriveAuthOutcome.NeedsConsent(sender)
                } else {
                    DriveAuthOutcome.Error("Permissao do Google Drive indisponivel.")
                }
            } else {
                val token = result.accessToken
                if (!token.isNullOrBlank()) {
                    DriveAuthOutcome.Token(token)
                } else {
                    DriveAuthOutcome.Error("Token do Google Drive vazio. Ative a Google Drive API no projeto Cloud.")
                }
            }
        } catch (e: Throwable) {
            DriveAuthOutcome.Error(e.message ?: "Falha ao autorizar Google Drive.")
        }
    }

    fun tokenFromConsentIntent(context: Context, resultCode: Int, data: Intent?): Result<String> {
        if (resultCode != Activity.RESULT_OK || data == null) {
            return Result.failure(IllegalStateException("Autorizacao do Google Drive cancelada."))
        }
        return runCatching {
            val res = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
            res.accessToken?.takeIf { it.isNotBlank() }
                ?: error("Token do Google Drive nao retornado.")
        }
    }

    fun syncGitIdentity(workspaceDir: File, account: GoogleAccountSummary?) {
        if (account == null) return
        runCatching {
            workspaceDir.mkdirs()
            val safeName = account.displayName.replace("\r", " ").replace("\n", " ").trim().ifEmpty { account.email }
            val safeEmail = account.email.replace("\r", " ").replace("\n", " ").trim()
            val gitConfig = File(workspaceDir, ".gitconfig")
            val existing = if (gitConfig.exists()) gitConfig.readText(Charsets.UTF_8) else ""
            val userBlock = "[user]\n\tname = $safeName\n\temail = $safeEmail\n"
            val updated = if (Regex("(?ms)^\\[user\\].*?(?=^\\[|\\z)").containsMatchIn(existing)) {
                existing.replace(Regex("(?ms)^\\[user\\].*?(?=^\\[|\\z)"), userBlock)
            } else {
                if (existing.isBlank()) userBlock else existing.trimEnd() + "\n\n" + userBlock
            }
            gitConfig.writeText(updated, Charsets.UTF_8)
        }
    }

    fun encryptVaultJson(plainJson: String, password: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        return JSONObject()
            .put("v", 1)
            .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            .put("ct", Base64.encodeToString(ct, Base64.NO_WRAP))
            .toString()
    }

    fun decryptVaultJson(encJson: String, password: String): Result<String> = runCatching {
        val obj = JSONObject(encJson)
        val salt = Base64.decode(obj.getString("salt"), Base64.NO_WRAP)
        val iv = Base64.decode(obj.getString("iv"), Base64.NO_WRAP)
        val ct = Base64.decode(obj.getString("ct"), Base64.NO_WRAP)
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, 120_000, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    private fun httpJson(method: String, urlStr: String, token: String, body: ByteArray? = null, contentType: String = "application/json; charset=UTF-8"): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 45_000
            setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", contentType)
                setFixedLengthStreamingMode(body.size)
                outputStream.use { it.write(body) }
            }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code !in 200..299) {
            throw IllegalStateException("Google Drive HTTP $code: ${text.take(220)}")
        }
        return text
    }

    private fun multipartBody(boundary: String, metadataJson: String, mediaBytes: ByteArray, mediaMime: String): ByteArray {
        val baos = ByteArrayOutputStream()
        fun writeStr(s: String) = baos.write(s.toByteArray(Charsets.UTF_8))
        writeStr("--$boundary\r\n")
        writeStr("Content-Type: application/json; charset=UTF-8\r\n\r\n")
        writeStr(metadataJson)
        writeStr("\r\n--$boundary\r\n")
        writeStr("Content-Type: $mediaMime\r\n\r\n")
        baos.write(mediaBytes)
        writeStr("\r\n--$boundary--\r\n")
        return baos.toByteArray()
    }

    private fun findAppDataFileId(token: String, name: String): String? {
        val q = URLEncoder.encode("name='$name' and trashed=false", "UTF-8")
        val raw = httpJson(
            "GET",
            "https://www.googleapis.com/drive/v3/files?spaces=appDataFolder&q=$q&fields=files(id,name)&pageSize=5",
            token
        )
        val arr = JSONObject(raw).optJSONArray("files") ?: return null
        return arr.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() }
    }

    suspend fun backupToAppData(token: String, backupJson: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = backupJson.toByteArray(Charsets.UTF_8)
            val existingId = findAppDataFileId(token, BACKUP_FILE_NAME)
            if (existingId != null) {
                httpJson(
                    "PATCH",
                    "https://www.googleapis.com/upload/drive/v3/files/$existingId?uploadType=media",
                    token,
                    bytes,
                    "application/json; charset=UTF-8"
                )
            } else {
                val boundary = "ferrox_${System.currentTimeMillis()}"
                val meta = JSONObject()
                    .put("name", BACKUP_FILE_NAME)
                    .put("parents", JSONArray().put("appDataFolder"))
                    .put("mimeType", "application/json")
                    .toString()
                val body = multipartBody(boundary, meta, bytes, "application/json; charset=UTF-8")
                httpJson(
                    "POST",
                    "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart",
                    token,
                    body,
                    "multipart/related; boundary=$boundary"
                )
            }
            "Backup salvo no Google Drive (${(bytes.size / 1024).coerceAtLeast(1)} KB)."
        }
    }

    suspend fun restoreFromAppData(token: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val fileId = findAppDataFileId(token, BACKUP_FILE_NAME)
                ?: throw IllegalStateException("Nenhum backup encontrado nesta conta Google.")
            httpJson("GET", "https://www.googleapis.com/drive/v3/files/$fileId?alt=media", token)
        }
    }

    private fun ensureBackupsFolder(token: String): String {
        val q = URLEncoder.encode(
            "name='$BACKUPS_FOLDER_NAME' and mimeType='application/vnd.google-apps.folder' and trashed=false",
            "UTF-8"
        )
        val raw = httpJson(
            "GET",
            "https://www.googleapis.com/drive/v3/files?q=$q&fields=files(id,name)&pageSize=5",
            token
        )
        val found = JSONObject(raw).optJSONArray("files")?.optJSONObject(0)?.optString("id")
        if (!found.isNullOrBlank()) return found
        val meta = JSONObject()
            .put("name", BACKUPS_FOLDER_NAME)
            .put("mimeType", "application/vnd.google-apps.folder")
            .toString()
        val created = httpJson(
            "POST",
            "https://www.googleapis.com/drive/v3/files?fields=id",
            token,
            meta.toByteArray(Charsets.UTF_8)
        )
        return JSONObject(created).getString("id")
    }

    suspend fun uploadProjectZip(token: String, zipFile: File, fileName: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val folderId = ensureBackupsFolder(token)
                val boundary = "ferrox_zip_${System.currentTimeMillis()}"
                val meta = JSONObject()
                    .put("name", fileName)
                    .put("parents", JSONArray().put(folderId))
                    .put("mimeType", "application/zip")
                    .toString()
                val bytes = zipFile.readBytes()
                val body = multipartBody(boundary, meta, bytes, "application/zip")
                val res = httpJson(
                    "POST",
                    "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name,webViewLink",
                    token,
                    body,
                    "multipart/related; boundary=$boundary"
                )
                val obj = JSONObject(res)
                "Projeto salvo em '$BACKUPS_FOLDER_NAME/${obj.optString("name", fileName)}'."
            }
        }

    suspend fun listProjectZips(token: String): Result<List<DriveBackupItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val q = URLEncoder.encode("mimeType='application/zip' and trashed=false", "UTF-8")
                val raw = httpJson(
                    "GET",
                    "https://www.googleapis.com/drive/v3/files?q=$q&orderBy=modifiedTime%20desc&pageSize=25&fields=files(id,name,modifiedTime,size)",
                    token
                )
                val arr = JSONObject(raw).optJSONArray("files") ?: JSONArray()
                val out = mutableListOf<DriveBackupItem>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    out += DriveBackupItem(
                        id = o.optString("id"),
                        name = o.optString("name", "projeto.zip"),
                        modifiedTime = o.optString("modifiedTime").take(16).replace("T", " "),
                        sizeBytes = o.optString("size", "0").toLongOrNull() ?: 0L
                    )
                }
                out
            }
        }

    suspend fun downloadAndExtractZip(token: String, fileId: String, destDir: File): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                destDir.mkdirs()
                val destCanonical = destDir.canonicalPath + File.separator
                val conn = (URL("https://www.googleapis.com/drive/v3/files/$fileId?alt=media").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    setRequestProperty("Authorization", "Bearer $token")
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    conn.disconnect()
                    throw IllegalStateException("Download HTTP $code: ${err.take(200)}")
                }
                var extracted = 0
                ZipInputStream(conn.inputStream).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val outFile = File(destDir, entry.name)
                        if (!outFile.canonicalPath.startsWith(destCanonical)) {
                            zis.closeEntry()
                            entry = zis.nextEntry
                            continue
                        }
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                            extracted += 1
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
                conn.disconnect()
                extracted
            }
        }

    suspend fun exportAsGoogleDoc(token: String, title: String, content: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val folderId = ensureBackupsFolder(token)
                val boundary = "ferrox_doc_${System.currentTimeMillis()}"
                val meta = JSONObject()
                    .put("name", title)
                    .put("parents", JSONArray().put(folderId))
                    .put("mimeType", "application/vnd.google-apps.document")
                    .toString()
                val body = multipartBody(boundary, meta, content.toByteArray(Charsets.UTF_8), "text/plain; charset=UTF-8")
                val res = httpJson(
                    "POST",
                    "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,webViewLink",
                    token,
                    body,
                    "multipart/related; boundary=$boundary"
                )
                val obj = JSONObject(res)
                obj.optString("webViewLink").takeIf { it.isNotBlank() }
                    ?: "https://docs.google.com/document/d/${obj.getString("id")}/edit"
            }
        }

    suspend fun exportAsColabNotebook(token: String, title: String, code: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val folderId = ensureBackupsFolder(token)
                val safeTitle = if (title.endsWith(".ipynb")) title else "$title.ipynb"
                val lines = JSONArray()
                val rawLines = code.ifBlank { "# Ferrox -> Google Colab\nprint('Hello from Ferrox!')" }.lines()
                rawLines.forEachIndexed { idx, ln ->
                    lines.put(if (idx == rawLines.lastIndex) ln else "$ln\n")
                }
                val ipynb = JSONObject()
                    .put("nbformat", 4)
                    .put("nbformat_minor", 5)
                    .put(
                        "metadata",
                        JSONObject()
                            .put("kernelspec", JSONObject().put("name", "python3").put("display_name", "Python 3"))
                            .put("language_info", JSONObject().put("name", "python"))
                    )
                    .put(
                        "cells",
                        JSONArray().put(
                            JSONObject()
                                .put("cell_type", "code")
                                .put("execution_count", JSONObject.NULL)
                                .put("metadata", JSONObject())
                                .put("outputs", JSONArray())
                                .put("source", lines)
                        )
                    )
                    .toString(2)
                val boundary = "ferrox_nb_${System.currentTimeMillis()}"
                val meta = JSONObject()
                    .put("name", safeTitle)
                    .put("parents", JSONArray().put(folderId))
                    .put("mimeType", "application/vnd.google.colaboratory")
                    .toString()
                val body = multipartBody(boundary, meta, ipynb.toByteArray(Charsets.UTF_8), "application/json; charset=UTF-8")
                val res = httpJson(
                    "POST",
                    "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id",
                    token,
                    body,
                    "multipart/related; boundary=$boundary"
                )
                val fileId = JSONObject(res).getString("id")
                "https://colab.research.google.com/drive/$fileId"
            }
        }
}
