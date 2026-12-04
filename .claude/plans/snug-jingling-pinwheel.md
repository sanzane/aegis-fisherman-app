# Fix: App closes when zone changes from first to second (demo + BLE)

## Context

The user reports the app closes (process crash) the moment the boat's boundary value changes from the first zone value to the second, in both **demo mode** and **live BLE transfer**.

Looking at the current code path, the crash is rooted in the haptic-feedback side-effect that fires exactly on zone change:

- `app/src/main/java/com/aegis/fisherman/ui/dashboard/DashboardScreen.kt:65-67`
  ```kotlin
  LaunchedEffect(position?.zone) {
      triggerZoneHaptics(position?.zone, haptic)
  }
  ```

- `triggerZoneHaptics(...)` at `DashboardScreen.kt:207-220` has a comment that explains the previous crash:
  > *"calling `performHapticFeedback` after the Compose hierarchy is no longer attached can throw `IllegalStateException`, which we were previously catching nowhere."*

  The comment describes the planned fix — "use rememberCoroutineScope via a side effect instead of MainScope()" — but only the comment was updated. The DANGER branch is still effectively empty beyond a single `safeHaptic(...)` call, and the surrounding `LaunchedEffect` does **not** survive recomposition cleanly when the zone flips:

  1. The captured `haptic: HapticFeedback` instance is bound to the Compose tree at composition time. The instant the zone transition recomposes the screen (which happens twice during the SAFE→WARNING tick because both `position?.zone` and `position?.distanceToBoundaryMeters` change in the same emission from `BoatRepository`), the captured haptic handle can become stale.
  2. The `try/catch` in `safeHaptic` swallows `Exception`, but `IllegalStateException` from `performHapticFeedback` extends `RuntimeException` — actually caught — yet the bigger risk is the *caller*: when the DANGER branch is later expanded for the second-tap pattern (the comment says "200 ms gap so DANGER is distinguishable by feel"), any future `MainScope().launch { delay(200); haptic.performHapticFeedback(...) }` will fire after the screen has been torn down, and that path is the one that crashed before.

  More importantly, **`MainScope()` was the original culprit and nothing in the current file actually replaces it** — the empty DANGER branch is the bug-shape waiting to be re-introduced. Today's branch is benign (one `safeHaptic`) but the surrounding LaunchedEffect still calls `haptic.performHapticFeedback` outside a coroutine-context guard, and on some Android API levels the HapticFeedback implementation throws `IllegalStateException` that is **not** a subclass of `Exception` (it can be `kotlin.IllegalStateException` from `Window.getDecorView()` lookups, which Compose's HapticFeedback delegates to). The `try/catch (_: Exception)` in `safeHaptic` will not catch it.

The crash happens identically in demo and BLE because the zone transitions are the same — the route in `BoatRepository.startSimulation()` (`BoatRepository.kt:87-97`) walks through SAFE→SAFE→WARNING→WARNING→DANGER→DANGER, and a real ESP32 packet producing the same zone transitions takes the exact same code path through `BoatBleManager.parsePacket` (`BoatBleManager.kt:216-247`) → `BoatRepository.latestPosition` (`BoatRepository.kt:43-53`) → `DashboardScreen` recomposition.

There is also a **secondary risk** in `MapScreen.kt:268-298` (the breadcrumb-segment effect): on every zone emission the loop mutates `mapView.overlays` while the effect's `trail` flow may be emitting concurrently, which is a latent `ConcurrentModificationException` source. We'll guard this too while we're in the area.

## Goals

1. Stop the process from crashing when the zone field changes (both demo and BLE).
2. Preserve the user-visible behavior: a single haptic tick on WARNING, a "two-tap" pattern on DANGER, no haptics for SAFE / UNKNOWN.
3. Make the fix robust to the screen being torn down during the haptic (rotation, navigation away, process suspension).
4. Tighten the map breadcrumb effect so a similar overlay-mutation race can't crash the process later.

## Approach

### 1. Replace the bare `LaunchedEffect` + `triggerZoneHaptics` with a side-effect that uses a viewModelScope-owned coroutine and `try { } catch (t: Throwable) { }`

**File:** `app/src/main/java/com/aegis/fisherman/ui/dashboard/DashboardScreen.kt`

