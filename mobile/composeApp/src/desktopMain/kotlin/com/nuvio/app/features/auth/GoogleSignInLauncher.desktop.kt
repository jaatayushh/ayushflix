package com.nuvio.app.features.auth

import androidx.compose.runtime.Composable

@Composable
internal actual fun rememberGoogleSignInLauncher(
    onIdToken: (String) -> Unit,
    onFallbackBrowser: () -> Unit,
    onCancelled: () -> Unit,
    onError: (String) -> Unit,
): () -> Unit = onFallbackBrowser
