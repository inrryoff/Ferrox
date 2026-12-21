package com.ferrox.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL

data class GoogleAccountSummary(
    val email: String,
    val displayName: String,
    val photoUrl: String? = null
)

object GoogleAuthHelper {
    private const val PREFS = "ferrox_account_prefs"

    fun loadSavedAccount(ctx: Context): GoogleAccountSummary? {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val email = p.getString("email", null) ?: return null
        return GoogleAccountSummary(
            email = email,
            displayName = p.getString("name", email) ?: email,
            photoUrl = p.getString("photo", null)
        )
    }

    private fun saveAccount(ctx: Context, account: GoogleAccountSummary?) {
        val ed = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (account == null) {
            ed.clear()
        } else {
            ed.putString("email", account.email)
                .putString("name", account.displayName)
                .putString("photo", account.photoUrl)
        }
        ed.apply()
    }

    fun effectiveClientId(vault: SecurityVault): String {
        val fromVault = vault.get("GOOGLE_WEB_CLIENT_ID").trim()
        if (fromVault.isNotEmpty()) return fromVault
        return BuildConfig.GOOGLE_WEB_CLIENT_ID.trim()
    }

    suspend fun signIn(context: Context, vault: SecurityVault): Result<GoogleAccountSummary> {
        val clientId = effectiveClientId(vault)
        if (clientId.isEmpty()) {
            return Result.failure(
                IllegalStateException(
                    "Defina GOOGLE_WEB_CLIENT_ID no Cofre (Configuracoes) ou em Secrets do GitHub. " +
                        "O login Google GMS e gratuito e nao exige conta de faturamento."
                )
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
            val cred = GoogleIdTokenCredential.createFrom(result.credential.data)
            val account = GoogleAccountSummary(
                email = cred.id,
                displayName = cred.displayName ?: cred.id,
                photoUrl = cred.profilePictureUri?.toString()
            )
            saveAccount(context, account)
            account
        }
    }

    suspend fun signOut(context: Context) {
        saveAccount(context, null)
        runCatching {
            val cm = CredentialManager.create(context)
            cm.clearCredentialState(ClearCredentialStateRequest())
        }
    }

    suspend fun loadAvatarBitmap(url: String?): Bitmap? = withContext(Dispatchers.IO) {
        if (url.isNullOrBlank() || !url.startsWith("https://")) return@withContext null
        runCatching {
            URL(url).openStream().use { BitmapFactory.decodeStream(it) }
        }.getOrNull()
    }
}
