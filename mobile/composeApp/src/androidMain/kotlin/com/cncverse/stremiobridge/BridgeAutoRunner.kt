package com.cncverse.stremiobridge

import android.content.Context
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import com.cncverse.stremiobridge.plugin.GlobalPluginManager
import com.cncverse.stremiobridge.plugin.PluginLoader
import com.cncverse.stremiobridge.plugin.PluginUIContext
import com.cncverse.stremiobridge.repo.AndroidContextHolder
import com.cncverse.stremiobridge.repo.PluginInstaller
import com.cncverse.stremiobridge.repo.RepoManager
import com.cncverse.stremiobridge.server.StremioServer
import com.cncverse.stremiobridge.state.AvailablePlugin
import com.cncverse.stremiobridge.state.InstalledPlugin
import com.cncverse.stremiobridge.state.PluginInstallState
import com.cncverse.stremiobridge.state.RepoState
import com.cncverse.stremiobridge.state.ServerState
import com.cncverse.stremiobridge.state.ServerStatus
import com.nuvio.app.features.addons.AddonRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

object BridgeAutoRunner {
    private const val TAG = "BridgeAutoRunner"
    const val BRIDGE_PORT = 8085
    const val MANIFEST_URL = "http://127.0.0.1:8085/manifest.json"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pluginOpMutex = Mutex()

    @Volatile
    private var isStarted = false

    @Volatile
    var activeManifestUrl: String = MANIFEST_URL
        private set

    private val _stateVersion = MutableStateFlow(0L)
    val stateVersion: StateFlow<Long> = _stateVersion.asStateFlow()

    private fun bumpVersion() {
        _stateVersion.value = _stateVersion.value + 1L
    }

    fun init(context: Context) {
        AndroidContextHolder.appContext = context.applicationContext
    }

    fun onActivityCreated(activity: AppCompatActivity) {
        PluginUIContext.currentActivity = activity
        startIfNeeded(activity.applicationContext)
    }

