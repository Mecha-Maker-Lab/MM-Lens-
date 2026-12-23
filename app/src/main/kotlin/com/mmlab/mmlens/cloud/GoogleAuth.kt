package com.mmlab.mmlens.cloud

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.mmlab.mmlens.BuildConfig
import com.mmlab.mmlens.data.Prefs

/** الدخول بحساب Google للخادم المجاني فقط. نحتفظ بالرمز في الذاكرة ولا نحفظه. */
class GoogleAuth(private val prefs: Prefs) {
    private var token: String? = null
    private var atMs = 0L

    val available get() = BuildConfig.SERVER_URL.isNotBlank() && BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank()

    /** رمز صالح، أو null إن لزم الدخول. غير التفاعلي يعيد استخدام الحساب الذي وافق سابقًا. */
    suspend fun token(context: Context, interactive: Boolean): String? {
        if (!available || (!interactive && !prefs.signedIn)) return null
        token?.takeIf { System.currentTimeMillis() - atMs < 50 * 60_000 }?.let { return it }
        val option = if (interactive) {
            GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_WEB_CLIENT_ID).build()
        } else {
            GetGoogleIdOption.Builder().setServerClientId(BuildConfig.GOOGLE_WEB_CLIENT_ID)
                .setFilterByAuthorizedAccounts(true).setAutoSelectEnabled(true).build()
        }
        return try {
            val c = CredentialManager.create(context)
                .getCredential(context, GetCredentialRequest.Builder().addCredentialOption(option).build()).credential
            GoogleIdTokenCredential.createFrom(c.data).idToken.also {
                token = it
                atMs = System.currentTimeMillis()
                prefs.signedIn = true
            }
        } catch (_: GetCredentialException) {
            null
        }
    }

    suspend fun signOut(context: Context) {
        token = null
        prefs.signedIn = false
        try {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        } catch (_: ClearCredentialException) {
            // الخروج المحلي تم؛ لا شيء آخر يلزم المستخدم
        }
    }
}