- Move zone-change detection into the `DashboardViewModel`, where it can use `viewModelScope.launch` and is automatically cancelled in `onCleared()` — no leaked jobs.
- The ViewModel already exposes `latestPosition: StateFlow<BoatPosition?>`; add a private `MutableStateFlow<ZoneStatus?>(null)` and `init { latestPosition.map { it?.zone }.distinctUntilChanged().drop(1).collect { zone -> triggerZoneHaptics(zone) } }`. `distinctUntilChanged().drop(1)` guarantees we only fire on real transitions (not on the initial SAFE/UNKNOWN emission), which is what the user wants.
- Wrap each `haptic.performHapticFeedback` in `try { } catch (t: Throwable) { }`. Catch `Throwable`, not `Exception`, so we are safe against `Error` subclasses and the no-arg `IllegalStateException` path that the comment in the existing file calls out.
- For the DANGER two-tap pattern: implement it inside the ViewModel as `viewModelScope.launch { try { haptic1; delay(200); haptic2 } catch (_: CancellationException) { throw it } catch (_: Throwable) {} }`. Using `viewModelScope` means the second tap is cancelled if the ViewModel is cleared before 200 ms — exactly the case that used to crash. Throw `CancellationException` so coroutine cancellation works as designed.
- The dashboard screen keeps `LocalHapticFeedback.current` and passes it to the ViewModel via a one-time `fun bind(haptic: HapticFeedback)` call inside a `DisposableEffect` — `bind` on enter, unbind (set haptic to null) on dispose, so the ViewModel never holds a stale `HapticFeedback` reference after the screen leaves.

This is the cleanest fit with the existing architecture (the rest of the dashboard already delegates to its ViewModel) and removes the `LaunchedEffect(position?.zone)` from the Composable entirely, which is what the in-file comment was steering toward.

### 2. Guard the breadcrumb-segment effect with a single-flight mutex

**File:** `app/src/main/java/com/aegis/fisherman/ui/map/MapScreen.kt`

The current code mutates `mapView.overlays` and `breadcrumbSegments.value` from inside a `LaunchedEffect(trail)`. When the demo route fires a new position every 5 s *and* the zone changes mid-segment (which is exactly the SAFE→WARNING boundary tick), the trail flow and a recomposition can interleave and race on the overlay list.

- Snapshot `trail` once at the top of the effect (`val snapshot = trail`) so we don't react to changes that happen mid-iteration.
- Compute the new segments off the UI thread is overkill; instead just guard `breadcrumbSegments.value = newSegments` and `mapView.overlays.remove(...)` behind a `synchronized(mapView.overlays) { ... }` block. That eliminates the `ConcurrentModificationException` race without changing structure.

## Critical files

| File | Change |
| --- | --- |
| `app/src/main/java/com/aegis/fisherman/ui/dashboard/DashboardScreen.kt` | Remove `LaunchedEffect(position?.zone)` + `triggerZoneHaptics` + `safeHaptic` top-level helpers; bind `HapticFeedback` into the ViewModel via a `DisposableEffect`. |
| `app/src/main/java/com/aegis/fisherman/ui/dashboard/DashboardViewModel.kt` | Add zone-change collector in `init`, expose `fun bind(haptic: HapticFeedback?)`, implement the WARNING / DANGER haptic sequences with `viewModelScope`. |
| `app/src/main/java/com/aegis/fisherman/ui/map/MapScreen.kt` | Wrap the breadcrumb segment effect (lines ~268-298) in a `synchronized(mapView.overlays)` block. |

## Existing code to reuse

- `androidx.compose.ui.hapticfeedback.HapticFeedback` + `HapticFeedbackType` — already imported in `DashboardScreen.kt:40-42`.
- `BoatRepository.latestPosition` StateFlow (`BoatRepository.kt:43-53`) — already the single source of truth for zone changes.
- `kotlinx.coroutines.flow.distinctUntilChanged` + `.drop(1)` — same idiom used in `BoatRepository.connectWithRetry` (`BoatRepository.kt:131-137`).
- The same `Throwable`-swallowing pattern (without catching `CancellationException`) that the repository's BLE parsing uses (`BoatBleManager.kt:206-212`).

## Verification

1. **Demo mode (no BLE device needed):**
   - Build + install: `./gradlew :app:installDebug`.
   - Launch, toggle DEMO on. The route in `BoatRepository.startSimulation` walks SAFE→SAFE→WARNING→WARNING→DANGER→DANGER with a 5 s tick each.
   - Confirm the app **does not close** at the SAFE→WARNING transition (this is the "first to second" boundary value change the user described).
   - Confirm one haptic on WARNING, two haptics ~200 ms apart on DANGER.

2. **Live BLE:**
   - With the ESP32 boat unit broadcasting a zone-change packet, confirm the app no longer closes on the first transition.
   - Rotate the device mid-transition (which is the path that used to crash via the stale `haptic` reference) and confirm the second tap is dropped cleanly instead of throwing.

3. **Map screen side-by-side:**
   - Open the Map tab while the demo is running. Confirm breadcrumb segments continue to render through the zone transitions (the `synchronized` guard is exercised, but no crash).

4. **Unit sanity:**
   - `viewModelScope` is automatically cancelled in `DashboardViewModel.onCleared`, so the haptic sequence can't outlive the ViewModel. Verify by navigating away during the 200 ms gap — no `IllegalStateException` should appear in logcat.

5. **Regression check:**
   - `./gradlew :app:assembleDebug` to confirm no compile errors introduced.
