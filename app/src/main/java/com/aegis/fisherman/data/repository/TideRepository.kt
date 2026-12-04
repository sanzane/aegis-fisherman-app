package com.aegis.fisherman.data.repository

import com.aegis.fisherman.data.model.TideSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Stub repository for tidal data.
 *
 * Always emits `null` for now so the dashboard's [com.aegis.fisherman.ui.components.TideWidget]
 * can render its empty-state cleanly. A real provider (Open-Meteo Marine or a paid feed) can
 * be wired later without changing the consumer side — the StateFlow shape stays the same.
 */
class TideRepository {

    private val _snapshot = MutableStateFlow<TideSnapshot?>(null)
    val snapshot: StateFlow<TideSnapshot?> = _snapshot.asStateFlow()
}