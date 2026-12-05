package com.aegis.fisherman.ml

import com.aegis.fisherman.data.model.FishSpecies

/**
 * Resolves a [FishClassifier.ClassificationResult] (whose class index was mapped via labels.json)
 * against the existing `fish_species_seed.json` catalogue for English and Tamil names.
 */
data class IdentifiedFishOutcome(
    val classification: FishClassifier.ClassificationResult,
    val matchedSpecies: FishSpecies?,
    val englishName: String?,
    val tamilName: String?
)

object FishSpeciesResolver {

    /**
     * Explicit seed ID bridge for generic labels.json identifiers whose primary Tamil Nadu
     * species exists in `fish_species_seed.json` under a more specific ID.
     */
    private val KNOWN_SEED_ID_ALIASES = mapOf(
        "type_1_pomfret" to "silver_pomfret",
        "mackerel" to "indian_mackerel",
        "prawn" to "indian_white_prawn"
    )

    fun resolve(
        result: FishClassifier.ClassificationResult,
        catalogue: List<FishSpecies>
    ): IdentifiedFishOutcome {
        if (result.status != PredictionStatus.ACCEPTED_FISH || result.isUnknown) {
            return IdentifiedFishOutcome(
                classification = result,
                matchedSpecies = null,
                englishName = null,
                tamilName = null
            )
        }

        val matched = findInCatalogue(
            speciesId = result.speciesId,
            displayLabel = result.displayLabel,
            catalogue = catalogue
        )

        val englishName = result.metadata?.englishName ?: matched?.commonName
        val tamilName = result.metadata?.tamilName ?: matched?.localName

        return IdentifiedFishOutcome(
            classification = result,
            matchedSpecies = matched,
            englishName = englishName,
            tamilName = tamilName
        )
    }

    internal fun findInCatalogue(
        speciesId: String?,
        displayLabel: String?,
        catalogue: List<FishSpecies>
    ): FishSpecies? {
        if (catalogue.isEmpty()) return null

        val normalizedId = speciesId?.trim()?.lowercase().orEmpty()
        if (normalizedId.isNotEmpty()) {
            catalogue.firstOrNull { it.id.equals(normalizedId, ignoreCase = true) }?.let { return it }
        }

        val normalizedLabel = displayLabel?.trim().orEmpty()
        if (normalizedLabel.isNotEmpty()) {
            catalogue.firstOrNull { it.commonName.equals(normalizedLabel, ignoreCase = true) }?.let { return it }
        }

        val aliasSeedId = KNOWN_SEED_ID_ALIASES[normalizedId]
        if (aliasSeedId != null) {
            catalogue.firstOrNull { it.id.equals(aliasSeedId, ignoreCase = true) }?.let { return it }
        }

        // Unambiguous whole-word fallback: all words in displayLabel must appear in commonName,
        // and only accept when there is a single unambiguous match in the seed catalogue.
        val labelWords = tokenizeWords(normalizedLabel)
        if (labelWords.isNotEmpty()) {
            val matches = catalogue.filter { entry ->
                val commonWords = tokenizeWords(entry.commonName)
                labelWords.all { it in commonWords }
            }
            if (matches.size == 1) {
                return matches.single()
            }
        }

        return null
    }

    private fun tokenizeWords(text: String): Set<String> =
        text.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotBlank() }
            .toSet()
}
