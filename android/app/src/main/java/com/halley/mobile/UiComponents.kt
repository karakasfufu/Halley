@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.halley.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object HalleyColors {
    val Background = Color(0xFF0B1220)
    val Surface = Color(0xFF131C2B)
    val SurfaceHigh = Color(0xFF1A2638)
    val Primary = Color(0xFF7DD3A7)
    val Secondary = Color(0xFF82A9FF)
    val TextPrimary = Color(0xFFF1F5F9)
    val TextSecondary = Color(0xFF9AA8BC)
    val TextMuted = Color(0xFF6F7E94)
    val Positive = Color(0xFF7DD3A7)
    val Negative = Color(0xFFFF8A80)
    val Warning = Color(0xFFFFC078)
}

@Composable
fun HalleyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = HalleyColors.Primary,
            onPrimary = Color(0xFF07281A),
            secondary = HalleyColors.Secondary,
            background = HalleyColors.Background,
            surface = HalleyColors.Surface,
            surfaceVariant = HalleyColors.SurfaceHigh,
            surfaceContainer = HalleyColors.Surface,
            onSurface = HalleyColors.TextPrimary,
            onSurfaceVariant = HalleyColors.TextSecondary,
            error = HalleyColors.Negative
        ),
        content = content
    )
}

private val turkish = Locale("tr", "TR")

fun fmt(value: Double?, digits: Int = 2, suffix: String = ""): String =
    value?.takeIf { it.isFinite() }?.let { String.format(turkish, "%,.${digits}f", it) + suffix } ?: "-"

fun fmtSigned(value: Double?, digits: Int = 2, suffix: String = "%"): String =
    value?.takeIf { it.isFinite() }?.let { (if (it > 0) "+" else "") + String.format(turkish, "%.${digits}f", it) + suffix } ?: "-"

fun fmtTl(value: Double?): String = value?.takeIf { it.isFinite() }?.let {
    when {
        it >= 1_000_000_000 -> String.format(turkish, "%.1f mr TL", it / 1_000_000_000)
        it >= 1_000_000 -> String.format(turkish, "%.1f mn TL", it / 1_000_000)
        else -> String.format(turkish, "%,.0f TL", it)
    }
} ?: "-"

fun fmtDateTime(millis: Long?): String =
    millis?.let { SimpleDateFormat("dd.MM.yyyy HH:mm", turkish).format(Date(it)) } ?: "-"

fun fmtAgo(millis: Long?, now: Long = System.currentTimeMillis()): String {
    if (millis == null) return "-"
    val minutes = (now - millis) / 60_000
    return when {
        minutes < 1 -> "az önce"
        minutes < 60 -> "$minutes dk önce"
        minutes < 60 * 24 -> "${minutes / 60} sa önce"
        else -> "${minutes / (60 * 24)} gün önce"
    }
}

fun valueColor(value: Double?): Color = when {
    value == null || !value.isFinite() -> HalleyColors.TextSecondary
    value > 0 -> HalleyColors.Positive
    value < 0 -> HalleyColors.Negative
    else -> HalleyColors.TextSecondary
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text.uppercase(turkish), color = HalleyColors.TextSecondary, fontSize = 12.sp,
            fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp, modifier = Modifier.weight(1f))
        trailing()
    }
}

@Composable
fun HalleyCard(
    modifier: Modifier = Modifier,
    container: Color = HalleyColors.Surface,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    val colors = CardDefaults.cardColors(containerColor = container)
    if (onClick != null) {
        Card(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = shape, colors = colors) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
        }
    } else {
        Card(modifier = modifier.fillMaxWidth(), shape = shape, colors = colors) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
        }
    }
}

@Composable
fun StatTile(label: String, value: String, modifier: Modifier = Modifier, hint: String? = null, valueColor: Color = HalleyColors.TextPrimary) {
    Card(modifier = modifier, shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = HalleyColors.Surface)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(label, color = HalleyColors.TextSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.size(2.dp))
            Text(value, color = valueColor, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (hint != null) Text(hint, color = HalleyColors.TextMuted, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun StatRow(vararg tiles: Triple<String, String, Color>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.forEach { (label, value, color) -> StatTile(label, value, Modifier.weight(1f), valueColor = color) }
    }
}

@Composable
fun KeyValue(label: String, value: String, valueColor: Color = HalleyColors.TextPrimary) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = HalleyColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(value, color = valueColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Pill(text: String, color: Color = HalleyColors.Secondary) {
    Surface(color = color.copy(alpha = 0.16f), shape = RoundedCornerShape(50)) {
        Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp), maxLines = 1)
    }
}

@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Outlined.Inbox, contentDescription = null, tint = HalleyColors.TextMuted, modifier = Modifier.size(36.dp))
        Text(title, color = HalleyColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        Text(body, color = HalleyColors.TextSecondary, fontSize = 12.sp, lineHeight = 17.sp)
    }
}

@Composable
fun ErrorBanner(text: String, modifier: Modifier = Modifier) {
    Card(modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = HalleyColors.Negative.copy(alpha = 0.12f))) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = HalleyColors.Negative)
            Spacer(Modifier.width(10.dp))
            Text(text, color = HalleyColors.TextPrimary, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}

@Composable
fun NoticeText(text: String, color: Color = HalleyColors.TextMuted) {
    Text(text, color = color, fontSize = 11.sp, lineHeight = 15.sp)
}

@Composable
fun LoadingBlock(text: String) {
    Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Text(text, color = HalleyColors.TextSecondary, fontSize = 13.sp)
        }
    }
}
