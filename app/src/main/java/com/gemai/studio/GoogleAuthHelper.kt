package com.gemai.studio

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

data class GoogleAccountSummary(val email: String, val displayName: String)

object GoogleAuthHelper {
    suspend fun signIn(context: Context): Result<GoogleAccountSummary> {
        val clientId = BuildConfig.GOOGLE_WEB_CLIENT_ID.trim()
        if (clientId.isEmpty()) {
            return Result.failure(
                IllegalStateException("Configure GOOGLE_WEB_CLIENT_ID em Secrets do GitHub Actions ou local.properties.")
            )
        }
        return runCatching {
            val option = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(clientId)
                .build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(option)
                .build()
            val cm = CredentialManager.create(context)
            val result = cm.getCredential(context, request)
            val googleCred = GoogleIdTokenCredential.createFrom(result.credential.data)
            GoogleAccountSummary(
                email = googleCred.id,
                displayName = googleCred.displayName ?: googleCred.id
            )
        }
    }
}
