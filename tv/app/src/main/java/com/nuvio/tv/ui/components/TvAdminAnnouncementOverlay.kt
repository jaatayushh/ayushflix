package com.nuvio.tv.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.core.firebase.TvAdminAnnouncement
import com.nuvio.tv.core.firebase.TvAnnouncementButton
import com.nuvio.tv.core.firebase.TvFirebaseBackend
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay

private fun parseAccentColor(hex: String): Color {
    val clean = hex.trim().removePrefix("#")
    val rgb = clean.toLongOrNull(16) ?: return Color(0xFFE50914)
    return Color((0xFF000000L or rgb).toInt())
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvAdminAnnouncementBanner(
    announcement: TvAdminAnnouncement,
    onDismiss: () -> Unit
) {
    val accent = remember(announcement.accentColor) { parseAccentColor(announcement.accentColor) }
    val linkButton = remember(announcement.buttons) {
        announcement.buttons.firstOrNull { it.actionType == "url" && it.url.isNotEmpty() }
    }

    LaunchedEffect(announcement.id, announcement.autoDismissSec) {
        val durationMs = if (announcement.autoDismissSec > 0) {
            announcement.autoDismissSec * 1000L
        } else {
            12_000L
        }
        delay(durationMs)
        onDismiss()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 24.dp, end = 28.dp),
        contentAlignment = Alignment.TopEnd
    ) {
        Row(
            modifier = Modifier
                .widthIn(min = 280.dp, max = 440.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xF2181818))
                .border(1.dp, Color(0xFF343434), RoundedCornerShape(14.dp)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(5.dp)
                    .height(82.dp)
                    .background(accent)
            )
            Column(
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (announcement.badge.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(accent)
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = announcement.badge.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Text(
                    text = announcement.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = announcement.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (linkButton != null) {
                    Text(
                        text = "${linkButton.label}: ${linkButton.url}",
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvAdminAnnouncementDialog(
    announcement: TvAdminAnnouncement,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val focusRequester = remember { FocusRequester() }
    val accent = remember(announcement.accentColor) { parseAccentColor(announcement.accentColor) }
    val firstUrlButton = remember(announcement.buttons) {
        announcement.buttons.firstOrNull { it.actionType == "url" && it.url.isNotEmpty() }
    }
    val qrBitmap = remember(announcement.showQrForLinks, firstUrlButton?.url) {
        if (announcement.showQrForLinks && firstUrlButton != null) {
            runCatching { QrCodeGenerator.generate(firstUrlButton.url, 260, margin = 2).asImageBitmap() }.getOrNull()
        } else {
            null
        }
    }

    LaunchedEffect(announcement.id) {
        focusRequester.requestFocusAfterFrames(frames = 2)
    }

    if (announcement.autoDismissSec > 0) {
        LaunchedEffect(announcement.id, announcement.autoDismissSec) {
            delay(announcement.autoDismissSec * 1000L)
            onDismiss()
        }
    }

    fun handleButtonClick(btn: TvAnnouncementButton) {
        when (btn.actionType) {
            "url" -> {
                val opened = runCatching {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(btn.url)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (!opened) {
                    runCatching {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Ayushflix Link", btn.url))
                    }
                    Toast.makeText(context, "Open on phone: ${btn.url}", Toast.LENGTH_LONG).show()
                }
            }
            "share" -> {
                runCatching {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(
                            Intent.EXTRA_TEXT,
                            "Hey! Check out Ayushflix: ${TvFirebaseBackend.RELEASE_URL}"
                        )
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Share Ayushflix"))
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
            dismissOnClickOutside = announcement.dismissible
        )
    ) {
        BackHandler {
            if (announcement.dismissible) onDismiss()
        }

        Box(
            modifier = Modifier
                .widthIn(min = 420.dp, max = 580.dp)
                .background(Color(0xFF181818), RoundedCornerShape(18.dp))
                .border(BorderStroke(1.5.dp, Color(0xFF333333)), RoundedCornerShape(18.dp))
                .padding(28.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (announcement.imageUrl.isNotEmpty()) {
                    AsyncImage(
                        model = announcement.imageUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(145.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                }

                if (announcement.badge.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(accent)
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = announcement.badge.uppercase(),
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                Text(
                    text = announcement.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = announcement.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = NuvioTheme.colors.TextSecondary,
                    textAlign = TextAlign.Center
                )

                if (qrBitmap != null && firstUrlButton != null) {
                    Spacer(modifier = Modifier.height(16.dp))
                    Box(
                        modifier = Modifier
                            .background(Color.White, RoundedCornerShape(12.dp))
                            .padding(10.dp)
                    ) {
                        Image(
                            bitmap = qrBitmap,
                            contentDescription = "Scan link QR code",
                            modifier = Modifier.size(136.dp),
                            contentScale = ContentScale.Fit
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = firstUrlButton.url,
                        style = MaterialTheme.typography.labelSmall,
                        color = NuvioTheme.colors.TextSecondary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
                ) {
                    announcement.buttons.forEachIndexed { index, btn ->
                        val isPrimary = btn.style == "primary"
                        Button(
                            onClick = { handleButtonClick(btn) },
                            modifier = if (index == 0) Modifier.focusRequester(focusRequester) else Modifier,
                            colors = ButtonDefaults.colors(
                                containerColor = if (isPrimary) accent else Color(0xFF282828),
                                contentColor = Color.White,
                                focusedContainerColor = Color(0xFFF5F5F5),
                                focusedContentColor = Color(0xFF111111)
                            ),
                            shape = ButtonDefaults.shape(shape = RoundedCornerShape(12.dp))
                        ) {
                            Text(
                                text = btn.label,
                                fontWeight = if (isPrimary) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }
}
