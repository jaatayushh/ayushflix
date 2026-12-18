package com.nuvio.app.features.streams

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import coil3.compose.LocalPlatformContext
import com.nuvio.app.core.ui.NuvioDesktopAnimation
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.usenet.usenetBadgeText
import kotlin.math.round
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.streams_size
import nuvio.composeapp.generated.resources.unit_bytes_gb
import nuvio.composeapp.generated.resources.unit_bytes_mb
import org.jetbrains.compose.resources.stringResource

private const val STREAM_SIZE_PLACEHOLDER = "\uE000"

internal val LocalStreamSizeLabelFormat = staticCompositionLocalOf<(String) -> String> {
    { sizeLabel -> "SIZE $sizeLabel" }
}

@Composable
internal fun rememberStreamSizeLabelFormat(): (String) -> String {
    val template = stringResource(Res.string.streams_size, STREAM_SIZE_PLACEHOLDER)
    return remember(template) {
        { sizeLabel -> template.replace(STREAM_SIZE_PLACEHOLDER, sizeLabel) }
    }
}

internal object StreamBadgeChipDefaults {
    val shape = RoundedCornerShape(NuvioTokens.Radius.sm)
    val fileSizeHorizontalPadding = NuvioTokens.Space.s6
    val fileSizeFontSize: TextUnit = NuvioTokens.Type.labelSm
    val fileSizeLineHeight: TextUnit = NuvioTokens.LineHeight.bodySm
    val fileSizeLetterSpacing: TextUnit = NuvioTokens.LetterSpacing.none
}

internal enum class StreamBadgeChipSize(
    val containerHeight: Dp,
    val imageHeight: Dp,
    val minImageWidth: Dp,
    val maxImageWidth: Dp,
    val horizontalPadding: Dp,
    val verticalPadding: Dp,
) {
    STREAM(
        containerHeight = 20.dp,
        imageHeight = 16.dp,
        minImageWidth = 34.dp,
        maxImageWidth = 92.dp,
        horizontalPadding = 3.dp,
        verticalPadding = 2.dp,
    ),
    PLAYER(
        containerHeight = 17.dp,
        imageHeight = 13.dp,
        minImageWidth = 28.dp,
        maxImageWidth = 78.dp,
        horizontalPadding = 3.dp,
        verticalPadding = 2.dp,
    ),
    PREVIEW(
        containerHeight = 24.dp,
        imageHeight = 18.dp,
        minImageWidth = 38.dp,
        maxImageWidth = 112.dp,
        horizontalPadding = 4.dp,
        verticalPadding = 3.dp,
    ),
}

@Composable
internal fun StreamBadgeChip(
    imageURL: String,
    name: String,
    tagColor: String,
    tagStyle: String,
    borderColor: String,
    size: StreamBadgeChipSize,
    modifier: Modifier = Modifier,
) {
    val backgroundColorArgb = if (tagStyle.equals("filled", ignoreCase = true)) {
        tagColor.toBadgeColorArgbOrNull()
    } else {
        null
    }
    val outlineColorArgb = borderColor.toBadgeColorArgbOrNull()
    val shape = StreamBadgeChipDefaults.shape
    var chipModifier = modifier.height(size.containerHeight)
    if (backgroundColorArgb != null) {
        chipModifier = chipModifier.background(Color(backgroundColorArgb), shape)
    }
    if (outlineColorArgb != null) {
        chipModifier = chipModifier.border(NuvioTokens.Border.thin, Color(outlineColorArgb), shape)
    }

    Box(
        modifier = chipModifier
            .padding(horizontal = size.horizontalPadding, vertical = size.verticalPadding),
        contentAlignment = Alignment.Center,
    ) {
        val platformContext = LocalPlatformContext.current
        NuvioAsyncImage(
            model = imageURL,
            imageLoader = BadgeImageLoader.get(platformContext),
            contentDescription = name,
            modifier = Modifier
                .height(size.imageHeight)
                .widthIn(min = size.minImageWidth, max = size.maxImageWidth)
                .clip(shape),
            contentScale = ContentScale.Fit,
            desktopAnimation = NuvioDesktopAnimation.Always,
        )
    }
}

@Composable
internal fun StreamBadgeImage(
    badge: StreamBadge,
    size: StreamBadgeChipSize = StreamBadgeChipSize.STREAM,
) {
    StreamBadgeChip(
        imageURL = badge.imageURL,
        name = badge.name,
        tagColor = badge.tagColor,
        tagStyle = badge.tagStyle,
        borderColor = badge.borderColor,
        size = size,
    )
}

