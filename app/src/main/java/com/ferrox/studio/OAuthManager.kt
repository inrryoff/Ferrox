package com.ferrox.studio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class GitHubDeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSec: Int,
    val intervalSec: Int
)

sealed class DevicePollOutcome {
    data class Authorized(val message: String) : DevicePollOutcome()
    data class Pending(val extraWaitSec: Int = 0) : DevicePollOutcome()
    data class Failed(val error: String) : DevicePollOutcome()
}

object OAuthManager {
    private const val GITHUB_VAULT_TOKEN_KEY = "OAUTH_GITHUB_ACCESS_TOKEN"
    private const val GITHUB_CLIENT_ID_KEY = "GITHUB_OAUTH_CLIENT_ID"

    fun resolveGitHubClientId(vault: SecurityVault): String {
        val fromVault = vault.get(GITHUB_CLIENT_ID_KEY).trim()
        if (fromVault.isNotEmpty()) return fromVault
        return BuildConfig.GITHUB_OAUTH_CLIENT_ID.trim()
    }

    suspend fun requestGitHubDeviceCode(vault: SecurityVault): Result<GitHubDeviceCode> =
        withContext(Dispatchers.IO) {
            val clientId = resolveGitHubClientId(vault)
            if (clientId.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "Defina GITHUB_OAUTH_CLIENT_ID no Cofre (veja o guia 'Como configurar' abaixo)."
                    )
                )
            }
            runCatching {
                val payload = "client_id=" + URLEncoder.encode(clientId, "UTF-8") +
                    "&scope=" + URLEncoder.encode("repo read:user", "UTF-8")
                val json = postFormJson("https://github.com/login/device/code", payload)
                val err = json.optString("error", "")
                if (err.isNotBlank()) {
                    throw IllegalStateException(
                        json.optString("error_description", err).ifBlank { err }
                    )
                }
                GitHubDeviceCode(
                    deviceCode = json.getString("device_code"),
                    userCode = json.getString("user_code"),
                    verificationUri = json.optString("verification_uri", "https://github.com/login/device"),
                    expiresInSec = json.optInt("expires_in", 900),
                    intervalSec = json.optInt("interval", 5).coerceAtLeast(5)
                )
            }
        }

    suspend fun pollGitHubDeviceToken(
        vault: SecurityVault,
        deviceCode: String
    ): DevicePollOutcome = withContext(Dispatchers.IO) {
        val clientId = resolveGitHubClientId(vault)
        if (clientId.isEmpty()) {
            return@withContext DevicePollOutcome.Failed("GITHUB_OAUTH_CLIENT_ID ausente.")
        }
        runCatching {
            val payload = "client_id=" + URLEncoder.encode(clientId, "UTF-8") +
                "&device_code=" + URLEncoder.encode(deviceCode, "UTF-8") +
                "&grant_type=" + URLEncoder.encode("urn:ietf:params:oauth:grant-type:device_code", "UTF-8")
            val json = postFormJson("https://github.com/login/oauth/access_token", payload)
            val access = json.optString("access_token", "")
            if (access.isNotBlank()) {
                vault.put(GITHUB_VAULT_TOKEN_KEY, access)
                return@runCatching DevicePollOutcome.Authorized(
                    "GitHub conectado com sucesso! git clone/pull/push liberados."
                )
            }
            when (val err = json.optString("error", "")) {
                "authorization_pending" -> DevicePollOutcome.Pending(0)
                "slow_down" -> DevicePollOutcome.Pending(5)
                "expired_token" -> DevicePollOutcome.Failed("Codigo expirado. Gere um novo codigo.")
                "access_denied" -> DevicePollOutcome.Failed("Autorizacao recusada no GitHub.")
                else -> DevicePollOutcome.Failed(
                    json.optString("error_description", err).ifBlank { "Erro no Device Flow GitHub." }
                )
            }
        }.getOrElse {
            DevicePollOutcome.Failed(it.message ?: "Falha de rede ao consultar GitHub.")
        }
    }

    private fun postFormJson(urlStr: String, formBody: String): JSONObject {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 15000
            doOutput = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { w ->
                w.write(formBody)
                w.flush()
            }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use(BufferedReader::readText) ?: "{}"
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }
}
