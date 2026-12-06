package com.nuvio.app.features.providers

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

actual object ProviderBridge {
    private val _state = MutableStateFlow(ProvidersUiState())
    actual val state: StateFlow<ProvidersUiState> = _state.asStateFlow()

    actual fun getProviders(): List<ProviderItem> = emptyList()
    actual fun setProviderEnabled(id: String, enabled: Boolean) {}
    actual fun installExtension(internalName: String) {}
    actual fun uninstallExtension(internalName: String) {}
    actual fun refreshBridgeAndSync() {}
    actual fun addCustomRepo(url: String) {}
}
