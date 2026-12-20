package com.gemai.studio

import android.content.Context
import android.content.Intent
import android.net.Uri
import net.openid.appauth.AuthorizationException
import net.openid.appauth.AuthorizationRequest
import net.openid.appauth.AuthorizationResponse
import net.openid.appauth.AuthorizationService
import net.openid.appauth.AuthorizationServiceConfiguration
import net.openid.appauth.ResponseTypeValues

enum class OAuthProvider(
    val label: String,
    val authEndpoint: String,
    val tokenEndpoint: String,
    val scope: String,
    val vaultTokenKey: String,
    val vaultRefreshKey: String,
    val clientIdVaultKey: String
) {
    GOOGLE(
        label = "Google (PKCE)",
        authEndpoint = "https://accounts.google.com/o/oauth2/v2/auth",
        tokenEndpoint = "https://oauth2.googleapis.com/token",
        scope = "openid profile email",
        vaultTokenKey = "OAUTH_GOOGLE_ACCESS_TOKEN",
        vaultRefreshKey = "OAUTH_GOOGLE_REFRESH_TOKEN",
        clientIdVaultKey = "GOOGLE_WEB_CLIENT_ID"
    ),
    GITHUB(
        label = "GitHub (PKCE)",
        authEndpoint = "https://github.com/login/oauth/authorize",
        tokenEndpoint = "https://github.com/login/oauth/access_token",
        scope = "read:user repo",
        vaultTokenKey = "OAUTH_GITHUB_ACCESS_TOKEN",
        vaultRefreshKey = "OAUTH_GITHUB_REFRESH_TOKEN",
        clientIdVaultKey = "GITHUB_OAUTH_CLIENT_ID"
    )
}

object OAuthManager {
    private const val REDIRECT_URI = "com.gemai.studio:/oauth2redirect"
    private const val PREFS = "gemai_oauth_meta"

    fun resolveClientId(provider: OAuthProvider, vault: SecurityVault): String {
        val fromVault = vault.get(provider.clientIdVaultKey).trim()
        if (fromVault.isNotEmpty()) return fromVault
        return when (provider) {
            OAuthProvider.GOOGLE -> BuildConfig.GOOGLE_WEB_CLIENT_ID.trim()
            OAuthProvider.GITHUB -> BuildConfig.GITHUB_OAUTH_CLIENT_ID.trim()
        }
    }

    fun buildAuthIntent(
        context: Context,
        provider: OAuthProvider,
        vault: SecurityVault
    ): Result<Pair<AuthorizationService, Intent>> {
        val clientId = resolveClientId(provider, vault)
        if (clientId.isEmpty()) {
            return Result.failure(
                IllegalStateException(
                    "Defina ${provider.clientIdVaultKey} no Cofre ou em Secrets do GitHub Actions."
                )
            )
        }
        return runCatching {
            val serviceConfig = AuthorizationServiceConfiguration(
                Uri.parse(provider.authEndpoint),
                Uri.parse(provider.tokenEndpoint)
            )
            // AppAuth automatically generates S256 PKCE code_verifier & code_challenge + state
            val request = AuthorizationRequest.Builder(
                serviceConfig,
                clientId,
                ResponseTypeValues.CODE,
                Uri.parse(REDIRECT_URI)
            )
                .setScope(provider.scope)
                .build()

            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString("pending_provider", provider.name)
                .apply()

            val authService = AuthorizationService(context)
            authService to authService.getAuthorizationRequestIntent(request)
        }
    }

    fun handleAuthResult(
        context: Context,
        data: Intent?,
        vault: SecurityVault,
        onComplete: (Result<String>) -> Unit
    ) {
        if (data == null) {
            onComplete(Result.failure(IllegalStateException("Fluxo OAuth cancelado.")))
            return
        }
        val resp = AuthorizationResponse.fromIntent(data)
        val ex = AuthorizationException.fromIntent(data)
        if (ex != null || resp == null) {
            onComplete(Result.failure(ex ?: IllegalStateException("Resposta OAuth invalida.")))
            return
        }

        val providerName = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("pending_provider", OAuthProvider.GOOGLE.name)
        val provider = runCatching { OAuthProvider.valueOf(providerName ?: "") }
            .getOrDefault(OAuthProvider.GOOGLE)

        val authService = AuthorizationService(context)
        val tokenReq = resp.createTokenExchangeRequest()
        authService.performTokenRequest(tokenReq) { tokenResp, tokenEx ->
            authService.dispose()
            if (tokenEx != null || tokenResp == null) {
                onComplete(Result.failure(tokenEx ?: IllegalStateException("Falha ao trocar codigo OAuth.")))
                return@performTokenRequest
            }
            val access = tokenResp.accessToken
            if (access.isNullOrBlank()) {
                onComplete(Result.failure(IllegalStateException("Token de acesso vazio.")))
                return@performTokenRequest
            }
            vault.put(provider.vaultTokenKey, access)
            tokenResp.refreshToken?.takeIf { it.isNotBlank() }?.let {
                vault.put(provider.vaultRefreshKey, it)
            }
            tokenResp.idToken?.takeIf { it.isNotBlank() }?.let {
                vault.put("OAUTH_${provider.name}_ID_TOKEN", it)
            }
            onComplete(Result.success("${provider.label} conectado e salvo cifrado no Cofre."))
        }
    }
}
