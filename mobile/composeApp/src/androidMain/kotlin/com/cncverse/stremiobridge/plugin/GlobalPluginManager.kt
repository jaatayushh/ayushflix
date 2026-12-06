package com.cncverse.stremiobridge.plugin

import com.cncverse.stremiobridge.model.SitePlugin
import com.cncverse.stremiobridge.server.StremioServer
import com.cncverse.stremiobridge.state.InstalledPlugin
import com.cncverse.stremiobridge.state.ServerState
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow

object GlobalPluginManager {
    var loader: PluginLoader? = null
    val isPluginsLoaded = MutableStateFlow(false)

    private fun InstalledPlugin.toSitePlugin(): SitePlugin = SitePlugin(
        url = localPath,
        name = displayName,
        internalName = internalName,
        version = version,
        fileHash = fileHash,
        iconUrl = iconUrl,
        tvTypes = tvTypes,
        language = language,
        authors = authors,
        description = description,
    )

    suspend fun reloadAllPlugins(
        installedPlugins: List<InstalledPlugin>,
        cs3Files: Map<String, File>,
    ) {
        val currentLoader = loader
        if (currentLoader == null) {
            ServerState.warn("GlobalPluginManager: loader is not initialized")
            return
        }

        currentLoader.unloadAll()
        StremioServer.clearCaches()
        ServerState.updateGlobalLoadedPlugins(emptyList())
        isPluginsLoaded.value = false

        if (installedPlugins.isEmpty()) {
            ServerState.info("No installed plugins to load")
            isPluginsLoaded.value = true
            return
        }

        val sitePlugins = installedPlugins.map { it.toSitePlugin() }

        ServerState.info("GlobalPluginManager: Loading ${sitePlugins.size} plugins...")
        val loadedInfos = currentLoader.loadPlugins(sitePlugins, cs3Files)
        ServerState.updateGlobalLoadedPlugins(loadedInfos)
        ServerState.info("GlobalPluginManager: ${loadedInfos.size} plugins loaded successfully")
        isPluginsLoaded.value = true
    }

    /** Hot-loads one newly installed plugin into the running bridge without reloading all plugins. */
    suspend fun loadSingleInstalledPlugin(inst: InstalledPlugin, cs3File: File): Boolean {
        val currentLoader = loader ?: return false
        if (StremioServer.loadedApis.any { it.pluginInternalName == inst.internalName }) {
            return true
        }
        val info = currentLoader.loadSingleInstalledPlugin(inst.toSitePlugin(), cs3File)
        val updated = ServerState.globalLoadedPlugins.value
            .filterNot { it.internalName == info.internalName } + info
        ServerState.updateGlobalLoadedPlugins(updated)
        StremioServer.clearCaches()
        isPluginsLoaded.value = true
        return info.apiRegistered
    }
}
