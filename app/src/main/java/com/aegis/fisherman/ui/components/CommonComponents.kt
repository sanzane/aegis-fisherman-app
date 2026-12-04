package com.aegis.fisherman.ui.components

import androidx.compose.animation.animateColor
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aegis.fisherman.data.model.BleConnectionState
import com.aegis.fisherman.data.model.TideSnapshot
import com.aegis.fisherman.data.model.ZoneStatus
import com.aegis.fisherman.ui.theme.AegisColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

fun zoneColor(zone: ZoneStatus): Color = when (zone) {
    ZoneStatus.SAFE -> AegisColors.ZoneSafe
    ZoneStatus.WARNING -> AegisColors.ZoneWarning
    ZoneStatus.DANGER -> AegisColors.ZoneDanger
    ZoneStatus.NO_FIX,
    ZoneStatus.UNKNOWN -> AegisColors.ZoneUnknown
}

/** Color used by the global connection chip and other BLE-state indicators. */
fun bleStateColor(state: BleConnectionState): Color = when (state) {
    BleConnectionState.CONNECTED -> AegisColors.ZoneSafe
    BleConnectionState.SCANNING,
    BleConnectionState.CONNECTING -> AegisColors.ZoneWarning
    BleConnectionState.DISCONNECTED,
    BleConnectionState.FAILED -> AegisColors.ZoneDanger
}

/** Short user-facing label for a BLE state. */
fun bleStateLabel(state: BleConnectionState, demoMode: Boolean): String = when {
    demoMode -> "DEMO"
    state == BleConnectionState.CONNECTED -> "CONNECTED"
    state == BleConnectionState.SCANNING -> "SCANNING…"
    state == BleConnectionState.CONNECTING -> "CONNECTING…"
    state == BleConnectionState.FAILED -> "OFFLINE"
    else -> "OFFLINE"
}

/**
 * Render an epoch-second timestamp as a relative phrase ("Just now", "5 min ago")
 * or a short absolute date ("Today 14:23", "Yesterday 09:01", "Aug 3 09:01").
 * Returns "--" when the timestamp is null.
 */
fun formatRelativeOrAbsolute(epochSec: Long?): String {
    if (epochSec == null) return "--"
    val now = System.currentTimeMillis() / 1000L
    val delta = now - epochSec
    return when {
        abs(delta) < 60 -> "Just now"
        abs(delta) < 3600 -> "${delta / 60} min ago"
        abs(delta) < 86_400 && isSameDay(now, epochSec) ->
            SimpleDateFormat("'Today' HH:mm", Locale.getDefault()).format(Date(epochSec * 1000L))
        abs(delta) < 172_800 && isYesterday(now, epochSec) ->
            SimpleDateFormat("'Yesterday' HH:mm", Locale.getDefault()).format(Date(epochSec * 1000L))
        else ->
            SimpleDateFormat("MMM d HH:mm", Locale.getDefault()).format(Date(epochSec * 1000L))
    }
}

private fun isSameDay(nowSec: Long, thenSec: Long): Boolean {
    val fmt = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
    return fmt.format(Date(nowSec * 1000L)) == fmt.format(Date(thenSec * 1000L))
}

private fun isYesterday(nowSec: Long, thenSec: Long): Boolean {
    val fmt = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
    val oneDay = 24 * 60 * 60L
    val yesterdayKey = fmt.format(Date((nowSec - oneDay) * 1000L))
    return yesterdayKey == fmt.format(Date(thenSec * 1000L))
}

fun zoneLabel(zone: ZoneStatus): String = when (zone) {
    ZoneStatus.SAFE -> "MARITIME STATUS: SAFE"
    ZoneStatus.WARNING -> "WARNING: APPROACHING BOUNDARY"
    ZoneStatus.DANGER -> "DANGER: AT BOUNDARY"
    ZoneStatus.NO_FIX -> "AWAITING GPS FIX"
    ZoneStatus.UNKNOWN -> "NO SIGNAL FROM BOAT UNIT"
}

/**
 * Animated Ocean Backdrop with parallax waves and drifting bubbles.
 */
