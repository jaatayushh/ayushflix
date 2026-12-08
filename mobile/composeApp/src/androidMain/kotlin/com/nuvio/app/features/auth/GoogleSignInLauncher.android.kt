package com.nuvio.app.features.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.launch

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
internal actual fun rememberGoogleSignInLauncher(
    onIdToken: (String) -> Unit,
    onFallbackBrowser: () -> Unit,
    onCancelled: () -> Unit,
    onError: (String) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    return {
        val activityContext: Context = context.findActivity() ?: context
        scope.launch {
            try {
                val googleIdOption = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(FIREBASE_GOOGLE_WEB_CLIENT_ID)
                    .setAutoSelectEnabled(false)
                    .build()
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(googleIdOption)
                    .build()
                val result = credentialManager.getCredential(
                    request = request,
                    context = activityContext,
                )
                val credential = result.credential
                if (credential is CustomCredential &&
                    credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
                ) {
                    val googleCred = GoogleIdTokenCredential.createFrom(credential.data)
                    onIdToken(googleCred.idToken)
                } else {
                    onError("Unsupported credential type returned by Google.")
                }
            } catch (_: GetCredentialCancellationException) {
                onCancelled()
            } catch (_: NoCredentialException) {
                onFallbackBrowser()
            } catch (_: GetCredentialProviderConfigurationException) {
                onFallbackBrowser()
            } catch (err: GetCredentialException) {
                val msg = err.errorMessage?.toString().orEmpty()
                if (msg.contains("28444") || msg.contains("DEVELOPER_ERROR", ignoreCase = true) ||
                    msg.contains("provider", ignoreCase = true)
                ) {
                    onFallbackBrowser()
                } else {
                    onError(msg.ifBlank { err.message ?: "Google sign-in failed." })
                }
            } catch (t: Throwable) {
                onError(t.message ?: "Google sign-in failed.")
            }
        }
    }
}
