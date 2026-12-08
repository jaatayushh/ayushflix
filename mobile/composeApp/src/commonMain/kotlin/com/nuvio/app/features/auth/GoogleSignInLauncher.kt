package com.nuvio.app.features.auth

import androidx.compose.runtime.Composable

internal const val FIREBASE_GOOGLE_WEB_CLIENT_ID =
    "235797133248-n01soopds33bs60fdperdkk1t00fiur9.apps.googleusercontent.com"

@Composable
internal expect fun rememberGoogleSignInLauncher(
    onIdToken: (String) -> Unit,
    onFallbackBrowser: () -> Unit,
    onCancelled: () -> Unit,
    onError: (String) -> Unit,
): () -> Unit
