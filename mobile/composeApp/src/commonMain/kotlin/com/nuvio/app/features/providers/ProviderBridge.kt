package com.nuvio.app.features.providers

import kotlinx.coroutines.flow.StateFlow

data class ProviderItem(
    val id: String,
    val name: String,
    val parentPluginId: String,
    val types: List<String>,
    val isEnabled: Boolean,
    val isBundled: Boolean = false,
)

data class RepoExtensionItem(
    val internalName: String,
    val name: String,
    val types: List<String>,
    val description: String? = null,
    val version: Int = 1,
    val isInstalled: Boolean = false,
    val isInstalling: Boolean = false,
    val installStatus: String? = null,
    val error: String? = null,
)

data class ProvidersUiState(
    val isBridgeRunning: Boolean = false,
    val statusText: String = "Starting Ayushflix Bridge...",
    val serverUrl: String = "",
    val isSyncingRepo: Boolean = false,
    val repoError: String? = null,
    val providers: List<ProviderItem> = emptyList(),
    val extensions: List<RepoExtensionItem> = emptyList(),
)

expect object ProviderBridge {
    val state: StateFlow<ProvidersUiState>
    fun getProviders(): List<ProviderItem>
    fun setProviderEnabled(id: String, enabled: Boolean)
    fun installExtension(internalName: String)
    fun uninstallExtension(internalName: String)
    fun refreshBridgeAndSync()
    fun addCustomRepo(url: String)
}
