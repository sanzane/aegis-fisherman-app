package com.aegis.fisherman.ml

import com.aegis.fisherman.data.model.FishSpecies
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FishSpeciesResolverTest {

    private val seedCatalogue = listOf(
        FishSpecies(
            id = "silver_pomfret",
            commonName = "Silver Pomfret",
            localName = "Vella Vaaval (.வள்0ளை .வௌவால்)",
            scientificName = "Pampus argenteus",
            typicalDepthRangeM = "5 – 80 m",
            season = "Sep – Feb",
            notes = null,
            isRestrictedOrBanned = false
        ),
        FishSpecies(
            id = "indian_mackerel",
            commonName = "Indian Mackerel",
            localName = "Kaanangeluthi / Ayilai (காணாங் .களுத்தி)",
            scientificName = "Rastrelliger kanagurta",
            typicalDepthRangeM = "20 – 90 m",
            season = "Aug – Dec",
            notes = null,
            isRestrictedOrBanned = false
        ),
        FishSpecies(
            id = "spanish_mackerel",
            commonName = "Narrow-barred Spanish Mackerel / Kingfish",
            localName = "Vanjaram / Seela (வஞ்சரம் / சீலைா)",
            scientificName = "Scomberomorus commerson",
            typicalDepthRangeM = "10 – 70 m",
            season = "Oct – Mar",
            notes = null,
            isRestrictedOrBanned = false
        ),
        FishSpecies(
            id = "indian_white_prawn",
            commonName = "Indian White Prawn",
            localName = "Eral (இறால்)",
            scientificName = "Fenneropenaeus indicus",
            typicalDepthRangeM = "2 – 90 m",
            season = "Oct – Jan (Post-monsoon peak)",
            notes = null,
            isRestrictedOrBanned = false
        ),
        FishSpecies(
            id = "giant_tiger_prawn",
            commonName = "Giant Tiger Prawn",
            localName = "Karung Vandal Eral / Vari Eral (வரி இறால்)",
            scientificName = "Penaeus monodon",
            typicalDepthRangeM = "0 – 110 m",
            season = "Oct – Feb",
            notes = null,
            isRestrictedOrBanned = false
        )
    )

    @Test
    fun resolvesSeededSpeciesEnglishAndTamilNames() {
        val pomfret = FishSpeciesResolver.resolve(
            acceptedResult("type_1_pomfret", "Pomfret"),
            seedCatalogue
        )
        assertEquals("Silver Pomfret", pomfret.englishName)
        assertEquals("Vella Vaaval (.வள்0ளை .வௌவால்)", pomfret.tamilName)

        val mackerel = FishSpeciesResolver.resolve(
            acceptedResult("mackerel", "Mackerel"),
            seedCatalogue
        )
        assertEquals("Indian Mackerel", mackerel.englishName)
        assertEquals("Kaanangeluthi / Ayilai (காணாங் .களுத்தி)", mackerel.tamilName)

        val prawn = FishSpeciesResolver.resolve(
            acceptedResult("prawn", "Prawn"),
            seedCatalogue
        )
        assertEquals("Indian White Prawn", prawn.englishName)
        assertEquals("Eral (இறால்)", prawn.tamilName)
    }

    @Test
    fun doesNotFalselyMatchBlackPomfretToSilverPomfret() {
        val blackPomfret = FishSpeciesResolver.resolve(
            acceptedResult("type_8_black_pomfret", "Black Pomfret"),
            seedCatalogue
        )
        assertNull(blackPomfret.matchedSpecies)
        assertNull(blackPomfret.englishName)
        assertNull(blackPomfret.tamilName)
    }

    @Test
    fun leavesUnseededAndUnknownPredictionsUnresolved() {
        val blackSnapper = FishSpeciesResolver.resolve(
            acceptedResult("black_snapper", "Black Snapper"),
            seedCatalogue
        )
        assertNull(blackSnapper.matchedSpecies)

        val unknown = FishSpeciesResolver.resolve(
            FishClassifier.ClassificationResult(
                status = PredictionStatus.UNCERTAIN,
                isUnknown = true,
                speciesId = null,
                displayLabel = FishClassifier.UNCERTAIN_TITLE,
                datasetLabel = null,
                confidence = null,
                margin = 0.05f,
                oodScore = 0.42f,
                qualityStatus = "PASS",
                top3 = emptyList(),
                reason = "Confidence 42% is below threshold 65%.",
                metadata = null,
                advisoryNotice = FishClassifier.UNCERTAIN_MESSAGE
            ),
            seedCatalogue
        )
        assertNull(unknown.matchedSpecies)
        assertNull(unknown.englishName)
        assertNull(unknown.tamilName)

        val rejected = FishSpeciesResolver.resolve(
            FishClassifier.ClassificationResult(
                status = PredictionStatus.REJECTED_NON_FISH,
                isUnknown = true,
                speciesId = null,
                displayLabel = FishClassifier.NOT_A_FISH_TITLE,
                datasetLabel = null,
                confidence = null,
                margin = 0.0f,
                oodScore = 0.12f,
                qualityStatus = "PASS",
                top3 = emptyList(),
                reason = "OOD similarity below reject threshold.",
                metadata = null,
                advisoryNotice = FishClassifier.NOT_A_FISH_MESSAGE
            ),
            seedCatalogue
        )
        assertNull(rejected.matchedSpecies)
        assertNull(rejected.englishName)
        assertNull(rejected.tamilName)
    }

    private fun acceptedResult(speciesId: String, displayLabel: String) =
        FishClassifier.ClassificationResult(
            status = PredictionStatus.ACCEPTED_FISH,
            isUnknown = false,
            speciesId = speciesId,
            displayLabel = displayLabel,
            datasetLabel = displayLabel,
            confidence = 0.90f,
            margin = 0.70f,
            oodScore = 0.85f,
            qualityStatus = "PASS",
            top3 = emptyList(),
            reason = "Prediction accepted above OOD, confidence, and margin thresholds.",
            metadata = null,
            advisoryNotice = FishClassifier.MISSING_METADATA_MESSAGE
        )
}
