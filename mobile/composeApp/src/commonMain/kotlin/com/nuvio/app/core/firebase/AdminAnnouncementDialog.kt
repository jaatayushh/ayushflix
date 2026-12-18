package com.nuvio.app.core.firebase

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvio
import kotlinx.coroutines.delay

private fun parseAccentColor(hex: String): Color {
    val clean = hex.trim().removePrefix("#")
    val rgb = clean.toLongOrNull(16) ?: return Color(0xFFE50914)
    return Color((0xFF000000L or rgb).toInt())
}

@Composable
internal fun AdminAnnouncementBanner(
    announcement: AdminAnnouncement?,
    visible: Boolean,
    onDismiss: () -> Unit,
) {
    if (!visible || announcement == null) return

    val uriHandler = LocalUriHandler.current
    val accent = remember(announcement.accentColor) { parseAccentColor(announcement.accentColor) }
    val linkBtn = remember(announcement.buttons) {
        announcement.buttons.firstOrNull { it.actionType == "url" && it.url.isNotEmpty() }
    }

    LaunchedEffect(announcement.id, announcement.autoDismissSec) {
        val ms = if (announcement.autoDismissSec > 0) announcement.autoDismissSec * 1000L else 12_000L
        delay(ms)
        onDismiss()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(top = 12.dp, start = 16.dp, end = 16.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .clickable(enabled = linkBtn != null) {
                    linkBtn?.let { btn ->
                        runCatching { uriHandler.openUri(btn.url) }
                            .onFailure { NuvioToastController.show(btn.url) }
                        onDismiss()
                    }
                },
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.nuvio.colors.surfaceDialog.copy(alpha = 0.97f),
            border = BorderStroke(1.dp, MaterialTheme.nuvio.colors.borderDefault.copy(alpha = 0.8f)),
            shadowElevation = 12.dp,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .height(74.dp)
                        .background(accent)
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (announcement.badge.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(accent)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = announcement.badge.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    Text(
                        text = announcement.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.nuvio.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = announcement.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.nuvio.colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (linkBtn != null) {
                    Box(
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(accent.copy(alpha = 0.18f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = linkBtn.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = accent,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss notification",
                        tint = MaterialTheme.nuvio.colors.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun AdminAnnouncementDialog(
    announcement: AdminAnnouncement?,
    visible: Boolean,
    onDismiss: () -> Unit,
) {
    if (!visible || announcement == null) return

    val uriHandler = LocalUriHandler.current
    val accent = remember(announcement.accentColor) { parseAccentColor(announcement.accentColor) }

    if (announcement.autoDismissSec > 0) {
        LaunchedEffect(announcement.id, announcement.autoDismissSec) {
            delay(announcement.autoDismissSec * 1000L)
            onDismiss()
        }
    }

    fun triggerAction(btn: AnnouncementButton) {
        when (btn.actionType) {
            "url" -> {
                runCatching { uriHandler.openUri(btn.url) }
                    .onFailure { NuvioToastController.show("Open link: ${btn.url}") }
            }
            "share" -> {
                val opened = SupportPopupPlatform.shareAppInvite(
                    title = "Share Ayushflix",
                    text = FirebaseRtdbBackend.SHARE_MESSAGE,
                )
                if (!opened) {
                    NuvioToastController.show("Share link copied to clipboard!")
                }
            }
        }
        onDismiss()
    }

    Dialog(
        onDismissRequest = { if (announcement.dismissible) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = announcement.dismissible,
            dismissOnClickOutside = announcement.dismissible,
        ),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .widthIn(max = 420.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.nuvio.colors.surfaceDialog,
            border = BorderStroke(1.dp, MaterialTheme.nuvio.colors.borderDefault),
            tonalElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (announcement.imageUrl.isNotEmpty()) {
                    AsyncImage(
                        model = announcement.imageUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .clip(RoundedCornerShape(14.dp)),
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                }

                if (announcement.badge.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(accent)
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = announcement.badge.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                Text(
                    text = announcement.title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.nuvio.colors.textPrimary,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = announcement.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.nuvio.colors.textSecondary,
                    textAlign = TextAlign.Center,
                )

                Spacer(modifier = Modifier.height(18.dp))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    announcement.buttons.forEach { btn ->
                        if (btn.style == "primary") {
                            Button(
                                onClick = { triggerAction(btn) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = accent,
                                    contentColor = Color.White,
                                ),
                                contentPadding = PaddingValues(vertical = 12.dp),
                            ) {
                                Text(
                                    text = btn.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        } else {
                            OutlinedButton(
                                onClick = { triggerAction(btn) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, MaterialTheme.nuvio.colors.borderDefault),
                                contentPadding = PaddingValues(vertical = 11.dp),
                            ) {
                                Text(
                                    text = btn.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.nuvio.colors.textPrimary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
