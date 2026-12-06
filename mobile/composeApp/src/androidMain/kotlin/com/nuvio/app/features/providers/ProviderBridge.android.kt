package com.nuvio.app.features.providers

import com.cncverse.stremiobridge.BridgeAutoRunner
import com.cncverse.stremiobridge.server.StremioServer
import com.cncverse.stremiobridge.state.PluginInstallState
import com.cncverse.stremiobridge.state.RepoState
import com.cncverse.stremiobridge.state.ServerState
import com.cncverse.stremiobridge.state.ServerStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

actual object ProviderBridge {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(buildSnapshot())
    actual val state: StateFlow<ProvidersUiState> = _state.asStateFlow()

    init {
        scope.launch {
            combine(
                ServerState.status,
                ServerState.globalLoadedPlugins,
                RepoState.availablePlugins,
                RepoState.installedPlugins,
                RepoState.pluginInstallStates,
                RepoState.isRefreshing,
                BridgeAutoRunner.stateVersion,
            ) { _ ->
                buildSnapshot()
            }.collect { snapshot ->
                _state.value = snapshot
            }
        }
    }

    private fun buildSnapshot(): ProvidersUiState {
        val srvStatus = ServerState.status.value
        val running = srvStatus is ServerStatus.Running
        val statusText = when (srvStatus) {
            is ServerStatus.Running -> "Running on 127.0.0.1:${srvStatus.port}"
            is ServerStatus.Starting -> srvStatus.message
            is ServerStatus.Error -> "Error: ${srvStatus.message}"
            is ServerStatus.Stopped -> "Stopped"
        }
        val serverUrl = if (srvStatus is ServerStatus.Running) {
            "http://127.0.0.1:${srvStatus.port}/manifest.json"
        } else {
            BridgeAutoRunner.activeManifestUrl
        }

        val repoError = RepoState.repos.value.firstOrNull { !it.error.isNullOrBlank() }?.error
        val installedByName = RepoState.installedPlugins.value.associateBy { it.internalName }
        val installStates = RepoState.pluginInstallStates.value

        val loadedProviders = getProviders()
        val extensions = RepoState.availablePlugins.value
            .distinctBy { it.plugin.internalName }
            .filter { it.plugin.status != 0 } // skip dead extensions if marked down
            .map { ap ->
                val p = ap.plugin
                val st = installStates[p.internalName] ?: PluginInstallState.NotInstalled
                val isInstalled = installedByName.containsKey(p.internalName) || st is PluginInstallState.Installed || st is PluginInstallState.UpdateAvailable
                RepoExtensionItem(
                    internalName = p.internalName,
                    name = p.name,
                    types = p.tvTypes ?: listOf("Movie", "TvSeries"),
                    description = p.description,
                    version = p.version,
                    isInstalled = isInstalled,
                    isInstalling = st is PluginInstallState.Installing,
                    installStatus = (st as? PluginInstallState.Installing)?.progress,
                    error = (st as? PluginInstallState.Failed)?.error,
                )
            }
            .sortedWith(compareByDescending<RepoExtensionItem> { it.isInstalled }.thenBy { it.name.lowercase() })

        return ProvidersUiState(
            isBridgeRunning = running,
            statusText = statusText,
            serverUrl = serverUrl,
            isSyncingRepo = RepoState.isRefreshing.value,
            repoError = repoError,
            providers = loadedProviders,
            extensions = extensions,
        )
    }

    actual fun getProviders(): List<ProviderItem> {
        val apis = StremioServer.loadedApis
        val installedMap = RepoState.installedPlugins.value.associateBy { it.internalName }
        return apis.map { api ->
            val inst = installedMap[api.pluginInternalName]
            ProviderItem(
                id = api.internalName,
                name = api.name,
                parentPluginId = api.pluginInternalName,
                types = api.supportedTypes,
                isEnabled = StremioServer.isApiEnabled(api),
                isBundled = inst?.repoUrl == "bundled",
            )
        }.sortedBy { it.name.lowercase() }
    }

    actual fun setProviderEnabled(id: String, enabled: Boolean) {
        BridgeAutoRunner.toggleProviderAndRefresh(id, enabled)
        _state.value = buildSnapshot()
    }

    actual fun installExtension(internalName: String) {
        BridgeAutoRunner.installAvailableExtension(internalName)
    }

    actual fun uninstallExtension(internalName: String) {
        BridgeAutoRunner.uninstallExtension(internalName)
    }

    actual fun refreshBridgeAndSync() {
        BridgeAutoRunner.refreshBridgeAndRepos()
    }

    actual fun addCustomRepo(url: String) {
        BridgeAutoRunner.addCustomRepo(url)
    }
}
