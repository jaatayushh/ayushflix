package com.nuvio.app.core.network

import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.MemoryCodeVerifierCache
import io.github.jan.supabase.auth.MemorySessionManager
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.exception.AuthRestException
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.createSupabaseClient
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FirebaseBridgeEngineTest {
    @Test
    fun `bridge engine declares HttpTimeoutCapability`() {
        val engine = FirebaseSupabaseBridgeEngine()
        assertTrue(HttpTimeoutCapability in engine.supportedCapabilities)
        engine.close()
    }

    @Test
    fun `bridge engine uses active Ktor callContext so 200 responses complete cleanly`() = runBlocking {
        val config = officialConfiguration()
        val client = HttpClient(FirebaseSupabaseBridgeEngine())
        try {
            val response = withTimeout(5_000) {
                client.get("${config.backendUrl}/rest/v1/health_probe")
            }
            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals("[]", response.bodyAsText())
        } finally {
            client.close()
        }
    }

    @Test
    fun `supabase auth signup validation reaches bridge instead of failing HttpTimeout check`() = runBlocking {
        val config = officialConfiguration()
        val client = createSupabaseClient(
            supabaseUrl = config.backendUrl,
            supabaseKey = config.publishableKey,
        ) {
            httpEngine = FirebaseSupabaseBridgeEngine()
            install(Auth) {
                sessionManager = MemorySessionManager()
                codeVerifierCache = MemoryCodeVerifierCache()
            }
        }
        try {
            val error = assertFailsWith<AuthRestException> {
                client.auth.signUpWith(Email) {
                    email = "valid@example.com"
                    password = "123"
                }
            }
            assertTrue(
                error.errorDescription.contains("6 characters", ignoreCase = true),
                "Expected weak_password message from FirebaseRtdbBackend, got: ${error.errorDescription}",
            )
        } finally {
            client.close()
        }
    }
}