@Composable
fun WavesBackground(content: @Composable BoxScope.() -> Unit) {
    val transition = rememberInfiniteTransition(label = "OceanTransition")
    
    val colorShift by transition.animateColor(
        initialValue = AegisColors.DeepOcean,
        targetValue = Color(0xFF0F2B4D),
        animationSpec = infiniteRepeatable(
            animation = tween(8000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ColorShift"
    )

    val waveOffset1 by transition.animateFloat(
        initialValue = 0f,
        targetValue = Math.PI.toFloat() * 2,
        animationSpec = infiniteRepeatable(
            animation = tween(15000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "WaveOffset1"
    )

    val waveOffset2 by transition.animateFloat(
        initialValue = 0f,
        targetValue = Math.PI.toFloat() * 2,
        animationSpec = infiniteRepeatable(
            animation = tween(25000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "WaveOffset2"
    )

    val bubbleOffset by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "BubbleOffset"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                // Deep Ocean Background Gradient
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(colorShift, AegisColors.DeepOcean),
                        startY = 0f,
                        endY = size.height
                    )
                )

                // Drifting Bubbles
                val bubbleCount = 15
                for (i in 0 until bubbleCount) {
                    val xSeed = (i * 137.5f) % size.width
                    val yProgress = (bubbleOffset + (i / bubbleCount.toFloat())) % 1f
                    val yPos = size.height - (yProgress * size.height)
                    val xOffset = kotlin.math.sin(yProgress * Math.PI.toFloat() * 4f + i) * 20f
                    
                    drawCircle(
                        color = Color.White.copy(alpha = 0.05f),
                        radius = (5f + (i % 5) * 3f).dp.toPx(),
                        center = androidx.compose.ui.geometry.Offset(xSeed + xOffset, yPos)
                    )
                }

                // Layered Waves (Parallax effect)
                drawWaveLayer(size, waveOffset1, 0.10f, 40.dp.toPx(), 0.6f)
                drawWaveLayer(size, waveOffset2, 0.05f, 25.dp.toPx(), 0.8f)
            }
    ) {
        this.content()
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawWaveLayer(
    size: androidx.compose.ui.geometry.Size,
    offset: Float,
    alpha: Float,
    amplitude: Float,
    heightFactor: Float
) {
    val path = Path()
    val baseHeight = size.height * heightFactor
    path.moveTo(0f, baseHeight)
    
    val segments = 20
    val step = size.width / segments
    for (i in 0..segments) {
        val x = i * step
        val y = baseHeight + amplitude * kotlin.math.sin(x * 0.005f + offset)
        path.lineTo(x, y)
    }
    
    path.lineTo(size.width, size.height)
    path.lineTo(0f, size.height)
    path.close()
    
    drawPath(
        path = path,
        color = Color.White.copy(alpha = alpha)
    )
}

/** 
 * Core Glassmorphism Surface.
 * Includes a subtle hairline gradient border and frosted transparency.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    alpha: Float = 0.20f,
    glowColor: Color = Color.Transparent,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(26.dp))
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    0.0f to Color.White.copy(alpha = 0.4f),
                    1.0f to Color.White.copy(alpha = 0.1f)
                ),
                shape = RoundedCornerShape(26.dp)
            )
            .drawBehind {
                if (glowColor != Color.Transparent) {
                    drawCircle(
                        color = glowColor.copy(alpha = 0.1f),
                        radius = size.maxDimension * 0.8f,
                        center = androidx.compose.ui.geometry.Offset(size.width / 2, size.height / 2)
                    )
                }
            },
        color = Color.White.copy(alpha = alpha),
        shape = RoundedCornerShape(26.dp)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            this.content()
        }
    }
}

@Composable
fun ZoneStatusBanner(
    zone: ZoneStatus,
    modifier: Modifier = Modifier,
    /**
     * Optional caller-supplied label override. Use this when the zone is UNKNOWN but the
     * caller has context the banner can't see (e.g. "we DO have a position, the zone field
     * was truncated" vs "we haven't received any packet yet"). When null the banner falls
     * back to [zoneLabel], which renders "NO SIGNAL FROM BOAT UNIT" for UNKNOWN — that text
     * is misleading once the BLE link is up and we're actually receiving packets, so
     * DashboardScreen overrides it whenever position != null.
     */
    overrideLabel: String? = null,
) {
    val accent = zoneColor(zone)
    val label = overrideLabel ?: zoneLabel(zone)

    // Tinted translucent card — no drawBehind glow circle here. The previous version painted a
    // massive translucent circle (radius = size.maxDimension * 0.8f) via drawBehind, which ran
    // every frame because the parent OceanBackground drives constant redraws. On some devices
    // that combination of (a) large translucent circle, (b) alpha blending, and (c) animated
    // background under it can trip the GPU driver and the OS kills the process with no
    // Java-side exception — which matches the user-reported "crash right after SAFE banner
    // appears, no log". We now bake the zone tint into a simple gradient border + tinted fill
    // instead, with no per-frame overlay.
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .border(
                width = 1.dp,
                brush = Brush.horizontalGradient(
                    0.0f to accent.copy(alpha = 0.55f),
                    1.0f to Color.White.copy(alpha = 0.1f),
                ),
                shape = RoundedCornerShape(26.dp),
            ),
        color = accent.copy(alpha = if (zone == ZoneStatus.DANGER) 0.4f else 0.18f),
        shape = RoundedCornerShape(26.dp),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = if (zone == ZoneStatus.DANGER) Color.White else accent,
                style = MaterialTheme.typography.headlineSmall,
            )
        }
    }
}

@Composable
fun StatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconModifier: Modifier = Modifier
) {
    GlassCard(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp).then(iconModifier),
                    tint = Color.White.copy(alpha = 0.7f)
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelLarge,
                color = Color.White.copy(alpha = 0.7f)
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 24.sp), // Standardized size for all screen densities
            color = Color.White,
            maxLines = 1,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
        )
    }
}

