package com.aegis.fisherman.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Fill
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * OceanBackground
 *
 * A full-screen animated ocean backdrop: a deep-to-shallow water gradient,
 * three layered sine waves moving at different speeds/depths for a parallax
 * feel, and a handful of slow-rising bubbles. Designed to sit *behind* your
 * glassmorphism cards — the semi-transparent panels read really well on top
 * of the moving water since there's always something subtly shifting
 * underneath the blur.
 *
 * Usage:
 *
 * OceanBackground {
 *     // your screen content (glass cards, nav, etc.) goes here
 *     YourScreenContent()
 * }
 *
 * Performance: everything is driven off ONE infinite transition value
 * ("time"), so there's a single animation clock rather than N independent
 * ones. Wave paths are recomputed each frame with cheap sine math — no
 * bitmaps, no heavy allocations beyond the Path objects.
 */

private data class WaveLayer(
    val color: Color,
    val amplitude: Float,   // wave height, in px
    val frequency: Float,   // number of humps across the screen width
    val speed: Float,       // relative animation speed (higher = faster)
    val baseHeightFraction: Float // where this wave's midline sits, 0f (top) .. 1f (bottom)
)

private data class Bubble(
    val xFraction: Float,     // 0f..1f across width
    val radius: Float,        // px
    val speed: Float,         // relative rise speed
    val phaseOffset: Float,   // 0f..1f, staggers bubbles so they don't rise in unison
    val driftAmplitude: Float // px, gentle side-to-side wobble
)

@Composable
fun OceanBackground(
    modifier: Modifier = Modifier,
    bubbleCount: Int = 18,
    content: @Composable BoxScope.() -> Unit
) {
    // Single shared clock, 0f -> 1f -> 0f .. looped forever. Everything
    // below derives its motion from this one value multiplied by its own
    // speed, so waves/bubbles stay perfectly in sync with no jank.
    val infiniteTransition = rememberInfiniteTransition(label = "ocean_time")
    val time by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 20000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ocean_time_value"
    )

    val waveLayers = remember {
        listOf(
            // Deepest, slowest, darkest — reads as the "far" water.
            WaveLayer(
                color = Color(0xFF04263B),
                amplitude = 26f,
                frequency = 1.1f,
                speed = 0.6f,
                baseHeightFraction = 0.42f
            ),
            // Mid layer, a bit faster and lighter.
            WaveLayer(
                color = Color(0xFF0B3D57),
                amplitude = 20f,
                frequency = 1.6f,
                speed = 1.0f,
                baseHeightFraction = 0.58f
            ),
            // Foreground swell, fastest, lightest teal — nearest the "surface".
            WaveLayer(
                color = Color(0xFF135C74),
                amplitude = 16f,
                frequency = 2.3f,
                speed = 1.5f,
                baseHeightFraction = 0.74f
            )
        )
    }

    val bubbles = remember(bubbleCount) {
        val rng = Random(seed = 42)
        List(bubbleCount) {
            Bubble(
                xFraction = rng.nextFloat(),
                radius = rng.nextFloat() * 5f + 2f,
                speed = rng.nextFloat() * 0.6f + 0.5f,
                phaseOffset = rng.nextFloat(),
                driftAmplitude = rng.nextFloat() * 10f + 4f
            )
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF071B2B), // near-black deep water at top
                            Color(0xFF0E3B52),
                            Color(0xFF1A6B85)  // lighter, sunlit water toward bottom
                        )
                    )
                )
        ) {
            val w = size.width
            val h = size.height

            // --- Wave layers ---
            waveLayers.forEach { layer ->
                val path = Path()
                val baseY = h * layer.baseHeightFraction
                val phase = time * 2f * PI.toFloat() * layer.speed

                path.moveTo(0f, h) // start bottom-left so the fill closes cleanly
                path.lineTo(0f, baseY)

                val steps = 60
                for (i in 0..steps) {
                    val x = w * (i / steps.toFloat())
                    val angle = (x / w) * layer.frequency * 2f * PI.toFloat() + phase
                    val y = baseY + sin(angle) * layer.amplitude
                    path.lineTo(x, y)
                }

                path.lineTo(w, h)
                path.close()

                drawPath(path = path, color = layer.color, style = Fill)
            }

            // --- Bubbles ---
            bubbles.forEach { bubble ->
                // progress wraps 0f..1f: bottom of screen -> above the top, then resets
                val progress = ((time * bubble.speed) + bubble.phaseOffset) % 1f
                val y = h - progress * (h + 60f) // travel a bit past the top before wrapping
                val wobble = sin(progress * 2f * PI.toFloat() * 3f) * bubble.driftAmplitude
                val x = w * bubble.xFraction + wobble

                // fade in near the bottom, fade out near the top
                val fadeIn = (progress * 6f).coerceIn(0f, 1f)
                val fadeOut = ((1f - progress) * 6f).coerceIn(0f, 1f)
                val alpha = (fadeIn * fadeOut).coerceIn(0f, 0.55f)

                if (alpha > 0.01f) {
                    drawCircle(
                        color = Color.White.copy(alpha = alpha),
                        radius = bubble.radius,
                        center = Offset(x, y)
                    )
                }
            }
        }

        content()
    }
}
