package com.aegis.fisherman.ui.guide

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aegis.fisherman.AegisServices
import com.aegis.fisherman.data.model.FishSpecies
import com.aegis.fisherman.data.model.RestrictedZone
import com.aegis.fisherman.ml.FishClassifier
import com.aegis.fisherman.ml.FishImageDecoder
import com.aegis.fisherman.ml.FishSpeciesResolver
import com.aegis.fisherman.ml.IdentifiedFishOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface FishIdentificationState {
    data object Idle : FishIdentificationState
    data object Analyzing : FishIdentificationState
    data class Success(
        val previewBitmap: Bitmap,
        val outcome: IdentifiedFishOutcome
    ) : FishIdentificationState
    data class Error(val message: String) : FishIdentificationState
}

class GuideViewModel(application: Application) : AndroidViewModel(application) {
    private val offlineDataRepository = AegisServices.offlineDataRepository

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery

    private val _identificationState = MutableStateFlow<FishIdentificationState>(FishIdentificationState.Idle)
    val identificationState: StateFlow<FishIdentificationState> = _identificationState.asStateFlow()

    private val classifierLock = Any()
    private var classifier: FishClassifier? = null
    @Volatile
    private var isCleared = false
    private var activeIdentificationJob: Job? = null

    val fishSpecies: StateFlow<List<FishSpecies>> =
        combine(offlineDataRepository.observeFishSpecies(), _searchQuery) { species, query ->
            if (query.isBlank()) species
            else species.filter {
                it.commonName.contains(query, ignoreCase = true) ||
                    it.localName?.contains(query, ignoreCase = true) == true ||
                    it.scientificName.contains(query, ignoreCase = true)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val restrictedZones: StateFlow<List<RestrictedZone>> =
        combine(offlineDataRepository.observeRestrictedZones(), _searchQuery) { zones, query ->
            if (query.isBlank()) zones
            else zones.filter {
                it.name.contains(query, ignoreCase = true) ||
                    it.description.contains(query, ignoreCase = true)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
    }

    fun identifyFishFromUri(uri: Uri, tempFileToDelete: File? = null) {
        activeIdentificationJob?.cancel()
        activeIdentificationJob = viewModelScope.launch {
            _identificationState.value = FishIdentificationState.Analyzing
            try {
                val (bitmap, outcome) = withContext(Dispatchers.IO) {
                    val decodedBitmap = try {
                        FishImageDecoder.decodeUriToBitmap(getApplication(), uri)
                    } finally {
                        tempFileToDelete?.let { file ->
                            runCatching { file.delete() }
                        }
                    }

                    val classification = classifyWithManagedModel(decodedBitmap)
                    val catalogue = offlineDataRepository.getFishSpeciesCatalogue()
                    val resolved = FishSpeciesResolver.resolve(classification, catalogue)
                    decodedBitmap to resolved
                }

                _identificationState.value = FishIdentificationState.Success(
                    previewBitmap = bitmap,
                    outcome = outcome
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                Log.e(TAG, "Offline fish classification failed", t)
                _identificationState.value = FishIdentificationState.Error(
                    t.localizedMessage ?: "Failed to classify fish image offline."
                )
            }
        }
    }

    fun reportIdentificationError(message: String) {
        _identificationState.value = FishIdentificationState.Error(message)
    }

    fun clearIdentification() {
        activeIdentificationJob?.cancel()
        _identificationState.value = FishIdentificationState.Idle
    }

    private fun classifyWithManagedModel(bitmap: Bitmap): FishClassifier.ClassificationResult {
        synchronized(classifierLock) {
            check(!isCleared) { "Classifier unavailable after ViewModel cleared." }
            val activeClassifier = classifier ?: FishClassifier(getApplication()).also {
                classifier = it
            }
            return activeClassifier.classify(bitmap)
        }
    }

    init {
        viewModelScope.launch { offlineDataRepository.seedIfEmpty() }
    }

    override fun onCleared() {
        activeIdentificationJob?.cancel()
        synchronized(classifierLock) {
            isCleared = true
            runCatching { classifier?.close() }
            classifier = null
        }
        super.onCleared()
    }

    companion object {
        private const val TAG = "GuideViewModel"
    }
}