@Composable
fun SpeedometerGauge(speedKnots: Double?, modifier: Modifier = Modifier) {
    GlassCard(modifier = modifier.height(180.dp)) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Canvas(modifier = Modifier.size(140.dp)) {
                val sweep = 240f
                val start = 150f

                // Background track
                drawArc(
                    color = Color.White.copy(alpha = 0.1f),
                    startAngle = start,
                    sweepAngle = sweep,
                    useCenter = false,
                    style = Stroke(width = 12.dp.toPx(), cap = StrokeCap.Round)
                )

                // Active speed track (only when we have data; null → empty track)
                val effectiveSpeed = speedKnots ?: 0.0
                val speedSweep = (effectiveSpeed / 25.0 * sweep).toFloat().coerceIn(0f, sweep)
                drawArc(
                    brush = Brush.linearGradient(listOf(AegisColors.ZoneSafe, AegisColors.ZoneWarning)),
                    startAngle = start,
                    sweepAngle = speedSweep,
                    useCenter = false,
                    style = Stroke(width = 12.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = speedKnots?.let { "%.1f".format(it) } ?: "--",
                    style = MaterialTheme.typography.displayLarge.copy(fontSize = 42.sp),
                    color = if (speedKnots == null) Color.White.copy(alpha = 0.4f) else Color.White
                )
                Text(
                    text = "KNOTS",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White.copy(alpha = 0.6f)
                )
            }
        }
    }
}

@Composable
fun CompassRose(heading: Float?, modifier: Modifier = Modifier) {
    GlassCard(modifier = modifier.size(180.dp)) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Canvas(modifier = Modifier.size(120.dp)) {
                // Outer ring
                drawCircle(
                    color = Color.White.copy(alpha = 0.15f),
                    style = Stroke(width = 2.dp.toPx())
                )

                // Inner tick ring
                val radius = size.minDimension / 2
                for (i in 0 until 12) {
                    val angle = Math.toRadians((i * 30).toDouble())
                    val inner = radius * 0.85f
                    val outer = radius * (if (i % 3 == 0) 1.0f else 0.92f)
                    val cx = size.width / 2
                    val cy = size.height / 2
                    drawLine(
                        color = Color.White.copy(alpha = 0.3f),
                        start = androidx.compose.ui.geometry.Offset(
                            cx + (inner * kotlin.math.cos(angle)).toFloat(),
                            cy + (inner * kotlin.math.sin(angle)).toFloat()
                        ),
                        end = androidx.compose.ui.geometry.Offset(
                            cx + (outer * kotlin.math.cos(angle)).toFloat(),
                            cy + (outer * kotlin.math.sin(angle)).toFloat()
                        ),
                        strokeWidth = if (i % 3 == 0) 2.dp.toPx() else 1.dp.toPx()
                    )
                }
            }

            // Cardinal labels (N/E/S/W) — drawn over the canvas so the dial is informative
            // even before the first GPS fix lands.
            Text(
                text = "N",
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 4.dp),
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.7f)
            )
            Text(
                text = "S",
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp),
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.7f)
            )
            Text(
                text = "E",
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp),
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.7f)
            )
            Text(
                text = "W",
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 8.dp),
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.7f)
            )

            if (heading != null) {
                // Rotating Needle
                Icon(
                    imageVector = Icons.Default.Navigation,
                    contentDescription = null,
                    modifier = Modifier.size(60.dp).rotate(heading),
                    tint = AegisColors.ZoneDanger
                )
            }

            Text(
                text = heading?.toInt()?.let { "${it}°" } ?: "--",
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                style = MaterialTheme.typography.titleMedium,
                color = if (heading == null) Color.White.copy(alpha = 0.4f) else Color.White
            )
        }
    }
}
@Composable
fun TideWidget(snapshot: TideSnapshot?, modifier: Modifier = Modifier) {
    GlassCard(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Navigation,
                contentDescription = null,
                modifier = Modifier.size(18.dp).rotate(90f),
                tint = Color.Cyan
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "TIDE",
                style = MaterialTheme.typography.labelLarge,
                color = Color.White.copy(alpha = 0.6f)
            )
        }
        if (snapshot == null) {
            Text(
                text = "Tide unavailable",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White.copy(alpha = 0.6f)
            )
            Text(
                text = "No marine provider wired yet",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.4f)
            )
        } else {
            val heightText = snapshot.heightM?.let { "(%.1fm)".format(it) } ?: ""
            Text(
                text = "${snapshot.state} $heightText".trim(),
                style = MaterialTheme.typography.titleMedium,
                color = Color.White
            )
            Text(
                text = snapshot.nextEventEpochSec?.let {
                    "Next: " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(it * 1000L))
                } ?: "Next event: --",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.5f)
            )
        }
    }
}

