package com.aegis.fisherman.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import com.aegis.fisherman.AegisServices
import com.aegis.fisherman.data.model.BleConnectionState
import com.aegis.fisherman.data.model.BoatPosition
import com.aegis.fisherman.data.model.ZoneStatus
import com.aegis.fisherman.data.repository.BoatRepository
import com.aegis.fisherman.util.GeoUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class DashboardViewModel : ViewModel() {
    private val repository: BoatRepository = AegisServices.boatRepository

    val connectionState: StateFlow<BleConnectionState> = repository.connectionState
    val latestPosition: StateFlow<BoatPosition?> = repository.latestPosition
    val demoMode: StateFlow<Boolean> = repository.demoMode

    /**
     * Bearing in degrees, derived from the motion vector between the previous and the current
     * GPS fix. Null until we have at least two fixes so the dial can render a "--" placeholder.
     */
    val derivedHeading: StateFlow<Float?> = MutableStateFlow<Float?>(null).asStateFlow()

    private var previousPosition: BoatPosition? = null

    /**
     * Attached while the Dashboard screen is on screen. We hold the haptic handle here (rather
     * than in the Composable) so the side-effect can run inside [viewModelScope] and be
     * cancelled the moment the ViewModel is cleared — the previous version of this code used
     * a leaked MainScope() that fired `performHapticFeedback` after the Compose tree was torn
     * down and crashed the process with IllegalStateException.
     */
    private var haptic: HapticFeedback? = null
    private var hapticJob: Job? = null

    init {
        // Track motion vector as new fixes arrive; expose as a Float? for the UI.
        viewModelScope.launch {
            try {
                latestPosition.collect { current ->
                    val previous = previousPosition
                    if (current != null && previous != null &&
                        // Avoid running the trig on identical / out-of-order timestamps
                        current.timestampEpochSec > previous.timestampEpochSec
                    ) {
                        val bearing = GeoUtils.bearingDegreesBetween(
                            previous.latitude, previous.longitude,
                            current.latitude, current.longitude
                        )
                        (derivedHeading as MutableStateFlow).value = bearing.toFloat()
                    }
                    previousPosition = current
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                android.util.Log.e(
                    "DashboardViewModel",
                    "Bearing collector crashed (swallowed) — first dist update with bad lat/lng can hit here",
                    t
                )
            }
        }

        // Zone-change haptics: fire only on real transitions, never on the initial value.
        // distinctUntilChanged() drops back-to-back identical zones; drop(1) drops the very
        // first emission (whatever the boat unit's current zone is when the screen mounts).
        viewModelScope.launch {
            try {
                latestPosition
                    .map { it?.zone }
                    .distinctUntilChanged()
                    .drop(1)
                    .collect { zone -> fireHapticsForZone(zone) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // Zone-change collector is a fire-and-forget side effect; if it ever throws
                // (e.g. a downstream flow operator chokes on an unexpected enum value), keep
                // the ViewModel alive. The crash handler will record this in aegis_last_crash.txt
                // so the root cause can still be diagnosed offline.
                android.util.Log.e("DashboardViewModel", "Zone-change collector crashed (swallowed)", t)
            }
        }
    }

    fun toggleDemoMode(enabled: Boolean) = repository.toggleDemoMode(enabled)

    /**
     * Bind the Compose tree's HapticFeedback handle. Pass `null` from `onDispose` so the
     * ViewModel never references a detached HapticFeedback after the screen leaves.
     */
    fun bind(haptic: HapticFeedback?) {
        this.haptic = haptic
        if (haptic == null) {
            // Screen is leaving — cancel any in-flight haptic sequence so the delayed second
            // tap of the DANGER pattern can't fire after the View hierarchy is gone.
            hapticJob?.cancel()
            hapticJob = null
        }
    }

    private fun fireHapticsForZone(zone: ZoneStatus?) {
        val h = haptic ?: return // screen not attached — drop silently
        hapticJob?.cancel() // cancel any earlier in-flight sequence so rapid transitions don't queue up
        hapticJob = viewModelScope.launch {
            try {
                when (zone) {
                    ZoneStatus.WARNING -> safeHaptic(h, HapticFeedbackType.LongPress)
                    ZoneStatus.DANGER -> {
                        // Two-tap pattern (200 ms gap) so DANGER is distinguishable by feel.
                        safeHaptic(h, HapticFeedbackType.LongPress)
                        delay(200)
                        safeHaptic(h, HapticFeedbackType.LongPress)
                    }
                    else -> Unit // SAFE / UNKNOWN — no haptic
                }
            } catch (e: CancellationException) {
                throw e // structured concurrency — let cancellation propagate
            } catch (_: Throwable) {
                // Window detached, view hierarchy gone, vendor HapticFeedback impl quirk.
                // Swallow so the ViewModel stays alive across rapid recompositions.
            }
        }
    }

    private fun safeHaptic(h: HapticFeedback, type: HapticFeedbackType) {
        try {
            h.performHapticFeedback(type)
        } catch (_: Throwable) {
            // Belt-and-braces: even outside the coroutine, never let a haptic throw crash
            // the process. Some OEM impls throw from a Window lookup when the decor view
            // is in a weird state.
        }
    }

    private var tripStarted = false

    /** Call after BLE permissions are granted. */
    fun connectToBoatUnit() {
        if (!tripStarted) {
            repository.startNewTrip()
            tripStarted = true
        }
        repository.connect()
    }

    fun disconnectFromBoatUnit() {
        repository.disconnect()
        tripStarted = false
    }

    // Note: We deliberately do NOT disconnect from the boat repository in onCleared().
    // The BLE link and trip logging should keep running in the background/foreground service
    // even if the Dashboard screen isn't visible.
    // TODO: Wire a foreground Service around BoatRepository before shipping so the
    // connection survives the app being backgrounded during a real trip.
}