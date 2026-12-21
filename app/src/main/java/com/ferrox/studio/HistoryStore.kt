package com.ferrox.studio

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

data class ChatEntry(
    val role: String,
    val text: String,
    val actions: List<String> = emptyList(),
    val traceLog: List<String> = emptyList(),
    val previewHtml: String? = null,
    val isError: Boolean = false
)

data class ChatSessionRecord(
    val id: String,
    val title: String,
    val model: String,
    val updatedAt: Long,
    val messages: List<ChatEntry>
)

/**
 * Armazena historico de conversas por conta Google selecionada (ou "guest").
 * Segredos do Cofre (SecurityVault) NUNCA sao lidos, gravados ou sincronizados aqui.
 */
object HistoryStore {
    private fun accountBucket(accountEmail: String?): String {
        val clean = accountEmail?.trim()?.lowercase().orEmpty()
        if (clean.isEmpty()) return "guest"
        val digest = MessageDigest.getInstance("SHA-256").digest(clean.toByteArray(Charsets.UTF_8))
        return "acct_" + digest.take(12).joinToString("") { "%02x".format(it) }
    }

    private fun sessionsFile(ctx: Context, accountEmail: String?): File {
        val dir = File(ctx.filesDir, "history/${accountBucket(accountEmail)}").apply { mkdirs() }
        return File(dir, "sessions.json")
    }

    fun loadSessions(ctx: Context, accountEmail: String?): List<ChatSessionRecord> {
        val f = sessionsFile(ctx, accountEmail)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            val out = mutableListOf<ChatSessionRecord>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val msgsArr = obj.optJSONArray("messages") ?: JSONArray()
                val msgs = mutableListOf<ChatEntry>()
                for (j in 0 until msgsArr.length()) {
                    val m = msgsArr.optJSONObject(j) ?: continue
                    val actionsArr = m.optJSONArray("actions") ?: JSONArray()
                    val actions = mutableListOf<String>()
                    for (k in 0 until actionsArr.length()) actions += actionsArr.optString(k)
                    val traceArr = m.optJSONArray("traceLog") ?: JSONArray()
                    val traces = mutableListOf<String>()
                    for (k in 0 until traceArr.length()) traces += traceArr.optString(k)
                    val preview = if (m.isNull("previewHtml")) {
                        null
                    } else {
                        m.optString("previewHtml").takeIf { it.isNotBlank() }
                    }
                    msgs += ChatEntry(
                        role = m.optString("role", "model"),
                        text = m.optString("text", ""),
                        actions = actions,
                        traceLog = traces,
                        previewHtml = preview,
                        isError = m.optBoolean("isError", false)
                    )
                }
                out += ChatSessionRecord(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    title = obj.optString("title", "Conversa sem titulo"),
                    model = obj.optString("model", "gemini-3.5-flash-lite"),
                    updatedAt = obj.optLong("updatedAt", 0L),
                    messages = msgs
                )
            }
            out.sortedByDescending { it.updatedAt }
        }.getOrDefault(emptyList())
    }

    private fun saveSessions(ctx: Context, accountEmail: String?, list: List<ChatSessionRecord>) {
        val trimmed = list.sortedByDescending { it.updatedAt }.take(40)
        val arr = JSONArray()
        trimmed.forEach { s ->
            val msgsArr = JSONArray()
            s.messages.takeLast(80).forEach { m ->
                val actionsArr = JSONArray()
                m.actions.forEach { actionsArr.put(it) }
                val traceArr = JSONArray()
                m.traceLog.forEach { traceArr.put(it) }
                msgsArr.put(
                    JSONObject()
                        .put("role", m.role)
                        .put("text", m.text)
                        .put("actions", actionsArr)
                        .put("traceLog", traceArr)
                        .put("previewHtml", m.previewHtml ?: JSONObject.NULL)
                        .put("isError", m.isError)
                )
            }
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("model", s.model)
                    .put("updatedAt", s.updatedAt)
                    .put("messages", msgsArr)
            )
        }
        sessionsFile(ctx, accountEmail).writeText(arr.toString(), Charsets.UTF_8)
    }

    fun upsertSession(
        ctx: Context,
        accountEmail: String?,
        sessionId: String,
        model: String,
        messages: List<ChatEntry>
    ): List<ChatSessionRecord> {
        val userFirst = messages.firstOrNull { it.role == "user" }?.text?.trim().orEmpty()
        val title = if (userFirst.isNotEmpty()) {
            userFirst.lineSequence().firstOrNull().orEmpty().take(48)
        } else {
            "Nova conversa"
        }
        val current = loadSessions(ctx, accountEmail).toMutableList()
        val record = ChatSessionRecord(
            id = sessionId,
            title = title,
            model = model,
            updatedAt = System.currentTimeMillis(),
            messages = messages
        )
        val idx = current.indexOfFirst { it.id == sessionId }
        if (idx >= 0) current[idx] = record else current.add(0, record)
        saveSessions(ctx, accountEmail, current)
        return loadSessions(ctx, accountEmail)
    }

    fun deleteSession(
        ctx: Context,
        accountEmail: String?,
        sessionId: String
    ): List<ChatSessionRecord> {
        val remaining = loadSessions(ctx, accountEmail).filterNot { it.id == sessionId }
        saveSessions(ctx, accountEmail, remaining)
        return remaining
    }

    fun exportSessionsJson(ctx: Context, accountEmail: String?): String {
        val f = sessionsFile(ctx, accountEmail)
        return if (f.exists()) runCatching { f.readText(Charsets.UTF_8) }.getOrDefault("[]") else "[]"
    }

    fun importSessionsJson(ctx: Context, accountEmail: String?, rawJson: String): List<ChatSessionRecord> {
        runCatching {
            val arr = JSONArray(rawJson)
            sessionsFile(ctx, accountEmail).writeText(arr.toString(), Charsets.UTF_8)
        }
        return loadSessions(ctx, accountEmail)
    }
}
