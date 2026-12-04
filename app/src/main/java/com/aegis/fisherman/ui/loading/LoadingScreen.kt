package com.aegis.fisherman.ui.loading

import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Sailing
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aegis.fisherman.ui.components.WavesBackground
import com.aegis.fisherman.ui.theme.AegisTheme
import kotlinx.coroutines.delay

@Composable
fun LoadingScreen(
    onTimeout: () -> Unit = {},
    viewModel: LoadingViewModel = viewModel()
) {
    val stage by viewModel.stage.collectAsState()
    var showSkip by remember { mutableStateOf(false) }

    // Auto-navigate once everything is ready; if the user has waited >5s, show a Skip button
    // so a hung bathymetry copy doesn't block a real trip.
    LaunchedEffect(stage) {
        if (stage == LoadingStage.READY) {
            onTimeout()
            return@LaunchedEffect
        }
        // First time we see anything other than READY, kick off the 5s grace timer.
        delay(5_000)
        showSkip = true
    }

    WavesBackground {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            SailingBoatAnimation()

            Spacer(modifier = Modifier.height(24.dp))

            LoadingText()

            Spacer(modifier = Modifier.height(24.dp))

            // Stage checklist. Each row is a label + a check (done) or spinner (in-flight).
            StageRow(label = "BLE subsystem", isDone = stage.ordinal >= LoadingStage.BLE_INIT.ordinal, currentStage = stage, readyStage = LoadingStage.DB_SEED)
            StageRow(label = "Offline data pack", isDone = stage.ordinal >= LoadingStage.DB_SEED.ordinal, currentStage = stage, readyStage = LoadingStage.BATHYMETRY)
            StageRow(label = "Bathymetry tiles", isDone = stage.ordinal >= LoadingStage.BATHYMETRY.ordinal, currentStage = stage, readyStage = LoadingStage.PREFERENCES)
            StageRow(label = "User preferences", isDone = stage.ordinal >= LoadingStage.PREFERENCES.ordinal, currentStage = stage, readyStage = LoadingStage.READY)

            Spacer(modifier = Modifier.height(24.dp))

            if (showSkip && stage != LoadingStage.READY) {
                Button(onClick = { viewModel.skipToReady() }) {
                    Text("Continue anyway")
                }
            }
        }
    }
}

@Composable
private fun StageRow(
    label: String,
    isDone: Boolean,
    currentStage: LoadingStage,
    readyStage: LoadingStage
) {
    val isCurrent = !isDone && currentStage == readyStage
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(vertical = 4.dp)
    ) {
        if (isDone) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = com.aegis.fisherman.ui.theme.AegisColors.ZoneSafe
            )
        } else if (isCurrent) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = Color.White
            )
        } else {
            // Not reached yet — render an empty placeholder so the layout doesn't shift.
            Spacer(modifier = Modifier.size(18.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isDone) Color.White else Color.White.copy(alpha = 0.5f)
        )
    }
}

@Composable
fun SailingBoatAnimation() {
    val transition = rememberInfiniteTransition(label = "BoatBobbing")

    // Vertical bobbing
    val translateY by transition.animateFloat(
        initialValue = -10f,
        targetValue = 10f,
        animationSpec = infiniteRepeatable(
            animation = tween(2000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "BoatTranslateY"
    )

    // Slight rotation (rolling with waves)
    val rotation by transition.animateFloat(
        initialValue = -5f,
        targetValue = 5f,
        animationSpec = infiniteRepeatable(
            animation = tween(2500, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "BoatRotation"
    )

    Icon(
        imageVector = Icons.Default.Sailing,
        contentDescription = "Loading Boat",
        modifier = Modifier
            .size(100.dp)
            .offset(y = translateY.dp)
            .rotate(rotation),
        tint = Color.White
    )
}

@Composable
fun LoadingText() {
    val transition = rememberInfiniteTransition(label = "LoadingTextPulsing")
    val alpha by transition.animateFloat(
        initialValue = 0.3f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "TextAlpha"
    )

    Text(
        text = "PREPARING FOR VOYAGE...",
        style = MaterialTheme.typography.labelLarge,
        color = Color.White,
        modifier = Modifier.alpha(alpha)
    )
}

@Preview
@Composable
fun LoadingScreenPreview() {
    AegisTheme {
        LoadingScreen(onTimeout = {})
    }
}