    fun startIfNeeded(context: Context) {
        if (isStarted) return
        isStarted = true
        init(context)

        scope.launch {
            try {
                ServerState.updateStatus(ServerStatus.Starting("Starting CNCVerse Bridge..."))
                Log.i(TAG, "Starting embedded CNCVerse Stremio Bridge on port $BRIDGE_PORT...")
                val cacheDir = context.filesDir.absolutePath
                val boundPort = StremioServer.start(port = BRIDGE_PORT, cacheDir = cacheDir)
                activeManifestUrl = "http://127.0.0.1:$boundPort/manifest.json"
                ServerState.updateStatus(
                    ServerStatus.Running(
                        port = boundPort,
                        loadedPlugins = emptyList(),
                        ipAddress = "127.0.0.1",
                    )
                )
                Log.i(TAG, "Embedded Stremio Bridge started cleanly at $activeManifestUrl")

                pluginOpMutex.withLock {
                    extractBundledPlugins(context)
                    loadAllPlugins(context)
                }

                syncAddonToNuvio(forceRefresh = true)
                bumpVersion()

                // Fetch live NivinCNC repository extensions cleanly in background
                try {
                    RepoManager.loadSavedRepos()
                    RepoManager.refreshAllRepos()
                    bumpVersion()
                } catch (t: Throwable) {
                    Log.w(TAG, "Background repo refresh failed: ${t.message}")
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to start embedded Stremio Bridge: ${t.message}", t)
                ServerState.updateStatus(ServerStatus.Error(t.message ?: "Bridge startup failed"))
                bumpVersion()
            }
        }
    }

    private fun syncAddonToNuvio(forceRefresh: Boolean = true) {
        AddonRepository.syncLocalBridgeAddon(activeManifestUrl, forceRefresh = forceRefresh)
    }

    private suspend fun extractBundledPlugins(context: Context) = withContext(Dispatchers.IO) {
        try {
            val pluginsDir = File(context.filesDir, "plugins").apply { mkdirs() }
            val assetPlugins = context.assets.list("plugins") ?: emptyArray()
            Log.i(TAG, "Found ${assetPlugins.size} bundled plugins in assets/plugins: ${assetPlugins.joinToString()}")

            for (fileName in assetPlugins) {
                if (!fileName.endsWith(".cs3", ignoreCase = true)) continue
                val targetFile = File(pluginsDir, fileName)
                if (!targetFile.exists() || targetFile.length() == 0L) {
                    runCatching {
                        context.assets.open("plugins/$fileName").use { input ->
                            FileOutputStream(targetFile).use { output ->
                                input.copyTo(output)
                            }
                        }
                        Log.i(TAG, "Extracted bundled $fileName (${targetFile.length()} bytes)")
                    }.onFailure { e ->
                        Log.w(TAG, "Failed to extract $fileName: ${e.message}")
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error extracting bundled plugins: ${e.message}")
        }
    }

    private suspend fun loadAllPlugins(context: Context) = withContext(Dispatchers.IO) {
        val cacheDir = context.filesDir.absolutePath
        val pluginsDir = File(context.filesDir, "plugins").apply { mkdirs() }
        val assetSet = (context.assets.list("plugins") ?: emptyArray())
            .filter { it.endsWith(".cs3", ignoreCase = true) }
            .toSet()

        // 1. Persisted repo-installed plugins whose .cs3 files still exist on disk
        val repoInstalled = PluginInstaller.loadInstalledPlugins(cacheDir).filter {
            File(it.localPath).exists() && File(it.localPath).length() > 0L
        }
        val trackedPaths = repoInstalled.map { File(it.localPath).absolutePath }.toSet()

        // 2. Bundled plugins (or any .cs3 in pluginsDir not yet tracked by installed_plugins.json)
        val diskCs3 = pluginsDir.listFiles { file ->
            file.isFile && file.name.endsWith(".cs3", ignoreCase = true) && file.length() > 0L
        } ?: emptyArray()

        val bundledEntries = diskCs3
            .filter { it.absolutePath !in trackedPaths }
            .map { file ->
                val baseName = file.nameWithoutExtension
                InstalledPlugin(
                    internalName = baseName,
                    displayName = baseName.replace("Provider", "").replace("_", " "),
                    version = 1,
                    fileHash = file.length().toString(),
                    repoUrl = if (file.name in assetSet) "bundled" else "",
                    localPath = file.absolutePath,
                )
            }

        val combined = (repoInstalled + bundledEntries).distinctBy { it.internalName }
        val cs3Files = combined.associate { it.internalName to File(it.localPath) }

        val loader = GlobalPluginManager.loader ?: PluginLoader(context).also {
            GlobalPluginManager.loader = it
        }

        RepoState.setInstalledPlugins(combined)
        combined.forEach { RepoState.setInstallState(it.internalName, PluginInstallState.Installed) }

        GlobalPluginManager.reloadAllPlugins(combined, cs3Files)
        Log.i(TAG, "Loaded ${StremioServer.loadedApis.size} APIs from ${combined.size} plugins into StremioServer")
    }

    fun toggleProviderAndRefresh(id: String, enabled: Boolean) {
        scope.launch {
            StremioServer.togglePlugin(id, enabled)
            syncAddonToNuvio(forceRefresh = true)
            bumpVersion()
        }
    }

    fun installAvailableExtension(internalName: String) {
        val context = runCatching { AndroidContextHolder.appContext }.getOrNull() ?: return
        val available: AvailablePlugin = RepoState.availablePlugins.value
            .firstOrNull { it.plugin.internalName == internalName } ?: return

        scope.launch {
            pluginOpMutex.withLock {
                val cacheDir = context.filesDir.absolutePath
                val ok = PluginInstaller.installPlugin(available, cacheDir)
                if (ok) {
                    val inst = RepoState.installedPlugins.value
                        .firstOrNull { it.internalName == available.plugin.internalName }
                    if (inst != null) {
                        StremioServer.togglePlugin(inst.internalName, true)
                        GlobalPluginManager.loadSingleInstalledPlugin(inst, File(inst.localPath))
                        // Ensure every registered API from this plugin is enabled
                        StremioServer.loadedApis
                            .filter { it.pluginInternalName == inst.internalName }
                            .forEach { api -> StremioServer.togglePlugin(api.internalName, true) }
                    }
                    syncAddonToNuvio(forceRefresh = true)
                }
                bumpVersion()
            }
        }
    }

    fun uninstallExtension(internalName: String) {
        val context = runCatching { AndroidContextHolder.appContext }.getOrNull() ?: return
        scope.launch {
            pluginOpMutex.withLock {
                val cacheDir = context.filesDir.absolutePath
                PluginInstaller.uninstallPlugin(internalName, cacheDir)
                val baseDir = File(cacheDir, "plugins")
                File(baseDir, "${internalName.replace(Regex("[^A-Za-z0-9._-]"), "_").lowercase()}.dex").delete()
                loadAllPlugins(context)
                syncAddonToNuvio(forceRefresh = true)
                bumpVersion()
            }
        }
    }

    fun refreshBridgeAndRepos() {
        val context = runCatching { AndroidContextHolder.appContext }.getOrNull() ?: return
        scope.launch {
            RepoManager.loadSavedRepos()
            RepoManager.refreshAllRepos()
            pluginOpMutex.withLock {
                PluginInstaller.autoUpdateInstalled(context.filesDir.absolutePath)
                loadAllPlugins(context)
            }
            syncAddonToNuvio(forceRefresh = true)
            bumpVersion()
        }
    }

    fun addCustomRepo(rawUrl: String) {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return
        scope.launch {
            RepoManager.addRepo(trimmed)
            bumpVersion()
        }
    }
}
