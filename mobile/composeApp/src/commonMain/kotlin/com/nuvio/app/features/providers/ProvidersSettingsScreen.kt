package com.nuvio.app.features.providers

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioInfoBadge
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioSectionLabel
import com.nuvio.app.core.ui.NuvioSurfaceCard
import com.nuvio.app.core.ui.nuvio

@Composable
fun ProvidersSectionCard(
    modifier: Modifier = Modifier,
) {
    val uiState by ProviderBridge.state.collectAsStateWithLifecycle()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showRepoCatalog by rememberSaveable { mutableStateOf(true) }

    val trimmedQuery = remember(searchQuery) { searchQuery.trim().lowercase() }
    val filteredProviders = remember(uiState.providers, trimmedQuery) {
        if (trimmedQuery.isEmpty()) uiState.providers
        else uiState.providers.filter {
            it.name.lowercase().contains(trimmedQuery) ||
                it.parentPluginId.lowercase().contains(trimmedQuery) ||
                it.types.any { t -> t.lowercase().contains(trimmedQuery) }
        }
    }
    val installedExtensions = remember(uiState.extensions, trimmedQuery) {
        uiState.extensions.filter { ext ->
            !ext.isInstalled && (
                trimmedQuery.isEmpty() ||
                    ext.name.lowercase().contains(trimmedQuery) ||
                    ext.internalName.lowercase().contains(trimmedQuery) ||
                    (ext.description?.lowercase()?.contains(trimmedQuery) == true)
                )
        }
    }

    val enabledCount = uiState.providers.count { it.isEnabled }
    val tokens = MaterialTheme.nuvio

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NuvioSectionLabel(text = "CNCVerse Embedded Bridge")

        // Bridge Status Card
        NuvioSurfaceCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(
                                if (uiState.isBridgeRunning) Color(0xFF10B981)
                                else Color(0xFFF59E0B)
                            )
                    )
                    Column {
                        Text(
                            text = if (uiState.isBridgeRunning) "CNCVerse Server Active" else "Starting Server...",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = tokens.colors.textPrimary,
                        )
                        Text(
                            text = "${uiState.statusText} • $enabledCount/${uiState.providers.size} active",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                NuvioInfoBadge(
                    text = if (uiState.isSyncingRepo) "Syncing..." else "Sync Repo",
                    modifier = Modifier.clickable(enabled = !uiState.isSyncingRepo) {
                        ProviderBridge.refreshBridgeAndSync()
                    },
                )
            }
        }

        // Filter Input
        NuvioInputField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = "Search providers (e.g. VegaMovies, MovieBox, Castle, HDHub)...",
        )

        NuvioSectionLabel(text = "Your Providers (${filteredProviders.size})")

        if (filteredProviders.isEmpty()) {
            NuvioSurfaceCard {
                Text(
                    text = if (uiState.providers.isEmpty()) {
                        "Loading CNCVerse providers into bridge..."
                    } else {
                        "No installed providers match \"$searchQuery\"."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.textMuted,
                )
            }
        } else {
            filteredProviders.forEach { provider ->
                NuvioSurfaceCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = provider.name,
                                style = MaterialTheme.typography.titleMedium,
                                color = tokens.colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            val typeSummary = provider.types.joinToString(", ") {
                                it.replaceFirstChar { c -> c.uppercase() }
                            }
                            Text(
                                text = "$typeSummary • ${provider.parentPluginId}",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (!provider.isBundled && uiState.providers.count { it.parentPluginId == provider.parentPluginId } == 1) {
                            Text(
                                text = "Remove",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .clickable { ProviderBridge.uninstallExtension(provider.parentPluginId) }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Switch(
                            checked = provider.isEnabled,
                            onCheckedChange = { isChecked ->
                                ProviderBridge.setProviderEnabled(provider.id, isChecked)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = tokens.colors.onAccent,
                                checkedTrackColor = tokens.colors.accent,
                                uncheckedThumbColor = tokens.colors.textMuted,
                                uncheckedTrackColor = tokens.colors.surfaceCard,
                            ),
                        )
                    }
                }
            }
        }

        // Available CNCVerse Extensions from Live NivinCNC Repo
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showRepoCatalog = !showRepoCatalog }
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NuvioSectionLabel(
                text = "More CNCVerse Providers (${installedExtensions.size})",
            )
            Text(
                text = if (showRepoCatalog) "Hide" else "Show",
                style = MaterialTheme.typography.labelMedium,
                color = tokens.colors.accent,
            )
        }

        if (!uiState.repoError.isNullOrBlank()) {
            NuvioSurfaceCard {
                Text(
                    text = "Repo sync note: ${uiState.repoError}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        if (showRepoCatalog) {
            if (installedExtensions.isEmpty()) {
                NuvioSurfaceCard {
                    Text(
                        text = if (uiState.isSyncingRepo) {
                            "Fetching CNCVerse extension catalog..."
                        } else {
                            "Tap Sync Repo above to load additional CloudStream extensions."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.colors.textMuted,
                    )
                }
            } else {
                installedExtensions.forEach { ext ->
                    NuvioSurfaceCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = ext.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = tokens.colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = ext.types.joinToString(", ") +
                                        (ext.error?.let { " • Error: $it" } ?: " • v${ext.version}"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (ext.error != null) MaterialTheme.colorScheme.error else tokens.colors.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            if (ext.isInstalling) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.dp,
                                    color = tokens.colors.accent,
                                )
                            } else {
                                NuvioInfoBadge(
                                    text = "Turn On",
                                    modifier = Modifier.clickable {
                                        ProviderBridge.installExtension(ext.internalName)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