/** A badge a source draws as its name, in its colours, rather than as an image. */
@Composable
internal fun StreamLabelBadge(badge: StreamBadge) {
    val tokens = MaterialTheme.nuvio
    val background = badge.tagColor.toBadgeColorArgbOrNull()?.let { Color(it) } ?: tokens.colors.surfacePopover
    val borderColor = badge.borderColor.toBadgeColorArgbOrNull()?.let { Color(it) } ?: tokens.colors.borderSubtle
    val textColor = badge.textColor.toBadgeColorArgbOrNull()?.let { Color(it) } ?: tokens.colors.textPrimary
    val shape = StreamBadgeChipDefaults.shape
    val logoKind = remember(badge.name) {
        when (badge.name.trim().uppercase()) {
            "DASH", "MP4", "MKV" -> badge.name.trim().uppercase()
            else -> null
        }
    }
    Box(
        modifier = Modifier
            .height(StreamBadgeChipSize.STREAM.containerHeight)
            .clip(shape)
            .background(background)
            .border(tokens.borders.thin, borderColor, shape)
            .padding(horizontal = StreamBadgeChipDefaults.fileSizeHorizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (logoKind != null) {
                StreamContainerBadgeLogo(kind = logoKind, tint = textColor)
            }
            Text(
                text = usenetBadgeText(badge.name),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = StreamBadgeChipDefaults.fileSizeFontSize,
                    lineHeight = StreamBadgeChipDefaults.fileSizeLineHeight,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = StreamBadgeChipDefaults.fileSizeLetterSpacing,
                ),
                color = textColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun StreamContainerBadgeLogo(kind: String, tint: Color) {
    Canvas(modifier = Modifier.size(11.dp)) {
        val w = size.width
        val h = size.height
        val stroke = (w * 0.14f).coerceAtLeast(1.2f)
        when (kind) {
            "DASH" -> {
                val barW = w * 0.2f
                val r = CornerRadius(w * 0.08f, w * 0.08f)
                drawRoundRect(tint, Offset(w * 0.08f, h * 0.56f), Size(barW, h * 0.36f), r)
                drawRoundRect(tint, Offset(w * 0.40f, h * 0.34f), Size(barW, h * 0.58f), r)
                drawRoundRect(tint, Offset(w * 0.72f, h * 0.10f), Size(barW, h * 0.82f), r)
            }
            "MP4" -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.08f, h * 0.14f),
                    size = Size(w * 0.84f, h * 0.72f),
                    cornerRadius = CornerRadius(w * 0.18f, w * 0.18f),
                    style = Stroke(width = stroke),
                )
                val tri = Path().apply {
                    moveTo(w * 0.41f, h * 0.31f)
                    lineTo(w * 0.71f, h * 0.50f)
                    lineTo(w * 0.41f, h * 0.69f)
                    close()
                }
                drawPath(tri, color = tint)
            }
            "MKV" -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.08f, h * 0.14f),
                    size = Size(w * 0.84f, h * 0.72f),
                    cornerRadius = CornerRadius(w * 0.18f, w * 0.18f),
                    style = Stroke(width = stroke),
                )
                val m = Path().apply {
                    moveTo(w * 0.26f, h * 0.66f)
                    lineTo(w * 0.26f, h * 0.34f)
                    lineTo(w * 0.50f, h * 0.54f)
                    lineTo(w * 0.74f, h * 0.34f)
                    lineTo(w * 0.74f, h * 0.66f)
                }
                drawPath(m, color = tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

@Composable
internal fun StreamFileSizeBadge(stream: StreamItem) {
    val tokens = MaterialTheme.nuvio
    val bytes = stream.behaviorHints.videoSize ?: return
    val gib = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
    val sizeLabel = if (gib >= 1.0) {
        val roundedGiB = round(gib * 10.0) / 10.0
        "$roundedGiB ${stringResource(Res.string.unit_bytes_gb)}"
    } else {
        val mib = bytes.toDouble() / (1024.0 * 1024.0)
        "${round(mib).toInt()} ${stringResource(Res.string.unit_bytes_mb)}"
    }

    val badgeShape = StreamBadgeChipDefaults.shape
    Box(
        modifier = Modifier
            .height(StreamBadgeChipSize.STREAM.containerHeight)
            .clip(badgeShape)
            .background(tokens.colors.surfacePopover)
            .border(tokens.borders.thin, tokens.colors.borderSubtle, badgeShape)
            .padding(horizontal = StreamBadgeChipDefaults.fileSizeHorizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = LocalStreamSizeLabelFormat.current(sizeLabel),
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = StreamBadgeChipDefaults.fileSizeFontSize,
                lineHeight = StreamBadgeChipDefaults.fileSizeLineHeight,
                fontWeight = FontWeight.Bold,
                letterSpacing = StreamBadgeChipDefaults.fileSizeLetterSpacing,
            ),
            color = tokens.colors.textPrimary,
        )
    }
}

private fun String.toBadgeColorArgbOrNull(): Long? {
    val hex = trim().removePrefix("#")
    val argb = when (hex.length) {
        6 -> "FF$hex"
        8 -> hex
        else -> return null
    }
    return argb.toLongOrNull(16)
}
